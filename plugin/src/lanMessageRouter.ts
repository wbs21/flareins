import { handleHistoryRoute } from "./lanHistoryRoutes.js";
import { LanFileRoutes } from "./lanFileRoutes.js";
import { LanListRoutes } from "./lanListRoutes.js";
import { ChunkTransferStore } from "./lanTransfers.js";
import type { Message, VectorClock } from "./protocol.js";
import type { RecoveryStore } from "./recoveryStore.js";
import { sanitizeVectorClock, type VcStore } from "./vcStore.js";
import type { VaultSync } from "./vaultSync.js";

export interface LanRouterDependencies {
  sync: VaultSync;
  vc: VcStore;
  recovery: RecoveryStore;
  syncRecoveryHistory: boolean;
}

/** Protocol dispatcher independent of TCP transport, handshake and lifecycle. */
export class LanMessageRouter {
  private readonly lists: LanListRoutes;
  private readonly files: LanFileRoutes;

  constructor(private readonly dependencies: LanRouterDependencies) {
    this.lists = new LanListRoutes(dependencies.sync, dependencies.vc);
    this.files = new LanFileRoutes(dependencies.sync, dependencies.vc);
  }

  async route(
    message: Message,
    send: (message: Message) => void,
    supportsAttachments: boolean,
    supportsBidirectional: boolean,
    supportsHistory: boolean,
    clientDeviceName = "mobile",
    supportsRename = false,
    supportsChunks = false,
    supportsPagedList = false,
    transfers: ChunkTransferStore = new ChunkTransferStore(),
    sendChunkAck: (message: Message) => void = () => undefined,
  ): Promise<void> {
    if ((message as { type?: string }).type === "query") {
      send({ type: "error", detail: "search disabled; sync only" });
      return;
    }

    const clock = (message as { vc?: unknown }).vc;
    if (clock !== undefined) {
      const sanitized = sanitizeVectorClock(clock);
      if (!sanitized) {
        send({ type: "error", detail: "invalid vector clock" });
        return;
      }
      (message as { vc?: VectorClock }).vc = sanitized;
    }

    if (await this.lists.handle(message, send, supportsAttachments, supportsPagedList)) return;
    if (await this.files.handle(message, {
      supportsAttachments,
      supportsBidirectional,
      supportsRename,
      supportsChunks,
      clientDeviceName,
      transfers,
      send,
      sendChunkAck,
    })) return;
    if (await handleHistoryRoute(message, send, {
      recovery: this.dependencies.recovery,
      enabled: this.dependencies.syncRecoveryHistory,
      supportsHistory,
    })) return;

    send({ type: "error", detail: "unsupported message" });
  }
}
