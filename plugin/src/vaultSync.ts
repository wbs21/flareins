import fs from "node:fs";
import path from "node:path";
import { createHash } from "node:crypto";
import type { FileEntry } from "./protocol.js";
import {
  assertNoSymbolicLinks,
  ensureSafeDirectory,
  replaceFileSync,
  safeExistingDirectory,
} from "./pathSafety.js";
import {
  isSafeVaultPath,
  isSyncableVaultPath,
  isTextVaultPath,
} from "./vaultPolicy.js";

interface HashedFile extends FileEntry {
  absolute: string;
  binary: boolean;
  size: number;
}

export const MAX_TRANSFER_FILE_BYTES = 64 * 1024 * 1024;

const CONFLICT_TYPE = "flareins-conflict";
const CONFLICT_NAME = /-conflict-\d{8}-\d{6}/;

function isConflictCopy(absolute: string): boolean {
  try {
    return JSON.parse(fs.readFileSync(absolute, "utf8")).type === CONFLICT_TYPE;
  } catch {
    return false;
  }
}

async function isConflictCopyAsync(absolute: string): Promise<boolean> {
  try {
    return JSON.parse(await fs.promises.readFile(absolute, "utf8")).type === CONFLICT_TYPE;
  } catch {
    return false;
  }
}

interface CachedHash {
  mtimeMs: number;
  ctimeMs: number;
  size: number;
  hash: string;
}

/** Reads the Obsidian vault as the source of truth for LAN sync. */
export class VaultSync {
  private readonly hashCache = new Map<string, CachedHash>();

