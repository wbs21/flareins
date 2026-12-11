import { randomBytes } from "node:crypto";

export function generatePairingCode(): string {
  return `qr-${randomBytes(18).toString("base64url")}`;
}

export function createPairingUrl(host: string, port: number, name: string, code: string): string {
  const query = new URLSearchParams({
    v: "1",
    host,
    port: String(port),
    name,
    code,
  });
  return `flareins://pair?${query.toString()}`;
}
