#!/bin/sh
# Builds libslavif.so (tools/avif-android: AVIF read on Android) for the app's two ABIs into androidApp/src/main/jniLibs,
# where it is committed (the Android build on GitHub uses it as it is). libavif at its release tag; dav1d and libyuv at
# the versions that release pins (its cmake/Modules/LocalDav1d.cmake and LocalLibyuv.cmake). SOURCES.md says which.
# Needs the Android NDK (ANDROID_NDK, else the newest in the SDK) and CMake; meson and ninja go into .deps/buildtools.
set -e
cd "$(dirname "$0")/.."
ROOT=$(pwd)
LIBAVIF=v1.4.2
NDK=${ANDROID_NDK:-$(ls -d "$HOME"/Library/Android/sdk/ndk/* | sort -V | tail -1)}
[ -x .deps/buildtools/bin/meson ] || { python3 -m venv .deps/buildtools && .deps/buildtools/bin/pip -q install meson ninja; }
PATH="$ROOT/.deps/buildtools/bin:$PATH"; export PATH
SRC=.deps/avif/libavif
if [ ! -d "$SRC" ]; then
    mkdir -p .deps/avif && git clone -q --depth 1 -b "$LIBAVIF" https://github.com/AOMediaCodec/libavif.git "$SRC"
fi
[ "$(git -C "$SRC" describe --tags)" = "$LIBAVIF" ] || { echo "$SRC isn't libavif $LIBAVIF: remove it and run again"; exit 1; }
for ABI in arm64-v8a armeabi-v7a; do
    B=.deps/avif/build/$ABI
    cmake -S tools/avif-android -B "$B" -G Ninja -DCMAKE_BUILD_TYPE=Release -DLIBAVIF_DIR="$ROOT/$SRC" \
        -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI=$ABI -DANDROID_PLATFORM=23 \
        -DANDROID_STL=c++_static >/dev/null
    cmake --build "$B" --target slavif
    mkdir -p androidApp/src/main/jniLibs/$ABI
    cp "$B/libslavif.so" androidApp/src/main/jniLibs/$ABI/
done
ls -l androidApp/src/main/jniLibs/*/libslavif.so
