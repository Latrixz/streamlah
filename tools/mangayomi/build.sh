#!/bin/sh
# Bundles what Mangayomi's JavaScript extensions are written against into the app's files/mangayomi.js
# (MIT libraries: cheerio, @noble/ciphers; versions in package.json). Run after changing entry.js or package.json.
set -e
here=$(cd "$(dirname "$0")" && pwd)
cd "$here"
[ -d node_modules ] || npm ci --no-audit --no-fund
out="$here/../../shared/src/commonMain/composeResources/files/mangayomi.js"
{
  echo "// What Mangayomi's JavaScript extensions are written against: tools/mangayomi/entry.js, with cheerio and @noble/ciphers (MIT)."
  echo "// Made by tools/mangayomi/build.sh; not edited by hand."
  ./node_modules/.bin/esbuild entry.js --bundle --format=iife --platform=browser --target=es2020 --minify --legal-comments=none
} > "$out"
echo "$out: $(wc -c < "$out") bytes"
