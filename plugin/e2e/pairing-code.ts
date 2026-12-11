import assert from "node:assert/strict";
import { createPairingUrl, generatePairingCode } from "../src/pairingCode.js";

const code = generatePairingCode();
assert.match(code, /^qr-[A-Za-z0-9_-]{24}$/);
assert.notEqual(generatePairingCode(), code);

const url = new URL(createPairingUrl("192.168.1.8", 51251, "Studio Mac", code));
assert.equal(url.protocol, "flareins:");
assert.equal(url.hostname, "pair");
assert.equal(url.searchParams.get("v"), "1");
assert.equal(url.searchParams.get("host"), "192.168.1.8");
assert.equal(url.searchParams.get("port"), "51251");
assert.equal(url.searchParams.get("name"), "Studio Mac");
assert.equal(url.searchParams.get("code"), code);

console.log("pairing code: OK");
