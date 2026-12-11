import fs from "node:fs";
import path from "node:path";
import { ensureSafeDirectory } from "./pathSafety.js";

const CONFLICT_TYPE = "flareins-conflict";
const CONFLICT_NAME = /-conflict-\d{8}-\d{6}/;

export function isConflictCopy(absolute: string): boolean {
  try {
    return JSON.parse(fs.readFileSync(absolute, "utf8")).type === CONFLICT_TYPE;
  } catch {
    return false;
  }
}

export async function isConflictCopyAsync(absolute: string): Promise<boolean> {
  try {
    return JSON.parse(await fs.promises.readFile(absolute, "utf8")).type === CONFLICT_TYPE;
  } catch {
    return false;
  }
}

export interface VaultConflictHost {
  readonly root: string;
  resolve(relative: string): string;
  writeAtomic(relative: string, content: string | Buffer, mtime?: number): void;
  writeAtomicAsync(relative: string, content: string | Buffer, mtime?: number): Promise<void>;
}

interface ConflictPayload {
  conflictPath: string;
  payload: string;
}

/** Stores remote conflict copies under `.flareins/conflicts` and prunes old ones. */
export class VaultConflictStore {
  constructor(private readonly host: VaultConflictHost) {}

  write(relative: string, content: string | Buffer, device: string, mtime?: number): string {
    const { conflictPath, payload } = this.payload(relative, content, device, mtime);
    this.host.writeAtomic(conflictPath, payload, mtime);
    this.prune(relative);
    return conflictPath;
  }

  async writeAsync(relative: string, content: string | Buffer, device: string, mtime?: number): Promise<string> {
    const { conflictPath, payload } = this.payload(relative, content, device, mtime);
    await this.host.writeAtomicAsync(conflictPath, payload, mtime);
    this.prune(relative);
    return conflictPath;
  }

  /** Keeps the newest conflict copies per source so a replaying client cannot fill the disk. */
  private prune(relative: string): void {
    try {
      const slash = relative.lastIndexOf("/");
      const directory = slash >= 0 ? relative.slice(0, slash) : ".";
      const name = relative.slice(slash + 1);
      const dot = name.lastIndexOf(".");
      const stem = dot > 0 ? name.slice(0, dot) : name;
      const sourceDirectory = directory === "." ? "" : `${directory}/`;
      const absoluteDirectory = this.host.resolve(`.flareins/conflicts/${sourceDirectory}`);
      const prefix = `${stem}-conflict-`;
      const candidates = fs.readdirSync(absoluteDirectory)
        .filter((entry) => entry.startsWith(prefix) && entry.endsWith(".json"))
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
  migrate(): { converted: number; failed: number } {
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
        const relative = path.relative(this.host.root, absolute).split(path.sep).join("/");
        const match = legacy.exec(relative);
        if (!match) continue;
        try {
          const sourcePath = relative.replace(match[0], "");
          const content = fs.readFileSync(absolute);
          const target = this.payload(sourcePath, content, "migration", fs.statSync(absolute).mtimeMs);
          const targetFile = this.host.resolve(target.conflictPath);
          ensureSafeDirectory(this.host.root, path.dirname(targetFile), "conflict");
          fs.writeFileSync(targetFile, target.payload, "utf8");
          fs.unlinkSync(absolute);
          converted++;
        } catch {
          failed++;
        }
      }
    };
    walk(this.host.root);
    return { converted, failed };
  }

  private payload(relative: string, content: string | Buffer, device: string, mtime: number | undefined): ConflictPayload {
    const slash = relative.lastIndexOf("/");
    const directory = slash >= 0 ? relative.slice(0, slash + 1) : "";
    const name = relative.slice(slash + 1);
    const dot = name.lastIndexOf(".");
    const stem = dot > 0 ? name.slice(0, dot) : name;
    const stamp = new Date(mtime ?? Date.now()).toISOString().replace(/[-:]/g, "").slice(0, 15).replace("T", "-");
    let conflictPath = `.flareins/conflicts/${directory}${stem}-conflict-${stamp}.json`;
    let suffix = 2;
    while (fs.existsSync(this.host.resolve(conflictPath))) {
      conflictPath = `.flareins/conflicts/${directory}${stem}-conflict-${stamp}-${suffix++}.json`;
    }
    const encoding = relative.toLowerCase().endsWith(".md") ? "utf8" : "base64";
    const payload = JSON.stringify({
      type: CONFLICT_TYPE,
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
}
