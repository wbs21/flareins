import assert from "node:assert/strict";
import { createHash, randomBytes } from "node:crypto";
import dgram from "node:dgram";
import fs from "node:fs";
import net from "node:net";
import os from "node:os";
import path from "node:path";
import {
  CAPABILITY_AAD,
  CAPABILITY_ATTACHMENTS,
  CAPABILITY_BIDIRECTIONAL,
  CAPABILITY_CHUNKS,
  CAPABILITY_CLOCKS,
  CAPABILITY_DEVICE_CONFIRMATION,
  CAPABILITY_HISTORY,
  CAPABILITY_KEY_ID,
  CAPABILITY_PAGED_LIST,
  CAPABILITY_PAIR_KEY,
  CAPABILITY_RENAME,
  CAPABILITY_REPLAY,
  challengeResponse,
  codeTag,
  frameContext,
  FrameDecoder,
  keyId,
  sealFrame,
  sessionKey,
  type Message,
} from "../src/protocol.js";
import { LanServer } from "../src/lanServer.js";
import { AuthRateLimiter } from "../src/rateLimiter.js";
import { validateSyncCode } from "../src/syncCode.js";
import { MAX_TRANSFER_FILE_BYTES, VaultSync } from "../src/vaultSync.js";
import {
  isExcludedVaultPath,
  isMarkdownVaultPath,
  isSyncableVaultPath,
} from "../src/vaultPolicy.js";

