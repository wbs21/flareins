import os from "node:os";

const DEVICE_PREFIX = "FlareIns on ";
const MAX_DNS_LABEL_BYTES = 63;

export function resolvedDeviceName(input?: string): string {
  const supplied = sanitizeDeviceName(input ?? "");
  const withoutPrefix = supplied.startsWith(DEVICE_PREFIX)
    ? supplied.slice(DEVICE_PREFIX.length)
    : supplied;
  const base = truncateUtf8(withoutPrefix.trim(), MAX_DNS_LABEL_BYTES - Buffer.byteLength(DEVICE_PREFIX)) ||
    truncateUtf8(sanitizeDeviceName(os.hostname().split(".")[0]), MAX_DNS_LABEL_BYTES - Buffer.byteLength(DEVICE_PREFIX)) ||
    "Computer";
  return `${DEVICE_PREFIX}${base}`;
}

function sanitizeDeviceName(value: string): string {
  return value
    .replace(/[.\u0000-\u001f\u007f]/g, "-")
    .replace(/\s+/g, " ")
    .trim();
}

function truncateUtf8(value: string, maxBytes: number): string {
  let result = "";
  let bytes = 0;
  for (const character of value) {
    const size = Buffer.byteLength(character);
    if (bytes + size > maxBytes) break;
    result += character;
    bytes += size;
  }
  return result;
}
