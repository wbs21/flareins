import { t } from "./i18n.js";
import { formatAmount, localDate, shiftMonth, type AccountRecord } from "./flareData.js";
import { AccountService } from "./flareServices.js";
import { ACCOUNT_VIEW_TYPE, FlareView } from "./flareViewBase.js";
import { AccountModal } from "./flareViewModals.js";

export class FlareAccountView extends FlareView {
  private query = "";
  private month = localDate().slice(0, 7);

  getViewType(): string { return ACCOUNT_VIEW_TYPE; }
  getDisplayText(): string { return `FlareIns ${t("view.accounting")}`; }
  getIcon(): string { return "wallet"; }

  protected async render(seq: number): Promise<void> {
    this.contentEl.empty();
    const service = new AccountService(this.app);
    const records = await service.list();
    if (!(await this.stillCurrent(seq))) return;
    const monthRecords = records.filter((record) => record.date.startsWith(`${this.month}-`));
    const monthTotal = monthRecords.reduce((sum, record) => sum + record.amountCents, 0);
    const allTotal = records.reduce((sum, record) => sum + record.amountCents, 0);
    const actions = document.createElement("div");
    const add = actions.createEl("button", { text: t("account.add"), cls: "flareins-primary" });
    add.onclick = () => new AccountModal(this.app, null, async (input) => {
      await service.add(input);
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
      await new AccountService(this.app).update(record, input);
      await this.refresh();
    }).open());
    this.action(actions, t("common.delete"), () => {
      if (!window.confirm(t("account.deleteConfirm", { amount: formatAmount(record.amountCents), category: record.category }))) return;
      void (async () => {
        await new AccountService(this.app).remove(record);
        await this.refresh();
      })();
    }, true);
    return row;
  }
}
