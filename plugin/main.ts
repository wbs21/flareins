import { App, Modal, Notice, Plugin, Setting, addIcon } from "obsidian";
import { t } from "./src/i18n.js";
import QRCode from "qrcode/lib/browser";
import { randomBytes } from "node:crypto";
import { appendFileSync, renameSync, rmSync, statSync } from "node:fs";
import { join } from "node:path";
import { LanServer } from "./src/lanServer.js";
import type { PairingRequest } from "./src/lanServer.js";
import {
  DEFAULT_SETTINGS,
  FlareInsSettingTab,
  isSyncCodeExpired,
  type FlareInsSettings,
} from "./src/settings.js";
import { validateSyncCode } from "./src/syncCode.js";
import { codeTag, isValidPermanentKey } from "./src/protocol.js";
import { resolvedDeviceName } from "./src/deviceName.js";
import { selectLanAddress } from "./src/lanAddress.js";
import { ExcalidrawPreviewGenerator, isExcalidrawPath } from "./src/excalidrawPreview.js";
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

const AUTO_PORT = 0;
const PAIRING_TTL_MS = 5 * 60 * 1000;
const MAX_LOG_BYTES = 512 * 1024;

function generatePairingCode(): string {
  return `qr-${randomBytes(18).toString("base64url")}`;
}

function createPairingUrl(host: string, port: number, name: string, code: string): string {
  const query = new URLSearchParams({
    v: "1",
    host,
    port: String(port),
    name,
    code,
  });
  return `flareins://pair?${query.toString()}`;
}

class PairingApprovalModal extends Modal {
  private settled = false;

  constructor(
    app: App,
    private readonly request: PairingRequest,
    private readonly onDecision: (approved: boolean) => void
  ) {
    super(app);
  }

  onOpen(): void {
    this.titleEl.setText(t("pair.confirmTitle"));
    this.contentEl.createEl("p", {
      text: t("pair.wantsSync", { device: this.request.deviceName, host: this.request.host }),
    });
    this.contentEl.createEl("p", {
      text: t("pair.onlyApprove"),
    });
    new Setting(this.contentEl)
      .addButton((button) =>
        button.setButtonText(t("pair.deny")).onClick(() => this.finish(false))
      )
      .addButton((button) =>
        button
          .setButtonText(t("pair.approve"))
          .setCta()
          .onClick(() => this.finish(true))
      );
  }

  onClose(): void {
    if (!this.settled) this.onDecision(false);
    this.contentEl.empty();
  }

  private finish(approved: boolean): void {
    if (this.settled) return;
    this.settled = true;
    this.onDecision(approved);
    this.close();
  }
}

/** QR-only pairing: the desktop shows a short-lived address + temporary code. */
class PairingQrModal extends Modal {
  private closed = false;

  constructor(
    app: App,
    private readonly url: string,
    private readonly host: string,
    private readonly port: number,
    private readonly device: string,
    private readonly onClosed: () => void
  ) {
    super(app);
  }

  onOpen(): void {
    void this.render();
  }

  private async render(): Promise<void> {
    const { contentEl } = this;
    contentEl.empty();
    contentEl.createEl("h2", { text: t("pair.title") });
    contentEl.createEl("p", {
      text: t("pair.instructions"),
    });
    let svg = "";
    try {
      svg = await QRCode.toString(this.url, {
        type: "svg",
        width: 320,
        margin: 2,
        errorCorrectionLevel: "M",
      });
    } catch (error) {
      contentEl.createEl("p", { text: t("pair.qrError", { error: String(error) }) });
      return;
    }
    if (this.closed) return;
    const image = contentEl.createDiv();
    image.innerHTML = svg;
    contentEl.createEl("p", { text: `${this.host}:${this.port} · ${this.device}` });
    new Setting(contentEl).addButton((button) =>
      button.setButtonText(t("pair.copyLink")).onClick(async () => {
        await navigator.clipboard.writeText(this.url);
        new Notice(t("pair.linkCopied"));
      })
    );
  }

  onClose(): void {
    if (!this.closed) {
      this.closed = true;
      this.onClosed();
    }
    this.contentEl.empty();
  }
}

