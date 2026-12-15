#!/bin/sh
# Bundles what Vega's providers are written against into the app's files/vega.js (cheerio, MIT), and what makes a
# provider's modules ready as it is installed into files/vega-tidy.js (acorn, MIT); their versions in package.json.
# Run after changing entry.js, tidy.js or package.json.
set -e
here=$(cd "$(dirname "$0")" && pwd)
cd "$here"
[ -d node_modules ] || npm ci --no-audit --no-fund
out="$here/../../shared/src/commonMain/composeResources/files/vega.js"
{
  echo "// What Vega's providers are written against: tools/vega/entry.js, with cheerio (MIT)."
  echo "// Made by tools/vega/build.sh; not edited by hand."
  ./node_modules/.bin/esbuild entry.js --bundle --format=iife --platform=browser --target=es2020 --minify --legal-comments=none
} > "$out"
echo "$out: $(wc -c < "$out") bytes"
tidy="$here/../../shared/src/commonMain/composeResources/files/vega-tidy.js"
{
  echo "// What makes a Vega provider's modules ready for QuickJS as it is installed: tools/vega/tidy.js, with acorn (MIT)."
  echo "// Made by tools/vega/build.sh; not edited by hand."
  ./node_modules/.bin/esbuild tidy.js --bundle --format=iife --platform=browser --target=es2020 --minify --legal-comments=none
} > "$tidy"
echo "$tidy: $(wc -c < "$tidy") bytes"
