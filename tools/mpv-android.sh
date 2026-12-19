#!/bin/sh
# Android's mpv pack, the second built-in player a person can download (Settings › Player): libmpv-android's libraries (mpv,
# FFmpeg; SOURCES.md says which and their source) with StreamLah's bridge to them (tools/mpv-android/slmpv.c), one zip per
# ABI in dist/mpv-android. Not in the APK: the app downloads the zip for its ABI, checks its SHA-256 (MpvPack.kt) and loads
# it from its own files.
#
# The APK has FFmpeg of its own (nextlib's, for ExoPlayer) under the same names (libavcodec.so…), which Android's linker would
# give mpv in place of its own: the pack's are renamed (libsvcodec.so…), in their names and in what each asks for, as
# strings of the same length.
#
#   tools/mpv-android.sh            makes the zips, says their SHA-256 for MpvPack.kt
#   tools/mpv-android.sh publish    puts them on GitHub (a pre-release of their own, $TAG) and StreamLah's downloads (R2)
#
# Needs the Android NDK (ANDROID_NDK, else the newest in the SDK).
set -e
cd "$(dirname "$0")/.."
VERSION=1.1.0
TAG=v0.42.0-mpv1
OUT=dist/mpv-android
if [ "$1" = publish ]; then
  gh release view "$TAG" --repo Latrixz/streamlah >/dev/null 2>&1 || gh release create "$TAG" --repo Latrixz/streamlah --prerelease \
    --title "mpv for Android (Streamlah's second player)" \
    --notes "The mpv player Streamlah on Android downloads when it is chosen in Settings › Player. libmpv-android $VERSION (mpv 0.42.0, FFmpeg 9.0.2): https://github.com/jarnedemeulemeester/libmpv-android/tree/v$VERSION, GPL-3.0; Streamlah's bridge: tools/mpv-android in this repository."
  for f in "$OUT"/mpv-*.zip; do
    gh release upload "$TAG" "$f" --repo Latrixz/streamlah --clobber
    (cd get && npx wrangler r2 object put "streamlah-downloads/$TAG/$(basename "$f")" --file "../$f" --remote >/dev/null) || echo "not on streamlah-get: $(basename "$f") (GitHub's copy is used)" >&2
  done
  exit 0
fi
NDK=${ANDROID_NDK:-$(ls -d "$HOME"/Library/Android/sdk/ndk/* | sort -V | tail -1)}
BIN=$(ls -d "$NDK"/toolchains/llvm/prebuilt/*/bin | head -1)
W=.deps/mpv-android
mkdir -p "$W"
AAR=$W/libmpv-$VERSION.aar
[ -f "$AAR" ] || curl -sfL "https://repo1.maven.org/maven2/dev/jdtech/mpv/libmpv/$VERSION/libmpv-$VERSION.aar" -o "$AAR"
SUM=$(shasum -a 256 "$AAR" | cut -d' ' -f1)
# Maven Central's SHA-1 of it is b6a257dc791e1ab284db42f301ca1c6dbda79d74.
[ "$SUM" = "20fd972e70d8e73bf8900d911f3ae0eeae354606baeb0fe58caa1a6380e196aa" ] || { echo "libmpv-$VERSION.aar isn't Maven Central's ($SUM): remove it and run again"; exit 1; }
[ -f "$W/include/mpv/client.h" ] || { mkdir -p "$W/include/mpv"; curl -sfL https://raw.githubusercontent.com/mpv-player/mpv/v0.42.0/include/mpv/client.h -o "$W/include/mpv/client.h"; }
rm -rf "$W/aar" && mkdir -p "$W/aar" && unzip -q "$AAR" -d "$W/aar"
mkdir -p "$OUT"
for ABI in arm64-v8a armeabi-v7a; do
  L=$W/lib/$ABI
  rm -rf "$L" && mkdir -p "$L"
  python3 - "$W/aar/jni/$ABI" "$L" <<'EOF'
import os, sys
src, dst = sys.argv[1], sys.argv[2]
# Each the length it was: nothing else in the files moves.
names = {"libavcodec.so": "libsvcodec.so", "libavformat.so": "libsvformat.so", "libavutil.so": "libsvutil.so",
         "libavfilter.so": "libsvfilter.so", "libavdevice.so": "libsvdevice.so", "libswresample.so": "libsvresample.so",
         "libswscale.so": "libsvscale.so", "libc++_shared.so": "libc++_mpvown.so"}
for a, b in names.items(): assert len(a) == len(b), a
for f in sorted(os.listdir(src)):
    if f == "libplayer.so": continue  # libmpv-android's own bridge: Streamlah's is slmpv.c
    data = open(os.path.join(src, f), "rb").read()
    for a, b in names.items(): data = data.replace(a.encode() + b"\0", b.encode() + b"\0")
    open(os.path.join(dst, names.get(f, f)), "wb").write(data)
EOF
  case $ABI in arm64-v8a) CC=$BIN/aarch64-linux-android23-clang ;; armeabi-v7a) CC=$BIN/armv7a-linux-androideabi23-clang ;; esac
  "$CC" -shared -fPIC -O2 -Wall -I"$W/include" -o "$L/libslmpv.so" tools/mpv-android/slmpv.c -L"$L" -l:libmpv.so -l:libsvcodec.so \
    -Wl,-soname,libslmpv.so -Wl,-z,max-page-size=16384
  "$BIN/llvm-strip" --strip-unneeded "$L/libslmpv.so"
  for f in "$L"/*.so; do "$BIN/llvm-readelf" -d "$f" | grep -E "NEEDED" | grep -E "libav|libsw|c\+\+_shared" && { echo "$f still asks for the APK's names"; exit 1; }; done
  Z=$(pwd)/$OUT/mpv-$ABI.zip
  rm -f "$Z"
  # The same bytes each time it is made: no times, a fixed order.
  (cd "$L" && touch -t 202601010000 *.so && ls *.so | sort | zip -q -X -9 "$Z" -@)
  echo "$ABI $(shasum -a 256 "$Z" | cut -d' ' -f1) $(stat -f%z "$Z")"
done
