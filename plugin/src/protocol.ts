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

// Frame encryption and stream decoding are byte-level protocol concerns. They
// remain re-exported here so existing imports from protocol.js stay stable.
export {
  MAX_FRAME_BYTES,
  FrameDecoder,
  challengeResponse,
  codeTag,
  frameContext,
  isValidPermanentKey,
  keyId,
  openFrame,
  sealFrame,
  sessionKey,
  type KeyEntry,
} from "./protocolFrames.js";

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
