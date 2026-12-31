#!/bin/sh
# Tries the rest the extensions' engine takes out of sight (iosApp/EngineRest.h) with the iPhone's own Java runtime, in the simulator
# <udid> (booted): tools/engine-rest.sh <udid>. About 40 seconds, with a burst of 2
# seconds in place of 8.
set -e
cd "$(dirname "$0")/.."
JDK="$PWD/iosApp/native/OpenJDKRuntime.xcframework/ios-arm64-simulator"; OUT=$(mktemp -d); trap 'rm -rf "$OUT"' EXIT
javac --release 11 -d "$OUT" tools/engine-rest/Busy.java
xcrun --sdk iphonesimulator clang -O2 -Wall -DREST_BURST=2.0 -target arm64-apple-ios16.0-simulator -isysroot "$(xcrun --sdk iphonesimulator --show-sdk-path)" \
  -F "$JDK" -I "$JDK/OpenJDKRuntime.framework/Headers" -I iosApp tools/engine-rest/try.c -framework OpenJDKRuntime -Xlinker -rpath -Xlinker "$JDK" -o "$OUT/try"
codesign --force -s - "$OUT/try"
xcrun simctl spawn "$1" "$OUT/try" "$OUT" | grep -v "^Mangatan"
