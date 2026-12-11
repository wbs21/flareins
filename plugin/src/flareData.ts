import type { App, TFile } from "obsidian";

/** Shared layout and Org parsing for the three FlareIns views. */
export const FLARE_ROOT = "FlareIns";
export const TASKS_DIR = `${FLARE_ROOT}/tasks`;
export const CHECKINS_DIR = `${FLARE_ROOT}/checkins`;
export const ACCOUNT_DIR = `${FLARE_ROOT}/account`;
export const ACCOUNT_FILE = `${ACCOUNT_DIR}/account.org`;

const TODO_KEYWORDS = new Set([
  "TODO", "NEXT", "WAIT", "WAITING", "HOLD", "STARTED", "IN-PROGRESS", "DELEGATED", "SOMEDAY",
]);
const DONE_KEYWORDS = new Set(["DONE", "CANCELLED", "CANCELED"]);
const TASK_HEADING = /^(\*)[ \t]+(.*)$/;
const TASK_TAGS = /[ \t]+(:[^\s:]+(?::[^\s:]+)*:)[ \t]*$/;
const TASK_PRIORITY = /^\[#[A-Za-z]\][ \t]*/;
const DATE_STAMP = /[<[](\d{4}-\d{2}-\d{2})(?:[^>\]]*?(\d{2}):(\d{2}))?[>\]]/g;

export interface TaskItem {
  file: string;
  line: number;
  keyword: string;
  title: string;
  done: boolean;
  priority?: string;
  scheduled?: string;
  deadline?: string;
  closed?: string;
  tags: string[];
}

export interface TaskDraft {
  title: string;
  priority?: string;
  scheduled?: string;
  deadline?: string;
  tags: string[];
}

export interface CheckinProject {
  file: string;
  title: string;
  description: string;
  order: number;
  archived: boolean;
  dates: string[];
  total: number;
  today: number;
}

export interface AccountRecord {
  id: string;
  date: string;
  amountCents: number;
  category: string;
  note: string;
}

export function localDate(now = new Date()): string {
  const year = now.getFullYear();
  const month = String(now.getMonth() + 1).padStart(2, "0");
  const day = String(now.getDate()).padStart(2, "0");
  return `${year}-${month}-${day}`;
}

export async function listOrgFiles(app: App, directory: string): Promise<string[]> {
  try {
    const listing = await app.vault.adapter.list(directory);
    return listing.files
      .filter((path) => path.toLowerCase().endsWith(".org"))
      .sort((a, b) => a.localeCompare(b));
  } catch {
    return [];
  }
}

export async function readText(app: App, path: string): Promise<string | null> {
  try {
    return await app.vault.adapter.read(path);
  } catch {
    return null;
  }
}

export async function writeText(app: App, path: string, text: string): Promise<void> {
  const existing = app.vault.getAbstractFileByPath(path) as TFile | null;
  if (existing) {
    await app.vault.adapter.write(path, text);
  } else {
    const slash = path.lastIndexOf("/");
    if (slash > 0) {
      const directory = path.slice(0, slash);
      try {
        await app.vault.adapter.mkdir(directory);
      } catch {
        // mkdir rejects when the directory already exists on some adapters.
      }
    }
    await app.vault.adapter.write(path, text);
  }
}

