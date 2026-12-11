import fs from "node:fs";
import path from "node:path";
import { createHash } from "node:crypto";
import { assertRegularFile } from "./pathSafety.js";
import {
  type RecoveryMetadataStore,
  verifiedSnapshotMetadata,
} from "./recoveryMetadata.js";
import { MAX_RECOVERY_SNAPSHOT_BYTES } from "./recoveryLimits.js";

export interface HistoryEntry {
  path: string;
  id: string;
  createdAt: number;
  size: number;
  hash: string;
  device?: string;
  sourceId?: string;
}

export function normalizeRecoveryTimestamp(value: number): number {
  if (!Number.isFinite(value) || value < 0 || value > Number.MAX_SAFE_INTEGER) {
    throw new Error("invalid recovery timestamp");
  }
  return Math.floor(value);
}

export function recoveryIdTimestamp(id: string): number {
  const timestamp = Number(id.split("_")[0]);
  return Number.isSafeInteger(timestamp) && timestamp >= 0 ? timestamp : 0;
}

export function compareSnapshotsNewestFirst(a: string, b: string): number {
  return recoveryIdTimestamp(b) - recoveryIdTimestamp(a) || b.localeCompare(a);
}

function hash(value: string | Buffer): string {
  return createHash("sha256").update(value).digest("hex");
}

/** Reads one snapshot's bounded content/metadata into a history entry. */
export function readHistoryEntry(
  vaultRoot: string,
  directory: string,
  id: string,
  relative: string,
  metadata: RecoveryMetadataStore,
): HistoryEntry {
  const absolute = path.join(directory, `${id}.md`);
  const stat = assertRegularFile(vaultRoot, absolute, "recovery");
  if (stat.size > MAX_RECOVERY_SNAPSHOT_BYTES) {
    throw new Error("recovery snapshot exceeds size limit");
  }
  const entryMetadata = metadata.read(directory, id);
  const verified = verifiedSnapshotMetadata(entryMetadata, stat);
  let size: number;
  let entryHash: string;
  if (verified) {
    size = verified.size;
    entryHash = verified.hash;
  } else {
    const content = fs.readFileSync(absolute, "utf8");
    size = Buffer.byteLength(content, "utf8");
    entryHash = hash(content);
  }
  return {
    path: relative,
    id,
    createdAt: recoveryIdTimestamp(id) || stat.mtimeMs,
    size,
    hash: entryHash,
    device: typeof entryMetadata.device === "string" ? entryMetadata.device : undefined,
    sourceId: typeof entryMetadata.sourceId === "string" ? entryMetadata.sourceId : undefined,
  };
}

/** Async twin of readHistoryEntry for the request path. */
export async function readHistoryEntryAsync(
  vaultRoot: string,
  directory: string,
  id: string,
  relative: string,
  metadata: RecoveryMetadataStore,
): Promise<HistoryEntry> {
  const absolute = path.join(directory, `${id}.md`);
  const stat = assertRegularFile(vaultRoot, absolute, "recovery");
  if (stat.size > MAX_RECOVERY_SNAPSHOT_BYTES) {
    throw new Error("recovery snapshot exceeds size limit");
  }
  const entryMetadata = await metadata.readAsync(directory, id);
  const verified = verifiedSnapshotMetadata(entryMetadata, stat);
  let size: number;
  let entryHash: string;
  if (verified) {
    size = verified.size;
    entryHash = verified.hash;
  } else {
    const content = await fs.promises.readFile(absolute, "utf8");
    size = Buffer.byteLength(content, "utf8");
    entryHash = hash(content);
  }
  return {
    path: relative,
    id,
    createdAt: recoveryIdTimestamp(id) || stat.mtimeMs,
    size,
    hash: entryHash,
    device: typeof entryMetadata.device === "string" ? entryMetadata.device : undefined,
    sourceId: typeof entryMetadata.sourceId === "string" ? entryMetadata.sourceId : undefined,
  };
}
