import {
  createHash,
  createHmac,
  createCipheriv,
  createDecipheriv,
  hkdfSync,
  randomBytes,
  type BinaryLike,
} from "node:crypto";
import {
  GENERATED_CAPABILITY_AAD,
  GENERATED_CAPABILITY_ATTACHMENTS,
  GENERATED_CAPABILITY_BIDIRECTIONAL,
  GENERATED_CAPABILITY_CHUNKS,
  GENERATED_CAPABILITY_CLOCKS,
  GENERATED_CAPABILITY_DEVICE_CONFIRMATION,
  GENERATED_CAPABILITY_HISTORY,
  GENERATED_CAPABILITY_KEY_ID,
  GENERATED_CAPABILITY_PAGED_LIST,
  GENERATED_CAPABILITY_PAIR_KEY,
  GENERATED_CAPABILITY_REPLAY,
  GENERATED_CAPABILITY_RENAME,
  GENERATED_PROTOCOL_VERSION,
} from "./lanProtocolGenerated.js";

/**
 * LAN protocol v1, byte-compatible with the iOS `LANProtocol`.
 * HKDF-SHA256: sync code -> 256-bit session key; AES-256-GCM frames with a
 * 4-byte big-endian length prefix. The desktop is the TCP server.
 */
export const PROTOCOL_VERSION = GENERATED_PROTOCOL_VERSION;
export const SERVICE_TYPE = "_flareins._tcp";
export const SERVICE_DOMAIN = "local.";
export const CAPABILITY_ATTACHMENTS = GENERATED_CAPABILITY_ATTACHMENTS;
export const CAPABILITY_BIDIRECTIONAL = GENERATED_CAPABILITY_BIDIRECTIONAL;
export const CAPABILITY_DEVICE_CONFIRMATION = GENERATED_CAPABILITY_DEVICE_CONFIRMATION;
export const CAPABILITY_HISTORY = GENERATED_CAPABILITY_HISTORY;
export const CAPABILITY_CLOCKS = GENERATED_CAPABILITY_CLOCKS;
export const CAPABILITY_AAD = GENERATED_CAPABILITY_AAD;
export const CAPABILITY_RENAME = GENERATED_CAPABILITY_RENAME;
export const CAPABILITY_CHUNKS = GENERATED_CAPABILITY_CHUNKS;
export const CAPABILITY_PAIR_KEY = GENERATED_CAPABILITY_PAIR_KEY;
export const CAPABILITY_KEY_ID = GENERATED_CAPABILITY_KEY_ID;
export const CAPABILITY_REPLAY = GENERATED_CAPABILITY_REPLAY;
export const CAPABILITY_PAGED_LIST = GENERATED_CAPABILITY_PAGED_LIST;

/** Causal version for one device; missing components are zero. */
export type VectorClock = Record<string, number>;
const MIN_FRAME_BYTES = 12 + 16;
export const MAX_FRAME_BYTES = 256 * 1024 * 1024;

/** High bit of the 4-byte length prefix: the frame carries a key id. */
const KID_FLAG = 0x80000000;
const HKDF_SALT = "flareins-lan-v1";
const HKDF_INFO = "session-key";

export function sessionKey(syncCode: string): Buffer {
  const derived = hkdfSync(
    "sha256",
    Buffer.from(syncCode, "utf8") as BinaryLike,
    Buffer.from(HKDF_SALT, "utf8"),
    Buffer.from(HKDF_INFO, "utf8"),
    32
  );
  return Buffer.from(derived);
}

/** HMAC tag for discovery; reveals neither the code nor its HKDF session key. */
export function codeTag(syncCode: string): string {
  return createHmac("sha256", sessionKey(syncCode))
    .update(Buffer.from("flareins/pair-tag/v1", "utf8"))
    .digest("base64");
}

/** Stable, short id for a permanent key; must match the Kotlin derivation. */
export function keyId(secret: string): string {
  return `p:${createHash("sha256").update(`flareins-key-id|${secret}`, "utf8").digest("hex").slice(0, 8)}`;
}

/** A permanent pairing key is 128-512 bits of hex. */
export function isValidPermanentKey(value: string): boolean {
  return value.length >= 32 && value.length <= 128 && /^[0-9a-fA-F]+$/.test(value);
}

/** Desktop proves it holds the sync code: SHA256(challenge || syncCode) hex. */
export function challengeResponse(challenge: string, syncCode: string): string {
  return createHash("sha256")
    .update(Buffer.from(challenge, "utf8"))
    .update(Buffer.from(syncCode, "utf8"))
    .digest("hex");
}

/** Binds ciphertext to the protocol and vault; used when aad-v1 is negotiated. */
export function frameContext(): string {
  return ["flareins", "frame", String(PROTOCOL_VERSION), "v1"].join("\u001f");
}

