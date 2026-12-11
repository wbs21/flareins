import fs from "node:fs";
import path from "node:path";
import { createHash, randomBytes } from "node:crypto";
import {
  assertRegularFile,
  ensureSafeDirectory,
  safeExistingDirectory,
} from "./pathSafety.js";
import {
  MAX_RECOVERY_PATH_BYTES,
  RecoveryMetadataStore,
} from "./recoveryMetadata.js";
import {
  isRecoverySnapshotName,
  MAX_RECOVERY_PAGE,
  MAX_RECOVERY_SNAPSHOT_BYTES,
  RECOVERY_ID_PATTERN,
} from "./recoveryLimits.js";
import {
  compareSnapshotsNewestFirst,
  type HistoryEntry,
  normalizeRecoveryTimestamp,
  readHistoryEntry,
  readHistoryEntryAsync,
} from "./recoveryEntries.js";
import { type RecoveryUsage, RecoveryStorage } from "./recoveryStorage.js";

export {
  MAX_RECOVERY_PATHS,
  MAX_RECOVERY_SNAPSHOT_BYTES,
  MAX_RECOVERY_TOTAL_BYTES,
} from "./recoveryLimits.js";
export type { HistoryEntry } from "./recoveryEntries.js";
export type { RecoveryUsage } from "./recoveryStorage.js";

/** Bounded recovery snapshots stored in `.flareins/recovery`, compatible with the mobile app. */
export class RecoveryStore {
  private readonly root: string;
  private readonly vaultRoot: string;
  private readonly metadata: RecoveryMetadataStore;
  private readonly storage: RecoveryStorage;

  constructor(vaultRoot: string) {
    this.vaultRoot = path.resolve(vaultRoot);
    this.root = path.join(this.vaultRoot, ".flareins", "recovery");
    ensureSafeDirectory(this.vaultRoot, this.root, "recovery");
    this.metadata = new RecoveryMetadataStore(this.vaultRoot);
    this.storage = new RecoveryStorage({
      vaultRoot: this.vaultRoot,
      root: this.root,
      metadata: this.metadata,
      normalizePath: (relative) => this.normalize(relative),
    });
  }

  paths(): string[] {
    if (!safeExistingDirectory(this.vaultRoot, this.root, "recovery")) return [];
    const result = new Set<string>();
    for (const entry of fs.readdirSync(this.root, { withFileTypes: true })) {
      if (!entry.isDirectory()) continue;
      try {
        const directory = path.join(this.root, entry.name);
        if (!fs.readdirSync(directory).some(isRecoverySnapshotName)) continue;
        const value = this.metadata.readPath(directory);
        if (value) result.add(this.normalize(value));
      } catch {
        // Older snapshots may predate path metadata.
      }
    }
    return [...result].sort();
  }

  async pathsAsync(): Promise<string[]> {
    if (!safeExistingDirectory(this.vaultRoot, this.root, "recovery")) return [];
    const result = new Set<string>();
    for (const entry of await fs.promises.readdir(this.root, { withFileTypes: true })) {
      if (!entry.isDirectory()) continue;
      try {
        const directory = path.join(this.root, entry.name);
        if (!(await fs.promises.readdir(directory)).some(isRecoverySnapshotName)) continue;
        const value = await this.metadata.readPathAsync(directory);
        if (value) result.add(this.normalize(value));
      } catch {
        // Older snapshots may predate path metadata.
      }
    }
    return [...result].sort();
  }

  /** Reports total recovery storage and known paths for quota enforcement. */
  async usageAsync(): Promise<RecoveryUsage> {
    return await this.storage.usageAsync();
  }

  normalizePath(relative: string): string {
    return this.normalize(relative);
  }

  list(relative: string, limit = MAX_RECOVERY_PAGE): HistoryEntry[] {
    this.storage.purgeExpired();
    const directory = this.directory(relative);
    if (!safeExistingDirectory(this.vaultRoot, directory, "recovery")) return [];
    const entries: HistoryEntry[] = [];
    const pageSize = Math.min(Math.max(limit, 1), MAX_RECOVERY_PAGE);
    for (const id of this.storage.ids(directory)
      .sort(compareSnapshotsNewestFirst)
      .slice(0, pageSize)) {
      try {
        entries.push(readHistoryEntry(this.vaultRoot, directory, id, relative, this.metadata));
      } catch {
        // One damaged snapshot must not hide the other valid recovery points.
      }
    }
    return entries;
  }

