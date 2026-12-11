import assert from "node:assert/strict";
import { canonicalHash, canonicalSortedFirst } from "../src/canonicalContent.js";
import { mergeRecordFile } from "../src/recordMerge.js";

const flare = "FlareIns";
const taskPath = `${flare}/tasks/inbox.org`;
const checkinPath = `${flare}/checkins/reading.org`;
const accountPath = `${flare}/account/account.org`;

function merge(path: string, base: string | null, a: string, b: string): string {
  const result = mergeRecordFile(path, flare, base, a, b);
  assert.ok(result !== null, `expected a record merge for ${path}`);
  return result;
}

const older = "* TODO Buy milk\nDEADLINE: <2026-01-10 Sat>\nold\n";
const newer = "* TODO Buy milk\nDEADLINE: <2026-02-10 Tue>\nnew\n";
assert.equal(merge(taskPath, null, older, newer), merge(taskPath, null, newer, older));
assert.ok(merge(taskPath, null, older, newer).includes("new"));

const tieA = "* TODO Buy milk\nalpha body\n";
const tieB = "* TODO Buy milk\nbeta body\n";
const tied = merge(taskPath, null, tieA, tieB);
assert.equal(tied, merge(taskPath, null, tieB, tieA));
assert.equal(tied, canonicalSortedFirst(tieA, tieB));

const base = "* TODO Buy milk\n:PROPERTIES:\n:ID: task-1\n:END:\n";
assert.ok(!merge(taskPath, base, "", base).includes("Buy milk"));
assert.ok(merge(taskPath, base, "* TODO Buy milk\n:PROPERTIES:\n:ID: task-1\n:END:\nlocal\n", "").includes("local"));
assert.ok(!merge(taskPath, base, "* TODO Walk\n", "* TODO Buy milk\n:PROPERTIES:\n:ID: task-1\n:END:\n").includes("Buy milk"));

const journalA = "{\"format\":1,\"deleted\":[\"task-1\"]}\n";
const journalB = "{\"format\":2,\"deleted\":{\"task-2\":42}}\n";
const journal = merge(`${flare}/tasks/sync-tombstones.json`, null, journalA, journalB);
assert.equal(journal, merge(`${flare}/tasks/sync-tombstones.json`, null, journalB, journalA));
assert.ok(journal.includes("task-1"));
assert.ok(journal.includes("task-2"));

const fewer = "#+TITLE: Reading\n* 2026-12\n- [2026-12-08]\n";
const more = "#+TITLE: Reading\n* 2026-12\n- [2026-12-08]\n- [2026-12-07]\n";
assert.equal(merge(checkinPath, null, fewer, more), more);
assert.equal(merge(checkinPath, null, more, fewer), more);

const accountA = "* 2026-12\n** [a1b2c3d4] 2026-12-08 :早餐:\n:PROPERTIES:\n:AMOUNT: 12.50\n:END:\n";
const accountB = "* 2026-12\n** [e5f6g7h8] 2026-12-09 :交通:\n:PROPERTIES:\n:AMOUNT: 8.00\n:END:\n";
const accountUnion = merge(accountPath, null, accountA, accountB);
assert.equal(accountUnion, merge(accountPath, null, accountB, accountA));
assert.ok(accountUnion.includes("a1b2c3d4"));
assert.ok(accountUnion.includes("e5f6g7h8"));

const accountDeleted = merge(accountPath, accountA, "", accountA);
assert.ok(!accountDeleted.includes("a1b2c3d4"));
assert.ok(!accountDeleted.includes("AMOUNT: 12.50"));

const accountModified = merge(
  accountPath,
  accountA,
  accountA.replace("12.50", "15.00"),
  accountB,
);
assert.ok(accountModified.includes("AMOUNT: 15.00"));
assert.ok(accountModified.includes("e5f6g7h8"));

assert.notEqual(canonicalHash(older), canonicalHash(newer));
console.log("record merge parity: OK");
