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
