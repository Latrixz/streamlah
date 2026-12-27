#!/bin/sh
# Android's TorrServer pack: what tools/torrserver.sh builds (.deps/torrserver/torrserver.aar), one zip for each kind of processor,
# which the app downloads once "Play with peers" is on (AndroidParts.kt, TorrPack) instead of carrying it: libgojni.so, and
# go.jar, gomobile's few classes as a DEX of their own (they load the library by its name, from beside them).
#   sh tools/torrserver-pack.sh      into dist/parts-android; says each one's SHA-256 and size, for TorrPack
# The same .aar makes the same zips. Published as files of a GitHub pre-release and on streamlah-get, by TorrPack's tag,
# before a release of the app that asks for them. The novel's sounds are there too, as they are in files/ambience.
set -e
cd "$(dirname "$0")/.."
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"; for d in "$SDK"/build-tools/*/d8; do D8=$d; done; for j in "$SDK"/platforms/android-*/android.jar; do JAR=$j; done
OUT=dist/parts-android; W=$(mktemp -d); trap 'rm -rf "$W"' EXIT; mkdir -p $OUT
unzip -q .deps/torrserver/torrserver.aar -d "$W/aar"
"$D8" --release --min-api 23 --lib "$JAR" --output "$W" "$W/aar/classes.jar"
python3 - "$W" "$OUT" <<'P'
import hashlib, sys, zipfile
w, out = sys.argv[1:3]
def put(z, name, data):
    i = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0)); i.compress_type = zipfile.ZIP_DEFLATED; i.external_attr = 0o644 << 16
    z.writestr(i, data, compresslevel=9)
with zipfile.ZipFile(w + "/go.jar", "w") as z: put(z, "classes.dex", open(w + "/classes.dex", "rb").read())
for abi in ("arm64-v8a", "armeabi-v7a"):
    p = f"{out}/torrserver-{abi}.zip"
    with zipfile.ZipFile(p, "w") as z:
        put(z, "go.jar", open(w + "/go.jar", "rb").read()); put(z, "libgojni.so", open(f"{w}/aar/jni/{abi}/libgojni.so", "rb").read())
    b = open(p, "rb").read(); print(abi, hashlib.sha256(b).hexdigest(), len(b))
P
cp shared/src/skikoMain/composeResources/files/ambience/*.m4a $OUT/ && (cd $OUT && for f in *.m4a; do echo "$f $(shasum -a 256 "$f" | cut -d' ' -f1) $(wc -c < "$f" | tr -d ' ')"; done)
