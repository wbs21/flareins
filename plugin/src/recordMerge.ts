import { canonicalHash, canonicalSortedFirst, normalizeContent } from "./canonicalContent.js";

/**
 * Deterministic record merges shared with the Android client. The sync server
 * currently accepts the phone's merged uploads, but keeping this module
 * identical means either side can safely become the merging side later.
 */

interface TaskRecord {
  key: string;
  text: string;
  latest: number | null;
}

const TASK_HEADING = /^(\*)[ \t]+(.*)$/;
const TASK_TAGS = /[ \t]+(:[^\s:]+(?::[^\s:]+)*:)[ \t]*$/;
const TASK_PRIORITY = /^\[#[A-Za-z]\][ \t]*/;
const TASK_KEYWORDS = new Set([
  "TODO", "DONE", "NEXT", "WAIT", "WAITING", "HOLD", "CANCELLED", "CANCELED",
  "IN-PROGRESS", "STARTED", "DELEGATED", "SOMEDAY",
]);
const TIMESTAMP = /[<[](\d{4})-(\d{2})-(\d{2})(?:[^>\]]*?(\d{2}):(\d{2}))?[>\]]/g;

export function mergeRecordFile(
  path: string,
  flareDirName: string,
  baseText: string | null,
  aText: string,
  bText: string,
): string | null {
  const tasksPrefix = `${flareDirName}/tasks/`;
  const checkinsPrefix = `${flareDirName}/checkins/`;
  const accountFile = `${flareDirName}/account/account.org`;

  if (path === `${flareDirName}/tasks/sync-tombstones.json` ||
      path === `${flareDirName}/account/sync-tombstones.json`) {
    return mergeTombstoneJournal(aText, bText);
  }
  if (path.startsWith(tasksPrefix) && path.toLowerCase().endsWith(".org")) {
    return mergeTasks(baseText, aText, bText);
  }
  if (path.startsWith(checkinsPrefix) && path.toLowerCase().endsWith(".org")) {
    return mergeCheckins(aText, bText);
  }
  if (path === accountFile) {
    return renderAccount(mergeAccount(baseText, aText, bText));
  }
  return null;
}

function mergeTasks(baseText: string | null, aText: string, bText: string): string {
  const a = taskRecords(aText);
  const b = taskRecords(bText);
  const base = baseText?.trim() ? taskRecords(baseText) : new Map<string, TaskRecord[]>();
  const keys = [...new Set([...a.keys(), ...b.keys(), ...base.keys()])].sort();
  const merged: TaskRecord[] = [];

  for (const key of keys) {
    const left = a.get(key) ?? [];
    const right = b.get(key) ?? [];
    const baseline = base.get(key) ?? [];
    const count = Math.max(left.length, right.length, baseline.length);
    for (let index = 0; index < count; index++) {
      const chosen = resolveTask(baseline[index], left[index], right[index]);
      if (chosen) merged.push(chosen);
    }
  }
  merged.sort((left, right) =>
    left.key.localeCompare(right.key) || canonicalHash(left.text).localeCompare(canonicalHash(right.text)));

  const aHeader = taskHeader(aText);
  const bHeader = taskHeader(bText);
  const header = aHeader.trim().length === 0
    ? normalizeContent(bHeader)
    : bHeader.trim().length === 0
      ? normalizeContent(aHeader)
      : canonicalSortedFirst(`${aHeader}\n`, `${bHeader}\n`);
  const body = merged.map((record) => record.text).join("\n\n");
  const out = [header.trimEnd(), body].filter((part) => part.length > 0).join("\n\n");
  return out.length === 0 ? out : `${out}\n`;
}

function taskRecords(text: string): Map<string, TaskRecord[]> {
  const lines = text.split("\n");
  const headings: Array<{ line: number; rest: string }> = [];
  lines.forEach((line, index) => {
    const match = TASK_HEADING.exec(line);
    if (match) headings.push({ line: index, rest: match[2] });
  });
  const result = new Map<string, TaskRecord[]>();
  headings.forEach((heading, index) => {
    const end = headings[index + 1]?.line ?? lines.length;
    const recordText = normalizeContent(lines.slice(heading.line, end).join("\n")).trimEnd();
    const ids = taskIds(recordText);
    const key = ids.length > 0
      ? `id:${ids[0]}`
      : `title:1\u0000${taskTitle(heading.rest)}`;
    const record: TaskRecord = {
      key,
      text: recordText,
      latest: latestTimestamp(recordText),
    };
    const records = result.get(key) ?? [];
    records.push(record);
    result.set(key, records);
  });
  result.forEach((records) => records.sort((a, b) => canonicalHash(a.text).localeCompare(canonicalHash(b.text))));
  return result;
}

function taskHeader(text: string): string {
  const lines = text.split("\n");
  for (let index = 0; index < lines.length; index++) {
    if (TASK_HEADING.test(lines[index])) return lines.slice(0, index).join("\n");
  }
  return lines.join("\n");
}

