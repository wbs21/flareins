import { localDate, type CheckinProject } from "./flareModel.js";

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
