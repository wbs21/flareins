import type { App } from "obsidian";
import { t } from "./i18n.js";
import { localDate, type TaskItem } from "./flareData.js";
import { TaskService } from "./flareServices.js";
import { FlareView, TASKS_VIEW_TYPE, openFlareView } from "./flareViewBase.js";
import { TaskModal } from "./flareViewModals.js";

export class FlareTasksView extends FlareView {
  private query = "";
  private filter: "open" | "all" | "done" = "open";

  getViewType(): string { return TASKS_VIEW_TYPE; }
  getDisplayText(): string { return `FlareIns ${t("view.tasks")}`; }
  getIcon(): string { return "check-square"; }

  protected async render(seq: number): Promise<void> {
    this.contentEl.empty();
    const service = new TaskService(this.app);
    const tasks = await service.list();
    if (!(await this.stillCurrent(seq))) return;
    const open = tasks.filter((task) => !task.done);
    const actions = document.createElement("div");
    const add = actions.createEl("button", { text: t("tasks.add"), cls: "flareins-primary" });
    add.onclick = () => new TaskModal(this.app, null, async (draft) => {
      await service.add(draft);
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
      await new TaskService(this.app).toggle(task);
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
      await new TaskService(this.app).update(task, draft);
      await this.refresh();
    }).open());
    this.action(actions, t("common.delete"), () => {
      if (!window.confirm(t("tasks.deleteConfirm", { title: task.title }))) return;
      void (async () => {
        await new TaskService(this.app).remove(task);
        await this.refresh();
      })();
    }, true);
    return row;
  }
}

function taskSort(a: TaskItem, b: TaskItem): number {
  const left = a.deadline ?? a.scheduled ?? "9999-99-99";
  const right = b.deadline ?? b.scheduled ?? "9999-99-99";
  return left.localeCompare(right) || a.title.localeCompare(b.title);
}
