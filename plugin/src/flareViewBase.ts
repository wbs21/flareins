import { ItemView, type App, type WorkspaceLeaf } from "obsidian";
import { t, type MessageKey } from "./i18n.js";
import { FLARE_ROOT } from "./flareData.js";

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

export abstract class FlareView extends ItemView {
  private refreshTimer: number | undefined;
  private renderSeq = 0;
  private opened = false;

  constructor(leaf: WorkspaceLeaf) {
    super(leaf);
  }

  async onOpen(): Promise<void> {
    this.opened = true;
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
    this.opened = false;
    this.renderSeq++;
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
    if (!this.opened) return;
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

  protected stillCurrent(seq: number): boolean {
    return this.opened && seq === this.renderSeq;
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