/** Encrypted, file-level LAN synchronization for FlareIns and Obsidian. */
export default class FlareInsPlugin extends Plugin {
  declare settings: FlareInsSettings;
  private lan: LanServer | null = null;
  private previewGenerator: ExcalidrawPreviewGenerator | null = null;
  private previewQueue: Promise<void> = Promise.resolve();
  private readonly previewTimers = new Map<string, number>();
  private lifecycle: Promise<void> = Promise.resolve();
  private settingsSaveTimer: number | undefined;
  private pendingLanRestart = false;
  private settingsPersistQueue: Promise<void> = Promise.resolve();
  private pairingQueue: Promise<boolean> = Promise.resolve(false);
  private activePairingModal: PairingApprovalModal | null = null;
  private activePairingSignal: AbortSignal | null = null;
  private pairingGeneration = 0;
  private stopping = false;
  private disposed = false;
  private status = t("status.idle");
  private pairingQrModal: PairingQrModal | null = null;
  private pairingCodeTimer: number | undefined;
  private pairingQrBusy = false;
  private readonly statusListeners = new Set<(status: string) => void>();

  private debugLog(message: string): void {
    const line = `${new Date().toISOString()} ${message}`;
    console.log(`[FlareIns] ${line}`);
    try {
      const base = this.vaultRoot();
      if (base) {
        const logPath = join(base, ".obsidian/plugins/flareins-vault/flareins.log");
        try {
          if (statSync(logPath).size > MAX_LOG_BYTES) {
            const previous = `${logPath}.1`;
            try { rmSync(previous, { force: true }); } catch {}
            renameSync(logPath, previous);
          }
        } catch {
          // No log file yet, or rotation failed; append below either way.
        }
        appendFileSync(logPath, `${line}\n`);
      }
    } catch {
      // Logging must never break pairing.
    }
  }
  private readonly pairing = {
    isTrusted: (clientId: string): boolean =>
      !this.settings.blockedDevices.includes(clientId) &&
      this.settings.pairedDevices.some(
        (device) => device.clientId === clientId &&
          (!!device.permanentKey ||
            !device.approvedAt ||
            !isSyncCodeExpired({ ...this.settings, syncCodeExpiresAt: device.approvedAt + 2 * 60 * 60 * 1000 })),
      ),
    requestApproval: (request: PairingRequest, signal?: AbortSignal): Promise<boolean> =>
      this.requestDeviceApproval(request, signal),
  };

