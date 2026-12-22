# YT-DLP GUI for Android

A native Android build of the downloader: paste or share links, pick a preset, and downloads land in `Downloads/yt-dlp GUI`. It bundles yt-dlp, Python and ffmpeg through [youtubedl-android](https://github.com/JunkFood02/youtubedl-android) and keeps yt-dlp up to date on its own.

- **Targets:** Android 16 (API 36); runs on Android 10+ (minSdk 29) and is meant to run on Android 17 as well.
- **Devices:** the release APK is arm64-v8a only, which is what the Samsung Galaxy A54 5G uses. Debug builds also include x86_64 so they run in Waydroid and emulators.
- **Features:** download queue with progress, Retry and Retry all, the queue survives restarts, a quick share sheet to pick the quality from any app, quality per link (Best, 1080p, 720p, 480p, 360p, or audio as MP3, M4A, Opus, FLAC), subtitles, SponsorBlock, embedded metadata and cover art, a cookies.txt for age-restricted or members-only videos, tracking parameters removed from links, a download history, a searchable download history with delete, an in-app player with a mini-player, picture-in-picture, background playback and a sleep timer, play a link as soon as it's saved, up to 3 downloads at once, optional Wi-Fi-only, finished notification, yt-dlp auto-update.

## Updating the app

The app checks this repo's GitHub releases once a day (switch it off in Settings, or use **Check for app update**). A release counts as an Android build when its tag starts with `android-v` and it carries `yt-dlp-GUI-android.apk` and `SHA256SUMS.txt`. A newer build is downloaded, checked against the checksum, and handed to Android's installer, which asks you to confirm. Android requires that confirmation, and it only accepts an update signed with the same key as the installed app, so keep your keystore safe. The first time, Android asks you to allow installs from this app.

To publish a build, bump `versionCode` and `versionName` in `app/build.gradle.kts`, then run `./release.sh`; it builds, signs, writes the checksum file and prints the `gh release create` command without running it.

## Android 16 / 17 and One UI notes

- Edge-to-edge and predictive back are handled; the UI pads for system bars and the settings page uses the system back gesture.
- Downloads run in a `dataSync` foreground service so they keep going with the screen off. Android 15+ ends such services after about six hours; the app stops cleanly then and the rows can be retried.
- Files are written with MediaStore, so no storage permission is needed. Notifications ask for permission the first time you download.
- Native libraries are 16 KB page aligned (checked with `zipalign -P 16` and the ELF headers), so the app also works on 16 KB-page devices.
- Samsung One UI may still put apps to sleep. If downloads stop in the background, set the app's battery usage to **Unrestricted** (Settings has a shortcut).
- To sideload, turn off **Auto Blocker** (Settings > Security and privacy) or allow installs from your file manager.
- Android 17 (API 37) is not yet a compile target here because the pinned Android Gradle Plugin predates it; behaviour on 17 relies on target 36 compatibility.

## Building

Needs the Android SDK (platform 36, build-tools 36) and Podman. Gradle runs in a container:

```sh
cd android
./build.sh assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
./build.sh assembleRelease   # unsigned unless YTDLPGUI_KEYSTORE points at your keystore
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The release APK is unsigned until you sign it; Android will not install an unsigned APK. Set `YTDLPGUI_KEYSTORE` to your own keystore and `build.sh` asks for its password.

Release builds are shrunk with R8 (`isMinifyEnabled` and `isShrinkResources`); the keep rules for youtubedl-android, Jackson and commons-compress are in `app/proguard-rules.pro`, and `app/build/outputs/mapping/release/mapping.txt` turns an obfuscated crash trace back into names. `./release.sh` keeps that build's mapping as `build/release-files/mapping-<version>.txt` and in `~/.local/share/ytdlpgui-mappings/` (or `$YTDLPGUI_MAPPINGS`), since `build/` is wiped by the next release; it is never attached to a GitHub release. Decode a trace with R8's `retrace` (Android SDK `cmdline-tools`): `retrace mapping-<version>.txt trace.txt`. To try the minified code on an x86_64 emulator or Waydroid without the release key:

```sh
./build.sh assembleMinified   # app/build/outputs/apk/minified/app-minified.apk: release code, debug key, arm64 + x86_64
./build.sh assembleRelease -Pytdlpgui.extraAbi=x86_64   # or: the real release build with x86_64 added
```

The `minified` APK uses the same application ID and the debug key, so it installs over a debug build (not over a release-signed one).

By [mdoodm](https://github.com/mdoodm).
