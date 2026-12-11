import { Modal, Notice, Setting, type App } from "obsidian";
import { t } from "./i18n.js";
import {
  formatAmount,
  localDate,
  type AccountRecord,
  type CheckinProject,
  type TaskDraft,
  type TaskItem,
} from "./flareData.js";

export class TaskModal extends Modal {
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

export class CheckinModal extends Modal {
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

export class AccountModal extends Modal {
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
      await this.submit({ date: date.trim(), amount: value, category: category.trim(), note: note.trim().slice(0, 200) });
      this.close();
    }));
  }

  onClose(): void { this.contentEl.empty(); }
}

function validDate(value: string): string | undefined {
  return /^\d{4}-\d{2}-\d{2}$/.test(value.trim()) ? value.trim() : undefined;
}
