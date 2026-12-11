import { DEFAULT_SETTINGS, type FlareInsSettings } from "./settingsSchema.js";
import { isValidPermanentKey } from "./protocol.js";

/**
 * Repairs and bounds whatever `loadData()` returned. Obsidian hands back raw
 * JSON, so every field is checked here instead of trusting the file on disk.
 */
export function normalizeSettings(raw: unknown): FlareInsSettings {
  const { port: _legacyPort, ...loaded } =
    (raw ?? {}) as Partial<FlareInsSettings> & { port?: unknown };
  const settings: FlareInsSettings = { ...DEFAULT_SETTINGS, ...loaded };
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
  settings.syncCodeIssuedAt = Number.isFinite(settings.syncCodeIssuedAt) ? settings.syncCodeIssuedAt : 0;
  settings.syncCodeExpiresAt = Number.isFinite(settings.syncCodeExpiresAt) ? settings.syncCodeExpiresAt : 0;
  settings.lanPort = Number.isInteger(settings.lanPort) && settings.lanPort > 0 && settings.lanPort <= 65535
    ? settings.lanPort
    : 0;
  settings.blockedDevices = Array.isArray(settings.blockedDevices)
    ? settings.blockedDevices.filter((id): id is string => typeof id === "string" && id.length > 0)
    : [];
  return settings;
}

export interface SettingsStoreHost {
  loadData(): Promise<unknown>;
  saveData(data: FlareInsSettings): Promise<void>;
  /** Restart the LAN server after the settings were persisted. */
  restartLan?(): Promise<void>;
  onError(error: unknown): void;
}

/**
 * Owns the plugin settings lifecycle: load/normalize, coalesced writes and the
 * optional LAN restart that follows a save. Persists take a snapshot and run
 * strictly one after another, so an older write can never land last.
 */
export class SettingsStore {
  private value: FlareInsSettings = normalizeSettings(undefined);
  private timer: ReturnType<typeof setTimeout> | undefined;
  private pendingRestart = false;
  private persistQueue: Promise<void> = Promise.resolve();

  constructor(
    private readonly host: SettingsStoreHost,
    private readonly delayMs = 500,
  ) {}

  get settings(): FlareInsSettings {
    return this.value;
  }

  async load(): Promise<void> {
    this.value = normalizeSettings(await this.host.loadData());
  }

  /** Debounced save; repeated calls within the delay collapse into one write. */
  scheduleSave(restartLan = false): void {
    this.pendingRestart = this.pendingRestart || restartLan;
    if (this.timer !== undefined) clearTimeout(this.timer);
    this.timer = setTimeout(() => {
      this.timer = undefined;
      const shouldRestart = this.pendingRestart;
      this.pendingRestart = false;
      void this.save(shouldRestart).catch((error) => this.host.onError(error));
    }, this.delayMs);
  }

  async save(restartLan = false): Promise<void> {
    if (restartLan && this.timer !== undefined) {
      clearTimeout(this.timer);
      this.timer = undefined;
      this.pendingRestart = false;
    }
    await this.flush();
    if (restartLan) await this.host.restartLan?.();
  }

  /** Writes the current snapshot even when a debounce is still pending. */
  flush(): Promise<void> {
    const snapshot = this.snapshot();
    const save = this.persistQueue.then(
      () => this.host.saveData(snapshot),
      () => this.host.saveData(snapshot),
    );
    this.persistQueue = save.catch(() => undefined);
    return save;
  }

  /** Cancels timers on unload; callers still flush explicitly when they care. */
  dispose(): void {
    if (this.timer !== undefined) clearTimeout(this.timer);
    this.timer = undefined;
    this.pendingRestart = false;
  }

  private snapshot(): FlareInsSettings {
    return {
      ...this.value,
      pairedDevices: this.value.pairedDevices.map((device) => ({ ...device })),
      blockedDevices: [...this.value.blockedDevices],
    };
  }
}
