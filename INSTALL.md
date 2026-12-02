# Installing and updating StreamLah

Every file is on the [latest release](https://github.com/Latrixz/streamlah/releases/latest).
Once StreamLah is installed, it tells you when a new version is out and updates itself on Android, Android TV, Mac and Windows.

| Your device | File |
|---|---|
| Android phone or tablet | `streamlah-android-arm64-v8a-…apk` |
| Android TV, TV box, or an older phone | `streamlah-android-armeabi-v7a-…apk` (32-bit: works on every TV) |
| Mac (Apple chip: M1 or newer) | `streamlah-macos-arm64-…dmg` |
| Windows 10 or 11 (64-bit) | `streamlah-windows-x64-…zip` |
| iPhone or iPad | `streamlah-ios-unsigned-…ipa` (sideload) |

Short links that always lead to the newest file: `streamlah-assistant.airroom.workers.dev/android`, `/tv`, `/mac`, `/windows`, `/iphone`.

---

## Android phone or tablet

**Install**
1. Download the arm64 `.apk` on the phone (or open the short link `…/android`).
2. Open it. If Android says installing from this app isn't allowed, tap **Settings**, turn on **Allow from this source**, go back, and tap **Install**.
3. Open StreamLah.

**Update**
StreamLah offers new versions by itself. Tap **Update now**, then **Update** when Android asks.
The first time, Android asks you to allow installs from StreamLah: turn on **Allow from this source**, go back, and tap **Update now** once more (Settings → Version).
After updating, Android shows "StreamLah updated. Tap to open".

## Android TV or TV box

**Install** (pick one way)
- **Downloader app** (free on the Play Store): open it, type `streamlah-assistant.airroom.workers.dev/tv`, and install when it has downloaded.
- **From your phone**: send the 32-bit `.apk` with an app such as *Send Files to TV* or *LocalSend*, then open it on the TV.
- **USB stick**: copy the `.apk` onto it and open it with the TV's file manager.

Android TV asks once to allow installs from the app you used (Downloader, a file manager…): allow it and install.
Use the 32-bit file (`armeabi-v7a`): it works on every TV. The 64-bit one only installs on 64-bit boxes.

**Update**
Same as a phone: StreamLah offers it, you press **Update now** and then **Update**. The first time, allow installs from StreamLah when the TV asks, then press **Update now** again in Settings → Version.

## Mac

**Install**
1. Open the `.dmg` and drag **StreamLah** onto **Applications**.
2. The first time, macOS says it can't check the app (it isn't from the App Store). Open **System Settings → Privacy & Security**, scroll down, and press **Open Anyway**. Or, in Terminal: `xattr -cr /Applications/StreamLah.app`
3. Open StreamLah.

**Update**
StreamLah offers new versions by itself. Press **Update now**: it downloads, closes, puts the new version in place and opens again.
Keep StreamLah in **Applications** (not inside the `.dmg`) so it can update.

## Windows

**Install**
1. Unzip the `.zip` into a folder of your own, for example **Documents\StreamLah**. Not Program Files: StreamLah can't update itself there.
2. Open **StreamLah.exe**. If Windows shows "Windows protected your PC", press **More info → Run anyway**.
3. For a shortcut, right-click StreamLah.exe → **Show more options → Pin to Start** (or **Send to → Desktop**).

**Update**
StreamLah offers new versions by itself. Press **Update now**: it downloads, closes, puts the new version in its folder and opens again.

## iPhone or iPad

An iPhone only installs apps from the App Store, unless you sideload them yourself:

**Install**
1. On a Mac or PC, install **Sideloadly** (or **AltStore**).
2. Connect the iPhone, drag the `.ipa` into Sideloadly, enter your Apple ID and press **Start**.
3. On the iPhone: **Settings → General → VPN & Device Management**, tap your Apple ID and **Trust**.
4. With a free Apple ID, apps stop opening after 7 days: open Sideloadly again with the iPhone connected to refresh it (AltStore does this by itself).

**Update**
An iPhone can't update StreamLah by itself. When StreamLah says a new version is out, press **Open the download page**, download the new `.ipa`, and install it the same way. Your profiles, list and history stay.

---

**Help**: the StreamLah group on Telegram, [t.me/streamlah](https://t.me/streamlah) (send `/install` to the StreamLah Assistant there), or [Discord](https://discord.gg/8nm4Y8nuhu).
