import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { VcStore } from "../src/vcStore.js";

const root = fs.mkdtempSync(path.join(os.tmpdir(), "flareins-vc-store-"));
const configDir = path.join(root, "config");

// Make the target path a regular file so both mkdir and the atomic write fail.
fs.writeFileSync(configDir, "blocked", "utf8");

const store = new VcStore(configDir);
const warn = console.warn;
console.warn = () => {};
try {
  store.recordLocal("Notes/a.md", "hash-a");
  await new Promise((resolve) => setTimeout(resolve, 260));

  assert.equal(
    fs.existsSync(path.join(configDir, "vc-state.json")),
    false,
    "failed debounce write must not create state",
  );
} finally {
  console.warn = warn;
}

// Unblock the location and prove the dirty flag survived the failed attempt:
// flush() only writes when the failure path kept dirty=true.
fs.rmSync(configDir, { force: true });
fs.mkdirSync(configDir);
store.flush();

const stateFile = path.join(configDir, "vc-state.json");
assert.equal(fs.existsSync(stateFile), true, "flush must persist after the failure");
assert.deepEqual(
  fs.readdirSync(configDir).filter((name) => name.endsWith(".tmp")),
  [],
  "failed writes must not leave temporary files behind",
);

const reopened = new VcStore(configDir);
const meta = reopened.meta("Notes/a.md");
assert.equal(meta?.state, "live");
assert.equal(meta?.hash, "hash-a");
assert.equal(reopened.knowledge().desktop, 1);

// Corrupt or unsafe persisted clocks are dropped instead of being trusted.
fs.writeFileSync(
  stateFile,
  '{"metas":{"__proto__":{"vc":{"desktop":1},"state":"live","hash":"x"},' +
    '"good":{"vc":{"desktop":2},"state":"deleted","hash":""},' +
    '"bad":{"vc":{"desktop":-1},"state":"live","hash":"y"}},' +
    '"knowledge":{"desktop":2}}',
  "utf8",
);
const sanitized = new VcStore(configDir);
assert.equal(sanitized.meta("__proto__"), undefined);
assert.equal(sanitized.meta("bad"), undefined);
assert.equal(sanitized.meta("good")?.state, "deleted");

fs.rmSync(root, { recursive: true, force: true });
console.log("vc store: OK");
