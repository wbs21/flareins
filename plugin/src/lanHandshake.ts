import net from "node:net";
import { randomBytes } from "node:crypto";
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
  CAPABILITY_PAGED_LIST,
  CAPABILITY_REPLAY,
  FrameDecoder,
  MAX_FRAME_BYTES,
  PROTOCOL_VERSION,
  challengeResponse,
  frameContext,
  isValidPermanentKey,
  keyId,
  type KeyEntry,
  sessionKey,
  sealFrame,
  type Message,
} from "./protocol.js";
import { ChunkTransferStore } from "./lanTransfers.js";
import { estimateMessageBytes, isPairingField } from "./lanMessageGuards.js";

export interface PairingRequest {
  clientId: string;
  deviceName: string;
  host: string;
}

export interface PairingManager {
  isTrusted(clientId: string): boolean;
  requestApproval(request: PairingRequest, signal?: AbortSignal): Promise<boolean>;
}

/** Negotiated per-connection capabilities passed to the protocol router. */
export interface LanRouteContext {
  supportsAttachments: boolean;
  supportsBidirectional: boolean;
  supportsHistory: boolean;
  clientDeviceName?: string;
  supportsRename: boolean;
  supportsChunks: boolean;
  supportsPagedList: boolean;
  transfers: ChunkTransferStore;
}

export interface LanHandshakeOptions {
  socket: net.Socket;
  remoteKey: string;
  syncCode: string;
  currentSyncCode?: () => string;
  codeExpired?: () => boolean;
  permanentSecrets?: () => Array<{ clientId: string; secret: string }>;
  pairing: PairingManager;
  syncRecoveryHistory: boolean;
  blockedDeviceIds?: Set<string>;
  onPermanentKey?: (clientId: string, secret: string) => void;
  onDebug?: (message: string) => void;
  onAuthenticated: (send: (message: Message) => void) => void;
  onRateLimitSuccess: () => void;
  onRateLimitFailure: () => void;
  route: (message: Message, send: (message: Message) => void, context: LanRouteContext) => Promise<void>;
  withMutationLock: <T>(operation: () => Promise<T>) => Promise<T>;
}

const MAX_PENDING_MESSAGES = 16;
const MAX_PENDING_BYTES = 16 * 1024 * 1024;
const MAX_HANDSHAKE_FRAME_BYTES = 64 * 1024;
const HANDSHAKE_TIMEOUT_MS = 15_000;
const MUTATING_MESSAGE_TYPES: ReadonlySet<Message["type"]> = new Set([
  "requestFileList",
  "requestFileListPaged",
  "fileUpload",
  "fileDelete",
  "fileRename",
  "fileChunkEnd",
  "historyPush",
]);

/**
 * Owns the authenticated state of one TCP connection: frame decoding, the
 * challenge response, capability negotiation, pairing and replay/AAD setup.
 */
export class LanHandshake {
  private readonly decoder: FrameDecoder;
  private readonly keysByKid = new Map<string, KeyEntry>();
  private readonly initialCode: string;
  private readonly codeUsable: boolean;
  private readonly connectionKey: Buffer;
  private readonly transfers = new ChunkTransferStore();
  private readonly pending: Message[] = [];
  private readonly handshakeDeadline: NodeJS.Timeout;
  private authenticated = false;
  private paired = false;
  private pairingInFlight = false;
  private supportsAttachments = false;
  private supportsBidirectional = false;
  private supportsDeviceConfirmation = false;
  private supportsHistory = false;
  private supportsRename = false;
  private supportsChunks = false;
  private supportsPagedList = false;
  private replayEnabled = false;
  private replayBaseAad = "";
  private replaySendSequence = 0;
  private activeAad: string | undefined;
  private clientDeviceName: string | undefined;
  private clientDeviceId = "";
  private pendingBytes = 0;
  private pairingAbort: AbortController | null = null;

  constructor(private readonly options: LanHandshakeOptions) {
    const socket = options.socket;
    const initialCode = options.currentSyncCode?.() ?? options.syncCode;
    const codeUsable = !!initialCode && !options.codeExpired?.();
    this.initialCode = initialCode;
    this.codeUsable = codeUsable;
    this.connectionKey = codeUsable ? sessionKey(initialCode) : randomBytes(32);
    for (const { secret } of options.permanentSecrets?.() ?? []) {
      const id = keyId(secret);
      this.keysByKid.set(id, { key: sessionKey(secret), secret, kid: id });
    }
    this.decoder = new FrameDecoder(
      this.connectionKey,
      MAX_HANDSHAKE_FRAME_BYTES,
      undefined,
      (kid) => {
        if (kid) return this.keysByKid.get(kid);
        // A connection accepted while the short-lived code was live stays bound
        // to that code for its lifetime. Without a live code, kid-less frames
        // never receive a key that can be derived from an empty code.
        return codeUsable ? { key: this.connectionKey, secret: initialCode, kid: "" } : undefined;
      },
    );
    this.handshakeDeadline = setTimeout(() => {
      if (!this.authenticated) socket.destroy();
    }, HANDSHAKE_TIMEOUT_MS);
    this.handshakeDeadline.unref?.();
  }

