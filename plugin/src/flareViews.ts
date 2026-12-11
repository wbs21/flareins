import { ItemView, Modal, Notice, Setting, type App, type WorkspaceLeaf } from "obsidian";
import {
  ACCOUNT_DIR,
  ACCOUNT_FILE,
  CHECKINS_DIR,
  FLARE_ROOT,
  TASKS_DIR,
  formatAmount,
  listOrgFiles,
  localDate,
  newAccountId,
  normalizeCategory,
  deleteTask,
  parseAccount,
  parseCheckin,
  parseTasks,
  readText,
  renderAccount,
  renderCheckin,
  sanitizeFileName,
  toggleTaskStatus,
  updateTaskTitle,
  withCheckinToday,
  writeText,
  type CheckinProject,
} from "./flareData.js";

export const TASKS_VIEW_TYPE = "flareins-tasks-view";
export const CHECKINS_VIEW_TYPE = "flareins-checkins-view";
export const ACCOUNT_VIEW_TYPE = "flareins-account-view";

const MUTED = "var(--text-muted)";
const NORMAL = "var(--text-normal)";
const ACCENT = "var(--interactive-accent)";
const BORDER = "var(--background-modifier-border)";

abstract class FlareView extends ItemView {
  private refreshTimer: number | undefined;
  private renderSeq = 0;

  constructor(leaf: WorkspaceLeaf) {
    super(leaf);
  }

  async onOpen(): Promise<void> {
    this.contentEl.addClass("flareins-view");
    this.addAction("refresh-cw", "Refresh", () => void this.refresh());
    this.registerEvent(this.app.vault.on("modify", (file) => {
      if (file.path.startsWith(`${FLARE_ROOT}/`)) this.scheduleRefresh();
    }));
    this.registerEvent(this.app.vault.on("create", (file) => {
      if (file.path.startsWith(`${FLARE_ROOT}/`)) this.scheduleRefresh();
    }));
    this.registerEvent(this.app.vault.on("delete", (file) => {
      if (file.path.startsWith(`${FLARE_ROOT}/`)) this.scheduleRefresh();
    }));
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
      this.contentEl.createEl("p", { text: `Could not load Flare data: ${String(error)}` });
    }
  }

  protected abstract render(seq: number): Promise<void>;

  protected async stillCurrent(seq: number): Promise<boolean> {
    await Promise.resolve();
    return seq === this.renderSeq;
  }

  protected header(title: string, subtitle: string): HTMLElement {
    const header = this.contentEl.createDiv();
    header.style.padding = "14px 16px 8px";
    header.createEl("div", { text: title }).style.cssText =
      `font-size:18px;font-weight:600;color:${NORMAL};`;
    header.createEl("div", { text: subtitle }).style.cssText =
      `font-size:12px;color:${MUTED};margin-top:2px;`;
    return header;
  }

  protected empty(text: string, detail?: string): HTMLElement {
    const box = this.contentEl.createDiv();
    box.style.cssText = `padding:24px 18px;color:${MUTED};font-size:13px;text-align:center;`;
    box.createEl("div", { text }).style.cssText = "font-size:13px;";
    if (detail) {
      box.createEl("div", { text: detail }).style.cssText =
        "font-size:11px;margin-top:4px;color:var(--text-faint);";
    }
    return box;
  }

  protected row(parent: HTMLElement): HTMLElement {
    const row = parent.createDiv();
    row.style.cssText =
      `padding:10px 16px;border-top:1px solid ${BORDER};display:flex;gap:10px;align-items:flex-start;`;
    return row;
  }

  protected action(
    parent: HTMLElement,
    label: string,
    onClick: () => void,
    danger = false,
  ): HTMLButtonElement {
    const button = parent.createEl("button", { text: label });
    button.style.cssText =
      `font-size:11px;background:none;border:none;box-shadow:none;padding:2px 4px;cursor:pointer;color:${danger ? "var(--text-error)" : ACCENT};`;
    button.onclick = onClick;
    return button;
  }

  protected chip(
    parent: HTMLElement,
    label: string,
    active: boolean,
    onClick: () => void,
  ): HTMLButtonElement {
    const button = parent.createEl("button", { text: label });
    button.style.cssText =
      `font-size:11px;padding:3px 9px;border-radius:999px;cursor:pointer;` +
      `border:1px solid ${active ? ACCENT : BORDER};` +
      `background:${active ? "var(--interactive-accent-hover)" : "transparent"};` +
      `color:${active ? "var(--text-on-accent)" : MUTED};`;
    button.onclick = onClick;
    return button;
  }

  protected searchBar(parent: HTMLElement, placeholder: string, initial: string, onInput: (value: string) => void): HTMLInputElement {
    const input = parent.createEl("input", { type: "text" });
    input.placeholder = placeholder;
    input.value = initial;
    input.style.cssText =
      `flex:1;min-width:80px;font-size:12px;padding:4px 8px;border-radius:6px;` +
      `border:1px solid ${BORDER};background:var(--background-primary);color:${NORMAL};`;
    input.oninput = () => onInput(input.value);
    return input;
  }
}

