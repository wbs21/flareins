import type { AccountRecord } from "./flareModel.js";

export function parseAccount(text: string): AccountRecord[] {
  const lines = text.split("\n");
  const records: AccountRecord[] = [];
  let current: AccountRecord | null = null;
  for (const raw of lines) {
    const line = raw.trim();
    const heading = /^\*+\s+\[([a-z0-9]{8})]\s+(\d{4}-\d{2}-\d{2})(?:\s+(.*))?$/.exec(line);
    if (heading) {
      if (current) records.push(current);
      const tag = /(?:^|\s):([^:\s]+(?::[^:\s]+)*):\s*$/.exec(heading[3] ?? "")?.[1]?.split(":")[0] ?? "";
      current = {
        id: heading[1],
        date: heading[2],
        amountCents: 0,
        category: normalizeCategory(tag),
        note: "",
      };
      continue;
    }
    if (!current) continue;
    const amount = /^\s*:AMOUNT:\s*(.+?)\s*$/.exec(line);
    if (amount) current.amountCents = Math.round(Number(amount[1]) * 100) || 0;
    const note = /^\s*:NOTE:\s*(.*?)\s*$/.exec(line);
    if (note) current.note = note[1];
  }
  if (current) records.push(current);
  return records.filter((record) => record.amountCents > 0);
}

export function renderAccount(records: AccountRecord[]): string {
  const lines = ["#+TITLE: Account", "#+TYPE: flareins-account", "#+VERSION: 1"];
  const months = [...new Set(records.map((record) => record.date.slice(0, 7)))]
    .sort((a, b) => b.localeCompare(a));
  for (const month of months) {
    lines.push("", `* ${month}`);
    records
      .filter((record) => record.date.startsWith(`${month}-`))
      .sort((a, b) => b.date.localeCompare(a.date) || a.id.localeCompare(b.id))
      .forEach((record) => {
        lines.push(`** [${record.id}] ${record.date} :${record.category}:`);
        lines.push(":PROPERTIES:");
        lines.push(`:AMOUNT: ${formatAmount(record.amountCents)}`);
        if (record.note.length > 0) lines.push(`:NOTE: ${record.note}`);
        lines.push(":END:");
      });
  }
  return `${lines.join("\n")}\n`;
}

export function formatAmount(cents: number): string {
  return (cents / 100).toFixed(2);
}

export function normalizeCategory(raw: string): string {
  const trimmed = raw.replace(/^[\s:：\u00a0\u2007\u202f\u3000]+|[\s:：\u00a0\u2007\u202f\u3000]+$/g, "");
  const normalized = trimmed.replace(/[\s:：\u00a0\u2007\u202f\u3000]+/g, "-").replace(/-+/g, "-").slice(0, 24);
  return normalized.length > 0 ? normalized : "uncategorized";
}

export function newAccountId(records: AccountRecord[]): string {
  const existing = new Set(records.map((record) => record.id));
  for (let attempt = 0; attempt < 20; attempt++) {
    const id = Math.random().toString(16).slice(2, 10).padEnd(8, "0");
    if (!existing.has(id)) return id;
  }
  return Date.now().toString(16).slice(-8);
}
