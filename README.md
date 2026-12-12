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

> **1.0.** Something not right, or something you would like? Tell us on [Telegram](https://t.me/streamlah) or in [Issues](https://github.com/Latrixz/streamlah/issues).

![StreamLah on a computer](docs/screenshots/desktop-home.jpg)

<p align="center">
  <img src="docs/screenshots/phone-home.jpg" alt="Home on a phone" width="23%">
  <img src="docs/screenshots/phone-categories.jpg" alt="The categories on a phone" width="23%">
  <img src="docs/screenshots/phone-details.jpg" alt="A title on a phone" width="23%">
  <img src="docs/screenshots/phone-person.jpg" alt="One of the cast, their own page" width="23%">
</p>

StreamLah is a player for **CloudStream extensions**, **Stremio add-ons**, **SkyStream plugins**, **Nuvio** scrapers and **Aniyomi anime extensions**, and a reader for **Mihon (Tachiyomi) manga extensions** and **LNReader's novel plugins**, and a music player for **Audius**, **internet radio** and **your own Subsonic or Navidrome server**, made to feel smooth and look good on a phone, a TV with a remote, and a computer with a mouse and keyboard. It has no content of its own: what you watch comes from the extensions you add.

## What it does

**Home and finding things**
- **Categories**: Movies & Dramas (with Live TV), Anime, Manga, Novels and Music, on the first button of the navigation bar. Each has its own Home, its own source, its own Keep watching (Keep reading for manga and novels), and Explore (light novels from AniList for Novels), Search and My list follow it; Live TV is in Movies & Dramas. Tap the button on Home (or hold it anywhere) for the five; on a phone, pull it sideways for the next. A source goes where its kinds say; hold one in its category's Sources to show it in another, hide it there or put it first. Put away the categories you don't use with Edit, or in **Settings → Navigation bar**, where **Categories** can be turned off for one Home of every source as before (Music a tab of its own, Explore with its own tabs).
- A banner for each source with its own artwork, rows that keep loading as you scroll, and categories with filters and sorting.
- **Explore**: what's trending in films, shows, anime and manga (TMDB and AniList), with filters, and which of your sources has it.
- **Trailers** on every film's and show's page, played in StreamLah's own player: IMDb's (up to 1080p), else the one the source, TMDB, AniList or Cinemeta names on YouTube, else what YouTube finds for its name. Never in Keep watching. On Android and computers it also plays without sound in the picture at the top of the page (sound button at its corner; Settings → Appearance → Title page, on by default, not on mobile data; it can start with sound, and wait a few seconds first).
- Search the category's sources as you type (or one source, or every source), with suggestions and recent searches; anime a source of films and anime sends back is held aside when you search films, and the other way.
- HD, 4K, DUB and SUB tags on posters.
- **Stremio add-ons put together**: a group of your own (Extensions → Stremio → New group of add-ons) is one source on Home with the rows of every add-on in it; the rows of a group or of one add-on are moved up and down and hidden (its page, or hold it where sources are chosen → Arrange rows). Synced.
- Posters smaller or bigger (Settings → Appearance → Poster size, on each device), and each source's beside the others' (hold it where sources are chosen: a manga's smaller than a film's), which syncs.
- Keep watching as wide episode pictures or as posters (**Settings → Appearance → Keep watching**), chosen on each device; to start with, posters on a phone or tablet and episode pictures on a TV or computer.
- **Themes of your own** (Settings → Appearance → Your themes → Make your own): a background and an accent from a colour picker, the cards, lines and text worked out so they can always be read, or every colour by hand in Advanced (with a warning when words get hard to read). The **Glass effect** turns any theme to frosted glass over soft lights in its own colours. **Fonts**: StreamLah's, the device's, Serif, Rounded, Bold display, Handwritten and Retro. A look (theme, colours, glass, font, cards) is shared as a code, longer when it holds your own theme, or sent to a friend in a chat, where they try it or keep the theme. Your themes sync and back up; each profile's look goes with it to your other devices.
- **Live TV**: a row of channels on Home from your own playlists (.m3u), free channels by country (from iptv-org) and add-ons with live channels. Hold a channel on Home to arrange the row, as on a TV's home screen; in View more, to put it in Favourites or groups of your own. Home's row shows Favourites, or a group you choose. Channels as rounded squares or circles (**Settings → Live TV → Round channels**), which syncs.
- Pull down to refresh on phones; a refresh button and Cmd+R / Ctrl+R elsewhere.

**Watching**
- **Anime from Aniyomi extensions** (Extensions, Aniyomi: add a list by its address or an `aniyomi://` link): their sources on Home with their own filters and settings, episodes played in StreamLah's player with the site's subtitles, torrents through StreamLah's own. On Android 8 and later, Mac, Windows, Linux and iPhone (their Android code made Java's there).
- A player built for each platform: ExoPlayer on Android, mpv on Mac, Windows, Linux and iPhone.
- An episode you played before starts at once with the link it last played with (kept on the device for a day, or as long as you set); if that no longer plays, new ones are found.
- The best stream plays first, as in Stremio and Nuvio: one that starts at once (a debrid service's ready copy, then an ordinary link) before a torrent, at the size you set, from the hosts that have played for you before; cam copies last. It starts as soon as a good one is found, without waiting for the slowest add-on or the whole of a source's search, and the rest join the list. Under **Settings → Player → Streams** you can tick the qualities (4K to 480p) and languages you want (or "Like my sound language"): **Which stream?** then shows only those, with a tag above it that shows the rest again for that list, or puts the others last, and they play first by themselves; streams whose names say no language or quality are kept, and the others still play when none of yours does (synced). There too you can add words for streams to play first or last ("RD+, 1080p", "CAM") as chips, or a pattern between slashes. **Wait for each stream** (Settings → Player → Playing: Automatic, or 1 to 10 seconds) is how long a stream that sends nothing gets before the next is tried.
- If a stream fails it tries the next one, then the title's other sources, by itself: those that worked before first, and what they find keeps joining the list while the first plays. Hold **Play** (or right-click it) to pick a stream yourself, from a list that fills as they're found. Each stream's name there is tidied into a line and coloured badges (its quality, languages with their flags, Multi or Dual audio, dubbed, codec, sound, HDR or Dolby Vision, release and seeders), or shown whole as its source writes it, emojis and all (its Filters, **Stream names**, or **Settings → Player → Stream names as given**; synced).
- **Torrents** play through Real-Debrid, AllDebrid or TorBox with your own key, or with peers through TorrServer on your device once you turn that on (Android, Mac, Windows, Linux).
- **Skip intro and recap**, "next episode" in the credits, and a countdown to the next episode; or **skip without asking**, each of intro, recap and credits chosen (Settings → Player → Skipping, off by default). Where nobody has marked them yet, **Send skip times** (Settings → Player → Skipping) lets you mark an intro, recap or credits in the player (More) and send it to AniSkip or IntroDB for everyone: IntroDB with your own key, or StreamLah's.
- **Subtitles**: pick, resize, move, recolour and re-time them; find more online by title; and OpenSubtitles, SubDL and SubSource with your own key.
- **Subtitles timed by speech**: a subtitle file that is early or late is moved to where people speak (Subtitles → Time by speech in the player). With **Settings → Player → Subtitles → Time them by speech** (on, synced) it happens by itself: on Android as it listens to the sound playing, on a computer or iPhone by reading a few minutes of the sound ahead once, quietly. All on the device; nothing is sent.
- Audio tracks, up to two languages for the sound (Settings → Player → Sound; streams whose names say them play first, and one that turns out to be in another language gives way to the next while there is one; synced), volume up to 200% with quiet speech brought up, playback speed (and the speed videos start at, under Settings, Player), picture size and quality choice.
- The player's buttons (Subtitles, Audio, Streams, Episodes, More) are pictures alone, each naming itself under the mouse; **Settings → Player → Names on the buttons** puts their names beside them where they fit (synced).
- Picture in picture on Android phones, iPhone and iPad.
- **Cast to a TV**: Chromecast and Google TV from Android, Mac and Windows, AirPlay from iPhone (the Cast button at the top of the player, where a TV is on your Wi-Fi). The player becomes its remote: pause, seek, subtitles, the next episode, skip intro and Keep watching go on as they do here; press it again and the video comes back where the TV was.

**Reading**
- **Manga** from Mihon and Tachiyomi extensions: a long strip or page by page, right to left where manga is read that way, two pages side by side in a wide window. **Reader settings** (the gear in the reader, and **Settings → Manga reader**): how a page fits (whole, width, height), white margins cropped, a black, grey, white or app-coloured background, black and white, sepia or inverted pages, a tint for night reading, brightness, the page number, pulling past the last page for the next chapter, scrolling by itself, volume keys turning pages on Android, the screen kept on; synced and backed up as your other settings. **Open in the browser** takes you to the chapter's or the title's own page on the source's site, for its comments.
- **Import from Mihon** (Settings → Backup and restore): your manga library from a Mihon backup (.tachibk, or one of Tachiyomi's or a fork's), into My list with its categories as collections, chapters read marked and the last ones read in Keep watching; the extensions it needs are offered.
- In the manga reader on a computer: a long strip's page width; the whole chapter loaded at once if chosen; chapters searched by number or name, in the reader and on a title's page.
- **Light novels and web novels** from LNReader's plugins (its own list of hundreds of sites is a tap away under Extensions, Novels): chapters in a column of their own, with the size, line spacing, paper (night, black, sepia, day), letters and width you like, a tint for night reading, scrolling by itself at your speed, the screen kept on and (on Android) the volume keys to scroll; where you are in a chapter is kept in Keep watching. **Read aloud** in the system's own voice, the sentence and word being said lit up as it goes, at the speed you choose, on to the next chapter by itself.
- Touch gestures on phones: brightness, volume, seeking, double tap, hold for 2× speed. In a tall video with several episodes (short dramas), swipe up in the middle for the next episode and down for the one before, with brightness and volume at the outer edges; a short episode's next one is looked up early so it opens quickly.

**Listening**
- **Music**, a category of its own: Audius (music its artists put up themselves, free), internet radio from Radio Browser (stations of every country, with your own first), and your own Subsonic or OpenSubsonic server (Navidrome, Airsonic, Gonic), added under Media servers. Search them all at once, by songs, artists, albums, playlists and radio; album, artist and playlist pages; liked songs, your own playlists, artists you follow, synced and backed up as your list is.
- A queue (play next, add, move, shuffle, repeat one or all), one song running into the next without a gap, and music that goes on with the app out of sight: on the lock screen and in the notification on Android, in Now Playing on an iPhone and a Mac, with headphones' buttons and media keys. A small player above the tabs, and Now playing with the song's words lit as they are sung (from your server or LRCLIB). Songs downloaded to play offline where their source lets them be. More sources from lists added by address (Extensions, Music), as novel plugins are; `docs/music` holds an example list (the Internet Archive) and says what a source answers. What music plays shows on Discord as Listening, on Mac and Windows.

**Your things**
- **Keep watching** that remembers the season, episode and place, and tells you about new episodes.
- **My list**, sorted by itself into Movies, Series, Anime and Live, and **collections** of your own.
- **Downloads** for watching without a connection, subtitles included, in a tab of their own. Files keep their source's name; a stream sent in pieces becomes one video file (.ts, or .mp4), its subtitles beside it, where its sound comes with its picture. On Android they can go in the Download folder, where other apps see them. On a Mac, Windows or Linux, Settings → Downloads keeps them in StreamLah's own folder, in the Downloads folder or Videos (Movies on a Mac, the desktop's own on Linux), or in a folder of your own, and opens it.
- **HTTP proxy** (Settings → Network, on Android, Mac and Windows): what the app fetches and plays (sources, extensions, the player, the browser for bot checks and sign-ins) goes through one, such as wireproxy's (`127.0.0.1:10000`) or a VPN's; this device and your home network are reached without it. It belongs to the device, so it isn't synced, but a backup keeps it. On a Mac the browser's pages use it from macOS 14.
- **Profiles** with their own picture (one of the app's, or a photo from your gallery, a GIF's first picture; pictures that move are earned in Frames), colours, list and history, extensions of their own or shared, and an optional PIN or password. Tap the picture at the top for **your profile's page** (time watched on all your devices, titles watched, Keep watching, what you're reading, My list and your collections, what your trackers say you're watching, music played lately with your playlists and artists, downloads and the room they take, the kinds you watch most, and the trackers and debrid services you're signed in to) or to switch to another profile.
- **Private space**: each profile can have a hidden place of its own for NSFW, with its own extensions, Keep watching, lists and searches; NSFW extensions and Hentai in Explore show only there. Its extensions' files are encrypted while it's locked; what you download inside it is listed only there, as ordinary files you can copy elsewhere. Nothing outside it shows that it's there. Hold the source's name on Home for 3 seconds and type its password (the first time, the password you choose makes it); inside, choose another way in, how soon it locks, whether a video or music pauses when you switch to another window or leave the app (on at first), or move extensions in. It locks when you leave the app and is encrypted with its password (a forgotten one can't be recovered, but with its line shown the profile's spaces can be removed, with all in them); while it's open nothing goes to Discord, friends or trackers, its watch time doesn't count, its extensions' settings stay inside, the lock screen shows only "StreamLah", there's no watch party, nothing of it is cached on disk unencrypted, and screenshots and screen sharing leave the app out (Android, Mac, Windows; iPhone's app switcher shows it blank). It syncs, sealed, and is in backups locked with a password. Its settings are under **Settings → Profile → Private space**, shown only while it is open, or always once the StreamLah logo at the foot of Settings is tapped 7 times (7 more hide it again; synced with your settings), where it also opens it.
- **Sync**: your Keep watching, list, collections, profiles (and their own pictures, and how long each has watched), settings (the category in use, categories on or off, each category's source, where your sources show and in what order among them), keys, sign-ins (trackers and media servers), media servers, search history, extensions (the directory Discover reads, lists, installed extensions and their own settings, Stremio add-ons, your groups of them and how their rows are arranged, Nuvio lists, Live TV playlists, your Favourites and groups of channels), each profile's friends (its key, handle, friends, requests and blocks), each profile's frames (those earned, the one worn and what earns them), each profile's private space (sealed with its own password) and the names you give your devices on all your devices; a new one joins with six digits (or a QR code) another shows; each device installs what another added. Everything is encrypted with your code before it leaves the device. Works alongside SkyStream Dev.
- **Friends**, without accounts (your profile's page → Friends): each profile picks an **@handle** (checked as you type) and adds friends by their exact handle, by a six-digit code it shows (with a QR code and a link), or by theirs; each way sends a request that the other accepts. Nicknames, remove and block. Friends who are in the app now have a green dot, and what they watch shows under their name (each can turn either off); friends online show on Home too, with their invitations to join; friends are asked into your watch party with one press, and you can ask to be let into theirs. A friend's page has their card and ways to watch with them, and what they chose to show (hours watched, taste, what they watched lately, their list; all off until turned on). Chat with a friend, and send them a title from its page: it opens on their device. In a chat: replies, reactions, Seen and writing…, and a moment of a video sent from the player that plays from there. Plan a watch party for later (Going / Maybe / Can't, a reminder as it starts, the host starts it and those going are asked in), watch a series along with a friend (each sees which episode the other is at, told when they get ahead), and Your friends like on Home. Which friend rows Home has (planned parties at first; what friends watched and like when turned on), their order and where they go are chosen in Settings → Appearance or on Your page for friends; Friends online, Live TV and Keep watching stay at the top. Chats, plans and series along sync and back up. Requests, invitations and who is here arrive at once while the app is open. Each profile has a key of its own, made on the device: the server only knows handles and passes on messages sealed for the friend alone. Your friends, requests, handle and what friends may see sync and back up per profile; the key goes to your other devices through sync and into backups locked with a password.
- **Frames**, like a game's (your profile's page → Frames): 30 frames around a profile's picture, some glowing or moving, and moving pictures (a robot, a cat, a ghost, a slime). Earned by hours watched (Bronze 10 h to Legend 5,000 h, the newest worn at once), by opening StreamLah in a season (Lunar New Year, Hari Raya, Songkran, sakura season, Mid-Autumn, Deepavali, Halloween, Christmas), by things done (hosting watch parties, finishing series, days watched, nights, sources, friends), and by tips on StreamLah's Buy Me a Coffee page (Supporter, Seraph); hours and days count from the watch history kept before frames came. A card says when one is earned, to wear it or choose another; the page shows every frame, how to get it and how far along you are. Friends and watch parties see the frame you wear, and a party hears when someone gets one. Frames sync and back up per profile. Two more, **Founder** and **Moderator**, are the StreamLah team's: given from a list on the server, checked by every app and the party server so nobody can fake them, with a FOUNDER or MOD tag by the name in a party's chat.
- **Watch party**: watch in step with friends, each on their own device, with chat. Rooms are shared with SkyStream Dev. Copy invite gives a message with a link that opens StreamLah in the party; Announce on Discord puts the party in #watch-party on StreamLah's Discord, for anyone there to join. The host can kick someone out of the room, and a card says who joined or left. One who hasn't the host's extension installs it from the host's list with one press, and plays along.
- Trakt, Simkl, AniList and MyAnimeList, so what you watch is marked there too; and TMDB, whose watchlist and rated films show in Library, a film you watch leaving its watchlist.

<p align="center">
  <img src="docs/screenshots/desktop-profiles.jpg" alt="Profiles: who's watching" width="49%">
  <img src="docs/screenshots/desktop-sync.jpg" alt="Sync across your devices" width="49%">
</p>

**On every screen**
- **TV**: made for a remote, with focus you can always see, and a question before leaving the app by mistake.
- **Computers**: mouse, trackpad and keyboard, full screen, scroll bars, and a window that remembers its size.
- **Phones**: a header that stays at hand and a masthead you can swipe.
- 18 languages, light and dark looks with 8 colours, and a "light graphics" mode for slower TV boxes.
- **Updates itself** on Android, Android TV, Mac, Windows and Linux: you're told when there's a new version, and one press installs it.

<details>
<summary><b>More screenshots</b></summary>

![Categories: Movies & Dramas, Anime, Manga, Novels and Music](docs/screenshots/desktop-categories.jpg)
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

StreamLah starts empty, and names no lists of extensions itself. **Extensions → Discover** asks for a directory, by its code (a short link, as CloudStream's lists have) or its address: a directory is a file that names lists of extensions (`{"lists":[{"kind","url"}],"picks":[…]}`), and giving one installs nothing. Discover then has every extension in the lists it names, and the lists you have added yourself, in one place to search by what you want ("korean drama", "anime", "football") and filter by what it's for, language, which app's and whether it works; each says in a sentence what it's for, and installs with one press (its list is added with it, so it updates as any other), then says where it went, with a way there. Its front has rows like a store's: **Start here** (a few the directory picks, first while you are new), your own lists, and one for each thing people come for; it starts in your language and English. Each has a page of its own that says how it works. **Change directory** there reads another, or none; **Settings → Extensions → Discover** shows the one in use. Or add them in **Settings → Extensions**: a CloudStream repository by its address or short code (for example `csasian` for [CloudStream Asian](https://github.com/Latrixz/cloudstream-asian)), Stremio add-ons by their address (ones with streams alone, such as Comet or Torrentio, play Explore's films and shows), SkyStream plugins by the address or short code of their list, or Nuvio scrapers. Torrents play through a debrid service you have a key for, or with peers once you turn that on, both under **Settings → Services and keys**. Extensions are made by others; StreamLah doesn't host, choose or check what they offer.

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
- **[Mihon](https://github.com/mihonapp/mihon)** and **[Aniyomi](https://github.com/aniyomiorg/aniyomi)**: their extension APIs, which StreamLah runs so that their manga and anime extensions work here.
- **[TorrServer](https://github.com/YouROK/TorrServer)** and **[anacrolix/torrent](https://github.com/anacrolix/torrent)** for torrents with peers, and **[Mangatan](https://github.com/1Selxo/Mangatan)** and **[openjdk-mobile](https://github.com/openjdk-mobile)** for Java on the iPhone.
- **[mpv](https://mpv.io/)** and **[MPVKit](https://github.com/mpvkit/MPVKit)**, **[Media3 / ExoPlayer](https://github.com/androidx/media)**, **[FFmpeg](https://ffmpeg.org/)**, **[Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/)**, **[Coil](https://coil-kt.github.io/coil/)**, **[OkHttp](https://square.github.io/okhttp/)**, and the **OpenJDK** project.
- **[Audius](https://audius.co)**, **[Radio Browser](https://www.radio-browser.info)**, **[LRCLIB](https://lrclib.net)**, **[MusicBrainz](https://musicbrainz.org)** and the **[Cover Art Archive](https://coverartarchive.org)** for music, its words and its pictures.
- **TMDB** and **AniList** for Explore, and TMDB as a tracker (this product uses the TMDB API but is not endorsed or certified by TMDB), **AniSkip** and **IntroDB** for skipping, **IMDb** and **YouTube** for trailers.
- **Trakt**, **Simkl**, **AniList** and **MyAnimeList** for keeping track of what you watch. StreamLah uses Trakt but is not endorsed or certified by Trakt.
- The fonts **Bricolage Grotesque**, **Figtree**, **Nunito**, **Oswald**, **Patrick Hand** and **Pixelify Sans** (SIL Open Font License).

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
