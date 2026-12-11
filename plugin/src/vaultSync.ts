import fs from "node:fs";
import { createHash } from "node:crypto";
import path from "node:path";
import type { FileEntry } from "./protocol.js";
import {
  assertNoSymbolicLinks,
  ensureSafeDirectory,
  replaceFileSync,
} from "./pathSafety.js";
import {
  isSafeVaultPath,
  isSyncableVaultPath,
  isTextVaultPath,
} from "./vaultPolicy.js";
import {
  isMissingFileError,
  MAX_TRANSFER_FILE_BYTES,
  VaultHashIndex,
} from "./vaultHashIndex.js";
import { isConflictCopy, isConflictCopyAsync, VaultConflictStore } from "./vaultConflicts.js";
import { VaultTrashStore } from "./vaultTrash.js";

export { MAX_TRANSFER_FILE_BYTES } from "./vaultHashIndex.js";

interface HashedFile extends FileEntry {
  absolute: string;
  binary: boolean;
  size: number;
}

const CONFLICT_NAME = /-conflict-\d{8}-\d{6}/;

/** Reads the Obsidian vault as the source of truth for LAN sync. */
export class VaultSync {
  private readonly hashes = new VaultHashIndex();
  private readonly conflicts: VaultConflictStore;
  private readonly trash: VaultTrashStore;

  constructor(private readonly root: string) {
    this.conflicts = new VaultConflictStore({
      root: this.root,
      resolve: (relative) => this.resolve(relative),
      writeAtomic: (relative, content, mtime) => this.writeAtomic(relative, content, mtime),
      writeAtomicAsync: (relative, content, mtime) => this.writeAtomicAsync(relative, content, mtime),
    });
    this.trash = new VaultTrashStore({
      root: this.root,
      resolve: (relative) => this.resolve(relative),
      assertWritable: (relative) => this.assertWritable(relative),
      forgetHash: (absolute) => this.hashes.delete(absolute),
    });
  }

  list(includeAttachments = false): HashedFile[] {
    const out: HashedFile[] = [];
    const seen = new Set<string>();
    const pendingDirectories = [this.root];
    while (pendingDirectories.length > 0) {
      const dir = pendingDirectories.pop()!;
      let entries: fs.Dirent[];
      try {
        entries = fs.readdirSync(dir, { withFileTypes: true });
      } catch (error) {
        if (isMissingFileError(error)) continue;
        throw error;
      }
      for (const entry of entries) {
        if (entry.name.startsWith(".")) continue;
        const abs = path.join(dir, entry.name);
        if (entry.isSymbolicLink()) continue;
        if (entry.isDirectory()) {
          pendingDirectories.push(abs);
        } else {
          const relative = path.relative(this.root, abs).split(path.sep).join("/");
          if (!isSyncableVaultPath(relative)) continue;
          const binary = !isTextVaultPath(relative);
          if (binary && !includeAttachments) continue;
          if (relative.endsWith(".json") && CONFLICT_NAME.test(relative) && isConflictCopy(abs)) continue;
          try {
            const stat = fs.statSync(abs);
            const hash = this.hashes.read(abs, stat);
            seen.add(abs);
            out.push({
              path: relative,
              hash,
              mtime: Math.round(stat.mtimeMs),
              size: stat.size,
              absolute: abs,
              binary,
            });
          } catch (error) {
            if (!isMissingFileError(error)) throw error;
          }
        }
      }
    }
    this.hashes.retain(seen);
    return out.sort((a, b) => a.path.localeCompare(b.path));
  }

