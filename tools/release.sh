#!/bin/sh
# Builds every installer for a release, named as the app's updater and StreamLah Assistant look for them,
# into dist/v<version>/. The version is AppVersion.kt's. Nothing is uploaded: that is tools/publish.sh.
#   sh tools/release.sh            everything (about 20 minutes)
#   ONLY="android mac" sh tools/release.sh
set -eu
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$HOME/Library/Java/JavaVirtualMachines/azul-21.0.5/Contents/Home}"
V=$(sed -n 's/.*APP_VERSION = "\([^"]*\)".*/\1/p' shared/src/commonMain/kotlin/AppVersion.kt)
OUT="dist/v$V"; mkdir -p "$OUT"
ONLY="${ONLY:-android mac windows linux iphone}"
[ -f keystore.properties ] || { echo "keystore.properties missing: Android releases must be signed with the Streamlah key (~/.streamlah)" >&2; exit 1; }
echo "Streamlah $V -> $OUT"
# Nothing is built where Settings' search misses a line, or a language a phrase: the test says which.
./gradlew --offline -q :shared:jvmTest --tests '*SettingsFoundTest*' --tests '*LangTest*' || { echo "Not built: see the test above (SettingsIndex.kt, or words missing in a language)" >&2; exit 1; }
# Nor where the engine in engine-desktop/lib can't open an Android extension (Aniyomi's, Kotatsu's), as 1.5.1's couldn't.
./gradlew --offline -q :engine-manga-jvm:test --tests ApkTest || { echo "Not built: the manga host can't open an .apk with engine-desktop/lib's engine (Apk.kt, Dex2Jar.kt)" >&2; exit 1; }

for p in $ONLY; do case $p in
android)
  ./gradlew --offline -q -Pkotlin.incremental=false :androidApp:assembleRelease :androidApp:assembleTv
  # Streamlah TV's beside the phones' ("-tv-" is how the updater tells them apart, updateApk).
  # Named 64bit and 32bit, as apps up to 1.4.1 would take one with their chip's own word in its name.
  T=androidApp/build/outputs/apk/tv
  cp $T/androidApp-arm64-v8a-tv.apk "$OUT/streamlah-android-tv-64bit-v$V.apk"
  cp $T/androidApp-armeabi-v7a-tv.apk "$OUT/streamlah-android-tv-32bit-v$V.apk"
  A=androidApp/build/outputs/apk/release
  cp $A/androidApp-arm64-v8a-release.apk "$OUT/streamlah-android-arm64-v8a-v$V.apk"
  cp $A/androidApp-armeabi-v7a-release.apk "$OUT/streamlah-android-armeabi-v7a-v$V.apk"
  python3 tools/apk-size.py "$OUT"/streamlah-android-*.apk ;;
mac)
  ./gradlew --offline -q -Pkotlin.incremental=false :desktopApp:createDistributable
  T=$(mktemp -d); ditto desktopApp/build/compose/binaries/main/app/StreamLah.app "$T/StreamLah.app"
  /usr/libexec/PlistBuddy -c "Set :CFBundleShortVersionString ${V%%-*}" -c "Set :CFBundleVersion $V" "$T/StreamLah.app/Contents/Info.plist"
  python3 -I tools/jar-times.py "$T/StreamLah.app" >/dev/null # the same jar is the same file in the next release: an update leaves it
  codesign --force --deep -s - "$T/StreamLah.app"
  (cd "$T" && ditto -c -k --keepParent StreamLah.app "streamlah.zip")
  mv "$T/streamlah.zip" "$OUT/streamlah-macos-arm64-v$V.zip"
  sh tools/mac-dmg.sh "$T/StreamLah.app" "$OUT/streamlah-macos-arm64-v$V.dmg"
  rm -rf "$T" ;;
windows)
  WINJDK=${WINJDK:-$HOME/.streamlah/build/win-jdk} PY=${PY:-$HOME/.streamlah/build/venv/bin/python} sh tools/windows.sh >/dev/null
  cp desktopApp/build/windows/StreamLah-windows-x64.zip "$OUT/streamlah-windows-x64-v$V.zip"
  sh tools/windows-setup.sh "$OUT/streamlah-windows-x64-setup-v$V.exe" >/dev/null ;;
linux)
  # Through Docker: tools/linux.sh, which also tries each one on a plain Ubuntu.
  for a in x64 arm64; do ARCH=$a sh tools/linux.sh "$OUT/streamlah-linux-$a-v$V.AppImage" >/dev/null; done
  # And each as a Flatpak, made from that AppImage (tools/linux-flatpak.sh).
  for a in x64 arm64; do ARCH=$a sh tools/linux-flatpak.sh "$OUT/streamlah-linux-$a-v$V.AppImage" "$OUT/streamlah-linux-$a-v$V.flatpak" >/dev/null; done ;;
iphone)
  GRADLE=" " sh tools/iphone.sh device >/dev/null
  cp iosApp/build/device/StreamLah-ios-unsigned.ipa "$OUT/streamlah-ios-unsigned-v$V.ipa" ;;
esac; done
(cd "$OUT" && shasum -a 256 streamlah-* > SHA256SUMS.txt)
ls -la "$OUT"
