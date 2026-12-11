import { Notice, Plugin, addIcon } from "obsidian";
import { t } from "./src/i18n.js";
import { PluginLog } from "./src/diagnostics.js";
import {
  FlareInsSettingTab,
  type FlareInsSettings,
  type FlareInsSettingsHost,
} from "./src/settings.js";
import { SettingsStore } from "./src/settingsStore.js";
import { PreviewController } from "./src/previewController.js";
import { PairingController } from "./src/pairingController.js";
import { LanController } from "./src/lanController.js";
import { VaultSync } from "./src/vaultSync.js";
import {
  ACCOUNT_VIEW_TYPE,
  CHECKINS_VIEW_TYPE,
  FLARE_VIEW_TYPES,
  FlareAccountView,
  FlareCheckinsView,
  FlareTasksView,
  TASKS_VIEW_TYPE,
} from "./src/flareViews.js";

/**
 * Composition root for the FlareIns Obsidian plugin.
 *
 * Runtime responsibilities live in focused controllers:
 * - SettingsStore: load/normalize/coalesced persistence
 * - LanController: server lifecycle, port fallback and rename/delete fan-out
 * - PairingController: QR pairing and serialized device approval
 * - PreviewController: Excalidraw preview queue
 */
export default class FlareInsPlugin extends Plugin implements FlareInsSettingsHost {
  private readonly statusListeners = new Set<(status: string) => void>();
  private readonly log = new PluginLog(() => this.vaultRoot());
  private status = t("status.idle");
  private disposed = false;
  private previews: PreviewController | null = null;

  private readonly settingsStore = new SettingsStore({
    loadData: () => this.loadData(),
    saveData: (data) => this.saveData(data),
    restartLan: () => this.lan.restartForSettings(),
    onError: (error) => this.reportSettingsError(error),
  });

  private readonly pairing: PairingController = new PairingController({
    app: this.app,
    getSettings: () => this.getSettings(),
    acceptsPairings: (): boolean => !this.disposed && !this.lan.isStopping,
    ensureLanStarted: () => this.lan.start(),
    lanPort: () => this.lan.port(),
    resetLanAuthRateLimit: () => this.lan.resetAuthRateLimit(),
    saveSettings: () => this.saveSettings(),
    flushSettings: () => this.settingsStore.flush(),
    debugLog: (message) => this.debugLog(message),
    reportError: (action, error) => this.reportError(action, error),
    reportSettingsError: (error) => this.reportSettingsError(error),
  });

  private readonly lan: LanController = new LanController({
    getSettings: () => this.getSettings(),
    vaultRoot: () => this.vaultRoot(),
    pairing: this.pairing.manager,
    onStatus: (status) => this.updateStatus(status),
    onDebug: (message) => this.debugLog(message),
    onPermanentPaired: () => this.pairing.clearCode(true),
    saveSettings: () => this.saveSettings(),
    reportSettingsError: (error) => this.reportSettingsError(error),
    reportError: (action, error) => this.reportError(action, error),
  });

  /** Current settings object; mutations are persisted through the store. */
  getSettings(): FlareInsSettings {
    return this.settingsStore.settings;
  }

