import net from "node:net";
import { createHash } from "node:crypto";
import {
  CAPABILITY_HISTORY,
  CAPABILITY_ATTACHMENTS,
  CAPABILITY_AAD,
  CAPABILITY_CLOCKS,
  CAPABILITY_RENAME,
  CAPABILITY_CHUNKS,
  CAPABILITY_PAIR_KEY,
  CAPABILITY_KEY_ID,
  CAPABILITY_BIDIRECTIONAL,
  CAPABILITY_DEVICE_CONFIRMATION,
  FrameDecoder,
  MAX_FRAME_BYTES,
  PROTOCOL_VERSION,
  challengeResponse,
  codeTag,
  frameContext,
  isValidPermanentKey,
  keyId,
  type KeyEntry,
  sessionKey,
  sealFrame,
  type Message,
  type VectorClock,
} from "./protocol.js";
import { MdnsAdvertiser } from "./mdnsAdvertiser.js";
import { DiscoveryResponder } from "./discovery.js";
import { MAX_TRANSFER_FILE_BYTES, VaultSync } from "./vaultSync.js";
import { AuthRateLimiter } from "./rateLimiter.js";
import { MAX_RECOVERY_SNAPSHOT_BYTES, RecoveryStore } from "./recoveryStore.js";
import { compare, merge, VcStore } from "./vcStore.js";
import { join } from "node:path";

export interface PairingRequest {
  clientId: string;
  deviceName: string;
  host: string;
}

export interface PairingManager {
  isTrusted(clientId: string): boolean;
  requestApproval(request: PairingRequest, signal?: AbortSignal): Promise<boolean>;
}

export interface LanServerOptions {
  port: number;
  syncCode: string;
  /** Read the current discovery code live so changing it never restarts paired links. */
  currentSyncCode?: () => string;
  vaultRoot: string;
  deviceName?: string;
  discoveryPort?: number;
  syncRecoveryHistory?: boolean;
  pairing: PairingManager;
  /** Reject handshakes once the connection code has expired. */
  codeExpired?: () => boolean;
  /** Permanent keys assigned at first pairing, used after code expiry. */
  permanentSecrets?: () => Array<{ clientId: string; secret: string }>;
  onPermanentKey?: (clientId: string, secret: string) => void;
  /** Additional discovery tags advertised for already-paired devices. */
  discoveryTags?: () => string[];
  /** Device ids explicitly removed by the user. */
  blockedDeviceIds?: Set<string>;
  onChange?: (status: string) => void;
  onDebug?: (message: string) => void;
}

const MAX_PENDING_MESSAGES = 16;
const MAX_PENDING_BYTES = 16 * 1024 * 1024;
const MAX_CONNECTIONS = 16;
const MAX_HANDSHAKE_FRAME_BYTES = 64 * 1024;

/** TCP server with AES-GCM framing; advertises over Bonjour (DNS-SD). */
export class LanServer {
  private server: net.Server | null = null;
  private advertiser: MdnsAdvertiser | null = null;
  private discovery: DiscoveryResponder | null = null;
  private get key(): Buffer {
    return sessionKey(this.options.currentSyncCode?.() ?? this.options.syncCode);
  }
  private readonly sync: VaultSync;
  private readonly recovery: RecoveryStore;
  private readonly vc: VcStore;
  private readonly rateLimiter = new AuthRateLimiter();
  private readonly sockets = new Set<net.Socket>();
  private readonly socketCrypto = new Map<net.Socket, {
    key: Buffer;
    kid?: string;
    aad?: string;
  }>();
  private actualPort = 0;

  constructor(private readonly options: LanServerOptions) {
    this.sync = new VaultSync(options.vaultRoot);
    this.recovery = new RecoveryStore(options.vaultRoot);
    this.vc = new VcStore(join(options.vaultRoot, ".flareins"));
  }

  /** Records a desktop-side deletion immediately so the next file list carries a tombstone. */
  recordLocalDelete(path: string): void {
    this.vc.recordLocalDelete(path);
  }

