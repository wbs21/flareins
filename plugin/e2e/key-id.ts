import assert from "node:assert/strict";
import {
  FrameDecoder,
  keyId,
  sessionKey,
  sealFrame,
  type KeyEntry,
} from "../src/protocol.js";

/** Frames addressed by key id must let a desktop with several paired phones
 * pick the right permanent key without trying every secret. */
const A = "0123456789abcdef0123456789abcdef";
const B = "fedcba9876543210fedcba9876543210";
assert.equal(keyId(A), "p:d0890064");

const entries = new Map<string, KeyEntry>();
for (const secret of [A, B]) {
  const id = keyId(secret);
  entries.set(id, { key: sessionKey(secret), secret, kid: id });
}
const decoder = new FrameDecoder(
  sessionKey("sync-code"), 4 * 1024 * 1024, undefined,
  (id) => id ? entries.get(id) : { key: sessionKey("sync-code"), secret: "sync-code", kid: "" },
);

const framedA = sealFrame({ type: "ping" }, sessionKey(A), undefined, keyId(A));
const framedB = sealFrame({ type: "ping" }, sessionKey(B), undefined, keyId(B));
assert.deepEqual(decoder.push(framedA), [{ type: "ping" }]);
assert.equal(decoder.kid, keyId(A));
assert.deepEqual(decoder.push(framedB), [{ type: "ping" }]);
assert.equal(decoder.kid, keyId(B));

// A frame with an unknown id must be rejected instead of falling back silently.
assert.throws(() => {
  const unknown = new FrameDecoder(sessionKey("sync-code"), 4 * 1024 * 1024, undefined, () => undefined);
  unknown.push(sealFrame({ type: "ping" }, sessionKey(A), undefined, keyId(A)));
});

// Old peers still send frames without a key id.
const legacy = new FrameDecoder(sessionKey("sync-code"));
assert.deepEqual(legacy.push(sealFrame({ type: "ping" }, sessionKey("sync-code"))), [{ type: "ping" }]);
assert.equal(legacy.kid, undefined);

// Changing the discovery code for a third phone must not disturb paired phones.
const keysByKidAfterThirdPairing = new Map<string, KeyEntry>();
for (const secret of [A, B]) {
  const id = keyId(secret);
  keysByKidAfterThirdPairing.set(id, { key: sessionKey(secret), secret, kid: id });
}
const changedCode = "a-different-search-code";
const desktopAfterCodeChange = new FrameDecoder(
  sessionKey(changedCode),
  4 * 1024 * 1024,
  undefined,
  (id) => id
    ? keysByKidAfterThirdPairing.get(id)
    : { key: sessionKey(changedCode), secret: changedCode, kid: "" }
);
// Phone 2 still talks with its own permanent key.
const phone2 = sealFrame({ type: "ping" }, sessionKey(A), undefined, keyId(A));
assert.deepEqual(desktopAfterCodeChange.push(phone2), [{ type: "ping" }]);
// The third phone uses the new code only for its first, unpaired frame.
const phone3 = sealFrame({ type: "ping" }, sessionKey(changedCode));
assert.deepEqual(desktopAfterCodeChange.push(phone3), [{ type: "ping" }]);
assert.equal(desktopAfterCodeChange.kid, undefined);

console.log("key-id frames: selection, code change and legacy fallback OK");
