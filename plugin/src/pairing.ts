import { App, Modal, Notice, Setting } from "obsidian";
import QRCode from "qrcode/lib/browser";
import { t } from "./i18n.js";
import type { PairingRequest } from "./lanServer.js";

export const PAIRING_TTL_MS = 5 * 60 * 1000;

export class PairingApprovalModal extends Modal {
  private settled = false;

  constructor(
    app: App,
    private readonly request: PairingRequest,
    private readonly onDecision: (approved: boolean) => void,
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
        button.setButtonText(t("pair.deny")).onClick(() => this.finish(false)),
      )
      .addButton((button) =>
        button
          .setButtonText(t("pair.approve"))
          .setCta()
          .onClick(() => this.finish(true)),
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
export class PairingQrModal extends Modal {
  private closed = false;

  constructor(
    app: App,
    private readonly url: string,
    private readonly host: string,
    private readonly port: number,
    private readonly device: string,
    private readonly onClosed: () => void,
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
    contentEl.createEl("p", { text: t("pair.instructions") });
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
      }),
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
