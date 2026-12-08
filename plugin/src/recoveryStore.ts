import fs from "node:fs";
import path from "node:path";
import { createHash, randomBytes } from "node:crypto";
import {
  assertRegularFile,
  ensureSafeDirectory,
  replaceFileSync,
  safeExistingDirectory,
} from "./pathSafety.js";

const ID_PATTERN = /^\d+_[a-f0-9]{8}$/;
const RETENTION_MS = 7 * 24 * 60 * 60 * 1000;
const MAX_PER_PAGE = 20;
const PATH_FILE = "path.txt";
const MAX_PATH_BYTES = 4 * 1024;
const MAX_METADATA_BYTES = 64 * 1024;
export const MAX_RECOVERY_SNAPSHOT_BYTES = 2 * 1024 * 1024;
export const MAX_RECOVERY_PATHS = 256;
export const MAX_RECOVERY_TOTAL_BYTES = 256 * 1024 * 1024;

export interface RecoveryUsage {
  pathCount: number;
  bytes: number;
  paths: Set<string>;
}

export interface HistoryEntry {
  path: string;
  id: string;
  createdAt: number;
  size: number;
  hash: string;
  device?: string;
  sourceId?: string;
}

/** Bounded recovery snapshots stored in `.flareins/recovery`, compatible with the mobile app. */
export class RecoveryStore {
  private readonly root: string;
  private readonly vaultRoot: string;

  constructor(vaultRoot: string) {
    this.vaultRoot = path.resolve(vaultRoot);
    this.root = path.join(this.vaultRoot, ".flareins", "recovery");
    ensureSafeDirectory(this.vaultRoot, this.root, "recovery");
  }

  paths(): string[] {
    if (!safeExistingDirectory(this.vaultRoot, this.root, "recovery")) return [];
    const result = new Set<string>();
    for (const entry of fs.readdirSync(this.root, { withFileTypes: true })) {
      if (!entry.isDirectory()) continue;
      try {
        const directory = path.join(this.root, entry.name);
        if (!fs.readdirSync(directory).some((name) =>
          name.endsWith(".md") && ID_PATTERN.test(name.slice(0, -".md".length))
        )) {
          continue;
        }
        const pathFile = path.join(directory, PATH_FILE);
        const stat = assertRegularFile(this.vaultRoot, pathFile, "recovery");
        if (stat.size > MAX_PATH_BYTES) continue;
        const value = fs.readFileSync(pathFile, "utf8").trim();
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
        const names = await fs.promises.readdir(directory);
        if (!names.some((name) =>
          name.endsWith(".md") && ID_PATTERN.test(name.slice(0, -".md".length))
        )) {
          continue;
        }
        const pathFile = path.join(directory, PATH_FILE);
        const stat = assertRegularFile(this.vaultRoot, pathFile, "recovery");
        if (stat.size > MAX_PATH_BYTES) continue;
        const value = (await fs.promises.readFile(pathFile, "utf8")).trim();
        if (value) result.add(this.normalize(value));
      } catch {
        // Older snapshots may predate path metadata.
      }
    }
    return [...result].sort();
  }

  /** Reports total recovery storage and known paths for quota enforcement. */
  async usageAsync(): Promise<RecoveryUsage> {
    const usage: RecoveryUsage = { pathCount: 0, bytes: 0, paths: new Set<string>() };
    if (!safeExistingDirectory(this.vaultRoot, this.root, "recovery")) return usage;
    for (const entry of await fs.promises.readdir(this.root, { withFileTypes: true })) {
      if (!entry.isDirectory()) continue;
      const directory = path.join(this.root, entry.name);
      let files: fs.Dirent[];
      try {
        files = await fs.promises.readdir(directory, { withFileTypes: true });
      } catch {
        continue;
      }
      let hasSnapshot = false;
      for (const file of files) {
        if (!file.isFile()) continue;
        try {
          const stat = await fs.promises.stat(path.join(directory, file.name));
          usage.bytes += stat.size;
          if (file.name.endsWith(".md") && ID_PATTERN.test(file.name.slice(0, -".md".length))) {
            hasSnapshot = true;
          }
        } catch {
          // A concurrent purge may remove a file between readdir and stat.
        }
      }
      if (!hasSnapshot) continue;
      usage.pathCount++;
      try {
        const value = (await fs.promises.readFile(path.join(directory, PATH_FILE), "utf8")).trim();
        if (value) usage.paths.add(this.normalize(value));
      } catch {
        // Older snapshots may predate path metadata.
      }
    }
    return usage;
  }

