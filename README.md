# YT-DLP GUI

A dark-themed desktop app for Windows and Linux for [yt-dlp](https://github.com/yt-dlp/yt-dlp): paste links, pick options, and download, with no command line needed. On Windows it ships as a standalone `.exe` with yt-dlp bundled inside; on Linux it's available as a Flatpak.

![Simple mode](docs/simple-mode.png)

## Features

- **Simple and advanced modes.** Simple mode shows only the essentials (General and Format). Switch on **Advanced mode** to show every option, a live command preview and **List formats**. If options you can't see are changed from their defaults, the header says so.
- **Download queue.** Every pasted link becomes a row with its title, live status and its own progress bar. Up to several links download at once (Settings → Downloads at once), rows show the video's title and thumbnail while they wait, you can keep adding more while it runs, a failed link doesn't block the rest, and each row (or **Stop all**) can be stopped or removed. Failed or stopped rows have **Retry** (and there's **Retry all**). The queue is remembered between sessions: links that were waiting or interrupted come back as stopped rows, and nothing starts until you press Retry.
- **Quality of life.** Drag links or text files onto the window (where tkdnd is available), get offered links copied to the clipboard, and receive a desktop notification when a batch finishes. Each can be switched off in Settings.
- **Format choice:** video + audio with a resolution cap and container, audio only (mp3, m4a, opus, flac, wav…), or your own `-f` format string.
- **Subtitles:** download, auto-generated, embed, convert to srt/vtt/ass/lrc.
- **Post-processing:** embed metadata, thumbnail and chapters; save the thumbnail, description or info JSON; SponsorBlock (mark or remove segments).
- **Playlists and clips:** single video or the whole playlist, item ranges, a download archive that skips videos you already have, time-range clips, split by chapter.
- **Network:** rate limit, retries, concurrent fragments, sleep, proxy.
- **Authentication:** cookies from your browser or a cookies file, username / password / 2FA, video passwords, `.netrc`. Passwords are never saved to disk and show as `********` in the preview and the log.
- **One-click setup:** a banner offers to install whatever is missing, and Settings (Ctrl+,) installs or updates yt-dlp, ffmpeg and Deno from their official GitHub releases, optionally automatically. With automatic updates on, YT-DLP GUI itself is updated too: a source `.pyw` is replaced in place (the old file is kept as `.bak`), and the Windows build downloads the release, checks it against `SHA256SUMS.txt` and installs it when you click **Restart to finish update**. On the Flatpak, which cannot replace itself, it downloads `YT-DLP-GUI-<arch>.flatpak` from the release, checks it against `SHA256SUMS.txt`, and gives you the `flatpak install --user --reinstall` command (copied to your clipboard). Settings shows which system the app detected, and every download is chosen for it: Windows or Linux, x86_64 or aarch64. No admin rights or installers needed.
- **Live log** with colour-coded output and a single updating progress line. It can be expanded to fill the window.
- **Remembers your settings** between sessions (`%APPDATA%\yt-dlp-gui\settings.json` on Windows, `~/.config/yt-dlp-gui/settings.json` on Linux).

| Advanced mode | Settings |
|---|---|
| ![Advanced mode](docs/advanced-mode.png) | ![Setup tab](docs/setup-tab.png) |

## Requirements

- Windows 10 or 11 (64-bit), or Linux (x86_64 or aarch64).
- To run from source: Python 3.10+ with Tkinter (included in the python.org installer). The app uses only the standard library, so there's no `requirements.txt`. `requirements-build.txt` lists what's needed to build the exe.

## Getting started

### Option A: the prebuilt app

1. Build it (see below) or download `yt-dlp-GUI-win64.zip` from this repo's Releases.
2. Extract it somewhere you can write to, e.g. `C:\Tools\`, and run `yt-dlp-GUI\yt-dlp-GUI.exe`.
3. On first run, click **Install now** in the banner (or open **Settings**) to fetch ffmpeg and Deno (about 250 MB). yt-dlp is already included in `bin\`.

Windows SmartScreen may warn you because the exe is unsigned. Choose **More info → Run anyway**.

The app ships as a folder rather than a single exe on purpose. A single-file exe has to unpack about 2,000 files into `%TEMP%` every time it starts, which antivirus scanners and sandbox reports (e.g. VirusTotal) flag as "dropping files". The folder version starts faster and writes nothing at startup.

### Option B: run from source

```bat
git clone <this repo>
cd yt-dlp-gui
pythonw yt_dlp_gui.pyw
```

Double-clicking `yt_dlp_gui.pyw` also works. Click **Install now** to get yt-dlp, ffmpeg and Deno.

### Linux (Flatpak)

Build and install it locally with [flatpak-builder](https://docs.flatpak.org/en/latest/flatpak-builder.html):

```sh
flatpak-builder --user --install --force-clean build-dir flatpak/io.github.mdoodm.YtDlpGui.yml
flatpak run io.github.mdoodm.YtDlpGui
```

Then click **Install now** to get yt-dlp, ffmpeg and Deno. They are stored in `~/.var/app/io.github.mdoodm.YtDlpGui/data/yt-dlp-gui/bin`. The Flatpak can write to `~/Downloads`, `~/Videos` and `~/Music`; the app checks that the output folder is writable and explains how to grant access if it isn't, either with `flatpak override --user --filesystem=<path> io.github.mdoodm.YtDlpGui` or Flatseal. Notifications go through the desktop portal, and drag and drop works on x86_64 builds. "Cookies from browser" can't read browsers outside the sandbox; use a cookies file instead.

To run from source on Linux, install Python 3.10+ with Tk (e.g. `python3-tkinter` on Fedora, `python3-tk` on Debian/Ubuntu) and run `python3 yt_dlp_gui.pyw`.

### Android

An Android build (Android 10 and up, tuned for Android 16 and the Galaxy A54 5G) lives in [android/](android/README.md).

### Publishing a Flatpak update

Run `flatpak/make-bundle.sh`, then attach `flatpak/out/*` to a GitHub release tagged to match `APP_VERSION`. Without that asset, Flatpak users only see that a new version exists.

## Building (Windows exe)

Double-click **`build.bat`**, or run `build.bat /nopause` from a terminal. It will:

1. create an isolated build environment in `.build-venv\` and install the pinned PyInstaller from `requirements-build.txt`;
2. download `bin\yt-dlp.exe` if it isn't already there;
3. build the app folder `dist\yt-dlp-GUI\` (`yt-dlp-GUI.exe`, its `_internal\` files, and yt-dlp in `bin\`);
4. zip it as `dist\yt-dlp-GUI-win64.zip` (about 33 MB), ready to share.

Want a single portable exe instead? Run **`build.bat /onefile`** to get `dist\yt-dlp-GUI.exe` (about 32 MB) with yt-dlp bundled inside. It's more convenient to carry around, but it unpacks itself to `%TEMP%` on every launch (see above).

Your system Python packages are not touched.

## Where things are stored

| What | Where |
|---|---|
| yt-dlp, ffmpeg, Deno | A `bin` folder next to the app (or `%LOCALAPPDATA%\yt-dlp-gui\bin` / `~/.local/share/yt-dlp-gui/bin` if that folder isn't writable) |
| Settings | `%APPDATA%\yt-dlp-gui\settings.json` or `~/.config/yt-dlp-gui/settings.json` (passwords excluded) |

The app puts its `bin` folder first on the `PATH` it passes to yt-dlp, so the installed ffmpeg and Deno are used automatically. You can also point it at your own `yt-dlp` / `yt-dlp.exe` and ffmpeg folder on the Setup tab.

## Why Deno?

YouTube now requires a JavaScript runtime to unlock most formats, and yt-dlp uses [Deno](https://deno.com) for this. Without it, most YouTube downloads fail with *"Requested format is not available"*. Other sites work without it.

## Project layout

```
yt_dlp_gui.pyw          the whole app (Tkinter, standard library only)
build.bat               builds dist\yt-dlp-GUI\ and its zip (or one exe with /onefile)
requirements-build.txt  build-only dependency (PyInstaller, pinned)
icon.ico                app icon (Windows)
icon.png                app icon (Linux)
flatpak/                Flatpak manifest, launcher, desktop entry and metainfo
docs/                   screenshots for this README
```

## Third-party software

This app is a front end. The full list, with licenses and source links, is in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md). In short, the components it bundles or downloads keep their own licenses:

- [yt-dlp](https://github.com/yt-dlp/yt-dlp): Unlicense (bundled in the exe)
- [FFmpeg builds by yt-dlp](https://github.com/yt-dlp/FFmpeg-Builds): GPL (downloaded on request, not bundled)
- [Deno](https://github.com/denoland/deno): MIT (downloaded on request, not bundled)
- [PyInstaller](https://pyinstaller.org): used only to build the exe

## License and changes

The app's own code is [MIT](LICENSE). The Android APK includes a GPL-3.0 library, so it is distributed under the GPL-3.0 as a whole (see the notices). What changed in each version is in the [changelog](CHANGELOG.md).

## Credits

YT-DLP GUI is written and maintained by [mdoodm](https://github.com/mdoodm). It is a front end for [yt-dlp](https://github.com/yt-dlp/yt-dlp), which does the actual downloading.

## Disclaimer

Only download content you have the right to download, and respect each site's terms of service and copyright law.
