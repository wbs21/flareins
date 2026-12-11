import fs from "node:fs";
import path from "node:path";
import { assertNoSymbolicLinks, ensureSafeDirectory, safeExistingDirectory } from "./pathSafety.js";
import { isMissingFileError } from "./vaultHashIndex.js";

export interface VaultTrashHost {
  readonly root: string;
  resolve(relative: string): string;
  assertWritable(relative: string): void;
  forgetHash(absolute: string): void;
}

/** Moves deleted/overwritten files into bounded `.flareins/sync-trash` backups. */
export class VaultTrashStore {
  constructor(private readonly host: VaultTrashHost) {}

  delete(relative: string): void {
    this.host.assertWritable(relative);
    const absolute = this.host.resolve(relative);
    if (!fs.existsSync(absolute)) return;
    this.host.forgetHash(absolute);
    const stamp = new Date().toISOString().replace(/[-:]/g, "").replace(/\..+/, "");
    let backup = path.join(this.host.root, ".flareins", "sync-trash", stamp, relative);
    let suffix = 2;
    while (fs.existsSync(backup)) {
      backup = path.join(this.host.root, ".flareins", "sync-trash", `${stamp}-${suffix++}`, relative);
    }
    ensureSafeDirectory(this.host.root, path.dirname(backup), "sync backup");
    try {
      fs.renameSync(absolute, backup);
    } catch {
      fs.copyFileSync(absolute, backup);
      fs.unlinkSync(absolute);
    }
    this.prune();
  }

  async deleteAsync(relative: string): Promise<void> {
    this.host.assertWritable(relative);
    const absolute = this.host.resolve(relative);
    try {
      await fs.promises.access(absolute);
    } catch (error) {
      if (isMissingFileError(error)) return;
      throw error;
    }
    this.host.forgetHash(absolute);
    const stamp = new Date().toISOString().replace(/[-:]/g, "").replace(/\..+/, "");
    let backup = path.join(this.host.root, ".flareins", "sync-trash", stamp, relative);
    let suffix = 2;
    while (fs.existsSync(backup)) {
      backup = path.join(this.host.root, ".flareins", "sync-trash", `${stamp}-${suffix++}`, relative);
    }
    ensureSafeDirectory(this.host.root, path.dirname(backup), "sync backup");
    try {
      await fs.promises.rename(absolute, backup);
    } catch {
      await fs.promises.copyFile(absolute, backup);
      await fs.promises.unlink(absolute);
    }
    this.prune();
  }

  async renameAsync(from: string, to: string): Promise<void> {
    this.host.assertWritable(from);
    this.host.assertWritable(to);
    const source = this.host.resolve(from);
    const target = this.host.resolve(to);
    let sourceStat: fs.Stats;
    try {
      sourceStat = await fs.promises.lstat(source);
    } catch (error) {
      if (isMissingFileError(error)) return;
      throw error;
    }
    if (!sourceStat.isFile()) throw new Error("rename source is not a regular file");
    if (fs.existsSync(target)) {
      const targetStat = await fs.promises.lstat(target);
      if (!targetStat.isFile()) throw new Error("rename target is not a regular file");
      const stamp = new Date().toISOString().replace(/[-:]/g, "").replace(/\..+/, "");
      const backup = path.join(this.host.root, ".flareins", "sync-trash", `${stamp}-rename`, to);
      ensureSafeDirectory(this.host.root, path.dirname(backup), "rename backup");
      await fs.promises.rename(target, backup);
    }
    await fs.promises.mkdir(path.dirname(target), { recursive: true });
    await fs.promises.rename(source, target);
    this.host.forgetHash(source);
    this.host.forgetHash(target);
    this.prune();
  }

  private prune(): void {
    try {
      const root = path.join(this.host.root, ".flareins", "sync-trash");
      if (!safeExistingDirectory(this.host.root, root, "sync trash")) return;
      const directories = fs.readdirSync(root, { withFileTypes: true })
        .filter((entry) => entry.isDirectory())
        .map((entry) => path.join(root, entry.name))
        .sort((a, b) => path.basename(b).localeCompare(path.basename(a)));
      for (const directory of directories.slice(10)) {
        try {
          assertNoSymbolicLinks(this.host.root, directory, "sync trash");
          fs.rmSync(directory, { recursive: true, force: true });
        } catch {}
      }
    } catch {
      // Retention cleanup must never turn a successful file delete into an error.
    }
  }
}
