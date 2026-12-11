import { ItemView, Modal, Notice, Setting, type App, type WorkspaceLeaf } from "obsidian";
import { t, type MessageKey } from "./i18n.js";
import {
  ACCOUNT_FILE,
  CHECKINS_DIR,
  FLARE_ROOT,
  TASKS_DIR,
  checkinBestStreak,
  checkinStreak,
  deleteTask,
  formatAmount,
  listOrgFiles,
  localDate,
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
  shiftDate,
  shiftMonth,
  toggleTaskStatus,
  updateTask,
  withCheckinToday,
  writeText,
  type AccountRecord,
  type CheckinProject,
  type TaskDraft,
  type TaskItem,
} from "./flareData.js";

export const TASKS_VIEW_TYPE = "flareins-tasks-view";
export const CHECKINS_VIEW_TYPE = "flareins-checkins-view";
export const ACCOUNT_VIEW_TYPE = "flareins-account-view";
export const FLARE_VIEW_TYPES = [TASKS_VIEW_TYPE, CHECKINS_VIEW_TYPE, ACCOUNT_VIEW_TYPE] as const;

const VIEW_LABELS: Array<{ type: string; label: MessageKey }> = [
  { type: TASKS_VIEW_TYPE, label: "view.tasks" },
  { type: CHECKINS_VIEW_TYPE, label: "view.checkins" },
  { type: ACCOUNT_VIEW_TYPE, label: "view.accounting" },
];

export async function openFlareView(app: App, type: string): Promise<void> {
  const workspace = app.workspace;
  let leaf = workspace.getLeavesOfType(type)[0];
  if (!leaf) {
    leaf = workspace.getRightLeaf(false) ?? workspace.getLeaf(true);
    await leaf.setViewState({ type, active: true });
  }
  workspace.revealLeaf(leaf);
}

abstract class FlareView extends ItemView {
  private refreshTimer: number | undefined;
  private renderSeq = 0;

  constructor(leaf: WorkspaceLeaf) {
    super(leaf);
  }

  async onOpen(): Promise<void> {
    this.contentEl.addClass("flareins-view");
    this.addAction("refresh-cw", t("view.refresh"), () => void this.refresh());
    const refreshIfFlare = (file: { path: string }) => {
      if (file.path.startsWith(`${FLARE_ROOT}/`)) this.scheduleRefresh();
    };
    this.registerEvent(this.app.vault.on("modify", refreshIfFlare));
    this.registerEvent(this.app.vault.on("create", refreshIfFlare));
    this.registerEvent(this.app.vault.on("delete", refreshIfFlare));
    await this.refresh();
  }

  async onClose(): Promise<void> {
    if (this.refreshTimer !== undefined) window.clearTimeout(this.refreshTimer);
    this.refreshTimer = undefined;
    this.contentEl.empty();
  }

  protected scheduleRefresh(): void {
    if (this.refreshTimer !== undefined) window.clearTimeout(this.refreshTimer);
    this.refreshTimer = window.setTimeout(() => {
      this.refreshTimer = undefined;
      void this.refresh();
    }, 250);
  }

  async refresh(): Promise<void> {
    const seq = ++this.renderSeq;
    try {
      await this.render(seq);
    } catch (error) {
      if (seq !== this.renderSeq) return;
      this.contentEl.empty();
      this.renderTabs(this.getViewType());
      this.empty(t("view.loadFailed"), String((error as Error).message ?? error));
    }
  }

  protected abstract render(seq: number): Promise<void>;

  protected async stillCurrent(seq: number): Promise<boolean> {
    await Promise.resolve();
    return seq === this.renderSeq;
  }

  protected renderTabs(active: string): void {
    const tabs = this.contentEl.createDiv({ cls: "flareins-tabs" });
    for (const item of VIEW_LABELS) {
      const tab = tabs.createEl("button", {
        text: t(item.label),
        cls: `flareins-tab${item.type === active ? " is-active" : ""}`,
      });
      tab.onclick = () => {
        if (item.type !== active) void openFlareView(this.app, item.type);
      };
    }
  }

