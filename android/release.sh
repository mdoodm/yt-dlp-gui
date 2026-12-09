#!/usr/bin/env bash
# Builds the signed release APK and the files a GitHub release needs. It does NOT publish anything;
# it prints the command so you can review it first.  Usage: ./release.sh  (key: ~/.android/ytdlpgui-release.jks, see ./build.sh --keygen)
set -euo pipefail
cd "$(dirname "$0")"
[[ -f "${YTDLPGUI_KEYSTORE:-$HOME/.android/ytdlpgui-release.jks}" ]] || { echo "No keystore: run ./build.sh --keygen first." >&2; exit 1; }
./build.sh assembleRelease
VER=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts | head -1)
OUT=build/release-files; rm -rf "$OUT"; mkdir -p "$OUT"
cp app/build/outputs/apk/release/app-release.apk "$OUT/yt-dlp-GUI-android.apk"
(cd "$OUT" && sha256sum yt-dlp-GUI-android.apk > SHA256SUMS.txt)
echo; echo "Files in android/$OUT. To publish (the app's updater looks for tag android-v$VER):"
echo "  gh release create android-v$VER android/$OUT/yt-dlp-GUI-android.apk android/$OUT/SHA256SUMS.txt --title 'YT-DLP GUI for Android $VER' --notes '...'"