export function parseTasks(file: string, text: string): TaskItem[] {
  const lines = text.split("\n");
  const tasks: TaskItem[] = [];
  lines.forEach((line, index) => {
    const heading = TASK_HEADING.exec(line);
    if (!heading) return;
    let rest = heading[2];
    let tags: string[] = [];
    const tagMatch = TASK_TAGS.exec(rest);
    if (tagMatch) {
      tags = tagMatch[1].split(":").filter(Boolean);
      rest = rest.slice(0, tagMatch.index).trimEnd();
    }
    const priorityMatch = TASK_PRIORITY.exec(rest);
    const priority = priorityMatch?.[0]?.match(/\[#([A-Za-z])\]/)?.[1];
    rest = rest.replace(TASK_PRIORITY, "");
    const first = rest.split(/\s+/).filter(Boolean)[0] ?? "";
    const keyword = first.toUpperCase();
    if (!TODO_KEYWORDS.has(keyword) && !DONE_KEYWORDS.has(keyword)) return;
    const title = rest.slice(first.length).trim();
    const planning = lines[index + 1] ?? "";
    tasks.push({
      file,
      line: index,
      keyword,
      title: title.length > 0 ? title : "(untitled)",
      done: DONE_KEYWORDS.has(keyword),
      priority,
      scheduled: planningValue(planning, "SCHEDULED"),
      deadline: planningValue(planning, "DEADLINE"),
      closed: planningValue(planning, "CLOSED"),
      tags,
    });
  });
  return tasks;
}

function planningValue(line: string, key: string): string | undefined {
  const match = new RegExp(`${key}:\\s*[<\\[]([^>\\]]+)[>\\]]`).exec(line);
  return match?.[1]?.replace(/\s+\w{3}$/, "").trim() || undefined;
}

export function newTaskId(existing: Set<string> = new Set()): string {
  for (let attempt = 0; attempt < 20; attempt++) {
    const id = Math.random().toString(16).slice(2, 10).padEnd(8, "0");
    if (!existing.has(id)) return id;
  }
  return Date.now().toString(16).slice(-8);
}

export function renderTask(draft: TaskDraft, id: string, keyword = "TODO"): string {
  const priority = draft.priority ? ` [#${draft.priority}]` : "";
  const tags = draft.tags.length > 0 ? ` :${draft.tags.join(":")}:` : "";
  const lines = [`* ${keyword}${priority} ${draft.title.trim()}${tags}`];
  const planning = [
    draft.scheduled ? `SCHEDULED: <${draft.scheduled}>` : null,
    draft.deadline ? `DEADLINE: <${draft.deadline}>` : null,
  ].filter(Boolean).join(" ");
  if (planning.length > 0) lines.push(planning);
  lines.push(":PROPERTIES:", `:ID: ${id}`, ":END:", "");
  return lines.join("\n");
}

/** Updates title, priority, tags and planning dates without touching the body. */
export function updateTask(text: string, lineIndex: number, draft: TaskDraft): string {
  const lines = text.split("\n");
  const line = lines[lineIndex];
  if (line === undefined) return text;
  const heading = /^(\*+)[ \t]+(\S+)(.*)$/.exec(line);
  if (!heading) return text;
  const priority = draft.priority ? ` [#${draft.priority}]` : "";
  const tags = draft.tags.length > 0 ? ` :${draft.tags.join(":")}:` : "";
  lines[lineIndex] = `${heading[1]} ${heading[2]}${priority} ${draft.title.trim()}${tags}`;

  let planningIndex = lineIndex + 1;
  const planning = lines[planningIndex] ?? "";
  const hasPlanning = /^(SCHEDULED|DEADLINE|CLOSED):/.test(planning);
  const existingClosed = /CLOSED:\s*[<\[][^>\]]+[>\]]/.exec(planning)?.[0];
  const parts = [
    draft.scheduled ? `SCHEDULED: <${draft.scheduled}>` : null,
    draft.deadline ? `DEADLINE: <${draft.deadline}>` : null,
    existingClosed ?? null,
  ].filter(Boolean);
  if (hasPlanning) {
    if (parts.length > 0) lines[planningIndex] = parts.join(" ");
    else lines.splice(planningIndex, 1);
  } else if (parts.length > 0) {
    lines.splice(planningIndex, 0, parts.join(" "));
  }
  return lines.join("\n");
}

export function checkinStreak(dates: string[], today = localDate()): number {
  const set = new Set(dates);
  let cursor = set.has(today) ? today : shiftDate(today, -1);
  if (!set.has(cursor)) return 0;
  let count = 0;
  while (set.has(cursor)) {
    count++;
    cursor = shiftDate(cursor, -1);
  }
  return count;
}

export function checkinBestStreak(dates: string[]): number {
  const days = [...new Set(dates)].sort();
  let best = 0;
  let run = 0;
  let previous: string | null = null;
  for (const day of days) {
    if (previous !== null && shiftDate(previous, 1) === day) run++;
    else run = 1;
    if (run > best) best = run;
    previous = day;
  }
  return best;
}

export function shiftDate(date: string, delta: number): string {
  const [year, month, day] = date.split("-").map(Number);
  const value = new Date(year, month - 1, day);
  value.setDate(value.getDate() + delta);
  return localDate(value);
}

export function shiftMonth(month: string, delta: number): string {
  const [year, m] = month.split("-").map(Number);
  const value = new Date(year, m - 1 + delta, 1);
  return `${value.getFullYear()}-${String(value.getMonth() + 1).padStart(2, "0")}`;
}

/** Toggles TODO/DONE on one top-level heading and adds/removes CLOSED. */
export function toggleTaskStatus(text: string, lineIndex: number, today = localDate()): string {
  const lines = text.split("\n");
  const line = lines[lineIndex];
  if (line === undefined) return text;
  const heading = /^(\*+)[ \t]+(\S+)(.*)$/.exec(line);
  if (!heading) return text;
  const keyword = heading[2].toUpperCase();
  const isDone = DONE_KEYWORDS.has(keyword);
  const nextKeyword = isDone ? "TODO" : "DONE";
  lines[lineIndex] = `${heading[1]} ${nextKeyword}${heading[3]}`;

  const planningIndex = lineIndex + 1;
  const planning = lines[planningIndex] ?? "";
  const hasPlanning = /^(SCHEDULED|DEADLINE|CLOSED):/.test(planning);
  if (!isDone) {
    const closed = `CLOSED: [${today}]`;
    if (hasPlanning) {
      const withoutClosed = planning.replace(/\s*CLOSED:\s*[<\[][^>\]]+[>\]]/g, "").trim();
      lines[planningIndex] = withoutClosed.length > 0 ? `${withoutClosed} ${closed}` : closed;
    } else {
      lines.splice(planningIndex, 0, closed);
    }
  } else if (hasPlanning) {
    const withoutClosed = planning.replace(/\s*CLOSED:\s*[<\[][^>\]]+[>\]]/g, "").trim();
    if (withoutClosed.length === 0) lines.splice(planningIndex, 1);
    else lines[planningIndex] = withoutClosed;
  }
  return lines.join("\n");
}