  async listAsync(includeAttachments = false): Promise<HashedFile[]> {
    const out: HashedFile[] = [];
    const seen = new Set<string>();
    const pendingDirectories = [this.root];
    while (pendingDirectories.length > 0) {
      const dir = pendingDirectories.pop()!;
      let entries: fs.Dirent[];
      try {
        entries = await fs.promises.readdir(dir, { withFileTypes: true });
      } catch (error) {
        if (isMissingFileError(error)) continue;
        throw error;
      }
      for (const entry of entries) {
        if (entry.name.startsWith(".")) continue;
        const abs = path.join(dir, entry.name);
        if (entry.isSymbolicLink()) continue;
        if (entry.isDirectory()) {
          pendingDirectories.push(abs);
          continue;
        }
        const relative = path.relative(this.root, abs).split(path.sep).join("/");
        if (!isSyncableVaultPath(relative)) continue;
        const binary = !isTextVaultPath(relative);
        if (binary && !includeAttachments) continue;
        if (relative.endsWith(".json") && CONFLICT_NAME.test(relative) && (await isConflictCopyAsync(abs))) continue;
        try {
          const stat = await fs.promises.stat(abs);
          const hash = await this.hashes.readAsync(abs, stat);
          seen.add(abs);
          out.push({
            path: relative,
            hash,
            mtime: Math.round(stat.mtimeMs),
            size: stat.size,
            absolute: abs,
            binary,
          });
        } catch (error) {
          if (!isMissingFileError(error)) throw error;
        }
      }
    }
    this.hashes.retain(seen);
    return out.sort((a, b) => a.path.localeCompare(b.path));
  }

  readForTransfer(
    relative: string,
    includeAttachments = false
  ): { content: string; encoding: "utf8" | "base64"; hash: string; mtime: number } | null {
    this.assertWritable(relative);
    const normalized = relative.replace(/\\/g, "/");
    if (!isSyncableVaultPath(normalized)) return null;
    if (!includeAttachments && !isTextVaultPath(normalized)) return null;
    const absolute = this.resolve(relative);
    for (let attempt = 0; attempt < 2; attempt++) {
      let before: fs.Stats;
      let bytes: Buffer;
      let after: fs.Stats;
      try {
        before = fs.statSync(absolute);
        if (!before.isFile()) return null;
        if (before.size > MAX_TRANSFER_FILE_BYTES) {
          throw new Error(`file exceeds transfer limit: ${relative}`);
        }
        bytes = fs.readFileSync(absolute);
        after = fs.statSync(absolute);
      } catch (error) {
        if (isMissingFileError(error)) return null;
        throw error;
      }
      if (
        after.isFile() &&
        before.mtimeMs === after.mtimeMs &&
        before.ctimeMs === after.ctimeMs &&
        before.size === after.size &&
        bytes.length === after.size
      ) {
        const hash = createHash("sha256").update(bytes).digest("hex");
        this.hashes.remember(absolute, after, hash);
        const binary = !isTextVaultPath(normalized);
        return {
          content: binary ? bytes.toString("base64") : bytes.toString("utf8"),
          encoding: binary ? "base64" : "utf8",
          hash,
          mtime: Math.round(after.mtimeMs),
        };
      }
    }
    throw new Error(`file changed while reading: ${relative}`);
  }

  async readForTransferAsync(
    relative: string,
    includeAttachments = false
  ): Promise<{ content: string; encoding: "utf8" | "base64"; hash: string; mtime: number } | null> {
    this.assertWritable(relative);
    const normalized = relative.replace(/\\/g, "/");
    if (!isSyncableVaultPath(normalized)) return null;
    if (!includeAttachments && !isTextVaultPath(normalized)) return null;
    const absolute = this.resolve(relative);
    for (let attempt = 0; attempt < 2; attempt++) {
      let before: fs.Stats;
      let bytes: Buffer;
      let after: fs.Stats;
      try {
        before = await fs.promises.stat(absolute);
        if (!before.isFile()) return null;
        if (before.size > MAX_TRANSFER_FILE_BYTES) {
          throw new Error(`file exceeds transfer limit: ${relative}`);
        }
        bytes = await fs.promises.readFile(absolute);
        after = await fs.promises.stat(absolute);
      } catch (error) {
        if (isMissingFileError(error)) return null;
        throw error;
      }
      if (
        after.isFile() &&
        before.mtimeMs === after.mtimeMs &&
        before.ctimeMs === after.ctimeMs &&
        before.size === after.size &&
        bytes.length === after.size
      ) {
        const hash = createHash("sha256").update(bytes).digest("hex");
        this.hashes.remember(absolute, after, hash);
        const binary = !isTextVaultPath(normalized);
        return {
          content: binary ? bytes.toString("base64") : bytes.toString("utf8"),
          encoding: binary ? "base64" : "utf8",
          hash,
          mtime: Math.round(after.mtimeMs),
        };
      }
    }
    throw new Error(`file changed while reading: ${relative}`);
  }