  normalizePath(relative: string): string {
    return this.normalize(relative);
  }

  list(relative: string, limit = MAX_PER_PAGE): HistoryEntry[] {
    this.purgeExpired();
    const directory = this.directory(relative);
    if (!safeExistingDirectory(this.vaultRoot, directory, "recovery")) return [];
    const entries: HistoryEntry[] = [];
    for (const id of this.files(directory)
      .sort((a, b) => this.compareNewestFirst(a, b))
      .slice(0, Math.min(Math.max(limit, 1), MAX_PER_PAGE))) {
      try {
        entries.push(this.toEntry(directory, id, relative));
      } catch {
        // One damaged snapshot must not hide the other valid recovery points.
      }
    }
    return entries;
  }

  async listAsync(relative: string, limit = MAX_PER_PAGE): Promise<HistoryEntry[]> {
    await this.purgeExpiredAsync();
    const directory = this.directory(relative);
    if (!safeExistingDirectory(this.vaultRoot, directory, "recovery")) return [];
    const entries: HistoryEntry[] = [];
    const ids = (await this.filesAsync(directory))
      .sort((a, b) => this.compareNewestFirst(a, b))
      .slice(0, Math.min(Math.max(limit, 1), MAX_PER_PAGE));
    for (const id of ids) {
      try {
        entries.push(await this.toEntryAsync(directory, id, relative));
      } catch {
        // One damaged snapshot must not hide the other valid recovery points.
      }
    }
    return entries;
  }

  read(relative: string, id: string): string {
    if (!ID_PATTERN.test(id)) throw new Error("invalid recovery id");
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
    if (!ID_PATTERN.test(id)) throw new Error("invalid recovery id");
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
    const timestamp = normalizeTimestamp(createdAt);
    this.purgeExpired();
    const normalized = this.normalize(relative);
    const directory = this.directory(normalized);
    ensureSafeDirectory(this.vaultRoot, directory, "recovery");
    const hash = this.hash(content);
    let duplicate: string | undefined;
    for (const id of this.files(directory)) {
      try {
        if (this.hash(this.read(normalized, id)) !== hash) continue;
        duplicate = id;
        break;
      } catch {
        // Ignore damaged snapshots while checking for an equivalent copy.
      }
    }
    if (duplicate) {
      this.writePathFile(directory, normalized);
      try { this.ensureMetadata(directory, duplicate, hash); } catch {}
      return this.toEntry(directory, duplicate, normalized);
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
      this.writeMetadata(directory, id, device, sourceId, hash);
      this.writePathFile(directory, normalized);
    } catch (error) {
      try { fs.unlinkSync(temporary); } catch {}
      try { fs.unlinkSync(target); } catch {}
      try { fs.unlinkSync(path.join(directory, `${id}.json`)); } catch {}
      throw error;
    }
    this.trim(directory);
    return this.toEntry(directory, id, normalized);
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
    const timestamp = normalizeTimestamp(createdAt);
    if (purge) await this.purgeExpiredAsync();
    const normalized = this.normalize(relative);
    const directory = this.directory(normalized);
    ensureSafeDirectory(this.vaultRoot, directory, "recovery");
    const hash = this.hash(content);
    let duplicate: string | undefined;
    for (const id of await this.filesAsync(directory)) {
      try {
        if (this.hash(await this.readAsync(normalized, id)) !== hash) continue;
        duplicate = id;
        break;
      } catch {
        // Ignore damaged snapshots while checking for an equivalent copy.
      }
    }
    if (duplicate) {
      await this.writePathFileAsync(directory, normalized);
      try { await this.ensureMetadataAsync(directory, duplicate, hash); } catch {}
      return await this.toEntryAsync(directory, duplicate, normalized);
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
      await this.writeMetadataAsync(directory, id, device, sourceId, hash);
      await this.writePathFileAsync(directory, normalized);
    } catch (error) {
      try { await fs.promises.unlink(temporary); } catch {}
      try { await fs.promises.unlink(target); } catch {}
      try { await fs.promises.unlink(path.join(directory, `${id}.json`)); } catch {}
      throw error;
    }
    await this.trimAsync(directory);
    return await this.toEntryAsync(directory, id, normalized);
  }