  send = (message: Message): void => {
    const socket = this.options.socket;
    if (socket.destroyed) return;
    const kid = this.decoder.kid;
    const key = kid ? this.keysByKid.get(kid)?.key ?? this.connectionKey : this.connectionKey;
    const aad = this.replayEnabled
      ? `${this.replayBaseAad}\u001fs2c\u001f${this.replaySendSequence++}`
      : this.activeAad;
    socket.write(sealFrame(message, key, aad, kid));
  };

  /** Feeds one TCP chunk through the serialized frame handler. */
  async push(chunk: Buffer): Promise<void> {
    const socket = this.options.socket;
    if (socket.destroyed) return;
    let frames: unknown[];
    try {
      frames = this.decoder.push(chunk);
    } catch {
      this.options.onRateLimitFailure();
      this.options.onDebug?.(`handshake decode failed from ${this.options.remoteKey}`);
      this.decoder.reset();
      socket.destroy();
      return;
    }
    for (const raw of frames) {
      try {
        await this.processFrame(raw as Message);
      } catch (error) {
        this.sendError(error);
      }
    }
  }

  close(): void {
    clearTimeout(this.handshakeDeadline);
    this.pairingAbort?.abort();
    this.pairingAbort = null;
    this.decoder.reset();
  }

  private async processFrame(message: Message): Promise<void> {
    if (!this.authenticated) {
      await this.processHello(message);
      return;
    }

    if (!this.paired) {
      if (this.supportsDeviceConfirmation && message.type === "pairRequest") {
        if (this.options.blockedDeviceIds?.has(message.clientId)) {
          this.send({ type: "pairResult", approved: false, message: "device is blocked" });
          this.options.socket.end();
          return;
        }
        if (
          !isPairingField(message.clientId, 256) ||
          !isPairingField(message.deviceName, 256)
        ) {
          this.send({ type: "error", detail: "invalid pairing request" });
          return;
        }
        this.beginPairing({
          clientId: message.clientId,
          deviceName: message.deviceName,
          host: this.options.remoteKey,
        }, false);
      } else {
        const messageBytes = estimateMessageBytes(message);
        if (
          this.pending.length >= MAX_PENDING_MESSAGES ||
          this.pendingBytes + messageBytes > MAX_PENDING_BYTES
        ) {
          this.send({ type: "error", detail: "too many queued messages" });
          this.options.socket.end();
          return;
        }
        this.pending.push(message);
        this.pendingBytes += messageBytes;
      }
      return;
    }

    await this.processMessage(message);
  }