  async onload(): Promise<void> {
    this.disposed = false;
    await this.loadSettings();
    this.addSettingTab(new FlareInsSettingTab(this));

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
      callback: () => void this.start().catch((error) => this.reportError("start LAN server", error)),
    });
    this.addCommand({
      id: "show-pairing-qr",
      name: t("command.showQr"),
      callback: () => void this.openPairingQr(),
    });
    this.addCommand({
      id: "stop-lan",
      name: t("command.stopLan"),
      callback: () => this.stop(),
    });
    this.addCommand({
      id: "generate-excalidraw-previews",
      name: t("command.generatePreviews"),
      callback: () => void this.refreshExcalidrawPreviews(),
    });

    const vaultRoot = this.vaultRoot();
    if (vaultRoot) {
      this.previewGenerator = new ExcalidrawPreviewGenerator(vaultRoot);
      this.app.workspace.onLayoutReady(() => {
        if (this.disposed) return;
        try {
          new VaultSync(vaultRoot).migrateConflictCopies();
        } catch (error) {
          console.warn("FlareIns: failed to migrate legacy conflict copies", error);
        }
      });
      this.registerEvent(this.app.vault.on("create", (file) => this.schedulePreview(file.path, true)));
      this.registerEvent(this.app.vault.on("modify", (file) => this.schedulePreview(file.path)));
      this.registerEvent(this.app.vault.on("rename", (file, oldPath) => {
        this.lan?.broadcastRename(oldPath, file.path);
        this.previewGenerator?.delete(oldPath);
        this.schedulePreview(file.path, true);
      }));
      this.registerEvent(this.app.vault.on("delete", (file) => {
        this.previewGenerator?.delete(file.path);
        // A raw atomic replace/rename can surface as a delete event for a path
        // that is still present. Only record a tombstone when the file is gone.
        void this.app.vault.adapter.exists(file.path).then((exists) => {
          if (!exists && !this.disposed) this.lan?.recordLocalDelete(file.path);
        }).catch(() => {
          if (!this.disposed) this.lan?.recordLocalDelete(file.path);
        });
      }));
      if (this.settings.generateExcalidrawPreviews) void this.refreshExcalidrawPreviews();
    }

    if (this.settings.autoStart && (this.settings.syncCode || this.settings.pairedDevices.some((d) => !!d.permanentKey))) {
      this.updateStatus(t("status.waitingWorkspace"));
      this.app.workspace.onLayoutReady(() => {
        if (this.disposed) return;
        void this.start().catch((error) => this.reportError("auto-start LAN server", error));
      });
    }
  }

  onunload(): void {
    this.disposed = true;
    if (this.settingsSaveTimer !== undefined) window.clearTimeout(this.settingsSaveTimer);
    this.settingsSaveTimer = undefined;
    if (this.pairingCodeTimer !== undefined) {
      window.clearTimeout(this.pairingCodeTimer);
      this.pairingCodeTimer = undefined;
    }
    this.pendingLanRestart = false;
    void this.persistSettings().catch((error) => {
      console.warn("FlareIns: failed to flush settings during unload", error);
    });
    for (const timer of this.previewTimers.values()) window.clearTimeout(timer);
    this.previewTimers.clear();
    this.statusListeners.clear();
    for (const type of FLARE_VIEW_TYPES) this.app.workspace.detachLeavesOfType(type);
    void this.stop();
  }

  lanStatus(): string {
    return this.status;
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

  onStatusChange(listener: (status: string) => void): () => void {
    this.statusListeners.add(listener);
    listener(this.status);
    return () => this.statusListeners.delete(listener);
  }

  /** Desktop side of QR-only pairing: show a 2-minute address + temporary code. */
  async openPairingQr(): Promise<void> {
    if (this.pairingQrBusy) return;
    this.pairingQrBusy = true;
    try {
      await this.openPairingQrInternal();
    } catch (error) {
      this.reportError("show pairing QR", error);
    } finally {
      this.pairingQrBusy = false;
    }
  }

  private async openPairingQrInternal(): Promise<void> {
    const host = selectLanAddress();
    this.debugLog(`openPairingQr host=${host ?? "none"}`);
    if (!host) {
      new Notice(t("pair.noAddress"));
      return;
    }
    this.clearPairingCode(true);
    const code = generatePairingCode();
    this.settings.syncCode = code;
    this.settings.syncCodeIssuedAt = Date.now();
    this.settings.syncCodeExpiresAt = Date.now() + PAIRING_TTL_MS;
    await this.saveSettings();
    try {
      if (!this.lan) await this.start();
    } catch (error) {
      this.clearPairingCode(true);
      this.reportError("start LAN server for QR pairing", error);
      return;
    }
    this.lan?.resetAuthRateLimit();
    const port = this.lan?.port ?? 0;
    if (!port) {
      this.clearPairingCode(true);
      new Notice(t("pair.notListening"));
      return;
    }
    const device = resolvedDeviceName(this.settings.deviceName);
    const url = createPairingUrl(host, port, device, code);
    this.debugLog(`pairing QR ready host=${host} port=${port} device=${device} codeLength=${code.length}`);
    let modal: PairingQrModal;
    modal = new PairingQrModal(this.app, url, host, port, device, () => {
      if (this.pairingQrModal === modal) {
        // Keep the one-time code alive until its TTL even if the user closes
        // the window; a screenshot or a slow scan must still be able to pair.
        this.pairingQrModal = null;
      }
    });
    this.pairingQrModal = modal;
    modal.open();
    this.pairingCodeTimer = window.setTimeout(() => {
      this.clearPairingCode(true);
      new Notice(t("pair.expiredShort"));
    }, PAIRING_TTL_MS);
  }

  private clearPairingCode(closeModal: boolean): void {
    if (this.pairingCodeTimer !== undefined) {
      window.clearTimeout(this.pairingCodeTimer);
      this.pairingCodeTimer = undefined;
    }
    this.settings.syncCode = "";
    this.settings.syncCodeIssuedAt = 0;
    this.settings.syncCodeExpiresAt = Date.now();
    void this.saveSettings().catch((error) => this.reportSettingsError(error));
    if (closeModal && this.pairingQrModal) {
      const modal = this.pairingQrModal;
      this.pairingQrModal = null;
      modal.close();
    }
  }

  private start(): Promise<void> {
    return this.enqueueLifecycle(async () => {
      if (this.lan) return;
      const codeError = validateSyncCode(this.settings.syncCode);
      const hasPairedKeys = this.settings.pairedDevices.some((device) => !!device.permanentKey);
      if (isSyncCodeExpired(this.settings) && !hasPairedKeys) {
        new Notice(t("pair.expired"));
        return;
      }
      if (codeError && !hasPairedKeys) {
        new Notice(t("pair.useQr"));
        return;
      }
      const vaultRoot = this.vaultRoot();
      if (!vaultRoot) {
        new Notice(t("pair.noVault"));
        return;
      }

      const preferredPort = this.settings.lanPort > 0 ? this.settings.lanPort : AUTO_PORT;
      const ports = preferredPort === AUTO_PORT ? [AUTO_PORT] : [preferredPort, AUTO_PORT];
      let lastError: unknown;
      for (const port of ports) {
        const lan = new LanServer({
          port,
          syncCode: this.settings.syncCode,
          currentSyncCode: () => this.settings.syncCode,
          codeExpired: () => isSyncCodeExpired(this.settings),
          permanentSecrets: () => this.settings.pairedDevices
            .filter((device) => !!device.permanentKey && !this.settings.blockedDevices.includes(device.clientId))
            .map((device) => ({ clientId: device.clientId, secret: device.permanentKey as string })),
          onPermanentKey: (clientId: string, secret: string) => {
            const device = this.settings.pairedDevices.find((item) => item.clientId === clientId);
            if (device) {
              device.permanentKey = secret;
            } else {
              this.settings.pairedDevices.push({
                clientId,
                deviceName: "",
                host: "",
                approvedAt: Date.now(),
                permanentKey: secret,
              });
            }
            // Paired vaults no longer need the short-lived QR code.
            this.clearPairingCode(true);
          },
          discoveryTags: () => [
            ...(this.settings.syncCode && !isSyncCodeExpired(this.settings)
              ? [codeTag(this.settings.syncCode)]
              : []),
          ],
          blockedDeviceIds: new Set(this.settings.blockedDevices),
          deviceName: this.settings.deviceName,
          vaultRoot,
          syncRecoveryHistory: this.settings.syncRecoveryHistory,
          pairing: this.pairing,
          onChange: (s) => {
          this.debugLog(`server: ${s}`);
          this.updateStatus(s);
        },
        onDebug: (message) => this.debugLog(`server: ${message}`),
        });
        this.lan = lan;
        try {
          await lan.start();
          // Keep the port stable across restarts so a paired phone can
          // reconnect from its cached address even if mDNS is filtered.
          if (this.settings.lanPort !== lan.port) {
            this.settings.lanPort = lan.port;
            void this.saveSettings().catch((error) => this.reportSettingsError(error));
          }
          new Notice(t("pair.listening", { port: lan.port }));
          return;
        } catch (error) {
          lastError = error;
          this.lan = null;
          try {
            await lan.stop();
          } catch {
            // Nothing was listening; fall through to the next port.
          }
        }
      }
      throw lastError ?? new Error(t("pair.serverFailed"));
    });
  }

  private stop(): Promise<void> {
    this.stopping = true;
    this.cancelPairingApprovals();
    return this.enqueueLifecycle(async () => {
      try {
        const lan = this.lan;
        this.lan = null;
        if (lan) await lan.stop();
        this.updateStatus(t("status.stopped"));
      } finally {
        this.stopping = false;
      }
    });
  }

  private updateStatus(s: string): void {
    this.status = s;
    for (const listener of this.statusListeners) {
      try {
        listener(s);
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

  private vaultRoot(): string | undefined {
    return (this.app.vault.adapter as { getBasePath?: () => string }).getBasePath?.();
  }

  async refreshExcalidrawPreviews(): Promise<void> {
    if (!this.settings.generateExcalidrawPreviews || !this.previewGenerator) return;
    for (const file of this.app.vault.getMarkdownFiles()) {
      if (isExcalidrawPath(file.path)) this.queuePreview(file.path);
    }
  }

  private schedulePreview(filePath: string, immediate = false): void {
    if (!this.settings.generateExcalidrawPreviews || !isExcalidrawPath(filePath)) return;
    const existing = this.previewTimers.get(filePath);
    if (existing !== undefined) window.clearTimeout(existing);
    if (immediate) {
      this.previewTimers.delete(filePath);
      this.queuePreview(filePath);
      return;
    }
    this.previewTimers.set(filePath, window.setTimeout(() => {
      this.previewTimers.delete(filePath);
      this.queuePreview(filePath);
    }, 500));
  }

  private queuePreview(filePath: string): void {
    const generator = this.previewGenerator;
    if (!generator || !this.settings.generateExcalidrawPreviews) return;
    this.previewQueue = this.previewQueue
      .then(async () => {
        if (this.disposed || !this.settings.generateExcalidrawPreviews) return;
        const content = await this.app.vault.adapter.read(filePath);
        if (this.disposed || !this.settings.generateExcalidrawPreviews) return;
        await generator.generate(filePath, content);
      })
      .catch((error) => {
        console.warn(`FlareIns: failed to generate Excalidraw preview for ${filePath}`, error);
      });
  }

  private requestDeviceApproval(request: PairingRequest, signal?: AbortSignal): Promise<boolean> {
    this.debugLog(
      `approval request client=${request.clientId} device=${request.deviceName} host=${request.host} trusted=${this.pairing.isTrusted(request.clientId)}`,
    );
    if (this.disposed || this.stopping || signal?.aborted) return Promise.resolve(false);
    if (this.pairing.isTrusted(request.clientId)) return Promise.resolve(true);
    // The approval modal must be visible. Obsidian keeps the QR modal on top
    // of a second modal, which made the phone wait on a prompt the user could
    // not see. Closing the QR window keeps the temporary code valid (the
    // onClosed callback deliberately does not clear it) and surfaces approval.
    const qrModal = this.pairingQrModal;
    this.pairingQrModal = null;
    qrModal?.close();
    const generation = this.pairingGeneration;
    const next = this.pairingQueue.then(
      () => this.showPairingApproval(request, generation, signal),
      () => this.showPairingApproval(request, generation, signal)
    );
    this.pairingQueue = next.catch(() => false);
    return next;
  }

  private showPairingApproval(
    request: PairingRequest,
    generation: number,
    signal?: AbortSignal
  ): Promise<boolean> {
    if (
      this.disposed ||
      this.stopping ||
      signal?.aborted ||
      generation !== this.pairingGeneration
    ) {
      return Promise.resolve(false);
    }
    return new Promise((resolve) => {
      let modal: PairingApprovalModal;
      const abort = () => {
        if (this.activePairingModal === modal) {
          this.activePairingModal = null;
          this.activePairingSignal = null;
        }
        try { modal.close(); } catch {}
        resolve(false);
      };
      modal = new PairingApprovalModal(this.app, request, async (approved) => {
        signal?.removeEventListener("abort", abort);
        if (this.activePairingModal === modal) this.activePairingModal = null;
        if (this.activePairingSignal === signal) this.activePairingSignal = null;
        const accepted = approved &&
          !this.disposed &&
          !this.stopping &&
          !signal?.aborted &&
          generation === this.pairingGeneration;
        this.debugLog(`approval result approved=${approved} accepted=${accepted}`);
        if (accepted) {
          const previousDevices = this.settings.pairedDevices;
          this.settings.pairedDevices = [
            ...this.settings.pairedDevices.filter((device) => device.clientId !== request.clientId),
            {
              clientId: request.clientId,
              deviceName: request.deviceName,
              host: request.host,
              approvedAt: Date.now(),
            },
          ];
          try {
            await this.persistSettings();
            new Notice(t("pair.deviceApproved"));
          } catch (error) {
            this.settings.pairedDevices = previousDevices;
            this.reportError("save paired device", error);
            resolve(false);
            return;
          }
        }
        resolve(accepted);
      });
      this.activePairingModal = modal;
      this.activePairingSignal = signal ?? null;
      signal?.addEventListener("abort", abort, { once: true });
      modal.open();
    });
  }

  private cancelPairingApprovals(): void {
    this.pairingGeneration++;
    const modal = this.activePairingModal;
    this.activePairingModal = null;
    this.activePairingSignal = null;
    if (!modal) return;
    try { modal.close(); } catch {}
  }

  private enqueueLifecycle(operation: () => Promise<void>): Promise<void> {
    const next = this.lifecycle.then(operation, operation);
    this.lifecycle = next.catch(() => undefined);
    return next;
  }

  async loadSettings(): Promise<void> {
    const { port: _legacyPort, ...loaded } =
      (await this.loadData() ?? {}) as Partial<FlareInsSettings> & { port?: unknown };
    const settings = { ...DEFAULT_SETTINGS, ...loaded };
    settings.deviceName = typeof settings.deviceName === "string" ? settings.deviceName : "";
    settings.syncCode = typeof settings.syncCode === "string" ? settings.syncCode : "";
    settings.autoStart = settings.autoStart === true;
    settings.syncRecoveryHistory = settings.syncRecoveryHistory === true;
    settings.generateExcalidrawPreviews = settings.generateExcalidrawPreviews !== false;
    settings.pairedDevices = Array.isArray(settings.pairedDevices)
      ? settings.pairedDevices.filter((device) =>
        typeof device?.clientId === "string" && device.clientId.length > 0 && device.clientId.length <= 256 &&
        typeof device.deviceName === "string" && device.deviceName.length <= 256 &&
        typeof device.host === "string" && device.host.length <= 256 &&
        Number.isFinite(device.approvedAt) && device.approvedAt >= 0 &&
        (!device.permanentKey ||
          (typeof device.permanentKey === "string" && isValidPermanentKey(device.permanentKey)))
      )
      : [];
    // Once a device is paired, the auto-start toggle still controls whether the
    // companion listens after Obsidian restarts; only a fresh QR pairing starts
    // the server immediately.
    settings.syncCodeIssuedAt = Number.isFinite(settings.syncCodeIssuedAt) ? settings.syncCodeIssuedAt : 0;
    settings.syncCodeExpiresAt = Number.isFinite(settings.syncCodeExpiresAt) ? settings.syncCodeExpiresAt : 0;
    settings.lanPort = Number.isInteger(settings.lanPort) && settings.lanPort > 0 && settings.lanPort <= 65535
      ? settings.lanPort
      : 0;
    settings.blockedDevices = Array.isArray(settings.blockedDevices)
      ? settings.blockedDevices.filter((id): id is string => typeof id === "string" && id.length > 0)
      : [];
    this.settings = settings;
  }

  scheduleSettingsSave(restartLan = false): void {
    this.pendingLanRestart = this.pendingLanRestart || restartLan;
    if (this.settingsSaveTimer !== undefined) window.clearTimeout(this.settingsSaveTimer);
    this.settingsSaveTimer = window.setTimeout(() => {
      this.settingsSaveTimer = undefined;
      const shouldRestart = this.pendingLanRestart;
      this.pendingLanRestart = false;
      void this.saveSettings(shouldRestart).catch((error) => this.reportSettingsError(error));
    }, 500);
  }

  async saveSettings(restartLan = false): Promise<void> {
    if (restartLan && this.settingsSaveTimer !== undefined) {
      window.clearTimeout(this.settingsSaveTimer);
      this.settingsSaveTimer = undefined;
      this.pendingLanRestart = false;
    }
    await this.persistSettings();
    if (!restartLan) return;
    await this.restartLanForSettings();
  }

  private persistSettings(): Promise<void> {
    const snapshot: FlareInsSettings = {
      ...this.settings,
      pairedDevices: this.settings.pairedDevices.map((device) => ({ ...device })),
      blockedDevices: [...this.settings.blockedDevices],
    };
    const save = this.settingsPersistQueue.then(
      () => this.saveData(snapshot),
      () => this.saveData(snapshot)
    );
    this.settingsPersistQueue = save.catch(() => undefined);
    return save;
  }

  private async restartLanForSettings(): Promise<void> {
    if (!this.lan) return;
    const hasPairedKeys = this.settings.pairedDevices.some((device) => !!device.permanentKey);
    if (!hasPairedKeys && validateSyncCode(this.settings.syncCode)) {
      this.updateStatus(t("pair.idle"));
      return;
    }
    await this.stop();
    try {
      await this.start();
    } catch (error) {
      this.updateStatus(t("status.stoppedReason", { reason: String((error as Error).message ?? error) }));
      new Notice(`FlareIns: ${String((error as Error).message ?? error)}`);
    }
  }

  private reportSettingsError(error: unknown): void {
    console.warn("FlareIns: failed to save settings", error);
    new Notice(t("error.saveSettings", { message: String((error as Error).message ?? error) }));
  }
}
