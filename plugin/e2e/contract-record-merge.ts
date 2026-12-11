import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { canonicalHash } from "../src/canonicalContent.js";
import { mergeRecordFile } from "../src/recordMerge.js";

interface Case {
  name: string;
  path: string;
  base: string | null;
  a: string;
  b: string;
  deletedIds?: string[];
  expected: string;
}

const contract = JSON.parse(
  fs.readFileSync(path.join(process.cwd(), "..", "contract", "record-merge-vectors.json"), "utf8"),
) as {
  canonical: Array<{ name: string; input: string; sha256: string }>;
  tasks: Case[];
  checkins: Case[];
  account: Case[];
};

for (const item of contract.canonical) {
  assert.equal(canonicalHash(item.input), item.sha256, `canonical: ${item.name}`);
}
for (const item of [...contract.tasks, ...contract.checkins, ...contract.account]) {
  const result = mergeRecordFile(
    item.path,
    "FlareIns",
    item.base,
    item.a,
    item.b,
    new Set(item.deletedIds ?? []),
  );
  assert.equal(result, item.expected, `${item.path}: ${item.name}`);
}
console.log("cross-language record merge contract: OK");
