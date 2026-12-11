/** Recovery store limits shared by the store, its entries and maintenance. */
export const RECOVERY_ID_PATTERN = /^\d+_[a-f0-9]{8}$/;
export const RECOVERY_RETENTION_MS = 7 * 24 * 60 * 60 * 1000;
export const MAX_RECOVERY_PAGE = 20;
export const MAX_RECOVERY_SNAPSHOT_BYTES = 2 * 1024 * 1024;
export const MAX_RECOVERY_PATHS = 256;
export const MAX_RECOVERY_TOTAL_BYTES = 256 * 1024 * 1024;

/** True for a `<id>.md` snapshot filename; metadata JSON files do not qualify. */
export function isRecoverySnapshotName(name: string): boolean {
  return name.endsWith(".md") && RECOVERY_ID_PATTERN.test(name.slice(0, -".md".length));
}