  async listAsync(relative: string, limit = MAX_RECOVERY_PAGE): Promise<HistoryEntry[]> {
    await this.storage.purgeExpiredAsync();
    const directory = this.directory(relative);
    if (!safeExistingDirectory(this.vaultRoot, directory, "recovery")) return [];
    const entries: HistoryEntry[] = [];
    const pageSize = Math.min(Math.max(limit, 1), MAX_RECOVERY_PAGE);
    const ids = (await this.storage.idsAsync(directory))
      .sort(compareSnapshotsNewestFirst)
      .slice(0, pageSize);
    for (const id of ids) {
      try {
        entries.push(await readHistoryEntryAsync(this.vaultRoot, directory, id, relative, this.metadata));
      } catch {
        // One damaged snapshot must not hide the other valid recovery points.
      }
    }
    return entries;
  }

  read(relative: string, id: string): string {
    if (!RECOVERY_ID_PATTERN.test(id)) throw new Error("invalid recovery id");
    const file = path.join(this.directory(relative), `${id}.md`);
    let stat: fs.Stats;
    try {
      stat = assertRegularFile(this.vaultRoot, file, "recovery");
    } catch (error) {
      if (typeof error === "object" && error !== null && "code" in error &&
        (error as NodeJS.ErrnoException).code === "ENOENT") {
        throw new Error(`missing recovery snapshot: ${id}`);
      }
      throw error;
    }
    if (stat.size > MAX_RECOVERY_SNAPSHOT_BYTES) {
      throw new Error("recovery snapshot exceeds size limit");
    }
    return fs.readFileSync(file, "utf8");
  }

  async readAsync(relative: string, id: string): Promise<string> {
    if (!RECOVERY_ID_PATTERN.test(id)) throw new Error("invalid recovery id");
    const file = path.join(this.directory(relative), `${id}.md`);
    let stat: fs.Stats;
    try {
      stat = assertRegularFile(this.vaultRoot, file, "recovery");
    } catch (error) {
      if (typeof error === "object" && error !== null && "code" in error &&
        (error as NodeJS.ErrnoException).code === "ENOENT") {
        throw new Error(`missing recovery snapshot: ${id}`);
      }
      throw error;
    }
    if (stat.size > MAX_RECOVERY_SNAPSHOT_BYTES) {
      throw new Error("recovery snapshot exceeds size limit");
    }
    return fs.promises.readFile(file, "utf8");
  }

  import(
    relative: string,
    content: string,
    createdAt: number,
    device?: string,
    sourceId?: string
  ): HistoryEntry {
    if (!content.trim()) throw new Error("empty recovery snapshot");
    if (Buffer.byteLength(content, "utf8") > MAX_RECOVERY_SNAPSHOT_BYTES) {
      throw new Error("recovery snapshot exceeds size limit");
    }
    const timestamp = normalizeRecoveryTimestamp(createdAt);
    this.storage.purgeExpired();
    const normalized = this.normalize(relative);
    const directory = this.directory(normalized);
    ensureSafeDirectory(this.vaultRoot, directory, "recovery");
    const hash = this.hash(content);
    let duplicate: string | undefined;
    for (const id of this.storage.ids(directory)) {
      try {
        if (this.hash(this.read(normalized, id)) !== hash) continue;
        duplicate = id;
        break;
      } catch {
        // Ignore damaged snapshots while checking for an equivalent copy.
      }
    }
    if (duplicate) {
      this.metadata.writePath(directory, normalized);
      try { this.metadata.ensure(directory, duplicate, hash); } catch {}
      return readHistoryEntry(this.vaultRoot, directory, duplicate, normalized, this.metadata);
    }

    let id = `${timestamp}_${randomBytes(4).toString("hex")}`;
    while (fs.existsSync(path.join(directory, `${id}.md`))) {
      id = `${timestamp}_${randomBytes(4).toString("hex")}`;
    }
    const target = path.join(directory, `${id}.md`);
    const temporary = path.join(directory, `.${randomBytes(8).toString("hex")}.tmp`);
    try {
      fs.writeFileSync(temporary, content, "utf8");
      fs.renameSync(temporary, target);
      this.metadata.write(directory, id, device, sourceId, hash);
      this.metadata.writePath(directory, normalized);
    } catch (error) {
      try { fs.unlinkSync(temporary); } catch {}
      try { fs.unlinkSync(target); } catch {}
      try { fs.unlinkSync(path.join(directory, `${id}.json`)); } catch {}
      throw error;
    }
    this.storage.trim(directory);
    return readHistoryEntry(this.vaultRoot, directory, id, normalized, this.metadata);
  }