const syncCode = "binary-e2e-code";
const port = Number(process.env.FLAREINS_E2E_PORT ?? 18185);
const discoveryPort = Number(process.env.FLAREINS_E2E_DISCOVERY_PORT ?? 18186);
const vault = fs.mkdtempSync(path.join(os.tmpdir(), "flareins-binary-e2e-"));
const contract = JSON.parse(
  fs.readFileSync(path.join(process.cwd(), "..", "contract", "lan-protocol-vectors.json"), "utf8"),
) as {
  protocolVersion: number;
  code: string;
  sessionKeyBase64: string;
  codeTag: string;
  challenge: string;
  challengeResponse: string;
  permanentKey: string;
  keyId: string;
  frameContext: string;
  capabilities: string[];
};
assert.equal(contract.protocolVersion, 1);
assert.equal(sessionKey(contract.code).toString("base64"), contract.sessionKeyBase64);
assert.equal(codeTag(contract.code), contract.codeTag);
assert.equal(challengeResponse(contract.challenge, contract.code), contract.challengeResponse);
assert.equal(keyId(contract.permanentKey), contract.keyId);
assert.equal(frameContext(), contract.frameContext);
assert.deepEqual(contract.capabilities, [
  CAPABILITY_ATTACHMENTS,
  CAPABILITY_BIDIRECTIONAL,
  CAPABILITY_DEVICE_CONFIRMATION,
  CAPABILITY_HISTORY,
  CAPABILITY_CLOCKS,
  CAPABILITY_AAD,
  CAPABILITY_RENAME,
  CAPABILITY_CHUNKS,
  CAPABILITY_PAIR_KEY,
  CAPABILITY_KEY_ID,
  CAPABILITY_REPLAY,
  CAPABILITY_PAGED_LIST,
]);
const attachmentBytes = Buffer.from([0, 1, 2, 127, 128, 255]);
assert.ok(validateSyncCode("12345678"));
assert.ok(validateSyncCode("aaaaaaaa"));
assert.equal(validateSyncCode("orchid-lan-4826"), null);
let now = 0;
const limiter = new AuthRateLimiter(3, 1_000, 500, () => now);
assert.equal(limiter.recordFailure("peer"), false);
assert.equal(limiter.recordFailure("peer"), false);
assert.equal(limiter.recordFailure("peer"), true);
assert.equal(limiter.isBlocked("peer"), true);
now = 501;
assert.equal(limiter.isBlocked("peer"), false);
assert.throws(
  () => new FrameDecoder(sessionKey(syncCode)).push(Buffer.from([0, 0, 0, 1])),
  /invalid encrypted frame length/
);
assert.throws(
  () => new FrameDecoder(sessionKey(syncCode)).push(Buffer.from([0xff, 0xff, 0xff, 0xff])),
  /invalid encrypted frame length/
);
const oversizedHandshake = sealFrame({
  type: "hello",
  version: 1,
  challenge: "x".repeat(70_000),
  capabilities: [],
}, sessionKey(syncCode));
assert.throws(
  () => new FrameDecoder(sessionKey(syncCode), 64 * 1024).push(oversizedHandshake),
  /invalid encrypted frame length/
);
const splitDecoder = new FrameDecoder(sessionKey(syncCode));
const pingFrame = sealFrame({ type: "ping" }, sessionKey(syncCode));
const splitMessages: Message[] = [];
for (const byte of pingFrame) {
  splitMessages.push(...splitDecoder.push(Buffer.from([byte])) as Message[]);
}
assert.deepEqual(splitMessages, [{ type: "ping" }]);
assert.deepEqual(
  new FrameDecoder(sessionKey(syncCode)).push(Buffer.concat([pingFrame, pingFrame])),
  [{ type: "ping" }, { type: "ping" }]
);
const largeDetail = "x".repeat(2 * 1024 * 1024);
const largeFrame = sealFrame({ type: "error", detail: largeDetail }, sessionKey(syncCode));
const largeDecoder = new FrameDecoder(sessionKey(syncCode));
const largeMessages: Message[] = [];
for (let offset = 0; offset < largeFrame.length; offset += 4096) {
  largeMessages.push(...largeDecoder.push(largeFrame.subarray(offset, offset + 4096)) as Message[]);
}
assert.equal(largeMessages.length, 1);
assert.ok(largeMessages[0]?.type === "error" && largeMessages[0].detail.length === largeDetail.length);
fs.mkdirSync(path.join(vault, "attachments"), { recursive: true });
fs.mkdirSync(path.join(vault, "journals"), { recursive: true });
fs.mkdirSync(path.join(vault, "Projects"), { recursive: true });
fs.mkdirSync(path.join(vault, "Data"), { recursive: true });
fs.mkdirSync(path.join(vault, ".obsidian"), { recursive: true });
fs.writeFileSync(path.join(vault, "journals/2026-11-29.md"), "- hello ^abc123\n");
fs.writeFileSync(path.join(vault, "attachments/sample.bin"), attachmentBytes);
fs.writeFileSync(path.join(vault, "Projects/plan.md"), "# Plan\n");
fs.writeFileSync(path.join(vault, "Data/table.csv"), "a,b\n");
fs.writeFileSync(path.join(vault, ".obsidian/workspace.json"), "{}");
assert.equal(isSyncableVaultPath("Projects/plan.md"), true);
assert.equal(isSyncableVaultPath("Data/table.csv"), true);
assert.equal(isExcludedVaultPath(".obsidian/workspace.json"), true);
assert.equal(isExcludedVaultPath("Projects/.trash/old.md"), true);
assert.equal(isMarkdownVaultPath("Projects/PLAN.MD"), true);
assert.equal(isMarkdownVaultPath("Data/table.csv"), false);
const outside = fs.mkdtempSync(path.join(os.tmpdir(), "flareins-outside-"));
fs.writeFileSync(path.join(outside, "secret.md"), "outside secret");
let symlinkCreated = false;
try {
  fs.symlinkSync(path.join(outside, "secret.md"), path.join(vault, "attachments/secret-link.md"));
  symlinkCreated = true;
} catch {
  // Windows may require elevated privileges for symlink creation.
}
let internalSymlinkCreated = false;
const unsafeVault = fs.mkdtempSync(path.join(os.tmpdir(), "flareins-internal-symlink-"));
const unsafeStorage = fs.mkdtempSync(path.join(os.tmpdir(), "flareins-internal-storage-"));
try {
  fs.mkdirSync(path.join(unsafeVault, "attachments"), { recursive: true });
  const unsafeFile = path.join(unsafeVault, "attachments", "delete-me.md");
  fs.writeFileSync(unsafeFile, "keep me");
  fs.symlinkSync(unsafeStorage, path.join(unsafeVault, ".flareins"), "dir");
  internalSymlinkCreated = true;
} catch {
  // Windows may require elevated privileges for symlink creation.
}
if (internalSymlinkCreated) {
  const unsafeFile = path.join(unsafeVault, "attachments", "delete-me.md");
  const unsafeSync = new VaultSync(unsafeVault);
  assert.throws(() => unsafeSync.deleteWithBackup("attachments/delete-me.md"), /symbolic link/);
  assert.equal(fs.readFileSync(unsafeFile, "utf8"), "keep me");
}

const server = new LanServer({
  port,
  discoveryPort,
  syncCode,
  vaultRoot: vault,
  deviceName: "E2E Studio",
  pairing: {
    isTrusted: () => true,
    requestApproval: async () => true,
  },
});
await server.start();

const discovered = await new Promise<{ name: string; port: number }>((resolve, reject) => {
  const socket = dgram.createSocket("udp4");
  const timer = setTimeout(() => {
    socket.close();
    reject(new Error("discovery timeout"));
  }, 2000);
  socket.on("message", (message) => {
    const payload = JSON.parse(message.toString("utf8")) as { name?: string };
    if (payload.name !== "FlareIns on E2E Studio") return;
    clearTimeout(timer);
    socket.close();
    resolve(payload as { name: string; port: number });
  });
  const probe = Buffer.from(JSON.stringify({
    app: "flareins",
    type: "discover",
    version: 1,
  }));
  socket.send(probe, discoveryPort, "127.0.0.1");
});
assert.equal(discovered.name, "FlareIns on E2E Studio");
assert.equal(discovered.port, port);

