#!/usr/bin/env bash
# One command for a release: bumps versions, tags, builds every file, signs the checksums and publishes.
#
#   ./release.sh keygen                              create the key that signs SHA256SUMS.txt (once)
#   ./release.sh --desktop 1.3.1                     desktop release v1.3.1: Flatpak, Windows zip, source zip
#   ./release.sh --android 1.1.1                     Android release android-v1.1.1: the APK
#   ./release.sh --desktop 1.3.1 --android 1.1.1     both (the APK is attached to the desktop release too)
#   add --dry-run                                    run every check and show the plan, change nothing
#
# Before a release, write its section in CHANGELOG.md ("## Desktop 1.3.1" and/or "## Android 1.1.1").
# That section becomes the release notes. Both passphrases are asked for at the start, then it runs
# unattended: the Windows zip is built by GitHub Actions (CI) while the Flatpak and APK build here.
# If it stops part-way, fix the cause and run the same command again; finished steps are skipped.
set -euo pipefail
cd "$(dirname "$0")"

SIGN_KEY="${YTDLPGUI_SIGN_KEY:-$HOME/.config/ytdlpgui-release/sums-signing.pem}"
PUB=release-key.pub.pem
OUT=release-out
REPO=mdoodm/yt-dlp-gui
CONFIG=ytdlpgui/config.py    # APP_VERSION and RELEASE_PUBKEY live here
LAUNCHER=yt_dlp_gui.pyw      # carries a copy of APP_VERSION for copies of 1.3.0, which update only this file
SRCZIP=yt-dlp-GUI-source.zip # the launcher and ytdlpgui/, for copies run from source
BANNER="https://raw.githubusercontent.com/$REPO/main/assets/banner.svg"

say() { printf '\033[1;32m==>\033[0m %s\n' "$*"; }
die() { printf '\033[1;31mrelease:\033[0m %s\n' "$*" >&2; exit 1; }

# ------------------------------------------------------------------ keygen
if [[ "${1:-}" == "keygen" ]]; then
  [[ -e "$SIGN_KEY" ]] && die "$SIGN_KEY already exists. Apps that trust it refuse updates signed by any other key, so it is never replaced automatically."
  mkdir -p "$(dirname "$SIGN_KEY")"; chmod 700 "$(dirname "$SIGN_KEY")"
  echo "Choose a passphrase for the release signing key (asked twice, then once more to export the public half)."
  ( umask 077; openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -aes-256-cbc -out "$SIGN_KEY" )
  openssl pkey -in "$SIGN_KEY" -pubout -out "$PUB"
  B64=$(openssl pkey -pubin -in "$PUB" -outform DER | base64 -w0)
  sed -i "s|^RELEASE_PUBKEY = \".*\"|RELEASE_PUBKEY = \"$B64\"|" "$CONFIG"
  say "Created $SIGN_KEY (private, passphrase-protected) and $PUB (public, goes in the repo)."
  say "$CONFIG now trusts this key. Commit both files: git add $PUB $CONFIG"
  echo "Back up $SIGN_KEY and its passphrase somewhere offline. Without them, no future update can be installed by the app."
  exit 0
fi

# ------------------------------------------------------------------ arguments
DESKTOP="" ANDROID="" DRY=0
while [[ $# -gt 0 ]]; do
  case "$1" in
    --desktop) DESKTOP="${2:-}"; shift 2 ;;
    --android) ANDROID="${2:-}"; shift 2 ;;
    --dry-run) DRY=1; shift ;;
    -h|--help) sed -n '2,14p' "$0"; exit 0 ;;
    *) die "unknown argument: $1 (see ./release.sh --help)" ;;
  esac
