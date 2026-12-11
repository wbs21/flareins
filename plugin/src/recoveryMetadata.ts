import fs from "node:fs";
import path from "node:path";
import { randomBytes } from "node:crypto";
import { assertRegularFile, replaceFileSync } from "./pathSafety.js";

export const RECOVERY_PATH_FILE = "path.txt";
export const MAX_RECOVERY_PATH_BYTES = 4 * 1024;
export const MAX_RECOVERY_METADATA_BYTES = 64 * 1024;

export interface RecoverySnapshotMetadata {
  hash?: string;
  size?: number;
  device?: string;
  sourceId?: string;
  mtimeMs?: number;
  ctimeMs?: number;
}

export interface VerifiedSnapshotMetadata {
  hash: string;
  size: number;
}

/**
 * Reads and atomically replaces the small metadata files that accompany each
 * recovery snapshot. Malformed or inaccessible metadata is treated as absent.
 */
export class RecoveryMetadataStore {
  constructor(private readonly vaultRoot: string) {}

  readPath(directory: string): string | undefined {
    try {
      const file = path.join(directory, RECOVERY_PATH_FILE);
      const stat = assertRegularFile(this.vaultRoot, file, "recovery");
      if (stat.size > MAX_RECOVERY_PATH_BYTES) return undefined;
      return fs.readFileSync(file, "utf8").trim() || undefined;
    } catch {
      return undefined;
    }
  }

  async readPathAsync(directory: string): Promise<string | undefined> {
    try {
      const file = path.join(directory, RECOVERY_PATH_FILE);
      const stat = assertRegularFile(this.vaultRoot, file, "recovery");
      if (stat.size > MAX_RECOVERY_PATH_BYTES) return undefined;
      return (await fs.promises.readFile(file, "utf8")).trim() || undefined;
    } catch {
      return undefined;
    }
  }

  read(directory: string, id: string): RecoverySnapshotMetadata {
    try {
      const file = path.join(directory, `${id}.json`);
      const stat = assertRegularFile(this.vaultRoot, file, "recovery metadata");
      if (stat.size > MAX_RECOVERY_METADATA_BYTES) return {};
      return JSON.parse(fs.readFileSync(file, "utf8")) as RecoverySnapshotMetadata;
    } catch {
      return {};
    }
  }

  async readAsync(directory: string, id: string): Promise<RecoverySnapshotMetadata> {
    try {
      const file = path.join(directory, `${id}.json`);
      const stat = assertRegularFile(this.vaultRoot, file, "recovery metadata");
      if (stat.size > MAX_RECOVERY_METADATA_BYTES) return {};
      return JSON.parse(await fs.promises.readFile(file, "utf8")) as RecoverySnapshotMetadata;
    } catch {
      return {};
    }
  }

  writePath(directory: string, normalized: string): void {
    const target = path.join(directory, RECOVERY_PATH_FILE);
    const temporary = path.join(directory, `.${randomBytes(8).toString("hex")}.path.tmp`);
    try {
      fs.writeFileSync(temporary, normalized, "utf8");
      replaceFileSync(temporary, target);
    } catch (error) {
      try { fs.unlinkSync(temporary); } catch {}
      throw error;
    }
  }

  async writePathAsync(directory: string, normalized: string): Promise<void> {
    const target = path.join(directory, RECOVERY_PATH_FILE);
    const temporary = path.join(directory, `.${randomBytes(8).toString("hex")}.path.tmp`);
    try {
      await fs.promises.writeFile(temporary, normalized, "utf8");
      replaceFileSync(temporary, target);
    } catch (error) {
      try { await fs.promises.unlink(temporary); } catch {}
      throw error;
    }
  }

  write(
    directory: string,
    id: string,
    device: string | undefined,
    sourceId: string | undefined,
    hash: string,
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
        "utf8",
      );
      replaceFileSync(temporary, target);
    } catch (error) {
      try { fs.unlinkSync(temporary); } catch {}
      throw error;
    }
  }

  async writeAsync(
    directory: string,
    id: string,
    device: string | undefined,
    sourceId: string | undefined,
    hash: string,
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
        "utf8",
      );
      replaceFileSync(temporary, target);
    } catch (error) {
      try { await fs.promises.unlink(temporary); } catch {}
      throw error;
    }
  }

  ensure(directory: string, id: string, hash: string): void {
    const metadata = this.read(directory, id);
    if (isDeclaredHash(metadata.hash)) return;
    this.write(directory, id, metadata.device, metadata.sourceId, hash);
  }

  async ensureAsync(directory: string, id: string, hash: string): Promise<void> {
    const metadata = await this.readAsync(directory, id);
    if (isDeclaredHash(metadata.hash)) return;
    await this.writeAsync(directory, id, metadata.device, metadata.sourceId, hash);
  }
}

/** Accepts a metadata fingerprint only when every field matches the snapshot stat. */
export function verifiedSnapshotMetadata(
  metadata: RecoverySnapshotMetadata,
  stat: fs.Stats,
): VerifiedSnapshotMetadata | undefined {
  const hash = isDeclaredHash(metadata.hash) ? metadata.hash : undefined;
  const size = typeof metadata.size === "number" && Number.isSafeInteger(metadata.size) && metadata.size === stat.size
    ? metadata.size
    : undefined;
  const mtimeMs = typeof metadata.mtimeMs === "number" && metadata.mtimeMs === stat.mtimeMs
    ? metadata.mtimeMs
    : undefined;
  const ctimeMs = typeof metadata.ctimeMs === "number" && metadata.ctimeMs === stat.ctimeMs
    ? metadata.ctimeMs
    : undefined;
  return hash && size !== undefined && mtimeMs !== undefined && ctimeMs !== undefined
    ? { hash, size }
    : undefined;
}


function isDeclaredHash(value: unknown): value is string {
  return typeof value === "string" && /^[a-f0-9]{64}$/.test(value);
}

function optionalMetadata(value: string | undefined, maxLength: number): string | null {
  return typeof value === "string" ? value.slice(0, maxLength) : null;
}
