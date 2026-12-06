import assert from "node:assert/strict";
import dgram from "node:dgram";
import { codeTag } from "../src/protocol.js";
import { MdnsAdvertiser } from "../src/mdnsAdvertiser.js";
import { DiscoveryResponder } from "../src/discovery.js";

/**
 * Code-scoped discovery: a desktop advertises an HMAC tag derived from its
 * sync code so phones only see peers that share the code. The tag must match
 * the Kotlin derivation byte-for-byte (see LanProtocolTest.kt).
 */
const CODE = "integration-test-code";
const TAG = codeTag(CODE);
assert.equal(TAG, "aMvWSy559GHP6zV4QqqdQHd8ShLT3DTMLeoANstax6s=");
assert.ok(!TAG.includes(CODE));

// A paired desktop advertises both its code tag and permanent-key tags.
const PERMANENT_TAG = codeTag("0123456789abcdef0123456789abcdef");
const advertiser = new MdnsAdvertiser(18181, "E2E.Desktop", () => [TAG, PERMANENT_TAG]);
const answer = advertiser.buildAnswer([
  { name: advertiser.instanceFqdn.toLowerCase(), type: 16 },
]);
assert.ok(answer.includes(Buffer.from(`v=1`, "utf8")));
assert.ok(answer.includes(Buffer.from(`c=${TAG},${PERMANENT_TAG}`, "utf8")));

const legacy = new MdnsAdvertiser(18182, "E2E.Legacy");
const legacyAnswer = legacy.buildAnswer([
  { name: legacy.instanceFqdn.toLowerCase(), type: 16 },
]);
assert.ok(!legacyAnswer.includes(Buffer.from("c=", "utf8")));

// The UDP fallback response carries the same tag.
const discoveryPort = 59000 + Math.floor(Math.random() * 5000);
const responder = new DiscoveryResponder(18181, "E2E.Desktop", discoveryPort, () => [TAG, PERMANENT_TAG]);
assert.equal(await responder.start(), true);
try {
  const client = dgram.createSocket("udp4");
  const payload = await new Promise<string>((resolve, reject) => {
    const timer = setTimeout(() => {
      client.close();
      reject(new Error("discovery response timed out"));
    }, 3000);
    client.once("message", (message) => {
      clearTimeout(timer);
      resolve(message.toString("utf8"));
    });
    const probe = Buffer.from(
      JSON.stringify({ app: "flareins", type: "discover", version: 1 }),
      "utf8",
    );
    client.send(probe, discoveryPort, "127.0.0.1", () => {});
  });
  const response = JSON.parse(payload) as Record<string, unknown>;
  assert.equal(response.type, "device");
  assert.equal(response.codeTag, TAG);
  assert.deepEqual(response.codeTags, [TAG, PERMANENT_TAG]);
  assert.equal(response.port, 18181);
  client.close();
} finally {
  responder.stop();
}

console.log("discovery tag: derivation, mDNS TXT and UDP response OK");
