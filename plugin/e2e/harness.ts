import fs from "node:fs";
import { LanServer } from "../src/lanServer.js";

/**
 * Local end-to-end harness: starts the real LanServer against a temp vault.
 * Run: npx esbuild e2e/harness.ts --bundle --platform=node --format=esm --outfile=/tmp/flareins-e2e-server.mjs && node /tmp/flareins-e2e-server.mjs
 */
const vault = process.env.FLAREINS_E2E_VAULT ?? "/tmp/flareins-e2e-vault";
fs.mkdirSync(`${vault}/journals`, { recursive: true });
fs.mkdirSync(`${vault}/attachments`, { recursive: true });
fs.writeFileSync(
  `${vault}/journals/2026-11-29.md`,
  "---\ntags: [journal]\ncreated: 2026-11-29\n---\n- 端到端测试闪念 #e2e created:: 2026-11-29T15:00 ^abc123\n"
);
fs.writeFileSync(
  `${vault}/attachments/e2e-attachment.txt`,
  "attachment from desktop\n"
);

const lan = new LanServer({
  port: Number(process.env.FLAREINS_E2E_PORT ?? 18181),
  syncCode: process.env.FLAREINS_E2E_CODE ?? "secret-code",
  deviceName: process.env.FLAREINS_E2E_NAME,
  vaultRoot: vault,
  pairing: {
    isTrusted: () => true,
    requestApproval: async () => true,
  },
  onChange: (s) => console.log("[server]", s),
});

await lan.start();
console.log("[server] READY files=", lan.fileCount);
setInterval(() => {}, 60_000);
