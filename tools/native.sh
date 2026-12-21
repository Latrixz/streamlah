#!/bin/sh
# The player's library (mpv, with FFmpeg), which git leaves out.
set -e
cd "$(dirname "$0")/../desktopApp/native" 2>/dev/null || { mkdir -p "$(dirname "$0")/../desktopApp/native"; cd "$(dirname "$0")/../desktopApp/native"; }
# Windows: zhongfly's LGPL build of mpv 0.42 with every FFmpeg decoder (media-kit's had no TrueHD, VC-1 or PGS: films with no
# sound), and Khronos' Vulkan loader beside it, which it needs to load where the graphics driver has none (SOURCES.md).
# zhongfly keeps about a month of builds: once this one is gone, take the copy kept with a release or a newer one (and say so there).
sha() { shasum -a 256 "$1" 2>/dev/null | cut -d' ' -f1; }
if [ "$(sha windows/libmpv-2.dll)" != b9c299a91747ca29cfb154928cf8a5df1a87af78a54564d4553d053ba7ebba1c ]; then
  mkdir -p windows; curl -sfL -o /tmp/mpv-win.7z https://github.com/zhongfly/mpv-winbuild/releases/download/2026-12-20-ec87451370/mpv-dev-lgpl-x86_64-20261220-git-ec87451370.7z
  [ "$(sha /tmp/mpv-win.7z)" = 6b21e1873a82c0957cb10b94226cf5854122330ade171d3bffc82da6ec5688f8 ] || { echo "mpv for Windows: not the build expected" >&2; exit 1; }
  7z e -y -owindows /tmp/mpv-win.7z libmpv-2.dll >/dev/null
fi
if [ "$(sha windows/vulkan-1.dll)" != 9498883131ff5cf0519700bdcda52713c917b2355cc277af8fade5fd2fe45969 ]; then
  curl -sfL -o /tmp/vulkan-rt.zip https://sdk.lunarg.com/sdk/download/1.4.370.0/windows/VulkanRT-X64-1.4.370.0-Components.zip
  [ "$(sha /tmp/vulkan-rt.zip)" = c6da9e9a9cd77302e93fa4d1c5e1bbe7587abad80108d5dbebebe0d9ee9dd82f ] || { echo "Vulkan loader: not the one expected" >&2; exit 1; }
  unzip -o -j -q /tmp/vulkan-rt.zip 'VulkanRT-X64-1.4.370.0-Components/x64/vulkan-1.dll' -d windows
fi
# Mac: the pages of the web, in a process of their own.
[ "$(uname)" = Darwin ] && { mkdir -p macos; swiftc -O -target arm64-apple-macos12.0 -o macos/streamlah-web ../web/mac/main.swift; }
# Mac: media-kit's universal build: the .dylib files of libmpv-xcframeworks, side by side in macos/.
[ -f macos/libmpv.dylib ] || echo "Put the Mac's libmpv.dylib and what it needs in desktopApp/native/macos"
# Windows' pages of the web: WebView2, built here with zig (ZIG) and Microsoft's headers (WV2, the Microsoft.Web.WebView2 package unpacked).
# Kept in .deps where they were fetched (ziglang.org's zig 0.13.0, nuget.org's Microsoft.Web.WebView2 1.0.2903.40).
D=$(cd ../.. && pwd)/.deps
[ -z "$ZIG" ] && [ -x "$D/zig/zig" ] && ZIG="$D/zig/zig"
[ -z "$WV2" ] && [ -f "$D/webview2/build/native/include/WebView2.h" ] && WV2="$D/webview2"
if [ -n "$ZIG" ] && [ -n "$WV2" ]; then
  S=$(mktemp -d); printf '#pragma once\ntypedef struct EventRegistrationToken { __int64 value; } EventRegistrationToken;\n' > "$S/EventToken.h"
  "$ZIG" c++ -target x86_64-windows-gnu -O2 -s -std=c++17 -municode -mwindows -Wno-everything -I "$WV2/build/native/include" -isystem "$S" ../web/windows/main.cpp -o windows/streamlah-web.exe -lole32 -lshlwapi -luser32 -lshell32
  cp "$WV2/build/native/x64/WebView2Loader.dll" windows/
fi
[ -f windows/streamlah-web.exe ] || echo "No streamlah-web.exe: set ZIG and WV2"
# Torrents with peers: TorrServer (torrserver/, tools/torrserver.sh).
[ -f macos/torrserver ] || sh ../../tools/torrserver.sh || echo "No TorrServer: torrents play only through a debrid service"
