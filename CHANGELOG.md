# Changelog

Desktop versions are tagged `vX.Y.Z` (Windows, Linux script and Flatpak). The Android app has its own version, tagged `android-vX.Y.Z`.

## Desktop 1.3.1

### Changed
- **Signed updates.** Each release's `SHA256SUMS.txt` is signed with the project's release key, and the app checks that signature before it installs a new version of itself. A copy run from source now also checks the new script against the signed checksums.

## Desktop 1.3.0

### Added
- **Update check frequency.** Settings, Setup tab: choose Every start, Daily, Weekly or Monthly for the automatic checks. Daily is the default, as before. Check now still works at any time.

## Desktop 1.2.0

### Added
- **Updates for the app itself.** The app checks GitHub for a newer version and says what it will do on your system: the Flatpak downloads a bundle and shows the one command to install it, the Windows build swaps in the new zip, and a script copy replaces its own file. Every download is checked against `SHA256SUMS.txt` first.
- **Dependencies stay current.** yt-dlp, ffmpeg and Deno update on the same schedule, with an on-first-start question instead of a surprise.
- The Settings page shows the app version, who made it, and which system it found.

### Changed
- The app is now called **YT-DLP GUI**. Colours, monospaced figures, state-coloured queue rows and a distinct Settings button.
- The green cursor in the title always blinks, faster while a download runs, including with Settings open.
- The app's own update check ignores the Android releases.

## Desktop 1.1.0

### Added
- Linux support and a Flatpak.
- A download queue: one row per link with its own status, progress and thumbnail, several downloads at once, Retry and Retry all, and a queue that survives closing the app.
- Drag and drop, links offered from the clipboard, and a notification when downloads finish.
- Keep yt-dlp, ffmpeg and Deno up to date from inside the app.

### Fixed
- Ctrl+A and paste-over-selection in the link box.

## Desktop 1.0.0
- First release: a dark-themed Windows front end for yt-dlp.

## Android 1.1.0

### Added
- **Update check frequency** (Settings, Updates): Every start, Daily, Weekly or Monthly. It covers both yt-dlp and the app.

### Changed
- Releases are signed with a new key. Uninstall 1.0.0 once before installing this version; updates install over each other from here on.

## Android 1.0.0
- First release. Downloads with yt-dlp, a queue with notifications, saving to Downloads, share-sheet links, and updates from GitHub (checksum-verified). Built for Android 16 and 17 on arm64 phones such as the Galaxy A54 5G.
