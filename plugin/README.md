# FlareIns Companion

> This is the canonical plugin source for this repository. Future plugin changes
> are made here; `npm run build` regenerates `main.js` and the Windows bundle.

FlareIns Companion is the desktop side of FlareIns LAN synchronization for Obsidian.
It contains only the encrypted synchronization service. Search is intentionally
disabled in this plugin; search remains a mobile-local responsibility.

## Features

- Bonjour/mDNS and LocalSend-style UDP device discovery
- QR-only pairing: the desktop shows a 5-minute code, the phone scans it
- A remembered LAN port, with an OS-assigned free port as fallback
- Per-address authentication rate limiting and trusted-device confirmation
- HKDF-SHA256 session keys and AES-256-GCM framed messages
- Markdown file list, hash comparison and incremental transfer
- Bidirectional upload/download with baseline hash checks
- Heartbeat keepalive and file-level resume after disconnects
- Attachment synchronization under `attachments/`
- Attachment upload/delete requires the `attachments-v1` capability and encoding must match the target file type
- Single-file transfer is capped at 64 MB; vault scanning and transfer reads use async filesystem I/O
- Visible conflict copies instead of silent overwrites
- Deletion backups under the hidden `.flareins/sync-trash/` directory
- Local-only operation with no account or cloud service

## QR pairing

1. Open **Settings → FlareIns Companion → Show pairing QR**.
2. The plugin picks a private LAN address, starts the server if needed, and
   generates a short-lived pairing code.
3. In FlareIns on the phone: **Notes → Notes sync → Scan QR**.
4. After a successful pairing the temporary code is cleared. The phone keeps a
   per-device permanent key and reconnects automatically on the same LAN.

The QR contains `flareins://pair?v=1&host=…&port=…&name=…&code=…`. The code is
valid for five minutes and is never the long-term credential. Devices paired
before this change keep their permanent keys.

## Protocol

| Item | Value |
| --- | --- |
| Service type | `_flareins._tcp` |
| Key derivation | HKDF-SHA256(temporary QR code or permanent key, salt=`flareins-lan-v1`, info=`session-key`, 32B) |
| Encryption | AES-256-GCM frames with a 4-byte big-endian length prefix |
| Messaging | hello / helloResponse / pairRequest / pairResult / ping / pong / requestFileList / fileList / fileRequest / fileContent / fileUpload / fileDelete / error |
| Replay protection | `replay-v1`: per-connection nonces plus direction/sequence-bound AAD |
| Large vaults | `paged-list-v1`: `requestFileListPaged` pages with a short-lived snapshot cursor |
| Attachments | `attachments/` files are included when the client advertises `attachments-v1` |
| QR payload | `flareins://pair?v=1&host=<private IPv4>&port=<port>&name=<device>&code=<temporary code>` |

## Versioning

The Android app and this plugin follow the same bump rule: small changes add
`0.0.1` (patch), larger changes add `0.1` (minor). Keep `manifest.json`,
`package.json`, `package-lock.json` and `versions.json` in sync on every plugin
release. The two components may have different current versions, but each change
bumps both by the same amount so the numbers cannot be confused.

## Build

```bash
npm install
npm run build
```

Copy `main.js`, `manifest.json` and `versions.json` into:

```text
<vault>/.obsidian/plugins/flareins-companion/
```

Then enable **FlareIns Companion** under Community plugins.

`npm run build` also produces a platform-neutral bundle named
`flareins-companion-<version>.zip` in this directory; macOS and Windows use the
same files.

## End-to-end checks

```bash
npx esbuild e2e/binary-sync.ts --bundle --platform=node --format=esm --outfile=/tmp/binary-e2e.mjs
node /tmp/binary-e2e.mjs

npx esbuild e2e/mdns-test.ts --bundle --platform=node --format=esm --outfile=/tmp/mdns-test.mjs
node /tmp/mdns-test.mjs
```

The binary synchronization test covers handshake rejection, heartbeat, two-way
upload, conflict-copy creation, atomic deletion, attachment transfer and older
clients that do not declare the new capabilities.

For a phone test on the same Wi-Fi network, start a standalone desktop peer:

```bash
npm run device:server
```

Use connection code `devicelan4826` on the phone. The harness prints its
temporary vault path and accepts the first phone without an Obsidian modal.

## Current scope

- Search is intentionally not part of this plugin; all `query` messages are rejected.
- The plugin exposes no search API, index process or native search binary.
- Unknown devices require explicit approval in Obsidian and are persisted in the trusted-device list.
- Five failed authentication attempts within five minutes block the source address for 60 seconds.
- mDNS/UDP discovery failures are reported in server status; reconnecting discovers the newly assigned port automatically.
- Discovery advertises only the live short-lived code tag; permanent keys are never broadcast.
- Large vault manifests are paged with a 60-second server snapshot cursor.
- Replay protection uses per-connection nonces plus direction/sequence-bound AAD.
- Recovery history is limited to 20 snapshots per path, 256 paths and 256 MiB in total, retained for seven days.
- Excalidraw preview generation bounds compressed input, output size, element count and total points; LZString output is capped while decompressing.
- `isDesktopOnly: true`
