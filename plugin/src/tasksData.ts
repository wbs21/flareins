import { localDate, type TaskDraft, type TaskItem } from "./flareModel.js";

const TODO_KEYWORDS = new Set([
  "TODO", "NEXT", "WAIT", "WAITING", "HOLD", "STARTED", "IN-PROGRESS", "DELEGATED", "SOMEDAY",
]);
const DONE_KEYWORDS = new Set(["DONE", "CANCELLED", "CANCELED"]);
const TASK_HEADING = /^(\*)[ \t]+(.*)$/;
const TASK_TAGS = /[ \t]+(:[^\s:]+(?::[^\s:]+)*:)[ \t]*$/;
const TASK_PRIORITY = /^\[#[A-Za-z]\][ \t]*/;
const DATE_STAMP = /[<[](\d{4}-\d{2}-\d{2})(?:[^>\]]*?(\d{2}):(\d{2}))?[>\]]/g;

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
