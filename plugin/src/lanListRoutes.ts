import type { FileEntry, Message, VectorClock } from "./protocol.js";
import { isSyncableVaultPath } from "./vaultPolicy.js";
import type { VaultSync } from "./vaultSync.js";
import type { VcStore } from "./vcStore.js";
import {
  FileListSnapshotStore,
  LIST_PAGE_DEFAULT,
  LIST_PAGE_MAX,
} from "./lanListSnapshots.js";

interface CollectedFileList {
  entries: FileEntry[];
  tombstones: FileEntry[];
  knowledge: VectorClock;
}

/** Read-only file-list and file-read routes. */
export class LanListRoutes {
  private readonly snapshots = new FileListSnapshotStore();

  constructor(
    private readonly sync: VaultSync,
    private readonly vc: VcStore,
  ) {}

  async handle(
    message: Message,
    send: (message: Message) => void,
    supportsAttachments: boolean,
    supportsPagedList: boolean,
  ): Promise<boolean> {
    switch (message.type) {
      case "requestFileList": {
        const { entries, tombstones, knowledge } = await this.collectFileList(supportsAttachments);
        send({ type: "fileList", entries, tombstones, knowledge, done: true });
        return true;
      }
      case "requestFileListPaged": {
        if (!supportsPagedList) {
          send({ type: "error", detail: "paged file list not supported by client" });
          return true;
        }
        this.snapshots.prune();
        const requestedLimit = Number.isSafeInteger(message.limit)
          ? message.limit!
          : LIST_PAGE_DEFAULT;
        const pageSize = Math.max(1, Math.min(LIST_PAGE_MAX, requestedLimit));
        if (message.snapshotId) {
          const snapshot = this.snapshots.get(message.snapshotId);
          if (!snapshot) {
            send({ type: "error", detail: "file list snapshot expired" });
            return true;
          }
          const offset = message.cursor === undefined ? 0 : Number(message.cursor);
          if (!Number.isSafeInteger(offset) || offset < 0 || offset > snapshot.items.length) {
            send({ type: "error", detail: "invalid file list cursor" });
            return true;
          }
          send(this.snapshots.page(message.snapshotId, snapshot, offset, pageSize));
          return true;
        }
        const collected = await this.collectFileList(supportsAttachments);
        const items: Array<{ kind: "entry" | "tombstone"; value: FileEntry }> = [
          ...collected.entries.map((value) => ({ kind: "entry" as const, value })),
          ...collected.tombstones.map((value) => ({ kind: "tombstone" as const, value })),
        ];
        if (items.length <= pageSize) {
          send({
            type: "fileList",
            entries: collected.entries,
            tombstones: collected.tombstones,
            knowledge: collected.knowledge,
            done: true,
          });
          return true;
        }
        const { id, snapshot } = this.snapshots.create(items, collected.knowledge);
        this.snapshots.prune();
        send(this.snapshots.page(id, snapshot, 0, pageSize));
        return true;
      }
      case "fileRequest": {
        const file = await this.sync.readForTransferAsync(message.path, supportsAttachments);
        if (!file) {
          send({ type: "error", detail: `missing: ${message.path}` });
          return true;
        }
        send({
          type: "fileContent",
          path: message.path,
          content: file.content,
          hash: file.hash,
          mtime: file.mtime,
          encoding: file.encoding,
        });
        return true;
      }
      default:
        return false;
    }
  }

  private async collectFileList(supportsAttachments: boolean): Promise<CollectedFileList> {
    const allFiles = await this.sync.listAsync(true);
    this.vc.reconcileLocal(new Map(allFiles.map((file) => [file.path, file.hash])));
    const entries = allFiles
      .filter((file) => supportsAttachments || !file.binary)
      .map((file) => ({
        path: file.path,
        hash: file.hash,
        mtime: file.mtime,
        binary: file.binary,
        size: file.size,
        vc: this.vc.meta(file.path)?.vc,
      }));
    const tombstones = this.vc.list()
      .filter((meta) => meta.state === "deleted" && isSyncableVaultPath(meta.path))
      .map((meta) => ({
        path: meta.path,
        hash: "",
        mtime: 0,
        binary: false,
        vc: meta.vc,
        state: "deleted" as const,
      }));
    return { entries, tombstones, knowledge: this.vc.knowledge() };
  }
}
