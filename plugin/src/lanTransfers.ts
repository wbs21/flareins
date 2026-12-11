import { createHash } from "node:crypto";
import { MAX_TRANSFER_FILE_BYTES } from "./vaultSync.js";
import type { VectorClock } from "./protocol.js";

export interface IncomingTransfer {
  path: string;
  total: number;
  hash: string;
  size: number;
  mtime: number;
  encoding: string;
  baseHash?: string;
  vc?: VectorClock;
  parts: Map<number, Buffer>;
  receivedBytes: number;
}

export interface TransferStats {
  bytes: number;
}

export type CompletedTransfer =
  | { ok: true; transfer: IncomingTransfer; bytes: Buffer }
  | { ok: false; reason: "unknown" | "incomplete" | "hash" };

export const MAX_ACTIVE_TRANSFERS = 16;
export const MAX_BUFFERED_TRANSFER_BYTES = 2 * MAX_TRANSFER_FILE_BYTES;

/** Owns the memory and lifecycle of chunked uploads for one LAN connection. */
export class ChunkTransferStore {
  private readonly transfers = new Map<string, IncomingTransfer>();
  private readonly stats: TransferStats = { bytes: 0 };

  has(id: string): boolean {
    return this.transfers.has(id);
  }

  start(id: string, transfer: IncomingTransfer): void {
    this.transfers.set(id, transfer);
    if (this.transfers.size <= MAX_ACTIVE_TRANSFERS) return;
    const oldest = this.transfers.keys().next().value as string | undefined;
    if (oldest === undefined) return;
    const stale = this.transfers.get(oldest);
    if (stale) this.stats.bytes = Math.max(0, this.stats.bytes - stale.receivedBytes);
    this.transfers.delete(oldest);
  }

  accept(id: string, index: unknown, data: unknown): boolean {
    const transfer = this.transfers.get(id);
    if (!transfer) return false;
    if (
      !Number.isSafeInteger(index) ||
      (index as number) < 0 ||
      (index as number) >= transfer.total ||
      transfer.parts.has(index as number) ||
      typeof data !== "string"
    ) {
      return false;
    }
    const chunk = Buffer.from(data, "base64");
    // Bound every transfer by its declared size so a malformed or hostile
    // client cannot accumulate far more than the 64 MiB file limit in RAM.
    if (
      transfer.receivedBytes + chunk.length > transfer.size ||
      this.stats.bytes + chunk.length > MAX_BUFFERED_TRANSFER_BYTES
    ) {
      return false;
    }
    transfer.parts.set(index as number, chunk);
    transfer.receivedBytes += chunk.length;
    this.stats.bytes += chunk.length;
    return true;
  }

  /** Removes a transfer and validates that its declared shape and hash match. */
  complete(id: string): CompletedTransfer {
    const transfer = this.transfers.get(id);
    if (!transfer) return { ok: false, reason: "unknown" };
    this.transfers.delete(id);
    this.stats.bytes = Math.max(0, this.stats.bytes - transfer.receivedBytes);
    if (transfer.parts.size !== transfer.total) return { ok: false, reason: "incomplete" };
    const bytes = Buffer.concat(
      Array.from({ length: transfer.total }, (_, index) => transfer.parts.get(index) ?? Buffer.alloc(0)),
    );
    if (
      bytes.length !== transfer.size ||
      createHash("sha256").update(bytes).digest("hex") !== transfer.hash
    ) {
      return { ok: false, reason: "hash" };
    }
    return { ok: true, transfer, bytes };
  }
}
