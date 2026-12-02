#!/bin/sh
# The GitHub release for AppVersion.kt's version: dist/v<version>/ (tools/release.sh), its screenshots
# and NOTES.md. Marked latest: that is what the app's updater and StreamLah Assistant read.
#   sh tools/publish-release.sh
set -eu
cd "$(dirname "$0")/.."
V=$(sed -n 's/.*APP_VERSION = "\([^"]*\)".*/\1/p' shared/src/commonMain/kotlin/AppVersion.kt)
D="dist/v$V"
[ -f "$D/NOTES.md" ] || { echo "write $D/NOTES.md first" >&2; exit 1; }
TITLE="StreamLah $(echo "$V" | sed 's/-beta\./ beta /; s/-rc\./ RC /')"
gh release create "v$V" --repo Latrixz/streamlah --title "$TITLE" --notes-file "$D/NOTES.md" --latest --target main \
  "$D"/streamlah-* "$D"/screenshot-* "$D"/SHA256SUMS.txt
