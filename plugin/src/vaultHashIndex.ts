import fs from "node:fs";
import { createHash } from "node:crypto";

export const MAX_TRANSFER_FILE_BYTES = 64 * 1024 * 1024;

interface CachedHash {
  mtimeMs: number;
  ctimeMs: number;
  size: number;
  hash: string;
}

/**
 * Owns vault file hashing and the stat-keyed content cache. A cache entry is
 * valid only while mtime, ctime and size all match the current file stat.
 */
export class VaultHashIndex {
  private readonly cache = new Map<string, CachedHash>();

  read(absolute: string, stat: fs.Stats): string {
    const cached = this.cache.get(absolute);
    if (cached &&
      cached.mtimeMs === stat.mtimeMs &&
      cached.ctimeMs === stat.ctimeMs &&
      cached.size === stat.size) {
      return cached.hash;
    }
    return this.hash(absolute, stat);
  }

  /** Recomputes content even when the cache has a matching fingerprint. */
  hash(absolute: string, stat: fs.Stats): string {
    const hash = hashFile(absolute);
    this.remember(absolute, stat, hash);
    return hash;
  }

  async readAsync(absolute: string, stat: fs.Stats): Promise<string> {
    const cached = this.cache.get(absolute);
    if (cached &&
      cached.mtimeMs === stat.mtimeMs &&
      cached.ctimeMs === stat.ctimeMs &&
      cached.size === stat.size) {
      return cached.hash;
    }
    return await this.hashAsync(absolute, stat);
  }

  /** Asynchronous counterpart of hash(); bypasses the cache by design. */
  async hashAsync(absolute: string, stat: fs.Stats): Promise<string> {
    const hash = await hashFileAsync(absolute);
    this.remember(absolute, stat, hash);
    return hash;
  }

  remember(absolute: string, stat: fs.Stats, hash: string): void {
    this.cache.set(absolute, {
      mtimeMs: stat.mtimeMs,
      ctimeMs: stat.ctimeMs,
      size: stat.size,
      hash,
    });
  }

  delete(absolute: string): void {
    this.cache.delete(absolute);
  }

  /** Drops entries for files that were not observed during the latest scan. */
  retain(paths: ReadonlySet<string>): void {
    for (const cachedPath of this.cache.keys()) {
      if (!paths.has(cachedPath)) this.cache.delete(cachedPath);
    }
  }
}

export function isMissingFileError(error: unknown): boolean {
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
