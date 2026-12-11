import fs from "node:fs";
import path from "node:path";
import { safeExistingDirectory } from "./pathSafety.js";
import {
  RECOVERY_PATH_FILE,
  type RecoveryMetadataStore,
} from "./recoveryMetadata.js";
import {
  isRecoverySnapshotName,
  MAX_RECOVERY_PAGE,
  RECOVERY_ID_PATTERN,
  RECOVERY_RETENTION_MS,
} from "./recoveryLimits.js";
import { compareSnapshotsNewestFirst } from "./recoveryEntries.js";

export interface RecoveryUsage {
  pathCount: number;
  bytes: number;
  paths: Set<string>;
}

export interface RecoveryStorageOptions {
  vaultRoot: string;
  root: string;
  metadata: RecoveryMetadataStore;
  normalizePath(relative: string): string;
}

/**
 * Owns recovery directories as storage: id discovery, per-path trimming,
 * retention purging and quota usage. Snapshot semantics stay in RecoveryStore.
 */
export class RecoveryStorage {
  constructor(private readonly options: RecoveryStorageOptions) {}

  ids(directory: string): string[] {
    if (!safeExistingDirectory(this.options.vaultRoot, directory, "recovery")) return [];
    return fs.readdirSync(directory)
      .filter(isRecoverySnapshotName)
      .map((name) => name.slice(0, -".md".length));
  }

  async idsAsync(directory: string): Promise<string[]> {
    if (!safeExistingDirectory(this.options.vaultRoot, directory, "recovery")) return [];
    return (await fs.promises.readdir(directory))
      .filter(isRecoverySnapshotName)
      .map((name) => name.slice(0, -".md".length));
  }

  trim(directory: string): void {
    const excess = this.ids(directory)
      .sort(compareSnapshotsNewestFirst)
      .slice(MAX_RECOVERY_PAGE);
    for (const id of excess) {
      try { fs.unlinkSync(path.join(directory, `${id}.md`)); } catch {}
      try { fs.unlinkSync(path.join(directory, `${id}.json`)); } catch {}
    }
  }

  async trimAsync(directory: string): Promise<void> {
    const excess = (await this.idsAsync(directory))
      .sort(compareSnapshotsNewestFirst)
      .slice(MAX_RECOVERY_PAGE);
    for (const id of excess) {
      try { await fs.promises.unlink(path.join(directory, `${id}.md`)); } catch {}
      try { await fs.promises.unlink(path.join(directory, `${id}.json`)); } catch {}
    }
  }

  /** Reports total recovery storage and known paths for quota enforcement. */
  async usageAsync(): Promise<RecoveryUsage> {
    const usage: RecoveryUsage = { pathCount: 0, bytes: 0, paths: new Set<string>() };
    const { vaultRoot, root, metadata, normalizePath } = this.options;
    if (!safeExistingDirectory(vaultRoot, root, "recovery")) return usage;
    for (const entry of await fs.promises.readdir(root, { withFileTypes: true })) {
      if (!entry.isDirectory()) continue;
      const directory = path.join(root, entry.name);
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
          if (isRecoverySnapshotName(file.name)) hasSnapshot = true;
        } catch {
          // A concurrent purge may remove a file between readdir and stat.
        }
      }
      if (!hasSnapshot) continue;
      usage.pathCount++;
      const value = await metadata.readPathAsync(directory);
      if (!value) continue;
      try {
        usage.paths.add(normalizePath(value));
      } catch {}
    }
    return usage;
  }

  purgeExpired(now = Date.now()): void {
    const { vaultRoot, root } = this.options;
    if (!safeExistingDirectory(vaultRoot, root, "recovery")) return;
    const cutoff = now - RECOVERY_RETENTION_MS;
    for (const entry of fs.readdirSync(root, { withFileTypes: true })) {
      if (!entry.isDirectory()) continue;
      const directory = path.join(root, entry.name);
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
            if (RECOVERY_ID_PATTERN.test(id) && !fs.existsSync(path.join(directory, `${id}.md`))) {
              fs.unlinkSync(absolute);
            }
          }
        } catch {}
      }
      try {
        const remaining = fs.readdirSync(directory);
        if (!remaining.some(isRecoverySnapshotName)) {
          try { fs.unlinkSync(path.join(directory, RECOVERY_PATH_FILE)); } catch {}
        }
        if (fs.readdirSync(directory).length === 0) fs.rmdirSync(directory);
      } catch {
        // Another process may have changed the directory while it was being pruned.
      }
    }
  }

  async purgeExpiredAsync(now = Date.now()): Promise<void> {
    const { vaultRoot, root } = this.options;
    if (!safeExistingDirectory(vaultRoot, root, "recovery")) return;
    const cutoff = now - RECOVERY_RETENTION_MS;
    for (const entry of await fs.promises.readdir(root, { withFileTypes: true })) {
      if (!entry.isDirectory()) continue;
      const directory = path.join(root, entry.name);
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
            if (RECOVERY_ID_PATTERN.test(id) && !fs.existsSync(path.join(directory, `${id}.md`))) {
              await fs.promises.unlink(absolute);
            }
          }
        } catch {}
      }
      try {
        const remaining = await fs.promises.readdir(directory);
        if (!remaining.some(isRecoverySnapshotName)) {
          try { await fs.promises.unlink(path.join(directory, RECOVERY_PATH_FILE)); } catch {}
        }
        if ((await fs.promises.readdir(directory)).length === 0) await fs.promises.rmdir(directory);
      } catch {
        // Another process may have changed the directory while it was being pruned.
      }
    }
  }
}
