import { t } from "./i18n.js";
import { checkinBestStreak, checkinStreak, localDate, shiftDate } from "./flareData.js";
import { CheckinService } from "./flareServices.js";
import { CHECKINS_VIEW_TYPE, FlareView } from "./flareViewBase.js";
import { CheckinModal } from "./flareViewModals.js";

export class FlareCheckinsView extends FlareView {
  getViewType(): string { return CHECKINS_VIEW_TYPE; }
  getDisplayText(): string { return `FlareIns ${t("view.checkins")}`; }
  getIcon(): string { return "calendar-check"; }

  protected async render(seq: number): Promise<void> {
    this.contentEl.empty();
    const actions = document.createElement("div");
    const add = actions.createEl("button", { text: t("checkins.add"), cls: "flareins-primary" });
    const service = new CheckinService(this.app);
    add.onclick = () => new CheckinModal(this.app, null, async (title, description) => {
      await service.add(title, description);
      await this.refresh();
    }).open();
    this.header(t("checkins.title"), t("checkins.subtitle"), actions);

    const projects = await service.list();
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
        await service.checkIn(project);
        await this.refresh();
      };
      const menu = footer.createDiv({ cls: "flareins-row-actions" });
      this.action(menu, t("common.edit"), () => new CheckinModal(this.app, project, async (title, description) => {
        await service.update(project, title, description);
        await this.refresh();
      }).open());
      this.action(menu, t("common.delete"), () => {
        if (!window.confirm(t("checkins.deleteConfirm", { title: project.title }))) return;
        void (async () => {
          await service.remove(project);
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
}