export class FlareTasksView extends FlareView {
  private query = "";
  private filter: "open" | "all" | "done" = "open";

  getViewType(): string { return TASKS_VIEW_TYPE; }
  getDisplayText(): string { return "FlareIns Tasks"; }
  getIcon(): string { return "check-square"; }

  protected async render(seq: number): Promise<void> {
    this.contentEl.empty();
    const files = await listOrgFiles(this.app, TASKS_DIR);
    const tasks = [];
    for (const file of files) {
      const text = await readText(this.app, file);
      if (text !== null) tasks.push(...parseTasks(file, text));
    }
    if (!(await this.stillCurrent(seq))) return;
    const open = tasks.filter((task) => !task.done);
    this.header("FlareIns Tasks", `${open.length} open · ${tasks.length - open.length} done`);

    const toolbar = this.contentEl.createDiv();
    toolbar.style.cssText = "display:flex;gap:6px;align-items:center;padding:0 16px 10px;flex-wrap:wrap;";
    this.searchBar(toolbar, "Search tasks", this.query, (value) => {
      this.query = value;
      apply();
    });
    const chips = toolbar.createDiv();
    chips.style.cssText = "display:flex;gap:4px;";
    const filters: Array<{ id: "open" | "all" | "done"; label: string }> = [
      { id: "open", label: "Open" },
      { id: "all", label: "All" },
      { id: "done", label: "Done" },
    ];
    for (const item of filters) {
      this.chip(chips, item.label, this.filter === item.id, () => {
        this.filter = item.id;
        void this.refresh();
      });
    }

    if (tasks.length === 0) {
      this.empty(
        "No tasks yet",
        "Add TODO headings in FlareIns/tasks/*.org, or let the phone create one.",
      );
      return;
    }

    const body = this.contentEl.createDiv();
    body.style.paddingBottom = "18px";
    const rows: Array<{ row: HTMLElement; task: ReturnType<typeof parseTasks>[number] }> = [];
    const sorted = [...tasks].sort((a, b) => Number(a.done) - Number(b.done) || taskSort(a, b));
    for (const task of sorted) rows.push({ row: this.taskRow(body, task), task });
    const noMatch = this.empty("No tasks match", "Try another search or filter.");
    noMatch.style.display = "none";

    const apply = () => {
      const needle = this.query.trim().toLowerCase();
      let visible = 0;
      for (const { row, task } of rows) {
        const matchesQuery = needle.length === 0 ||
          `${task.title} ${task.tags.join(" ")} ${task.file}`.toLowerCase().includes(needle);
        const matchesFilter = this.filter === "all" ||
          (this.filter === "open" ? !task.done : task.done);
        const show = matchesQuery && matchesFilter;
        row.style.display = show ? "flex" : "none";
        if (show) visible++;
      }
      noMatch.style.display = visible === 0 ? "block" : "none";
    };
    apply();
  }

