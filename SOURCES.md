# What the installers carry, and where its source is

StreamLah is under the GNU General Public License v3.0 ([LICENSE](LICENSE)). Everything in this repository is its source.
A few parts of the installers are built elsewhere and put in as they are. Each one, its licence, and the exact source
it was built from:

| Part | In | Licence | Source |
|---|---|---|---|
| **TorrServer**, SkyStream Dev's build (plays torrents with peers) | Android, Mac, Windows, Linux | GPL-3.0 | [Latrixz/skystream-dev, tag `v2.9.0-dev.20261201`](https://github.com/Latrixz/skystream-dev/tree/v2.9.0-dev.20261201/packages/flutter_torrent_server): `go_src/` holds it with every Go library it uses (`vendor/`), and `build_libs.sh` builds it. Upstream: [YouROK/TorrServer](https://github.com/YouROK/TorrServer) |
| anacrolix/torrent and its other libraries, inside TorrServer | as above | MPL-2.0 (each library's `LICENSE` in `go_src/vendor/`) | as above |
| **The iPhone's Java runtime** (OpenJDK, for CloudStream extensions) | iPhone | GPL-2.0 with the Classpath Exception | [openjdk/mobile at `fc10224`](https://github.com/openjdk/mobile/tree/fc10224720ee1c109b1207daeba8878822bb5363), with the patches in [Mangatan at `8b51660`](https://github.com/1Selxo/Mangatan/tree/8b516608909295b9f9fddc667a88a96c2ebf146c/tool/openjdk) and SkyStream's own ([`cs3-ios-zero-rw-code-cache.patch`](https://github.com/Latrixz/skystream-dev/tree/v2.9.0-dev.20261201/packages/cs3_engine/tool/ios)); built by [`build_openjdk.sh`](https://github.com/Latrixz/skystream-dev/blob/v2.9.0-dev.20261201/packages/cs3_engine/tool/ios/build_openjdk.sh) |
| `symbol_keeper.cpp`, compiled into that runtime | iPhone | **AGPL-3.0** | [openjdk-mobile/ios-tools at `f8524c9`](https://github.com/openjdk-mobile/ios-tools/blob/f8524c91c012040e40e7f8af34e7a0f11af0da83/openjdk-ext/src/hotspot/symbol_keeper.cpp) |
| libffi, in that runtime | iPhone | MIT | [openjdk-mobile/ios-tools, release `libffi-build`](https://github.com/openjdk-mobile/ios-tools/releases/tag/libffi-build) |
| **mpv** and FFmpeg, from MPVKit 1.0.0 (the player) | iPhone | LGPL-3.0 | [mpvkit/MPVKit `1.0.0`](https://github.com/mpvkit/MPVKit/tree/1.0.0) |
| **mpv** 0.36.0 and FFmpeg, media-kit's builds (the player) | Mac, Windows | LGPL | Windows: [media-kit/libmpv-win32-video-build, release `2023-09-24`](https://github.com/media-kit/libmpv-win32-video-build/releases/tag/2023-09-24). Mac: [media-kit/libmpv-darwin-build](https://github.com/media-kit/libmpv-darwin-build). mpv's own source: [mpv-player/mpv `v0.36.0`](https://github.com/mpv-player/mpv/tree/v0.36.0) |
| **mpv** 0.36.0 and FFmpeg 6.0.1 (the player) | Linux | LGPL | Built from their released source by [`tools/linux/Dockerfile`](tools/linux/Dockerfile) in this repository: [mpv `v0.36.0`](https://github.com/mpv-player/mpv/tree/v0.36.0), [FFmpeg 6.0.1](https://ffmpeg.org/releases/ffmpeg-6.0.1.tar.xz) |

**How they fit together.** GPL-3.0 section 13 lets a GPL-3.0 program be combined with a part under the GNU Affero
GPL v3, as the iPhone build is with `symbol_keeper.cpp`: StreamLah stays under the GPL-3.0, and that part keeps the
AGPL-3.0's terms. TorrServer is GPL-3.0, as StreamLah is. The LGPL and MPL parts are kept as their own files, and their
sources are above.

**Asking for a source.** Each link above is the source of that part as it is in the installers. If one stops working,
ask on [Issues](https://github.com/Latrixz/streamlah/issues) and it will be sent.