  protected header(title: string, subtitle: string, actions?: HTMLElement): HTMLElement {
    this.renderTabs(this.getViewType());
    const header = this.contentEl.createDiv({ cls: "flareins-header" });
    const text = header.createDiv({ cls: "flareins-header-text" });
    text.createEl("div", { text: title, cls: "flareins-title" });
    text.createEl("div", { text: subtitle, cls: "flareins-subtitle" });
    if (actions) {
      actions.addClass("flareins-header-actions");
      header.appendChild(actions);
    }
    return header;
  }

  protected empty(title: string, detail?: string): HTMLElement {
    const box = this.contentEl.createDiv({ cls: "flareins-empty" });
    box.createEl("div", { text: title, cls: "flareins-empty-title" });
    if (detail) box.createEl("div", { text: detail, cls: "flareins-empty-detail" });
    return box;
  }

  protected card(parent: HTMLElement): HTMLElement {
    return parent.createDiv({ cls: "flareins-card" });
  }

  protected row(parent: HTMLElement): HTMLElement {
    return parent.createDiv({ cls: "flareins-row" });
  }

  protected action(parent: HTMLElement, label: string, onClick: () => void, danger = false): HTMLButtonElement {
    const button = parent.createEl("button", {
      text: label,
      cls: `flareins-action${danger ? " is-danger" : ""}`,
    });
    button.onclick = onClick;
    return button;
  }

  protected chip(parent: HTMLElement, label: string, active: boolean, onClick: () => void): HTMLButtonElement {
    const button = parent.createEl("button", {
      text: label,
      cls: `flareins-chip${active ? " is-active" : ""}`,
    });
    button.onclick = onClick;
    return button;
  }

  protected searchBar(parent: HTMLElement, placeholder: string, initial: string, onInput: (value: string) => void): HTMLInputElement {
    const input = parent.createEl("input", { type: "text", cls: "flareins-search" });
    input.placeholder = placeholder;
    input.value = initial;
    input.oninput = () => onInput(input.value);
    return input;
  }

  protected stat(parent: HTMLElement, label: string, value: string): void {
    const box = parent.createDiv({ cls: "flareins-stat" });
    box.createEl("div", { text: label, cls: "flareins-stat-label" });
    box.createEl("div", { text: value, cls: "flareins-stat-value" });
  }
}

export class FlareTasksView extends FlareView {
  private query = "";
  private filter: "open" | "all" | "done" = "open";

  getViewType(): string { return TASKS_VIEW_TYPE; }
  getDisplayText(): string { return `FlareIns ${t("view.tasks")}`; }
  getIcon(): string { return "check-square"; }

