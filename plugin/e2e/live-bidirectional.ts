import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import fs from "node:fs";
import net from "node:net";
import nodePath from "node:path";
import { FrameDecoder, sealFrame, sessionKey, type Message } from "../src/protocol.js";

const host = process.env.FLAREINS_HOST ?? "127.0.0.1";
const port = Number(process.env.FLAREINS_PORT ?? 8181);
const syncCode = process.env.FLAREINS_CODE ?? "flareins-e2e-code";
const vault = process.env.FLAREINS_E2E_VAULT ?? "/tmp/flareins-e2e-vault";
const key = sessionKey(syncCode);
const path = "journals/flareins-live-sync-smoke.md";
const content = "- live bidirectional smoke\n";
const conflictContent = "- live conflict smoke\n";

const socket = net.createConnection({ host, port });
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

await new Promise<void>((resolve, reject) => {
  socket.once("connect", resolve);
  socket.once("error", reject);
});

async function request(message: Message): Promise<Message> {
  const response = queue.length > 0
    ? Promise.resolve(queue.shift()!)
    : new Promise<Message>((resolve) => waiters.push(resolve));
  socket.write(sealFrame(message, key));
  return response;
}

function hash(value: string): string {
  return createHash("sha256").update(value).digest("hex");
}

try {
  const hello = await request({
    type: "hello",
    version: 1,
    challenge: "live-bidirectional",
    capabilities: ["attachments-v1", "bidirectional-v1", "device-confirmation-v1"],
  });
  assert.equal(hello.type, "helloResponse");
  if (hello.type !== "helloResponse") throw new Error("handshake failed");
  assert.ok(hello.capabilities?.includes("bidirectional-v1"));
  const pairing = await request({
    type: "pairRequest",
    clientId: "live-smoke-client",
    deviceName: "Live Smoke Client",
  });
  assert.equal(pairing.type, "pairResult");
  assert.ok(pairing.type === "pairResult" && pairing.approved);
  assert.equal((await request({ type: "ping" })).type, "pong");

  const firstHash = hash(content);
  const upload = await request({
    type: "fileUpload",
    path,
    content,
    hash: firstHash,
    mtime: Date.now(),
  });
  assert.equal(upload.type, "fileUploadResult");
  if (upload.type !== "fileUploadResult") throw new Error("upload failed");
  assert.equal(upload.accepted, true);

  const conflictHash = hash(conflictContent);
  const conflict = await request({
    type: "fileUpload",
    path,
    content: conflictContent,
    hash: conflictHash,
    mtime: Date.now(),
    baseHash: "stale-live-base",
  });
  assert.equal(conflict.type, "fileUploadResult");
  if (conflict.type !== "fileUploadResult") throw new Error("conflict failed");
  assert.equal(conflict.accepted, false);
  assert.ok(conflict.conflictPath);

  const deleted = await request({ type: "fileDelete", path, baseHash: firstHash });
  assert.equal(deleted.type, "fileDeleteResult");
  if (deleted.type !== "fileDeleteResult") throw new Error("delete failed");
  assert.equal(deleted.deleted, true);

  const conflictBytes = Buffer.from(fs.readFileSync(nodePath.join(vault, conflict.conflictPath!)));
  const deletedConflict = await request({
    type: "fileDelete",
    path: conflict.conflictPath!,
    baseHash: createHash("sha256").update(conflictBytes).digest("hex"),
  });
  assert.equal(deletedConflict.type, "fileDeleteResult");
  if (deletedConflict.type !== "fileDeleteResult") throw new Error("conflict cleanup failed");
  assert.equal(deletedConflict.deleted, true);

  console.log("live bidirectional smoke: OK");
} finally {
  socket.destroy();
}
