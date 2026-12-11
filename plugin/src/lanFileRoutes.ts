import { createHash } from "node:crypto";
import { mergeRecordFile } from "./recordMerge.js";
import { incomingWins, localCausalState } from "./lanCausality.js";
import type { ChunkTransferStore } from "./lanTransfers.js";
import type { Message, VectorClock } from "./protocol.js";
import { isTextVaultPath } from "./vaultPolicy.js";
import { MAX_TRANSFER_FILE_BYTES, type VaultSync } from "./vaultSync.js";
import { compare, merge, type VcStore } from "./vcStore.js";

export interface FileRouteContext {
  supportsAttachments: boolean;
  supportsBidirectional: boolean;
  supportsRename: boolean;
  supportsChunks: boolean;
  clientDeviceName?: string;
  transfers: ChunkTransferStore;
  send: (message: Message) => void;
  sendChunkAck: (message: Message) => void;
}

/** Mutating file-transfer protocol routes and their causal conflict handling. */
export class LanFileRoutes {
  constructor(
    private readonly sync: VaultSync,
    private readonly vc: VcStore,
  ) {}

  async handle(message: Message, context: FileRouteContext): Promise<boolean> {
    const { send, transfers, supportsAttachments, supportsBidirectional } = context;
    switch (message.type) {
      case "fileRename": {
        if (!context.supportsRename || !supportsBidirectional) {
          send({ type: "error", detail: "rename sync not supported by client" });
          return true;
        }
        if ((isBinaryPath(message.from) || isBinaryPath(message.to)) && !supportsAttachments) {
          send({ type: "error", detail: "attachment sync not supported by client" });
          return true;
        }
        if (!message.vc && typeof message.baseHash !== "string") {
          send({ type: "error", detail: "invalid rename base hash" });
          return true;
        }
        const fromHash = await this.sync.hashAsync(message.from);
        const local = localCausalState(this.vc, message.from, fromHash);
        const accepted = message.vc
          ? fromHash !== null && incomingWins(message.vc, local.vc)
          : fromHash === message.baseHash;
        if (!accepted) {
          send({
            type: "fileRenameResult",
            from: message.from, to: message.to, applied: false,
            currentHash: fromHash ?? undefined, vc: local.vc,
          });
          return true;
        }
        await this.sync.renameWithBackupAsync(message.from, message.to);
        if (message.vc) {
          const storedVc = merge(message.vc, local.vc ?? {});
          this.vc.set(message.from, storedVc, "deleted", "");
          this.vc.set(message.to, storedVc, "live", await this.sync.hashAsync(message.to) ?? "");
        }
        send({
          type: "fileRenameResult",
          from: message.from, to: message.to, applied: true, vc: message.vc,
        });
        return true;
      }
      case "fileChunkStart": {
        if (!context.supportsChunks || !supportsBidirectional) {
          send({ type: "error", detail: "chunked transfer not supported by client" });
          return true;
        }
        if (isBinaryPath(message.path) && !supportsAttachments) {
          send({ type: "error", detail: "attachment sync not supported by client" });
          return true;
        }
        if (
          typeof message.transferId !== "string" ||
          message.transferId.length === 0 ||
          message.transferId.length > 128 ||
          transfers.has(message.transferId)
        ) {
          send({ type: "error", detail: "invalid chunked transfer id" });
          return true;
        }
        if (
          !Number.isSafeInteger(message.total) ||
          message.total < 1 ||
          message.total > 4096 ||
          !Number.isSafeInteger(message.size) ||
          message.size < 0 ||
          message.size > MAX_TRANSFER_FILE_BYTES ||
          !encodingMatchesPath(message.path, message.encoding)
        ) {
          send({ type: "error", detail: "invalid chunked transfer" });
          return true;
        }
        transfers.start(message.transferId, {
          path: message.path, total: message.total, hash: message.hash, size: message.size,
          mtime: message.mtime, encoding: message.encoding, baseHash: message.baseHash,
          vc: message.vc, parts: new Map(), receivedBytes: 0,
        });
        context.sendChunkAck({
          type: "fileChunkAck",
          transferId: message.transferId,
          index: -1,
          accepted: true,
        });
        return true;
      }
      case "fileChunk": {
        const accepted = transfers.accept(message.transferId, message.index, message.data);
        context.sendChunkAck({
          type: "fileChunkAck",
          transferId: message.transferId,
          index: message.index,
          accepted,
        });
        return true;
      }
      case "fileChunkEnd": {
        const completed = transfers.complete(message.transferId);
        if (!completed.ok) {
          const detail = completed.reason === "unknown"
            ? "unknown chunked transfer"
            : completed.reason === "incomplete"
              ? "incomplete chunked transfer"
              : "chunked transfer hash mismatch";
          send({ type: "error", detail });
          return true;
        }
        const { transfer, bytes } = completed;
        const currentHash = await this.sync.hashAsync(transfer.path);
        const local = localCausalState(this.vc, transfer.path, currentHash);
        const accepted = transfer.vc
          ? transfer.hash === currentHash || incomingWins(transfer.vc, local.vc)
          : (transfer.baseHash ?? null) === currentHash;
        if (!accepted) {
          const conflictPath = (
            !transfer.vc ||
            compare(transfer.vc, local.vc ?? {}) !== "b-dominates"
          )
            ? await this.sync.writeConflictAsync(
                transfer.path, bytes, context.clientDeviceName ?? "mobile", transfer.mtime,
              )
            : undefined;
          send({
            type: "fileUploadResult",
            path: transfer.path,
            accepted: false,
            hash: currentHash ?? undefined,
            conflictPath,
            vc: local.vc,
          });
          return true;
        }
        await this.sync.writeAtomicAsync(transfer.path, bytes, transfer.mtime);
        const storedVc = transfer.vc
          ? merge(transfer.vc, local.vc ?? {})
          : this.vc.recordLocal(transfer.path, transfer.hash);
        this.vc.set(transfer.path, storedVc, "live", transfer.hash);
        send({
          type: "fileUploadResult",
          path: transfer.path,
          accepted: true,
          hash: transfer.hash,
          vc: storedVc,
        });
        return true;
      }
      case "fileUpload": {
        if (!supportsBidirectional) {
          send({ type: "error", detail: "bidirectional sync not supported by client" });
          return true;
        }
        if (isBinaryPath(message.path) && !supportsAttachments) {
          send({ type: "error", detail: "attachment sync not supported by client" });
          return true;
        }
        if (!encodingMatchesPath(message.path, message.encoding)) {
          send({ type: "error", detail: `invalid encoding for: ${message.path}` });
          return true;
        }
        const binary = message.encoding === "base64";
        const encodedTooLarge = binary
          ? message.content.length > Math.ceil((MAX_TRANSFER_FILE_BYTES * 4) / 3) + 4
          : Buffer.byteLength(message.content, "utf8") > MAX_TRANSFER_FILE_BYTES;
        if (encodedTooLarge) {
          send({ type: "error", detail: `file exceeds transfer limit: ${message.path}` });
          return true;
        }
        const content = binary
          ? Buffer.from(message.content, "base64")
          : Buffer.from(message.content, "utf8");
        if (content.length > MAX_TRANSFER_FILE_BYTES) {
          send({ type: "error", detail: `file exceeds transfer limit: ${message.path}` });
          return true;
        }
        const hash = createHash("sha256").update(content).digest("hex");
        if (hash !== message.hash) {
          send({ type: "error", detail: `hash mismatch: ${message.path}` });
          return true;
        }
        const currentHash = await this.sync.hashAsync(message.path);
        const local = localCausalState(this.vc, message.path, currentHash);
        const accepted = message.vc
          ? hash === currentHash || incomingWins(message.vc, local.vc)
          : (message.baseHash ?? null) === currentHash;
        if (!accepted) {
          const merged = await this.mergeRecordUpload(
            message.path,
            message.encoding === "base64" ? null : message.content,
          );
          if (merged !== null) {
            const mergedHash = createHash("sha256").update(merged, "utf8").digest("hex");
            await this.sync.writeAtomicAsync(message.path, merged, message.mtime);
            const mergedVc = this.vc.recordLocal(message.path, mergedHash);
            send({
              type: "fileUploadResult",
              path: message.path,
              accepted: true,
              hash: mergedHash,
              vc: mergedVc,
            });
            return true;
          }
          const conflictPath = (
            !message.vc ||
            compare(message.vc, local.vc ?? {}) !== "b-dominates"
          )
            ? await this.sync.writeConflictAsync(
                message.path,
                content,
                context.clientDeviceName ?? "mobile",
                message.mtime,
              )
            : undefined;
          send({
            type: "fileUploadResult",
            path: message.path,
            accepted: false,
            hash: currentHash ?? undefined,
            conflictPath,
            vc: local.vc,
          });
          return true;
        }
        await this.sync.writeAtomicAsync(message.path, content, message.mtime);
        const storedVc = message.vc
          ? merge(message.vc, local.vc ?? {})
          : this.vc.recordLocal(message.path, hash);
        this.vc.set(message.path, storedVc, "live", hash);
        send({
          type: "fileUploadResult",
          path: message.path,
          accepted: true,
          hash,
          vc: storedVc,
        });
        return true;
      }
      case "fileDelete": {
        if (!supportsBidirectional) {
          send({ type: "error", detail: "bidirectional sync not supported by client" });
          return true;
        }
        if (isBinaryPath(message.path) && !supportsAttachments) {
          send({ type: "error", detail: "attachment sync not supported by client" });
          return true;
        }
        const currentHash = await this.sync.hashAsync(message.path);
        const local = localCausalState(this.vc, message.path, currentHash);
        if (currentHash === null) {
          if (
            message.vc &&
            local.state !== "deleted" &&
            !incomingWins(message.vc, local.vc, true)
          ) {
            send({
              type: "fileDeleteResult",
              path: message.path,
              deleted: false,
              currentHash: undefined,
              vc: local.vc,
            });
            return true;
          }
          const storedVc = message.vc ? merge(message.vc, local.vc ?? {}) : local.vc;
          if (storedVc) this.vc.set(message.path, storedVc, "deleted", "");
          send({
            type: "fileDeleteResult",
            path: message.path,
            deleted: true,
            vc: storedVc,
          });
          return true;
        }
        const causalAccepted = message.vc
          ? incomingWins(message.vc, local.vc)
          : currentHash === message.baseHash;
        if (!causalAccepted) {
          send({
            type: "fileDeleteResult",
            path: message.path,
            deleted: false,
            currentHash: currentHash ?? undefined,
            vc: local.vc,
          });
          return true;
        }
        await this.sync.deleteWithBackupAsync(message.path);
        const storedVc = message.vc
          ? merge(message.vc, local.vc ?? {})
          : this.vc.recordLocalDelete(message.path);
        this.vc.set(message.path, storedVc, "deleted", "");
        send({ type: "fileDeleteResult", path: message.path, deleted: true, vc: storedVc });
        return true;
      }
      default:
        return false;
    }
  }

  /** Merges a stale record upload instead of creating a file-level conflict. */
  private async mergeRecordUpload(path: string, incoming: string | null): Promise<string | null> {
    if (incoming === null) return null;
    const current = await this.sync.readForTransferAsync(path, true);
    if (!current || current.encoding !== "utf8") return null;
    return mergeRecordFile(path, "FlareIns", null, current.content, incoming);
  }
}

function isBinaryPath(value: string): boolean {
  return !isTextVaultPath(value.replace(/\\/g, "/"));
}

function encodingMatchesPath(pathValue: string, encoding: string | undefined): boolean {
  const binary = isBinaryPath(pathValue);
  return binary ? encoding === "base64" : encoding === undefined || encoding === "utf8";
}
