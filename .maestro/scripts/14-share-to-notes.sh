#!/usr/bin/env bash
# Journey 14 (M6): Share-sheet intake into Notes.
#
# Seeds the debug vault, sends FlareIns to the background, fires a real Android
# ACTION_SEND intent at ShareReceiverActivity, and asserts the shared text lands
# in a new Markdown note under FlareIns/notes/ on disk. Tasks are never touched.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=lib-emulator.sh
source "$ROOT/scripts/lib-emulator.sh"

SHARED_TEXT="Shared from Maestro M6"

echo "== Journey 14: share-to-notes ($SERIAL, API $API) =="

run_maestro "$ROOT/subflows/launch-seeded.yaml"

# Background FlareIns so we exercise the real headless ShareReceiverActivity path
# (Theme.NoDisplay, no MainActivity foregrounded).
adb_emu shell input keyevent KEYCODE_HOME
sleep 1

adb_emu shell "am start \
  -a android.intent.action.SEND \
  -t text/plain \
  -n '$PKG/com.rrajath.grove.share.ShareReceiverActivity' \
  --es android.intent.extra.TEXT '$SHARED_TEXT'" >/dev/null

# Wait for ShareToNotes to create a Markdown note under FlareIns/notes/ on disk.
found=0
for _ in $(seq 1 30); do
  if adb_emu shell "grep -qF '$SHARED_TEXT' '$VAULT/FlareIns/notes/'*-shared.md" 2>/dev/null; then
    found=1
    break
  fi
  sleep 0.5
done
[ "$found" -eq 1 ] || die "shared text did not land in $VAULT/FlareIns/notes/*-shared.md within 15s"
echo "PASS: shared text written to a Notes Markdown file on disk"
echo "PASS: Journey 14 (share-to-notes)"
