import { Notice, PluginSettingTab, Setting } from "obsidian";
import type { App, Plugin } from "obsidian";
import { t } from "./i18n.js";

import {
  DEFAULT_SETTINGS,
  isSyncCodeExpired,
  type FlareInsSettings,
  type PairedDevice,
} from "./settingsSchema.js";

export {
  DEFAULT_SETTINGS,
  isSyncCodeExpired,
  type FlareInsSettings,
  type PairedDevice,
} from "./settingsSchema.js";

/** Narrow contract between the settings UI and the plugin composition root. */
export interface FlareInsSettingsHost {
  readonly app: App;
  getSettings(): FlareInsSettings;
  openPairingQr(): Promise<void>;
  scheduleSettingsSave(restartLan?: boolean): void;
  saveSettings(restartLan?: boolean): Promise<void>;
  refreshExcalidrawPreviews(): Promise<void>;
  lanStatus(): string;
  onStatusChange(listener: (status: string) => void): () => void;
}

export class FlareInsSettingTab extends PluginSettingTab {
  private removeStatusListener: (() => void) | undefined;

  constructor(plugin: Plugin, private readonly host: FlareInsSettingsHost) {
    super(host.app, plugin);
  }

  display(): void {
    const { containerEl } = this;
    const settings = this.host.getSettings();
    this.removeStatusListener?.();
    this.removeStatusListener = undefined;
    containerEl.empty();

    new Setting(containerEl)
      .setName(t("settings.pairPhone"))
      .setDesc(t("settings.pairDesc"))
      .addButton((button) =>
        button
          .setButtonText(t("settings.showQr"))
          .setCta()
          .onClick(() => void this.host.openPairingQr())
      );

    new Setting(containerEl)
      .setName(t("settings.deviceName"))
      .setDesc(t("settings.deviceNameDesc"))
      .addText((text) =>
        text
          .setPlaceholder(t("settings.hostname"))
          .setValue(settings.deviceName)
          .onChange((value) => {
            settings.deviceName = value;
            this.host.scheduleSettingsSave(true);
          })
      );

    new Setting(containerEl)
      .setName(t("settings.autoStart"))
      .setDesc(t("settings.autoStartDesc"))
      .addToggle((toggle) =>
        toggle.setValue(settings.autoStart).onChange(async (value) => {
          settings.autoStart = value;
          await this.host.saveSettings();
        })
      );

    new Setting(containerEl)
      .setName(t("settings.history"))
      .setDesc(t("settings.historyDesc"))
      .addToggle((toggle) =>
        toggle.setValue(settings.syncRecoveryHistory).onChange(async (value) => {
          settings.syncRecoveryHistory = value;
          await this.host.saveSettings(true);
        })
      );

    new Setting(containerEl)
      .setName(t("settings.excalidraw"))
      .setDesc(t("settings.excalidrawDesc"))
      .addToggle((toggle) =>
        toggle.setValue(settings.generateExcalidrawPreviews).onChange(async (value) => {
          settings.generateExcalidrawPreviews = value;
          await this.host.saveSettings();
          if (value) void this.host.refreshExcalidrawPreviews();
        })
      );

    if (settings.pairedDevices.length > 0) {
      new Setting(containerEl)
        .setName(t("settings.pairedDevices"))
        .setDesc(t("settings.pairedCount", { count: settings.pairedDevices.length }));
      for (const device of settings.pairedDevices) {
        new Setting(containerEl)
          .setName(device.deviceName)
          .setDesc(device.host)
          .addButton((button) =>
            button
              .setButtonText(t("settings.remove"))
              .setWarning()
              .onClick(async () => {
                const previousDevices = settings.pairedDevices.map((item) => ({ ...item }));
                const previousBlocked = [...settings.blockedDevices];
                settings.pairedDevices = settings.pairedDevices
                  .filter((item) => item.clientId !== device.clientId);
                settings.blockedDevices = [...previousBlocked, device.clientId];
                try {
                  await this.host.saveSettings(true);
                  this.display();
                } catch (error) {
                  settings.pairedDevices = previousDevices;
                  settings.blockedDevices = previousBlocked;
                  new Notice(`FlareIns: failed to save paired devices: ${String((error as Error).message ?? error)}`);
                }
              })
          );
      }
    }

    if (settings.blockedDevices.length > 0) {
      new Setting(containerEl)
        .setName(t("settings.blockedDevices"))
        .setDesc(t("settings.blockedDesc"));
      for (const id of [...settings.blockedDevices]) {
        new Setting(containerEl).setName(id).addButton((button) =>
          button.setButtonText(t("settings.unblock")).onClick(async () => {
            const previousBlocked = [...settings.blockedDevices];
            settings.blockedDevices = settings.blockedDevices
              .filter((item) => item !== id);
            try {
              await this.host.saveSettings(true);
              this.display();
            } catch (error) {
              settings.blockedDevices = previousBlocked;
              new Notice(`FlareIns: failed to save blocked devices: ${String((error as Error).message ?? error)}`);
            }
          })
        );
      }
    }

    const status = new Setting(containerEl).setName(t("settings.status")).setDesc(this.host.lanStatus());
    this.removeStatusListener = this.host.onStatusChange((value) => status.setDesc(value));
  }

  hide(): void {
    this.removeStatusListener?.();
    this.removeStatusListener = undefined;
    super.hide();
  }
}
