import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { createHash } from "node:crypto";
import { LanServer } from "../src/lanServer.js";
import type { LanRouteContext } from "../src/lanHandshake.js";
import { ChunkTransferStore } from "../src/lanTransfers.js";
import { MAX_RECOVERY_SNAPSHOT_BYTES, RecoveryStore } from "../src/recoveryStore.js";

const root = fs.mkdtempSync(path.join(os.tmpdir(), "flareins-history-e2e-"));
const page = "pages/history-from-phone.md";
const content = "---\ntags: []\n---\n跨设备恢复历史";
const hash = createHash("sha256").update(Buffer.from(content, "utf8")).digest("hex");

const store = new RecoveryStore(root);
const imported = store.import(page, content, Date.now(), "Test Phone", "phone-123");
assert.equal(imported.hash, hash);
const metadataFiles = fs.readdirSync(path.join(root, ".flareins", "recovery"), { withFileTypes: true })
  .filter((entry) => entry.isDirectory())
  .map((entry) => path.join(root, ".flareins", "recovery", entry.name, `${imported.id}.json`))
  .filter((file) => fs.existsSync(file));
assert.equal(metadataFiles.length, 1);
const metadata = JSON.parse(fs.readFileSync(metadataFiles[0], "utf8")) as Record<string, unknown>;
assert.equal(metadata.hash, hash);
assert.equal(metadata.size, Buffer.byteLength(content, "utf8"));
assert.equal(typeof metadata.mtimeMs, "number");
assert.equal(store.read(page, imported.id), content);
assert.ok(store.paths().includes(page));
assert.equal(store.list(page)[0].hash, hash);
assert.equal(store.import(page, content, Date.now(), "Test Phone", "phone-123").id, imported.id);
assert.throws(() => store.import("../evil.md", "x", Date.now()));
assert.throws(() =>
  store.import(page, "x".repeat(MAX_RECOVERY_SNAPSHOT_BYTES + 1), Date.now())
);
assert.throws(() => store.import(page, "negative timestamp", -1), /invalid recovery timestamp/);
const orderingPage = "pages/timestamp-ordering.md";
store.import(orderingPage, "numeric timestamp ordering", 999);
const newest = store.import(orderingPage, "newest snapshot", Date.now());
assert.equal(store.list(orderingPage)[0]?.id, newest.id);
const usage = await store.usageAsync();
assert.equal(usage.pathCount, 2);
assert.ok(usage.bytes > 0);
assert.ok(usage.paths.has(page));
assert.ok(usage.paths.has(orderingPage));

const server = new LanServer({
  port: 0,
  syncCode: "test-sync-code",
  vaultRoot: root,
  syncRecoveryHistory: true,
  pairing: { isTrusted: () => true, requestApproval: async () => true },
});
const route = (server as unknown as {
  route: (message: unknown, send: (m: unknown) => void, context: LanRouteContext) => Promise<void>;
}).route.bind(server);

const replies: Array<Record<string, unknown>> = [];
const send = (message: unknown) => replies.push(message as Record<string, unknown>);
const context = (supportsHistory: boolean): LanRouteContext => ({
  supportsAttachments: false,
  supportsBidirectional: true,
  supportsHistory,
  clientDeviceName: "Test Phone",
  supportsRename: true,
  supportsChunks: true,
  supportsPagedList: true,
  transfers: new ChunkTransferStore(),
});

await route({ type: "requestHistoryPaths" }, send, context(true));
assert.equal(replies[0]?.type, "historyPaths");
assert.ok((replies[0]?.paths as string[]).includes(page));

replies.length = 0;
await route({ type: "historyRequest", path: page, limit: 20 }, send, context(true));
assert.equal(replies[0]?.type, "historyList");
assert.equal((replies[0]?.entries as Array<{ hash: string }>)[0]?.hash, hash);

replies.length = 0;
await route({ type: "historyFetch", path: page, id: imported.id }, send, context(true));
assert.equal(replies[0]?.type, "historyContent");
assert.equal(replies[0]?.content, content);
assert.equal(replies[0]?.sourceId, "phone-123");

replies.length = 0;
await assert.rejects(
  route({ type: "historyPush", snapshots: [] }, send, context(false)),
  /history sync is disabled/,
  "history must be rejected when the client lacks the capability"
);
assert.equal(replies.length, 0);

let snapshotSymlinkCreated = false;
const symlinkVault = fs.mkdtempSync(path.join(os.tmpdir(), "flareins-recovery-symlink-"));
const symlinkTarget = fs.mkdtempSync(path.join(os.tmpdir(), "flareins-recovery-target-"));
try {
  fs.symlinkSync(symlinkTarget, path.join(symlinkVault, ".flareins"), "dir");
  snapshotSymlinkCreated = true;
} catch {
  // Windows may require elevated privileges for symlink creation.
}
if (snapshotSymlinkCreated) {
  assert.throws(() => new RecoveryStore(symlinkVault), /symbolic link/);
}

if (snapshotSymlinkCreated) fs.unlinkSync(path.join(symlinkVault, ".flareins"));
fs.rmSync(symlinkVault, { recursive: true, force: true });
fs.rmSync(symlinkTarget, { recursive: true, force: true });
fs.rmSync(root, { recursive: true, force: true });
console.log("history store and route checks passed");
