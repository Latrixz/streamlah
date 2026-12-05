#!/bin/sh
# TorrServer (GPL-3.0, on anacrolix/torrent), which plays torrents with peers: git leaves it out, as it does the player.
# Taken from SkyStream Dev's build of it (packages/flutter_torrent_server: loopback only, its calls asked with a key made
# at each start), from SKYSTREAM or ../skystream-dev; its build_libs.sh makes these anew from its Go source.
#   Mac, Windows, Linux: desktopApp/native/<system>/torrserver    Android: .deps/torrserver/torrserver.aar
set -e
cd "$(dirname "$0")/.."
S=${SKYSTREAM:-../skystream-dev}/packages/flutter_torrent_server
[ -d "$S" ] || { echo "No SkyStream Dev at $S: set SKYSTREAM" >&2; exit 1; }
B=$S/assets/torrserver
mkdir -p desktopApp/native/macos desktopApp/native/windows desktopApp/native/linux-x64 desktopApp/native/linux-arm64 .deps/torrserver
cp "$B/TorrServer-darwin-arm64" desktopApp/native/macos/torrserver
cp "$B/TorrServer-windows-amd64.exe" desktopApp/native/windows/torrserver.exe
cp "$B/TorrServer-linux-amd64" desktopApp/native/linux-x64/torrserver
cp "$B/TorrServer-linux-arm64" desktopApp/native/linux-arm64/torrserver
chmod +x desktopApp/native/macos/torrserver desktopApp/native/linux-*/torrserver
cp "$S/android/repo/com/local/torrentserver/1.0/torrentserver-1.0.aar" .deps/torrserver/torrserver.aar
echo "TorrServer is in desktopApp/native and .deps/torrserver"
