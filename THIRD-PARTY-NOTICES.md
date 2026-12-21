# Third-party notices

YT-DLP GUI's own code is licensed under GPL-3.0-or-later (see [LICENSE](LICENSE)). It is a front end: the components below do the work and keep their own licenses.

## Desktop (Windows, Linux script, Flatpak)

| Component | How it is used | Owner | License | Source code |
| --- | --- | --- | --- | --- |
| yt-dlp | Bundled in the Windows zip and Flatpak; kept up to date from GitHub | yt-dlp contributors | Unlicense | [github.com/yt-dlp/yt-dlp](https://github.com/yt-dlp/yt-dlp) |
| FFmpeg builds by yt-dlp | Downloaded on request, not bundled | yt-dlp contributors / FFmpeg | MIT for the build scripts; the FFmpeg binaries are GPL | [github.com/yt-dlp/FFmpeg-Builds](https://github.com/yt-dlp/FFmpeg-Builds) |
| Deno | Downloaded on request, not bundled | Deno Land | MIT | [github.com/denoland/deno](https://github.com/denoland/deno) |
| tkdnd | Drag and drop, built into the Flatpak | tkdnd contributors | BSD-style | [github.com/petasis/tkdnd](https://github.com/petasis/tkdnd) |
| PyInstaller | Used only to build the Windows exe | PyInstaller team | GPL with a bootloader exception | [pyinstaller.org](https://pyinstaller.org) |

## Android

| Component | How it is used | License | Source code |
| --- | --- | --- | --- |
| youtubedl-android (JunkFood02 fork) | Runs yt-dlp, Python and ffmpeg inside the app | GPL-3.0 | [github.com/JunkFood02/youtubedl-android](https://github.com/JunkFood02/youtubedl-android) |
| yt-dlp | Updated from GitHub inside the app | Unlicense | [github.com/yt-dlp/yt-dlp](https://github.com/yt-dlp/yt-dlp) |
| IBM Plex Mono | Typeface for measured data | SIL OFL 1.1 (text in [android/IBMPlexMono-OFL.txt](android/IBMPlexMono-OFL.txt)) | [github.com/IBM/plex](https://github.com/IBM/plex) |
| Jetpack Compose, Material 3 | The interface | Apache-2.0 | [developer.android.com](https://developer.android.com/jetpack/compose) |
| AndroidX Media3 (ExoPlayer, Session, UI) | The in-app player, background playback and media controls | Apache-2.0 | [github.com/androidx/media](https://github.com/androidx/media) |
| Guava | Pulled in by Media3 | Apache-2.0 | [github.com/google/guava](https://github.com/google/guava) |
| AndroidX Navigation, Core SplashScreen | Moving between screens; the launch screen | Apache-2.0 | [developer.android.com/jetpack/androidx](https://developer.android.com/jetpack/androidx) |

The Android app includes the GPL-3.0 library above, so the APK as a whole is distributed under the terms of the GPL-3.0. This repository is its complete corresponding source. Anything under the licenses above that is not listed here comes in through those libraries.