  async onload(): Promise<void> {
    this.disposed = false;
    await this.settingsStore.load();
    this.addSettingTab(new FlareInsSettingTab(this, this));

    this.registerView(TASKS_VIEW_TYPE, (leaf) => new FlareTasksView(leaf));
    this.registerView(CHECKINS_VIEW_TYPE, (leaf) => new FlareCheckinsView(leaf));
    this.registerView(ACCOUNT_VIEW_TYPE, (leaf) => new FlareAccountView(leaf));
    // A block capital F matches the FlareIns identity better than a generic
    // Lucide glyph. The content is the inner SVG, as Obsidian expects.
    addIcon(
      "flareins-letter-f",
      '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100"><path fill="currentColor" d="M28 12h48v14H44v17h27v14H44v31H28z"/></svg>',
    );
    this.addRibbonIcon("flareins-letter-f", "Open FlareIns tasks", () => {
      void this.activateView(TASKS_VIEW_TYPE);
    });

    this.addCommand({
      id: "open-tasks-view",
      name: t("command.openTasks"),
      callback: () => void this.activateView(TASKS_VIEW_TYPE),
    });
    this.addCommand({
      id: "open-checkins-view",
      name: t("command.openCheckins"),
      callback: () => void this.activateView(CHECKINS_VIEW_TYPE),
    });
    this.addCommand({
      id: "open-account-view",
      name: t("command.openAccounting"),
      callback: () => void this.activateView(ACCOUNT_VIEW_TYPE),
    });

    this.addCommand({
      id: "start-lan",
      name: t("command.startLan"),
      callback: () => void this.lan.startServer(),
    });
    this.addCommand({
      id: "show-pairing-qr",
      name: t("command.showQr"),
      callback: () => void this.openPairingQr(),
    });
    this.addCommand({
      id: "stop-lan",
      name: t("command.stopLan"),
      callback: () => void this.lan.stop(),
    });
    this.addCommand({
      id: "generate-excalidraw-previews",
      name: t("command.generatePreviews"),
      callback: () => void this.refreshExcalidrawPreviews(),
    });

    const vaultRoot = this.vaultRoot();
    if (vaultRoot) {
      this.previews = new PreviewController({
        app: this.app,
        vaultRoot,
        enabled: () => this.getSettings().generateExcalidrawPreviews,
      });
      this.app.workspace.onLayoutReady(() => {
        if (this.disposed) return;
        try {
          new VaultSync(vaultRoot).migrateConflictCopies();
        } catch (error) {
          console.warn("FlareIns: failed to migrate legacy conflict copies", error);
        }
      });
      this.registerEvent(this.app.vault.on("create", (file) => this.previews?.schedule(file.path, true)));
      this.registerEvent(this.app.vault.on("modify", (file) => this.previews?.schedule(file.path)));
      this.registerEvent(this.app.vault.on("rename", (file, oldPath) => {
        this.lan.broadcastRename(oldPath, file.path);
        this.previews?.delete(oldPath);
        this.previews?.schedule(file.path, true);
      }));
      this.registerEvent(this.app.vault.on("delete", (file) => {
        this.previews?.delete(file.path);
        // A raw atomic replace/rename can surface as a delete event for a path
        // that is still present. Only record a tombstone when the file is gone.
        void this.app.vault.adapter.exists(file.path).then((exists) => {
          if (!exists && !this.disposed) this.lan.recordLocalDelete(file.path);
        }).catch(() => {
          if (!this.disposed) this.lan.recordLocalDelete(file.path);
        });
      }));
      if (this.getSettings().generateExcalidrawPreviews) void this.refreshExcalidrawPreviews();
    }

    const settings = this.getSettings();
    if (settings.autoStart && (settings.syncCode || settings.pairedDevices.some((d) => !!d.permanentKey))) {
      this.updateStatus(t("status.waitingWorkspace"));
      this.app.workspace.onLayoutReady(() => {
        if (this.disposed) return;
        void this.lan.start().catch((error: unknown) => this.reportError("auto-start LAN server", error));
      });
    }
  }

  onunload(): void {
    this.disposed = true;
    this.settingsStore.dispose();
    this.pairing.dispose();
    void this.settingsStore.flush().catch((error) => {
      console.warn("FlareIns: failed to flush settings during unload", error);
    });
    this.previews?.dispose();
    this.statusListeners.clear();
    for (const type of FLARE_VIEW_TYPES) this.app.workspace.detachLeavesOfType(type);
    void this.lan.stop();
  }

  lanStatus(): string {
    return this.status;
  }

  openPairingQr(): Promise<void> {
    return this.pairing.openQr();
  }

  async refreshExcalidrawPreviews(): Promise<void> {
    await this.previews?.refreshAll();
  }

  onStatusChange(listener: (status: string) => void): () => void {
    this.statusListeners.add(listener);
    listener(this.status);
    return () => this.statusListeners.delete(listener);
  }

  scheduleSettingsSave(restartLan = false): void {
    this.settingsStore.scheduleSave(restartLan);
  }

  async saveSettings(restartLan = false): Promise<void> {
    await this.settingsStore.save(restartLan);
  }

  private async activateView(type: string): Promise<void> {
    const workspace = this.app.workspace;
    let leaf = workspace.getLeavesOfType(type)[0];
    if (!leaf) {
      leaf = workspace.getRightLeaf(false) ?? workspace.getLeaf(true);
      await leaf.setViewState({ type, active: true });
    }
    workspace.revealLeaf(leaf);
  }

  private updateStatus(status: string): void {
    this.status = status;
    for (const listener of this.statusListeners) {
      try {
        listener(status);
      } catch (error) {
        console.warn("FlareIns: status listener failed", error);
      }
    }
  }

  private reportError(action: string, error: unknown): void {
    const message = String((error as Error).message ?? error);
    this.updateStatus(t("status.stoppedReason", { reason: message }));
    new Notice(t("error.failedTo", { action, message }));
    console.warn(`FlareIns: failed to ${action}`, error);
  }

  private reportSettingsError(error: unknown): void {
    console.warn("FlareIns: failed to save settings", error);
    new Notice(t("error.saveSettings", { message: String((error as Error).message ?? error) }));
  }

  private vaultRoot(): string | undefined {
    return (this.app.vault.adapter as { getBasePath?: () => string }).getBasePath?.();
  }

  private debugLog(message: string): void {
    this.log.write(message);
  }
}