  protected async render(seq: number): Promise<void> {
    this.contentEl.empty();
    const files = await listOrgFiles(this.app, TASKS_DIR);
    const tasks: TaskItem[] = [];
    for (const file of files) {
      const text = await readText(this.app, file);
      if (text !== null) tasks.push(...parseTasks(file, text));
    }
    if (!(await this.stillCurrent(seq))) return;
    const open = tasks.filter((task) => !task.done);
    const actions = document.createElement("div");
    const add = actions.createEl("button", { text: t("tasks.add"), cls: "flareins-primary" });
    add.onclick = () => new TaskModal(this.app, null, async (draft) => {
      const path = `${TASKS_DIR}/inbox.org`;
      const current = await readText(this.app, path) ?? "";
      const prefix = current.trimEnd().length > 0 ? `${current.trimEnd()}\n\n` : "";
      await writeText(this.app, path, `${prefix}${renderTask(draft, newTaskId())}`);
      await this.refresh();
    }).open();
    this.header(t("tasks.title"), t("tasks.subtitle", { open: open.length, done: tasks.length - open.length }), actions);

    const toolbar = this.contentEl.createDiv({ cls: "flareins-toolbar" });
    this.searchBar(toolbar, t("tasks.search"), this.query, (value) => {
      this.query = value;
      apply();
    });
    const chips = toolbar.createDiv({ cls: "flareins-chips" });
    for (const item of [
      { id: "open" as const, label: t("tasks.open") },
      { id: "all" as const, label: t("tasks.all") },
      { id: "done" as const, label: t("tasks.done") },
    ]) {
      this.chip(chips, item.label, this.filter === item.id, () => {
        this.filter = item.id;
        void this.refresh();
      });
    }

    if (tasks.length === 0) {
      this.empty(t("tasks.emptyTitle"), t("tasks.emptyDetail"));
      return;
    }

    const body = this.contentEl.createDiv({ cls: "flareins-list" });
    const rows: Array<{ row: HTMLElement; task: TaskItem }> = [];
    const groups = new Map<string, TaskItem[]>([
      ["overdue", []], ["today", []], ["upcoming", []], ["unscheduled", []], ["done", []],
    ]);
    const today = localDate();
    for (const task of tasks) {
      const due = task.deadline ?? task.scheduled;
      const key = task.done ? "done" : !due ? "unscheduled" : due < today ? "overdue" : due === today ? "today" : "upcoming";
      groups.get(key)!.push(task);
    }
    for (const [key, label] of [
      ["overdue", t("tasks.overdue")], ["today", t("tasks.today")], ["upcoming", t("tasks.upcoming")],
      ["unscheduled", t("tasks.noDate")], ["done", t("tasks.done")],
    ] as const) {
      const items = groups.get(key) ?? [];
      if (items.length === 0) continue;
      const section = body.createDiv({ cls: "flareins-section" });
      section.createEl("div", { text: `${label} · ${items.length}`, cls: "flareins-section-label" });
      for (const task of items.sort(taskSort)) {
        rows.push({ row: this.taskRow(section, task), task });
      }
    }
    const noMatch = this.empty(t("tasks.noMatch"), t("tasks.noMatchDetail"));
    noMatch.style.display = "none";

    const apply = () => {
      const needle = this.query.trim().toLowerCase();
      let visible = 0;
      for (const { row, task } of rows) {
        const matchesQuery = needle.length === 0 ||
          `${task.title} ${task.tags.join(" ")} ${task.file}`.toLowerCase().includes(needle);
        const matchesFilter = this.filter === "all" || (this.filter === "open" ? !task.done : task.done);
        const show = matchesQuery && matchesFilter;
        row.style.display = show ? "" : "none";
        if (show) visible++;
      }
      noMatch.style.display = visible === 0 ? "" : "none";
    };
    apply();
  }

  private taskRow(parent: HTMLElement, task: TaskItem): HTMLElement {
    const row = this.row(parent);
    const toggle = row.createEl("button", {
      text: task.done ? "✓" : "",
      cls: `flareins-checkbox${task.done ? " is-checked" : ""}`,
    });
    toggle.onclick = async () => {
      const text = await readText(this.app, task.file);
      if (text === null) return;
      await writeText(this.app, task.file, toggleTaskStatus(text, task.line));
      await this.refresh();
    };
    const main = row.createDiv({ cls: "flareins-row-main" });
    const titleLine = main.createDiv({ cls: "flareins-task-title-line" });
    if (task.priority) titleLine.createEl("span", { text: task.priority, cls: "flareins-priority" });
    titleLine.createEl("span", { text: task.title, cls: `flareins-task-title${task.done ? " is-done" : ""}` });
    const meta = [
      task.deadline ? t("tasks.due", { date: task.deadline }) : null,
      task.scheduled ? t("tasks.start", { date: task.scheduled }) : null,
      task.closed ? t("tasks.closed", { date: task.closed }) : null,
      ...task.tags.map((tag) => `#${tag}`),
    ].filter(Boolean).join(" · ");
    if (meta.length > 0) main.createEl("div", { text: meta, cls: "flareins-meta" });
    const actions = row.createDiv({ cls: "flareins-row-actions" });
    this.action(actions, t("common.edit"), () => new TaskModal(this.app, task, async (draft) => {
      const text = await readText(this.app, task.file);
      if (text === null) return;
      await writeText(this.app, task.file, updateTask(text, task.line, draft));
      await this.refresh();
    }).open());
    this.action(actions, t("common.delete"), () => {
      if (!window.confirm(t("tasks.deleteConfirm", { title: task.title }))) return;
      void (async () => {
        const text = await readText(this.app, task.file);
        if (text === null) return;
        await writeText(this.app, task.file, deleteTask(text, task.line));
        await this.refresh();
      })();
    }, true);
    return row;
  }
}

export class FlareCheckinsView extends FlareView {
  getViewType(): string { return CHECKINS_VIEW_TYPE; }
  getDisplayText(): string { return `FlareIns ${t("view.checkins")}`; }
  getIcon(): string { return "calendar-check"; }