  /** Pushes a vault rename to all connected clients that support rename-v1. */
  broadcastRename(from: string, to: string): void {
    let hash: string;
    try {
      hash = this.sync.hash(to) ?? "";
    } catch {
      return;
    }
    const existingFrom = this.vc.meta(from);
    const existingTarget = this.vc.meta(to);
    if (
      existingFrom?.state === "deleted" &&
      existingTarget?.state === "live" &&
      existingTarget.hash === hash
    ) {
      return;
    }
    const vc = this.vc.recordLocalRename(from, to, hash);
    const message: Message = {
      type: "fileRename",
      from,
      to,
      baseHash: "",
      mtime: Date.now(),
      vc,
    };
    for (const socket of this.sockets) {
      if (socket.destroyed) continue;
      const crypto = this.socketCrypto.get(socket);
      if (!crypto) continue;
      socket.write(sealFrame(message, crypto.key, crypto.aad, crypto.kid));
    }
  }

  async start(): Promise<void> {
    if (this.server) return;
    const server = net.createServer((socket) => this.handle(socket));
    this.server = server;
    server.on("error", (error) => {
      this.options.onChange?.(`Server error: ${error.message}`);
    });
    try {
      await new Promise<void>((resolve, reject) => {
        const onStartupError = (error: Error) => reject(error);
        server.once("error", onStartupError);
        server.listen(this.options.port, "0.0.0.0", () => {
          server.off("error", onStartupError);
          resolve();
        });
      });
      const address = server.address();
      const actualPort = typeof address === "object" && address ? address.port : this.options.port;
      this.actualPort = actualPort;
      const tags = this.options.discoveryTags ?? (() => []);
      this.advertiser = new MdnsAdvertiser(actualPort, this.options.deviceName, tags);
      const mdnsReady = await this.advertiser.start();
      this.discovery = new DiscoveryResponder(
        actualPort,
        this.options.deviceName,
        this.options.discoveryPort,
        tags
      );
      const discoveryReady = await this.discovery.start();
      const suffix = mdnsReady || discoveryReady ? "" : " (discovery unavailable)";
      this.options.onChange?.(`Listening on ${actualPort}${suffix}`);
    } catch (error) {
      this.advertiser?.stop();
      this.advertiser = null;
      this.discovery?.stop();
      this.discovery = null;
      if (server.listening) await new Promise<void>((resolve) => server.close(() => resolve()));
      this.server = null;
      throw error;
    }
  }

  async stop(): Promise<void> {
    this.advertiser?.stop();
    this.advertiser = null;
    this.discovery?.stop();
    this.discovery = null;
    const server = this.server;
    this.server = null;
    this.actualPort = 0;
    for (const socket of this.sockets) socket.destroy();
    this.sockets.clear();
    if (server?.listening) {
      await new Promise<void>((resolve) => {
        const timeout = setTimeout(() => {
          resolve();
        }, 2_000);
        server.close(() => {
          clearTimeout(timeout);
          resolve();
        });
      });
    }
    this.options.onChange?.("Stopped");
  }

  get fileCount(): number {
    return this.sync.list().length;
  }

  get port(): number {
    return this.actualPort;
  }

  /**
   * A pairing code is short lived, so a phone that failed a few times with an
   * expired code must not stay blocked when the user generates a fresh QR.
   */
  resetAuthRateLimit(): void {
    this.rateLimiter.reset();
    this.options.onDebug?.("pairing rate limit cleared");
  }

