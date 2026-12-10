import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { LanServer } from "../src/lanServer.js";

const vaultRoot = process.env.FLAREINS_DEVICE_VAULT
  ?? fs.mkdtempSync(path.join(os.tmpdir(), "flareins-device-lan-"));
fs.mkdirSync(path.join(vaultRoot, "journals"), { recursive: true });
fs.writeFileSync(
  path.join(vaultRoot, "journals/device-desktop.md"),
  "---\ntags: [journal]\n---\ndesktop-device-marker-20261203\n",
);

const server = new LanServer({
  port: Number(process.env.FLAREINS_DEVICE_PORT ?? 18190),
  discoveryPort: 53319,
  syncCode: process.env.FLAREINS_DEVICE_CODE ?? "devicelan4826",
  vaultRoot,
  deviceName: "FlareIns Device Test",
  pairing: {
    isTrusted: () => true,
    requestApproval: async () => true,
  },
  onChange: (status) => console.log(`[status] ${status}`),
});

await server.start();
console.log(JSON.stringify({ vaultRoot, port: server.port }));

const stop = async () => {
  await server.stop();
  process.exit(0);
};
process.on("SIGINT", () => void stop());
process.on("SIGTERM", () => void stop());
await new Promise(() => undefined);
