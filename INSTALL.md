# Installing and updating Streamlah

Every file is on the [latest release](https://github.com/Latrixz/streamlah/releases/latest).
Once Streamlah is installed, it tells you when a new version is out and updates itself on Android, Android TV, Mac, Windows and Linux.

| Your device | File |
|---|---|
| Android phone or tablet | `streamlah-android-arm64-v8a-…apk` |
| Android TV or TV box | `streamlah-android-tv-32bit-…apk`: **Streamlah TV**, lighter and made for a remote (works on every TV; `64bit` only on 64-bit boxes) |
| An older phone, or a TV with the whole app (manga, novels, audiobooks and the Browser too) | `streamlah-android-armeabi-v7a-…apk` (32-bit) |
| Mac (Apple chip: M1 or newer) | `streamlah-macos-arm64-…dmg` |
| Windows 10 or 11 (64-bit) | `streamlah-windows-x64-…zip` |
| Linux (most PCs and laptops) | `streamlah-linux-x64-…AppImage` |
| Linux on an ARM computer | `streamlah-linux-arm64-…AppImage` |
| Linux, as a Flatpak | `streamlah-linux-x64-…flatpak` (`arm64` for ARM) |
| iPhone or iPad | `streamlah-ios-unsigned-…ipa` (sideload) |

Short links that always lead to the newest file: `streamlah-assistant.airroom.workers.dev/android`, `/tv`, `/mac`, `/windows`, `/linux`, `/iphone`.

**Checking a download.** Each release has `SHA256SUMS.txt`: a file's SHA-256 should match its line there. The Android APKs are built by GitHub from this repository's source (`.github/workflows/android.yml`), from version 1.0.1 on, and GitHub attests to it: with the [GitHub CLI](https://cli.github.com), `gh attestation verify streamlah-android-arm64-v8a-<version>.apk -R Latrixz/streamlah` says which commit and workflow run built it. (They are signed with Streamlah's key, which stays secret, as every Android app's does.)

---

## Android phone or tablet

**Install**
1. Download the arm64 `.apk` on the phone (or open the short link `…/android`).
2. Open it. If Android says installing from this app isn't allowed, tap **Settings**, turn on **Allow from this source**, go back, and tap **Install**.
3. Open Streamlah.

**Update**
Streamlah offers new versions by itself. Tap **Update now**, then **Update** when Android asks.
The first time, Android asks you to allow installs from Streamlah: turn on **Allow from this source**, go back, and tap **Update now** once more (Settings → Version).
After updating, Android shows "Streamlah updated. Tap to open".

## Android TV or TV box

There are two apps, and either takes the other's place, keeping everything you have: **Streamlah TV** (`streamlah-android-tv-32bit-…apk`), smaller and lighter, for films, shows, anime, shorts, music and radio, which the short link `…/tv` gives; or the whole app, as on a phone (`streamlah-android-armeabi-v7a-…apk`, the short link `…/android32`). Each updates to its own next version.

**Install** (pick one way)
- **Downloader app** (free on the Play Store): open it, type `streamlah-assistant.airroom.workers.dev/tv`, and install when it has downloaded.
- **From your phone**: send the 32-bit `.apk` with an app such as *Send Files to TV* or *LocalSend*, then open it on the TV.
- **USB stick**: copy the `.apk` onto it and open it with the TV's file manager.

Android TV asks once to allow installs from the app you used (Downloader, a file manager…): allow it and install.
Use a 32-bit file (`tv-32bit` or `armeabi-v7a`): it works on every TV. The 64-bit one only installs on 64-bit boxes.

**Update**
Same as a phone: Streamlah offers it, you press **Update now** and then **Update**. The first time, allow installs from Streamlah when the TV asks, then press **Update now** again in Settings → Version.

## Mac

**Install**
1. Open the `.dmg` and drag **Streamlah** onto **Applications**.
2. The first time, macOS says it can't check the app (it isn't from the App Store). Open **System Settings → Privacy & Security**, scroll down, and press **Open Anyway**. Or, in Terminal: `xattr -cr /Applications/StreamLah.app`
3. Open Streamlah.

**Update**
Streamlah offers new versions by itself. Press **Update now**: it downloads, closes, puts the new version in place and opens again.
Keep Streamlah in **Applications** (not inside the `.dmg`) so it can update.

## Windows

**Install**
1. Unzip the `.zip` into a folder of your own, for example **Documents\StreamLah**. Not Program Files: Streamlah can't update itself there.
2. Open **StreamLah.exe**. If Windows shows "Windows protected your PC", press **More info → Run anyway**.
3. For a shortcut, right-click StreamLah.exe → **Show more options → Pin to Start** (or **Send to → Desktop**).

**Update**
Streamlah offers new versions by itself. Press **Update now**: it downloads, closes, puts the new version in its folder and opens again.

## Linux

Works on Ubuntu 22.04 or newer, Linux Mint 21 or newer, Debian 12, Fedora, Arch, and most other distributions from 2022 on. The player comes inside. Websites, sign-ins (AniList, MyAnimeList) and "I'm not a robot" checks open in your system's own WebKitGTK 4.1, which most desktops have; where yours lacks it, Streamlah's Browser says what to install (on Ubuntu, Mint and Debian: `sudo apt install libwebkit2gtk-4.1-0`).

**Install**
1. Download the `.AppImage`: `x64` for almost every PC and laptop, `arm64` only for ARM computers. Keep it in a folder of your own, for example `~/Applications`.
2. Allow it to run: right-click it → **Properties → Permissions → Allow executing file as program**. Or in a terminal: `chmod +x streamlah-linux-*.AppImage`
3. Open it. Streamlah adds itself to your apps menu, so you can start it from there next time.

If it doesn't open, your system may lack FUSE, which AppImages use: `sudo apt install fuse3` (Ubuntu, Mint, Debian) or `sudo dnf install fuse3` (Fedora).

**Update**
Streamlah offers new versions by itself. Press **Update now**: it downloads, puts the new version in place of the old file and opens again.

**Or as a Flatpak**
If you prefer Flatpak (Fedora, Linux Mint and many others have it already; on Ubuntu: `sudo apt install flatpak`):
1. Download the `.flatpak`: `x64` for almost every PC, `arm64` for ARM computers.
2. Install it with your software centre (open the file), or in a terminal: `flatpak install --user streamlah-linux-*.flatpak`. The first time, Flatpak also brings the GNOME runtime Streamlah runs on (about 400 MB), which has all it needs.
3. Open Streamlah from your apps menu, or `flatpak run com.streamlah.app`.

To update, install the new `.flatpak` the same way: your library, settings and extensions stay. Streamlah tells you when there is one; it can't replace itself inside Flatpak's sandbox. It may save downloads only to your Downloads folder.

## iPhone or iPad

An iPhone only installs apps from the App Store, unless you sideload them yourself:

**Install**
1. On a Mac or PC, install **Sideloadly** (or **AltStore**).
2. Connect the iPhone, drag the `.ipa` into Sideloadly, enter your Apple ID and press **Start**.
3. On the iPhone: **Settings → General → VPN & Device Management**, tap your Apple ID and **Trust**.
4. With a free Apple ID, apps stop opening after 7 days: open Sideloadly again with the iPhone connected to refresh it (AltStore does this by itself).

**Update**
An iPhone can't update Streamlah by itself. When Streamlah says a new version is out, press **Open the download page**, download the new `.ipa`, and install it the same way. Your profiles, list and history stay.

---

**Help**: the Streamlah group on Telegram, [t.me/streamlah](https://t.me/streamlah) (send `/install` to the Streamlah Assistant there), or [Discord](https://discord.gg/8nm4Y8nuhu).