export function parseCheckin(file: string, text: string): CheckinProject {
  let title = file.split("/").pop()?.replace(/\.org$/i, "") ?? file;
  let description = "";
  let order = 0;
  let archived = false;
  const dates: string[] = [];
  for (const raw of text.split("\n")) {
    const line = raw.trim();
    if (/^#\+TITLE:/i.test(line)) title = line.slice(line.indexOf(":") + 1).trim() || title;
    else if (/^#\+DESCRIPTION:/i.test(line)) description = line.slice(line.indexOf(":") + 1).trim();
    else if (/^#\+ORDER:/i.test(line)) order = Number(line.slice(line.indexOf(":") + 1).trim()) || 0;
    else if (/^#\+ARCHIVED:/i.test(line)) archived = line.slice(line.indexOf(":") + 1).trim().toLowerCase() === "true";
    else {
      const date = /^-\s*\[(\d{4}-\d{2}-\d{2})]\s*$/.exec(line);
      if (date) dates.push(date[1]);
    }
  }
  const today = localDate();
  return {
    file,
    title,
    description,
    order,
    archived,
    dates,
    total: dates.length,
    today: dates.filter((date) => date === today).length,
  };
}

export function renderCheckin(project: Omit<CheckinProject, "file" | "total" | "today">): string {
  const lines = [`#+TITLE: ${project.title.trim().replace(/\n/g, " ")}`];
  if (project.description.trim().length > 0) {
    lines.push(`#+DESCRIPTION: ${project.description.trim().replace(/\n/g, " ")}`);
  }
  lines.push("#+TYPE: flareins-checkin", "#+VERSION: 1");
  lines.push(`#+ORDER: ${project.order}`);
  lines.push(`#+ARCHIVED: ${project.archived ? "true" : "false"}`);
  const months = [...new Set(project.dates.map((date) => date.slice(0, 7)))]
    .sort((a, b) => b.localeCompare(a));
  for (const month of months) {
    lines.push("", `* ${month}`);
    project.dates
      .filter((date) => date.startsWith(`${month}-`))
      .sort((a, b) => b.localeCompare(a))
      .forEach((date) => lines.push(`- [${date}]`));
  }
  return `${lines.join("\n")}\n`;
}

export function withCheckinToday(text: string, today = localDate()): string {
  const project = parseCheckin("project.org", text);
  if (project.dates.includes(today)) return text;
  return renderCheckin({
    title: project.title,
    description: project.description,
    order: project.order,
    archived: project.archived,
    dates: [...project.dates, today],
  });
}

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

export function sanitizeFileName(title: string): string {
  return title.replace(/[\\/:*?"<>|]/g, "-").replace(/\s+/g, " ").trim().slice(0, 80) || "untitled";
}


/** Replaces the display title while keeping the task keyword and trailing tags. */
export function updateTaskTitle(text: string, lineIndex: number, title: string): string {
  const lines = text.split("\n");
  const line = lines[lineIndex];
  if (line === undefined) return text;
  const heading = /^(\*+[ \t]+)(\S+)(.*)$/.exec(line);
  if (!heading) return text;
  const tags = TASK_TAGS.exec(heading[3])?.[1];
  lines[lineIndex] = `${heading[1]}${heading[2]} ${title.trim()}${tags ? ` ${tags}` : ""}`;
  return lines.join("\n");
}

/** Removes one top-level task subtree. */
export function deleteTask(text: string, lineIndex: number): string {
  const lines = text.split("\n");
  if (lineIndex < 0 || lineIndex >= lines.length) return text;
  let end = lines.length;
  for (let index = lineIndex + 1; index < lines.length; index++) {
    if (TASK_HEADING.test(lines[index])) {
      end = index;
      break;
    }
  }
  lines.splice(lineIndex, end - lineIndex);
  while (lineIndex > 0 && lineIndex < lines.length && lines[lineIndex] === "" && lines[lineIndex - 1] === "") {
    lines.splice(lineIndex, 1);
  }
  return lines.join("\n");
}

/** Extracts the latest timestamp used by task merge, for view sorting. */
export function latestTaskStamp(text: string): number | null {
  let latest: number | null = null;
  let match: RegExpExecArray | null;
  DATE_STAMP.lastIndex = 0;
  while ((match = DATE_STAMP.exec(text)) !== null) {
    const at = Date.UTC(
      Number(match[1].slice(0, 4)),
      Number(match[1].slice(5, 7)) - 1,
      Number(match[1].slice(8, 10)),
      match[2] ? Number(match[2]) : 0,
      match[3] ? Number(match[3]) : 0,
    );
    if (Number.isFinite(at) && (latest === null || at > latest)) latest = at;
  }
  return latest;
}
