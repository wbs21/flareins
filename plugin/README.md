# FlareIns

> This is the canonical plugin source for this repository. Future plugin changes
> are made here; `npm run build` regenerates `main.js` and the Windows bundle.

FlareIns is the desktop side of FlareIns for Obsidian. It contains the encrypted
full-vault LAN sync service and native Tasks, Check-ins and Accounting views.
Search stays on the phone; the plugin intentionally rejects search messages.

Architecture and module boundaries are documented in
[`docs/flareins/plugin-architecture.md`](../docs/flareins/plugin-architecture.md).

## Features

- Bonjour/mDNS and LocalSend-style UDP device discovery
- QR-only pairing: the desktop shows a 5-minute code, the phone scans it
- A remembered LAN port, with an OS-assigned free port as fallback
- Per-address authentication rate limiting and trusted-device confirmation
- HKDF-SHA256 session keys and AES-256-GCM framed messages
- Full-vault file sync, not just Markdown
- Task, check-in and accounting record merges with stable ids
- Shared record tombstones, first-sync confirmation and deterministic conflict handling
- Native Tasks, Check-ins and Accounting views in the Obsidian sidebar
- Heartbeat keepalive and file-level resume after disconnects
- Text transfer for Markdown, Org and JSON; binary attachments when enabled
- Hidden conflict copies under `.flareins/conflicts/`
- Deletion backups under the hidden `.flareins/sync-trash/` directory
- Local-only operation with no account or cloud service

## QR pairing

1. Open **Settings → FlareIns → Show pairing QR**.
2. The plugin picks a private LAN address, starts the server if needed, and
   generates a short-lived pairing code.
3. In FlareIns on the phone: **Notes → Notes sync → Scan QR**.
4. After a successful pairing the temporary code is cleared. The phone keeps a
   per-device permanent key and reconnects automatically on the same LAN.

The QR contains `flareins://pair?v=1&host=…&port=…&name=…&code=…`. The code is
valid for five minutes and is never the long-term credential. This 1.0 plugin
uses the `flareins-vault` id and intentionally does not migrate old companion
data.

## Protocol

| Item | Value |
| --- | --- |
| Service type | `_flareins._tcp` |
| Key derivation | HKDF-SHA256(temporary QR code or permanent key, salt=`flareins-lan-v1`, info=`session-key`, 32B) |
| Encryption | AES-256-GCM frames with a 4-byte big-endian length prefix |
| Messaging | hello / helloResponse / pairRequest / pairResult / ping / pong / requestFileList / fileList / fileRequest / fileContent / fileUpload / fileDelete / error |
| Replay protection | `replay-v1`: per-connection nonces plus direction/sequence-bound AAD |
| Large vaults | `paged-list-v1`: `requestFileListPaged` pages with a short-lived snapshot cursor |
| Attachments | non-text files are included when the client advertises `attachments-v1` |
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

Copy `main.js`, `manifest.json`, `versions.json` and `styles.css` into:

```text
<vault>/.obsidian/plugins/flareins-vault/
```

Then enable **FlareIns** under Community plugins.

`npm run build` also produces a platform-neutral bundle named
`flareins-vault-<version>.zip` in this directory; macOS and Windows use the
same files.

## End-to-end checks

```bash
npm test
```

`npm test` covers protocol vectors, binary sync, record merges, record-merge parity,
view data parsing and the existing mDNS/discovery/history checks.

For a phone test on the same Wi-Fi network, start a standalone desktop peer:

```bash
npm run device:server
```

Use connection code `devicelan4826` on the phone. The harness prints its
temporary vault path and accepts the first phone without an Obsidian modal.
For a real device test, run `adb reverse tcp:18190 tcp:18190` and point the
phone at `127.0.0.1:18190` when using a USB-connected test device.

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