  constructor(private readonly root: string) {}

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
        if (isMissing(error)) continue;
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
            const cached = this.hashCache.get(abs);
            const hash = cached &&
              cached.mtimeMs === stat.mtimeMs &&
              cached.ctimeMs === stat.ctimeMs &&
              cached.size === stat.size
              ? cached.hash
              : hashFile(abs);
            this.hashCache.set(abs, {
              mtimeMs: stat.mtimeMs,
              ctimeMs: stat.ctimeMs,
              size: stat.size,
              hash,
            });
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
            if (!isMissing(error)) throw error;
          }
        }
      }
    }
    for (const cachedPath of this.hashCache.keys()) {
      if (!seen.has(cachedPath)) this.hashCache.delete(cachedPath);
    }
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
        if (isMissing(error)) continue;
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
          const cached = this.hashCache.get(abs);
          const hash = cached &&
            cached.mtimeMs === stat.mtimeMs &&
            cached.ctimeMs === stat.ctimeMs &&
            cached.size === stat.size
            ? cached.hash
            : await hashFileAsync(abs);
          this.hashCache.set(abs, {
            mtimeMs: stat.mtimeMs,
            ctimeMs: stat.ctimeMs,
            size: stat.size,
            hash,
          });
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
          if (!isMissing(error)) throw error;
        }
      }
    }
    for (const cachedPath of this.hashCache.keys()) {
      if (!seen.has(cachedPath)) this.hashCache.delete(cachedPath);
    }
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
        if (isMissing(error)) return null;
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
        this.hashCache.set(absolute, {
          mtimeMs: after.mtimeMs,
          ctimeMs: after.ctimeMs,
          size: after.size,
          hash,
        });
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
        if (isMissing(error)) return null;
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
        this.hashCache.set(absolute, {
          mtimeMs: after.mtimeMs,
          ctimeMs: after.ctimeMs,
          size: after.size,
          hash,
        });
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
    if (!fs.existsSync(absolute) || !fs.statSync(absolute).isFile()) return null;
    const stat = fs.statSync(absolute);
    const hash = hashFile(absolute);
    this.hashCache.set(absolute, {
      mtimeMs: stat.mtimeMs,
      ctimeMs: stat.ctimeMs,
      size: stat.size,
      hash,
    });
    return hash;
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
      const hash = await hashFileAsync(absolute);
      this.hashCache.set(absolute, {
        mtimeMs: stat.mtimeMs,
        ctimeMs: stat.ctimeMs,
        size: stat.size,
        hash,
      });
      return hash;
    } catch (error) {
      if (isMissing(error)) return null;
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
      this.hashCache.delete(abs);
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
      this.hashCache.delete(abs);
    } catch (error) {
      try { await fs.promises.unlink(temporary); } catch {}
      throw error;
    }
  }

  private conflictCopy(relative: string, content: string | Buffer, device: string, mtime: number | undefined) {
    const slash = relative.lastIndexOf("/");
    const directory = slash >= 0 ? relative.slice(0, slash + 1) : "";
    const name = relative.slice(slash + 1);
    const dot = name.lastIndexOf(".");
    const stem = dot > 0 ? name.slice(0, dot) : name;
    const stamp = new Date(mtime ?? Date.now()).toISOString().replace(/[-:]/g, "").slice(0, 15).replace("T", "-");
    let conflictPath = `.flareins/conflicts/${directory}${stem}-conflict-${stamp}.json`;
    let suffix = 2;
    while (fs.existsSync(this.resolve(conflictPath))) {
      conflictPath = `.flareins/conflicts/${directory}${stem}-conflict-${stamp}-${suffix++}.json`;
    }
    const encoding = relative.toLowerCase().endsWith(".md") ? "utf8" : "base64";
    const payload = JSON.stringify({
      type: "flareins-conflict",
      sourcePath: relative,
      createdAt: mtime ?? Date.now(),
      side: "remote",
      kind: "conflict",
      device,
      encoding,
      content: encoding === "utf8"
        ? (typeof content === "string" ? content : content.toString("utf8"))
        : (typeof content === "string" ? Buffer.from(content, "utf8").toString("base64") : content.toString("base64")),
    });
    return { conflictPath, payload };
  }

  writeConflict(relative: string, content: string | Buffer, device: string, mtime?: number): string {
    const { conflictPath, payload } = this.conflictCopy(relative, content, device, mtime);
    this.writeAtomic(conflictPath, payload, mtime);
    this.pruneConflictCopies(relative);
    return conflictPath;
  }

  async writeConflictAsync(relative: string, content: string | Buffer, device: string, mtime?: number): Promise<string> {
    const { conflictPath, payload } = this.conflictCopy(relative, content, device, mtime);
    await this.writeAtomicAsync(conflictPath, payload, mtime);
    this.pruneConflictCopies(relative);
    return conflictPath;
  }

  /** Keeps the newest conflict copies per source so a replaying client cannot fill the disk. */
  private pruneConflictCopies(relative: string): void {
    try {
      const slash = relative.lastIndexOf("/");
      const directory = slash >= 0 ? relative.slice(0, slash) : ".";
      const name = relative.slice(slash + 1);
      const dot = name.lastIndexOf(".");
      const stem = dot > 0 ? name.slice(0, dot) : name;
      const sourceDirectory = directory === "." ? "" : `${directory}/`;
      const absoluteDirectory = this.resolve(`.flareins/conflicts/${sourceDirectory}`);
      const prefix = `${stem}-conflict-`;
      const candidates = fs.readdirSync(absoluteDirectory)
        .filter((name) => name.startsWith(prefix) && name.endsWith(".json"))
        .sort()
        .reverse();
      for (const stale of candidates.slice(20)) {
        try { fs.unlinkSync(path.join(absoluteDirectory, stale)); } catch {}
      }
    } catch {
      // Retention cleanup must never fail the upload that created the conflict.
    }
  }

  /** Converts legacy conflict Markdown copies into JSON and removes the originals. */
  migrateConflictCopies(): { converted: number; failed: number } {
    let converted = 0;
    let failed = 0;
    const legacy = /-conflict-(?:mobile-[0-9]{8}-[0-9]{6}|[A-Za-z0-9_-]+-[0-9]{8}T[0-9]{6}(?:\d+)?Z?)(?:-\d+)?(?=\.[^./]+$)/;
    const walk = (directory: string): void => {
      let entries: fs.Dirent[];
      try {
        entries = fs.readdirSync(directory, { withFileTypes: true });
      } catch {
        return;
      }
      for (const entry of entries) {
        if (entry.name.startsWith(".")) continue;
        const absolute = path.join(directory, entry.name);
        if (entry.isDirectory()) {
          walk(absolute);
          continue;
        }
        if (!entry.isFile() || !entry.name.toLowerCase().endsWith(".md")) continue;
        const relative = path.relative(this.root, absolute).split(path.sep).join("/");
        const match = legacy.exec(relative);
        if (!match) continue;
        try {
          const sourcePath = relative.replace(match[0], "");
          const content = fs.readFileSync(absolute);
          const target = this.conflictCopy(sourcePath, content, "migration", fs.statSync(absolute).mtimeMs);
          const targetFile = this.resolve(target.conflictPath);
          ensureSafeDirectory(this.root, path.dirname(targetFile), "conflict");
          fs.writeFileSync(targetFile, target.payload, "utf8");
          fs.unlinkSync(absolute);
          converted++;
        } catch {
          failed++;
        }
      }
    };
    walk(this.root);
    return { converted, failed };
  }

  deleteWithBackup(relative: string): void {
    this.assertWritable(relative);
    const absolute = this.resolve(relative);
    if (!fs.existsSync(absolute)) return;
    this.hashCache.delete(absolute);
    const stamp = new Date().toISOString().replace(/[-:]/g, "").replace(/\..+/, "");
    let backup = path.join(this.root, ".flareins", "sync-trash", stamp, relative);
    let suffix = 2;
    while (fs.existsSync(backup)) {
      backup = path.join(this.root, ".flareins", "sync-trash", `${stamp}-${suffix++}`, relative);
    }
    ensureSafeDirectory(this.root, path.dirname(backup), "sync backup");
    try {
      fs.renameSync(absolute, backup);
    } catch {
      fs.copyFileSync(absolute, backup);
      fs.unlinkSync(absolute);
    }
    this.pruneSyncTrash();
  }

  async deleteWithBackupAsync(relative: string): Promise<void> {
    this.assertWritable(relative);
    const absolute = this.resolve(relative);
    try {
      await fs.promises.access(absolute);
    } catch (error) {
      if (isMissing(error)) return;
      throw error;
    }
    this.hashCache.delete(absolute);
    const stamp = new Date().toISOString().replace(/[-:]/g, "").replace(/\..+/, "");
    let backup = path.join(this.root, ".flareins", "sync-trash", stamp, relative);
    let suffix = 2;
    while (fs.existsSync(backup)) {
      backup = path.join(this.root, ".flareins", "sync-trash", `${stamp}-${suffix++}`, relative);
    }
    ensureSafeDirectory(this.root, path.dirname(backup), "sync backup");
    try {
      await fs.promises.rename(absolute, backup);
    } catch {
      await fs.promises.copyFile(absolute, backup);
      await fs.promises.unlink(absolute);
    }
    this.pruneSyncTrash();
  }

  async renameWithBackupAsync(from: string, to: string): Promise<void> {
    this.assertWritable(from);
    this.assertWritable(to);
    const source = this.resolve(from);
    const target = this.resolve(to);
    let sourceStat: fs.Stats;
    try {
      sourceStat = await fs.promises.lstat(source);
    } catch (error) {
      if (isMissing(error)) return;
      throw error;
    }
    if (!sourceStat.isFile()) throw new Error("rename source is not a regular file");
    if (fs.existsSync(target)) {
      const targetStat = await fs.promises.lstat(target);
      if (!targetStat.isFile()) throw new Error("rename target is not a regular file");
      const stamp = new Date().toISOString().replace(/[-:]/g, "").replace(/\..+/, "");
      const backup = path.join(this.root, ".flareins", "sync-trash", `${stamp}-rename`, to);
      ensureSafeDirectory(this.root, path.dirname(backup), "rename backup");
      await fs.promises.rename(target, backup);
    }
    await fs.promises.mkdir(path.dirname(target), { recursive: true });
    await fs.promises.rename(source, target);
    this.hashCache.delete(source);
    this.hashCache.delete(target);
    this.pruneSyncTrash();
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

  private pruneSyncTrash(): void {
    try {
      const root = path.join(this.root, ".flareins", "sync-trash");
      if (!safeExistingDirectory(this.root, root, "sync trash")) return;
      const directories = fs.readdirSync(root, { withFileTypes: true })
        .filter((entry) => entry.isDirectory())
        .map((entry) => path.join(root, entry.name))
        .sort((a, b) => path.basename(b).localeCompare(path.basename(a)));
      for (const directory of directories.slice(10)) {
        try {
          assertNoSymbolicLinks(this.root, directory, "sync trash");
          fs.rmSync(directory, { recursive: true, force: true });
        } catch {}
      }
    } catch {
      // Retention cleanup must never turn a successful file delete into an error.
    }
  }
}

function isMissing(error: unknown): boolean {
  return typeof error === "object" && error !== null && "code" in error &&
    (error as NodeJS.ErrnoException).code === "ENOENT";
}

function hashFile(absolute: string): string {
  const hash = createHash("sha256");
  const fd = fs.openSync(absolute, "r");
  const buffer = Buffer.allocUnsafe(64 * 1024);
  try {
    while (true) {
      const read = fs.readSync(fd, buffer, 0, buffer.length, null);
      if (read <= 0) break;
      hash.update(buffer.subarray(0, read));
    }
  } finally {
    fs.closeSync(fd);
  }
  return hash.digest("hex");
}

async function hashFileAsync(absolute: string): Promise<string> {
  const hash = createHash("sha256");
  const handle = await fs.promises.open(absolute, "r");
  const buffer = Buffer.allocUnsafe(64 * 1024);
  let position = 0;
  try {
    while (true) {
      const { bytesRead } = await handle.read(buffer, 0, buffer.length, position);
      if (bytesRead <= 0) break;
      hash.update(buffer.subarray(0, bytesRead));
      position += bytesRead;
    }
  } finally {
    await handle.close();
  }
  return hash.digest("hex");
}