  async purgeExpiredAsync(now = Date.now()): Promise<void> {
    if (!safeExistingDirectory(this.vaultRoot, this.root, "recovery")) return;
    const cutoff = now - RETENTION_MS;
    for (const entry of await fs.promises.readdir(this.root, { withFileTypes: true })) {
      if (!entry.isDirectory()) continue;
      const directory = path.join(this.root, entry.name);
      let files: fs.Dirent[];
      try {
        files = await fs.promises.readdir(directory, { withFileTypes: true });
      } catch {
        continue;
      }
      for (const file of files) {
        if (!file.isFile()) continue;
        const absolute = path.join(directory, file.name);
        try {
          const stat = await fs.promises.lstat(absolute);
          if (!stat.isFile()) continue;
          if (file.name.endsWith(".md") && stat.mtimeMs < cutoff) {
            await fs.promises.unlink(absolute);
          } else if (file.name.endsWith(".json")) {
            const id = file.name.slice(0, -".json".length);
            if (ID_PATTERN.test(id) && !fs.existsSync(path.join(directory, `${id}.md`))) {
              await fs.promises.unlink(absolute);
            }
          }
        } catch {}
      }
      try {
        const remaining = await fs.promises.readdir(directory);
        if (!remaining.some((name) =>
          name.endsWith(".md") && ID_PATTERN.test(name.slice(0, -".md".length))
        )) {
          try { await fs.promises.unlink(path.join(directory, PATH_FILE)); } catch {}
        }
        if ((await fs.promises.readdir(directory)).length === 0) await fs.promises.rmdir(directory);
      } catch {
        // Another process may have changed the directory while it was being pruned.
      }
    }
  }

  purgeExpired(now = Date.now()): void {
    if (!safeExistingDirectory(this.vaultRoot, this.root, "recovery")) return;
    const cutoff = now - RETENTION_MS;
    for (const entry of fs.readdirSync(this.root, { withFileTypes: true })) {
      if (!entry.isDirectory()) continue;
      const directory = path.join(this.root, entry.name);
      let files: fs.Dirent[];
      try {
        files = fs.readdirSync(directory, { withFileTypes: true });
      } catch {
        continue;
      }
      for (const file of files) {
        if (!file.isFile()) continue;
        const absolute = path.join(directory, file.name);
        try {
          const stat = fs.lstatSync(absolute);
          if (!stat.isFile()) continue;
          if (file.name.endsWith(".md") && stat.mtimeMs < cutoff) {
            fs.unlinkSync(absolute);
          } else if (file.name.endsWith(".json")) {
            const id = file.name.slice(0, -".json".length);
            if (ID_PATTERN.test(id) && !fs.existsSync(path.join(directory, `${id}.md`))) {
              fs.unlinkSync(absolute);
            }
          }
        } catch {}
      }
      try {
        const remaining = fs.readdirSync(directory);
        if (!remaining.some((name) =>
          name.endsWith(".md") && ID_PATTERN.test(name.slice(0, -".md".length))
        )) {
          try { fs.unlinkSync(path.join(directory, PATH_FILE)); } catch {}
        }
        if (fs.readdirSync(directory).length === 0) fs.rmdirSync(directory);
      } catch {
        // Another process may have changed the directory while it was being pruned.
      }
    }
  }