function taskIds(text: string): string[] {
  const ids: string[] = [];
  const pattern = /^[ \t]*:(ID|CUSTOM_ID):[ \t]*(.*?)[ \t]*$/gim;
  let match: RegExpExecArray | null;
  while ((match = pattern.exec(text)) !== null) {
    const value = match[2].trim();
    if (value.length > 0 && !ids.includes(value)) ids.push(value);
  }
  return ids;
}

function taskTitle(rest: string): string {
  let value = rest;
  value = value.replace(TASK_TAGS, "");
  value = value.replace(TASK_PRIORITY, "");
  const first = value.split(/\s+/).filter(Boolean)[0];
  if (first && TASK_KEYWORDS.has(first.toUpperCase())) {
    value = value.slice(value.indexOf(first) + first.length).trimStart();
  }
  return value.trim();
}

function latestTimestamp(text: string): number | null {
  let latest: number | null = null;
  let match: RegExpExecArray | null;
  TIMESTAMP.lastIndex = 0;
  while ((match = TIMESTAMP.exec(text)) !== null) {
    const at = Date.UTC(
      Number(match[1]),
      Number(match[2]) - 1,
      Number(match[3]),
      match[4] ? Number(match[4]) : 0,
      match[5] ? Number(match[5]) : 0,
    );
    if (Number.isFinite(at) && (latest === null || at > latest)) latest = at;
  }
  return latest;
}

function resolveTask(
  base: TaskRecord | undefined,
  left: TaskRecord | undefined,
  right: TaskRecord | undefined,
): TaskRecord | null {
  if (left && right) {
    if (left.text === right.text) return left;
    if (base && left.text === base.text) return right;
    if (base && right.text === base.text) return left;
    return pickNewer(left, right);
  }
  if (left) return base && left.text === base.text ? null : left;
  if (right) return base && right.text === base.text ? null : right;
  return null;
}

function pickNewer(a: TaskRecord, b: TaskRecord): TaskRecord {
  if (a.latest !== null && b.latest === null) return a;
  if (b.latest !== null && a.latest === null) return b;
  if (a.latest !== null && b.latest !== null && a.latest !== b.latest) {
    return a.latest > b.latest ? a : b;
  }
  return canonicalHash(a.text) <= canonicalHash(b.text) ? a : b;
}

function mergeCheckins(aText: string, bText: string): string {
  const a = checkinCount(aText);
  const b = checkinCount(bText);
  if (a !== b) return a > b ? aText : bText;
  return canonicalSortedFirst(aText, bText);
}

function checkinCount(text: string): number {
  return text.split("\n").filter((line) => /^[ \t]*-[ \t]*\[\d{4}-\d{2}-\d{2}][ \t]*$/.test(line)).length;
}

interface AccountRecord {
  id: string;
  date: string;
  amountCents: number;
  category: string;
  note: string;
}

const ACCOUNT_HEADING = /^\*+[ \t]+\[([a-z0-9]{8})][ \t]+(\d{4}-\d{2}-\d{2})(?:[ \t]+(.*))?$/;
const ACCOUNT_TAGS = /(?:^|\s):([^:\s]+(?::[^:\s]+)*):\s*$/;
const ACCOUNT_AMOUNT = /^\s*:AMOUNT:\s*(.+?)\s*$/;
const ACCOUNT_NOTE = /^\s*:NOTE:\s*(.*?)\s*$/;

function mergeAccount(
  baseText: string | null,
  aText: string,
  bText: string,
): AccountRecord[] {
  const base = mapAccount(baseText ?? "");
  const local = mapAccount(aText);
  const remote = mapAccount(bText);
  const byId = new Map<string, AccountRecord>();
  for (const id of [...new Set([...base.keys(), ...local.keys(), ...remote.keys()])]) {
    const baseline = base.get(id);
    const left = local.get(id);
    const right = remote.get(id);
    let chosen: AccountRecord | undefined;
    if (left && right) {
      if (accountContent(left) === accountContent(right)) chosen = left;
      else if (baseline && accountContent(left) === accountContent(baseline)) chosen = right;
      else if (baseline && accountContent(right) === accountContent(baseline)) chosen = left;
      else chosen = pickAccount(left, right);
    } else if (left) {
      chosen = baseline && accountContent(left) === accountContent(baseline) ? undefined : left;
    } else if (right) {
      chosen = baseline && accountContent(right) === accountContent(baseline) ? undefined : right;
    }
    if (chosen) byId.set(id, chosen);
  }

  const byContent = new Map<string, AccountRecord>();
  for (const record of [...byId.values()].sort((a, b) => a.id.localeCompare(b.id))) {
    const key = accountContent(record);
    const existing = byContent.get(key);
    if (!existing || record.id < existing.id) byContent.set(key, record);
  }
  return [...byContent.values()].sort((a, b) =>
    b.date.localeCompare(a.date) || a.id.localeCompare(b.id));
}

