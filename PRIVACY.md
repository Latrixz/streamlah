# StreamLah privacy policy

*Last updated: 5 December 2026*

StreamLah is a free, open-source media player. It has **no accounts, no ads and no analytics**, and it doesn't sell or share anything about you. This page says what it keeps and what it sends, and to whom.

## On your device

Your profiles, Keep watching, My list, collections, downloads, searches and settings are kept on your device only.

Logins to Trakt, Simkl, AniList and MyAnimeList, and any API keys you enter, are kept on your device, encrypted where the system allows (the Android Keystore on Android). Each profile keeps its own.

## What is sent, and only when you use it

- **Sources you add** (CloudStream extensions, Stremio add-ons, SkyStream plugins, Nuvio scrapers) are made by others. When you browse or play, StreamLah asks their sites what they offer, as a browser would. StreamLah doesn't control those sites.
- **Trakt, Simkl, AniList and MyAnimeList**, only if you sign in to them: StreamLah sends them what you watch (the title, the episode, and how far you got) so it is marked on your account there. It also reads your lists there (what you're watching or reading, plan to, have finished, put on hold or dropped, and how far you got) to show them in Library and Keep watching; a copy is kept on your device for that profile, and goes when you sign out. It reads nothing else from your account. Sign out under **Settings → Trackers**, or remove StreamLah's access on the service's own site (for Trakt: [trakt.tv/oauth/authorized_applications](https://trakt.tv/oauth/authorized_applications)).
- **Discord, on Mac and Windows**, while the Discord app is open on the same computer: StreamLah tells it what you watch or read (the title, episode or chapter, poster and time), and Discord shows that as your status to people who can see it. It goes only to the Discord app on your computer, which passes it on. On by default; turn it off under **Settings → Watching and history → Show on Discord**.
- **Explore and title details**: titles and pictures are asked of TMDB and AniList.
- **Skipping intros**: the title and episode are sent to AniSkip and IntroDB to find where intros and credits are.
- **Subtitles**: the title is sent to the subtitle services you use (OpenSubtitles, SubDL, SubSource and others), with your own key where you entered one.
- **Torrents**, only if you turn on **Play with peers** (under **Settings → Services and keys**): while a torrent plays, your device downloads it from other people and shares the parts it has with them, and they see its internet address.
- **Debrid services** (Real-Debrid, AllDebrid, TorBox), only if you enter a key for one: the torrent you choose to play is sent to that service, with your key.
- **Updates**: StreamLah asks GitHub, about once a day, whether a newer version is out.

## Sync (off unless you turn it on)

Turned on, sync keeps your Keep watching, list, collections and profiles the same on your devices. They are stored on StreamLah's sync server (on Cloudflare) under your sync code; the server keeps only a scrambled form (a hash) of the code. API keys and collections are encrypted with the code before they leave your device. Sync data nobody has used for 6 months is deleted. Turn sync off in **Settings → Sync** to stop; stop on every device and the data is deleted after 6 months.

## Watch party

In a watch party, the people in the room share play, pause, the place in the video, their profile name and picture, and the chat. These pass through StreamLah's party server (on Cloudflare) while the room is open.

## Children

StreamLah isn't made for children under 13 and doesn't knowingly collect anything about them.

## Questions

Ask on [Telegram](https://t.me/streamlah) or in [GitHub Issues](https://github.com/Latrixz/streamlah/issues). Changes to this policy are made here, in the open.

StreamLah uses Trakt but is not endorsed or certified by Trakt.