async function openClient(capabilities: string[]) {
  const key = sessionKey(syncCode);
  const socket = net.createConnection({ host: "127.0.0.1", port });
  const decoder = new FrameDecoder(key);
  const queue: Message[] = [];
  const waiters: Array<(message: Message) => void> = [];
  socket.on("data", (chunk) => {
    for (const raw of decoder.push(chunk as Buffer)) {
      const message = raw as Message;
      const waiter = waiters.shift();
      if (waiter) waiter(message);
      else queue.push(message);
    }
  });
  await new Promise<void>((resolve) => socket.once("connect", resolve));
  const request = async (message: Message): Promise<Message> => {
    const response = queue.length > 0
      ? Promise.resolve(queue.shift()!)
      : new Promise<Message>((resolve) => waiters.push(resolve));
    socket.write(sealFrame(message, key));
    return response;
  };
  const hello = await request({
    type: "hello",
    version: 1,
    challenge: "binary-e2e",
    capabilities,
  });
  assert.equal(hello.type, "helloResponse");
  assert.ok(hello.type === "helloResponse" && hello.capabilities?.includes("bidirectional-v1"));
  if (capabilities.includes("device-confirmation-v1")) {
    const pairing = await request({
      type: "pairRequest",
      clientId: "e2e-client",
      deviceName: "E2E Phone",
    });
    assert.equal(pairing.type, "pairResult");
    assert.ok(pairing.type === "pairResult" && pairing.approved);
  }
  const pong = await request({ type: "ping" });
  assert.equal(pong.type, "pong");
  return { request, close: () => socket.destroy() };
}

