#!/bin/sh
# Packs the Mac app into a DMG with the app, an arrow and an Applications shortcut, so installing is one drag.
# Signed ad hoc, like SkyStream: the first open needs "Open Anyway" (or: xattr -cr /Applications/StreamLah.app).
#   sh tools/mac-dmg.sh <StreamLah.app> <out.dmg>
set -eu
APP="$1"; OUT="$2"
cd "$(dirname "$0")/.."
DMGBUILD=".deps/dmgvenv/bin/dmgbuild"
[ -x "$DMGBUILD" ] || { python3 -m venv .deps/dmgvenv && .deps/dmgvenv/bin/pip -q install dmgbuild; }
BG=".deps/dmg-background.tiff"
[ -f "$BG" ] || swift tools/dmg/background.swift "$BG" >/dev/null
STAGE="$(mktemp -d)"; trap 'rm -rf "$STAGE"' EXIT
ditto "$APP" "$STAGE/StreamLah.app"
codesign --force --deep -s - "$STAGE/StreamLah.app"
rm -f "$OUT"
"$DMGBUILD" -s tools/dmg/settings.py -D app="$STAGE/StreamLah.app" -D background="$BG" -D icon=desktopApp/icons/icon.icns "StreamLah" "$OUT" >/dev/null
echo "made $OUT"