  hash(relative: string): string | null {
    this.assertWritable(relative);
    const absolute = this.resolve(relative);
    let stat: fs.Stats;
    try {
      stat = fs.statSync(absolute);
    } catch (error) {
      if (isMissingFileError(error)) return null;
      throw error;
    }
    if (!stat.isFile()) return null;
    if (stat.size > MAX_TRANSFER_FILE_BYTES) {
      throw new Error(`file exceeds transfer limit: ${relative}`);
    }
    return this.hashes.hash(absolute, stat);
  }

  async hashAsync(relative: string): Promise<string | null> {
    this.assertWritable(relative);
    const absolute = this.resolve(relative);
    try {
      const stat = await fs.promises.stat(absolute);
      if (!stat.isFile()) return null;
      if (stat.size > MAX_TRANSFER_FILE_BYTES) {
        throw new Error(`file exceeds transfer limit: ${relative}`);
      }
      return await this.hashes.hashAsync(absolute, stat);
    } catch (error) {
      if (isMissingFileError(error)) return null;
      throw error;
    }
  }

  writeAtomic(relative: string, content: string | Buffer, mtime?: number): void {
    this.assertWritable(relative);
    const abs = this.resolve(relative);
    ensureSafeDirectory(this.root, path.dirname(abs), "sync");
    const temporary = path.join(path.dirname(abs), `.flareins-${Date.now()}-${Math.random().toString(16).slice(2)}.tmp`);
    try {
      fs.writeFileSync(temporary, content);
      replaceFileSync(temporary, abs);
      if (mtime !== undefined && Number.isFinite(mtime) && mtime >= 0) {
        const seconds = mtime / 1000;
        try {
          fs.utimesSync(abs, seconds, seconds);
        } catch {
          // Timestamp fidelity is optional; the verified file content is authoritative.
        }
      }
      this.hashes.delete(abs);
    } catch (error) {
      try { fs.unlinkSync(temporary); } catch {}
      throw error;
    }
  }

  async writeAtomicAsync(relative: string, content: string | Buffer, mtime?: number): Promise<void> {
    this.assertWritable(relative);
    const abs = this.resolve(relative);
    ensureSafeDirectory(this.root, path.dirname(abs), "sync");
    const temporary = path.join(path.dirname(abs), `.flareins-${Date.now()}-${Math.random().toString(16).slice(2)}.tmp`);
    try {
      await fs.promises.writeFile(temporary, content);
      replaceFileSync(temporary, abs);
      if (mtime !== undefined && Number.isFinite(mtime) && mtime >= 0) {
        const seconds = mtime / 1000;
        try {
          await fs.promises.utimes(abs, seconds, seconds);
        } catch {
          // Timestamp fidelity is optional; the verified file content is authoritative.
        }
      }
      this.hashes.delete(abs);
    } catch (error) {
      try { await fs.promises.unlink(temporary); } catch {}
      throw error;
    }
  }

  writeConflict(relative: string, content: string | Buffer, device: string, mtime?: number): string {
    return this.conflicts.write(relative, content, device, mtime);
  }

  async writeConflictAsync(relative: string, content: string | Buffer, device: string, mtime?: number): Promise<string> {
    return await this.conflicts.writeAsync(relative, content, device, mtime);
  }

  /** Converts legacy conflict Markdown copies into JSON and removes the originals. */
  migrateConflictCopies(): { converted: number; failed: number } {
    return this.conflicts.migrate();
  }

  deleteWithBackup(relative: string): void {
    this.trash.delete(relative);
  }

  async deleteWithBackupAsync(relative: string): Promise<void> {
    await this.trash.deleteAsync(relative);
  }

  async renameWithBackupAsync(from: string, to: string): Promise<void> {
    await this.trash.renameAsync(from, to);
  }

  private resolve(relative: string): string {
    const abs = path.resolve(this.root, relative);
    assertNoSymbolicLinks(this.root, abs, "sync");
    return abs;
  }

  private assertWritable(relative: string): void {
    const normalized = relative.replace(/\\/g, "/");
    // Conflict payloads live in the hidden store, never in the synced tree.
    if (normalized.startsWith(".flareins/conflicts/")) {
      if (!isSafeVaultPath(normalized)) throw new Error("path outside writable sync scope");
      return;
    }
    if (!isSyncableVaultPath(normalized)) {
      throw new Error("path outside writable sync scope");
    }
  }

}