  private normalize(relative: string): string {
    const clean = relative.replace(/\\/g, "/").trim();
    const parts = clean.split("/").filter(Boolean);
    if (
      !clean ||
      clean.startsWith("/") ||
      /^[A-Za-z]:/.test(clean) ||
      !clean.endsWith(".md") ||
      Buffer.byteLength(clean, "utf8") > MAX_PATH_BYTES ||
      parts.some((part) => part === ".." || part === "." || part.startsWith("."))
    ) {
      throw new Error("invalid recovery path");
    }
    return parts.join("/");
  }

  private async filesAsync(directory: string): Promise<string[]> {
    if (!safeExistingDirectory(this.vaultRoot, directory, "recovery")) return [];
    return (await fs.promises.readdir(directory))
      .filter((name) => name.endsWith(".md") && ID_PATTERN.test(name.slice(0, -".md".length)))
      .map((name) => name.slice(0, -".md".length));
  }

  private async trimAsync(directory: string): Promise<void> {
    const excess = (await this.filesAsync(directory))
      .sort((a, b) => this.compareNewestFirst(a, b))
      .slice(MAX_PER_PAGE);
    for (const id of excess) {
      try { await fs.promises.unlink(path.join(directory, `${id}.md`)); } catch {}
      try { await fs.promises.unlink(path.join(directory, `${id}.json`)); } catch {}
    }
  }

  private async toEntryAsync(directory: string, id: string, relative: string): Promise<HistoryEntry> {
    const absolute = path.join(directory, `${id}.md`);
    const stat = assertRegularFile(this.vaultRoot, absolute, "recovery");
    if (stat.size > MAX_RECOVERY_SNAPSHOT_BYTES) {
      throw new Error("recovery snapshot exceeds size limit");
    }
    let metadata: Record<string, unknown> = {};
    try {
      const metadataFile = path.join(directory, `${id}.json`);
      const metadataStat = assertRegularFile(this.vaultRoot, metadataFile, "recovery metadata");
      if (metadataStat.size <= MAX_METADATA_BYTES) {
        metadata = JSON.parse(await fs.promises.readFile(metadataFile, "utf8")) as Record<string, unknown>;
      }
    } catch {}
    const declaredHash = typeof metadata.hash === "string" &&
      /^[a-f0-9]{64}$/.test(metadata.hash)
      ? metadata.hash
      : undefined;
    const declaredSize = Number.isSafeInteger(metadata.size) && metadata.size === stat.size
      ? metadata.size as number
      : undefined;
    const declaredMtime = typeof metadata.mtimeMs === "number" && metadata.mtimeMs === stat.mtimeMs
      ? metadata.mtimeMs
      : undefined;
    const declaredCtime = typeof metadata.ctimeMs === "number" && metadata.ctimeMs === stat.ctimeMs
      ? metadata.ctimeMs
      : undefined;
    let size: number;
    let hash: string;
    if (declaredHash && declaredSize !== undefined && declaredMtime !== undefined && declaredCtime !== undefined) {
      size = declaredSize;
      hash = declaredHash;
    } else {
      const content = await fs.promises.readFile(absolute, "utf8");
      size = Buffer.byteLength(content, "utf8");
      hash = this.hash(content);
    }
    return {
      path: relative,
      id,
      createdAt: this.idTimestamp(id) || stat.mtimeMs,
      size,
      hash,
      device: typeof metadata.device === "string" ? metadata.device : undefined,
      sourceId: typeof metadata.sourceId === "string" ? metadata.sourceId : undefined,
    };
  }

  private async writePathFileAsync(directory: string, normalized: string): Promise<void> {
    const target = path.join(directory, PATH_FILE);
    const temporary = path.join(directory, `.${randomBytes(8).toString("hex")}.path.tmp`);
    try {
      await fs.promises.writeFile(temporary, normalized, "utf8");
      replaceFileSync(temporary, target);
    } catch (error) {
      try { await fs.promises.unlink(temporary); } catch {}
      throw error;
    }
  }