  private taskRow(parent: HTMLElement, task: ReturnType<typeof parseTasks>[number]): HTMLElement {
    const row = this.row(parent);
    const toggle = row.createEl("button", { text: task.done ? "☑" : "☐" });
    toggle.style.cssText =
      `background:none;border:none;box-shadow:none;padding:0;font-size:16px;color:${task.done ? MUTED : ACCENT};cursor:pointer;`;
    toggle.onclick = async () => {
      const text = await readText(this.app, task.file);
      if (text === null) return;
      await writeText(this.app, task.file, toggleTaskStatus(text, task.line));
      await this.refresh();
    };
    const main = row.createDiv();
    main.style.flex = "1";
    const title = main.createDiv({ text: task.title });
    title.style.cssText =
      `color:${task.done ? MUTED : NORMAL};font-size:14px;${task.done ? "text-decoration:line-through;" : ""}`;
    const meta = [
      task.deadline ? `DEADLINE ${task.deadline}` : null,
      task.scheduled ? `SCHEDULED ${task.scheduled}` : null,
      task.closed ? `CLOSED ${task.closed}` : null,
      task.tags.length > 0 ? task.tags.map((tag) => `:${tag}:`).join(" ") : null,
      task.file.split("/").pop()?.replace(/\.org$/i, ""),
    ].filter(Boolean).join(" · ");
    if (meta.length > 0) {
      main.createEl("div", { text: meta }).style.cssText = `font-size:11px;color:${MUTED};margin-top:2px;`;
    }
    const actions = row.createDiv();
    actions.style.cssText = "display:flex;flex-direction:column;align-items:flex-end;gap:1px;";
    this.action(actions, "Edit", () => new TaskEditModal(this.app, task.title, async (title) => {
      const text = await readText(this.app, task.file);
      if (text === null) return;
      await writeText(this.app, task.file, updateTaskTitle(text, task.line, title));
      await this.refresh();
    }).open());
    this.action(actions, "Delete", () => {
      if (!window.confirm(`Delete “${task.title}”?`)) return;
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
  getDisplayText(): string { return "FlareIns Check-ins"; }
  getIcon(): string { return "calendar-check"; }

  protected async render(seq: number): Promise<void> {
    this.contentEl.empty();
    this.header("FlareIns Check-ins", "Track repeated habits and projects");
    const add = this.contentEl.createDiv();
    add.style.padding = "0 16px 12px";
    const addButton = add.createEl("button", { text: "+ New project" });
    addButton.style.cssText = `font-size:12px;color:${ACCENT};background:none;border:1px solid ${BORDER};border-radius:6px;padding:5px 10px;cursor:pointer;`;
    addButton.onclick = () => new NewCheckinModal(this.app, async (title, description) => {
      const fileName = await this.uniqueFileName(title);
      await writeText(this.app, fileName, renderCheckin({
        title,
        description,
        order: 0,
        archived: false,
        dates: [],
      }));
      await this.refresh();
    }).open();

    const files = await listOrgFiles(this.app, CHECKINS_DIR);
    const projects: CheckinProject[] = [];
    for (const file of files) {
      const text = await readText(this.app, file);
      if (text !== null) projects.push(parseCheckin(file, text));
    }
    if (!(await this.stillCurrent(seq))) return;
    if (projects.length === 0) {
      this.empty("No check-in projects yet.");
      return;
    }
    projects.sort((a, b) => Number(a.archived) - Number(b.archived) || a.order - b.order || a.title.localeCompare(b.title));
    for (const project of projects) {
      const row = this.row(this.contentEl);
      const main = row.createDiv();
      main.style.flex = "1";
      const title = main.createDiv({ text: project.title });
      title.style.cssText = `font-size:14px;font-weight:500;color:${project.archived ? MUTED : NORMAL};`;
      const meta = main.createDiv({
        text: `${project.total} check-ins · today ${project.today}${project.archived ? " · archived" : ""}`,
      });
      meta.style.cssText = `font-size:11px;color:${MUTED};margin-top:2px;`;
      if (project.description.length > 0) {
        main.createEl("div", { text: project.description }).style.cssText = `font-size:12px;color:${MUTED};margin-top:3px;`;
      }
      const button = row.createEl("button", { text: "Check in" });
      button.style.cssText = `font-size:12px;color:${ACCENT};background:none;border:1px solid ${BORDER};border-radius:6px;padding:5px 10px;cursor:pointer;`;
      button.onclick = async () => {
        const text = await readText(this.app, project.file);
        if (text === null) return;
        await writeText(this.app, project.file, withCheckinToday(text));
        await this.refresh();
      };
      const actions = row.createDiv();
      actions.style.cssText = "display:flex;flex-direction:column;align-items:flex-end;gap:1px;";
      this.action(actions, "Edit", () => new CheckinEditModal(
        this.app,
        project.title,
        project.description,
        async (title, description) => {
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
          await this.refresh();
        },
      ).open());
      this.action(actions, "Delete", () => {
        if (!window.confirm(`Delete check-in project “${project.title}”?`)) return;
        void (async () => {
          try {
            await this.app.vault.adapter.remove(project.file);
          } catch {
            // A missing file is already the desired state.
          }
          await this.refresh();
        })();
      }, true);
    }
  }

  private async uniqueFileName(title: string): Promise<string> {
    const base = sanitizeFileName(title);
    const existing = new Set((await listOrgFiles(this.app, CHECKINS_DIR)).map((path) => path.toLowerCase()));
    let candidate = `${CHECKINS_DIR}/${base}.org`;
    let suffix = 2;
    while (existing.has(candidate.toLowerCase())) {
      candidate = `${CHECKINS_DIR}/${base}-${suffix++}.org`;
    }
    return candidate;
  }
}

export class FlareAccountView extends FlareView {
  private query = "";
  private range: "month" | "all" = "month";

  getViewType(): string { return ACCOUNT_VIEW_TYPE; }
  getDisplayText(): string { return "FlareIns Accounting"; }
  getIcon(): string { return "wallet"; }

  protected async render(seq: number): Promise<void> {
    this.contentEl.empty();
    const text = await readText(this.app, ACCOUNT_FILE) ?? "";
    const records = parseAccount(text);
    if (!(await this.stillCurrent(seq))) return;
    const month = localDate().slice(0, 7);
    const monthRecords = records.filter((record) => record.date.startsWith(`${month}-`));
    const monthTotal = monthRecords.reduce((sum, record) => sum + record.amountCents, 0);
    const allTotal = records.reduce((sum, record) => sum + record.amountCents, 0);

    this.header("FlareIns Accounting", "Local book, never uploaded anywhere else");
    const summary = this.contentEl.createDiv();
    summary.style.cssText = `display:flex;gap:10px;padding:0 16px 14px;`;
    this.stat(summary, "This month", formatAmount(monthTotal));
    this.stat(summary, "All time", formatAmount(allTotal));
    this.stat(summary, "Records", String(records.length));

    const add = this.contentEl.createDiv();
    add.style.cssText = "padding:0 16px 10px;display:flex;gap:8px;align-items:center;flex-wrap:wrap;";
    const addButton = add.createEl("button", { text: "+ Add record" });
    addButton.style.cssText = `font-size:12px;color:${ACCENT};background:none;border:1px solid ${BORDER};border-radius:6px;padding:5px 10px;cursor:pointer;`;
    addButton.onclick = () => new NewAccountModal(this.app, async (input) => {
      const currentText = await readText(this.app, ACCOUNT_FILE) ?? "";
      const current = parseAccount(currentText);
      const updated = [
        ...current,
        {
          id: newAccountId(current),
          date: input.date,
          amountCents: Math.round(input.amount * 100),
          category: normalizeCategory(input.category),
          note: input.note,
        },
      ];
      await writeText(this.app, ACCOUNT_FILE, renderAccount(updated));
      await this.refresh();
    }).open();
    const chips = add.createDiv();
    chips.style.cssText = "display:flex;gap:4px;margin-left:auto;";
    for (const item of [
      { id: "month" as const, label: "This month" },
      { id: "all" as const, label: "All" },
    ]) {
      this.chip(chips, item.label, this.range === item.id, () => {
        this.range = item.id;
        void this.refresh();
      });
    }

    if (records.length === 0) {
      this.empty(
        "No expenses yet",
        "Add a record here, or keep using the phone; both stay in the same book.",
      );
      return;
    }

    const toolbar = this.contentEl.createDiv();
    toolbar.style.cssText = "display:flex;padding:0 16px 6px;";
    this.searchBar(toolbar, "Search category, note or date", this.query, (value) => {
      this.query = value;
    });

    const label = this.contentEl.createDiv();
    label.style.cssText = `padding:4px 16px 4px;color:${MUTED};font-size:11px;text-transform:uppercase;letter-spacing:.08em;`;
    label.setText("Records");
    const rows: Array<{ row: HTMLElement; record: ReturnType<typeof parseAccount>[number] }> = [];
    const sorted = [...records]
      .sort((a, b) => b.date.localeCompare(a.date) || b.id.localeCompare(a.id))
      .slice(0, 300);
    for (const record of sorted) {
      rows.push({ row: this.accountRow(record), record });
    }
    const noMatch = this.empty("No records match", "Try another search or range.");
    noMatch.style.display = "none";

    const apply = () => {
      const needle = this.query.trim().toLowerCase();
      let visible = 0;
      for (const { row, record } of rows) {
        const matchesQuery = needle.length === 0 ||
          `${record.category} ${record.note} ${record.date} ${formatAmount(record.amountCents)}`
            .toLowerCase().includes(needle);
        const matchesRange = this.range === "all" || record.date.startsWith(`${month}-`);
        const show = matchesQuery && matchesRange;
        row.style.display = show ? "flex" : "none";
        if (show) visible++;
      }
      noMatch.style.display = visible === 0 ? "block" : "none";
    };
    toolbar.querySelector("input")?.addEventListener("input", apply);
    apply();
  }

  private accountRow(record: ReturnType<typeof parseAccount>[number]): HTMLElement {
    const row = this.row(this.contentEl);
    const main = row.createDiv();
    main.style.flex = "1";
    main.createDiv({ text: record.category }).style.cssText = `font-size:13px;color:${NORMAL};`;
    const detail = [record.date, record.note].filter(Boolean).join(" · ");
    if (detail.length > 0) {
      main.createEl("div", { text: detail }).style.cssText = `font-size:11px;color:${MUTED};margin-top:2px;`;
    }
    const amount = row.createDiv({ text: formatAmount(record.amountCents) });
    amount.style.cssText = `font-size:13px;color:${NORMAL};font-variant-numeric:tabular-nums;`;
    const actions = row.createDiv();
    actions.style.cssText = "display:flex;flex-direction:column;align-items:flex-end;gap:1px;margin-left:4px;";
    this.action(actions, "Edit", () => new NewAccountModal(this.app, async (input) => {
      const currentText = await readText(this.app, ACCOUNT_FILE) ?? "";
      const current = parseAccount(currentText);
      await writeText(this.app, ACCOUNT_FILE, renderAccount(current.map((item) =>
        item.id === record.id
          ? {
              ...item,
              date: input.date,
              amountCents: Math.round(input.amount * 100),
              category: normalizeCategory(input.category),
              note: input.note,
            }
          : item)));
      await this.refresh();
    }, {
      date: record.date,
      amountCents: record.amountCents,
      category: record.category,
      note: record.note,
    }).open());
    this.action(actions, "Delete", () => {
      if (!window.confirm(`Delete ${formatAmount(record.amountCents)} · ${record.category}?`)) return;
      void (async () => {
        const currentText = await readText(this.app, ACCOUNT_FILE) ?? "";
        const current = parseAccount(currentText);
        await writeText(this.app, ACCOUNT_FILE, renderAccount(current.filter((item) => item.id !== record.id)));
        await this.refresh();
      })();
    }, true);
    return row;
  }

  private stat(parent: HTMLElement, label: string, value: string): void {
    const box = parent.createDiv();
    box.style.cssText = `flex:1;border:1px solid ${BORDER};border-radius:8px;padding:8px 10px;`;
    box.createEl("div", { text: label }).style.cssText = `font-size:10px;color:${MUTED};text-transform:uppercase;letter-spacing:.06em;`;
    box.createEl("div", { text: value }).style.cssText = `font-size:16px;color:${NORMAL};margin-top:3px;font-variant-numeric:tabular-nums;`;
  }
}

class TaskEditModal extends Modal {
  constructor(
    app: App,
    private readonly initialTitle: string,
    private readonly submit: (title: string) => Promise<void>,
  ) {
    super(app);
  }

  onOpen(): void {
    this.titleEl.setText("Edit task");
    let title = this.initialTitle;
    new Setting(this.contentEl)
      .setName("Title")
      .addText((text) => text.setValue(title).onChange((value) => { title = value; }));
    new Setting(this.contentEl).addButton((button) =>
      button.setButtonText("Save").setCta().onClick(async () => {
        if (title.trim().length === 0) {
          new Notice("Enter a task title");
          return;
        }
        await this.submit(title.trim());
        this.close();
      })
    );
  }

  onClose(): void {
    this.contentEl.empty();
  }
}

class CheckinEditModal extends Modal {
  constructor(
    app: App,
    private readonly initialTitle: string,
    private readonly initialDescription: string,
    private readonly submit: (title: string, description: string) => Promise<void>,
  ) {
    super(app);
  }

  onOpen(): void {
    this.titleEl.setText("Edit check-in project");
    let title = this.initialTitle;
    let description = this.initialDescription;
    new Setting(this.contentEl)
      .setName("Title")
      .addText((text) => text.setValue(title).onChange((value) => { title = value; }));
    new Setting(this.contentEl)
      .setName("Description")
      .addText((text) => text.setValue(description).onChange((value) => { description = value; }));
    new Setting(this.contentEl).addButton((button) =>
      button.setButtonText("Save").setCta().onClick(async () => {
        if (title.trim().length === 0) {
          new Notice("Give the project a title");
          return;
        }
        await this.submit(title.trim(), description.trim());
        this.close();
      })
    );
  }

  onClose(): void {
    this.contentEl.empty();
  }
}

class NewCheckinModal extends Modal {
  constructor(
    app: App,
    private readonly submit: (title: string, description: string) => Promise<void>,
  ) {
    super(app);
  }

  onOpen(): void {
    this.titleEl.setText("New check-in project");
    let title = "";
    let description = "";
    new Setting(this.contentEl)
      .setName("Title")
      .addText((text) => text.onChange((value) => { title = value; }));
    new Setting(this.contentEl)
      .setName("Description")
      .addText((text) => text.onChange((value) => { description = value; }));
    new Setting(this.contentEl).addButton((button) =>
      button.setButtonText("Create").setCta().onClick(async () => {
        if (title.trim().length === 0) {
          new Notice("Give the project a title");
          return;
        }
        await this.submit(title.trim(), description.trim());
        this.close();
      })
    );
  }

  onClose(): void {
    this.contentEl.empty();
  }
}

class NewAccountModal extends Modal {
  constructor(
    app: App,
    private readonly submit: (input: {
      date: string;
      amount: number;
      category: string;
      note: string;
    }) => Promise<void>,
    private readonly initial?: {
      date: string;
      amountCents: number;
      category: string;
      note: string;
    },
  ) {
    super(app);
  }

  onOpen(): void {
    this.titleEl.setText(this.initial ? "Edit expense" : "Add expense");
    let date = this.initial?.date ?? localDate();
    let amount = this.initial ? formatAmount(this.initial.amountCents) : "";
    let category = this.initial?.category ?? "";
    let note = this.initial?.note ?? "";
    new Setting(this.contentEl)
      .setName("Date")
      .addText((text) => text.setValue(date).onChange((value) => { date = value.trim(); }));
    new Setting(this.contentEl)
      .setName("Amount")
      .addText((text) => text.setPlaceholder("12.50").onChange((value) => { amount = value; }));
    new Setting(this.contentEl)
      .setName("Category")
      .addText((text) => text.setPlaceholder("food").onChange((value) => { category = value; }));
    new Setting(this.contentEl)
      .setName("Note")
      .addText((text) => text.onChange((value) => { note = value; }));
    new Setting(this.contentEl).addButton((button) =>
      button.setButtonText(this.initial ? "Save" : "Add").setCta().onClick(async () => {
        const parsed = Number(amount);
        if (!Number.isFinite(parsed) || parsed <= 0) {
          new Notice("Enter a positive amount");
          return;
        }
        if (!/^\d{4}-\d{2}-\d{2}$/.test(date)) {
          new Notice("Use YYYY-MM-DD for the date");
          return;
        }
        await this.submit({
          date,
          amount: parsed,
          category: normalizeCategory(category),
          note: note.trim().slice(0, 200),
        });
        this.close();
      })
    );
  }

  onClose(): void {
    this.contentEl.empty();
  }
}

function taskSort(a: ReturnType<typeof parseTasks>[number], b: ReturnType<typeof parseTasks>[number]): number {
  const left = a.deadline ?? a.scheduled ?? "";
  const right = b.deadline ?? b.scheduled ?? "";
  return left.localeCompare(right) || a.title.localeCompare(b.title);
}

/** View type helpers used by main.ts. */
export const FLARE_VIEW_TYPES = [TASKS_VIEW_TYPE, CHECKINS_VIEW_TYPE, ACCOUNT_VIEW_TYPE] as const;
export const FLARE_VIEW_DIRS = [TASKS_DIR, CHECKINS_DIR, ACCOUNT_DIR];
