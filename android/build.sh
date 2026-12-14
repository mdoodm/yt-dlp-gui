#!/usr/bin/env bash
# Runs Gradle inside a rootless Podman container.
# Usage: ./build.sh assembleDebug
#        ./build.sh testDebugUnitTest -> JVM unit tests (option building, history); reports in app/build/reports/tests
#        ./build.sh assembleRelease  -> signs with ~/.android/ytdlpgui-release.jks if it exists (asks for the
#                                       password) and prints the APK path, size, version and certificate SHA-256.
#        ./build.sh --keygen         -> creates that keystore with keytool from the container (asks for a passphrase)
#        ./build.sh --stop           -> stop the container
set -euo pipefail
cd "$(dirname "$0")"
IMAGE=docker.io/library/eclipse-temurin:21-jdk
NAME="${YTDLPGUI_CONTAINER:-ytdlpgui-gradle}"   # override to build two checkouts (e.g. git worktrees) at once
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
KEYSTORE="${YTDLPGUI_KEYSTORE:-$HOME/.android/ytdlpgui-release.jks}"
ALIAS="${YTDLPGUI_KS_ALIAS:-ytdlpgui}"
if [[ "${1:-}" == "--stop" ]]; then podman rm -f "$NAME" >/dev/null 2>&1 || true; exit 0; fi
mkdir -p "$HOME/.gradle" "$HOME/.android"
# The container mounts one checkout at /work. If it is running for another checkout, don't build that one by mistake.
if [[ "$(podman inspect -f '{{.State.Running}}' "$NAME" 2>/dev/null)" == "true" ]]; then
  SRC=$(podman inspect -f '{{range .Mounts}}{{if eq .Destination "/work"}}{{.Source}}{{end}}{{end}}' "$NAME")
  if [[ "$(realpath "$SRC")" != "$(pwd -P)" ]]; then
    echo "Container $NAME is running for $SRC. Run ./build.sh --stop there, or set YTDLPGUI_CONTAINER to another name." >&2
    exit 1
  fi
fi
if [[ "$(podman inspect -f '{{.State.Running}}' "$NAME" 2>/dev/null)" != "true" ]]; then
  podman rm -f "$NAME" >/dev/null 2>&1 || true
  podman run -d --name "$NAME" \
    --userns=keep-id --security-opt label=disable --network=pasta --dns=1.1.1.1 \
    -e HOME="$HOME" -e ANDROID_HOME=/sdk -e ANDROID_USER_HOME="$HOME/.android" -e GRADLE_USER_HOME="$HOME/.gradle" \
    -v "$PWD":/work -v "$SDK":/sdk -v "$HOME/.gradle":"$HOME/.gradle" -v "$HOME/.android":"$HOME/.android" \
    -w /work "$IMAGE" sleep infinity >/dev/null
fi
# No keytool on the host, so create the key with the JDK in the container. Both passwords must be the
# same (the Gradle config uses the store password for the key); keytool prompts for them itself.
if [[ "${1:-}" == "--keygen" ]]; then
  [[ -e "$KEYSTORE" ]] && { echo "$KEYSTORE already exists; move it away first (releases signed with it can only be updated by the same key)." >&2; exit 1; }
  echo "Use the SAME passphrase for the keystore and for the key."
  podman exec -it "$NAME" keytool -genkeypair -v -keystore "$KEYSTORE" -alias "$ALIAS" \
    -keyalg EC -groupname secp384r1 -sigalg SHA384withECDSA -validity 10000
  chmod 600 "$KEYSTORE"
  echo "Created $KEYSTORE. Back it up somewhere safe and offline, with your passphrase."
  exit 0
fi
# Release signing: if the key exists and a release task was asked for, prompt for its password and pass it
# to Gradle through the environment only (configuration cache off so it is never written to disk).
SIGN_ENV=()
if [[ "$*" == *Release* && -f "$KEYSTORE" ]]; then
  [[ -z "${YTDLPGUI_KS_PASS:-}" ]] && { read -r -s -p "Keystore password: " YTDLPGUI_KS_PASS; echo; }
  SIGN_ENV=(-e YTDLPGUI_KEYSTORE="$KEYSTORE" -e YTDLPGUI_KS_PASS="$YTDLPGUI_KS_PASS" -e YTDLPGUI_KS_ALIAS="$ALIAS")
  set -- "$@" --no-configuration-cache
elif [[ "$*" == *Release* ]]; then
  echo "Note: $KEYSTORE not found (run ./build.sh --keygen), so the release APK will be unsigned and cannot be installed." >&2
fi
podman exec -i -w /work "${SIGN_ENV[@]}" "$NAME" ./gradlew "$@"
# After a signed release build: show what was produced so it can be compared with the previous release.
if [[ ${#SIGN_ENV[@]} -gt 0 ]]; then
  APK=$(ls -t app/build/outputs/apk/release/*.apk 2>/dev/null | head -1 || true)
  if [[ -n "$APK" ]]; then
    BT=$(ls -d "$SDK"/build-tools/*/ | sort -V | tail -1); BT=/sdk/build-tools/$(basename "$BT")
    echo
    echo "APK:     $PWD/$APK"
    echo "Size:    $(stat -c %s "$APK") bytes ($(du -h "$APK" | cut -f1))"
    podman exec -w /work "$NAME" "$BT/apksigner" verify --print-certs "$APK" 2>&1 \
      | grep -E "^(Verifies|WARNING|Signer #1 certificate (DN|SHA-256))" | sed 's/^Signer #1 certificate /Cert /'
  fi
fi