  async importAsync(
    relative: string,
    content: string,
    createdAt: number,
    device?: string,
    sourceId?: string,
    purge = true
  ): Promise<HistoryEntry> {
    if (!content.trim()) throw new Error("empty recovery snapshot");
    if (Buffer.byteLength(content, "utf8") > MAX_RECOVERY_SNAPSHOT_BYTES) {
      throw new Error("recovery snapshot exceeds size limit");
    }
    const timestamp = normalizeRecoveryTimestamp(createdAt);
    if (purge) await this.storage.purgeExpiredAsync();
    const normalized = this.normalize(relative);
    const directory = this.directory(normalized);
    ensureSafeDirectory(this.vaultRoot, directory, "recovery");
    const hash = this.hash(content);
    let duplicate: string | undefined;
    for (const id of await this.storage.idsAsync(directory)) {
      try {
        if (this.hash(await this.readAsync(normalized, id)) !== hash) continue;
        duplicate = id;
        break;
      } catch {
        // Ignore damaged snapshots while checking for an equivalent copy.
      }
    }
    if (duplicate) {
      await this.metadata.writePathAsync(directory, normalized);
      try { await this.metadata.ensureAsync(directory, duplicate, hash); } catch {}
      return await readHistoryEntryAsync(this.vaultRoot, directory, duplicate, normalized, this.metadata);
    }

    let id = `${timestamp}_${randomBytes(4).toString("hex")}`;
    while (fs.existsSync(path.join(directory, `${id}.md`))) {
      id = `${timestamp}_${randomBytes(4).toString("hex")}`;
    }
    const target = path.join(directory, `${id}.md`);
    const temporary = path.join(directory, `.${randomBytes(8).toString("hex")}.tmp`);
    try {
      await fs.promises.writeFile(temporary, content, "utf8");
      await fs.promises.rename(temporary, target);
      await this.metadata.writeAsync(directory, id, device, sourceId, hash);
      await this.metadata.writePathAsync(directory, normalized);
    } catch (error) {
      try { await fs.promises.unlink(temporary); } catch {}
      try { await fs.promises.unlink(target); } catch {}
      try { await fs.promises.unlink(path.join(directory, `${id}.json`)); } catch {}
      throw error;
    }
    await this.storage.trimAsync(directory);
    return await readHistoryEntryAsync(this.vaultRoot, directory, id, normalized, this.metadata);
  }

  async purgeExpiredAsync(now = Date.now()): Promise<void> {
    await this.storage.purgeExpiredAsync(now);
  }

  purgeExpired(now = Date.now()): void {
    this.storage.purgeExpired(now);
  }

  private normalize(relative: string): string {
    const clean = relative.replace(/\\/g, "/").trim();
    const parts = clean.split("/").filter(Boolean);
    if (
      !clean ||
      clean.startsWith("/") ||
      /^[A-Za-z]:/.test(clean) ||
      !clean.endsWith(".md") ||
      Buffer.byteLength(clean, "utf8") > MAX_RECOVERY_PATH_BYTES ||
      parts.some((part) => part === ".." || part === "." || part.startsWith("."))
    ) {
      throw new Error("invalid recovery path");
    }
    return parts.join("/");
  }

  private directory(relative: string): string {
    return path.join(this.root, this.hash(this.normalize(relative)));
  }

  private hash(value: string | Buffer): string {
    return createHash("sha256").update(value).digest("hex");
  }
}
