import type { App } from "obsidian";
import {
  ACCOUNT_FILE,
  CHECKINS_DIR,
  TASKS_DIR,
  deleteTask,
  listOrgFiles,
  newAccountId,
  newTaskId,
  normalizeCategory,
  parseAccount,
  parseCheckin,
  parseTasks,
  readText,
  renderAccount,
  renderCheckin,
  renderTask,
  sanitizeFileName,
  toggleTaskStatus,
  updateTask,
  withCheckinToday,
  writeText,
  type AccountRecord,
  type CheckinProject,
  type TaskDraft,
  type TaskItem,
} from "./flareData.js";

export interface AccountInput {
  date: string;
  amount: number;
  category: string;
  note: string;
}

function amountCents(input: AccountInput): number {
  return Math.round(input.amount * 100);
}

/** File operations for tasks, kept out of the view so the UI only renders. */
export class TaskService {
  constructor(private readonly app: App) {}

  async list(): Promise<TaskItem[]> {
    const tasks: TaskItem[] = [];
    for (const file of await listOrgFiles(this.app, TASKS_DIR)) {
      const text = await readText(this.app, file);
      if (text !== null) tasks.push(...parseTasks(file, text));
    }
    return tasks;
  }

  async add(draft: TaskDraft): Promise<void> {
    const path = `${TASKS_DIR}/inbox.org`;
    const current = (await readText(this.app, path)) ?? "";
    const prefix = current.trimEnd().length > 0 ? `${current.trimEnd()}\n\n` : "";
    await writeText(this.app, path, `${prefix}${renderTask(draft, newTaskId())}`);
  }

  async toggle(task: TaskItem): Promise<void> {
    const text = await readText(this.app, task.file);
    if (text !== null) await writeText(this.app, task.file, toggleTaskStatus(text, task.line));
  }

  async update(task: TaskItem, draft: TaskDraft): Promise<void> {
    const text = await readText(this.app, task.file);
    if (text !== null) await writeText(this.app, task.file, updateTask(text, task.line, draft));
  }

  async remove(task: TaskItem): Promise<void> {
    const text = await readText(this.app, task.file);
    if (text !== null) await writeText(this.app, task.file, deleteTask(text, task.line));
  }
}

/** File operations for check-in projects. */
export class CheckinService {
  constructor(private readonly app: App) {}

  async list(): Promise<CheckinProject[]> {
    const projects: CheckinProject[] = [];
    for (const file of await listOrgFiles(this.app, CHECKINS_DIR)) {
      const text = await readText(this.app, file);
      if (text !== null) projects.push(parseCheckin(file, text));
    }
    return projects;
  }

  async add(title: string, description: string): Promise<void> {
    const path = await this.uniqueFileName(title);
    await writeText(this.app, path, renderCheckin({ title, description, order: 0, archived: false, dates: [] }));
  }

  async checkIn(project: CheckinProject): Promise<void> {
    const text = await readText(this.app, project.file);
    if (text !== null) await writeText(this.app, project.file, withCheckinToday(text));
  }

  async update(project: CheckinProject, title: string, description: string): Promise<void> {
    const text = await readText(this.app, project.file);
    if (text === null) return;
    const current = parseCheckin(project.file, text);
    await writeText(this.app, project.file, renderCheckin({
      title,
      description,
      order: current.order,
      archived: current.archived,
      dates: current.dates,
    }));
  }

  async remove(project: CheckinProject): Promise<void> {
    try {
      await this.app.vault.adapter.remove(project.file);
    } catch {
      // A missing file already satisfies the delete.
    }
  }

  private async uniqueFileName(title: string): Promise<string> {
    const base = sanitizeFileName(title);
    const existing = new Set((await listOrgFiles(this.app, CHECKINS_DIR)).map((path) => path.toLowerCase()));
    let candidate = `${CHECKINS_DIR}/${base}.org`;
    let suffix = 2;
    while (existing.has(candidate.toLowerCase())) candidate = `${CHECKINS_DIR}/${base}-${suffix++}.org`;
    return candidate;
  }
}

/** File operations for the single accounting ledger. */
export class AccountService {
  constructor(private readonly app: App) {}

  async list(): Promise<AccountRecord[]> {
    return parseAccount((await readText(this.app, ACCOUNT_FILE)) ?? "");
  }

  async add(input: AccountInput): Promise<void> {
    const current = await this.list();
    await writeText(this.app, ACCOUNT_FILE, renderAccount([
      ...current,
      {
        id: newAccountId(current),
        date: input.date,
        amountCents: amountCents(input),
        category: normalizeCategory(input.category),
        note: input.note,
      },
    ]));
  }

  async update(record: AccountRecord, input: AccountInput): Promise<void> {
    const current = await this.list();
    await writeText(this.app, ACCOUNT_FILE, renderAccount(current.map((item) => item.id === record.id
      ? {
        ...item,
        date: input.date,
        amountCents: amountCents(input),
        category: normalizeCategory(input.category),
        note: input.note,
      }
      : item)));
  }

  async remove(record: AccountRecord): Promise<void> {
    const current = await this.list();
    await writeText(this.app, ACCOUNT_FILE, renderAccount(current.filter((item) => item.id !== record.id)));
  }
}