  private async writeMetadataAsync(
    directory: string,
    id: string,
    device: string | undefined,
    sourceId: string | undefined,
    hash: string
  ): Promise<void> {
    const snapshot = path.join(directory, `${id}.md`);
    const stat = assertRegularFile(this.vaultRoot, snapshot, "recovery");
    const target = path.join(directory, `${id}.json`);
    const temporary = path.join(directory, `.${id}.${randomBytes(4).toString("hex")}.json.tmp`);
    try {
      await fs.promises.writeFile(
        temporary,
        JSON.stringify({
          device: optionalMetadata(device, 256),
          sourceId: optionalMetadata(sourceId, 256),
          hash,
          size: stat.size,
          mtimeMs: stat.mtimeMs,
          ctimeMs: stat.ctimeMs,
        }),
        "utf8"
      );
      replaceFileSync(temporary, target);
    } catch (error) {
      try { await fs.promises.unlink(temporary); } catch {}
      throw error;
    }
  }

  private async ensureMetadataAsync(directory: string, id: string, hash: string): Promise<void> {
    const metadataFile = path.join(directory, `${id}.json`);
    let metadata: Record<string, unknown> = {};
    try {
      const stat = assertRegularFile(this.vaultRoot, metadataFile, "recovery metadata");
      if (stat.size <= MAX_METADATA_BYTES) {
        metadata = JSON.parse(await fs.promises.readFile(metadataFile, "utf8")) as Record<string, unknown>;
      }
    } catch {}
    if (typeof metadata.hash === "string" && /^[a-f0-9]{64}$/.test(metadata.hash)) return;
    await this.writeMetadataAsync(
      directory,
      id,
      typeof metadata.device === "string" ? metadata.device : undefined,
      typeof metadata.sourceId === "string" ? metadata.sourceId : undefined,
      hash
    );
  }

  private directory(relative: string): string {
    return path.join(this.root, this.hash(this.normalize(relative)));
  }

  private files(directory: string): string[] {
    if (!safeExistingDirectory(this.vaultRoot, directory, "recovery")) return [];
    return fs.readdirSync(directory)
      .filter((name) => name.endsWith(".md") && ID_PATTERN.test(name.slice(0, -".md".length)))
      .map((name) => name.slice(0, -".md".length));
  }

  private trim(directory: string): void {
    const excess = this.files(directory)
      .sort((a, b) => this.compareNewestFirst(a, b))
      .slice(MAX_PER_PAGE);
    for (const id of excess) {
      try { fs.unlinkSync(path.join(directory, `${id}.md`)); } catch {}
      try { fs.unlinkSync(path.join(directory, `${id}.json`)); } catch {}
    }
  }

  private toEntry(directory: string, id: string, relative: string): HistoryEntry {
    const absolute = path.join(directory, `${id}.md`);
    const stat = assertRegularFile(this.vaultRoot, absolute, "recovery");
    if (stat.size > MAX_RECOVERY_SNAPSHOT_BYTES) {
      throw new Error("recovery snapshot exceeds size limit");
    }
    let metadata: Record<string, unknown> = {};
    try {
      const metadataFile = path.join(directory, `${id}.json`);
      const metadataStat = assertRegularFile(this.vaultRoot, metadataFile, "recovery metadata");
      if (metadataStat.size <= MAX_METADATA_BYTES) {
        metadata = JSON.parse(fs.readFileSync(metadataFile, "utf8")) as Record<string, unknown>;
      }
    } catch {}
    const declaredHash = typeof metadata.hash === "string" &&
      /^[a-f0-9]{64}$/.test(metadata.hash)
      ? metadata.hash
      : undefined;
    const declaredSize = Number.isSafeInteger(metadata.size) && metadata.size === stat.size
      ? metadata.size as number
      : undefined;
    const declaredMtime = typeof metadata.mtimeMs === "number" && metadata.mtimeMs === stat.mtimeMs
      ? metadata.mtimeMs
      : undefined;
    const declaredCtime = typeof metadata.ctimeMs === "number" && metadata.ctimeMs === stat.ctimeMs
      ? metadata.ctimeMs
      : undefined;
    let size: number;
    let hash: string;
    if (declaredHash && declaredSize !== undefined && declaredMtime !== undefined && declaredCtime !== undefined) {
      size = declaredSize;
      hash = declaredHash;
    } else {
      const content = fs.readFileSync(absolute, "utf8");
      size = Buffer.byteLength(content, "utf8");
      hash = this.hash(content);
    }
    return {
      path: relative,
      id,
      createdAt: this.idTimestamp(id) || stat.mtimeMs,
      size,
      hash,
      device: typeof metadata.device === "string" ? metadata.device : undefined,
      sourceId: typeof metadata.sourceId === "string" ? metadata.sourceId : undefined,
    };
  }

