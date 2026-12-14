#!/usr/bin/env bash
# Builds the Flatpak and writes the release files the in-app updater looks for. It publishes nothing.
# Usage: flatpak/make-bundle.sh   then attach flatpak/out/* to a GitHub release tagged vX.Y.Z (matching APP_VERSION in ytdlpgui/config.py).
set -euo pipefail
cd "$(dirname "$0")/.."
ARCH=$(uname -m)
OUT=flatpak/out; rm -rf "$OUT"; mkdir -p "$OUT" .flatpak-repo
flatpak run org.flatpak.Builder --force-clean --repo=.flatpak-repo --state-dir="$HOME/.cache/ytdlpgui-fp/state" \
  "$HOME/.cache/ytdlpgui-fp/build" flatpak/io.github.mdoodm.YtDlpGui.yml
flatpak build-bundle .flatpak-repo "$OUT/YT-DLP-GUI-$ARCH.flatpak" io.github.mdoodm.YtDlpGui
(cd "$OUT" && sha256sum "YT-DLP-GUI-$ARCH.flatpak" > SHA256SUMS.txt)
echo "Made $OUT/YT-DLP-GUI-$ARCH.flatpak and SHA256SUMS.txt (add SHA256SUMS lines from other assets if the release has more)."
