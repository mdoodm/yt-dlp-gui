#!/usr/bin/env bash
# Runs Gradle inside a rootless Podman container (same approach as the other Android projects here).
# Usage: ./build.sh assembleDebug | assembleRelease | --stop
set -euo pipefail
cd "$(dirname "$0")"
IMAGE=docker.io/library/eclipse-temurin:21-jdk
NAME=ytdlpgui-gradle
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
if [[ "${1:-}" == "--stop" ]]; then podman rm -f "$NAME" >/dev/null 2>&1 || true; exit 0; fi
mkdir -p "$HOME/.gradle" "$HOME/.android"
if [[ "$(podman inspect -f '{{.State.Running}}' "$NAME" 2>/dev/null)" != "true" ]]; then
  podman rm -f "$NAME" >/dev/null 2>&1 || true
  podman run -d --name "$NAME" \
    --userns=keep-id --security-opt label=disable --network=pasta --dns=1.1.1.1 \
    -e HOME="$HOME" -e ANDROID_HOME=/sdk -e ANDROID_USER_HOME="$HOME/.android" -e GRADLE_USER_HOME="$HOME/.gradle" \
    -v "$PWD":/work -v "$SDK":/sdk -v "$HOME/.gradle":"$HOME/.gradle" -v "$HOME/.android":"$HOME/.android" \
    -w /work "$IMAGE" sleep infinity >/dev/null
fi
# Release signing: set YTDLPGUI_KEYSTORE (path) and be asked for the password; it never touches disk.
ENVS=()
if [[ "$*" == *Release* && -n "${YTDLPGUI_KEYSTORE:-}" && -f "$YTDLPGUI_KEYSTORE" ]]; then
  [[ -z "${YTDLPGUI_KS_PASS:-}" ]] && { read -r -s -p "Keystore password: " YTDLPGUI_KS_PASS; echo; }
  ENVS=(-e YTDLPGUI_KEYSTORE="$YTDLPGUI_KEYSTORE" -e YTDLPGUI_KS_PASS="$YTDLPGUI_KS_PASS")
elif [[ "$*" == *Release* ]]; then
  echo "Note: YTDLPGUI_KEYSTORE not set, so the release APK will be unsigned (it cannot be installed until signed)." >&2
fi
podman exec -i -w /work "${ENVS[@]}" "$NAME" ./gradlew "$@"
