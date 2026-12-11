import { randomBytes } from "node:crypto";
import type { FileEntry, Message, VectorClock } from "./protocol.js";

export const LIST_PAGE_DEFAULT = 500;
export const LIST_PAGE_MAX = 2000;
const LIST_SNAPSHOT_TTL_MS = 60_000;
const LIST_SNAPSHOT_MAX = 4;

export interface CachedFileList {
  createdAt: number;
  items: Array<{ kind: "entry" | "tombstone"; value: FileEntry }>;
  knowledge?: VectorClock;
}

/** Bounded, short-lived pagination snapshots for large vault file lists. */
export class FileListSnapshotStore {
  private readonly snapshots = new Map<string, CachedFileList>();

  prune(now = Date.now()): void {
    for (const [id, snapshot] of this.snapshots) {
      if (now - snapshot.createdAt > LIST_SNAPSHOT_TTL_MS) this.snapshots.delete(id);
    }
    while (this.snapshots.size > LIST_SNAPSHOT_MAX) {
      const oldest = [...this.snapshots.entries()]
        .sort((left, right) => left[1].createdAt - right[1].createdAt)[0];
      if (!oldest) break;
      this.snapshots.delete(oldest[0]);
    }
  }

  get(id: string): CachedFileList | undefined {
    return this.snapshots.get(id);
  }

  create(
    items: CachedFileList["items"],
    knowledge: VectorClock,
  ): { id: string; snapshot: CachedFileList } {
    const id = randomBytes(12).toString("base64url");
    const snapshot: CachedFileList = { createdAt: Date.now(), items, knowledge };
    this.snapshots.set(id, snapshot);
    return { id, snapshot };
  }

  page(snapshotId: string, snapshot: CachedFileList, offset: number, pageSize: number): Message {
    const page = snapshot.items.slice(offset, offset + pageSize);
    const entries: FileEntry[] = [];
    const tombstones: FileEntry[] = [];
    for (const item of page) {
      if (item.kind === "entry") entries.push(item.value);
      else tombstones.push(item.value);
    }
    const nextOffset = offset + page.length;
    const nextCursor = nextOffset < snapshot.items.length ? String(nextOffset) : undefined;
    return {
      type: "fileList",
      entries,
      tombstones,
      ...(offset === 0 ? { knowledge: snapshot.knowledge } : {}),
      ...(nextCursor ? { snapshotId, nextCursor, done: false } : { done: true }),
    };
  }
}