done
[[ -n "$DESKTOP$ANDROID" ]] || die "nothing to release: give --desktop X.Y.Z and/or --android X.Y.Z"
for v in $DESKTOP $ANDROID; do [[ "$v" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "versions look like 1.3.1, not '$v'"; done
DTAG=${DESKTOP:+v$DESKTOP}; ATAG=${ANDROID:+android-v$ANDROID}

ver_gt() { [[ "$1" != "$2" && "$(printf '%s\n%s\n' "$1" "$2" | sort -V | tail -1)" == "$1" ]]; }
cur_desktop() { sed -n 's/^APP_VERSION = "\(.*\)"/\1/p' "$CONFIG"; }
cur_launcher() { sed -n 's/^APP_VERSION = "\(.*\)"/\1/p' "$LAUNCHER"; }
cur_android() { sed -n 's/.*versionName = "\(.*\)".*/\1/p' android/app/build.gradle.kts | head -1; }
changelog() {  # body of "## <title>" in CHANGELOG.md, up to the next "## "
  awk -v h="## $1" '$0==h{f=1;next} /^## /{f=0} f' CHANGELOG.md | sed -e '/./,$!d' | sed -e :a -e '/^\n*$/{$d;N;ba' -e '}'
}

# ------------------------------------------------------------------ checks
say "Checking"
for t in git gh openssl sha256sum; do command -v $t >/dev/null || die "$t is not installed"; done
[[ -n "$DESKTOP" ]] && { command -v flatpak >/dev/null || die "flatpak is not installed"; }
[[ -n "$ANDROID" ]] && { command -v podman >/dev/null || die "podman is not installed (the APK builds in a container)"; }
gh auth status >/dev/null 2>&1 || die "gh is not logged in (gh auth login)"
[[ "$(git branch --show-current)" == main ]] || die "switch to the main branch first"
[[ -z "$(git status --porcelain)" ]] || die "commit or stash your changes first (git status)"
git fetch -q origin main --tags
[[ "$(git rev-parse HEAD)" == "$(git rev-parse origin/main)" ]] || die "main is not in step with GitHub; pull or push first"
[[ -f "$SIGN_KEY" ]] || die "no signing key at $SIGN_KEY; run ./release.sh keygen first"
[[ -f "$PUB" ]] || die "$PUB is missing from the repo"
grep -q '^RELEASE_PUBKEY = "[A-Za-z0-9+/=]\+"' "$CONFIG" || die "$CONFIG has no RELEASE_PUBKEY; run ./release.sh keygen (or commit what it changed)"
[[ "$(cur_launcher)" == "$(cur_desktop)" ]] || die "APP_VERSION in $LAUNCHER ($(cur_launcher)) and $CONFIG ($(cur_desktop)) differ"
[[ -n "$ANDROID" && ! -f "$HOME/.android/ytdlpgui-release.jks" ]] && die "no APK signing key at ~/.android/ytdlpgui-release.jks (cd android && ./build.sh --keygen)"

resuming() { git rev-parse -q --verify "refs/tags/$1" >/dev/null; }
if [[ -n "$DESKTOP" ]]; then
  gh release view "$DTAG" -R $REPO >/dev/null 2>&1 && die "release $DTAG is already published"
  resuming "$DTAG" || ver_gt "$DESKTOP" "$(cur_desktop)" || die "desktop $DESKTOP is not newer than $(cur_desktop)"
  [[ -n "$(changelog "Desktop $DESKTOP")" ]] || die "CHANGELOG.md has no '## Desktop $DESKTOP' section with text"
fi
if [[ -n "$ANDROID" ]]; then
  gh release view "$ATAG" -R $REPO >/dev/null 2>&1 && die "release $ATAG is already published"
  resuming "$ATAG" || ver_gt "$ANDROID" "$(cur_android)" || die "Android $ANDROID is not newer than $(cur_android)"
  [[ -n "$(changelog "Android $ANDROID")" ]] || die "CHANGELOG.md has no '## Android $ANDROID' section with text"
fi

echo
echo "Plan:"
[[ -n "$DESKTOP" ]] && echo "  desktop $(cur_desktop) -> $DESKTOP   tag $DTAG   files: Flatpak (built here), Windows zip (built by CI), $SRCZIP${ANDROID:+, APK}"
[[ -n "$ANDROID" ]] && echo "  Android $(cur_android) -> $ANDROID   tag $ATAG   files: APK (built here)"
echo "  then: SHA256SUMS.txt + SHA256SUMS.txt.sig for each release, notes from CHANGELOG.md, publish"
if [[ $DRY -eq 1 ]]; then echo; say "Dry run: all checks passed, nothing was changed."; exit 0; fi

# ------------------------------------------------------------------ passphrases (asked once, kept in memory only)
# In a terminal they are typed there. Without one (run from another tool), a KDE password dialog asks instead.
ask_pass() {  # ask_pass "Prompt" -> prints the passphrase on stdout
  local p
  if [[ -t 0 ]]; then
    read -r -s -p "$1: " p; echo >&2
  elif command -v kdialog >/dev/null; then
    p=$(kdialog --title "YT-DLP GUI release" --password "$1") || die "cancelled"
  else
    die "no terminal and no kdialog to ask for: $1"
  fi
  printf '%s' "$p"
}
echo
YTDLPGUI_SIGN_PASS=$(ask_pass "Passphrase for the release signing key")
export YTDLPGUI_SIGN_PASS
openssl pkey -in "$SIGN_KEY" -passin env:YTDLPGUI_SIGN_PASS -noout 2>/dev/null || die "wrong passphrase for $SIGN_KEY"
KEY_B64=$(openssl pkey -in "$SIGN_KEY" -passin env:YTDLPGUI_SIGN_PASS -pubout -outform DER | base64 -w0)
grep -q "^RELEASE_PUBKEY = \"$KEY_B64\"" "$CONFIG" || die "the app's RELEASE_PUBKEY is not the public half of $SIGN_KEY; releasing would break updates"
cmp -s <(openssl pkey -pubin -in "$PUB" -outform DER) <(printf '%s' "$KEY_B64" | base64 -d) || die "$PUB does not match $SIGN_KEY"
if [[ -n "$ANDROID" && -z "${YTDLPGUI_KS_PASS:-}" ]]; then
  YTDLPGUI_KS_PASS=$(ask_pass "Passphrase for the APK keystore")
  export YTDLPGUI_KS_PASS
fi

# ------------------------------------------------------------------ bump, commit, tag, push
if { [[ -z "$DESKTOP" ]] || resuming "$DTAG"; } && { [[ -z "$ANDROID" ]] || resuming "$ATAG"; }; then
  say "Versions are already tagged; resuming"
else
  say "Bumping versions"
  MSG="Release"
  if [[ -n "$DESKTOP" ]]; then
    sed -i "s/^APP_VERSION = \".*\"/APP_VERSION = \"$DESKTOP\"/" "$CONFIG" "$LAUNCHER"
    sed -i "0,/<release version=/s|\(\s*\)<release version=|\1<release version=\"$DESKTOP\" date=\"$(date +%F)\"/>\n\1<release version=|" \
      flatpak/io.github.mdoodm.YtDlpGui.metainfo.xml
    MSG="$MSG desktop $DESKTOP"
  fi
  if [[ -n "$ANDROID" ]]; then
    code=$(sed -n 's/.*versionCode = \([0-9]\+\).*/\1/p' android/app/build.gradle.kts | head -1)
    sed -i -e "s/versionCode = $code/versionCode = $((code + 1))/" -e "s/versionName = \".*\"/versionName = \"$ANDROID\"/" android/app/build.gradle.kts
    MSG="$MSG${DESKTOP:+,} Android $ANDROID"
  fi
  git add -A "$LAUNCHER" "$CONFIG" flatpak android/app/build.gradle.kts
  git commit -q -m "$MSG" -m "Assisted with AI tools"
  [[ -n "$DESKTOP" ]] && git tag "$DTAG"
  [[ -n "$ANDROID" ]] && git tag "$ATAG"
  git push -q origin main ${DTAG:+"$DTAG"} ${ATAG:+"$ATAG"}
fi
SHA=$(git rev-parse HEAD)
rm -rf "$OUT"; mkdir -p "$OUT"

# ------------------------------------------------------------------ builds
if [[ -n "$DESKTOP" ]]; then
  say "Starting the Windows build on GitHub"
  gh workflow run ci.yml -R $REPO --ref "$DTAG" >/dev/null
  RUN=""
  for _ in $(seq 1 30); do
    RUN=$(gh run list -R $REPO --workflow ci.yml --commit "$SHA" --event workflow_dispatch --limit 1 --json databaseId -q '.[0].databaseId' 2>/dev/null || true)
    [[ -n "$RUN" ]] && break; sleep 4
  done
  [[ -n "$RUN" ]] || die "the CI run did not start; check https://github.com/$REPO/actions"
  echo "  https://github.com/$REPO/actions/runs/$RUN"
  say "Building the Flatpak"
  flatpak/make-bundle.sh >"$OUT/flatpak.log" 2>&1 || { tail -20 "$OUT/flatpak.log"; die "the Flatpak build failed (log: $OUT/flatpak.log)"; }
fi
if [[ -n "$ANDROID" ]]; then
  say "Building and signing the APK"
  android/release.sh >"$OUT/apk.log" 2>&1 || { tail -20 "$OUT/apk.log"; die "the APK build failed (log: $OUT/apk.log)"; }
  grep -E "^(Cert|Verifies)" "$OUT/apk.log" | sed 's/^/  /' || true
fi
if [[ -n "$DESKTOP" ]]; then
  say "Waiting for the Windows build"
  gh run watch "$RUN" -R $REPO --exit-status --interval 20 >/dev/null || die "the CI run failed: https://github.com/$REPO/actions/runs/$RUN"
  gh run download "$RUN" -R $REPO -n yt-dlp-GUI-win64 -D "$OUT/win"
fi

# ------------------------------------------------------------------ assemble, checksum, sign
sign() {  # dir: write SHA256SUMS.txt for every file in it, sign it, and check the signature
  ( cd "$1" && sha256sum -- * > SHA256SUMS.txt.tmp && mv SHA256SUMS.txt.tmp SHA256SUMS.txt )
  [[ -n "${2:-}" ]] && printf '%s\n' "$2" >> "$1/SHA256SUMS.txt"
  openssl dgst -sha256 -sign "$SIGN_KEY" -passin env:YTDLPGUI_SIGN_PASS -out "$1/SHA256SUMS.txt.sig" "$1/SHA256SUMS.txt"
  openssl dgst -sha256 -verify "$PUB" -signature "$1/SHA256SUMS.txt.sig" "$1/SHA256SUMS.txt" >/dev/null || die "signature check failed in $1"
}
say "Checksumming and signing"
if [[ -n "$ANDROID" ]]; then
  mkdir -p "$OUT/$ATAG"; cp android/build/release-files/yt-dlp-GUI-android.apk "$OUT/$ATAG/"
  sign "$OUT/$ATAG"
fi
if [[ -n "$DESKTOP" ]]; then
  D="$OUT/$DTAG"; mkdir -p "$D"
  cp flatpak/out/YT-DLP-GUI-*.flatpak "$D/"
  cp "$OUT/win/yt-dlp-GUI-win64.zip" "$D/"
  [[ -n "$ANDROID" ]] && cp "$OUT/$ATAG/yt-dlp-GUI-android.apk" "$D/"
  # Copies run from source update themselves from this zip of the tagged launcher and package.
  git archive --format=zip -o "$D/$SRCZIP" "$DTAG" "$LAUNCHER" ytdlpgui
  # Copies of 1.3.0 fetch only the launcher from the tag and check it against this line, which
  # sha256sum -c skips because the file is not attached.
  sign "$D" "$(git show "$DTAG:$LAUNCHER" | sha256sum | cut -d' ' -f1)  $LAUNCHER"
fi
unset YTDLPGUI_SIGN_PASS YTDLPGUI_KS_PASS

# ------------------------------------------------------------------ notes and publish
verify_block() {
  cat <<EOF
<details>
<summary><b>Verify your download</b></summary>
<br>

\`SHA256SUMS.txt\` lists every file, and \`SHA256SUMS.txt.sig\` is its signature by the project's release key ([\`$PUB\`](https://github.com/$REPO/blob/main/$PUB)). Put the files in one folder and run:

\`\`\`sh
openssl dgst -sha256 -verify $PUB -signature SHA256SUMS.txt.sig SHA256SUMS.txt
sha256sum -c --ignore-missing SHA256SUMS.txt
\`\`\`

The app runs the same signature check before it installs an update.

</details>
EOF
}
if [[ -n "$ANDROID" ]]; then
  {
    echo "<p align=\"center\"><img src=\"$BANNER\" alt=\"YT-DLP GUI\" width=\"100%\"></p>"; echo
    echo "## Download"; echo
    echo "| | File | Notes |"; echo "|---|---|---|"
    echo "| **Android** | \`yt-dlp-GUI-android.apk\` | Android 10 and up, arm64. Installs over earlier versions signed with the same key. |"; echo
    echo "## What's new"; echo
    changelog "Android $ANDROID" | sed 's/^### /#### /'; echo
    verify_block; echo
    echo "Every version is listed in the [changelog](https://github.com/$REPO/blob/main/CHANGELOG.md)."
  } > "$OUT/$ATAG.md"
fi
if [[ -n "$DESKTOP" ]]; then
  if [[ -n "$ANDROID" ]]; then APKROW="| **Android** | \`yt-dlp-GUI-android.apk\` | Android 10 and up, arm64. Also on [$ATAG](https://github.com/$REPO/releases/tag/$ATAG). |"
  else APKROW="| **Android** | see the [Android releases](https://github.com/$REPO/releases) | Tagged \`android-v…\`. |"; fi
  {
    echo "<p align=\"center\"><img src=\"$BANNER\" alt=\"YT-DLP GUI\" width=\"100%\"></p>"; echo
    echo "## Download"; echo
    echo "| | File | Notes |"; echo "|---|---|---|"
    echo "| **Linux** | \`YT-DLP-GUI-x86_64.flatpak\` | \`flatpak install --user YT-DLP-GUI-x86_64.flatpak\` |"
    echo '| **Windows** | `yt-dlp-GUI-win64.zip` | Windows 10 or 11 (64-bit). Extract it somewhere you can write to and run `yt-dlp-GUI\yt-dlp-GUI.exe`. |'
    echo "| **Source** | \`$SRCZIP\` | Python 3 with Tk, on Windows or Linux. Extract it and run \`yt_dlp_gui.pyw\`; keep the \`ytdlpgui\` folder next to it. |"
    echo "$APKROW"; echo
    echo "## What's new"; echo
    changelog "Desktop $DESKTOP" | sed 's/^### /#### /'; echo
    verify_block; echo
    echo "Every version is listed in the [changelog](https://github.com/$REPO/blob/main/CHANGELOG.md)."
  } > "$OUT/$DTAG.md"
fi

say "Publishing"
if [[ -n "$ANDROID" ]]; then
  gh release create "$ATAG" -R $REPO "$OUT/$ATAG"/* --verify-tag --latest=false \
    --title "YT-DLP GUI for Android $ANDROID" --notes-file "$OUT/$ATAG.md" >/dev/null
fi
if [[ -n "$DESKTOP" ]]; then
  gh release create "$DTAG" -R $REPO "$OUT/$DTAG"/* --verify-tag --latest \
    --title "YT-DLP GUI $DESKTOP" --notes-file "$OUT/$DTAG.md" >/dev/null
fi

# ------------------------------------------------------------------ check what GitHub now serves
say "Checking the published files"
for tag in $ATAG $DTAG; do
  d=$(mktemp -d)
  gh release download "$tag" -R $REPO -D "$d"
  openssl dgst -sha256 -verify "$PUB" -signature "$d/SHA256SUMS.txt.sig" "$d/SHA256SUMS.txt" >/dev/null || die "$tag: the published signature does not verify"
  ( cd "$d" && sha256sum -c --ignore-missing --quiet SHA256SUMS.txt ) || die "$tag: a published file does not match its checksum"
  rm -rf "$d"
  echo "  $tag: signature and checksums OK  https://github.com/$REPO/releases/tag/$tag"
done
say "Done"
