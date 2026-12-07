<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="brand/logo-on-dark.svg">
    <img src="brand/logo-on-light.svg" alt="StreamLah" height="72">
  </picture>
</p>

<p align="center">
  <b>Your films, dramas, anime and manga, from the sources you choose, on every screen you own.</b><br>
  Android phones and tablets · Android TV · iPhone and iPad · Mac · Windows · Linux
</p>

<p align="center">
  <a href="https://github.com/Latrixz/streamlah/releases/latest"><b>⬇️ Download</b></a> ·
  <a href="INSTALL.md">How to install or update</a> ·
  <a href="https://t.me/streamlah">Telegram</a> ·
  <a href="https://discord.gg/8nm4Y8nuhu">Discord</a> ·
  <a href="https://buymeacoffee.com/latrixz">☕ Support</a>
</p>

> **Beta.** StreamLah is new. It works well day to day, but expect rough edges, and tell us about them on [Telegram](https://t.me/streamlah) or in [Issues](https://github.com/Latrixz/streamlah/issues).

![StreamLah on a computer](docs/screenshots/desktop-home.jpg)

<p align="center">
  <img src="docs/screenshots/phone-home.jpg" alt="Home on a phone" width="30%">
  <img src="docs/screenshots/phone-details.jpg" alt="A title on a phone" width="30%">
</p>

StreamLah is a player for **CloudStream extensions**, **Stremio add-ons**, **SkyStream plugins** and **Nuvio** scrapers, and a reader for **Mihon (Tachiyomi) manga extensions** and **LNReader's novel plugins**, and a music player for **Audius**, **internet radio** and **your own Subsonic or Navidrome server**, made to feel smooth and look good on a phone, a TV with a remote, and a computer with a mouse and keyboard. It has no content of its own: what you watch comes from the extensions you add.

## What it does

**Home and finding things**
- A banner for each source with its own artwork, rows that keep loading as you scroll, and categories with filters and sorting.
- **Explore**: what's trending in films, shows and anime (TMDB and AniList), with filters, and which of your sources has it.
- Search across all your sources as you type, with suggestions and recent searches.
- HD, 4K, DUB and SUB tags on posters.
- **Live TV**: a row of channels on Home from your own playlists (.m3u), free channels by country (from iptv-org) and add-ons with live channels. Hold a channel to arrange the row, as on a TV's home screen.
- Pull down to refresh on phones; a refresh button and Cmd+R / Ctrl+R elsewhere.

**Watching**
- A player built for each platform: ExoPlayer on Android, mpv on Mac, Windows, Linux and iPhone.
- An episode you played before starts at once with the link it last played with (kept on the device for a day, or as long as you set); if that no longer plays, new ones are found.
- If a stream fails it tries the next one, then the title's other sources, by itself: those that worked before first, and what they find keeps joining the list while the first plays. Hold **Play** (or right-click it) to pick a stream yourself, from a list that fills as they're found.
- **Torrents** play through Real-Debrid, AllDebrid or TorBox with your own key, or with peers through TorrServer on your device once you turn that on (Android, Mac, Windows, Linux).
- **Skip intro and recap**, "next episode" in the credits, and a countdown to the next episode.
- **Subtitles**: pick, resize, move, recolour and re-time them; find more online by title; and OpenSubtitles, SubDL and SubSource with your own key.
- Audio tracks, volume up to 200% with quiet speech brought up, playback speed, picture size and quality choice.
- Picture in picture on Android phones, iPhone and iPad.

**Reading**
- **Manga** from Mihon and Tachiyomi extensions: a long strip or page by page, right to left where manga is read that way.
- **Light novels and web novels** from LNReader's plugins (its own list of hundreds of sites is a tap away under Extensions, Novels): chapters in a column of their own, with the size, line spacing, paper (night, black, sepia, day), letters and width you like; where you are in a chapter is kept in Keep watching. **Read aloud** in the system's own voice, the sentence and word being said lit up as it goes, at the speed you choose, on to the next chapter by itself.
- Touch gestures on phones: brightness, volume, seeking, double tap, hold for 2× speed.

**Listening**
- **Music**, a tab of its own: Audius (music its artists put up themselves, free), internet radio from Radio Browser (stations of every country, with your own first), and your own Subsonic or OpenSubsonic server (Navidrome, Airsonic, Gonic), added under Media servers. Search them all at once, by songs, artists, albums, playlists and radio; album, artist and playlist pages; liked songs, your own playlists, artists you follow, synced and backed up as your list is.
- A queue (play next, add, move, shuffle, repeat one or all), one song running into the next without a gap, and music that goes on with the app out of sight: on the lock screen and in the notification on Android, in Now Playing on an iPhone and a Mac, with headphones' buttons and media keys. A small player above the tabs, and Now playing with the song's words lit as they are sung (from your server or LRCLIB). Songs downloaded to play offline where their source lets them be. More sources from lists added by address (Extensions, Music), as novel plugins are; `docs/music` holds an example list (the Internet Archive) and says what a source answers. What music plays shows on Discord as Listening, on Mac and Windows.

**Your things**
- **Keep watching** that remembers the season, episode and place, and tells you about new episodes.
- **My list**, sorted by itself into Movies, Series, Anime and Live, and **collections** of your own.
- **Downloads** for watching without a connection, subtitles included, in a tab of their own. Files keep their source's name, and on Android they can go in the Download folder, where other apps see them.
- **Profiles** with their own picture, colours, list and history, extensions of their own or shared, and an optional PIN or password.
- **Sync**: your Keep watching, list, collections, profiles, settings, keys, sign-ins (trackers and media servers), media servers, search history and extensions (lists, installed extensions and their own settings, Stremio add-ons, Nuvio lists, Live TV playlists and the channels you keep on Home) on all your devices with one code; each device installs what another added. Everything is encrypted with your code before it leaves the device. Works alongside SkyStream Dev.
- **Watch party**: watch in step with friends, each on their own device, with chat. Rooms are shared with SkyStream Dev.
- Trakt, Simkl, AniList and MyAnimeList, so what you watch is marked there too.

<p align="center">
  <img src="docs/screenshots/desktop-profiles.jpg" alt="Profiles: who's watching" width="49%">
  <img src="docs/screenshots/desktop-sync.jpg" alt="Sync across your devices" width="49%">
</p>

**On every screen**
- **TV**: made for a remote, with focus you can always see, and a question before leaving the app by mistake.
- **Computers**: mouse, trackpad and keyboard, full screen, and a window that remembers its size.
- **Phones**: a header that stays at hand and a masthead you can swipe.
- 18 languages, light and dark looks with 8 colours, and a "light graphics" mode for slower TV boxes.
- **Updates itself** on Android, Android TV, Mac, Windows and Linux: you're told when there's a new version, and one press installs it.

<details>
<summary><b>More screenshots</b></summary>

![Live TV on Home](docs/screenshots/desktop-live-home.jpg)
![Every live channel, by country and group](docs/screenshots/desktop-live-all.jpg)
![Free channels by country](docs/screenshots/desktop-live-countries.jpg)
![A title](docs/screenshots/desktop-details.jpg)
![Explore](docs/screenshots/desktop-explore.jpg)
![Library with collections](docs/screenshots/desktop-library.jpg)
![Watch party](docs/screenshots/desktop-party.jpg)
![On a TV](docs/screenshots/tv-home.jpg)
![On Linux](docs/screenshots/desktop-linux.jpg)
![Settings](docs/screenshots/desktop-settings.jpg)

</details>

## Download

Every file is on the [latest release](https://github.com/Latrixz/streamlah/releases/latest), and [INSTALL.md](INSTALL.md) has step-by-step help for each device, including updating.

| Device | File |
|---|---|
| Android phone or tablet | `streamlah-android-arm64-v8a-…apk` |
| Android TV, TV box, older phones | `streamlah-android-armeabi-v7a-…apk` |
| Mac (Apple chip: M1 or newer) | `streamlah-macos-arm64-…dmg` |
| Windows 10 / 11 | `streamlah-windows-x64-setup-…exe` (or the `.zip`) |
| Linux (64-bit PCs; ARM too) | `streamlah-linux-x64-…AppImage`, or the `.flatpak` (`arm64` for ARM) |
| iPhone / iPad | `streamlah-ios-unsigned-…ipa` (sideload) |

On Telegram, send `/install` to the StreamLah Assistant in [t.me/streamlah](https://t.me/streamlah) for the right file and steps for your device.

## Adding something to watch

StreamLah starts empty. Add extensions in **Settings → Extensions**: a CloudStream repository by its address or short code (for example `csasian` for [CloudStream Asian](https://github.com/Latrixz/cloudstream-asian)), Stremio add-ons by their address (ones with streams alone, such as Comet or Torrentio, play Explore's films and shows), SkyStream plugins by the address or short code of their list, or Nuvio scrapers. Torrents play through a debrid service you have a key for, or with peers once you turn that on, both under **Settings → Services and keys**. Extensions are made by others; StreamLah doesn't host, choose or check what they offer.

## Community

- Telegram: [t.me/streamlah](https://t.me/streamlah): news, help, and the StreamLah Assistant
- Discord: [discord.gg/8nm4Y8nuhu](https://discord.gg/8nm4Y8nuhu)
- Problems and ideas: [Issues](https://github.com/Latrixz/streamlah/issues)
- Like it? [☕ Buy Me a Coffee](https://buymeacoffee.com/latrixz)

## Thanks

StreamLah stands on the work of others:
- **[CloudStream](https://github.com/recloudstream/cloudstream)**: its extension system and library, which StreamLah runs so that CloudStream extensions work here.
- **[SkyStream](https://github.com/akashdh11/skystream)** by akashdh11, and **[SkyStream Dev](https://github.com/Latrixz/skystream-dev)**: StreamLah's engine for CloudStream extensions on computers and iPhone comes from SkyStream, as does what SkyStream's own plugins and Nuvio's scrapers run on, and many ideas come from both.
- **[LNReader](https://github.com/LNReader/lnreader-plugins)**'s plugins and the libraries they run on (cheerio, htmlparser2, dayjs), for novels, and **[edge-tts](https://github.com/rany2/edge-tts)**, whose way of asking for Microsoft's online voices is ported for reading them aloud.
- **[TorrServer](https://github.com/YouROK/TorrServer)** and **[anacrolix/torrent](https://github.com/anacrolix/torrent)** for torrents with peers, and **[Mangatan](https://github.com/1Selxo/Mangatan)** and **[openjdk-mobile](https://github.com/openjdk-mobile)** for Java on the iPhone.
- **[mpv](https://mpv.io/)** and **[MPVKit](https://github.com/mpvkit/MPVKit)**, **[Media3 / ExoPlayer](https://github.com/androidx/media)**, **[FFmpeg](https://ffmpeg.org/)**, **[Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/)**, **[Coil](https://coil-kt.github.io/coil/)**, **[OkHttp](https://square.github.io/okhttp/)**, and the **OpenJDK** project.
- **[Audius](https://audius.co)**, **[Radio Browser](https://www.radio-browser.info)**, **[LRCLIB](https://lrclib.net)**, **[MusicBrainz](https://musicbrainz.org)** and the **[Cover Art Archive](https://coverartarchive.org)** for music, its words and its pictures.
- **TMDB** and **AniList** for Explore (this product uses the TMDB API but is not endorsed or certified by TMDB), **AniSkip** and **IntroDB** for skipping.
- **Trakt**, **Simkl**, **AniList** and **MyAnimeList** for keeping track of what you watch. StreamLah uses Trakt but is not endorsed or certified by Trakt.
- The fonts **Bricolage Grotesque** and **Figtree** (SIL Open Font License).

## Privacy

No accounts, no ads, no analytics. What StreamLah keeps and sends: [PRIVACY.md](PRIVACY.md).

## Licence

StreamLah is free software under the **GNU General Public License v3.0** ([LICENSE](LICENSE)), as are CloudStream and SkyStream, whose code it builds on. The parts its installers carry that are built elsewhere (the players, TorrServer, the iPhone's Java runtime), their licences and where each one's source is: [SOURCES.md](SOURCES.md).

## Building it yourself

Kotlin and Compose Multiplatform, with JDK 21:
- Android and Android TV: `./gradlew :androidApp:assembleRelease`
- Mac and Windows: `./gradlew :desktopApp:run` (the player comes from `tools/native.sh`)
- Linux, on a Mac or Linux with Docker: `sh tools/linux.sh` (`ARCH=arm64` for ARM); its Flatpak: `sh tools/linux-flatpak.sh`
- iPhone: `sh tools/iphone.sh sim`
- Every installer of a release: `sh tools/release.sh`

When you add something a person keeps or chooses (a list, a setting, a sign-in, a new kind of source or extension), make it sync and back up in the same change: see `Sync.kt` and `Backup.kt`, and add a case to `SyncTest`. Only what belongs to one device (its screen, network, downloads, player) stays out.