/** Seal a JSON message into [4-byte length][nonce|ciphertext|tag]. */
export function sealFrame(message: unknown, key: Buffer, aad?: string, kid?: string): Buffer {
  const payload = Buffer.from(JSON.stringify(message), "utf8");
  const nonce = randomBytes(12);
  const cipher = createCipheriv("aes-256-gcm", key, nonce);
  if (aad) cipher.setAAD(Buffer.from(aad, "utf8"));
  const ciphertext = Buffer.concat([cipher.update(payload), cipher.final()]);
  const tag = cipher.getAuthTag();
  const idBytes = kid ? Buffer.from(kid, "utf8") : Buffer.alloc(0);
  if (idBytes.length > 255) throw new Error("invalid key id");
  const combined = Buffer.concat([
    idBytes.length > 0 ? Buffer.from([idBytes.length]) : Buffer.alloc(0),
    idBytes,
    nonce,
    ciphertext,
    tag,
  ]);
  if (combined.length > MAX_FRAME_BYTES) {
    throw new Error("outgoing encrypted frame exceeds size limit");
  }
  const length = Buffer.alloc(4);
  length.writeUInt32BE((combined.length | (idBytes.length > 0 ? KID_FLAG : 0)) >>> 0, 0);
  return Buffer.concat([length, combined]);
}

/** Inverse of sealFrame. Throws on auth failure or truncated frame. */
export function openFrame(combined: Buffer, key: Buffer, aad?: string): unknown {
  if (combined.length < MIN_FRAME_BYTES || combined.length > MAX_FRAME_BYTES) {
    throw new Error("invalid encrypted frame length");
  }
  const nonce = combined.subarray(0, 12);
  const tag = combined.subarray(combined.length - 16);
  const ciphertext = combined.subarray(12, combined.length - 16);
  const decipher = createDecipheriv("aes-256-gcm", key, nonce);
  if (aad) decipher.setAAD(Buffer.from(aad, "utf8"));
  decipher.setAuthTag(tag);
  const payload = Buffer.concat([decipher.update(ciphertext), decipher.final()]);
  return JSON.parse(payload.toString("utf8"));
}

export interface KeyEntry {
  key: Buffer;
  secret: string;
  kid: string;
}

/** Incremental frame decoder over a TCP stream, with per-frame key selection. */
export class FrameDecoder {
  private header: Buffer = Buffer.alloc(0);
  private chunks: Buffer[] = [];
  private frameBytes = 0;
  private frameLength: number | null = null;
  private maxFrameBytes: number;
  private activeKid: string | undefined;
  private keyResolver: (kid?: string) => KeyEntry | undefined;
  private sequenced = false;
  private sequenceDirection = "";
  private receiveSequence = 0;

  constructor(
    key: Buffer,
    maxFrameBytes = MAX_FRAME_BYTES,
    private aad?: string,
    keyResolver?: (kid?: string) => KeyEntry | undefined,
  ) {
    this.keyResolver = keyResolver ?? ((kid) =>
      kid ? undefined : { key, secret: "", kid: "" });
    this.maxFrameBytes = validMaxFrameBytes(maxFrameBytes);
  }

  /** Key id carried by the most recent frame; undefined for legacy frames. */
  get kid(): string | undefined {
    return this.activeKid;
  }

  setKeyResolver(resolver: (kid?: string) => KeyEntry | undefined): void {
    this.keyResolver = resolver;
  }

  push(chunk: Buffer): unknown[] {
    const out: unknown[] = [];
    let offset = 0;
    while (offset < chunk.length) {
      if (this.frameLength === null) {
        const needed = 4 - this.header.length;
        const taken = Math.min(needed, chunk.length - offset);
        this.header = this.header.length === 0
          ? chunk.subarray(offset, offset + taken)
          : Buffer.concat([this.header, chunk.subarray(offset, offset + taken)]);
        offset += taken;
        if (this.header.length < 4) break;
        const rawLength = this.header.readUInt32BE(0);
        const hasKid = (rawLength & KID_FLAG) !== 0;
        const length = rawLength & (KID_FLAG - 1);
        if (length < MIN_FRAME_BYTES || length > this.maxFrameBytes) {
          throw new Error("invalid encrypted frame length");
        }
        this.frameLength = hasKid ? -length : length;
        this.frameBytes = 0;
        this.chunks = [];
      }

      const target = Math.abs(this.frameLength!);
      const needed = target - this.frameBytes;
      const taken = Math.min(needed, chunk.length - offset);
      if (taken <= 0) break;
      this.chunks.push(chunk.subarray(offset, offset + taken));
      this.frameBytes += taken;
      offset += taken;
      if (this.frameBytes < target) break;

      let combined = this.chunks.length === 1
        ? this.chunks[0]
        : Buffer.concat(this.chunks, target);
      let kid: string | undefined;
      if (this.frameLength! < 0) {
        const kidLength = combined[0];
        if (kidLength === 0 || combined.length < 1 + kidLength + MIN_FRAME_BYTES) {
          throw new Error("invalid key id frame");
        }
        kid = combined.subarray(1, 1 + kidLength).toString("utf8");
        combined = combined.subarray(1 + kidLength);
      }
      // Every frame resolves its own key: a legacy frame selects the current
      // discovery code, a kid frame selects that peer's permanent key.
      const entry = this.keyResolver(kid);
      if (!entry) throw new Error(kid === undefined ? "no usable session key" : "unknown key id");
      this.activeKid = kid;
      const frameAad = this.sequenced && this.aad !== undefined
        ? `${this.aad}\u001f${this.sequenceDirection}\u001f${this.receiveSequence}`
        : this.aad;
      const message = openFrame(combined, entry.key, frameAad);
      if (this.sequenced) this.receiveSequence++;
      out.push(message);
      this.header = Buffer.alloc(0);
      this.chunks = [];
      this.frameBytes = 0;
      this.frameLength = null;
    }
    return out;
  }

