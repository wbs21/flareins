import assert from "node:assert/strict";
import { MdnsAdvertiser } from "../src/mdnsAdvertiser.js";

/** Verifies DNS-SD answer records without binding port 5353 (pure builder test). */
const adv = new MdnsAdvertiser(18181, "E2E.Studio");
console.log("instanceFqdn", adv.instanceFqdn);

const answer = adv.buildAnswer([
  { name: "_services._dns-sd._udp.local.", type: 12 },
  { name: "_flareins._tcp.local.", type: 12 },
  { name: adv.instanceFqdn.toLowerCase(), type: 33 },
  { name: adv.instanceFqdn.toLowerCase(), type: 16 },
  { name: adv.instanceFqdn.toLowerCase(), type: 1 },
  { name: adv.hostFqdn.toLowerCase(), type: 1 },
]);

console.log("header QR/AA", (answer.readUInt16BE(2) & 0xfc00) === 0x8400);
console.log("ANCOUNT", answer.readUInt16BE(6));

// Decode the answer section just enough to count record types by walking names.
function decodeName(buf: Buffer, offset: number): number {
  let cursor = offset;
  while (cursor < buf.length) {
    const len = buf[cursor];
    if (len === 0) return cursor + 1;
    if ((len & 0xc0) === 0xc0) return cursor + 2;
    cursor += 1 + len;
  }
  return cursor;
}
let cursor = 12;
const counts: Record<number, number> = {};
for (let i = 0; i < answer.readUInt16BE(6); i++) {
  cursor = decodeName(answer, cursor);
  const type = answer.readUInt16BE(cursor);
  const rdlength = answer.readUInt16BE(cursor + 8);
  counts[type] = (counts[type] ?? 0) + 1;
  cursor += 10 + rdlength;
}
console.log("records PTR(12)/SRV(33)/TXT(16)/A(1)", JSON.stringify(counts));
console.log("has PTR", (counts[12] ?? 0) >= 2, "has SRV", !!counts[33], "has TXT", !!counts[16], "has A", !!counts[1]);
assert.equal((counts[12] ?? 0) >= 2, true);
assert.ok(counts[33]);
assert.ok(counts[16]);
assert.ok(counts[1]);

const unicodeAdv = new MdnsAdvertiser(18182, "研发电脑-📝".repeat(20));
const instanceLabel = unicodeAdv.instanceFqdn.slice(0, unicodeAdv.instanceFqdn.indexOf("._flareins"));
assert.ok(Buffer.byteLength(instanceLabel, "utf8") <= 63);
assert.doesNotThrow(() => unicodeAdv.buildAnswer([
  { name: unicodeAdv.instanceFqdn.toLowerCase(), type: 33 },
]));
