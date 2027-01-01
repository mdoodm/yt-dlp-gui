# Changelog

Desktop versions are tagged `vX.Y.Z` (Windows, Linux script and Flatpak). The Android app has its own version, tagged `android-vX.Y.Z`.

## Android 1.5.1

### Fixed
- **Only your yt-dlp GUI folder is listed again.** 1.5.0 showed audio and video from the whole Downloads folder in History, and queued it in the player. Both are back to Downloads › yt-dlp GUI and its subfolders. History still finds its own files if you move them elsewhere in Downloads.

## Android 1.5.0

### Added
- **Search and filter History.** A search box finds downloads by title or file name, and the All, Audio and Video buttons narrow the list. Back clears the search.
- **Delete file.** History's menu can now delete a file from your phone, after a confirmation. Files another app saved ask for Android's permission first.
- **Sleep timer.** In the player, stop playback after 15, 30 or 45 minutes, an hour, or at the end of the current item. It fades out gently and works with the screen locked.
- **Play when it's done.** When you share a link, or add one on the Queue, you can choose to play it as soon as it's saved. If the app isn't open you get a "Ready to play" notification instead.

- **All of Downloads.** History's last section, now "Also in Downloads", covers your whole Downloads folder and not only yt-dlp GUI. It also lists more file types, such as M4B and MPG. Types the player can't read, such as WMV, open in another app.

### Fixed
- **Older files that wouldn't play.** When Android refuses access to a file, the app now says so and offers the permission, instead of saying the file was moved or deleted.
- **Limited access on Android 14 and later.** If you allow only some videos, that choice now lasts, and History has a Change button to pick more.
- **Files that moved.** History finds a file again after it was moved within Downloads or indexed again by Android.
- **The wrong file playing.** If the file you tap can't be played, the player stops and says why, instead of jumping to the next one. It also tells you when your phone can't decode a file's picture or sound.
- **Large folders.** Starting playback no longer looks up files on the main thread, and it queues the files around the one you tapped, not your whole library.

### Changed
- **Clearer versions in Settings.** The app and yt-dlp, the download engine, are now labelled separately, so it's clear which version is which.
- **Smaller download.** The APK is about 60 MB instead of 83 MB.
- **Large text.** With very large text sizes, Settings no longer scrolls under the status bar, History keeps its thumbnails, and the mini-player stays compact.

## Android 1.4.0

### Added
- **Other media in the download folder.** History has a new section, "Also in this folder". It lists audio and video in Downloads › yt-dlp GUI and its subfolders that aren't in History: files you removed from the list, or files another app saved there. Tap a file to play it in the player, with the same queue, mini-player and picture-in-picture. Open with and Share work too. Seeing other apps' files needs the music and video read permission, which the app asks for only when you tap "Show them".

## Desktop 1.4.1

### Added
- **Tracking removed from links.** Share parameters such as YouTube's `si=`, `utm_*` and `fbclid` are stripped before a link is queued or passed to yt-dlp, whether it is typed, pasted, dropped, offered from the clipboard or restored from the saved queue. Only parameters known to be tracking go; `v`, `list`, `t` and the rest stay. The log says what was removed. On by default; turn it off in Settings, Downloads.

## Desktop 1.4.0

### Added
- **Light mode.** Settings, Appearance: choose Dark or Light. Dark stays the default, and the change applies straight away, without a restart.

### Changed
- **Signed updates.** Each release's `SHA256SUMS.txt` is signed with the project's release key, and the app checks that signature before it installs a new version of itself.
- **The app is now a small launcher plus a `ytdlpgui` folder** instead of one large file. Nothing changes for the Windows build or the Flatpak. A source copy now updates from the release's signed `yt-dlp-GUI-source.zip`. A source copy still on 1.3.0 can't fetch the new folder by itself: after updating it shows a message with a link, and you download the full release once.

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

## Android 1.3.0

### Added
- **In-app player for your downloads.** Tap a download in History to play it. Playback carries on in the background and with the screen locked, with controls in the notification and on the lock screen; headset and Bluetooth buttons work, and playback pauses when headphones are unplugged.
- **Mini-player** above the tabs while something plays: tap it for the full player, swipe it away to stop.
- **Full player** with seeking, 10-second skips, playback speed from 0.5× to 2×, subtitles on or off (embedded or saved next to the video), fullscreen, and picture-in-picture, which starts by itself when you leave the app during a video.
- **Picks up where you left off** for each video or track.
- **Quick share sheet.** Sharing a link from another app opens a small sheet over that app: choose the quality, tap Download, and you're back where you were. Several links can be shared at once. You can turn the sheet off in Settings.
- **Tracking removed from links.** `si=` and similar share-tracking parameters (`utm_…`, `fbclid` and others) are taken out before anything is downloaded or saved. On by default; Settings › Downloads.
- **Undo** after removing a download, clearing finished downloads, or clearing History.

### Changed
- **A clearer Queue.** It is grouped into Downloading, Needs attention and Done, and the add field shrinks to one line once downloads are queued.
- **Failed downloads say what went wrong in plain words** and offer the fix, such as Import cookies, Update yt-dlp or Choose quality, with the full error under Details.
- **You can see when yt-dlp is starting up**, and you can try again if it fails, instead of downloads waiting forever.
- **With Wi-Fi only on**, waiting downloads start by themselves when Wi-Fi connects, or you can start them on mobile data.
- **History** is grouped by day and marks files that were moved or deleted.
- **Settings** is reorganised into Downloads, Extras, Access and About, with separate pages for Subtitles, SponsorBlock, Embed, Cookies and App updates. "You're up to date" is a calm note, not a warning.
- **Back** from History or Settings returns to the Queue instead of closing the app.
- **Refreshed look:** stronger borders, a check mark on selected options, larger touch targets, readable at large text sizes and with TalkBack, and no flash on launch.

## Android 1.2.0

### Added
- **Quality for each link:** Best, 1080p, 720p, 480p, 360p, or audio only as MP3, M4A, Opus, FLAC or the original format. Set the default in Settings, and change a waiting link's quality from its row.
- **Subtitles:** pick languages, include auto-generated ones, embed them in the video or save them as separate files, and convert to SRT, VTT or ASS.
- **Embed metadata** (with chapters) and the thumbnail as cover art.
- **SponsorBlock:** mark sponsor reads and other segments as chapters, or remove them, choosing which segment types.
- **Cookies:** import a cookies.txt with the system file picker for age-restricted or members-only videos, and remove it again at any time.
- **History screen:** finished downloads with thumbnail, date, size and location. Open, share or download again; remove single entries or clear the list. Links you downloaded before are marked when you add them again.
- **Advanced settings:** playlist handling, file name template (with folders), speed limit, retries, parts downloaded at once, proxy, extra yt-dlp options, and a reset button.

### Changed
- A quality choice such as 720p is now a strict limit, as on the desktop: if a video has nothing at or below it, the download fails with a clear error instead of picking another size. Your quality from 1.1.0 is kept when you update.

## Android 1.1.0

### Added
- **Update check frequency** (Settings, Updates): Every start, Daily, Weekly or Monthly. It covers both yt-dlp and the app.

### Changed
- Releases are signed with a new key. Uninstall 1.0.0 once before installing this version; updates install over each other from here on.

## Android 1.0.0
- First release. Downloads with yt-dlp, a queue with notifications, saving to Downloads, share-sheet links, and updates from GitHub (checksum-verified). Built for Android 16 and 17 on arm64 phones such as the Galaxy A54 5G.
