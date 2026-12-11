import { Notice } from "obsidian";
import { LanServer, type PairingManager } from "./lanServer.js";
import { isSyncCodeExpired, type FlareInsSettings } from "./settingsSchema.js";
import { validateSyncCode } from "./syncCode.js";
import { codeTag } from "./protocol.js";
import { t } from "./i18n.js";

const AUTO_PORT = 0;

/** Services and side effects needed to own the LAN server lifecycle. */
export interface LanControllerHost {
  getSettings(): FlareInsSettings;
  vaultRoot(): string | undefined;
  readonly pairing: PairingManager;
  onStatus(status: string): void;
  onDebug(message: string): void;
  /** Called after a client receives its permanent key and the QR code is no longer needed. */
  onPermanentPaired(): void;
  saveSettings(): Promise<void>;
  reportSettingsError(error: unknown): void;
  reportError(action: string, error: unknown): void;
}

/**
 * Serializes start/stop, applies port fallback and keeps the LAN server's
 * settings-backed callbacks live. Route/protocol details stay in LanServer.
 */
export class LanController {
  private server: LanServer | null = null;
  private lifecycle: Promise<void> = Promise.resolve();
  private stopping = false;

  constructor(private readonly host: LanControllerHost) {}

  get isRunning(): boolean {
    return this.server !== null;
  }

  get isStopping(): boolean {
    return this.stopping;
  }

  port(): number | undefined {
    return this.server?.port;
  }

  /** Settings/command entry point: start and surface failures as notices. */
  async startServer(): Promise<void> {
    try {
      await this.start();
    } catch (error) {
      this.host.reportError("start LAN server", error);
    }
  }

  start(): Promise<void> {
    return this.enqueueLifecycle(async () => {
      if (this.server) return;
      const settings = this.host.getSettings();
      const codeError = validateSyncCode(settings.syncCode);
      const hasPairedKeys = settings.pairedDevices.some((device) => !!device.permanentKey);
      if (isSyncCodeExpired(settings) && !hasPairedKeys) {
        new Notice(t("pair.expired"));
        return;
      }
      if (codeError && !hasPairedKeys) {
        new Notice(t("pair.useQr"));
        return;
      }
      const vaultRoot = this.host.vaultRoot();
      if (!vaultRoot) {
        new Notice(t("pair.noVault"));
        return;
      }

      const preferredPort = settings.lanPort > 0 ? settings.lanPort : AUTO_PORT;
      const ports = preferredPort === AUTO_PORT ? [AUTO_PORT] : [preferredPort, AUTO_PORT];
      let lastError: unknown;
      for (const port of ports) {
        const lan = new LanServer({
          port,
          syncCode: settings.syncCode,
          currentSyncCode: () => this.host.getSettings().syncCode,
          codeExpired: () => isSyncCodeExpired(this.host.getSettings()),
          permanentSecrets: () => this.host.getSettings().pairedDevices
            .filter((device) => !!device.permanentKey &&
              !this.host.getSettings().blockedDevices.includes(device.clientId))
            .map((device) => ({ clientId: device.clientId, secret: device.permanentKey as string })),
          onPermanentKey: (clientId: string, secret: string) => {
            const current = this.host.getSettings();
            const device = current.pairedDevices.find((item) => item.clientId === clientId);
            if (device) {
              device.permanentKey = secret;
            } else {
              current.pairedDevices.push({
                clientId,
                deviceName: "",
                host: "",
                approvedAt: Date.now(),
                permanentKey: secret,
              });
            }
            // Paired vaults no longer need the short-lived QR code.
            this.host.onPermanentPaired();
          },
          discoveryTags: () => {
            const current = this.host.getSettings();
            return [
              ...(current.syncCode && !isSyncCodeExpired(current)
                ? [codeTag(current.syncCode)]
                : []),
            ];
          },
          blockedDeviceIds: new Set(settings.blockedDevices),
          deviceName: settings.deviceName,
          vaultRoot,
          syncRecoveryHistory: settings.syncRecoveryHistory,
          pairing: this.host.pairing,
          onChange: (status) => {
            this.host.onDebug(`server: ${status}`);
            this.host.onStatus(status);
          },
          onDebug: (message) => this.host.onDebug(`server: ${message}`),
        });
        this.server = lan;
        try {
          await lan.start();
          // Keep the port stable across restarts so a paired phone can
          // reconnect from its cached address even if mDNS is filtered.
          const settingsAfterStart = this.host.getSettings();
          if (settingsAfterStart.lanPort !== lan.port) {
            settingsAfterStart.lanPort = lan.port;
            void this.host.saveSettings().catch((error) => this.host.reportSettingsError(error));
          }
          new Notice(t("pair.listening", { port: lan.port }));
          return;
        } catch (error) {
          lastError = error;
          this.server = null;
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

  stop(): Promise<void> {
    this.stopping = true;
    return this.enqueueLifecycle(async () => {
      try {
        const lan = this.server;
        this.server = null;
        if (lan) await lan.stop();
        this.host.onStatus(t("status.stopped"));
      } finally {
        this.stopping = false;
      }
    });
  }

  async restartForSettings(): Promise<void> {
    if (!this.server) return;
    const settings = this.host.getSettings();
    const hasPairedKeys = settings.pairedDevices.some((device) => !!device.permanentKey);
    if (!hasPairedKeys && validateSyncCode(settings.syncCode)) {
      this.host.onStatus(t("pair.idle"));
      return;
    }
    await this.stop();
    try {
      await this.start();
    } catch (error) {
      this.host.onStatus(t("status.stoppedReason", { reason: String((error as Error).message ?? error) }));
      new Notice(`FlareIns: ${String((error as Error).message ?? error)}`);
    }
  }

  resetAuthRateLimit(): void {
    this.server?.resetAuthRateLimit();
  }

  broadcastRename(from: string, to: string): void {
    this.server?.broadcastRename(from, to);
  }

  recordLocalDelete(path: string): void {
    this.server?.recordLocalDelete(path);
  }

  private enqueueLifecycle(operation: () => Promise<void>): Promise<void> {
    const next = this.lifecycle.then(operation, operation);
    this.lifecycle = next.catch(() => undefined);
    return next;
  }
}
