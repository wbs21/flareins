import { createHash } from "node:crypto";
import type { Message } from "./protocol.js";
import {
  MAX_RECOVERY_PATHS,
  MAX_RECOVERY_SNAPSHOT_BYTES,
  MAX_RECOVERY_TOTAL_BYTES,
  type RecoveryStore,
} from "./recoveryStore.js";

export interface HistoryRouteContext {
  recovery: RecoveryStore;
  enabled: boolean;
  supportsHistory: boolean;
}

/** Recovery-history protocol routes. */
export async function handleHistoryRoute(
  message: Message,
  send: (message: Message) => void,
  context: HistoryRouteContext,
): Promise<boolean> {
  const requireHistory = () => {
    if (!context.enabled || !context.supportsHistory) {
      throw new Error("history sync is disabled");
    }
  };

  switch (message.type) {
    case "requestHistoryPaths": {
      requireHistory();
      send({ type: "historyPaths", paths: (await context.recovery.pathsAsync()).slice(0, 20) });
      return true;
    }
    case "historyRequest": {
      requireHistory();
      const limit = Math.min(Math.max(message.limit ?? 20, 1), 20);
      send({
        type: "historyList",
        path: message.path,
        entries: await context.recovery.listAsync(message.path, limit),
      });
      return true;
    }
    case "historyFetch": {
      requireHistory();
      const entry = (await context.recovery.listAsync(message.path))
        .find((item) => item.id === message.id);
      if (!entry) {
        send({ type: "error", detail: `missing recovery snapshot: ${message.id}` });
        return true;
      }
      const content = await context.recovery.readAsync(message.path, message.id);
      const hash = createHash("sha256").update(Buffer.from(content, "utf8")).digest("hex");
      if (hash !== entry.hash) {
        send({ type: "error", detail: `recovery hash mismatch: ${message.id}` });
        return true;
      }
      send({
        type: "historyContent",
        path: message.path,
        id: message.id,
        createdAt: entry.createdAt,
        content,
        hash,
        device: entry.device,
        sourceId: entry.sourceId,
      });
      return true;
    }
    case "historyPush": {
      requireHistory();
      let accepted = 0;
      await context.recovery.purgeExpiredAsync();
      const usage = await context.recovery.usageAsync();
      let pathCount = usage.pathCount;
      let totalBytes = usage.bytes;
      for (const snapshot of message.snapshots.slice(0, 20)) {
        const contentBytes = Buffer.byteLength(snapshot.content, "utf8");
        if (contentBytes > MAX_RECOVERY_SNAPSHOT_BYTES) {
          continue;
        }
        let normalized: string;
        try {
          normalized = context.recovery.normalizePath(snapshot.path);
        } catch {
          continue;
        }
        const knownPath = usage.paths.has(normalized);
        if ((!knownPath && pathCount >= MAX_RECOVERY_PATHS) ||
            totalBytes + contentBytes > MAX_RECOVERY_TOTAL_BYTES) {
          continue;
        }
        const hash = createHash("sha256")
          .update(Buffer.from(snapshot.content, "utf8"))
          .digest("hex");
        if (hash !== snapshot.hash) continue;
        try {
          await context.recovery.importAsync(
            snapshot.path,
            snapshot.content,
            snapshot.createdAt,
            snapshot.device,
            snapshot.id,
            false,
          );
          accepted++;
          totalBytes += contentBytes;
          if (!knownPath) {
            pathCount++;
            usage.paths.add(normalized);
          }
        } catch {
          // Invalid snapshots are skipped without aborting the valid batch.
        }
      }
      send({ type: "historyPushResult", accepted });
      return true;
    }
    default:
      return false;
  }
}
