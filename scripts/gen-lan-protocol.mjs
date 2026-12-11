#!/usr/bin/env node
// Regenerates the LAN protocol constants for both peers from the shared
// contract. Run from the repo root:
//
//   node scripts/gen-lan-protocol.mjs
//
// `--check` compares the generated Kotlin/TypeScript mirrors and the Android
// test fixture byte-for-byte with this contract, so neither peer can silently
// drift to a different protocol definition.

import { readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const contractPath = join(root, "contract", "lan-protocol-vectors.json");
const contract = JSON.parse(readFileSync(contractPath, "utf8"));

const version = contract.protocolVersion;
if (!Number.isInteger(version) || version < 1) {
  throw new Error(`${contractPath}: protocolVersion must be a positive integer`);
}
if (!Array.isArray(contract.capabilities) || contract.capabilities.length === 0) {
  throw new Error(`${contractPath}: capabilities must be a non-empty array`);
}

/** `paged-list-v1` -> `PAGED_LIST` (drop the protocol-version suffix). */
function constantName(capability) {
  const parts = capability.split("-");
  if (/^v\d+$/.test(parts[parts.length - 1])) parts.pop();
  return parts.map((p) => p.toUpperCase()).join("_");
}

const seen = new Map();
const entries = contract.capabilities.map((capability) => {
  if (typeof capability !== "string" || capability.length === 0) {
    throw new Error(`${contractPath}: every capability must be a non-empty string`);
  }
  const name = constantName(capability);
  if (seen.has(name)) {
    throw new Error(`${contractPath}: capabilities '${seen.get(name)}' and '${capability}' map to the same constant ${name}`);
  }
  seen.set(name, capability);
  return { capability, name };
});

const header = "// Generated from contract/lan-protocol-vectors.json. Do not edit by hand.";
const kotlin = `${header}
package com.flareins.app.lan

internal object LanProtocolGenerated {
    const val VERSION = ${version}
${entries.map(({ capability, name }) => `    const val CAPABILITY_${name} = "${capability}"`).join("\n")}
    val CAPABILITIES = listOf(
${entries.map(({ name }) => `        CAPABILITY_${name},`).join("\n")}
    )
}
`;

const ts = `${header}
export const GENERATED_PROTOCOL_VERSION = ${version};
${entries.map(({ capability, name }) => `export const GENERATED_CAPABILITY_${name} = "${capability}";`).join("\n")}
export const GENERATED_CAPABILITIES = [
${entries.map(({ name }) => `  GENERATED_CAPABILITY_${name},`).join("\n")}
] as const;
`;

const outputs = [
  [join(root, "notes-sync", "src", "main", "java", "com", "flareins", "app", "lan", "LanProtocolGenerated.kt"), kotlin],
  [join(root, "plugin", "src", "lanProtocolGenerated.ts"), ts],
  // LanProtocolTest reads this classpath resource. Keep it identical to the
  // shared contract so both peers are validated against the same vectors.
  [join(root, "notes-sync", "src", "test", "resources", "lan-protocol-vectors.json"), readFileSync(contractPath, "utf8")],
];

if (process.argv.includes("--check")) {
  let stale = false;
  for (const [file, expected] of outputs) {
    let actual;
    try {
      actual = readFileSync(file, "utf8");
    } catch {
      actual = undefined;
    }
    if (actual !== expected) {
      stale = true;
      console.error(`Out of date: ${file} (run node scripts/gen-lan-protocol.mjs)`);
    }
  }
  if (stale) {
    process.exitCode = 1;
  } else {
    console.log(`Protocol mirrors up to date: v${version}, ${entries.length} capabilities.`);
  }
} else {
  for (const [file, content] of outputs) writeFileSync(file, content);
  console.log(`Generated protocol v${version} with ${entries.length} capabilities.`);
}