function mapAccount(text: string): Map<string, AccountRecord> {
  const lines = text.split("\n");
  const headings: Array<{ line: number; id: string; date: string; rest: string }> = [];
  lines.forEach((line, index) => {
    const match = ACCOUNT_HEADING.exec(line.trim());
    if (match) headings.push({ line: index, id: match[1], date: match[2], rest: match[3] ?? "" });
  });
  const result = new Map<string, AccountRecord>();
  headings.forEach((heading) => {
    const end = lines.findIndex((line, index) =>
      index > heading.line && /^\*+\s+/.test(line));
    const bodyEnd = end < 0 ? lines.length : end;
    let amount: number | null = null;
    let note = "";
    for (const raw of lines.slice(heading.line + 1, bodyEnd)) {
      const amountMatch = ACCOUNT_AMOUNT.exec(raw);
      if (amountMatch) amount = parseAmountCents(amountMatch[1]);
      const noteMatch = ACCOUNT_NOTE.exec(raw);
      if (noteMatch) note = normalizeNote(noteMatch[1]);
    }
    if (amount === null) return;
    const tag = ACCOUNT_TAGS.exec(heading.rest)?.[1]?.split(":")[0] ?? "";
    result.set(heading.id, {
      id: heading.id,
      date: heading.date,
      amountCents: amount,
      category: normalizeCategory(tag),
      note,
    });
  });
  return result;
}

function accountContent(record: AccountRecord): string {
  return `${record.date}|${record.amountCents}|${record.category}|${record.note}`;
}

function pickAccount(a: AccountRecord, b: AccountRecord): AccountRecord {
  return canonicalHash(accountContent(a)) <= canonicalHash(accountContent(b)) ? a : b;
}

function renderAccount(records: AccountRecord[]): string {
  const lines = ["#+TITLE: Account", "#+TYPE: flareins-account", "#+VERSION: 1"];
  const months = [...new Set(records.map((record) => record.date.slice(0, 7)))]
    .sort((a, b) => b.localeCompare(a));
  for (const month of months) {
    lines.push("", `* ${month}`);
    const monthRecords = records.filter((record) => record.date.startsWith(`${month}-`))
      .sort((a, b) => b.date.localeCompare(a.date) || a.id.localeCompare(b.id));
    for (const record of monthRecords) {
      lines.push(`** [${record.id}] ${record.date} :${record.category}:`);
      lines.push(":PROPERTIES:");
      lines.push(`:AMOUNT: ${formatAmount(record.amountCents)}`);
      if (record.note.length > 0) lines.push(`:NOTE: ${record.note}`);
      lines.push(":END:");
    }
  }
  return `${lines.join("\n")}\n`;
}

function parseAmountCents(raw: string): number | null {
  const value = Number(raw.trim());
  if (!Number.isFinite(value) || value <= 0) return null;
  const cents = Math.round(value * 100);
  return cents > 0 ? cents : null;
}

function formatAmount(cents: number): string {
  return (cents / 100).toFixed(2);
}

function normalizeCategory(raw: string): string {
  const trimmed = raw.replace(/^[\s:：\u00a0\u2007\u202f\u3000]+|[\s:：\u00a0\u2007\u202f\u3000]+$/g, "");
  const joined = trimmed.replace(/[\s:：\u00a0\u2007\u202f\u3000]+/g, "-")
    .replace(/-+/g, "-")
    .slice(0, 24);
  return joined.length > 0 ? joined : "uncategorized";
}

function normalizeNote(raw: string): string {
  return raw.replace(/[\r\n]+/g, " ").trim().slice(0, 200);
}

function mergeTombstoneJournal(aText: string, bText: string): string {
  const ids = new Map<string, number>();
  for (const text of [aText, bText]) {
    for (const [id, at] of parseTombstones(text)) {
      ids.set(id, Math.max(ids.get(id) ?? at, at));
    }
  }
  const deleted: Record<string, number> = {};
  for (const id of [...ids.keys()].sort()) deleted[id] = ids.get(id)!;
  return `${JSON.stringify({ format: 2, deleted }, null, 2)}\n`;
}

function parseTombstones(text: string): Map<string, number> {
  const result = new Map<string, number>();
  if (text.trim().length === 0) return result;
  try {
    const parsed = JSON.parse(text) as { deleted?: unknown };
    const deleted = parsed.deleted;
    if (Array.isArray(deleted)) {
      for (const id of deleted) if (typeof id === "string" && id.length > 0) result.set(id, 0);
    } else if (deleted && typeof deleted === "object") {
      for (const [id, value] of Object.entries(deleted as Record<string, unknown>)) {
        const at = typeof value === "number" ? value : 0;
        result.set(id, at);
      }
    }
  } catch {
    // A broken journal must not abort a sync; treat it as empty.
  }
  return result;
}
