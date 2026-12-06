import { Notice, PluginSettingTab, Setting } from "obsidian";
import type FlareInsPlugin from "../main.js";

export interface PairedDevice {
  clientId: string;
  deviceName: string;
  host: string;
  approvedAt: number;
  /** Assigned at first approval; makes discovery and trust survive code expiry. */
  permanentKey?: string;
}

export interface FlareInsSettings {
  deviceName: string;
  syncCode: string;
  autoStart: boolean;
  syncRecoveryHistory: boolean;
  generateExcalidrawPreviews: boolean;
  pairedDevices: PairedDevice[];
  /** Epoch millis; 0 means the code never expires (legacy installs). */
  syncCodeIssuedAt: number;
  syncCodeExpiresAt: number;
  /** Last TCP port the LAN server listened on; reused for reconnects. */
  lanPort: number;
  blockedDevices: string[];
}

export const DEFAULT_SETTINGS: FlareInsSettings = {
  deviceName: "",
  syncCode: "",
  autoStart: true,
  syncRecoveryHistory: false,
  generateExcalidrawPreviews: true,
  pairedDevices: [],
  syncCodeIssuedAt: 0,
  syncCodeExpiresAt: 0,
  lanPort: 0,
  blockedDevices: [],
};

export function isSyncCodeExpired(settings: FlareInsSettings, now = Date.now()): boolean {
  return settings.syncCodeExpiresAt > 0 && now >= settings.syncCodeExpiresAt;
}

export class FlareInsSettingTab extends PluginSettingTab {
  private removeStatusListener: (() => void) | undefined;

  constructor(private readonly plugin: FlareInsPlugin) {
    super(plugin.app, plugin);
  }

  display(): void {
    const { containerEl } = this;
    this.removeStatusListener?.();
    this.removeStatusListener = undefined;
    containerEl.empty();

    new Setting(containerEl)
      .setName("Pair a phone")
      .setDesc("Show a QR code. Scan it in FlareIns → Notes sync. The code expires in 2 minutes.")
      .addButton((button) =>
        button
          .setButtonText("Show pairing QR")
          .setCta()
          .onClick(() => void this.plugin.openPairingQr())
      );

    new Setting(containerEl)
      .setName("Device name")
      .setDesc("Name shown on the phone during nearby device discovery.")
      .addText((text) =>
        text
          .setPlaceholder("computer hostname")
          .setValue(this.plugin.settings.deviceName)
          .onChange((value) => {
            this.plugin.settings.deviceName = value;
            this.plugin.scheduleSettingsSave(true);
          })
      );

    new Setting(containerEl)
      .setName("Auto-start on load")
      .setDesc("Start the LAN server when Obsidian opens, including after QR pairing.")
      .addToggle((toggle) =>
        toggle.setValue(this.plugin.settings.autoStart).onChange(async (value) => {
          this.plugin.settings.autoStart = value;
          await this.plugin.saveSettings();
        })
      );

    new Setting(containerEl)
      .setName("Sync recovery history")
      .setDesc("Share bounded page snapshots with the paired phone. Takes effect on the next connection.")
      .addToggle((toggle) =>
        toggle.setValue(this.plugin.settings.syncRecoveryHistory).onChange(async (value) => {
          this.plugin.settings.syncRecoveryHistory = value;
          await this.plugin.saveSettings(true);
        })
      );

    new Setting(containerEl)
      .setName("Generate Excalidraw SVG previews")
      .setDesc("Store lightweight SVG previews under attachments/excalidraw-previews.")
      .addToggle((toggle) =>
        toggle.setValue(this.plugin.settings.generateExcalidrawPreviews).onChange(async (value) => {
          this.plugin.settings.generateExcalidrawPreviews = value;
          await this.plugin.saveSettings();
          if (value) void this.plugin.refreshExcalidrawPreviews();
        })
      );

    if (this.plugin.settings.pairedDevices.length > 0) {
      new Setting(containerEl)
        .setName("Paired devices")
        .setDesc(`${this.plugin.settings.pairedDevices.length} confirmed device(s)`);
      for (const device of this.plugin.settings.pairedDevices) {
        new Setting(containerEl)
          .setName(device.deviceName)
          .setDesc(device.host)
          .addButton((button) =>
            button
              .setButtonText("Remove")
              .setWarning()
              .onClick(async () => {
                const previousDevices = this.plugin.settings.pairedDevices;
                const previousBlocked = this.plugin.settings.blockedDevices;
                this.plugin.settings.pairedDevices = this.plugin.settings.pairedDevices
                  .filter((item) => item.clientId !== device.clientId);
                this.plugin.settings.blockedDevices = [...previousBlocked, device.clientId];
                try {
                  await this.plugin.saveSettings();
                  this.plugin.scheduleSettingsSave(true);
                  this.display();
                } catch (error) {
                  this.plugin.settings.pairedDevices = previousDevices;
                  this.plugin.settings.blockedDevices = previousBlocked;
                  new Notice(`FlareIns: failed to save paired devices: ${String((error as Error).message ?? error)}`);
                }
              })
          );
      }
    }

    if (this.plugin.settings.blockedDevices.length > 0) {
      new Setting(containerEl)
        .setName("Blocked devices")
        .setDesc("Removed devices must pair again with a new QR code.");
      for (const id of [...this.plugin.settings.blockedDevices]) {
        new Setting(containerEl).setName(id).addButton((button) =>
          button.setButtonText("Unblock").onClick(async () => {
            this.plugin.settings.blockedDevices = this.plugin.settings.blockedDevices
              .filter((item) => item !== id);
            await this.plugin.saveSettings();
            this.plugin.scheduleSettingsSave(true);
            this.display();
          })
        );
      }
    }

    const status = new Setting(containerEl).setName("Status").setDesc(this.plugin.lanStatus());
    this.removeStatusListener = this.plugin.onStatusChange((value) => status.setDesc(value));
  }

  hide(): void {
    this.removeStatusListener?.();
    this.removeStatusListener = undefined;
    super.hide();
  }
}
