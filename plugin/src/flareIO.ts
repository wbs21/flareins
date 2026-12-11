import type { App, TFile } from "obsidian";

export async function listOrgFiles(app: App, directory: string): Promise<string[]> {
  try {
    const listing = await app.vault.adapter.list(directory);
    return listing.files
      .filter((path) => path.toLowerCase().endsWith(".org"))
      .sort((a, b) => a.localeCompare(b));
  } catch {
    return [];
  }
}

export async function readText(app: App, path: string): Promise<string | null> {
  try {
    return await app.vault.adapter.read(path);
  } catch {
    return null;
  }
}

export async function writeText(app: App, path: string, text: string): Promise<void> {
  const existing = app.vault.getAbstractFileByPath(path) as TFile | null;
  if (existing) {
    await app.vault.adapter.write(path, text);
  } else {
    const slash = path.lastIndexOf("/");
    if (slash > 0) {
      const directory = path.slice(0, slash);
      try {
        await app.vault.adapter.mkdir(directory);
      } catch {
        // mkdir rejects when the directory already exists on some adapters.
      }
    }
    await app.vault.adapter.write(path, text);
  }
}

export function sanitizeFileName(title: string): string {
  return title.replace(/[\\/:*?"<>|]/g, "-").replace(/\s+/g, " ").trim().slice(0, 80) || "untitled";
}