try {
  await new Promise<void>((resolve, reject) => {
    const socket = net.createConnection({ host: "127.0.0.1", port });
    const timer = setTimeout(() => {
      socket.destroy();
      reject(new Error("wrong-code connection was not closed"));
    }, 2000);
    socket.on("error", () => {});
    socket.on("close", () => {
      clearTimeout(timer);
      resolve();
    });
    socket.on("connect", () => {
      socket.write(sealFrame({
        type: "hello",
        version: 1,
        challenge: "wrong-code",
        capabilities: [],
      }, sessionKey("incorrect-code")));
    });
  });

  const modern = await openClient([
    "attachments-v1",
    "bidirectional-v1",
    "device-confirmation-v1",
    "paged-list-v1",
  ]);
  const list = await modern.request({ type: "requestFileList" });
  assert.equal(list.type, "fileList");
  if (list.type !== "fileList") throw new Error("missing file list");
  const attachment = list.entries.find((entry) => entry.path === "attachments/sample.bin");
  assert.ok(attachment);
  assert.equal(attachment.binary, true);
  assert.ok(list.entries.find((entry) => entry.path === "Projects/plan.md"));
  const csv = list.entries.find((entry) => entry.path === "Data/table.csv");
  assert.ok(csv);
  assert.equal(csv.binary, true);
  assert.equal(list.entries.some((entry) => entry.path.startsWith(".obsidian/")), false);
  if (symlinkCreated) {
    assert.equal(
      list.entries.some((entry) => entry.path === "attachments/secret-link.md"),
      false
    );
  }

  const pagedEntries: typeof list.entries = [];
  const pagedTombstones: NonNullable<typeof list.tombstones> = [];
  let pageSnapshotId: string | undefined;
  let pageCursor: string | undefined;
  let pages = 0;
  let pageKnowledge: unknown;
  do {
    const page = await modern.request({
      type: "requestFileListPaged",
      ...(pageSnapshotId ? { snapshotId: pageSnapshotId } : {}),
      ...(pageCursor ? { cursor: pageCursor } : {}),
      limit: 1,
    });
    assert.equal(page.type, "fileList");
    if (page.type !== "fileList") throw new Error("missing paged file list");
    if (pages === 0) pageKnowledge = page.knowledge;
    pagedEntries.push(...page.entries);
    if (page.tombstones) pagedTombstones.push(...page.tombstones);
    pageSnapshotId = page.snapshotId;
    pageCursor = page.nextCursor;
    pages++;
    assert.ok(pages < 100, "paged file list did not terminate");
  } while (pageCursor);
  assert.ok(pages > 1, "expected more than one file-list page");
  assert.ok(pageKnowledge);
  assert.deepEqual(
    pagedEntries.map((entry) => entry.path).sort(),
    list.entries.map((entry) => entry.path).sort(),
  );
  assert.deepEqual(
    pagedTombstones.map((entry) => entry.path).sort(),
    (list.tombstones ?? []).map((entry) => entry.path).sort(),
  );

  const replayKey = sessionKey(syncCode);
  const clientNonce = randomBytes(18).toString("base64url");
  const replayDecoder = new FrameDecoder(replayKey);
  const replayQueue: Message[] = [];
  const replayWaiters: Array<(message: Message) => void> = [];
  const replaySocket = net.createConnection({ host: "127.0.0.1", port });
  replaySocket.on("error", () => {});
  replaySocket.on("data", (chunk) => {
    try {
      for (const raw of replayDecoder.push(chunk as Buffer)) {
        const message = raw as Message;
        const waiter = replayWaiters.shift();
        if (waiter) waiter(message);
        else replayQueue.push(message);
      }
    } catch {
      // A rejected replayed frame closes the socket.
    }
  });
  await new Promise<void>((resolve) => replaySocket.once("connect", resolve));
  const replayWrite = (frame: Buffer): Promise<Message> => {
    const response = replayQueue.length > 0
      ? Promise.resolve(replayQueue.shift()!)
      : new Promise<Message>((resolve) => replayWaiters.push(resolve));
    replaySocket.write(frame);
    return response;
  };
  const replayHello = await replayWrite(sealFrame({
    type: "hello",
    version: 1,
    challenge: "replay-e2e",
    capabilities: [CAPABILITY_AAD, CAPABILITY_REPLAY],
    nonce: clientNonce,
  }, replayKey));
  assert.equal(replayHello.type, "helloResponse");
  assert.ok(replayHello.type === "helloResponse");
  assert.ok(replayHello.capabilities?.includes(CAPABILITY_REPLAY));
  assert.ok(replayHello.nonce);
  const replayBase = `${frameContext()}\u001f${clientNonce}\u001f${replayHello.nonce}`;
  replayDecoder.setSequencedAad(replayBase, "s2c");
  const pingFrame = sealFrame(
    { type: "ping" },
    replayKey,
    `${replayBase}\u001fc2s\u001f0`,
  );
  const replayPong = await replayWrite(pingFrame);
  assert.equal(replayPong.type, "pong");
  const replayClosed = new Promise<void>((resolve) => replaySocket.once("close", () => resolve()));
  replaySocket.write(pingFrame);
  await Promise.race([
    replayClosed,
    new Promise((_, reject) => setTimeout(
      () => reject(new Error("replayed frame was accepted")),
      2000,
    )),
  ]);
  replaySocket.destroy();

  const localCausalPath = "journals/desktop-local-causal.md";
  fs.writeFileSync(path.join(vault, localCausalPath), "- desktop first\n");
  const localFirstList = await modern.request({ type: "requestFileList" });
  assert.equal(localFirstList.type, "fileList");
  if (localFirstList.type !== "fileList") throw new Error("missing local causal list");
  const localFirstVc = localFirstList.entries.find((entry) => entry.path === localCausalPath)?.vc;
  assert.ok(localFirstVc && (localFirstVc.desktop ?? 0) > 0);
  fs.writeFileSync(path.join(vault, localCausalPath), "- desktop second\n");
  const localSecondList = await modern.request({ type: "requestFileList" });
  assert.equal(localSecondList.type, "fileList");
  if (localSecondList.type !== "fileList") throw new Error("missing local updated causal list");
  const localSecondVc = localSecondList.entries.find((entry) => entry.path === localCausalPath)?.vc;
  assert.ok(localSecondVc);
  assert.ok((localSecondVc.desktop ?? 0) > (localFirstVc.desktop ?? 0));
  fs.unlinkSync(path.join(vault, localCausalPath));
  const localDeletedList = await modern.request({ type: "requestFileList" });
  assert.equal(localDeletedList.type, "fileList");
  if (localDeletedList.type !== "fileList") throw new Error("missing local deleted causal list");
  const localDeletedVc = localDeletedList.tombstones?.find((entry) => entry.path === localCausalPath)?.vc;
  assert.ok(localDeletedVc);
  assert.ok((localDeletedVc.desktop ?? 0) > (localSecondVc.desktop ?? 0));
  const oversizedPath = path.join(vault, "attachments/oversized.bin");
  fs.writeFileSync(oversizedPath, Buffer.alloc(0));
  fs.truncateSync(oversizedPath, MAX_TRANSFER_FILE_BYTES + 1);
  assert.throws(
    () => new VaultSync(vault).readForTransfer("attachments/oversized.bin", true),
    /exceeds transfer limit/
  );
  fs.unlinkSync(oversizedPath);

  const uploadedText = "- uploaded from mobile\n";
  const uploadedHash = createHash("sha256").update(uploadedText).digest("hex");
  const upload = await modern.request({
    type: "fileUpload",
    path: "journals/from-mobile.md",
    content: uploadedText,
    hash: uploadedHash,
    mtime: Date.now(),
  });
  assert.equal(upload.type, "fileUploadResult");
  if (upload.type !== "fileUploadResult") throw new Error("missing upload result");
  assert.equal(upload.accepted, true);

  const replacementText = "- replaced from mobile\n";
  const replacementHash = createHash("sha256").update(replacementText).digest("hex");
  const replacement = await modern.request({
    type: "fileUpload",
    path: "journals/from-mobile.md",
    content: replacementText,
    hash: replacementHash,
    mtime: Date.now(),
    baseHash: uploadedHash,
  });
  assert.equal(replacement.type, "fileUploadResult");
  if (replacement.type !== "fileUploadResult") throw new Error("missing replacement result");
  assert.equal(replacement.accepted, true);
  assert.equal(fs.readFileSync(path.join(vault, "journals/from-mobile.md"), "utf8"), replacementText);
  const updatedList = await modern.request({ type: "requestFileList" });
  assert.equal(updatedList.type, "fileList");
  if (updatedList.type !== "fileList") throw new Error("missing updated file list");
  assert.equal(
    updatedList.entries.find((entry) => entry.path === "journals/from-mobile.md")?.hash,
    replacementHash
  );

  const conflictingText = "- conflicting mobile edit\n";
  const conflictingHash = createHash("sha256").update(conflictingText).digest("hex");
  const conflict = await modern.request({
    type: "fileUpload",
    path: "journals/from-mobile.md",
    content: conflictingText,
    hash: conflictingHash,
    mtime: Date.now(),
    baseHash: uploadedHash,
  });
  assert.equal(conflict.type, "fileUploadResult");
  if (conflict.type !== "fileUploadResult") throw new Error("missing conflict result");
  assert.equal(conflict.accepted, false);
  assert.ok(conflict.conflictPath);
  assert.match(conflict.conflictPath!, /^\.flareins\/conflicts\/journals\/from-mobile-conflict-\d{8}-\d{6}\.json$/);
  assert.equal(fs.readFileSync(path.join(vault, "journals/from-mobile.md"), "utf8"), replacementText);
  const conflictCopy = JSON.parse(fs.readFileSync(path.join(vault, conflict.conflictPath!), "utf8"));
  assert.equal(conflictCopy.type, "flareins-conflict");
  assert.equal(conflictCopy.sourcePath, "journals/from-mobile.md");
  assert.equal(conflictCopy.encoding, "utf8");
  assert.equal(conflictCopy.content, conflictingText);

  const causal = await openClient([
    "attachments-v1",
    "bidirectional-v1",
    "device-confirmation-v1",
    "clocks-v1",
    "chunks-v1",
    "rename-v1",
  ]);
  const causalPath = "journals/causal.md";
  const causalInitial = "- causal initial\n";
  const causalInitialHash = createHash("sha256").update(causalInitial).digest("hex");
  const causalCreate = await causal.request({
    type: "fileUpload",
    path: causalPath,
    content: causalInitial,
    hash: causalInitialHash,
    mtime: Date.now(),
    vc: { phone: 1 },
  });
  assert.equal(causalCreate.type, "fileUploadResult");
  assert.ok(causalCreate.type === "fileUploadResult" && causalCreate.accepted);

  const causalUpdate = "- causal update\n";
  const causalUpdateHash = createHash("sha256").update(causalUpdate).digest("hex");
  const causalSaved = await causal.request({
    type: "fileUpload",
    path: causalPath,
    content: causalUpdate,
    hash: causalUpdateHash,
    mtime: Date.now(),
    vc: { phone: 2 },
  });
  assert.equal(causalSaved.type, "fileUploadResult");
  assert.ok(causalSaved.type === "fileUploadResult" && causalSaved.accepted);
  assert.equal(fs.readFileSync(path.join(vault, causalPath), "utf8"), causalUpdate);

  const staleUpload = await causal.request({
    type: "fileUpload",
    path: causalPath,
    content: "- stale\n",
    hash: createHash("sha256").update("- stale\n").digest("hex"),
    mtime: Date.now(),
    vc: { phone: 1 },
  });
  assert.equal(staleUpload.type, "fileUploadResult");
  assert.ok(staleUpload.type === "fileUploadResult" && !staleUpload.accepted);
  assert.equal(staleUpload.conflictPath, undefined);
  assert.equal(fs.readFileSync(path.join(vault, causalPath), "utf8"), causalUpdate);

  const concurrentUpload = await causal.request({
    type: "fileUpload",
    path: causalPath,
    content: "- concurrent\n",
    hash: createHash("sha256").update("- concurrent\n").digest("hex"),
    mtime: Date.now(),
    vc: { laptop: 1 },
  });
  assert.equal(concurrentUpload.type, "fileUploadResult");
  assert.ok(concurrentUpload.type === "fileUploadResult" && !concurrentUpload.accepted);
  assert.ok(concurrentUpload.conflictPath);

  const recordPath = "FlareIns/tasks/inbox.org";
  fs.mkdirSync(path.join(vault, "FlareIns/tasks"), { recursive: true });
  fs.writeFileSync(path.join(vault, recordPath), "* TODO desktop task\n");
  const recordList = await causal.request({ type: "requestFileList" });
  assert.equal(recordList.type, "fileList");
  const mobileTask = "* TODO mobile task\n";
  const mobileTaskHash = createHash("sha256").update(mobileTask).digest("hex");
  const mergedRecord = await causal.request({
    type: "fileUpload",
    path: recordPath,
    content: mobileTask,
    hash: mobileTaskHash,
    mtime: Date.now(),
    vc: { phone: 1 },
  });
  assert.equal(mergedRecord.type, "fileUploadResult");
  if (mergedRecord.type !== "fileUploadResult") throw new Error("missing record merge result");
  assert.equal(mergedRecord.accepted, true);
  assert.equal(mergedRecord.conflictPath, undefined);
  const mergedRecordText = fs.readFileSync(path.join(vault, recordPath), "utf8");
  assert.ok(mergedRecordText.includes("desktop task"));
  assert.ok(mergedRecordText.includes("mobile task"));

  const staleDelete = await causal.request({
    type: "fileDelete",
    path: causalPath,
    baseHash: "",
    vc: { phone: 1 },
  });
  assert.equal(staleDelete.type, "fileDeleteResult");
  assert.ok(staleDelete.type === "fileDeleteResult" && !staleDelete.deleted);

  const causalDelete = await causal.request({
    type: "fileDelete",
    path: causalPath,
    baseHash: "",
    vc: { phone: 3 },
  });
  assert.equal(causalDelete.type, "fileDeleteResult");
  assert.ok(causalDelete.type === "fileDeleteResult" && causalDelete.deleted);
  assert.equal(fs.existsSync(path.join(vault, causalPath)), false);

  const chunkedText = "chunked causal upload\n";
  const chunkedBytes = Buffer.from(chunkedText, "utf8");
  const chunkedHash = createHash("sha256").update(chunkedBytes).digest("hex");
  const chunkedPath = "journals/chunked-causal.md";
  const transferId = "causal-chunk-1";
  await causal.request({
    type: "fileChunkStart",
    path: chunkedPath,
    transferId,
    size: chunkedBytes.length,
    total: 2,
    hash: chunkedHash,
    mtime: Date.now(),
    encoding: "utf8",
    vc: { phone: 10 },
  });
  for (let index = 0; index < 2; index++) {
    const start = Math.floor(chunkedBytes.length * index / 2);
    const end = Math.floor(chunkedBytes.length * (index + 1) / 2);
    const ack = await causal.request({
      type: "fileChunk",
      transferId,
      index,
      data: chunkedBytes.subarray(start, end).toString("base64"),
    });
    assert.equal(ack.type, "fileChunkAck");
    assert.ok(ack.type === "fileChunkAck" && ack.accepted);
  }
  const chunkEnd = await causal.request({ type: "fileChunkEnd", transferId });
  assert.equal(chunkEnd.type, "fileUploadResult");
  assert.ok(chunkEnd.type === "fileUploadResult" && chunkEnd.accepted);
  assert.equal(fs.readFileSync(path.join(vault, chunkedPath), "utf8"), chunkedText);

  const oversizedTransfer = await causal.request({
    type: "fileChunkStart",
    path: "journals/oversized-chunk.md",
    transferId: "oversized-chunk-1",
    size: 4,
    total: 2,
    hash: createHash("sha256").update("abcd").digest("hex"),
    mtime: Date.now(),
    encoding: "utf8",
  });
  assert.equal(oversizedTransfer.type, "fileChunkAck");
  const oversizedChunk = await causal.request({
    type: "fileChunk",
    transferId: "oversized-chunk-1",
    index: 0,
    data: Buffer.from("abcde").toString("base64"),
  });
  assert.equal(oversizedChunk.type, "fileChunkAck");
  assert.ok(oversizedChunk.type === "fileChunkAck" && !oversizedChunk.accepted);

  const duplicateStart = await causal.request({
    type: "fileChunkStart",
    path: "journals/duplicate-chunk.md",
    transferId: "duplicate-chunk-1",
    size: 1,
    total: 1,
    hash: createHash("sha256").update("x").digest("hex"),
    mtime: Date.now(),
    encoding: "utf8",
  });
  assert.equal(duplicateStart.type, "fileChunkAck");
  const duplicateRetry = await causal.request({
    type: "fileChunkStart",
    path: "journals/duplicate-chunk.md",
    transferId: "duplicate-chunk-1",
    size: 1,
    total: 1,
    hash: createHash("sha256").update("x").digest("hex"),
    mtime: Date.now(),
    encoding: "utf8",
  });
  assert.equal(duplicateRetry.type, "error");

  fs.mkdirSync(path.join(vault, "journals/archive"), { recursive: true });
  fs.writeFileSync(path.join(vault, "journals/archive/keep.md"), "- keep\n");
  const renameToDirectory = await causal.request({
    type: "fileRename",
    from: "journals/from-mobile.md",
    to: "journals/archive",
    baseHash: createHash("sha256").update(replacementText).digest("hex"),
    mtime: Date.now(),
  });
  assert.equal(renameToDirectory.type, "error");
  assert.equal(fs.readFileSync(path.join(vault, "journals/archive/keep.md"), "utf8"), "- keep\n");
  assert.equal(fs.readFileSync(path.join(vault, "journals/from-mobile.md"), "utf8"), replacementText);

  fs.mkdirSync(path.join(vault, "journals/source-directory"), { recursive: true });
  const renameDirectorySource = await causal.request({
    type: "fileRename",
    from: "journals/source-directory",
    to: "journals/renamed-directory.md",
    baseHash: null as unknown as string,
    mtime: Date.now(),
  });
  assert.equal(renameDirectorySource.type, "error");
  assert.equal(fs.existsSync(path.join(vault, "journals/source-directory")), true);
  causal.close();

  const deletion = await modern.request({
    type: "fileDelete",
    path: "journals/from-mobile.md",
    baseHash: replacementHash,
  });
  assert.equal(deletion.type, "fileDeleteResult");
  if (deletion.type !== "fileDeleteResult") throw new Error("missing delete result");
  assert.equal(deletion.deleted, true);
  assert.equal(fs.existsSync(path.join(vault, "journals/from-mobile.md")), false);

  const unsupportedQuery = await modern.request({
    type: "query",
    text: "remote search is deferred",
  } as unknown as Message);
  assert.equal(unsupportedQuery.type, "error");
  assert.ok(
    unsupportedQuery.type === "error" && unsupportedQuery.detail.includes("search disabled")
  );

  const content = await modern.request({ type: "fileRequest", path: attachment.path });
  assert.equal(content.type, "fileContent");
  if (content.type !== "fileContent") throw new Error("missing file content");
  assert.equal(content.encoding, "base64");
  assert.deepEqual(Buffer.from(content.content, "base64"), attachmentBytes);
  modern.close();

  const legacy = await openClient([]);
  const legacyList = await legacy.request({ type: "requestFileList" });
  assert.equal(legacyList.type, "fileList");
  if (legacyList.type !== "fileList") throw new Error("missing legacy file list");
  assert.equal(
    legacyList.entries.some((entry) => entry.path === "attachments/sample.bin"),
    false
  );
  const legacyDelete = await legacy.request({
    type: "fileDelete",
    path: "attachments/sample.bin",
    baseHash: attachment.hash,
  });
  assert.equal(legacyDelete.type, "error");
  assert.equal(fs.existsSync(path.join(vault, "attachments/sample.bin")), true);
  const legacyAttachmentBytes = Buffer.from("legacy attachment upload");
  const legacyAttachmentHash = createHash("sha256").update(legacyAttachmentBytes).digest("hex");
  const legacyUpload = await legacy.request({
    type: "fileUpload",
    path: "attachments/from-legacy.bin",
    content: legacyAttachmentBytes.toString("base64"),
    hash: legacyAttachmentHash,
    mtime: Date.now(),
    encoding: "base64",
  });
  assert.equal(legacyUpload.type, "error");
  assert.equal(fs.existsSync(path.join(vault, "attachments/from-legacy.bin")), false);
  legacy.close();

  const serverInternals = server as unknown as {
    rateLimiter: AuthRateLimiter;
    connections: { size: number };
  };
  for (let i = 0; i < 5; i++) serverInternals.rateLimiter.recordFailure("127.0.0.1");
  for (let i = 0; i < 3; i++) {
    const blocked = net.createConnection({ host: "127.0.0.1", port });
    blocked.on("error", () => {});
    await new Promise<void>((resolve) => blocked.once("close", resolve));
  }
  await new Promise((resolve) => setTimeout(resolve, 0));
  assert.equal(serverInternals.connections.size, 0);

  const lingering = net.createConnection({ host: "127.0.0.1", port });
  await new Promise<void>((resolve, reject) => {
    lingering.once("connect", resolve);
    lingering.once("error", reject);
  });
  const closed = new Promise<void>((resolve) => lingering.once("close", () => resolve()));
  await server.stop();
  let stopTimer: ReturnType<typeof setTimeout> | undefined;
  try {
    await Promise.race([
      closed,
      new Promise<never>((_, reject) => {
        stopTimer = setTimeout(() => reject(new Error("server stop left a socket open")), 2000);
      }),
    ]);
  } finally {
    if (stopTimer !== undefined) clearTimeout(stopTimer);
  }

  const dynamicServer = new LanServer({
    port: 0,
    discoveryPort: 0,
    syncCode,
    vaultRoot: vault,
    deviceName: "Dynamic Port E2E",
    pairing: {
      isTrusted: () => true,
      requestApproval: async () => true,
    },
  });
  try {
    await dynamicServer.start();
    assert.ok(dynamicServer.port >= 1024 && dynamicServer.port <= 65535);
  } finally {
    await dynamicServer.stop();
  }
  // Regression: approving a device clears the one-time pairing code, but the
  // already authenticated session must keep the key it handshook with. The
  // pairKeyAck used to be sealed with sessionKey("") and the phone failed with
  // AEADBadTagException right after "device confirmation approved".
  let pairingCode = "pair-regression-code";
  const pairServer = new LanServer({
    port: 0,
    discoveryPort: 0,
    syncCode: pairingCode,
    currentSyncCode: () => pairingCode,
    vaultRoot: vault,
    deviceName: "Pairing E2E",
    pairing: {
      isTrusted: () => false,
      requestApproval: async () => true,
    },
    onPermanentKey: () => {
      pairingCode = "";
    },
  });
  try {
    await pairServer.start();
    const pairKey = sessionKey(pairingCode);
    const pairDecoder = new FrameDecoder(pairKey);
    const pairQueue: Message[] = [];
    const pairWaiters: Array<(message: Message) => void> = [];
    const pairSocket = net.createConnection({ host: "127.0.0.1", port: pairServer.port });
    pairSocket.on("data", (chunk) => {
      for (const raw of pairDecoder.push(chunk as Buffer)) {
        const message = raw as Message;
        const waiter = pairWaiters.shift();
        if (waiter) waiter(message);
        else pairQueue.push(message);
      }
    });
    await new Promise<void>((resolve) => pairSocket.once("connect", resolve));
    const pairRequestMessage = (message: Message): Promise<Message> => {
      const response = pairQueue.length > 0
        ? Promise.resolve(pairQueue.shift()!)
        : new Promise<Message>((resolve) => pairWaiters.push(resolve));
      pairSocket.write(sealFrame(message, pairKey));
      return response;
    };
    const pairHello = await pairRequestMessage({
      type: "hello",
      version: 1,
      challenge: "pair-regression",
      capabilities: ["device-confirmation-v1", "pair-key-v1"],
    });
    assert.equal(pairHello.type, "helloResponse");
    const pairApproval = await pairRequestMessage({
      type: "pairRequest",
      clientId: "pair-regression-client",
      deviceName: "Pair Regression Phone",
    });
    assert.ok(pairApproval.type === "pairResult" && pairApproval.approved);
    const pairAck = await pairRequestMessage({
      type: "pairKeyOffer",
      secret: "a".repeat(48),
    });
    assert.ok(pairAck.type === "pairKeyAck" && pairAck.ok);
    assert.equal(pairingCode, "");
    // The same first session may still use its original code after pairing
    // clears the QR code; it stays bound to the key captured at accept time.
    const pairPong = await pairRequestMessage({ type: "ping" });
    assert.equal(pairPong.type, "pong");
    pairSocket.destroy();
  } finally {
    await pairServer.stop();
  }

  // Regression: after the one-time code is cleared, an empty code must never
  // become a usable session key. Only a frame addressed by a permanent key id
  // may authenticate.
  const permanentSecret = "b".repeat(48);
  const permanentKid = keyId(permanentSecret);
  const emptyCodeServer = new LanServer({
    port: 0,
    discoveryPort: 0,
    syncCode: "",
    currentSyncCode: () => "",
    vaultRoot: vault,
    deviceName: "Empty Code E2E",
    pairing: {
      isTrusted: () => false,
      requestApproval: async () => true,
    },
    permanentSecrets: () => [{ clientId: "trusted-phone", secret: permanentSecret }],
  });
  try {
    await emptyCodeServer.start();

    const legacySocket = net.createConnection({ host: "127.0.0.1", port: emptyCodeServer.port });
    legacySocket.on("error", () => {});
    let legacyBytes = 0;
    legacySocket.on("data", (chunk) => { legacyBytes += chunk.length; });
    await new Promise<void>((resolve) => legacySocket.once("connect", resolve));
    const legacyClosed = new Promise<void>((resolve) => legacySocket.once("close", () => resolve()));
    legacySocket.write(sealFrame({
      type: "hello",
      version: 1,
      challenge: "empty-code",
      capabilities: [],
    }, sessionKey("")));
    await Promise.race([
      legacyClosed,
      new Promise((_, reject) => setTimeout(() => reject(new Error("empty-code handshake was accepted")), 2000)),
    ]);
    assert.equal(legacyBytes, 0);

    const kidDecoder = new FrameDecoder(
      sessionKey(permanentSecret),
      undefined,
      undefined,
      (id) => id === permanentKid
        ? { key: sessionKey(permanentSecret), secret: permanentSecret, kid: permanentKid }
        : undefined,
    );
    const kidSocket = net.createConnection({ host: "127.0.0.1", port: emptyCodeServer.port });
    kidSocket.on("error", () => {});
    await new Promise<void>((resolve) => kidSocket.once("connect", resolve));
    const kidHello = new Promise<Message>((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error("permanent-key handshake timed out")), 2000);
      kidSocket.on("data", (chunk) => {
        try {
          const messages = kidDecoder.push(chunk as Buffer) as Message[];
          if (messages.length > 0) {
            clearTimeout(timer);
            resolve(messages[0]);
          }
        } catch (error) {
          clearTimeout(timer);
          reject(error);
        }
      });
    });
    kidSocket.write(sealFrame({
      type: "hello",
      version: 1,
      challenge: "permanent-key",
      capabilities: [],
    }, sessionKey(permanentSecret), undefined, permanentKid));
    const kidResponse = await kidHello;
    assert.equal(kidResponse.type, "helloResponse");
    kidSocket.destroy();
  } finally {
    await emptyCodeServer.stop();
  }
  console.log("binary sync e2e: OK");
} finally {
  await server.stop();
  fs.rmSync(vault, { recursive: true, force: true });
  fs.rmSync(outside, { recursive: true, force: true });
  if (internalSymlinkCreated) fs.unlinkSync(path.join(unsafeVault, ".flareins"));
  fs.rmSync(unsafeVault, { recursive: true, force: true });
  fs.rmSync(unsafeStorage, { recursive: true, force: true });
}