  protected async render(seq: number): Promise<void> {
    this.contentEl.empty();
    const actions = document.createElement("div");
    const add = actions.createEl("button", { text: t("checkins.add"), cls: "flareins-primary" });
    add.onclick = () => new CheckinModal(this.app, null, async (title, description) => {
      const path = await this.uniqueFileName(title);
      await writeText(this.app, path, renderCheckin({ title, description, order: 0, archived: false, dates: [] }));
      await this.refresh();
    }).open();
    this.header(t("checkins.title"), t("checkins.subtitle"), actions);

    const files = await listOrgFiles(this.app, CHECKINS_DIR);
    const projects: CheckinProject[] = [];
    for (const file of files) {
      const text = await readText(this.app, file);
      if (text !== null) projects.push(parseCheckin(file, text));
    }
    if (!(await this.stillCurrent(seq))) return;
    if (projects.length === 0) {
      this.empty(t("checkins.emptyTitle"), t("checkins.emptyDetail"));
      return;
    }
    const grid = this.contentEl.createDiv({ cls: "flareins-card-grid" });
    projects.sort((a, b) => Number(a.archived) - Number(b.archived) || a.order - b.order || a.title.localeCompare(b.title));
    for (const project of projects) {
      const card = this.card(grid);
      const top = card.createDiv({ cls: "flareins-card-head" });
      const head = top.createDiv({ cls: "flareins-row-main" });
      head.createEl("div", { text: project.title, cls: `flareins-card-title${project.archived ? " is-muted" : ""}` });
      if (project.description) head.createEl("div", { text: project.description, cls: "flareins-meta" });
      const streak = checkinStreak(project.dates);
      const best = checkinBestStreak(project.dates);
      const stats = card.createDiv({ cls: "flareins-stats" });
      this.stat(stats, t("checkins.total"), String(project.total));
      this.stat(stats, t("checkins.currentStreak"), `${streak}d`);
      this.stat(stats, t("checkins.best"), `${best}d`);
      this.stat(stats, t("checkins.today"), String(project.today));
      this.heatmap(card, project.dates);
      const footer = card.createDiv({ cls: "flareins-card-foot" });
      const checkin = footer.createEl("button", { text: t("checkins.checkinToday"), cls: "flareins-primary" });
      checkin.onclick = async () => {
        const text = await readText(this.app, project.file);
        if (text === null) return;
        await writeText(this.app, project.file, withCheckinToday(text));
        await this.refresh();
      };
      const menu = footer.createDiv({ cls: "flareins-row-actions" });
      this.action(menu, t("common.edit"), () => new CheckinModal(this.app, project, async (title, description) => {
        const text = await readText(this.app, project.file);
        if (text === null) return;
        const current = parseCheckin(project.file, text);
        await writeText(this.app, project.file, renderCheckin({
          title, description, order: current.order, archived: current.archived, dates: current.dates,
        }));
        await this.refresh();
      }).open());
      this.action(menu, t("common.delete"), () => {
        if (!window.confirm(t("checkins.deleteConfirm", { title: project.title }))) return;
        void (async () => {
          try { await this.app.vault.adapter.remove(project.file); } catch {}
          await this.refresh();
        })();
      }, true);
    }
  }