  private handle(socket: net.Socket): void {
    if (this.sockets.size >= MAX_CONNECTIONS) {
      socket.destroy();
      return;
    }
    this.sockets.add(socket);
    socket.once("close", () => {
      this.sockets.delete(socket);
      this.socketCrypto.delete(socket);
    });
    socket.on("error", () => socket.destroy());
    const remoteKey = (socket.remoteAddress ?? "unknown").replace(/^::ffff:/, "");
    if (this.rateLimiter.isBlocked(remoteKey)) {
      this.options.onDebug?.(`blocked connection from ${remoteKey} (auth rate limit)`);
      socket.destroy();
      return;
    }
    // The session key is fixed when the connection is accepted. Pairing clears
    // the one-time code before the pairKeyAck is sent; recomputing this.key
    // afterwards would encrypt the ack with a different key than the client
    // handshook with, and the phone would fail with AEADBadTagException.
    const connectionKey = this.key;
    const keysByKid = new Map<string, KeyEntry>();
    for (const { secret } of this.options.permanentSecrets?.() ?? []) {
      const id = keyId(secret);
      keysByKid.set(id, { key: sessionKey(secret), secret, kid: id });
    }
    const decoder = new FrameDecoder(
      connectionKey,
      MAX_HANDSHAKE_FRAME_BYTES,
      undefined,
      (kid) => {
        if (kid) return keysByKid.get(kid);
        const code = this.options.currentSyncCode?.() ?? this.options.syncCode;
        if (!code || this.options.codeExpired?.()) return undefined;
        return { key: sessionKey(code), secret: code, kid: "" };
      },
    );
    let authenticated = false;
    let paired = false;
    let pairingInFlight = false;
    let supportsAttachments = false;
    let supportsBidirectional = false;
    let supportsDeviceConfirmation = false;
    let supportsHistory = false;
    let supportsRename = false;
    let supportsChunks = false;
    const transfers = new Map<string, {
      path: string; total: number; hash: string; size: number; mtime: number;
      encoding: string; baseHash?: string; vc?: VectorClock; parts: Map<number, Buffer>;
    }>();
    let activeAad: string | undefined;
    let clientDeviceName: string | undefined;
    let clientDeviceId = "";
    const pending: Message[] = [];
    let pendingBytes = 0;
    let pairingAbort: AbortController | null = null;

    const send = (message: Message) => {
      if (socket.destroyed) return;
      const kid = decoder.kid;
      const key = kid ? keysByKid.get(kid)?.key ?? connectionKey : connectionKey;
      socket.write(sealFrame(message, key, activeAad, kid));
    };

    const processMessage = async (message: Message): Promise<void> => {
      if (message.type === "ping") {
        send({ type: "pong" });
        return;
      }
      if (message.type === "pairRequest") {
        if (!paired && this.options.codeExpired?.() &&
            !this.options.pairing.isTrusted(message.clientId)) {
          send({ type: "pairResult", approved: false, message: "connection code expired" });
          return;
        }
        send({ type: "pairResult", approved: paired, message: paired ? "" : "device is not paired" });
        return;
      }
      if (message.type === "pairKeyOffer") {
        if (!paired || !clientDeviceId || !isValidPermanentKey(message.secret)) {
          send({ type: "pairKeyAck", ok: false });
          return;
        }
        this.options.onPermanentKey?.(clientDeviceId, message.secret);
        send({ type: "pairKeyAck", ok: true });
        return;
      }
      await this.route(
        message,
        send,
        supportsAttachments,
        supportsBidirectional,
        supportsHistory,
        clientDeviceName,
        supportsRename,
        supportsChunks,
        transfers,
        send
      );
    };

    const sendError = (error: unknown) => {
      try {
        send({ type: "error", detail: String((error as Error).message ?? error) });
      } catch {
        socket.destroy();
      }
    };

    const processPending = async (): Promise<void> => {
      while (paired && pending.length > 0) {
        const message = pending.shift()!;
        pendingBytes = Math.max(0, pendingBytes - estimateMessageBytes(message));
        try {
          await processMessage(message);
        } catch (error) {
          sendError(error);
        }
      }
    };

    const beginPairing = (request: PairingRequest, legacy: boolean) => {
      if (pairingInFlight || paired) return;
      pairingInFlight = true;
      clientDeviceName = request.deviceName;
      clientDeviceId = request.clientId;
      const abort = new AbortController();
      pairingAbort = abort;
      const approval = this.options.pairing.isTrusted(request.clientId)
        ? Promise.resolve(true)
        : this.options.pairing.requestApproval(request, abort.signal);
      void approval
        .catch(() => false)
        .then(async (approved) => {
          paired = approved && !socket.destroyed;
          if (!legacy) {
            send({
              type: "pairResult",
              approved: paired,
              message: paired ? "" : "device confirmation denied",
            });
          }
          if (paired) {
            await processPending();
          } else {
            if (legacy && !socket.destroyed) {
              send({ type: "error", detail: "device confirmation denied" });
            }
            socket.end();
          }
        })
        .catch(sendError)
        .finally(() => {
          if (pairingAbort === abort) pairingAbort = null;
          pairingInFlight = false;
        });
    };

    socket.on("data", async (chunk) => {
      let frames: unknown[];
      try {
        frames = decoder.push(chunk);
      } catch {
        this.rateLimiter.recordFailure(remoteKey);
        this.options.onDebug?.(`handshake decode failed from ${remoteKey}`);
        decoder.reset();
        socket.destroy();
        return;
      }

      for (const raw of frames) {
        const message = raw as Message;
        try {
          if (!authenticated) {
            if (message.type !== "hello") {
              send({ type: "error", detail: "handshake required" });
              return;
            }
            if (this.options.codeExpired?.() &&
                !(this.options.permanentSecrets?.().length ?? 0)) {
              send({ type: "error", detail: "connection code expired" });
              socket.end();
              return;
            }
            const code = this.options.currentSyncCode?.() ?? this.options.syncCode;
            const handshakeSecret = decoder.kid
              ? keysByKid.get(decoder.kid)?.secret ?? code
              : code;
            const expected = challengeResponse(message.challenge, handshakeSecret);
            if (message.version !== PROTOCOL_VERSION) {
              send({ type: "error", detail: "unsupported protocol version" });
              socket.end();
              return;
            }
            send({
              type: "helloResponse",
              version: PROTOCOL_VERSION,
              challengeResponse: expected,
              capabilities: [
                CAPABILITY_ATTACHMENTS,
                CAPABILITY_BIDIRECTIONAL,
                CAPABILITY_DEVICE_CONFIRMATION,
                ...(this.options.syncRecoveryHistory ? [CAPABILITY_HISTORY] : []),
                ...(message.capabilities?.includes(CAPABILITY_AAD) ? [CAPABILITY_AAD] : []),
                CAPABILITY_CLOCKS,
                ...(message.capabilities?.includes(CAPABILITY_RENAME) ? [CAPABILITY_RENAME] : []),
                ...(message.capabilities?.includes(CAPABILITY_CHUNKS) ? [CAPABILITY_CHUNKS] : []),
                ...(message.capabilities?.includes(CAPABILITY_PAIR_KEY) ? [CAPABILITY_PAIR_KEY] : []),
                ...(message.capabilities?.includes(CAPABILITY_KEY_ID) &&
                  (this.options.permanentSecrets?.().length ?? 0) > 0 ? [CAPABILITY_KEY_ID] : []),
              ],
            });
            authenticated = true;
            decoder.setMaxFrameBytes(MAX_FRAME_BYTES);
            this.rateLimiter.recordSuccess(remoteKey);
            supportsAttachments = message.capabilities?.includes(CAPABILITY_ATTACHMENTS) ?? false;
            supportsBidirectional = message.capabilities?.includes(CAPABILITY_BIDIRECTIONAL) ?? false;
            supportsDeviceConfirmation =
              message.capabilities?.includes(CAPABILITY_DEVICE_CONFIRMATION) ?? false;
            supportsHistory = message.capabilities?.includes(CAPABILITY_HISTORY) ?? false;
            supportsRename = message.capabilities?.includes(CAPABILITY_RENAME) ?? false;
            supportsChunks = message.capabilities?.includes(CAPABILITY_CHUNKS) ?? false;
            if (message.capabilities?.includes(CAPABILITY_AAD)) {
              activeAad = frameContext();
              decoder.setAad(activeAad);
            }
            const activeKid = decoder.kid;
            const activeKey = activeKid
              ? keysByKid.get(activeKid)?.key
              : connectionKey;
            if (activeKey) {
              this.socketCrypto.set(socket, {
                key: activeKey,
                kid: activeKid,
                aad: activeAad,
              });
            }
            if (!supportsDeviceConfirmation) {
              beginPairing({
                clientId: `legacy:${remoteKey}`,
                deviceName: `Device at ${remoteKey}`,
                host: remoteKey,
              }, true);
            }
            return;
          }
          if (!paired) {
            if (supportsDeviceConfirmation && message.type === "pairRequest") {
              if (this.options.blockedDeviceIds?.has(message.clientId)) {
                send({ type: "pairResult", approved: false, message: "device is blocked" });
                socket.end();
                return;
              }
              if (
                !isPairingField(message.clientId, 256) ||
                !isPairingField(message.deviceName, 256)
              ) {
                send({ type: "error", detail: "invalid pairing request" });
                return;
              }
              beginPairing({
                clientId: message.clientId,
                deviceName: message.deviceName,
                host: remoteKey,
              }, false);
            } else {
              const messageBytes = estimateMessageBytes(message);
              if (
                pending.length >= MAX_PENDING_MESSAGES ||
                pendingBytes + messageBytes > MAX_PENDING_BYTES
              ) {
                send({ type: "error", detail: "too many queued messages" });
                socket.end();
                return;
              }
              pending.push(message);
              pendingBytes += messageBytes;
            }
            return;
          }
          await processMessage(message);
        } catch (error) {
          sendError(error);
        }
      }
    });

    socket.on("close", () => {
      pairingAbort?.abort();
      pairingAbort = null;
      decoder.reset();
    });
    // Idle timeout keeps the LAN surface small.
    socket.setTimeout(60_000, () => socket.destroy());
  }

