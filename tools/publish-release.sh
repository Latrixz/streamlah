#!/bin/sh
# The GitHub release for AppVersion.kt's version: dist/v<version>/ (tools/release.sh), its screenshots
# and NOTES.md. Marked latest: that is what the app's updater and StreamLah Assistant read. Its files go to
# streamlah-get's R2 too (get/), where they are downloaded from.
#   sh tools/publish-release.sh
set -eu
cd "$(dirname "$0")/.."
V=$(sed -n 's/.*APP_VERSION = "\([^"]*\)".*/\1/p' shared/src/commonMain/kotlin/AppVersion.kt)
D="dist/v$V"
[ -f "$D/NOTES.md" ] || { echo "write $D/NOTES.md first" >&2; exit 1; }
# Android's APKs are GitHub's own, built from the published commit and attested (.github/workflows/android.yml, issue 13),
# in place of those built here; signed with the same key, which is checked. ANDROID_CI=0 keeps the ones built here.
if [ "${ANDROID_CI:-1}" != 0 ] && ls "$D"/streamlah-android-*.apk >/dev/null 2>&1; then
  git fetch -q https://github.com/Latrixz/streamlah.git main
  C=$(git rev-parse FETCH_HEAD)
  [ "$(git rev-parse FETCH_HEAD^{tree})" = "$(git rev-parse HEAD^{tree})" ] || { echo "GitHub's main isn't this commit: sh tools/publish.sh first" >&2; exit 1; }
  AT=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  gh workflow run android.yml --repo Latrixz/streamlah --ref main -f version="$V" -f commit="$C"
  RUN=""; i=0
  while [ -z "$RUN" ] && [ $i -lt 30 ]; do
    sleep 4; i=$((i + 1))
    RUN=$(gh run list --repo Latrixz/streamlah --workflow android.yml --limit 10 --json databaseId,displayTitle,createdAt -q "[.[] | select(.displayTitle == \"Android $V\" and .createdAt >= \"$AT\")][0].databaseId // empty")
  done
  [ -n "$RUN" ] || { echo "the Android build didn't start on GitHub" >&2; exit 1; }
  echo "Android on GitHub: https://github.com/Latrixz/streamlah/actions/runs/$RUN"
  gh run watch "$RUN" --repo Latrixz/streamlah --exit-status --interval 30 >/dev/null || { echo "the Android build failed on GitHub (ANDROID_CI=0 uses the ones built here)" >&2; exit 1; }
  T=$(mktemp -d); gh run download "$RUN" --repo Latrixz/streamlah -n apks -D "$T"
  for s in "${ANDROID_HOME:-$HOME/Library/Android/sdk}"/build-tools/*/apksigner; do SIGNER=$s; done
  cert() { "$SIGNER" verify --print-certs "$1" | grep -m1 'certificate SHA-256 digest'; }
  for f in "$T"/streamlah-android-*.apk; do
    n=$(basename "$f"); [ -f "$D/$n" ] || { echo "GitHub made $n, which isn't here" >&2; exit 1; }
    [ -n "$(cert "$f")" ] && [ "$(cert "$f")" = "$(cert "$D/$n")" ] || { echo "$n from GitHub isn't signed with Streamlah's key" >&2; exit 1; }
    gh attestation verify "$f" --repo Latrixz/streamlah >/dev/null
    mv "$f" "$D/$n"
  done
  rm -rf "$T"
  (cd "$D" && shasum -a 256 streamlah-* > SHA256SUMS.txt)
fi
# What Android's app downloads instead of carrying it (AndroidParts.kt): there, and whole, before the app that asks for it.
PARTS=$(sed -n 's/.*const val TAG = "\(v[^"]*\)".*/\1/p' shared/src/androidMain/kotlin/AndroidParts.kt)
W=$(mktemp -d); gh release download "$PARTS" --repo Latrixz/streamlah -D "$W" || { echo "Android's parts ($PARTS, tools/torrserver-pack.sh) aren't published" >&2; exit 1; }
for f in "$W"/*; do grep -q "$(shasum -a 256 "$f" | cut -d' ' -f1)" shared/src/androidMain/kotlin/AndroidParts.kt || { echo "$(basename "$f") of $PARTS isn't the one the app asks for" >&2; exit 1; }; done
[ "$(ls "$W" | wc -l)" -eq "$(grep -cE '"[0-9a-f]{64}"' shared/src/androidMain/kotlin/AndroidParts.kt)" ] || { echo "some of $PARTS is missing" >&2; exit 1; }
rm -rf "$W"
TITLE="Streamlah $(echo "$V" | sed 's/-beta\./ beta /; s/-rc\./ RC /')"
# Screenshots only where the release has some (a fixes-only one may not).
set -- "$D"/streamlah-* "$D"/SHA256SUMS.txt
for f in "$D"/screenshot-*; do [ -e "$f" ] && set -- "$@" "$f"; done
gh release create "v$V" --repo Latrixz/streamlah --title "$TITLE" --notes-file "$D/NOTES.md" --latest --target main "$@"
# An upload can fail without stopping gh: each file is checked, and any missing one sent again.
for f in "$@"; do
  n=$(basename "$f")
  gh release view "v$V" --repo Latrixz/streamlah --json assets -q ".assets[].name" | grep -qx "$n" || gh release upload "v$V" "$f" --repo Latrixz/streamlah --clobber
done
gh release view "v$V" --repo Latrixz/streamlah --json assets -q '.assets[] | "\(.name) \(.state)"'
# StreamLah's own copy of the files (get/, streamlah-get), where the app and the links download from: quicker than
# GitHub's, which it sends on to for a file it lacks, so a failure here only leaves GitHub's. The last two releases are
# kept there (about 3.5 GB, under R2's free 10 GB): the third newest's files go. Only the app's releases are counted: test
# builds and Android's mpv (v…-mpv…, which the app downloads by its tag and is kept) are pre-releases.
for f in "$@"; do
  (cd get && npx wrangler r2 object put "streamlah-downloads/v$V/$(basename "$f")" --file "../$f" --remote >/dev/null) || echo "not on streamlah-get: $(basename "$f") (GitHub's copy is used)" >&2
done
# Every older release there goes, not only the third newest: one left behind once (1.0.0 and 1.1.0 were, 3 GB) stayed for
# good. What the bucket holds is asked of Cloudflare (wrangler can't list), so only files that are there are deleted.
OLDS=$(gh release list --repo Latrixz/streamlah --exclude-pre-releases --limit 100 --json tagName,createdAt -q 'sort_by(.createdAt) | reverse | .[2:][].tagName')
TOKEN=$(cd get && npx wrangler auth token 2>/dev/null | grep -v '^$' | tail -1)
ACCOUNT=$(cd get && npx wrangler whoami 2>/dev/null | grep -oE '[0-9a-f]{32}' | head -1)
curl -s -H "Authorization: Bearer $TOKEN" "https://api.cloudflare.com/client/v4/accounts/$ACCOUNT/r2/buckets/streamlah-downloads/objects?per_page=1000" |
  OLDS="$OLDS" python3 -c 'import json,os,sys; old=set(os.environ["OLDS"].split()); [print(o["key"]) for o in json.load(sys.stdin).get("result", []) if o["key"].split("/")[0] in old]' |
  while read -r key; do (cd get && npx wrangler r2 object delete "streamlah-downloads/$key" --remote >/dev/null 2>&1) && echo "off streamlah-get: $key" || true; done
# The notes as Discord messages, beside NOTES.md: one, or several cut between sections when long.
python3 tools/discord.py "$D/NOTES.md"