  private heatmap(parent: HTMLElement, dates: string[]): void {
    const set = new Set(dates);
    const today = localDate();
    const cells = 84;
    const grid = parent.createDiv({ cls: "flareins-heatmap" });
    for (let offset = cells - 1; offset >= 0; offset--) {
      const day = shiftDate(today, -offset);
      const count = set.has(day) ? 1 : 0;
      const cell = grid.createDiv({ cls: `flareins-heat${count > 0 ? " is-on" : ""}` });
      cell.setAttribute("aria-label", `${day}: ${count}`);
      cell.title = day;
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

export class FlareAccountView extends FlareView {
  private query = "";
  private month = localDate().slice(0, 7);

  getViewType(): string { return ACCOUNT_VIEW_TYPE; }
  getDisplayText(): string { return `FlareIns ${t("view.accounting")}`; }
  getIcon(): string { return "wallet"; }

  protected async render(seq: number): Promise<void> {
    this.contentEl.empty();
    const text = await readText(this.app, ACCOUNT_FILE) ?? "";
    const records = parseAccount(text);
    if (!(await this.stillCurrent(seq))) return;
    const monthRecords = records.filter((record) => record.date.startsWith(`${this.month}-`));
    const monthTotal = monthRecords.reduce((sum, record) => sum + record.amountCents, 0);
    const allTotal = records.reduce((sum, record) => sum + record.amountCents, 0);
    const actions = document.createElement("div");
    const add = actions.createEl("button", { text: t("account.add"), cls: "flareins-primary" });
    add.onclick = () => new AccountModal(this.app, null, async (input) => {
      const currentText = await readText(this.app, ACCOUNT_FILE) ?? "";
      const current = parseAccount(currentText);
      await writeText(this.app, ACCOUNT_FILE, renderAccount([
        ...current,
        { id: newAccountId(current), date: input.date, amountCents: Math.round(input.amount * 100), category: normalizeCategory(input.category), note: input.note },
      ]));
      await this.refresh();
    }).open();
    this.header(t("account.title"), t("account.subtitle", { month: this.month }), actions);

    const monthBar = this.contentEl.createDiv({ cls: "flareins-monthbar" });
    const previous = monthBar.createEl("button", { text: "‹", cls: "flareins-icon-button" });
    previous.onclick = () => { this.month = shiftMonth(this.month, -1); void this.refresh(); };
    monthBar.createEl("div", { text: this.month, cls: "flareins-month" });
    const next = monthBar.createEl("button", { text: "›", cls: "flareins-icon-button" });
    next.onclick = () => { this.month = shiftMonth(this.month, 1); void this.refresh(); };

    const stats = this.contentEl.createDiv({ cls: "flareins-stats" });
    this.stat(stats, t("account.thisMonth"), formatAmount(monthTotal));
    this.stat(stats, t("account.allTime"), formatAmount(allTotal));
    this.stat(stats, t("account.records"), String(monthRecords.length));

    if (records.length === 0) {
      this.empty(t("account.emptyTitle"), t("account.emptyDetail"));
      return;
    }

    const chartGrid = this.contentEl.createDiv({ cls: "flareins-card-grid" });
    this.categoryChart(chartGrid, monthRecords);
    this.trendChart(chartGrid, records);
    this.recordList(monthRecords);
  }

  private categoryChart(parent: HTMLElement, records: AccountRecord[]): void {
    const card = this.card(parent);
    card.createEl("div", { text: t("account.categories"), cls: "flareins-card-title" });
    const totals = new Map<string, number>();
    for (const record of records) totals.set(record.category, (totals.get(record.category) ?? 0) + record.amountCents);
    const rows = [...totals.entries()].sort((a, b) => b[1] - a[1]).slice(0, 8);
    const max = Math.max(1, ...rows.map(([, value]) => value));
    if (rows.length === 0) {
      card.createEl("div", { text: t("account.noRecordsMonth"), cls: "flareins-meta" });
      return;
    }
    for (const [category, value] of rows) {
      const line = card.createDiv({ cls: "flareins-bar-row" });
      line.createEl("span", { text: category, cls: "flareins-bar-label" });
      const track = line.createDiv({ cls: "flareins-bar-track" });
      const fill = track.createDiv({ cls: "flareins-bar-fill" });
      fill.style.width = `${Math.max(4, (value / max) * 100)}%`;
      line.createEl("span", { text: formatAmount(value), cls: "flareins-bar-value" });
    }
  }

  private trendChart(parent: HTMLElement, records: AccountRecord[]): void {
    const card = this.card(parent);
    card.createEl("div", { text: t("account.lastSixMonths"), cls: "flareins-card-title" });
    const months = Array.from({ length: 6 }, (_, index) => shiftMonth(this.month, index - 5));
    const totals = months.map((month) =>
      records.filter((record) => record.date.startsWith(`${month}-`)).reduce((sum, record) => sum + record.amountCents, 0));
    const max = Math.max(1, ...totals);
    const chart = card.createDiv({ cls: "flareins-trend" });
    months.forEach((month, index) => {
      const col = chart.createDiv({ cls: "flareins-trend-col" });
      const barWrap = col.createDiv({ cls: "flareins-trend-bar-wrap" });
      const bar = barWrap.createDiv({ cls: `flareins-trend-bar${month === this.month ? " is-active" : ""}` });
      bar.style.height = `${Math.max(3, (totals[index] / max) * 100)}%`;
      bar.title = `${month}: ${formatAmount(totals[index])}`;
      col.createEl("span", { text: month.slice(5), cls: "flareins-trend-label" });
    });
  }

  private recordList(records: AccountRecord[]): void {
    const toolbar = this.contentEl.createDiv({ cls: "flareins-toolbar" });
    this.searchBar(toolbar, t("account.search"), this.query, (value) => {
      this.query = value;
      apply();
    });
    const label = this.contentEl.createEl("div", { text: t("account.records"), cls: "flareins-section-label" });
    label.style.padding = "10px 16px 4px";
    const list = this.contentEl.createDiv({ cls: "flareins-list" });
    const rows: Array<{ row: HTMLElement; record: AccountRecord }> = [];
    const sorted = [...records].sort((a, b) => b.date.localeCompare(a.date) || b.id.localeCompare(a.id));
    for (const record of sorted) rows.push({ row: this.accountRow(list, record), record });
    const noMatch = this.empty(t("account.noMatch"), t("account.noMatchDetail"));
    noMatch.style.display = "none";
    const apply = () => {
      const needle = this.query.trim().toLowerCase();
      let visible = 0;
      for (const { row, record } of rows) {
        const text = `${record.category} ${record.note} ${record.date} ${formatAmount(record.amountCents)}`.toLowerCase();
        const show = needle.length === 0 || text.includes(needle);
        row.style.display = show ? "" : "none";
        if (show) visible++;
      }
      noMatch.style.display = visible === 0 ? "" : "none";
    };
    apply();
  }

  private accountRow(parent: HTMLElement, record: AccountRecord): HTMLElement {
    const row = this.row(parent);
    const main = row.createDiv({ cls: "flareins-row-main" });
    main.createEl("div", { text: record.category, cls: "flareins-task-title" });
    const detail = [record.date, record.note].filter(Boolean).join(" · ");
    if (detail) main.createEl("div", { text: detail, cls: "flareins-meta" });
    const amount = row.createEl("div", { text: formatAmount(record.amountCents), cls: "flareins-amount" });
    amount.title = t("account.amount");
    const actions = row.createDiv({ cls: "flareins-row-actions" });
    this.action(actions, t("common.edit"), () => new AccountModal(this.app, record, async (input) => {
      const currentText = await readText(this.app, ACCOUNT_FILE) ?? "";
      const current = parseAccount(currentText);
      await writeText(this.app, ACCOUNT_FILE, renderAccount(current.map((item) => item.id === record.id
        ? { ...item, date: input.date, amountCents: Math.round(input.amount * 100), category: normalizeCategory(input.category), note: input.note }
        : item)));
      await this.refresh();
    }).open());
    this.action(actions, t("common.delete"), () => {
      if (!window.confirm(t("account.deleteConfirm", { amount: formatAmount(record.amountCents), category: record.category }))) return;
      void (async () => {
        const currentText = await readText(this.app, ACCOUNT_FILE) ?? "";
        const current = parseAccount(currentText);
        await writeText(this.app, ACCOUNT_FILE, renderAccount(current.filter((item) => item.id !== record.id)));
        await this.refresh();
      })();
    }, true);
    return row;
  }
}

class TaskModal extends Modal {
  constructor(
    app: App,
    private readonly existing: TaskItem | null,
    private readonly submit: (draft: TaskDraft) => Promise<void>,
  ) {
    super(app);
  }

  onOpen(): void {
    this.titleEl.setText(this.existing ? t("task.editTitle") : t("task.newTitle"));
    let title = this.existing?.title ?? "";
    let priority = this.existing?.priority ?? "";
    let scheduled = this.existing?.scheduled ?? "";
    let deadline = this.existing?.deadline ?? "";
    let tags = (this.existing?.tags ?? []).join(", ");
    new Setting(this.contentEl).setName(t("task.title")).addText((text) => text.setValue(title).onChange((value) => { title = value; }));
    new Setting(this.contentEl).setName(t("task.priority")).addText((text) => text.setPlaceholder(t("task.priorityPlaceholder")).setValue(priority).onChange((value) => { priority = value; }));
    new Setting(this.contentEl).setName(t("task.scheduled")).addText((text) => text.setPlaceholder(t("task.datePlaceholder")).setValue(scheduled).onChange((value) => { scheduled = value.trim(); }));
    new Setting(this.contentEl).setName(t("task.deadline")).addText((text) => text.setPlaceholder(t("task.datePlaceholder")).setValue(deadline).onChange((value) => { deadline = value.trim(); }));
    new Setting(this.contentEl).setName(t("task.tags")).addText((text) => text.setPlaceholder(t("task.tagsPlaceholder")).setValue(tags).onChange((value) => { tags = value; }));
    new Setting(this.contentEl).addButton((button) => button.setButtonText(t("common.save")).setCta().onClick(async () => {
      if (!title.trim()) { new Notice(t("task.titleRequired")); return; }
      await this.submit({
        title: title.trim(),
        priority: priority.trim().slice(0, 1).toUpperCase() || undefined,
        scheduled: validDate(scheduled),
        deadline: validDate(deadline),
        tags: tags.split(",").map((tag) => tag.trim().replace(/^#/, "")).filter(Boolean),
      });
      this.close();
    }));
  }

  onClose(): void { this.contentEl.empty(); }
}

class CheckinModal extends Modal {
  constructor(
    app: App,
    private readonly existing: CheckinProject | null,
    private readonly submit: (title: string, description: string) => Promise<void>,
  ) {
    super(app);
  }

  onOpen(): void {
    this.titleEl.setText(this.existing ? t("checkin.editTitle") : t("checkin.newTitle"));
    let title = this.existing?.title ?? "";
    let description = this.existing?.description ?? "";
    new Setting(this.contentEl).setName(t("checkin.title")).addText((text) => text.setValue(title).onChange((value) => { title = value; }));
    new Setting(this.contentEl).setName(t("checkin.description")).addText((text) => text.setValue(description).onChange((value) => { description = value; }));
    new Setting(this.contentEl).addButton((button) => button.setButtonText(t("common.save")).setCta().onClick(async () => {
      if (!title.trim()) { new Notice(t("checkin.titleRequired")); return; }
      await this.submit(title.trim(), description.trim());
      this.close();
    }));
  }

  onClose(): void { this.contentEl.empty(); }
}

class AccountModal extends Modal {
  constructor(
    app: App,
    private readonly existing: AccountRecord | null,
    private readonly submit: (input: { date: string; amount: number; category: string; note: string }) => Promise<void>,
  ) {
    super(app);
  }

  onOpen(): void {
    this.titleEl.setText(this.existing ? t("account.editTitle") : t("account.newTitle"));
    let date = this.existing?.date ?? localDate();
    let amount = this.existing ? formatAmount(this.existing.amountCents) : "";
    let category = this.existing?.category ?? "";
    let note = this.existing?.note ?? "";
    new Setting(this.contentEl).setName(t("account.date")).addText((text) => text.setPlaceholder(t("task.datePlaceholder")).setValue(date).onChange((value) => { date = value.trim(); }));
    new Setting(this.contentEl).setName(t("account.amountLabel")).addText((text) => text.setPlaceholder("12.50").setValue(amount).onChange((value) => { amount = value; }));
    new Setting(this.contentEl).setName(t("account.category")).addText((text) => text.setPlaceholder("food").setValue(category).onChange((value) => { category = value; }));
    new Setting(this.contentEl).setName(t("account.note")).addText((text) => text.setValue(note).onChange((value) => { note = value; }));
    new Setting(this.contentEl).addButton((button) => button.setButtonText(t("common.save")).setCta().onClick(async () => {
      const value = Number(amount);
      if (!Number.isFinite(value) || value <= 0) { new Notice(t("account.amountRequired")); return; }
      if (!validDate(date)) { new Notice(t("account.dateRequired")); return; }
      await this.submit({ date: date.trim(), amount: value, category: normalizeCategory(category), note: note.trim().slice(0, 200) });
      this.close();
    }));
  }

  onClose(): void { this.contentEl.empty(); }
}

function validDate(value: string): string | undefined {
  return /^\d{4}-\d{2}-\d{2}$/.test(value.trim()) ? value.trim() : undefined;
}

function taskSort(a: TaskItem, b: TaskItem): number {
  const left = a.deadline ?? a.scheduled ?? "9999-99-99";
  const right = b.deadline ?? b.scheduled ?? "9999-99-99";
  return left.localeCompare(right) || a.title.localeCompare(b.title);
}