  private hash(value: string | Buffer): string {
    return createHash("sha256").update(value).digest("hex");
  }

  private idTimestamp(id: string): number {
    const timestamp = Number(id.split("_")[0]);
    return Number.isSafeInteger(timestamp) && timestamp >= 0 ? timestamp : 0;
  }

  private compareNewestFirst(a: string, b: string): number {
    return this.idTimestamp(b) - this.idTimestamp(a) || b.localeCompare(a);
  }

  private writePathFile(directory: string, normalized: string): void {
    const target = path.join(directory, PATH_FILE);
    const temporary = path.join(directory, `.${randomBytes(8).toString("hex")}.path.tmp`);
    try {
      fs.writeFileSync(temporary, normalized, "utf8");
      replaceFileSync(temporary, target);
    } catch (error) {
      try { fs.unlinkSync(temporary); } catch {}
      throw error;
    }
  }

  private writeMetadata(
    directory: string,
    id: string,
    device: string | undefined,
    sourceId: string | undefined,
    hash: string
  ): void {
    const snapshot = path.join(directory, `${id}.md`);
    const stat = assertRegularFile(this.vaultRoot, snapshot, "recovery");
    const target = path.join(directory, `${id}.json`);
    const temporary = path.join(directory, `.${id}.${randomBytes(4).toString("hex")}.json.tmp`);
    try {
      fs.writeFileSync(
        temporary,
        JSON.stringify({
          device: optionalMetadata(device, 256),
          sourceId: optionalMetadata(sourceId, 256),
          hash,
          size: stat.size,
          mtimeMs: stat.mtimeMs,
          ctimeMs: stat.ctimeMs,
        }),
        "utf8"
      );
      replaceFileSync(temporary, target);
    } catch (error) {
      try { fs.unlinkSync(temporary); } catch {}
      throw error;
    }
  }

  private ensureMetadata(directory: string, id: string, hash: string): void {
    const metadataFile = path.join(directory, `${id}.json`);
    let metadata: Record<string, unknown> = {};
    try {
      const stat = assertRegularFile(this.vaultRoot, metadataFile, "recovery metadata");
      if (stat.size <= MAX_METADATA_BYTES) {
        metadata = JSON.parse(fs.readFileSync(metadataFile, "utf8")) as Record<string, unknown>;
      }
    } catch {}
    if (typeof metadata.hash === "string" && /^[a-f0-9]{64}$/.test(metadata.hash)) return;
    this.writeMetadata(
      directory,
      id,
      typeof metadata.device === "string" ? metadata.device : undefined,
      typeof metadata.sourceId === "string" ? metadata.sourceId : undefined,
      hash
    );
  }
}

function normalizeTimestamp(value: number): number {
  if (!Number.isFinite(value) || value < 0 || value > Number.MAX_SAFE_INTEGER) {
    throw new Error("invalid recovery timestamp");
  }
  return Math.floor(value);
}

function optionalMetadata(value: string | undefined, maxLength: number): string | null {
  return typeof value === "string" ? value.slice(0, maxLength) : null;
}
