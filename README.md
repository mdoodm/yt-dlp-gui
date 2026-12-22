<p align="center">
  <img src="assets/banner.svg" alt="YT-DLP GUI: the wordmark with a blinking green cursor, above a download queue with one finished row, one at 62 percent and one waiting" width="100%">
</p>

A friendly front end for [yt-dlp](https://github.com/yt-dlp/yt-dlp) on Windows, Linux and Android. Paste links, pick options, download. No command line.

<a href="https://github.com/mdoodm/yt-dlp-gui/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/mdoodm/yt-dlp-gui?label=release&color=5FD68D&labelColor=0E1218"></a>
<img alt="Windows, Linux and Android" src="https://img.shields.io/badge/runs%20on-Windows%20%C2%B7%20Linux%20%C2%B7%20Android-E8EDF3?labelColor=0E1218">
<a href="https://github.com/mdoodm/yt-dlp-gui/actions/workflows/ci.yml"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/mdoodm/yt-dlp-gui/ci.yml?branch=main&label=tests&labelColor=0E1218"></a>
<a href="LICENSE"><img alt="GPL-3.0-or-later license" src="https://img.shields.io/badge/license-GPL--3.0--or--later-E8EDF3?labelColor=0E1218"></a>

**[Download the latest release](https://github.com/mdoodm/yt-dlp-gui/releases/latest)** or jump to [install](#install)

---

## What you get

- **A queue, not a single box.** Every pasted link becomes a row with its title, thumbnail, live status and own progress bar. Download up to three at once, keep adding links while it runs, and a failed link never blocks the rest. Failed or stopped rows have **Retry**, and the queue survives closing the app.
- **Simple until you want more.** Simple mode shows only the essentials. **Advanced mode** adds every yt-dlp option, a live command preview and **List formats**.
- **It sets itself up.** A banner offers to install whatever is missing, and the app keeps yt-dlp, ffmpeg and Deno current from their official releases. [Updates](#updates) covers the app itself too.
- **Nothing to learn first.** Drag links onto the window, accept links copied to the clipboard, and get a notification when a batch finishes.
- **Dark or light.** Dark by default; switch to light in Settings and it changes straight away.
- **The same options on Android, plus a player.** Quality per link, subtitles, SponsorBlock, embedded metadata and cover art, a cookies file and a history of what you downloaded. Play downloads in the app, in a mini-player or picture-in-picture, and keep listening with the screen locked, with a sleep timer.
- **No share tracking.** `si=` and similar tracking parameters are removed from links before anything is downloaded, on the desktop and on Android.

![Simple mode](docs/simple-mode.png)

| Advanced mode | Settings |
|---|---|
| ![Advanced mode](docs/advanced-mode.png) | ![Setup tab](docs/setup-tab.png) |

<details>
<summary><b>Everything it can do</b></summary>
<br>

- **Format choice:** video + audio with a resolution cap and container, audio only (mp3, m4a, opus, flac, wav…), or your own `-f` format string.
- **Subtitles:** download, auto-generated, embed, convert to srt/vtt/ass/lrc.
- **Post-processing:** embed metadata, thumbnail and chapters; save the thumbnail, description or info JSON; SponsorBlock (mark or remove segments).
- **Playlists and clips:** single video or the whole playlist, item ranges, a download archive that skips videos you already have, time-range clips, split by chapter.
- **Network:** rate limit, retries, concurrent fragments, sleep, proxy.
- **Authentication:** cookies from your browser or a cookies file, username / password / 2FA, video passwords, `.netrc`. Passwords are never saved to disk and show as `********` in the preview and the log.
- **Clean links:** tracking parameters such as YouTube's `si=`, `utm_*` and `fbclid` are removed before a link is queued (on by default; Settings, Downloads).
- **Live log** with colour-coded output and a single updating progress line.
- **Remembers your settings** between sessions (`%APPDATA%\yt-dlp-gui\settings.json` on Windows, `~/.config/yt-dlp-gui/settings.json` on Linux).

</details>

## Install

| | How |
|---|---|
| **Linux** | Download `YT-DLP-GUI-x86_64.flatpak` from the [latest release](https://github.com/mdoodm/yt-dlp-gui/releases/latest) and run `flatpak install --user YT-DLP-GUI-x86_64.flatpak`, then `flatpak run io.github.mdoodm.YtDlpGui`. |
| **Windows** | Download `yt-dlp-GUI-win64.zip` from [Releases](https://github.com/mdoodm/yt-dlp-gui/releases), extract it somewhere you can write to, and run `yt-dlp-GUI\yt-dlp-GUI.exe`. The newest version may not have a zip yet; the [source](#run-from-source) always works. |
| **Android** | Download `yt-dlp-GUI-android.apk` from the [latest release](https://github.com/mdoodm/yt-dlp-gui/releases/latest) and allow installs from your browser or file manager. Android 10 and up, arm64. More in [android/](android/README.md). |

On first run, click **Install now** in the banner to fetch ffmpeg and Deno (about 250 MB). Windows SmartScreen may warn about the unsigned exe: choose **More info, then Run anyway**.

### Run from source

You need Python 3.10+ with Tkinter (`python3-tkinter` on Fedora, `python3-tk` on Debian and Ubuntu; included in the python.org installer on Windows). The app uses only the standard library.

```sh
git clone https://github.com/mdoodm/yt-dlp-gui
cd yt-dlp-gui
python3 yt_dlp_gui.pyw        # pythonw on Windows
```

<details>
<summary><b>Linux Flatpak details</b></summary>
<br>

Tools are stored in `~/.var/app/io.github.mdoodm.YtDlpGui/data/yt-dlp-gui/bin`. The Flatpak can write to `~/Downloads`, `~/Videos` and `~/Music`. The app checks that the output folder is writable and explains how to grant access if it isn't, either with `flatpak override --user --filesystem=<path> io.github.mdoodm.YtDlpGui` or Flatseal. Notifications go through the desktop portal, and drag and drop works on x86_64 builds. "Cookies from browser" can't read browsers outside the sandbox; use a cookies file instead.

To build it yourself: `flatpak-builder --user --install --force-clean build-dir flatpak/io.github.mdoodm.YtDlpGui.yml`.

</details>

## Updates

Turn on automatic updates and choose how often to check: every start, daily, weekly or monthly. The app tells you what it will do on your system. Before it installs a new version of itself, it checks the release's signature and the file's checksum, and refuses the update if either is wrong.

| App | What happens |
|---|---|
| yt-dlp, ffmpeg, Deno | Downloaded from their official GitHub releases for your system (Windows or Linux, x86_64 or aarch64). No admin rights or installers. |
| Source copy | Downloads the release's signed `yt-dlp-GUI-source.zip` and replaces `yt_dlp_gui.pyw` and the `ytdlpgui` folder; the old ones are kept as `.bak`. A copy still on 1.3.0 gets the new launcher only and then asks you to download the full release once. |
| Windows build | Downloads the new zip and installs it when you click **Restart to finish update**. |
| Flatpak | A Flatpak can't replace itself, so the app downloads the new bundle and copies the `flatpak install --user --reinstall` command to your clipboard. |
| Android | Downloads the new APK; you tap Install. |

## Why Deno?

YouTube now requires a JavaScript runtime to unlock most formats, and yt-dlp uses [Deno](https://deno.com) for this. Without it, most YouTube downloads fail with *"Requested format is not available"*. Other sites work without it.

## For developers

<details>
<summary><b>Building, publishing and project layout</b></summary>
<br>

**Releasing.** One command does the whole release: write the version's section in [CHANGELOG.md](CHANGELOG.md), then run

```sh
./release.sh --desktop 1.4.0 --android 1.2.0 --dry-run   # checks only
./release.sh --desktop 1.4.0 --android 1.2.0              # either flag on its own works too
```

It bumps the versions, tags and pushes, builds the Flatpak and APK here while GitHub Actions builds the Windows zip, then writes `SHA256SUMS.txt`, signs it as `SHA256SUMS.txt.sig`, publishes the releases with notes taken from the changelog, and downloads them again to check the signature. It asks for both passphrases at the start. If it stops part-way, run the same command again.

**Signing.** `./release.sh keygen` creates the release key once (`~/.config/ytdlpgui-release/sums-signing.pem`, passphrase-protected) and writes its public half to [`release-key.pub.pem`](release-key.pub.pem) and into the app. Back the private key and passphrase up offline: the app refuses updates that aren't signed by it. The APK is also signed with its own Android key (`cd android && ./build.sh --keygen`), because Android only installs updates signed by the same key.

**Tests.** `python3 tests/smoke_test.py` (under `xvfb-run` without a display) drives the real window: shortcuts, Settings, the queue with a stand-in yt-dlp, restarts, parallel downloads and the signature check. [CI](.github/workflows/ci.yml) runs it on Linux and Windows for every push, then builds the Windows zip.

**Windows zip by hand.** On Windows, double-click `build.bat` or run `build.bat /nopause`. It creates an isolated build environment in `.build-venv\`, installs the pinned PyInstaller, downloads `bin\yt-dlp.exe` if needed, builds `dist\yt-dlp-GUI\` and zips it as `dist\yt-dlp-GUI-win64.zip`. `build.bat /onefile` makes a single exe instead, which unpacks itself to `%TEMP%` on every launch; the folder build is the default because antivirus scanners flag that behaviour.

**Where things are stored.** yt-dlp, ffmpeg and Deno live in a `bin` folder next to the app (or `%LOCALAPPDATA%\yt-dlp-gui\bin` / `~/.local/share/yt-dlp-gui/bin` if that isn't writable). The app puts it first on the `PATH` it passes to yt-dlp, and you can point it at your own copies on the Setup tab.

```
yt_dlp_gui.pyw          starts the desktop app
ytdlpgui/               the desktop app (Tkinter, standard library only)
android/                the Android app (Kotlin, Jetpack Compose)
flatpak/                Flatpak manifest, launcher, desktop entry and metainfo
build.bat               builds dist\yt-dlp-GUI\ and its zip
release.sh              the whole release: versions, builds, signed checksums, publishing
release-key.pub.pem     public key that release checksums are signed with
tests/                  smoke test run by CI on Linux and Windows
requirements-build.txt  build-only dependency (PyInstaller, pinned)
assets/, docs/          banner and screenshots for this README
```

</details>

## License, credits and notices

Copyright (c) 2026 mdoodm. The app's own code is licensed under [GPL-3.0-or-later](LICENSE). The Android APK also includes a GPL-3.0 library and is distributed under the GPL-3.0 as a whole; the full list of components, licenses and source links is in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md). What changed in each version is in the [changelog](CHANGELOG.md).

YT-DLP GUI is written and maintained by [mdoodm](https://github.com/mdoodm). It is a front end for [yt-dlp](https://github.com/yt-dlp/yt-dlp), which does the actual downloading. Found a bug? [Open an issue](https://github.com/mdoodm/yt-dlp-gui/issues/new/choose).

Only download content you have the right to download, and respect each site's terms of service and copyright law.
