import { existsSync, mkdirSync, readFileSync, unlinkSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import type { VectorClock } from "./protocol.js";
import { replaceFileSync } from "./pathSafety.js";

interface Stored {
  metas: Record<string, { vc: VectorClock; state: "live" | "deleted"; hash: string }>;
  knowledge: VectorClock;
}

/** Minimal persistent causal metadata for paths the desktop has seen. */
export class VcStore {
  private state: Stored;
  private readonly file: string;
  private saveTimer: NodeJS.Timeout | null = null;
  private dirty = false;

  constructor(configDir: string) {
    this.file = join(configDir, "vc-state.json");
    this.state = this.load();
  }

  private load(): Stored {
    try {
      if (existsSync(this.file)) {
        const parsed = JSON.parse(readFileSync(this.file, "utf8")) as Stored;
        if (
          parsed &&
          typeof parsed === "object" &&
          parsed.metas &&
          typeof parsed.metas === "object" &&
          !Array.isArray(parsed.metas) &&
          parsed.knowledge
        ) {
          const metas: Stored["metas"] = Object.create(null) as Stored["metas"];
          for (const [path, meta] of Object.entries(parsed.metas)) {
            if (UNSAFE_CLOCK_NODES.has(path)) continue;
            const vc = sanitizeVectorClock(meta?.vc);
            if (!vc) continue;
            metas[path] = {
              vc,
              state: meta.state === "deleted" ? "deleted" : "live",
              hash: typeof meta.hash === "string" ? meta.hash : "",
            };
          }
          return { metas, knowledge: sanitizeVectorClock(parsed.knowledge) ?? {} };
        }
      }
    } catch {
      // ignore corrupt state
    }
    return { metas: Object.create(null) as Stored["metas"], knowledge: {} };
  }

  /** Coalesces burst updates (for example a first large sync) into one write. */
  private saveSoon(): void {
    this.dirty = true;
    if (this.saveTimer) return;
    this.saveTimer = setTimeout(() => {
      this.saveTimer = null;
      if (!this.dirty) return;
      this.dirty = false;
      try {
        this.save();
      } catch (error) {
        this.dirty = true;
        console.warn("FlareIns: failed to persist vector-clock state", error);
      }
    }, 200);
  }

  /** Writes any pending causal metadata; called when the LAN server stops. */
  flush(): void {
    if (this.saveTimer) {
      clearTimeout(this.saveTimer);
      this.saveTimer = null;
    }
    if (!this.dirty) return;
    this.save();
    this.dirty = false;
  }

  private save(): void {
    const temporary = `${this.file}.${process.pid}.tmp`;
    mkdirSyncSafe(dirname(this.file));
    try {
      writeFileSync(temporary, JSON.stringify(this.state), "utf8");
      replaceFileSync(temporary, this.file);
    } catch (error) {
      try { unlinkSync(temporary); } catch {}
      throw error;
    }
  }

  meta(path: string): Stored["metas"][string] | undefined {
    if (UNSAFE_CLOCK_NODES.has(path)) return undefined;
    return this.state.metas[path];
  }

  set(path: string, vc: VectorClock, state: "live" | "deleted", hash: string): void {
    if (UNSAFE_CLOCK_NODES.has(path)) return;
    this.state.metas[path] = { vc, state, hash };
    this.state.knowledge = merge(this.state.knowledge, vc);
    this.saveSoon();
  }

  remove(path: string): void {
    if (UNSAFE_CLOCK_NODES.has(path)) return;
    delete this.state.metas[path];
    this.saveSoon();
  }

  /**
   * Brings causal metadata in line with the desktop vault before a file list
   * is sent. Unchanged files keep their clock; edits, new files and deletions
   * advance the desktop component exactly once.
   */
  reconcileLocal(files: Map<string, string>, node = "desktop"): void {
    let changed = false;
    for (const [path, hash] of files) {
      const existing = this.state.metas[path];
      if (existing?.state === "live" && existing.hash === hash) continue;
      const vc = increment(merge(this.state.knowledge, existing?.vc ?? {}), node);
      this.state.metas[path] = { vc, state: "live", hash };
      this.state.knowledge = merge(this.state.knowledge, vc);
      changed = true;
    }
    for (const [path, meta] of Object.entries(this.state.metas)) {
      if (meta.state !== "live" || files.has(path)) continue;
      const vc = increment(merge(this.state.knowledge, meta.vc), node);
      this.state.metas[path] = { vc, state: "deleted", hash: "" };
      this.state.knowledge = merge(this.state.knowledge, vc);
      changed = true;
    }
    if (changed) this.saveSoon();
  }

  /** Records a local desktop write immediately, returning the selected clock. */
  recordLocal(path: string, hash: string, node = "desktop"): VectorClock {
    const existing = this.state.metas[path];
    if (existing?.state === "live" && existing.hash === hash) return existing.vc;
    const vc = increment(merge(this.state.knowledge, existing?.vc ?? {}), node);
    this.set(path, vc, "live", hash);
    return vc;
  }

  /** Records a local desktop deletion immediately. */
  recordLocalDelete(path: string, node = "desktop"): VectorClock {
    const existing = this.state.metas[path];
    if (existing?.state === "deleted") return existing.vc;
    const vc = increment(merge(this.state.knowledge, existing?.vc ?? {}), node);
    this.set(path, vc, "deleted", "");
    return vc;
  }

  /** Rename is one causal event shared by the old tombstone and new live path. */
  recordLocalRename(from: string, to: string, hash: string, node = "desktop"): VectorClock {
    const existing = this.state.metas[from] ?? this.state.metas[to];
    const vc = increment(merge(this.state.knowledge, existing?.vc ?? {}), node);
    this.state.metas[from] = { vc, state: "deleted", hash: "" };
    this.state.metas[to] = { vc, state: "live", hash };
    this.state.knowledge = merge(this.state.knowledge, vc);
    this.saveSoon();
    return vc;
  }

  list(): Array<{ path: string; vc: VectorClock; state: "live" | "deleted"; hash: string }> {
    return Object.entries(this.state.metas).map(([path, value]) => ({ path, ...value }));
  }

  knowledge(): VectorClock {
    return { ...this.state.knowledge };
  }
}

function mkdirSyncSafe(dir: string): void {
  try {
    mkdirSync(dir, { recursive: true });
  } catch {
    // best effort
  }
}

export function merge(a: VectorClock, b: VectorClock): VectorClock {
  const result: VectorClock = { ...a };
  for (const [node, value] of Object.entries(b)) {
    if (value > (result[node] ?? 0)) result[node] = value;
  }
  return result;
}

export function dominates(a: VectorClock, b: VectorClock): boolean {
  const nodes = new Set([...Object.keys(a), ...Object.keys(b)]);
  let aGreater = false;
  let bGreater = false;
  for (const node of nodes) {
    const av = a[node] ?? 0;
    const bv = b[node] ?? 0;
    if (av > bv) aGreater = true;
    if (bv > av) bGreater = true;
  }
  return aGreater && !bGreater;
}

export type CausalOrder = "equal" | "a-dominates" | "b-dominates" | "concurrent";

export function compare(a: VectorClock, b: VectorClock): CausalOrder {
  const nodes = new Set([...Object.keys(a), ...Object.keys(b)]);
  let aGreater = false;
  let bGreater = false;
  for (const node of nodes) {
    const av = a[node] ?? 0;
    const bv = b[node] ?? 0;
    if (av > bv) aGreater = true;
    if (bv > av) bGreater = true;
  }
  if (aGreater && bGreater) return "concurrent";
  if (aGreater) return "a-dominates";
  if (bGreater) return "b-dominates";
  return "equal";
}

export function increment(vc: VectorClock, node: string): VectorClock {
  return { ...vc, [node]: (vc[node] ?? 0) + 1 };
}

const MAX_CLOCK_NODES = 64;
const MAX_CLOCK_NODE_LENGTH = 64;
const UNSAFE_CLOCK_NODES = new Set(["__proto__", "constructor", "prototype"]);

/** Rejects oversized or malformed clocks before they are persisted or merged. */
export function sanitizeVectorClock(value: unknown): VectorClock | undefined {
  if (!value || typeof value !== "object" || Array.isArray(value)) return undefined;
  const entries = Object.entries(value);
  if (entries.length > MAX_CLOCK_NODES) return undefined;
  const clock: VectorClock = Object.create(null) as VectorClock;
  for (const [node, count] of entries) {
    if (
      typeof node !== "string" ||
      node.length === 0 ||
      node.length > MAX_CLOCK_NODE_LENGTH ||
      UNSAFE_CLOCK_NODES.has(node) ||
      typeof count !== "number" ||
      !Number.isSafeInteger(count) ||
      count < 0
    ) {
      return undefined;
    }
    clock[node] = count;
  }
  return clock;
}
