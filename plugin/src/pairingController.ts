import { Notice } from "obsidian";
import type { App } from "obsidian";
import type { PairingManager, PairingRequest } from "./lanServer.js";
import { PAIRING_TTL_MS, PairingApprovalModal, PairingQrModal } from "./pairing.js";
import { createPairingUrl, generatePairingCode } from "./pairingCode.js";
import { isSyncCodeExpired, type FlareInsSettings } from "./settingsSchema.js";
import { resolvedDeviceName } from "./deviceName.js";
import { selectLanAddress } from "./lanAddress.js";
import { t } from "./i18n.js";

/** Runtime services the pairing flow needs from the plugin composition root. */
export interface PairingControllerHost {
  readonly app: App;
  getSettings(): FlareInsSettings;
  /** False while the plugin is unloading or the LAN server is stopping. */
  acceptsPairings(): boolean;
  ensureLanStarted(): Promise<void>;
  lanPort(): number | undefined;
  resetLanAuthRateLimit(): void;
  saveSettings(): Promise<void>;
  flushSettings(): Promise<void>;
  debugLog(message: string): void;
  reportError(action: string, error: unknown): void;
  reportSettingsError(error: unknown): void;
}

/**
 * Owns the QR pairing window and the serialized device-approval prompts.
 * The LAN server only sees the small PairingManager contract.
 */
export class PairingController {
  private queue: Promise<boolean> = Promise.resolve(false);
  private activeModal: PairingApprovalModal | null = null;
  private qrModal: PairingQrModal | null = null;
  private codeTimer: number | undefined;
  private qrBusy = false;
  private generation = 0;

  readonly manager: PairingManager = {
    isTrusted: (clientId) => this.isTrusted(clientId),
    requestApproval: (request, signal) => this.requestApproval(request, signal),
  };

  constructor(private readonly host: PairingControllerHost) {}

  /** Desktop side of QR-only pairing: show a short-lived address and code. */
  async openQr(): Promise<void> {
    if (this.qrBusy) return;
    this.qrBusy = true;
    try {
      await this.openQrInternal();
    } catch (error) {
      this.host.reportError("show pairing QR", error);
    } finally {
      this.qrBusy = false;
    }
  }

  clearCode(closeModal: boolean): void {
    if (this.codeTimer !== undefined) {
      window.clearTimeout(this.codeTimer);
      this.codeTimer = undefined;
    }
    const settings = this.host.getSettings();
    settings.syncCode = "";
    settings.syncCodeIssuedAt = 0;
    settings.syncCodeExpiresAt = Date.now();
    void this.host.saveSettings().catch((error) => this.host.reportSettingsError(error));
    if (closeModal && this.qrModal) {
      const modal = this.qrModal;
      this.qrModal = null;
      modal.close();
    }
  }

  /** Invalidates queued/visible approval prompts without clearing the QR code. */
  cancelApprovals(): void {
    this.generation++;
    const modal = this.activeModal;
    this.activeModal = null;
    if (!modal) return;
    try { modal.close(); } catch {}
  }

  dispose(): void {
    if (this.codeTimer !== undefined) {
      window.clearTimeout(this.codeTimer);
      this.codeTimer = undefined;
    }
    this.cancelApprovals();
  }

  private isTrusted(clientId: string): boolean {
    const settings = this.host.getSettings();
    return !settings.blockedDevices.includes(clientId) &&
      settings.pairedDevices.some(
        (device) => device.clientId === clientId &&
          (!!device.permanentKey ||
            !device.approvedAt ||
            !isSyncCodeExpired({ ...settings, syncCodeExpiresAt: device.approvedAt + 2 * 60 * 60 * 1000 })),
      );
  }

