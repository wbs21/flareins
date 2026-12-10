import fs from "node:fs";
import path from "node:path";

/** Ensures a resolved path remains below a trusted root. */
export function assertPathInside(root: string, target: string, label: string): void {
  const relative = path.relative(path.resolve(root), path.resolve(target));
  if (relative === ".." || relative.startsWith(`..${path.sep}`) || path.isAbsolute(relative)) {
    throw new Error(`${label} path outside vault`);
  }
}

/** Rejects existing symbolic links in any segment between root and target. */
export function assertNoSymbolicLinks(root: string, target: string, label: string): void {
  assertPathInside(root, target, label);
  const base = path.resolve(root);
  const relative = path.relative(base, path.resolve(target));
  let cursor = base;
  for (const part of relative.split(path.sep).filter(Boolean)) {
    cursor = path.join(cursor, part);
    let stat: fs.Stats;
    try {
      stat = fs.lstatSync(cursor);
    } catch (error) {
      if (isMissing(error)) break;
      throw error;
    }
    if (stat.isSymbolicLink()) throw new Error(`${label} path contains a symbolic link`);
  }
}

/** Creates a directory after verifying that no existing segment is a symlink. */
export function ensureSafeDirectory(root: string, directory: string, label = "storage"): void {
  assertNoSymbolicLinks(root, directory, label);
  fs.mkdirSync(directory, { recursive: true });
  assertNoSymbolicLinks(root, directory, label);
}

/** Returns false for a missing directory and throws if the path is unsafe or not a directory. */
export function safeExistingDirectory(root: string, directory: string, label = "storage"): boolean {
  let stat: fs.Stats;
  try {
    stat = fs.lstatSync(directory);
  } catch (error) {
    if (isMissing(error)) return false;
    throw error;
  }
  assertNoSymbolicLinks(root, directory, label);
  if (!stat.isDirectory()) throw new Error(`${label} path is not a directory`);
  return true;
}

/** Rejects symlinked or non-regular files before reading local plugin state. */
export function assertRegularFile(root: string, file: string, label = "storage"): fs.Stats {
  assertNoSymbolicLinks(root, file, label);
  const stat = fs.lstatSync(file);
  if (!stat.isFile()) throw new Error(`${label} path is not a regular file`);
  return stat;
}

/**
 * Replaces a file with a same-directory temporary file.
 * Windows cannot always rename over an existing target, so the old target is
 * moved aside first and restored if the replacement cannot be installed.
 */
export function replaceFileSync(source: string, target: string): void {
  try {
    fs.renameSync(source, target);
    return;
  } catch (originalError) {
    let targetStat: fs.Stats;
    try {
      targetStat = fs.lstatSync(target);
    } catch (error) {
      if (isMissing(error)) throw originalError;
      throw error;
    }
    if (!targetStat.isFile()) throw originalError;

    const backup = path.join(
      path.dirname(target),
      `.flareins-replace-${Date.now()}-${Math.random().toString(16).slice(2)}.bak`
    );
    fs.renameSync(target, backup);
    try {
      fs.renameSync(source, target);
    } catch (error) {
      try { fs.renameSync(backup, target); } catch {}
      throw error;
    }
    try { fs.unlinkSync(backup); } catch {}
  }
}

function isMissing(error: unknown): boolean {
  return typeof error === "object" && error !== null && "code" in error &&
    (error as NodeJS.ErrnoException).code === "ENOENT";
}
