# StreamLah privacy policy

*Last updated: 7 December 2026*

StreamLah is a free, open-source media player. It has **no accounts, no ads and no analytics**, and it doesn't sell or share anything about you. This page says what it keeps and what it sends, and to whom.

## On your device

Your profiles, Keep watching, My list, collections, downloads, searches and settings are kept on your device only. So are the links each episode last played with (to play it again at once; turn this off under **Settings → Player → Play the last link again**): they are not synced or backed up.

Logins to Trakt, Simkl, AniList and MyAnimeList, and any API keys you enter, are kept on your device, encrypted where the system allows (the Android Keystore on Android). Each profile keeps its own.

## What is sent, and only when you use it

- **Sources you add** (CloudStream extensions, Stremio add-ons, SkyStream plugins, Nuvio scrapers) are made by others. When you browse or play, StreamLah asks their sites what they offer, as a browser would. StreamLah doesn't control those sites.
- **Trakt, Simkl, AniList and MyAnimeList**, only if you sign in to them: StreamLah sends them what you watch (the title, the episode, and how far you got) so it is marked on your account there. It also reads your lists there (what you're watching or reading, plan to, have finished, put on hold or dropped, and how far you got) to show them in Library and Keep watching; a copy is kept on your device for that profile, and goes when you sign out. It reads nothing else from your account. Sign out under **Settings → Trackers**, or remove StreamLah's access on the service's own site (for Trakt: [trakt.tv/oauth/authorized_applications](https://trakt.tv/oauth/authorized_applications)).
- **Discord, on Mac and Windows**, while the Discord app is open on the same computer: StreamLah tells it what you watch, read or listen to (the title, episode, chapter or song and its artist, poster or cover, and time), and Discord shows that as your status to people who can see it. It goes only to the Discord app on your computer, which passes it on. On by default; turn it off under **Settings → Watching and history → Show on Discord**.
- **Explore and title details**: titles and pictures are asked of TMDB and AniList.
- **Skipping intros**: the title and episode are sent to AniSkip and IntroDB to find where intros and credits are.
- **Subtitles**: the title is sent to the subtitle services you use (OpenSubtitles, SubDL, SubSource and others), with your own key where you entered one.
- **Torrents**, only if you turn on **Play with peers** (under **Settings → Services and keys**): while a torrent plays, your device downloads it from other people and shares the parts it has with them, and they see its internet address.
- **Debrid services** (Real-Debrid, AllDebrid, TorBox), only if you enter a key for one: the torrent you choose to play is sent to that service, with your key.
- **Reading novels aloud with online voices**, only if you turn on **Online voices** (under **Settings → Novel reader**): the text being read aloud is sent to Microsoft's speech service (the one behind Edge's Read aloud), a sentence at a time, and the speech comes back. Off by default; the device's own voices send nothing.
- **Music**: what you search for, browse and play in Music is asked of Audius and Radio Browser (a station you play is counted there, as it asks), and of your own Subsonic server where you add one (your name and a token made from your password; the password itself where the server can't take a token). For a song's words, its title, artist, album and length are sent to LRCLIB; for a song with no picture, its title and artist to MusicBrainz, and the picture is fetched from the Cover Art Archive. Music sources from lists you add by address are made by others: they are asked as those lists' sites, as extensions are. Liked songs, playlists, artists you follow and what you played lately stay on your device, and go to the sync server encrypted only if sync is on.
- **Updates**: StreamLah asks GitHub, about once a day, whether a newer version is out.

## Backups

A backup is a file saved where you choose; nothing is sent anywhere. Without a password it holds your lists, profiles, settings, extensions and API keys in plain text, but no sign-ins. With a password, the whole file is encrypted (AES-GCM, with a key made from the password by PBKDF2) and it also holds your sign-ins to trackers and media servers. A forgotten password can't be recovered.

## Sync (off unless you turn it on)

Turned on, sync keeps your Keep watching, list, collections, music (liked songs, playlists, artists, what was played lately, and your lists of music sources with those turned on), profiles, settings, search history, API keys, sign-ins to trackers and media servers (with their passwords), media servers and extensions (the addresses of your extension lists, which extensions are installed from them, Stremio add-ons, Nuvio lists, Live TV playlists, including the text of a playlist added from a file, and the channels kept on Home) the same on your devices. They are stored on StreamLah's sync server (on Cloudflare) under your sync code; the server keeps only a scrambled form (a hash) of the code. Everything StreamLah sends there apart from what SkyStream Dev reads (Keep watching and My list of CloudStream sources, profiles) is encrypted with the code before it leaves your device, sign-ins and passwords included. Sync data nobody has used for 6 months is deleted. Turn sync off in **Settings → Sync** to stop; stop on every device and the data is deleted after 6 months.

## Watch party

In a watch party, the people in the room share play, pause, the place in the video, their profile name and picture, and the chat. These pass through StreamLah's party server (on Cloudflare) while the room is open.

## Children

StreamLah isn't made for children under 13 and doesn't knowingly collect anything about them.

## Questions

Ask on [Telegram](https://t.me/streamlah) or in [GitHub Issues](https://github.com/Latrixz/streamlah/issues). Changes to this policy are made here, in the open.

StreamLah uses Trakt but is not endorsed or certified by Trakt.
