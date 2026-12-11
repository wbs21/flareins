import assert from "node:assert/strict";
import { normalizeSettings, SettingsStore } from "../src/settingsStore.js";
import type { FlareInsSettings } from "../src/settingsSchema.js";

const normalized = normalizeSettings({
  port: 27123,
  deviceName: "Desk",
  autoStart: "yes",
  generateExcalidrawPreviews: false,
  syncCodeIssuedAt: "bad",
  syncCodeExpiresAt: Infinity,
  lanPort: 70_000,
  pairedDevices: [
    { clientId: "ok", deviceName: "Phone", host: "10.0.0.2", approvedAt: 10 },
    { clientId: "", deviceName: "Bad", host: "x", approvedAt: 1 },
    { clientId: "bad-key", deviceName: "Bad", host: "x", approvedAt: 1, permanentKey: "short" },
  ],
  blockedDevices: ["blocked", 3],
});
assert.equal("port" in normalized, false);
assert.equal(normalized.deviceName, "Desk");
assert.equal(normalized.autoStart, false);
assert.equal(normalized.generateExcalidrawPreviews, false);
assert.equal(normalized.syncCodeIssuedAt, 0);
assert.equal(normalized.syncCodeExpiresAt, 0);
assert.equal(normalized.lanPort, 0);
assert.deepEqual(normalized.pairedDevices.map((device) => device.clientId), ["ok"]);
assert.deepEqual(normalized.blockedDevices, ["blocked"]);

const writes: FlareInsSettings[] = [];
let activeWrites = 0;
let maxActiveWrites = 0;
let restartCount = 0;
const store = new SettingsStore({
  loadData: async () => ({ deviceName: "Loaded", lanPort: 12345 }),
  saveData: async (value) => {
    activeWrites++;
    maxActiveWrites = Math.max(maxActiveWrites, activeWrites);
    await new Promise((resolve) => setTimeout(resolve, 8));
    writes.push(value);
    activeWrites--;
  },
  restartLan: async () => { restartCount++; },
  onError: (error) => { throw error; },
}, 15);

await store.load();
assert.equal(store.settings.deviceName, "Loaded");
assert.equal(store.settings.lanPort, 12345);

store.settings.deviceName = "First";
store.scheduleSave();
store.settings.deviceName = "Second";
store.scheduleSave();
await store.flush();
assert.equal(writes.length, 1, "debounced flush must persist one coalesced snapshot");
assert.equal(writes[0].deviceName, "Second");

store.settings.deviceName = "Third";
const first = store.save();
store.settings.deviceName = "Fourth";
const second = store.save(true);
await Promise.all([first, second]);
assert.equal(maxActiveWrites, 1, "persistence must be serial");
assert.deepEqual(writes.map((value) => value.deviceName), ["Second", "Third", "Fourth"]);
assert.equal(restartCount, 1, "only the explicit save requests a LAN restart");

store.dispose();

// A failed write must not poison the persistence queue, and a save-triggered
// LAN restart must only run after the corresponding write succeeds.
const retryWrites: FlareInsSettings[] = [];
let failNextWrite = true;
let retryRestarts = 0;
const retryStore = new SettingsStore({
  loadData: async () => ({}),
  saveData: async (value) => {
    if (failNextWrite) {
      failNextWrite = false;
      throw new Error("disk full");
    }
    retryWrites.push(value);
  },
  restartLan: async () => { retryRestarts++; },
  onError: (error) => { throw error; },
}, 5);

await retryStore.load();
retryStore.settings.deviceName = "Retry";
await assert.rejects(retryStore.save(true), /disk full/);
assert.equal(retryRestarts, 0, "restart must not run when the write failed");

retryStore.settings.deviceName = "Recovered";
await retryStore.save(true);
assert.equal(retryWrites.length, 1, "a failed write must not block the retry");
assert.equal(retryWrites[0].deviceName, "Recovered");
assert.equal(retryRestarts, 1, "restart runs once, after the successful retry");
retryStore.dispose();

console.log("settings store: OK");
