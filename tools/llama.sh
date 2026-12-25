#!/bin/sh
# llama.cpp's llama-server (MIT, ggml-org/llama.cpp), which runs a translating model on the device (Translate on this
# device, DeviceModels.kt): a program of its own beside the app, on a port of this computer's own, as TorrServer is. Built
# from the release named below, its source checked against the SHA-256 here; git leaves the builds out, as it does mpv:
#   mac:     desktopApp/native/macos/llama-server (Metal, its shaders inside: one file, nothing else needed)
#   android: dist/llama-android/llama-arm64-v8a.zip, the pack the app downloads beside a model (LlamaPack, AndroidLlama.kt:
#            pin its SHA-256 and size there), published as the GitHub pre-release $PACK and on R2 as the mpv pack is.
#            llama.cpp's server as libraries with Streamlah's wrapper (tools/llama/slllama.cpp), the CPU's part in each of
#            ggml's Android variants, the best one chosen on the phone.
#   ios:     iosApp/native/llama/<ios-arm64|ios-arm64-simulator>/libslllama.a (git-ignored), one static library of the server
#            with the wrapper, Metal's shaders inside, linked into the app (tools/iphone.sh) and its tests (iosApp/llama.def).
# With no argument, all of them. Needs cmake and Xcode's command line tools; Android's NDK for android.
set -e
cd "$(dirname "$0")/.."
ROOT=$PWD
TAG=v1.2.0
PACK=v1.2.0-llama1
SHA=37b7738ab4410424bc0534720c39b9cfd0157f2ee99f971b2428f512c386f895
SRC=.deps/llama.cpp-${TAG#v}
if [ ! -d "$SRC" ]; then
  mkdir -p .deps
  curl -sfL -o .deps/llama.tgz "https://github.com/ggml-org/llama.cpp/archive/refs/tags/$TAG.tar.gz"
  echo "$SHA  .deps/llama.tgz" | shasum -a 256 -c - >/dev/null
  tar -xzf .deps/llama.tgz -C .deps && rm .deps/llama.tgz
fi

mac() {
  echo "  macos/llama-server"
  B=.deps/llama-build-macos
  # One program: ggml and llama inside it, Metal's shaders too; nothing fetched by it (no curl), no tests or examples. No OpenMP
  # (it would need a library a Mac hasn't) and no Accelerate BLAS (its sgemm is macOS 13.3's; Metal does that work), from macOS 12 as mpv.
  cmake -S "$SRC" -B "$B" -DCMAKE_BUILD_TYPE=Release -DCMAKE_OSX_ARCHITECTURES=arm64 -DCMAKE_OSX_DEPLOYMENT_TARGET=12.0 \
    -DBUILD_SHARED_LIBS=OFF -DGGML_METAL=ON -DGGML_METAL_EMBED_LIBRARY=ON -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_BLAS=OFF -DLLAMA_CURL=OFF -DLLAMA_OPENSSL=OFF \
    -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_SERVER=ON -DLLAMA_BUILD_TOOLS=ON >/dev/null
  cmake --build "$B" --target llama-server -j "$(sysctl -n hw.ncpu)" >/dev/null
  mkdir -p desktopApp/native/macos
  cp "$B/bin/llama-server" desktopApp/native/macos/llama-server
  strip -x desktopApp/native/macos/llama-server
  echo "$TAG" > desktopApp/native/macos/llama.version
}

android() {
  echo "  llama-android/llama-arm64-v8a.zip"
  NDK=$(ls -d "$HOME/Library/Android/sdk/ndk/"* | sort -V | tail -1)
  B=.deps/llama-build-android
  V="android_armv8.0_1 android_armv8.2_1 android_armv8.2_2 android_armv8.6_1 android_armv9.0_1 android_armv9.2_1 android_armv9.2_2"
  # One C++ runtime for all of them (errors go from one to another), 16 KB pages, no web page of its own.
  cmake -S tools/llama -B "$B" -DLLAMA_SRC="$ROOT/$SRC" -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-24 -DANDROID_STL=c++_shared -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-s -Wl,-z,max-page-size=16384" \
    -DBUILD_SHARED_LIBS=ON -DGGML_BACKEND_DL=ON -DGGML_CPU_ALL_VARIANTS=ON -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DLLAMA_CURL=OFF -DLLAMA_OPENSSL=OFF \
    -DLLAMA_BUILD_COMMON=ON -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_SERVER=ON -DLLAMA_BUILD_TOOLS=ON -DLLAMA_BUILD_UI=OFF >/dev/null
  cmake --build "$B" --target slllama $(for v in $V; do echo "ggml-cpu-$v"; done) -j "$(sysctl -n hw.ncpu)" >/dev/null
  O=.deps/llama-android-pack; rm -rf "$O"; mkdir -p "$O" dist/llama-android
  cp "$B/libslllama.so" "$B"/bin/*.so "$NDK/toolchains/llvm/prebuilt/darwin-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$O/"
  "$NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-strip" --strip-unneeded "$O"/*.so
  # The same bytes each time: the same dates, the same order.
  touch -t 202601010000 "$O"/*.so
  rm -f dist/llama-android/llama-arm64-v8a.zip
  (cd "$O" && ls *.so | sort | zip -q -X -9 "$ROOT/dist/llama-android/llama-arm64-v8a.zip" -@)
  echo "    $(shasum -a 256 dist/llama-android/llama-arm64-v8a.zip | cut -d' ' -f1) $(stat -f %z dist/llama-android/llama-arm64-v8a.zip)"
}

ios() {
  for sdk in iphoneos iphonesimulator; do
    slice=ios-arm64; [ $sdk = iphonesimulator ] && slice=ios-arm64-simulator
    echo "  llama/$slice/libslllama.a"
    B=.deps/llama-build-$sdk
    cmake -S tools/llama -B "$B" -DLLAMA_SRC="$ROOT/$SRC" -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_SYSROOT=$sdk -DCMAKE_OSX_ARCHITECTURES=arm64 \
      -DCMAKE_OSX_DEPLOYMENT_TARGET=16.0 -DCMAKE_MACOSX_BUNDLE=OFF -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DGGML_METAL=ON -DGGML_METAL_EMBED_LIBRARY=ON \
      -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_BLAS=OFF -DLLAMA_CURL=OFF -DLLAMA_OPENSSL=OFF -DLLAMA_BUILD_COMMON=ON -DLLAMA_BUILD_TESTS=OFF \
      -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_SERVER=ON -DLLAMA_BUILD_TOOLS=ON -DLLAMA_BUILD_UI=OFF >/dev/null
    cmake --build "$B" --target slllama -j "$(sysctl -n hw.ncpu)" >/dev/null
    mkdir -p iosApp/native/llama/$slice
    # Every library it needs in one object, of which only sl_llama_* is seen: the player's libraries (shaderc, MoltenVK) carry
    # libc++'s templates of another version, which the app's linker would otherwise use for llama.cpp's too (its tables broke).
    T=arm64-apple-ios16.0; [ $sdk = iphonesimulator ] && T=$T-simulator
    xcrun --sdk $sdk clang -target $T -r -nostdlib -Wl,-all_load $(find "$B" -name '*.a' | sort) \
      -Wl,-exported_symbol,_sl_llama_run -Wl,-exported_symbol,_sl_llama_stop -Wl,-exported_symbol,_sl_llama_memory_free -o "$B/slllama-one.o"
    rm -f iosApp/native/llama/$slice/libslllama.a
    libtool -static -o iosApp/native/llama/$slice/libslllama.a "$B/slllama-one.o"
  done
  echo "$TAG" > iosApp/native/llama/llama.version
}

[ "$(uname -s)" = Darwin ] || { echo "Builds on a Mac" >&2; exit 1; }
case "${1:-all}" in
  mac) mac ;; android) android ;; ios) ios ;;
  all) mac; android; ios ;;
  *) echo "mac, android, ios or nothing for all" >&2; exit 1 ;;
esac