  private async route(
    message: Message,
    send: (m: Message) => void,
    supportsAttachments: boolean,
    supportsBidirectional: boolean,
    supportsHistory: boolean,
    clientDeviceName = "mobile",
    supportsRename = false,
    supportsChunks = false,
    transfers: Map<string, {
      path: string; total: number; hash: string; size: number; mtime: number;
      encoding: string; baseHash?: string; vc?: VectorClock; parts: Map<number, Buffer>;
    }> = new Map(),
    sendChunkAck: (message: Message) => void = () => undefined
  ): Promise<void> {
    if ((message as { type?: string }).type === "query") {
      send({ type: "error", detail: "search disabled; sync only" });
      return;
    }
    const requireHistory = () => {
      if (!this.options.syncRecoveryHistory || !supportsHistory) {
        throw new Error("history sync is disabled");
      }
    };
    switch (message.type) {
      case "requestFileList": {
        const allFiles = await this.sync.listAsync(true);
        this.vc.reconcileLocal(new Map(allFiles.map((file) => [file.path, file.hash])));
        const entries = allFiles.filter((file) => supportsAttachments || !file.binary).map((f) => ({
          path: f.path,
          hash: f.hash,
          mtime: f.mtime,
          binary: f.binary,
          size: f.size,
        }));
        const withVc = entries.map((entry) => ({ ...entry, vc: this.vc.meta(entry.path)?.vc }));
        const tombstones = this.vc.list()
          .filter((meta) => meta.state === "deleted")
          .map((meta) => ({
            path: meta.path, hash: "", mtime: 0, binary: false,
            vc: meta.vc, state: "deleted" as const,
          }));
        send({ type: "fileList", entries: withVc, tombstones, knowledge: this.vc.knowledge() });
        break;
      }
      case "fileRequest": {
        const file = await this.sync.readForTransferAsync(message.path, supportsAttachments);
        if (!file) {
          send({ type: "error", detail: `missing: ${message.path}` });
          break;
        }
        send({
          type: "fileContent",
          path: message.path,
          content: file.content,
          hash: file.hash,
          mtime: file.mtime,
          encoding: file.encoding,
        });
        break;
      }
      case "fileRename": {
        if (!supportsRename || !supportsBidirectional) {
          send({ type: "error", detail: "rename sync not supported by client" });
          break;
        }
        const fromHash = await this.sync.hashAsync(message.from);
        const local = this.localCausalState(message.from, fromHash);
        const accepted = message.vc
          ? fromHash !== null && this.incomingWins(message.vc, local.vc)
          : fromHash === message.baseHash;
        if (!accepted) {
          send({
            type: "fileRenameResult",
            from: message.from, to: message.to, applied: false,
            currentHash: fromHash ?? undefined, vc: local.vc,
          });
          break;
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
        break;
      }
      case "fileChunkStart": {
        if (!supportsChunks || !supportsBidirectional) {
          send({ type: "error", detail: "chunked transfer not supported by client" });
          break;
        }
        if (message.total < 1 || message.total > 4096 || message.size > MAX_TRANSFER_FILE_BYTES) {
          send({ type: "error", detail: "invalid chunked transfer" });
          break;
        }
        transfers.set(message.transferId, {
          path: message.path, total: message.total, hash: message.hash, size: message.size,
          mtime: message.mtime, encoding: message.encoding, baseHash: message.baseHash,
          vc: message.vc, parts: new Map(),
        });
        if (transfers.size > 16) transfers.delete(transfers.keys().next().value as string);
        sendChunkAck({
          type: "fileChunkAck",
          transferId: message.transferId,
          index: -1,
          accepted: true,
        });
        break;
      }
      case "fileChunk": {
        const transfer = transfers.get(message.transferId);
        if (!transfer) {
          sendChunkAck({ type: "fileChunkAck", transferId: message.transferId, index: message.index, accepted: false });
          break;
        }
        if (message.index < 0 || message.index >= transfer.total || transfer.parts.has(message.index)) {
          sendChunkAck({ type: "fileChunkAck", transferId: message.transferId, index: message.index, accepted: false });
          break;
        }
        transfer.parts.set(message.index, Buffer.from(message.data, "base64"));
        sendChunkAck({ type: "fileChunkAck", transferId: message.transferId, index: message.index, accepted: true });
        break;
      }
      case "fileChunkEnd": {
        const transfer = transfers.get(message.transferId);
        if (!transfer) {
          send({ type: "error", detail: "unknown chunked transfer" });
          break;
        }
        transfers.delete(message.transferId);
        if (transfer.parts.size !== transfer.total) {
          send({ type: "error", detail: "incomplete chunked transfer" });
          break;
        }
        const bytes = Buffer.concat(
          Array.from({ length: transfer.total }, (_, index) => transfer.parts.get(index) ?? Buffer.alloc(0))
        );
        if (bytes.length !== transfer.size || createHash("sha256").update(bytes).digest("hex") !== transfer.hash) {
          send({ type: "error", detail: "chunked transfer hash mismatch" });
          break;
        }
        const currentHash = await this.sync.hashAsync(transfer.path);
        const local = this.localCausalState(transfer.path, currentHash);
        const accepted = transfer.vc
          ? transfer.hash === currentHash || this.incomingWins(transfer.vc, local.vc)
          : (transfer.baseHash ?? null) === currentHash;
        if (!accepted) {
          const conflictPath = (
            !transfer.vc ||
            compare(transfer.vc, local.vc ?? {}) !== "b-dominates"
          )
            ? await this.sync.writeConflictAsync(
                transfer.path, bytes, clientDeviceName ?? "mobile", transfer.mtime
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
          break;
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
        break;
      }
      case "fileUpload": {
        if (!supportsBidirectional) {
          send({ type: "error", detail: "bidirectional sync not supported by client" });
          break;
        }
        if (isAttachmentPath(message.path) && !supportsAttachments) {
          send({ type: "error", detail: "attachment sync not supported by client" });
          break;
        }
        if (!encodingMatchesPath(message.path, message.encoding)) {
          send({ type: "error", detail: `invalid encoding for: ${message.path}` });
          break;
        }
        const binary = message.encoding === "base64";
        const content = binary
          ? Buffer.from(message.content, "base64")
          : Buffer.from(message.content, "utf8");
        if (content.length > MAX_TRANSFER_FILE_BYTES) {
          send({ type: "error", detail: `file exceeds transfer limit: ${message.path}` });
          break;
        }
        const hash = createHash("sha256").update(content).digest("hex");
        if (hash !== message.hash) {
          send({ type: "error", detail: `hash mismatch: ${message.path}` });
          break;
        }
        const currentHash = await this.sync.hashAsync(message.path);
        const local = this.localCausalState(message.path, currentHash);
        const accepted = message.vc
          ? hash === currentHash || this.incomingWins(message.vc, local.vc)
          : (message.baseHash ?? null) === currentHash;
        if (!accepted) {
          const conflictPath = (
            !message.vc ||
            compare(message.vc, local.vc ?? {}) !== "b-dominates"
          )
            ? await this.sync.writeConflictAsync(
                message.path,
                content,
                clientDeviceName ?? "mobile",
                message.mtime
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
          break;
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
        break;
      }
      case "fileDelete": {
        if (!supportsBidirectional) {
          send({ type: "error", detail: "bidirectional sync not supported by client" });
          break;
        }
        if (isAttachmentPath(message.path) && !supportsAttachments) {
          send({ type: "error", detail: "attachment sync not supported by client" });
          break;
        }
        const currentHash = await this.sync.hashAsync(message.path);
        const local = this.localCausalState(message.path, currentHash);
        if (currentHash === null) {
          if (
            message.vc &&
            local.state !== "deleted" &&
            !this.incomingWins(message.vc, local.vc, true)
          ) {
            send({
              type: "fileDeleteResult",
              path: message.path,
              deleted: false,
              currentHash: undefined,
              vc: local.vc,
            });
            break;
          }
          const storedVc = message.vc ? merge(message.vc, local.vc ?? {}) : local.vc;
          if (storedVc) this.vc.set(message.path, storedVc, "deleted", "");
          send({
            type: "fileDeleteResult",
            path: message.path,
            deleted: true,
            vc: storedVc,
          });
          break;
        }
        const causalAccepted = message.vc
          ? this.incomingWins(message.vc, local.vc)
          : currentHash === message.baseHash;
        if (!causalAccepted) {
          send({
            type: "fileDeleteResult",
            path: message.path,
            deleted: false,
            currentHash: currentHash ?? undefined,
            vc: local.vc,
          });
          break;
        }
        await this.sync.deleteWithBackupAsync(message.path);
        const storedVc = message.vc
          ? merge(message.vc, local.vc ?? {})
          : this.vc.recordLocalDelete(message.path);
        this.vc.set(message.path, storedVc, "deleted", "");
        send({ type: "fileDeleteResult", path: message.path, deleted: true, vc: storedVc });
        break;
      }
      case "requestHistoryPaths": {
        requireHistory();
        send({ type: "historyPaths", paths: (await this.recovery.pathsAsync()).slice(0, 20) });
        break;
      }
      case "historyRequest": {
        requireHistory();
        const limit = Math.min(Math.max(message.limit ?? 20, 1), 20);
        send({
          type: "historyList",
          path: message.path,
          entries: await this.recovery.listAsync(message.path, limit),
        });
        break;
      }
      case "historyFetch": {
        requireHistory();
        const entry = (await this.recovery.listAsync(message.path)).find((item) => item.id === message.id);
        if (!entry) {
          send({ type: "error", detail: `missing recovery snapshot: ${message.id}` });
          break;
        }
        const content = await this.recovery.readAsync(message.path, message.id);
        const hash = createHash("sha256").update(Buffer.from(content, "utf8")).digest("hex");
        if (hash !== entry.hash) {
          send({ type: "error", detail: `recovery hash mismatch: ${message.id}` });
          break;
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
        break;
      }
      case "historyPush": {
        requireHistory();
        let accepted = 0;
        for (const snapshot of message.snapshots.slice(0, 20)) {
          if (Buffer.byteLength(snapshot.content, "utf8") > MAX_RECOVERY_SNAPSHOT_BYTES) {
            continue;
          }
          const hash = createHash("sha256").update(Buffer.from(snapshot.content, "utf8")).digest("hex");
          if (hash !== snapshot.hash) continue;
          try {
            await this.recovery.importAsync(
              snapshot.path,
              snapshot.content,
              snapshot.createdAt,
              snapshot.device,
              snapshot.id
            );
            accepted++;
          } catch {
            // Invalid snapshots are skipped without aborting the valid batch.
          }
        }
        send({ type: "historyPushResult", accepted });
        break;
      }
      default:
        send({ type: "error", detail: "unsupported message" });
    }
  }

  private localCausalState(
    path: string,
    currentHash: string | null
  ): { vc?: VectorClock; state?: "live" | "deleted" } {
    const existing = this.vc.meta(path);
    if (currentHash === null) {
      if (existing?.state === "live") {
        return { vc: this.vc.recordLocalDelete(path), state: "deleted" };
      }
      return { vc: existing?.vc, state: existing?.state };
    }
    if (existing?.state !== "live" || existing.hash !== currentHash) {
      return { vc: this.vc.recordLocal(path, currentHash), state: "live" };
    }
    return { vc: existing.vc, state: "live" };
  }

  private incomingWins(
    incoming: VectorClock,
    current: VectorClock | undefined,
    equalIsWin = false
  ): boolean {
    if (!current) return true;
    const order = compare(incoming, current);
    return order === "a-dominates" || (equalIsWin && order === "equal");
  }
}

function isPairingField(value: unknown, maxLength: number): value is string {
  return typeof value === "string" && value.trim().length > 0 && value.length <= maxLength;
}

function isAttachmentPath(value: string): boolean {
  return value.replace(/\\/g, "/").startsWith("attachments/");
}

function encodingMatchesPath(pathValue: string, encoding: string | undefined): boolean {
  const binary = isAttachmentPath(pathValue) && !pathValue.toLowerCase().endsWith(".md");
  return binary ? encoding === "base64" : encoding === undefined || encoding === "utf8";
}

function estimateMessageBytes(message: Message): number {
  if ("content" in message && typeof message.content === "string") {
    return Buffer.byteLength(message.content, "utf8") + 512;
  }
  if ("snapshots" in message && Array.isArray(message.snapshots)) {
    let bytes = 512;
    for (const snapshot of message.snapshots) {
      if (typeof snapshot?.content === "string") {
        bytes += Buffer.byteLength(snapshot.content, "utf8") + 512;
      }
    }
    return bytes;
  }
  return Buffer.byteLength(JSON.stringify(message), "utf8");
}