  private async processHello(message: Message): Promise<void> {
    if (message.type !== "hello") {
      this.send({ type: "error", detail: "handshake required" });
      return;
    }
    const handshakeEntry = this.decoder.kid ? this.keysByKid.get(this.decoder.kid) : undefined;
    const currentCode = this.options.currentSyncCode?.() ?? this.options.syncCode;
    if (
      this.decoder.kid
        ? !handshakeEntry
        : (!this.initialCode || this.options.codeExpired?.() || currentCode !== this.initialCode)
    ) {
      // A kid-less handshake is only valid while the short-lived code is
      // alive and still current. Never fall back to sessionKey("") after
      // pairing clears it.
      this.options.socket.end();
      return;
    }
    const handshakeSecret = handshakeEntry?.secret ?? this.initialCode;
    const expected = challengeResponse(message.challenge, handshakeSecret);
    if (message.version !== PROTOCOL_VERSION) {
      this.send({ type: "error", detail: "unsupported protocol version" });
      this.options.socket.end();
      return;
    }
    const wantsReplay =
      (message.capabilities?.includes(CAPABILITY_REPLAY) ?? false) &&
      (message.capabilities?.includes(CAPABILITY_AAD) ?? false);
    let clientNonce: string | undefined;
    let serverNonce: string | undefined;
    if (wantsReplay) {
      if (
        typeof message.nonce !== "string" ||
        message.nonce.length < 16 ||
        message.nonce.length > 128
      ) {
        this.send({ type: "error", detail: "invalid replay nonce" });
        this.options.socket.end();
        return;
      }
      clientNonce = message.nonce;
      serverNonce = randomBytes(18).toString("base64url");
    }
    this.send({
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
        ...(message.capabilities?.includes(CAPABILITY_PAGED_LIST) ? [CAPABILITY_PAGED_LIST] : []),
        ...(wantsReplay ? [CAPABILITY_REPLAY] : []),
      ],
      ...(serverNonce ? { nonce: serverNonce } : {}),
    });
    this.authenticated = true;
    clearTimeout(this.handshakeDeadline);
    this.decoder.setMaxFrameBytes(MAX_FRAME_BYTES);
    this.options.onRateLimitSuccess();
    this.supportsAttachments = message.capabilities?.includes(CAPABILITY_ATTACHMENTS) ?? false;
    this.supportsBidirectional = message.capabilities?.includes(CAPABILITY_BIDIRECTIONAL) ?? false;
    this.supportsDeviceConfirmation =
      message.capabilities?.includes(CAPABILITY_DEVICE_CONFIRMATION) ?? false;
    this.supportsHistory = message.capabilities?.includes(CAPABILITY_HISTORY) ?? false;
    this.supportsRename = message.capabilities?.includes(CAPABILITY_RENAME) ?? false;
    this.supportsChunks = message.capabilities?.includes(CAPABILITY_CHUNKS) ?? false;
    this.supportsPagedList = message.capabilities?.includes(CAPABILITY_PAGED_LIST) ?? false;
    if (message.capabilities?.includes(CAPABILITY_AAD)) {
      this.activeAad = frameContext();
      this.decoder.setAad(this.activeAad);
    }
    if (wantsReplay && clientNonce && serverNonce) {
      this.replayEnabled = true;
      this.replayBaseAad = `${frameContext()}\u001f${clientNonce}\u001f${serverNonce}`;
      this.replaySendSequence = 0;
      this.activeAad = this.replayBaseAad;
      this.decoder.setSequencedAad(this.replayBaseAad, "c2s");
    }
    this.options.onAuthenticated(this.send);
    if (!this.supportsDeviceConfirmation) {
      this.beginPairing({
        clientId: `legacy:${this.options.remoteKey}`,
        deviceName: `Device at ${this.options.remoteKey}`,
        host: this.options.remoteKey,
      }, true);
    }
  }

  private async processMessage(message: Message): Promise<void> {
    if (message.type === "ping") {
      this.send({ type: "pong" });
      return;
    }
    if (message.type === "pairRequest") {
      if (!this.paired && this.options.codeExpired?.() &&
          !this.options.pairing.isTrusted(message.clientId)) {
        this.send({ type: "pairResult", approved: false, message: "connection code expired" });
        return;
      }
      this.send({
        type: "pairResult",
        approved: this.paired,
        message: this.paired ? "" : "device is not paired",
      });
      return;
    }
    if (message.type === "pairKeyOffer") {
      if (!this.paired || !this.clientDeviceId || !isValidPermanentKey(message.secret)) {
        this.send({ type: "pairKeyAck", ok: false });
        return;
      }
      this.options.onPermanentKey?.(this.clientDeviceId, message.secret);
      this.send({ type: "pairKeyAck", ok: true });
      return;
    }
    const route = () => this.options.route(message, this.send, {
      supportsAttachments: this.supportsAttachments,
      supportsBidirectional: this.supportsBidirectional,
      supportsHistory: this.supportsHistory,
      clientDeviceName: this.clientDeviceName,
      supportsRename: this.supportsRename,
      supportsChunks: this.supportsChunks,
      supportsPagedList: this.supportsPagedList,
      transfers: this.transfers,
    });
    if (MUTATING_MESSAGE_TYPES.has(message.type)) {
      await this.options.withMutationLock(route);
    } else {
      await route();
    }
  }

  private sendError = (error: unknown): void => {
    try {
      this.send({ type: "error", detail: String((error as Error).message ?? error) });
    } catch {
      this.options.socket.destroy();
    }
  };

  private async processPending(): Promise<void> {
    while (this.paired && this.pending.length > 0) {
      const message = this.pending.shift()!;
      this.pendingBytes = Math.max(0, this.pendingBytes - estimateMessageBytes(message));
      try {
        await this.processMessage(message);
      } catch (error) {
        this.sendError(error);
      }
    }
  }

  private beginPairing(request: PairingRequest, legacy: boolean): void {
    const socket = this.options.socket;
    if (this.pairingInFlight || this.paired) return;
    this.pairingInFlight = true;
    this.clientDeviceName = request.deviceName;
    this.clientDeviceId = request.clientId;
    const abort = new AbortController();
    this.pairingAbort = abort;
    const approval = this.options.pairing.isTrusted(request.clientId)
      ? Promise.resolve(true)
      : this.options.pairing.requestApproval(request, abort.signal);
    void approval
      .catch(() => false)
      .then(async (approved) => {
        this.paired = approved && !socket.destroyed;
        if (!legacy) {
          this.send({
            type: "pairResult",
            approved: this.paired,
            message: this.paired ? "" : "device confirmation denied",
          });
        }
        if (this.paired) {
          await this.processPending();
        } else {
          if (legacy && !socket.destroyed) {
            this.send({ type: "error", detail: "device confirmation denied" });
          }
          socket.end();
        }
      })
      .catch(this.sendError)
      .finally(() => {
        if (this.pairingAbort === abort) this.pairingAbort = null;
        this.pairingInFlight = false;
      });
  }
}