  reset(): void {
    this.header = Buffer.alloc(0);
    this.chunks = [];
    this.frameBytes = 0;
    this.frameLength = null;
  }

  setMaxFrameBytes(maxFrameBytes: number): void {
    this.maxFrameBytes = validMaxFrameBytes(maxFrameBytes);
  }

  setAad(aad?: string): void {
    this.aad = aad;
    this.sequenced = false;
  }

  /** Enables replay protection: each frame is bound to a direction and counter. */
  setSequencedAad(aad: string, direction: string): void {
    this.aad = aad;
    this.sequenceDirection = direction;
    this.receiveSequence = 0;
    this.sequenced = true;
  }
}

function validMaxFrameBytes(value: number): number {
  if (!Number.isSafeInteger(value) || value < MIN_FRAME_BYTES || value > MAX_FRAME_BYTES) {
    throw new Error("invalid maximum frame size");
  }
  return value;
}

// --- Message types (mirror of Swift Message enum) ---

export interface FileEntry {
  path: string;
  hash: string;
  mtime: number;
  binary?: boolean;
  size?: number;
  vc?: VectorClock;
  state?: "live" | "deleted";
  updatedBy?: string;
}

export interface HistoryEntry {
  path: string;
  id: string;
  createdAt: number;
  size: number;
  hash: string;
  device?: string;
  sourceId?: string;
}

export interface HistorySnapshot {
  path: string;
  id: string;
  createdAt: number;
  content: string;
  hash: string;
  device?: string;
}

export type Message =
  | {
      type: "hello";
      version: number;
      challenge: string;
      capabilities?: string[];
      nonce?: string;
    }
  | {
      type: "helloResponse";
      version: number;
      challengeResponse: string;
      capabilities?: string[];
      nonce?: string;
    }
  | { type: "ping" }
  | { type: "pong" }
  | { type: "pairRequest"; clientId: string; deviceName: string }
  | { type: "pairResult"; approved: boolean; message?: string }
  | { type: "pairKeyOffer"; secret: string }
  | { type: "pairKeyAck"; ok: boolean }
  | { type: "requestFileList" }
  | {
      type: "requestFileListPaged";
      snapshotId?: string;
      cursor?: string;
      limit?: number;
    }
  | {
      type: "fileList";
      entries: FileEntry[];
      knowledge?: VectorClock;
      tombstones?: FileEntry[];
      snapshotId?: string;
      nextCursor?: string;
      done?: boolean;
    }
  | { type: "fileRequest"; path: string }
  | {
      type: "fileContent";
      path: string;
      content: string;
      hash: string;
      mtime: number;
      encoding?: string;
    }
  | {
      type: "fileUpload";
      path: string;
      content: string;
      hash: string;
      mtime: number;
      encoding?: string;
      baseHash?: string;
      vc?: VectorClock;
      author?: string;
    }
  | {
      type: "fileUploadResult";
      path: string;
      accepted: boolean;
      hash?: string;
      conflictPath?: string;
      vc?: VectorClock;
    }
  | { type: "fileDelete"; path: string; baseHash: string; vc?: VectorClock }
  | {
      type: "fileDeleteResult";
      path: string;
      deleted: boolean;
      currentHash?: string;
      vc?: VectorClock;
    }
  | {
      type: "fileRename";
      from: string;
      to: string;
      baseHash: string;
      mtime: number;
      vc?: VectorClock;
    }
  | {
      type: "fileRenameResult";
      from: string;
      to: string;
      applied: boolean;
      conflictPath?: string;
      currentHash?: string;
      vc?: VectorClock;
    }
  | {
      type: "fileChunkStart";
      path: string;
      transferId: string;
      size: number;
      total: number;
      hash: string;
      baseHash?: string;
      mtime: number;
      encoding: string;
      vc?: VectorClock;
    }
  | { type: "fileChunk"; transferId: string; index: number; data: string }
  | { type: "fileChunkAck"; transferId: string; index: number; accepted: boolean }
  | { type: "fileChunkEnd"; transferId: string }
  | { type: "requestHistoryPaths" }
  | { type: "historyPaths"; paths: string[] }
  | { type: "historyRequest"; path: string; limit?: number }
  | { type: "historyList"; path: string; entries: HistoryEntry[] }
  | { type: "historyFetch"; path: string; id: string }
  | {
      type: "historyContent";
      path: string;
      id: string;
      createdAt: number;
      content: string;
      hash: string;
      device?: string;
      sourceId?: string;
    }
  | { type: "historyPush"; snapshots: HistorySnapshot[] }
  | { type: "historyPushResult"; accepted: number }
  | { type: "error"; detail: string };