  private async openQrInternal(): Promise<void> {
    const host = selectLanAddress();
    this.host.debugLog(`openPairingQr host=${host ?? "none"}`);
    if (!host) {
      new Notice(t("pair.noAddress"));
      return;
    }
    this.clearCode(true);
    const code = generatePairingCode();
    const settings = this.host.getSettings();
    settings.syncCode = code;
    settings.syncCodeIssuedAt = Date.now();
    settings.syncCodeExpiresAt = Date.now() + PAIRING_TTL_MS;
    await this.host.saveSettings();
    try {
      await this.host.ensureLanStarted();
    } catch (error) {
      this.clearCode(true);
      this.host.reportError("start LAN server for QR pairing", error);
      return;
    }
    this.host.resetLanAuthRateLimit();
    const port = this.host.lanPort() ?? 0;
    if (!port) {
      this.clearCode(true);
      new Notice(t("pair.notListening"));
      return;
    }
    const device = resolvedDeviceName(settings.deviceName);
    const url = createPairingUrl(host, port, device, code);
    this.host.debugLog(`pairing QR ready host=${host} port=${port} device=${device} codeLength=${code.length}`);
    let modal: PairingQrModal;
    modal = new PairingQrModal(this.host.app, url, host, port, device, () => {
      if (this.qrModal === modal) {
        // Keep the one-time code alive until its TTL even if the user closes
        // the window; a screenshot or a slow scan must still be able to pair.
        this.qrModal = null;
      }
    });
    this.qrModal = modal;
    modal.open();
    this.codeTimer = window.setTimeout(() => {
      this.clearCode(true);
      new Notice(t("pair.expiredShort"));
    }, PAIRING_TTL_MS);
  }

  private requestApproval(request: PairingRequest, signal?: AbortSignal): Promise<boolean> {
    this.host.debugLog(
      `approval request client=${request.clientId} device=${request.deviceName} host=${request.host} trusted=${this.isTrusted(request.clientId)}`,
    );
    if (!this.host.acceptsPairings() || signal?.aborted) return Promise.resolve(false);
    if (this.isTrusted(request.clientId)) return Promise.resolve(true);
    // The approval modal must be visible. Obsidian keeps the QR modal on top
    // of a second modal, which made the phone wait on a prompt the user could
    // not see. Closing the QR window keeps the temporary code valid (the
    // onClosed callback deliberately does not clear it) and surfaces approval.
    const qrModal = this.qrModal;
    this.qrModal = null;
    qrModal?.close();
    const generation = this.generation;
    const next = this.queue.then(
      () => this.showApproval(request, generation, signal),
      () => this.showApproval(request, generation, signal),
    );
    this.queue = next.catch(() => false);
    return next;
  }

  private showApproval(
    request: PairingRequest,
    generation: number,
    signal?: AbortSignal,
  ): Promise<boolean> {
    if (
      !this.host.acceptsPairings() ||
      signal?.aborted ||
      generation !== this.generation
    ) {
      return Promise.resolve(false);
    }
    return new Promise((resolve) => {
      let modal: PairingApprovalModal;
      const abort = () => {
        if (this.activeModal === modal) this.activeModal = null;
        try { modal.close(); } catch {}
        resolve(false);
      };
      modal = new PairingApprovalModal(this.host.app, request, async (approved) => {
        signal?.removeEventListener("abort", abort);
        if (this.activeModal === modal) this.activeModal = null;
        const accepted = approved &&
          this.host.acceptsPairings() &&
          !signal?.aborted &&
          generation === this.generation;
        this.host.debugLog(`approval result approved=${approved} accepted=${accepted}`);
        if (accepted) {
          const settings = this.host.getSettings();
          const previousDevices = settings.pairedDevices;
          settings.pairedDevices = [
            ...settings.pairedDevices.filter((device) => device.clientId !== request.clientId),
            {
              clientId: request.clientId,
              deviceName: request.deviceName,
              host: request.host,
              approvedAt: Date.now(),
            },
          ];
          try {
            await this.host.flushSettings();
            new Notice(t("pair.deviceApproved"));
          } catch (error) {
            settings.pairedDevices = previousDevices;
            this.host.reportError("save paired device", error);
            resolve(false);
            return;
          }
        }
        resolve(accepted);
      });
      this.activeModal = modal;
      signal?.addEventListener("abort", abort, { once: true });
      modal.open();
    });
  }
}
