#!/bin/sh
# MPVKit's shaderc (for the player's Vulkan shaders) carries hidden copies of libc++'s own (std::exception's type, templates).
# Linked as it is, the whole app binds to them, and then the rest of the app's C++ (llama.cpp) catches no std::exception: each
# ended the app. Linked first into one object of its own, its hidden ones are made its alone (tools/macho-own.py).
# tools/iphone-shaderc.sh <slice of MPVKit, as ios-arm64> → iosApp/native/mpv-local/<slice>/Libshaderc_combined.o
set -e
cd "$(dirname "$0")/.."
S=$1; IN=iosApp/native/mpv/Libshaderc_combined.xcframework/$S/Libshaderc_combined.framework/Libshaderc_combined
OUT=iosApp/native/mpv-local/$S; O=$OUT/Libshaderc_combined.o
[ -f "$IN" ] || exit 0
[ -f "$O" ] && [ "$O" -nt "$IN" ] && exit 0
mkdir -p "$OUT"
T=arm64-apple-ios16.0; SDK=iphoneos
case $S in *simulator) T=$T-simulator; SDK=iphonesimulator ;; esac
lipo -thin arm64 "$IN" -output "$OUT/shaderc-arm64.a" 2>/dev/null || cp "$IN" "$OUT/shaderc-arm64.a"
xcrun --sdk $SDK clang -target $T -r -nostdlib -Wl,-all_load -Wl,-keep_private_externs "$OUT/shaderc-arm64.a" -o "$O.tmp"
# Kept: what the player's other libraries call of it (libplacebo: shaderc_*).
for f in iosApp/native/mpv/*.xcframework/$S/*.a iosApp/native/mpv/*.xcframework/$S/*.framework/*; do
  if [ -f "$f" ] && [ "$f" != "$IN" ]; then nm -u -arch arm64 "$f" 2>/dev/null || true; fi
done | grep -v ':$' | sort -u > "$OUT/kept.txt"
# Not kept: what libc++ itself gives (std::exception's type above all), which the others mean from libc++.
SYS=$(xcrun --sdk $SDK --show-sdk-path)
python3 tools/macho-own.py "$O.tmp" "$OUT/kept.txt" "$SYS/usr/lib/libc++.tbd" "$SYS/usr/lib/libc++abi.tbd"
mv "$O.tmp" "$O"; rm -f "$OUT/shaderc-arm64.a" "$OUT/kept.txt"
