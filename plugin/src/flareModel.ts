/** Shared layout constants and view data models. */
export const FLARE_ROOT = "FlareIns";
export const TASKS_DIR = `${FLARE_ROOT}/tasks`;
export const CHECKINS_DIR = `${FLARE_ROOT}/checkins`;
export const ACCOUNT_DIR = `${FLARE_ROOT}/account`;
export const ACCOUNT_FILE = `${ACCOUNT_DIR}/account.org`;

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
