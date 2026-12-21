"""Version, release key, paths and platform flags.

Windows: settings are saved to %APPDATA%\\yt-dlp-gui\\settings.json; downloaded tools (yt-dlp,
ffmpeg, Deno) go to a "bin" folder next to the app.
Linux: settings are saved to $XDG_CONFIG_HOME/yt-dlp-gui/settings.json; downloaded tools go to
$XDG_DATA_HOME/yt-dlp-gui/bin unless a "bin" folder next to the app is writable.
"""
import os
import platform
import subprocess
import sys
from pathlib import Path

APP_NAME = "YT-DLP GUI"
APP_AUTHOR = "mdoodm"
APP_VERSION = "1.4.1"
APP_REPO = "mdoodm/yt-dlp-gui"
# Public half of the key that signs each release's SHA256SUMS.txt (ECDSA P-256, base64 DER, as in
# release-key.pub.pem). Set by `./release.sh keygen`. While it is empty, updates are checked against
# SHA256SUMS.txt only; once it is set, an update without a valid SHA256SUMS.txt.sig is refused.
RELEASE_PUBKEY = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEyD7fntk0XRaGQiKEs6IICIWHUlOjIi7s9g41vGLwU27mBjLBqfZrZv4NmtpzfWsWCC3COrdxJXxwek1685qcQw=="
# Release asset with the launcher and this package, used by copies run from source to update themselves
SOURCE_ZIP = "yt-dlp-GUI-source.zip"
SOURCE_NAMES = ("yt_dlp_gui.pyw", "ytdlpgui")  # the only top-level entries allowed in SOURCE_ZIP

UPDATE_FREQUENCIES = {"Every start": 0, "Daily": 24 * 3600, "Weekly": 7 * 24 * 3600, "Monthly": 30 * 24 * 3600}
DEFAULT_FREQUENCY = "Daily"  # how often the automatic update checks run
FFMPEG_MAX_AGE_DAYS = 30  # ffmpeg builds are ~200 MB, so refresh them monthly, not daily
FROZEN = getattr(sys, "frozen", False)  # True when running as the PyInstaller .exe
APP_DIR = os.path.dirname(os.path.abspath(sys.executable if FROZEN else sys.argv[0]))
BUNDLE_DIR = getattr(sys, "_MEIPASS", APP_DIR)  # files packed inside the .exe
WINDOWS = sys.platform == "win32"
APP_ID = "io.github.mdoodm.YtDlpGui"
FLATPAK = os.path.exists("/.flatpak-info")  # running inside the Flatpak sandbox
EXE = ".exe" if WINDOWS else ""
ARM = platform.machine().lower() in ("aarch64", "arm64")
CONFIG_DIR = (os.environ.get("APPDATA", str(Path.home())) if WINDOWS else
              os.environ.get("XDG_CONFIG_HOME") or str(Path.home() / ".config"))
DATA_DIR = (os.environ.get("LOCALAPPDATA", str(Path.home())) if WINDOWS else
            os.environ.get("XDG_DATA_HOME") or str(Path.home() / ".local" / "share"))
SETTINGS_FILE = os.path.join(CONFIG_DIR, "yt-dlp-gui", "settings.json")
CREATE_NO_WINDOW = getattr(subprocess, "CREATE_NO_WINDOW", 0)
