"""YT-DLP GUI by mdoodm - a Tkinter front end for yt-dlp on Windows and Linux.

Windows: double-click this .pyw file to run it without a console window, or build a
standalone .exe with build.bat. Settings are saved to
%APPDATA%\\yt-dlp-gui\\settings.json; downloaded tools (yt-dlp, ffmpeg, Deno)
go to a "bin" folder next to the app.

Linux: run it with python3 (needs Tk), or install the Flatpak (see flatpak/). Settings
are saved to $XDG_CONFIG_HOME/yt-dlp-gui/settings.json; downloaded tools go to
$XDG_DATA_HOME/yt-dlp-gui/bin unless a "bin" folder next to the app is writable.
"""
import importlib.util
import json
import os
import queue
import re
import shlex
import shutil
import signal
import platform
import subprocess
import sys
import tarfile
import tempfile
import threading
import time
import tkinter as tk
import tkinter.font as tkfont
import urllib.request
import webbrowser
import zipfile
from datetime import datetime, timezone
from pathlib import Path
from tkinter import filedialog, ttk

APP_NAME = "YT-DLP GUI"
APP_AUTHOR = "mdoodm"
APP_VERSION = "1.3.0"
APP_REPO = "mdoodm/yt-dlp-gui"
# Public half of the key that signs each release's SHA256SUMS.txt (ECDSA P-256, base64 DER, as in
# release-key.pub.pem). Set by `./release.sh keygen`. While it is empty, updates are checked against
# SHA256SUMS.txt only; once it is set, an update without a valid SHA256SUMS.txt.sig is refused.
RELEASE_PUBKEY = ""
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

# Portable builds of everything yt-dlp needs, fetched from Settings
_YT = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/"
_FF = "https://github.com/yt-dlp/FFmpeg-Builds/releases/download/latest/"
_DENO = "https://github.com/denoland/deno/releases/latest/download/"
if WINDOWS:
    _URLS = (_YT + "yt-dlp.exe", _FF + "ffmpeg-master-latest-win64-gpl.zip",
             _DENO + "deno-x86_64-pc-windows-msvc.zip")
elif ARM:
    _URLS = (_YT + "yt-dlp_linux_aarch64", _FF + "ffmpeg-master-latest-linuxarm64-gpl.tar.xz",
             _DENO + "deno-aarch64-unknown-linux-gnu.zip")
else:
    _URLS = (_YT + "yt-dlp_linux", _FF + "ffmpeg-master-latest-linux64-gpl.tar.xz",
             _DENO + "deno-x86_64-unknown-linux-gnu.zip")
COMPONENTS = {
    "yt-dlp": {
        "url": _URLS[0],
        "repo": "yt-dlp/yt-dlp",
        "files": ["yt-dlp" + EXE],
        "desc": "The downloader itself (~25 MB)",
    },
    "ffmpeg": {
        "url": _URLS[1],
        "repo": "yt-dlp/FFmpeg-Builds",
        "tag": "latest",  # a rolling release: compare the asset's update time
        "files": ["ffmpeg" + EXE, "ffprobe" + EXE],
        "desc": "Merges video + audio, converts audio, embeds subs and art (~200 MB download)",
    },
    "Deno": {
        "url": _URLS[2],
        "repo": "denoland/deno",
        "files": ["deno" + EXE],
        "desc": "JavaScript runtime yt-dlp needs for YouTube (~45 MB)",
    },
}


def pick_tools_dir():
    """A portable "bin" folder next to the app, or the user data folder if that isn't writable."""
    for d in (os.path.join(APP_DIR, "bin"), os.path.join(DATA_DIR, "yt-dlp-gui", "bin")):
        try:
            os.makedirs(d, exist_ok=True)
            probe = os.path.join(d, ".write-test")
            open(probe, "w").close()
            os.remove(probe)
            return d
        except OSError:
            continue
    return APP_DIR


TOOLS_DIR = pick_tools_dir()


def tool_dirs():
    """Every folder this app may have installed tools into, the active one first.

    The app prefers a "bin" folder next to itself and falls back to the user data folder, so
    the same install can see either (e.g. after the app is moved, or run from another folder).
    """
    dirs = [TOOLS_DIR, os.path.join(APP_DIR, "bin"), os.path.join(DATA_DIR, "yt-dlp-gui", "bin"), APP_DIR]
    return list(dict.fromkeys(d for d in dirs if os.path.isdir(d)))


def find_tool(name):
    for d in tool_dirs():
        p = os.path.join(d, name + EXE)
        if os.path.isfile(p):
            return p
    return shutil.which(name)


def seed_bundled_ytdlp():
    """The .exe build carries yt-dlp.exe; copy it out once so it can be updated in place."""
    src = os.path.join(BUNDLE_DIR, "yt-dlp" + EXE)
    dest = os.path.join(TOOLS_DIR, "yt-dlp" + EXE)
    if FROZEN and os.path.isfile(src) and not os.path.isfile(dest):
        try:
            shutil.copy2(src, dest)
        except OSError:
            pass

VERSIONS_FILE = os.path.join(TOOLS_DIR, "versions.json")


def load_versions():
    """Which release of each component this app installed (name -> tag or timestamp)."""
    try:
        with open(VERSIONS_FILE, encoding="utf-8") as fh:
            data = json.load(fh)
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def save_version(name, stamp):
    data = load_versions()
    data[name] = stamp
    try:
        with open(VERSIONS_FILE, "w", encoding="utf-8") as fh:
            json.dump(data, fh, indent=2)
    except OSError:
        pass


def github_json(path):
    req = urllib.request.Request("https://api.github.com/" + path, headers={
        "User-Agent": "yt-dlp-gui", "Accept": "application/vnd.github+json"})
    with urllib.request.urlopen(req, timeout=20) as r:
        return json.load(r)


# ---- Release signature check: ECDSA P-256 with SHA-256, standard library only ----
# Signatures are made with `openssl dgst -sha256 -sign`, so anyone can also check them with
# `openssl dgst -sha256 -verify release-key.pub.pem -signature SHA256SUMS.txt.sig SHA256SUMS.txt`.
_P = 2**256 - 2**224 + 2**192 + 2**96 - 1
_N = 0xffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551
_B = 0x5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b
_G = (0x6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296,
      0x4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5)


def _ec_add(p1, p2):
    if p1 is None:
        return p2
    if p2 is None:
        return p1
    (x1, y1), (x2, y2) = p1, p2
    if x1 == x2:
        if (y1 + y2) % _P == 0:
            return None
        lam = (3 * x1 * x1 - 3) * pow(2 * y1, -1, _P) % _P
    else:
        lam = (y2 - y1) * pow(x2 - x1, -1, _P) % _P
    x3 = (lam * lam - x1 - x2) % _P
    return x3, (lam * (x1 - x3) - y1) % _P


def _ec_mul(k, pt):
    out = None
    while k:
        if k & 1:
            out = _ec_add(out, pt)
        pt = _ec_add(pt, pt)
        k >>= 1
    return out


def _der_ints(sig):
    """(r, s) from a DER ECDSA signature: SEQUENCE { INTEGER r, INTEGER s }."""
    if len(sig) < 8 or sig[0] != 0x30 or sig[1] != len(sig) - 2:
        raise ValueError("malformed signature")
    vals, i = [], 2
    for _ in range(2):
        if sig[i] != 0x02:
            raise ValueError("malformed signature")
        ln = sig[i + 1]
        vals.append(int.from_bytes(sig[i + 2:i + 2 + ln], "big"))
        i += 2 + ln
    if i != len(sig):
        raise ValueError("malformed signature")
    return vals


def verify_release_signature(data, sig, pubkey_b64=None):
    """True if `sig` (DER) is a valid ECDSA P-256/SHA-256 signature of `data` by the release key."""
    import base64
    import hashlib
    try:
        der = base64.b64decode(pubkey_b64 if pubkey_b64 is not None else RELEASE_PUBKEY)
        if len(der) < 65 or der[-65] != 4:
            return False
        q = (int.from_bytes(der[-64:-32], "big"), int.from_bytes(der[-32:], "big"))
        if (q[1] * q[1] - (q[0] ** 3 - 3 * q[0] + _B)) % _P:
            return False  # not a point on the curve
        r, s = _der_ints(sig)
        if not (0 < r < _N and 0 < s < _N):
            return False
        e = int.from_bytes(hashlib.sha256(data).digest(), "big")
        w = pow(s, -1, _N)
        pt = _ec_add(_ec_mul(e * w % _N, _G), _ec_mul(r * w % _N, q))
        return pt is not None and pt[0] % _N == r
    except (ValueError, IndexError, TypeError):
        return False


def latest_stamp(name):
    """The newest published release of a component: a tag, or for ffmpeg the build's timestamp."""
    info = COMPONENTS[name]
    if info.get("tag"):
        data = github_json(f"repos/{info['repo']}/releases/tags/{info['tag']}")
        wanted = info["url"].rsplit("/", 1)[1]
        for asset in data.get("assets", []):
            if asset.get("name") == wanted:
                return asset["updated_at"]
        raise ValueError(f"{wanted} is not in the latest {name} release")
    return github_json(f"repos/{info['repo']}/releases/latest")["tag_name"]


def latest_app_tag():
    """Newest desktop release tag (vX.Y.Z). Android builds live in the same repo as android-vX.Y.Z and are skipped."""
    rels = github_json(f"repos/{APP_REPO}/releases?per_page=30")
    tags = [r["tag_name"] for r in rels if re.fullmatch(r"v\d+(\.\d+)*", r["tag_name"]) and not r.get("draft") and not r.get("prerelease")]
    if not tags:
        raise ValueError("no desktop release found")
    return max(tags, key=version_tuple)


def version_tuple(tag):
    return tuple(int(n) for n in re.findall(r"\d+", tag)[:4])


def app_update_mode():
    """How this copy of the app can replace itself: "zip" (Windows folder build), "script" (a .pyw
    run from source), "bundle" (Flatpak: a .flatpak file is fetched for you to install), or None."""
    if FLATPAK:
        return "bundle"
    if FROZEN:
        return "zip" if WINDOWS and os.access(APP_DIR, os.W_OK) else None
    path = os.path.abspath(sys.argv[0])
    return "script" if path.endswith((".pyw", ".py")) and os.access(path, os.W_OK) else None


def system_label():
    """What this copy is running on, as used for choosing which update to fetch."""
    arch = platform.machine().lower() or "unknown"
    kind = "Flatpak" if FLATPAK else "Windows exe" if (WINDOWS and FROZEN) else "Windows" if WINDOWS else "Linux"
    return f"{kind} ({arch})"


def age_days(iso_stamp):
    then = datetime.fromisoformat(iso_stamp.replace("Z", "+00:00"))
    return (datetime.now(timezone.utc) - then).days


def kill_tree(proc):
    """Stop a process and its children (yt-dlp starts ffmpeg)."""
    if not proc:
        return
    try:
        if WINDOWS:
            subprocess.run(["taskkill", "/PID", str(proc.pid), "/T", "/F"],
                           capture_output=True, creationflags=CREATE_NO_WINDOW)
        else:
            os.killpg(proc.pid, signal.SIGTERM)  # started in its own session
    except OSError:
        pass


def _gvariant_str(text):
    return "'" + text.replace("\\", "\\\\").replace("'", "\\'") + "'"


def desktop_notify(title, body):
    """A desktop notification through the freedesktop portal (works in the Flatpak), else notify-send."""
    def run():
        try:
            if shutil.which("gdbus"):
                done = subprocess.run(
                    ["gdbus", "call", "--session", "--dest", "org.freedesktop.portal.Desktop",
                     "--object-path", "/org/freedesktop/portal/desktop",
                     "--method", "org.freedesktop.portal.Notification.AddNotification", "yt-dlp-gui-finished",
                     f"{{'title': <{_gvariant_str(title)}>, 'body': <{_gvariant_str(body)}>}}"],
                    capture_output=True, timeout=10)
                if done.returncode == 0:
                    return
            if shutil.which("notify-send"):
                subprocess.run(["notify-send", "--app-name", APP_NAME, title, body], capture_output=True, timeout=10)
        except (OSError, subprocess.SubprocessError):
            pass
    threading.Thread(target=run, daemon=True).start()


def open_path(path):
    """Show a folder in the system file manager."""
    if WINDOWS:
        os.startfile(path)
    else:
        subprocess.Popen(["xdg-open", path], stdin=subprocess.DEVNULL,
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


PROGRESS_RE = re.compile(r"^\[download\]\s+(\d+(?:\.\d+)?)%")
LINK_RE = re.compile(r"https?://[^\s<>\"']+")
DEST_RE = re.compile(r"^\[(?:download|Merger|ExtractAudio)\][^\n]*?(?:Destination: |into \")(.+?)\"?$")
ITEM_RE = re.compile(r"^\[download\] Downloading (?:item|video) (\d+) of (\d+)")

TEMPLATES = [
    "%(title)s [%(id)s].%(ext)s",
    "%(title)s.%(ext)s",
    "%(uploader)s/%(title)s.%(ext)s",
    "%(playlist_title)s/%(playlist_index)03d - %(title)s.%(ext)s",
    "%(upload_date>%Y-%m-%d)s - %(title)s.%(ext)s",
]
RESOLUTIONS = ["Best", "2160", "1440", "1080", "720", "480", "360", "240"]
CONTAINERS = ["Any", "mp4", "mkv", "webm"]
AUDIO_FORMATS = ["best", "mp3", "m4a", "opus", "flac", "wav", "aac", "vorbis"]
AUDIO_QUALITIES = ["0 (best VBR)", "2", "5 (default)", "9 (worst VBR)",
                   "320K", "256K", "192K", "128K"]
SUB_FORMATS = ["(keep original)", "srt", "vtt", "ass", "lrc"]
BROWSERS = ["None", "chrome", "edge", "firefox", "brave", "opera", "vivaldi", "chromium"]
PLAYLIST_MODES = ["Auto", "Single video only", "Whole playlist"]
SB_MODES = ["Off", "Mark as chapters", "Remove segments"]
SB_CATEGORIES = ["sponsor", "intro", "outro", "selfpromo", "interaction",
                 "preview", "music_offtopic", "filler"]

DEFAULTS = {
    # General
    "output_dir": str(Path.home() / "Downloads"),
    "template": TEMPLATES[0],
    "restrict_filenames": False,
    "no_overwrites": False,
    "no_mtime": True,
    # Format
    "mode": "video",
    "max_height": "Best",
    "container": "mp4",
    "prefer_compat": True,
    "audio_format": "mp3",
    "audio_quality": AUDIO_QUALITIES[0],
    "custom_format": "bv*+ba/b",
    "sections": "",
    "split_chapters": False,
    # Subtitles
    "write_subs": False,
    "auto_subs": False,
    "sub_langs": "en.*",
    "embed_subs": False,
    "sub_format": SUB_FORMATS[0],
    # Post-processing
    "embed_metadata": True,
    "embed_thumbnail": False,
    "embed_chapters": False,
    "write_thumbnail": False,
    "write_description": False,
    "write_info_json": False,
    "sb_mode": "Off",
    **{f"sb_{c}": c == "sponsor" for c in SB_CATEGORIES},
    # Playlist
    "playlist_mode": "Auto",
    "playlist_items": "",
    "use_archive": False,
    "archive_file": str(Path.home() / "Downloads" / "yt-dlp-archive.txt"),
    # Network
    "rate_limit": "",
    "retries": "10",
    "fragments": "1",
    "sleep": "",
    "proxy": "",
    # Authentication
    "cookies_browser": "None",
    "cookies_file": "",
    "username": "",
    "password": "",
    "twofactor": "",
    "video_password": "",
    "use_netrc": False,
    # Advanced / setup
    "ytdlp_path": "",
    "ffmpeg_path": "",
    "extra_args": "",
    "advanced_mode": False,
    "log_open": True,
    # Updates
    "auto_update": False,
    "auto_update_asked": False,
    "last_update_check": "0",
    "update_frequency": DEFAULT_FREQUENCY,
    # Downloads
    "parallel": "1",
    "thumbnails": True,
    "notify": True,
    "watch_clipboard": True,
}
# Remembered across "Reset all options", which only covers the download options
PERSISTENT_KEYS = ("advanced_mode", "log_open", "auto_update", "auto_update_asked", "last_update_check", "update_frequency",
                   "parallel", "thumbnails", "notify", "watch_clipboard")
SIMPLE_TABS = ("General", "Format")
SECRET_KEYS = ("password", "twofactor", "video_password")  # never written to settings.json
SECRET_FLAGS = ("-p", "--password", "-2", "--twofactor", "--video-password")
# Options on tabs that simple mode hides; the header counts any that differ from their defaults
ADVANCED_KEYS = ("write_subs", "auto_subs", "embed_subs", "sub_format",
                 "embed_metadata", "embed_thumbnail", "embed_chapters", "write_thumbnail",
                 "write_description", "write_info_json", "sb_mode",
                 "playlist_mode", "playlist_items", "use_archive", "sections", "split_chapters",
                 "rate_limit", "retries", "fragments", "sleep", "proxy",
                 "cookies_browser", "cookies_file", "username", "password", "twofactor",
                 "video_password", "use_netrc", "extra_args")
FLAG_RE = re.compile(r"\s*\(-[^)]*\)")  # " (--write-subs)", " (-x)" ...


def first_token(s):
    return s.split()[0] if s.split() else s


# ------------------------------------------------------------------ theme
# Design language: true black, raised panels with hairline rules, colour only ever carries meaning
BLACK = "#000000"
PANEL = "#0E1218"
RULE = "#222A36"
DIM = "#8A96A8"
WHITE = "#E8EDF3"
BLUE = "#6EA8FF"            # primary actions, focus and the running state
GREEN = "#5FD68D"           # done
GREEN_DIM = "#1F5A3A"       # the off phase of the blinking cursor
YELLOW = "#F2C94C"          # stopped, waiting, warnings
RED = "#FF6B6B"             # failed
BG = BLACK
SURFACE = PANEL
FIELD = BLACK               # inputs sit inset in their panel
HOVER = "#1A212C"
RAISED = "#151A22"          # the header Settings button, one step above a panel
RAISED_HOVER = "#212A37"
BORDER = RULE
FG = WHITE
MUTED = DIM
DISABLED = "#566073"
ACCENT = BLUE               # highlights: ticks, focus, selected tab, progress
ON_BLUE = BLACK             # text on a blue fill (11:1)
PRIMARY = BLUE              # filled primary button
PRIMARY_HOVER = "#8DBBFF"
PRIMARY_PRESSED = "#5A93E6"
BUTTON = PANEL
BUTTON_EDGE = "#3A4556"
FIELD_EDGE = "#3A4556"      # visible against both the panel and the black window
STATE_COLOUR = {"queued": RULE, "running": BLUE, "done": GREEN, "failed": RED, "stopped": YELLOW}
LOG_ERR = RED
LOG_WARN = YELLOW
LOG_INFO = BLUE
LOG_OK = GREEN
SEL_FG = BLACK
if WINDOWS:
    FONT = ("Segoe UI", 10)
    FONT_BOLD = ("Segoe UI Semibold", 10)
    FONT_WORD = ("Consolas", 18, "bold")
    MONO = ("Cascadia Mono", 10) if sys.getwindowsversion().build >= 22000 else ("Consolas", 10)
    MONO_SMALL = (MONO[0], 9)
    MONO_FAMILIES = ("IBM Plex Mono", "Cascadia Mono", "Consolas")
else:  # Tk falls back to a default font when a family is missing
    FONT = ("sans-serif", 10)  # resolved by fontconfig, so it follows the desktop's fonts
    FONT_BOLD = ("sans-serif", 10, "bold")
    FONT_WORD = ("monospace", 18, "bold")
    MONO = ("monospace", 10)
    MONO_SMALL = ("monospace", 9)
    MONO_FAMILIES = ("IBM Plex Mono", "DejaVu Sans Mono", "Liberation Mono", "Noto Sans Mono")


def pick_mono(win):
    """Use IBM Plex Mono for measured data when installed, else the first available fallback."""
    global MONO, MONO_SMALL, FONT_WORD
    try:
        have = set(tkfont.families(win))
    except tk.TclError:
        return
    for fam in MONO_FAMILIES:
        if fam in have:
            MONO, MONO_SMALL, FONT_WORD = (fam, 10), (fam, 9), (fam, 18, "bold")
            return


# 20px checkbox / radio indicators and 40x22 switch (antialiased PNGs, base64)
ICONS = {
    "cb_off": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAABvElEQVR42u2VsWsUQRTGv/dmdtchp5IQ0opi419gJVuIeBErk9PyEFJshBRCGqthKi3SpfCKgFwpUSvRExG80r/gGlFsjyMBvbDZvdl5Fh54jXJ3nJ2/Zqr3Y5iP9w0BgLWWnXMBANJm84zx52JMQa6/l912+3TSQYBlwIXrd+5fMsnZxyFU6xAxAtDfZAQIiHJm9TYvfjz68OrZF8AyAUI372UXYk4+ichqFaoDggwAIPxBxuNTQKuK1RYRDcpQXH33vPVNAyQqbO+R4vOnfnj5/eHBV8zAjcbWExPVeirwHkCb1Gg8NEMURxJCu/OyldXrO0mer1TTyIw5Up3OflHfyFrE3KwhWdHHOIkj0hEU9WEt5x9RdbvOTyNMUwtYy+j1+wCiYzmJWceJ/HoQ0RgnPRPOBYhoANBxIvw7NhLMy8QsY8H8Fy5SKEJzWyZm2ZcFjaP3sHb2G1vLIPIA4MuC9DKWyqEUIwRZg3PB1HeiNLWYdvXg9j02sjUwjZaxVBIA3Gpsv9BRcjsfDa/MUQ4XTVTr+VHx+s3h000NCFWc7SoJ1xJlPq/ffTBzfYmEQcVhFxD6FwW72C/gJ+2L3QyY2uCzAAAAAElFTkSuQmCC",
    "cb_hover": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAABuUlEQVR42u2VMWtTURiGn/fcm9x77ZBQSx1FcfEXFEdHxbGDBVGkDpYa0LHT6Z3q0EGJUgeLKIWKdBQdO/sL6qR1tLRBh5jcJPd+DrGSQWNSMvpM5wzfw4H3nPcIwHtzaaoCwL+wuHGGMkcM5zRMf6WT3lZ70KHjxdKmnY+rrBU5V6wgwdBQoTA5Wi7gffsbKxuL+uS9OZmZ7r/mbJDwwXJm8i7PDQ4dUBR/djkHBSCYCUrcUcBh3mLu0XW+hJKstm3rJVFpN7nw5KY+Mwb3XtnDuMJeF9YlzevBG0vygkbe4+XTG7pbe2fRdEI+iqzRIqhfVba8Zc+CkFuBYzpsQjk2Ss5x4L05EvL0snqjCP2u4b25huMAo9SEsosyDMBEeJz0OKSpChMhQJRh7ndo1hefhMFZx4T5L5yg0PSPtzuEwVmXRf2NjJ73NvaJ+4VADyCLUDgFnVx0i5zZNFVRm7OS3x3tSjZaBPVUveUtmw1CulPQEUBt23aiU1xrf+fiCcrhXFxhL/vB2/qC5idfX6ur6HGq/aVNuxRXWZNjgYLEDOkvMZmBfhUssNM6YmVjUfvVj+Y06S/gJ8no3CT41A7hAAAAAElFTkSuQmCC",
    "cb_on": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAADO0lEQVR42q2VS2hdVRSGv7X3Offc3JOHqYmkg1JFUQuloANBglBEKA1OalXqs3VgBQUl1FGoeVgNLRocSB0ULCrSQTE1FhV8CzGDpnYiIiXQ6EQTUBuS3nNzz2Pv5eAmNjGJVPDfLNZmb/j517/2YgvAwICaoSHxAM+e1uaolRIL/DtaIV0ge+thqa7kkOXNwXf05uYWXvaebu9oAkCRdckEBTCWRWOYqF6h/8QBuTQwoEZUVXpPcRMRE1GFrrTGf0JUgbTGLCndbzzKz0ZE1FmGo5iuZJ7U56jPUbeUV4b7O3st0lyLtNBknjSK6XKWYRFROfSZxvkcUyZgs88B2aDMf6DcDK6AbBG1IfiCmbCdW02YUEYJ4RqIVAGPGDj3wZtMn/+SIFzyWgnDhHKQFg2DrwXeF8TXhXxzsp/J0SOYoMQzb/9JU0szRe5JC6NmjQjvUO+W1KwgK3Li9pDzYyeYHD0CwF0PvERUacI7MNKgMmu7ZoliixhBVUEaZJX2kB+/OsO3J58D4J7HX2fnU4dxxWqzrhIq2BDOjY5w9tgjFPkiQUko0oymtpBfLnzH58f3413Bnfe/yN37DlG9nAN2laAAwKvHGkOaJEyc6sO7jCKr09P7Hi0dLcxM/cTHIw+R16vc1v0Y9z79GotXCowJ1vhsoFG/OogqMbtfeJ9y8yamvx/jo6N7mZm6wNmje6jNz7Jl+33s7n2XrO4aymTtw5De07rJOS6akE6XOW1qs/LbxR/48JUekrlfMUEZX9Tp2HoH+4bHCUoVXK6IMctWqQkRn/O7tdy+qikiltpcTtctO3hw6Auu37IdX9Rp7byRPYc/ISzHq8nWQRAFSM2t8CAIqVcdnVu3sbf/aybPvMq2nQdou2Ez9arDWLvxXAfIhqOn3mNDQ6kMeQZFqohZZ5gaJV8dvZFdkiiMRzHiIUNRVVTEqMu91hZyLVKnIqKq6PL98vKQRTGiMD6ySxKjqmIdfWnCbNxGZELEhogJEVsyEkSh2JKVVedL2YRI3EaUJsxaR5+qioVBc+x5ubyjZ3AsMHSo0uodmXoSddTUrxNKop5EhD/U8WlS5YnjT8o0DDZM+T+/gL8AGq+3sWHQ+KQAAAAASUVORK5CYII=",
    "cb_dis": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAABgklEQVR42u2VsWpUQRSGv3PmzpjbKEhIsyFLwqpsb4zdbQ1YprexyCv4BFrkASxs7C0FbbeMa78Yl4Rd2CYEizSrc+/MSWGiaQJ3w9r5VcPA/3FgOP8Iv1EgA3S71Yr380AL6rqMk8ng53WHXB02HjzeKoJ7jdkuWIkhyA0mAwQDmSPyqYnp1fT712NABZDuo52uL+TQsNWc8zsRztpMaMaqqr4U5KxubGfy7XBSAOY0H5gU9+qYe9Oj4QkLsPHwyRsfdOQ0HQB7sr7+tAx30w8z3p+Mhvu93rM7nc48tZHNZqUbjz//2uxvvxXhRTx394sQ6gDqVe0U0E5nngaDQdNGWFUV4zGqaqdm4kOog6o6A7AsxdVLL0i+zKLqTP9cC8ZtuZZVlsx/4TKFduPmttjBv1nNOQmAqDW3nFgvs+ScpIjRx7CS6pxlDcizWemrqqLt6gFNzrImQh2jjwKw1d/+IK54XsfUnx59WbQcNn1wI0vNx+PRcG/p9fVPCnapX8AF8Z7E4eZsTIEAAAAASUVORK5CYII=",
    "cb_dis_on": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAACk0lEQVR42q2VTW9TRxSGn3PmXl+nCYkxiT9SZFG16qJSu2lXpRIrfkb/CIsuuuD3dMUmK0TTFWxAQqhqoaIBfxFjohj73jszp4skioNjSKS+0kijmTPPnDlzzoxwJAUiwDe3bq2RZxUuoiwvnt6/fzjPkJPOV9//+GUm1V8h3jRjxQABOY9jYAKIMAXdzW32y1+P/vgbUAHk2x9++iJauuuSpBWC5zJyLiF431Mpbz55+PsLBSxEd1eTtFWWRW6XVFkWuSZpK0R3FzD57vbtVT8q/xSRtpnBkmN+qBgCiKCqJiKYWTepp19rMY5VIL0o6ES1+harq1eYcyItxrGq6pxdmCJCDIFafYtmu0Oj3UHVcQJQ50yXrDyHJQTv2bi6Sf1aE+9L3r0dEmNA5uwXgDFGYvQLngXvubJeY7OxDQj7wx77b3qIyFEiLQIFM6NW36K1fYPjQCMixOBZWV1jq3kdVcfb0YDxaIBL0oWTJKfJaqgqV+sNKpUMgGF/j+A9WXWFZqtDkqQcjPfZH3ZR58AWw6+n/gkxRob9PfJ8xvpGnUa7Q1ZdodHukGZVJofvGPT3UNWl95bMF5SIcHgwpiwKWp/fYG1tnWr1M1ySMH1/SL/78pOJsLCVSxLyfEr31XNmsylpWqHMc/qv/yHGiIh+FJjEEM6YmBnqHEWe0331gvq1JgfjEWVZLo3bXPWIVmo6A8ozd2+GqiN6z6D7L3k+PYrbcpgBZaWmM328szPB7IG6VMysOJ40MEPE1DkTETsdP9vMrFCXCmYPHu/sTBQQp+FO9GUvTSuZXFJpWsmiL3tOwx1AHKCD1y9HG9vbv6m5TbB1MwqDCfD+vHY8NxHhjRn3cvKfnz3afX7ywP6vX8B/vBRs0R2Ihs0AAAAASUVORK5CYII=",
    "rb_off": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAAClklEQVR42rVVP0gbYRx9vy93egnRIqJiB4dO0kqXLG21FYSaIBqw4SIEwUbKpwhil4Db4exScPKj2LoIJrSCOKidbGuLg4vY4tTBoaJFijYk0Vzu10FPolTMkL7p/rzv3bsf73sfcAWWZYmrz8LhRFU4nKgqhUvFN6ZpelKpVAEAuvtGOxnOc4AeMTu3AYBI/AT4C0G8XZqfWr265pKg+6Lz2UCzXlE9Y3h9D3OZ9DE7zkcGts/JLSTEE8Pnr85lM1/zp8eDq+9nd4pFybU+MTHhBCMvHldW+j+w42RsJ/8y480k12Znc8V/0T4wYPiyvqgm9FckhO/kJP105d3rT64GnV9wqG/0TqWmbTlOYec0l+teWVB7rvODg7sEAPX139l1EuyVjRWGsSSEp/nEtu8vz0/9sCyLNPfLggtzDovcb/tP6PPCm18BKfVNpezi+bhjCkiprSi112bGQzV69Y7gwhyABxeMHnO4IxIf51BE9gNAQEodN8DlhCKyPxIf5x5zuAMABADYREO5bPqoqRbzzEybStk3CW4qZTMzNdViPpdNH9lEQ64gAdTqFAprSql8NJoSABg3g6PRlFBK5Z1CYQ2gVgAkwoMJP4EbmM6icXDwjVAiXC4TtgncEB5M+AXKDLE4M5lm0D4xWs6icY9LXexyidHCoP3Fmcn0+bx4XXg87VJKPZk0natb8hpQMmk6UkpdeDztAK8DYAEAGvO04fXf2j1EHxFxQEqthNhoRMS7h+gzvP5bGvN0cWNQV3Rkoyc2dthmxuuKcvYvp+RmsM2M1/XExg67oiMbAMiyLHHhxCFPTCexVaNVLQd7ZfeKun7rbSqVD/bKxgrNWBIkjDx5Ypfapqzl8F/qq5wFi3IfAX8BFpZ/qOWEuC4AAAAASUVORK5CYII=",
    "rb_hover": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAACf0lEQVR42rWVP2iTURTFf/clLVUTtZUqdejgZLU4ZVFRUVAcBKdULArW4YtDlUDpJoTOLi0u5htUKPgnWSw4iCKiolLIJNV2cnCwVKm1NmppknccPqJtkbZDPdP7c+5598K598Ey5HJyy8/6HyjZ/0DJtXBt8SZdUKzYZTWAbFEnMC7Ic0CenQDm+GSO14jbg2l7vDxmiWD9Ishr96Zt3NzYzP7yNN99lRc4xgDwdLo4hxPb2Pxzhjc/prkYZmxisagB5CQ3YOYvDetQIskT7/lZWyC79ReFgR6bX1LmLTV920BXrJFB59hYnuP4jfP2sq5h0QJdvsuupgRva1Umyp85FWZssp75ntbo4fdfUD2TIK+2xHYexuLsni+z7/pZPuSEOQAJzLjjPfMzHzkZZmwyKKkBZMUuqw0cterAUatGYrKgpIYwY5MzHznpPfNm3JEWlZEt6NjVp1LvsM4BRGIro87pHda5q0+lbEHHAByAr5GZ+8rsQgf3JVmYorqaYJiiKskWOrg/95VZXyMTCUqGcdBXeR6mrFIs4sDEqjAVi7gwZRVf5TnGQSRz/SMkJHagyBrvWpd6cyX84YoxiR39IyQc6wx37TRlM6YwOgH2fkFrDf7DNTrNmLp2mrLDTIhXLs6RoKSGdBoPWkPZsnQaH5TU4OIcQbzCLGpuFyOfbGFL4zhnzExBifjqtiFuZmoc50yyhS0uRp5620myK/c02jei6Z4htf712b8yjYwN0DOk1r4RTV+5p1FJlpOcAzADiW7naGpu51GQV1uYsgqY0gXFcs8Uzz1TPF1QDExhyipBXm3N7TxyjiaJbrNF02Zdh8N/GV/rOWBZ7y/gN+8ZiRo1dr+EAAAAAElFTkSuQmCC",
    "rb_on": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAADX0lEQVR42q2VT2jcRRTHP+/N7G+3yaYklVpZPLREbPVkNYjB+uek9NIeNJUUV3orKMWjLQrbPeXiRSSCB6EYaCE9CRWxoCZW8SLpSYsFrSKxSCENSXaT3d9v3vOwm7SNHjz0zWlm3vvOY97nzcA2azRct6+dvuQjpy/5yP/xlbsnE7MeLh6TBPD2RT8scAznyWTsAQjK3wgLDrMfTMgX22PuEdzcODnjjw8O8FEo8QICqQDru2uAEAGHlDPfavPmx3X5+W5RAWi4a1PE3prxF7MBPguRnZ0WCQxUBbfewaJOb1AeJKSClW6bo9N1mdvUkC2xC/5oqcSPIgwVXQoRoruBOxoDAqTC+rqKO0XMiO6s5jlj05NyveGuunm56pyLWV9MiW5GzJTyYKDbXmOjtUI2oJR2KG6GKLHoUsSMIXXObRZIAE5d8JcqVb7cWCWJEtyMbIeytPgr359/l8VrV3BL7BkdY/y1JrUDT9FpWS9TI1WGCBtrvPzhpFyO/ZrUAUdwdyOWhaW/fmP2vedoLd/couDGwuf8+dMcrza+pvbY0+TrCSR4r0zUgcvq7oJwMBUIgro7sSRc+fQdWss3CaUyIgIihJhRdFp888kp3BxEALQfe9DdRc+cZxhntyXATEIMrC2tsXjtW0SEVHRxd3AnFTmIcOvGArcX/yBmCp7EEuDsPnOe4fgv0gXcDPeE8x/m4BhmRT/Be02njrOMcEsDoOopN6q7dvLgvjFwJ4TSHec+1SO1A4zU9lF0HURcAyDcmjrOsoqI41wNEccxADPn0OtTxGyAVHS3BC3lADz/xvvELOBmgFo/9qqIbDX3DCA4IqrkG05t/0FeaXxFbf+zhFIFjRm79z7B0TOXeOSZw3TbhmjosdHDbwZAGu7KWVjaz3flKuOdVh/s1GPREty++TtuieGHRilVuMOgU5QHiZ01ftj1C4c4CwrQbIqZcKLoshozohuFqNJdN1LujNT28sDDo7hDp5Xuab2iy6oJJ5pNMQBtiljDXacn5Xq+zhFgpTxAdCMhJEes6CTPO8ndzRBJbqTyABFYydc5stnHTRHrZShiE7Mepusy124zbgXzlSqhUtVQqqAhCxKyIKWKaqWqoVIlWMF8u834dF3mJmY9NKWX4X1/YLnfX8A/oZjURDlCH/0AAAAASUVORK5CYII=",
    "rb_dis": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAACIklEQVR42rVVTWsTURQ9981kMKG1UkhaXRiThkySBlucMpCUWCioG7djNl2Im279B/0LbrsRtzFbN+oqCpEWngtpNRGxxoXSSIuVksh8XReZlLQFk0V6Vm/mnnvmvnfu3Aechzj7QteLk7penByFS6cfLQWoegBwY968q4AeMrjIPq4BAAn8IFDdAz/7trv96mzOaUHLUlCtevG0kVFC6lNV1QquY/8B8xsAOwErD6Lbaki77Lr2O89xH7U+y0Y/d1BQAPAT2VsloWivwdyBx4/dbvh5q1X7O7iHeHzlkhruPoBCT0AU8T37zt6n92/7GhQsODVvJEHaB5/9huu597835M9+5SvtNgFALRbjfiXXM8ZVVVFfCBIZsH3zy678GhS4IQBQMmtuzeULB7OpxSgAGIYROn/GvWMKYphNLUbn8oWDZNbc6nE3eiYlc+ZqeqHEiezS2oDYf9HnJLJLa+mFEidz5uqJ7Qyse459NB3hCgCSUrrDBAMOTUe44jn2EQPrfUEiYJnZr0kpHcuyRO8bQ8GWZQkppcPs1whYBkBC14sTAM+Aeq3RDgwYBSdcwg7AM7penBAYM0SzWT8GaB+MPADEYjEeNfmEy8gDtN9s1o8JABI5syJA966E3eiAIcOEKXBb/d1Vf/ngl3sft8siiGwqIW3qsENlAGwYhjpC26gA+LBDZSWkTRGwGYTG29hj//UuZDhcyPga24DFuK+Af2SEMFu0y6CTAAAAAElFTkSuQmCC",
    "rb_dis_on": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAADDElEQVR42q2VzWtdVRTF19rn3PdiNKGpDaGiEwW1lYe21kHgSYuCIoU6us4KHftPhPwTjgudmZGDIgqVPAw4aG0NxbbpQBxISam1JbG8j3vOXg7uvclLteCge3Q/zl5n7X1/dx/g32FPP+j1+gu9Xn/h/6zlgbuyDFhbywBw7NRHnxn0haSTkpYAgOR9ktcd/Pr2tR++fTrngGBZlmFtbS0ff69/nEXnK6OdBgG5IHm9mAYaAQEuH6iafHnrl41bbe6U4IoBq/7Wu6fPxMK+odl8Tik3rji1sSQJAEKMQe47qfLPtzYH660G24u3P/j4zSC/BnDO3ROJuF+EAwLA/Q5JSGYWAe1m2qk7V6/cBVbMWofM6SLNDohJgnuGWYCFAHdvyidIRHdPNJtjThdrY00p77z/4ScWut+lVGWSoRZzFEUXh48soTszC4IYj0d49HAbo9EQZgGAICnHWATP409//fnH761ODudBCqBaZ0XRxdFXX8fc/AJiLBBixIsvzeOV197AzAuzkHLjhwIpKZxvOSKgE3InCQMJyXH4yBKKTgcpVZAEScg5wczw8uLRRkwgYXInoBMAaL3+2UMgFxs0KHeEUKA7Mwu5g9xnlyTcHd3uDIqig+aDU3KAXOz1zx6y/6AfJEESz45nv7ebG5cfQ3rQOBFpyKnCeDQCaa2LPVbMDFU1RlWNW1GRBkgPbm5cfmwABPAGzSTBW/QePdyGe0YIYX93C5CAv/68D3eh7jecZgJ4A4BqdpgvQSIg1o0OGI2GuPfHbxgOnwCNy/F4iO17v+PJ3zs1NhIAERLJfKnxUgN57OT6RohxOac8BXYNcdHpgCCqagJ3n2IQKcQQc0o/3b5+pj81flZdIV6Q+66ZRQlpbxiQqCYTTCbjvbJbMTOLct9ViBeAVW8EVx1YsTtXr9xNlZ8DtBNiiJKyanqdpEgKgEueJeUQQwS0kyo/1/7HwKrvOSzLMmxtDtaVqmVJgxiLEIsimAVjE2bBYlGEGIsgaaBULW9tDtbLsgytw+c+YPG8j4B/AE0MuGAQaYnyAAAAAElFTkSuQmCC",
    "sw_off": "iVBORw0KGgoAAAANSUhEUgAAACgAAAAWCAYAAACyjt6wAAAEkklEQVR42tWXT2wUdRTHv+/3m9nZf93Z3bb8LRIoWMUFhaAQKwkcWsQ0IbFOPOlNTDx4Ew+ePQgnPZiIx55wLcHgP2iMIYhAKGKhVBopJFaUdJfdznZnZ5eZ3zwP7ULB1ZB2TeQlM5lMXn7v83vv933zhtDALMuS2WxWzXtF23utFJpoZ09kiwD4X2LOBv4nuE09PbHH0l19Qtf2EtNGBi9p5L9AYwJNMfHlwPO/+K0w/uWloSGnESQ1gut9ed+rkWjsfSm1znKpCLuYh1spA+B7W16g0dw9Eo3DTLUhnkhBKX/CrTjvnThy6PCDkPQg3EvWWx9E4i3787d+x8T4iLKLU1C+T3XfWUBuAiJYahqbqSXo7Hpati3rgFueOfB19uN350PSfLgXrTcPxGLmO+Ojw/6NXy8JMAs9ZAAgKOUDAKSUICIEQbD4OjND+R5AFKxZvynoymzVHMc++G32k/11JnmvrG/0xxOpD8evDHvXfvlJC4UMIXUdrluBUj5isTj0UAhupYJarQpd18HMi4aUUoMQknK3JonB/vKOzh2r1m4YPTY4cMWyLEkAU0/Pa9FwW/pqyb69cvj0cdY0XQBAtepiw8bN2N69C0uXrQAJgdu5KQyfO4WL589AD4Wapmoigu97wdbu3ZQwW29W84UnhoYGKhpArCX39ekho2Pi6ogCsyQh4DoOevbsRW9fPzgI4HkeAIZppvD4kxmsXrMOR7MDCIWMpmRyruZi4uqIem7Hng4/Ge0D6LCYTbPRXy5Ns13MsR4y4FYcPLVpM3r7+uFWnLtlVkqhWnVRLtl4YedubHt+J9yKAyFEU86j1HTYxRyXS9MspdEPAMKyLCmEzNjTOVK+J2aVQ9jWvQscBGBmCCFARCCiu8+1mott3TthhCNNEUy9zMr3hD2dIyFkxrIsKSZtmCC0VZwZACClFFoSJpYuWwHP80D0995MQsD3PKTTbUi3tsP3G/stKJNgqjgzAKFt0obZsDYkBISgh9qxEAJg/GcmVpmwwchHYy0AwFJKlEs28rkpaJrWUACz50WDPV1EsZCHpmtNEwqBOBprARj5VSZskc1mVRCoUTPZzlLTAwDwlY/hcz9Am+t1zMF9cIFSiESi+Gn4DCpOGULIJomYITU9MJPtHARqNJvNKgEAStUG44kkmal28u7cQTQaw8XzP+L0ySEkzBR03bi7iKbrMFNp/HzhLE59fxzhSLQpIpkTCMxUO8UTSVKqNggAEmBas/KzG8IIvR5rSZh/TE6wEIKElBi7fBH2dAHJdCvC4QgAoFi4jZPffYOvjh4GEZrSYuqAAQdBZku30PXQzTuF0tvXr4/4NP9T12KmPx8fPe9dG7ugGeEogQhuxYFhhJFubYcQAsVCHhWnjHAkCiJa9Nmrq79WdXndhi1+V+ZZfcYuvHLiyKeDlmVJOTY2xpZlyWODA1dWr8/Elq9cu4MZqpD/E4FSFA5HQEQol2fgODMgIWAYkfsCLPQCAOV7CDgIOrueCboyW3XHsQ8eHzz0UT1xDz9u1VdkXuRUuIBx65EYWB+Jkf//+NP0F7JymOtKS5m4AAAAAElFTkSuQmCC",
    "sw_off_hover": "iVBORw0KGgoAAAANSUhEUgAAACgAAAAWCAYAAACyjt6wAAAE9UlEQVR42tVXW2xUVRRd+5w7c+dRaOi0lJYOlLYG0gIRNZTQYkADlVAeydAh8ogPEg0+YkoREtEQI5jwaPCZ+OGHDxCdsYpYosgHMYiIFFptQcS2lrZQ2ukALZ25cztz7/aDTlObapDOh+zkJCcnJ2evu9deK/sSRgifzye9Xq8x5IjKt1WOQy8SE2OBva9WXAfA/5LzVuLhB2U+n/R7vcbaigrnvfcUlqqqfbkQYgYzj2eYlAh8BMFE1GWaZr2ua1/V/XGqel9lZSie+x8Bxi+8tvfDVSmu1B2KYsntuNKG1pYmBLu7AObEVJAIrtTxmJSdi4xMN2KxaNO1YPfWV8of+2w4SBpe4p3vHNjpSkvffL6hFt9VVxktfzZC1yMEZsJQTkaPkVXVztlT8rCo1CPzp89CMNC5a8tzj24ZSjcNBff62/t2paVNePFQ1f7Y0W8OCmYWdrsDRAKGEQMASClBRDBNc9QgTdOErkdARObCxSvMZZ41SiBwdfdLz6/dHMck45vtb3zkSc+Y+Oahz/dFq7/8VHE6k4RVtUELhxCLReFwJMFitUALhRDRI1AUC5h5VAsArFYrpFSovq6GmDl2/+ziebOLHm7YsH71OZ/PJwnMVLFpj8Odn3ehraV54rt7t7Oq2gQRQdPCyJ8xC3OKFiB9QiZICAQDXag5dRy1p0/CYrUmiO5bnabrEfPZ8pfJnZ1zue1847TKPZvCAkTsmpxRarc7s44crjKZWQgpoYXDWPjIcjzxdDmm5c9E0phkOJ1JyMmbitWPb8AK7zpEo/2Dj48mmBlEBGYWRw5XmXa7M8s1OaMURCwAwOFwejqutHFLcyPb7Q5ooT4UzJyFRaUeaOEQNC0Mw4jBMAxEIhr6entQPL8EhXPnQwuHIIRISD+qqg0tzY3ccaWNHQ6nBwBEWZlPSimnt7Y0ka5HxK2KEAqLFoBNE8wMIQSICEQ0uNd1DYVF86Ha7AkRDAAIIaDrEdHa0kRSyullZT4psrLakkFIDQY6AWYyDANjxiYjfUImotHoiBSSEIhFo0hJSUWKKw2xWDQhVA/QTcFAJ0BIzcpqSx6RGxICQtBtNbcQInHmOFJV29vdPWB0u9LSASKWUqKvtwfdgS4oijJoB8ObWioKem5cx/Vr3VAsI9+7Q0WzKy0dYHS3t7t7hN/vNQzDaJiUncuqajOZGYYRQ82pH6BY4l5n/g2caRiw2x04W3MS4VAfhJAJATcgFHNSdi4bhtHg93sNAQDhcKgqI9NN2Tl5pGlhOJxJqD39I058fxRjk8fBYlEHH1EsFiSPS0HdmZ9w/NgR2OyOhIhkQCDIzsmjjEw3hcOhKgAQYKbgpY5qTQu1lyzxCCIyTdOEVbXhoP9j+Pe/j86rl2EOKDoY6MLXXxzAJx+8ByIkRBwDHggiMkuWeISmhdqDlzqqwUzSV1AgN258Si9+aEnrlLypq6L9/bH6uhqh2mykWKxobvwdtadP4tyvZ3Hm5xM4fuxbXPytHharFUKIUfde3EN7e27w4qUrjeIFJfJasPvJHdue+cVXUCCl3+9nn88nN6xffW7Ogwud9z0wdx4zGxcvNCAa7SeHwwkhBEJ9NxEO3QQJCZvNDhCBBr7+ThczIxLRYBiGuXjpSnOZZ40l0NWxe+sL696Kzwi3P27FRzPmhLjKfxq37oqB9a4Y+f+PP01/AdGs7tlCA8XMAAAAAElFTkSuQmCC",
    "sw_on": "iVBORw0KGgoAAAANSUhEUgAAACgAAAAWCAYAAACyjt6wAAAD20lEQVR42tWXX4gVdRTHP+f8ZvbO7l1ZXcQWdoNEBE0F0QjqRUgIAnUfbFeJEupBerEkao2SoIeCLINSCF8tIndTyAwKhKBeIlDSNuhFVmwj0E1T9273z/zO6WF2Te0aa3uN+sLwm4Ezv/lwfodzviM00cCwh5FBiTPP7i7PjbCAFurtAS6JiN/qmzOSW8E9ftDLizrYYNDvxio3FuF/jf9HElyU86J8r/DJ+SmOfbBNKs0gpRncs8O+RQOvpSWWuENsgNkcoRzcixVAAyRtIAqNGmcs8vI7g3LoZki5GW7HIX+jvcxQowZ5jYgAgshtZs+nN3fALSekCWmpABLAHM9reF7LSbMkpBn8XmHPvi2y63pIuQHuQ9/TMZ8Xpq6Q46gIOtfTdDeyTmXy18uM//AVE+dO4xZZ0LucvhXrmN+ziOokBmYdXZpM/cab+x6ToRkmmbl55iPfnHXycbVCAyNB5lpvxXmmmXLy0/18e+R1Kpd+uSEi6+xm9SM7eGDLK8SI4+RZp6bVSR59d6scHhj2IO4uz79PRyPlx9BGb17HW5O5SFt74Iv9TzN6/EBRTxoQkZnOgFtRaovXbqL/xSPEiCWJSGzoz2mDZW89wZSKiOcZG7J59OU1rBVwZpGsHDhx9D1Gjx8gJCkiilvEYo7FvIATISRtjJ04ytcHXyIrB21UzbJ59OUZG0TEtdiQze44gjP31BGSwOTFK3wzvBsRxWLE3ZrGxryBaODkZ3u5MDZG2p64GW7GZgAdGPYArIw5Qiuy50aawU+jX1KdvAgizeGuq1URwS0yduIoSQmNdQRYOTDsQfugS5yFFkFa0YjdUYWJc6dA5FrNzaZ7Xzh3GgyZZlnYB13KHZKbcXsF48U7N0nH4bILExrAW1GDgBt09y6/bnzMTt29y0DxaZaJcbis0x17NCQ4zlwHGqqBRg3uXrmetFTG3eFvj1mKGGDxmo3EOhbacGB0ZFCiFptyWARpiRkQIW9EunoWsmbjEO5GCGkzXwJASFLcIsvXPUnP0nupT+WiiqhyGEDdXZIqx6pXGU9KqLcki0qtYjy4dTeL124i5nXA0ZAUlxariBDzOnctuZ/12/dRr0ZLM9XqVcaTKsfcXXRwBN27TSoIO9MSIkoxdObqp1ywKPTvOsJ9/UOENLvWpM2KFRFWPPQUA68eJ2kru5vENFNB2Ll3m1QGR9A7ahbcHVGh1A4Xzp7h7HefM3H2FGY53X0ruGf1w/QsXUW9hlluVp7fxCzcebtVjIW0lJCU/vSDCB4beH1qFnbrXzGsdmPHkWnDqrM1rP8Ly/9f/Gn6A/WPVFaUtNN+AAAAAElFTkSuQmCC",
    "sw_on_hover": "iVBORw0KGgoAAAANSUhEUgAAACgAAAAWCAYAAACyjt6wAAAD/UlEQVR42tWXUYhVVRSGv7X3OeeemTvOoMhgOaDli2MjSkRgWj0USaFGGRNECcVIvYS+OEJJD0FBWk9GIfoSgeQ1JWUeNIJQJnwJalSisCHIicBMnevcce65Z6/Vw53JRmdy7GrUgs3hHNbe+9//+ln7P8IUUTLz3SJh4t3MZM8JZnMLo2cFF0XEpttzIuQ6cCXz3d0Sdhy1Yvts1qjxpAWWqtJuhlw/4ybDQARzjnPiOeWEQ+cu0rdltVQm9p4W4ETC7n57Nkl4K0lZZAZ5BiE0zppqHSCAjyAugHOQjTGYZby+cZXsuxakXEvxnq/snWILvVkVqlWCACKI2T/nTkNOlEQUUvB+/Jth1StYVs1JmyJfaILKZbb3rJStfy23TGLuuG1vncOWy5fIzXAiuEbLaSjFWY4L54b54ZvjDA2eREPgjoWdLL73YdrntzN6GTVUW+e4qPw7OzY+JL0TmORP5vptfbGVT0fL1MyIGlabGYhRaHIc3fs+fR+9zaXzv05KKbbO4dHuV3mq5w1CwEzJW9pcPFLmmZ5VcqBk5sXM5OMBmrMRvo9j5tcyjEaZA8wCabNnz5uvcOzQLgCc83W91DsDqnWpLV+1jk07DhICGsUiec39krSw+IVljDoRsXyENcVWOqoZeivAaQgUZ3mO7P2QY4d24aMYEYdqQENOCDmqAREhihO+7T/Mvp2v0dzi3dgV1WIrHfkIa0TE3Lhg15thTrDGmTOi2HPxtzKf7d5WBzZev6ly87yGc57PP3mPn8/8RNocmQZMjfUArlQyD3TlGYLdgtKqkjbDd19/SaV8od70pgA3WauCamCg/zCFFFfLEKCrVDLvhjtoM2FuCPUe2jBADHEwNDgAIjiZ6ZLC2cGTmCIhBxPmDnfQ5rhNYao3f7Qp5ri2IYbFOO89CI1rUABTmLegE8ywGSw5wfG8BYsRh3kPYpxvG2LYjV8rp6MEQ9CGATpPdQyW3PcIhbSImSF/W2bBrH6IZQ+spZahcQEDTnd3S3AATjgggqg1rkERoVYNtM+fy+rnejFVfBTDNCCjOEY1sPKJF1nUtYTRkVycR5xwAMCZmUQt9FXKDBUSHNY4i847RkeUp1/exrKV68hrGZjhfDRpiAh5LeOuzvvZ0LuTsStB0ybnKmWGohb6zEzcfnAblksF2Jw0ISKEGQnnBqoyE0IQNr17kMef7yVOUjTkkwYiPLj2JbZ+8AVJoWiWS0ibnACbNyyXyn5wt9UsmBnOCWkRzp4Z5NSJI5z9cQANOXcuvIeuFY9x95KlZGNoCNOYhdtvtxRVpZBGJOlVPyiCZRk2NppTSG9gt/4Nw2pWbz9XdQpJof6ckWH9X1j+/+JP0x/OhmQ27cWNOwAAAABJRU5ErkJggg==",
}

def apply_dark_theme(win):
    pick_mono(win)
    s = ttk.Style(win)
    s.theme_use("clam")  # the only built-in theme that honours custom colours everywhere
    win.configure(bg=BG)

    s.configure(".", background=BG, foreground=FG, fieldbackground=FIELD, bordercolor=BORDER,
                lightcolor=BORDER, darkcolor=BORDER, troughcolor=SURFACE, focuscolor=ACCENT,
                selectbackground=ACCENT, selectforeground=SEL_FG, insertcolor=FG,
                arrowcolor=FG, font=FONT)
    s.map(".", foreground=[("disabled", DISABLED)])

    s.configure("TLabel", background=BG, foreground=FG)
    s.configure("Muted.TLabel", foreground=MUTED)
    s.configure("Word.TLabel", font=FONT_WORD, foreground=BLUE)
    s.configure("Data.TLabel", font=MONO_SMALL, foreground=DIM)
    s.configure("TLabelframe", background=BG, bordercolor=BG, lightcolor=BG, darkcolor=BG,
                relief="flat", borderwidth=0)
    s.configure("TLabelframe.Label", background=BG, foreground=MUTED, font=FONT)

    # Buttons: the clam focus ring (focuscolor) marks keyboard focus; the edge marks the button itself
    s.configure("TButton", background=BUTTON, foreground=FG, padding=(14, 6), relief="raised",
                bordercolor=BUTTON_EDGE, lightcolor=BUTTON_EDGE, darkcolor=BUTTON_EDGE, focusthickness=1)
    s.map("TButton",
          background=[("disabled", BG), ("pressed", RULE), ("active", HOVER)],
          bordercolor=[("disabled", BORDER), ("focus", ACCENT)],
          lightcolor=[("disabled", RULE)], darkcolor=[("disabled", RULE)])
    s.configure("Accent.TButton", background=PRIMARY, foreground=ON_BLUE, font=FONT_BOLD,
                padding=(30, 9), bordercolor=PRIMARY, lightcolor=PRIMARY, darkcolor=PRIMARY,
                focuscolor=ON_BLUE)
    primary = [("disabled", PANEL), ("pressed", PRIMARY_PRESSED), ("active", PRIMARY_HOVER)]
    s.map("Accent.TButton", background=primary, lightcolor=primary, darkcolor=primary,
          bordercolor=[("disabled", BORDER), ("focus", WHITE), ("pressed", PRIMARY_PRESSED),
                       ("active", PRIMARY_HOVER)],
          foreground=[("disabled", DISABLED)])
    # Quiet text-only buttons (Clear log, Show, the log toggle)
    for name, bg in (("Link.TButton", BG), ("Tab.Link.TButton", SURFACE), ("Panel.Link.TButton", PANEL)):
        s.configure(name, background=bg, foreground=MUTED, padding=(6, 2), relief="flat",
                    bordercolor=bg, lightcolor=bg, darkcolor=bg)
        s.map(name, foreground=[("active", FG)], background=[("active", bg), ("pressed", bg)],
              bordercolor=[("focus", ACCENT)], lightcolor=[("active", bg)], darkcolor=[("active", bg)])
    s.configure("Settings.TButton", background=RAISED, foreground=FG, padding=(14, 5), relief="raised",
                bordercolor=RULE, lightcolor=RULE, darkcolor=RULE)
    s.map("Settings.TButton", background=[("pressed", RAISED), ("active", RAISED_HOVER)],
          foreground=[("active", BLUE)], bordercolor=[("focus", ACCENT)],
          lightcolor=[("focus", ACCENT)], darkcolor=[("focus", ACCENT)])
    s.configure("Header.Link.TButton", foreground=FG, padding=(0, 2))
    s.configure("Accent.Link.TButton", foreground=ACCENT)
    for name in ("Panel.Link.TButton", "Tab.Link.TButton"):
        s.configure("Accent." + name, foreground=ACCENT)
        s.map("Accent." + name, foreground=[("active", PRIMARY_HOVER)])
    s.configure("Panel.TLabel", background=PANEL, foreground=FG)
    s.configure("Tab.Data.TLabel", background=SURFACE, font=MONO_SMALL, foreground=DIM)
    s.configure("Panel.Data.TLabel", background=PANEL, font=MONO_SMALL, foreground=DIM)
    s.configure("Panel.TFrame", background=PANEL)

    field = dict(fieldbackground=FIELD, bordercolor=FIELD_EDGE, lightcolor=FIELD, darkcolor=FIELD, padding=5)
    s.configure("TEntry", **field)
    s.map("TEntry", bordercolor=[("disabled", BORDER), ("focus", ACCENT)], lightcolor=[("focus", FIELD)],
          fieldbackground=[("disabled", BG)])
    s.configure("TCombobox", background=FIELD, arrowsize=14, **field)
    s.map("TCombobox",
          fieldbackground=[("disabled", BG), ("readonly", FIELD)],
          background=[("disabled", BG), ("active", HOVER), ("readonly", FIELD)],
          foreground=[("disabled", DISABLED), ("readonly", FG)],
          selectbackground=[("readonly", FIELD)], selectforeground=[("readonly", FG)],
          bordercolor=[("disabled", BORDER), ("focus", ACCENT)], arrowcolor=[("disabled", DISABLED)])
    win.option_add("*TCombobox*Listbox.background", FIELD)
    win.option_add("*TCombobox*Listbox.foreground", FG)
    win.option_add("*TCombobox*Listbox.selectBackground", ACCENT)
    win.option_add("*TCombobox*Listbox.selectForeground", SEL_FG)
    win.option_add("*TCombobox*Listbox.font", FONT)
    win.option_add("*TCombobox*Listbox.relief", "flat")

    # Replace clam's tiny indicators with image elements; keep references so Tk doesn't drop them
    win._icons = {k: tk.PhotoImage(master=win, data=v) for k, v in ICONS.items()}
    i = win._icons
    for w, p in (("Checkbutton", "cb"), ("Radiobutton", "rb")):
        s.element_create(f"Modern.{w}.indicator", "image", i[f"{p}_off"],
                         ("disabled", "selected", i[f"{p}_dis_on"]), ("disabled", i[f"{p}_dis"]),
                         ("selected", i[f"{p}_on"]), ("active", i[f"{p}_hover"]),
                         width=28, sticky="w")  # extra width = gap before the label
        s.layout("T" + w, [(f"{w}.padding", {"sticky": "nswe", "children": [
            (f"Modern.{w}.indicator", {"side": "left", "sticky": ""}),
            (f"{w}.focus", {"side": "left", "sticky": "w", "children": [
                (f"{w}.label", {"sticky": "nswe"})]})]})])
        s.configure("T" + w, background=BG, foreground=FG, padding=(0, 3))
        s.map("T" + w, background=[("active", BG)])
    s.element_create("Switch.indicator", "image", i["sw_off"],
                     ("selected", "active", i["sw_on_hover"]), ("selected", i["sw_on"]),
                     ("active", i["sw_off_hover"]), width=50, sticky="w")
    s.layout("Switch.TCheckbutton", [("Checkbutton.padding", {"sticky": "nswe", "children": [
        ("Switch.indicator", {"side": "left", "sticky": ""}),
        ("Checkbutton.focus", {"side": "left", "sticky": "w", "children": [
            ("Checkbutton.label", {"sticky": "nswe"})]})]})])

    s.configure("TNotebook", background=BG, bordercolor=BORDER, lightcolor=BG, darkcolor=BG,
                tabmargins=(0, 0, 0, 0))
    s.configure("TNotebook.Tab", background=BG, foreground=MUTED, padding=(16, 7),
                bordercolor=BG, lightcolor=BG, darkcolor=BG, font=FONT)
    s.map("TNotebook.Tab",
          background=[("selected", SURFACE), ("active", SURFACE)],
          foreground=[("selected", FG), ("active", FG)],
          lightcolor=[("selected", ACCENT)], bordercolor=[("selected", BORDER)])
    s.configure("Tab.Switch.TCheckbutton", background=SURFACE)  # the switch on a tab / settings surface
    s.map("Tab.Switch.TCheckbutton", background=[("active", SURFACE)])
    s.configure("Tab.TFrame", background=SURFACE)
    for w in ("TLabel", "Muted.TLabel", "TCheckbutton", "TRadiobutton", "TLabelframe", "TFrame"):
        # widgets inside a tab sit on the slightly lighter tab surface
        s.configure("Tab." + w, background=SURFACE)
    s.configure("Tab.TLabelframe.Label", background=SURFACE, foreground=MUTED, font=FONT)
    s.configure("Tab.TLabelframe", bordercolor=SURFACE, lightcolor=SURFACE, darkcolor=SURFACE,
                relief="flat", borderwidth=0)
    s.configure("Tab.Muted.TLabel", foreground=MUTED)
    for w in ("Tab.TCheckbutton", "Tab.TRadiobutton"):
        s.map(w, background=[("active", SURFACE)])

    s.configure("Horizontal.TProgressbar", troughcolor=RULE, background=ACCENT, bordercolor=SURFACE,
                lightcolor=ACCENT, darkcolor=ACCENT, thickness=6)
    s.configure("Vertical.TScrollbar", background=SURFACE, troughcolor=FIELD, bordercolor=FIELD,
                lightcolor=SURFACE, darkcolor=SURFACE, arrowcolor=MUTED, gripcount=0)
    s.map("Vertical.TScrollbar", background=[("active", HOVER)])


def cmd_text(cmd):
    """An argument list as one copy-pasteable command line for this platform's shell."""
    return subprocess.list2cmdline(cmd) if WINDOWS else shlex.join(cmd)


def mask_secrets(cmd):
    """Copy of an argument list with passwords replaced, for display and logging."""
    out = list(cmd)
    for i in range(len(out) - 1):
        if out[i] in SECRET_FLAGS:
            out[i + 1] = "********"
    return out


def style_text(widget, **kw):
    opts = dict(background=FIELD, foreground=FG, insertbackground=FG, selectbackground=ACCENT,
                selectforeground=SEL_FG, relief="flat", borderwidth=0, highlightthickness=1,
                highlightbackground=FIELD_EDGE, highlightcolor=ACCENT, padx=8, pady=6)
    widget.configure(**{**opts, **kw})


def dark_title_bar(win):
    """Ask Windows 10 (20H1+) / 11 to draw a dark title bar for this window."""
    if not WINDOWS:
        return
    try:
        import ctypes
        win.update_idletasks()
        hwnd = ctypes.windll.user32.GetParent(win.winfo_id())
        on = ctypes.c_int(1)
        for attr in (20, 19):  # DWMWA_USE_IMMERSIVE_DARK_MODE (new id, then pre-20H1 id)
            if ctypes.windll.dwmapi.DwmSetWindowAttribute(hwnd, attr, ctypes.byref(on), ctypes.sizeof(on)) == 0:
                break
        win.withdraw()  # force the frame to repaint with the new colour
        win.deiconify()
    except Exception:
        pass


class App(tk.Tk):
    def __init__(self):
        super().__init__()
        self.title(APP_NAME)
        scale = max(1.0, self.winfo_fpixels("1i") / 96)  # display scaling, e.g. 1.25
        w = min(int(940 * scale), self.winfo_screenwidth() - 40)
        h = min(int(860 * scale), self.winfo_screenheight() - 80)
        self.geometry(f"{w}x{h}+{(self.winfo_screenwidth() - w) // 2}+{max(0, (self.winfo_screenheight() - h) // 2 - 20)}")
        self.minsize(int(760 * scale), int(600 * scale))

        try:
            if WINDOWS:
                self.iconbitmap(default=os.path.join(BUNDLE_DIR, "icon.ico"))
            else:
                self._icon = tk.PhotoImage(master=self, file=os.path.join(APP_DIR, "icon.png"))
                self.iconphoto(True, self._icon)
        except tk.TclError:
            pass
        seed_bundled_ytdlp()

        self.scale = scale
        self.v = {}
        self.tabs = {}
        self._flag_widgets = []
        self.comp_vars = {}
        self.comp_status = {}
        self.proc = None
        self.busy = False
        self.cancelled = False
        self.q = queue.Queue()

        saved = self._load_settings()
        for key, default in DEFAULTS.items():
            value = saved.get(key, default)
            if isinstance(default, bool):
                self.v[key] = tk.BooleanVar(value=bool(value))
            else:
                self.v[key] = tk.StringVar(value=str(value))
        self.v["log_open"].set(False)  # the log opens by itself when a job starts

        apply_dark_theme(self)
        self._bind_editing_keys()
        self._build_ui()
        dark_title_bar(self)
        for var in self.v.values():
            var.trace_add("write", lambda *_: self._on_change())
        self._apply_mode()
        self._on_change()
        self._refresh_components()
        self._check_tools()

        self._restore_queue()
        self.protocol("WM_DELETE_WINDOW", self._on_close)
        self.after(100, self._poll)
        if not self.v["auto_update_asked"].get():
            self.after(500, self._ask_auto_update)
        else:
            self.after(1500, self._maybe_auto_update)

    # ------------------------------------------------------------ keyboard
    def _bind_editing_keys(self):
        """Windows-style editing keys on every platform.

        Tk on X11 binds Ctrl+A to "start of line" and doesn't replace the selection when
        pasting, so Ctrl+A, and paste-over-selection, need explicit bindings.
        """
        def select_all(e):
            w = e.widget
            if isinstance(w, tk.Text):
                w.tag_add("sel", "1.0", "end-1c")
                w.mark_set("insert", "end-1c")
            else:
                w.selection_range(0, "end")
                w.icursor("end")
            return "break"

        def paste(e):
            w = e.widget
            try:
                text = w.clipboard_get()
            except tk.TclError:
                return "break"
            if str(w.cget("state")) == "disabled":
                return "break"
            try:
                if isinstance(w, tk.Text):
                    if w.tag_ranges("sel"):
                        w.delete("sel.first", "sel.last")
                    w.insert("insert", text)
                else:
                    if w.selection_present():
                        w.delete("sel.first", "sel.last")
                    w.insert("insert", text)
            except tk.TclError:
                pass
            w.event_generate("<<TkPasted>>")
            return "break"

        for cls in ("Entry", "TEntry", "TCombobox", "Text"):
            for seq in ("<Control-a>", "<Control-A>"):
                self.bind_class(cls, seq, select_all)
            for seq in ("<Control-v>", "<Control-V>", "<<Paste>>"):
                self.bind_class(cls, seq, paste)
        self.bind_class("Text", "<Control-y>", lambda e: e.widget.event_generate("<<Redo>>"))

    # ------------------------------------------------------------------ UI
    def _build_ui(self):
        header = ttk.Frame(self, padding=(16, 12, 16, 0))
        header.pack(fill="x")
        ttk.Label(header, text="YT-DLP GUI", style="Word.TLabel").pack(side="left")
        # block cursor: always blinks green, faster while downloads run
        self.cursor = tk.Frame(header, width=max(8, int(10 * self.scale)), height=max(14, int(18 * self.scale)),
                               background=DIM)
        self.cursor.pack(side="left", padx=(3, 0), pady=(6, 0))
        self._cursor_on = True
        self._blink_cursor()
        ttk.Label(header, text="Paste links, pick options, download.", style="Muted.TLabel").pack(
            side="left", padx=(14, 0), pady=(6, 0))
        ttk.Checkbutton(header, text="Advanced mode", variable=self.v["advanced_mode"], style="Switch.TCheckbutton",
                        command=self._apply_mode).pack(side="right", pady=(4, 0))
        ttk.Button(header, text="Settings", style="Settings.TButton", command=self._open_settings).pack(
            side="right", padx=(0, 14), pady=(0, 0))
        self.adv_show = ttk.Button(header, text="Show", style="Accent.Link.TButton",
                                   command=lambda: (self.v["advanced_mode"].set(True), self._apply_mode()))
        self.adv_note = ttk.Label(header, style="Muted.TLabel")
        self.upd_btn = ttk.Button(header, style="Accent.Link.TButton", command=self._upd_clicked)

        self.notices = ttk.Frame(self)  # holds the banner and the first-start question; empty = zero height
        self.notices.pack(fill="x", padx=16)
        self.banner = tk.Frame(self.notices, background=SURFACE, highlightthickness=1, highlightbackground=LOG_WARN)
        self.banner_text = tk.Label(self.banner, background=SURFACE, foreground=FG, font=FONT, anchor="w",
                                    justify="left")
        self.banner_text.pack(side="left", padx=(14, 10), pady=10)
        ttk.Button(self.banner, text="Install now", style="Accent.TButton",
                   command=self._install_missing).pack(side="right", padx=(0, 12), pady=8)

        self.ask_strip = tk.Frame(self.notices, background=SURFACE, highlightthickness=1,
                                  highlightbackground=BORDER)
        ttk.Button(self.ask_strip, text="Not now", width=9,
                   command=lambda: self._answer_auto_update(False)).pack(side="right", padx=(0, 12), pady=8)
        ttk.Button(self.ask_strip, text="Turn on", width=9,
                   command=lambda: self._answer_auto_update(True)).pack(side="right", padx=(0, 6), pady=8)
        tk.Label(self.ask_strip, background=SURFACE, foreground=FG, font=FONT, anchor="w", justify="left",
                 text="Keep yt-dlp, ffmpeg and Deno up to date automatically?").pack(
                     side="left", padx=(14, 10), pady=10)

        self.clip_strip = tk.Frame(self.notices, background=SURFACE, highlightthickness=1,
                                   highlightbackground=BORDER)
        ttk.Button(self.clip_strip, text="Dismiss", width=9, command=self._hide_clip).pack(
            side="right", padx=(0, 12), pady=8)
        ttk.Button(self.clip_strip, text="Add link", width=9, command=self._add_clip).pack(
            side="right", padx=(0, 6), pady=8)
        self.clip_label = tk.Label(self.clip_strip, background=SURFACE, foreground=FG, font=FONT, anchor="w",
                                   justify="left")
        self.clip_label.pack(side="left", padx=(14, 10), pady=10)
        self._clip_seen = ""
        self._clip_links = []
        self.bind("<FocusIn>", lambda e: e.widget is self and self.after(200, self._check_clipboard))

        root = self.root_frame = ttk.Frame(self, padding=(16, 10, 16, 14))
        root.pack(fill="both", expand=True)
        root.columnconfigure(0, weight=1)

        # Links
        urlf = ttk.LabelFrame(root, text="Links", padding=8)
        urlf.grid(row=0, column=0, sticky="nsew")
        urlf.columnconfigure(0, weight=1)
        self.urls = tk.Text(urlf, height=3, wrap="none", undo=True)
        style_text(self.urls, font=MONO)
        self.urls.grid(row=0, column=0, sticky="nsew")
        self.urls.bind("<KeyRelease>", lambda e: self._on_change())
        self.urls.bind("<<Paste>>", lambda e: self.after(10, self._on_change))
        self.url_hint = tk.Label(self.urls, text="Paste one or more links, one per line…",
                                 background=FIELD, foreground=MUTED, font=FONT, cursor="xterm")
        self.url_hint.bind("<Button-1>", lambda e: self.urls.focus_set())
        ub = ttk.Frame(urlf)
        ub.grid(row=0, column=1, sticky="n", padx=(6, 0))
        ttk.Button(ub, text="Clear", command=self._clear_urls).pack(fill="x")

        # Option tabs: fixed-height, scrollable panes so the log keeps its room
        self.tab_height = int(285 * self.scale)
        self._scrollers = []
        nb = self.nb = ttk.Notebook(root)
        nb.grid(row=2, column=0, sticky="nsew", pady=(10, 0))
        self._tab_general(nb)
        self._tab_format(nb)
        self._tab_subtitles(nb)
        self._tab_post(nb)
        self._tab_playlist(nb)
        self._tab_network(nb)
        self._tab_auth(nb)
        self._tab_advanced(nb)
        self.bind_all("<MouseWheel>", self._on_wheel)  # Windows, macOS
        self.bind_all("<Button-4>", self._on_wheel)  # X11 / Wayland
        self.bind_all("<Button-5>", self._on_wheel)
        self._build_settings()
        self._setup_dnd()
        self.bind_all("<Control-Return>", lambda e: self._download())
        self.bind_all("<Control-l>", lambda e: self.urls.focus_set())
        self.bind_all("<Control-comma>", lambda e: self._open_settings())

        # Command preview
        cmdf = self.cmd_frame = ttk.LabelFrame(root, text="Command preview", padding=8)
        cmdf.grid(row=3, column=0, sticky="ew", pady=(10, 0))
        cmdf.columnconfigure(0, weight=1)
        self.cmd_preview = tk.Text(cmdf, height=3, wrap="word")
        style_text(self.cmd_preview, font=MONO, foreground=WHITE)
        self.cmd_preview.grid(row=0, column=0, sticky="ew")
        self.cmd_preview.configure(state="disabled")
        ttk.Button(cmdf, text="Copy", command=self._copy_cmd).grid(row=0, column=1, sticky="n", padx=(6, 0))

        # Action buttons
        acts = ttk.Frame(root)
        acts.grid(row=1, column=0, sticky="ew", pady=(10, 0))
        bar = ttk.Frame(acts)
        bar.pack(fill="x")
        self._build_queue(acts)
        self.btn_download = ttk.Button(bar, text="Download", style="Accent.TButton", command=self._download)
        self.btn_download.pack(side="left")
        self.btn_stop = ttk.Button(bar, text="Stop all", command=self._stop, state="disabled")
        self.btn_stop.pack(side="left", padx=(6, 0))
        self.btn_formats = ttk.Button(bar, text="List formats", command=self._list_formats)
        self.btn_formats.pack(side="left", padx=(6, 0))
        ttk.Button(bar, text="Open folder", command=self._open_folder).pack(side="left", padx=(6, 0))

        # Status + progress (the bar appears once something runs)
        pf = ttk.Frame(root)
        pf.grid(row=4, column=0, sticky="ew", pady=(10, 0))
        pf.columnconfigure(0, weight=1)
        self.status = tk.StringVar(value="Ready")
        ttk.Label(pf, textvariable=self.status, anchor="w", style="Muted.TLabel").grid(row=0, column=0, sticky="ew")
        self.progress = ttk.Progressbar(pf, maximum=100)
        self.progress.grid(row=1, column=0, sticky="ew", pady=(6, 0))
        self.progress.grid_remove()

        # Log: collapsible, expandable to the full window, opens by itself when a job starts
        logf = ttk.Frame(root)
        logf.grid(row=5, column=0, sticky="nsew", pady=(8, 0))
        logf.columnconfigure(0, weight=1)
        logf.rowconfigure(1, weight=1)
        self.log_toggle = ttk.Button(logf, style="Header.Link.TButton", command=self._toggle_log)
        self.log_toggle.grid(row=0, column=0, sticky="w")
        self.log_expand = ttk.Button(logf, text="Expand", style="Link.TButton", command=self._toggle_log_expand)
        self.log_expand.grid(row=0, column=1, sticky="e")
        self.log_clear = ttk.Button(logf, text="Clear", style="Link.TButton", command=self._clear_log)
        self.log_clear.grid(row=0, column=2, sticky="e")
        self.log_body = ttk.Frame(logf)
        self.log_body.grid(row=1, column=0, columnspan=3, sticky="nsew", pady=(4, 0))
        self.log_body.columnconfigure(0, weight=1)
        self.log_body.rowconfigure(0, weight=1)
        self.log = tk.Text(self.log_body, height=5, wrap="word", state="disabled")
        style_text(self.log, font=MONO)
        self.log.grid(row=0, column=0, sticky="nsew")
        sb = ttk.Scrollbar(self.log_body, orient="vertical", command=self.log.yview)
        sb.grid(row=0, column=1, sticky="ns")
        self.log.configure(yscrollcommand=sb.set)
        self.log.tag_configure("err", foreground=LOG_ERR)
        self.log.tag_configure("info", foreground=LOG_INFO)
        self.log.tag_configure("ok", foreground=LOG_OK)
        self._log_expanded = False
        self._live_line = False
        self._show_log(self.v["log_open"].get())

    def _blink_cursor(self):
        """Green block cursor: it always blinks, and blinks faster while work is running."""
        active = bool(getattr(self, "running", None) or getattr(self, "busy", False))
        self._cursor_on = not self._cursor_on
        try:
            self.cursor.configure(background=GREEN if self._cursor_on else GREEN_DIM)
        except tk.TclError:
            return
        self.after(380 if active else 650, self._blink_cursor)

    def _show_log(self, open_):
        self.v["log_open"].set(open_)
        self.log_toggle.configure(text=("▾  Log" if open_ else "▸  Log"))
        if open_:
            self.log_body.grid()
            self.log_expand.grid()
            self.log_clear.grid()
        else:
            if self._log_expanded:
                self._toggle_log_expand()
            self.log_body.grid_remove()
            self.log_expand.grid_remove()
            self.log_clear.grid_remove()
        # whichever of tabs / log is open takes the spare height
        self.root_frame.rowconfigure(2, weight=0 if open_ else 1)
        self.root_frame.rowconfigure(5, weight=1 if open_ else 0)

    def _toggle_log(self):
        self._show_log(not self.v["log_open"].get())

    def _toggle_log_expand(self):
        self._log_expanded = not self._log_expanded
        if self._log_expanded:
            self.nb.grid_remove()
            self.cmd_frame.grid_remove()
        else:
            self.nb.grid()
            self._apply_mode()  # restores the command preview if advanced
        self.log_expand.configure(text="Shrink" if self._log_expanded else "Expand")
        self.log.see("end")

    def _tab(self, nb, title):
        outer = ttk.Frame(nb, style="Tab.TFrame")
        outer.columnconfigure(0, weight=1)
        outer.rowconfigure(0, weight=1)
        canvas = tk.Canvas(outer, background=SURFACE, highlightthickness=0, borderwidth=0,
                           height=self.tab_height, yscrollincrement=int(20 * self.scale))
        canvas.grid(row=0, column=0, sticky="nsew")
        sb = ttk.Scrollbar(outer, orient="vertical", command=canvas.yview)
        canvas.configure(yscrollcommand=sb.set)
        f = ttk.Frame(canvas, padding=14, style="Tab.TFrame")
        f.columnconfigure(1, weight=1)
        item = canvas.create_window(0, 0, window=f, anchor="nw")

        def sync(_=None):
            canvas.itemconfigure(item, width=canvas.winfo_width())
            canvas.configure(scrollregion=(0, 0, 0, f.winfo_reqheight()))
            if f.winfo_reqheight() > canvas.winfo_height() + 1:
                sb.grid(row=0, column=1, sticky="ns")
            else:
                sb.grid_remove()
                canvas.yview_moveto(0)
        f.bind("<Configure>", sync)
        canvas.bind("<Configure>", sync)
        self._scrollers.append(canvas)
        nb.add(outer, text=title)
        self.tabs[title] = outer
        return f

    def _on_wheel(self, e):
        w = self.winfo_containing(e.x_root, e.y_root)
        while w is not None and not isinstance(w, tk.Text):  # text boxes scroll themselves
            if w in self._scrollers:
                if w.yview() != (0.0, 1.0):
                    if e.num in (4, 5):  # X11 wheel buttons
                        step = -1 if e.num == 4 else 1
                    else:
                        step = int(-e.delta / 120)
                    w.yview_scroll(step, "units")
                return
            w = w.master

    def _flagged(self, widget, text):
        """Remember widgets whose text ends in a yt-dlp flag, so simple mode can hide the flag."""
        if FLAG_RE.search(text):
            self._flag_widgets.append((widget, text))
        return widget

    def _entry(self, parent, label, key, row, browse=None, width=None, hint=None, show=None):
        self._flagged(ttk.Label(parent, text=label, style="Tab.TLabel"), label).grid(
            row=row, column=0, sticky="w", pady=3, padx=(0, 8))
        extra = {"show": show} if show else {}
        if hint:  # short entry with its hint alongside, saving a row
            holder = ttk.Frame(parent, style="Tab.TFrame")
            holder.grid(row=row, column=1, columnspan=2, sticky="ew", pady=3)
            e = ttk.Entry(holder, textvariable=self.v[key], width=width or 30, **extra)
            e.pack(side="left")
            ttk.Label(holder, text=hint, style="Tab.Muted.TLabel").pack(side="left", padx=(10, 0))
            return e
        e = ttk.Entry(parent, textvariable=self.v[key], width=width or 50, **extra)
        e.grid(row=row, column=1, sticky="ew" if not width else "w", pady=3)
        if browse:
            ttk.Button(parent, text="Browse…", command=browse).grid(row=row, column=2, padx=(6, 0))
        return e

    def _combo(self, parent, label, key, values, row, readonly=True, width=22, hint=None):
        self._flagged(ttk.Label(parent, text=label, style="Tab.TLabel"), label).grid(
            row=row, column=0, sticky="w", pady=3, padx=(0, 8))
        holder = parent
        if hint:
            holder = ttk.Frame(parent, style="Tab.TFrame")
            holder.grid(row=row, column=1, columnspan=2, sticky="ew", pady=3)
        c = ttk.Combobox(holder, textvariable=self.v[key], values=values, width=width,
                         state="readonly" if readonly else "normal")
        if hint:
            c.pack(side="left")
            ttk.Label(holder, text=hint, style="Tab.Muted.TLabel").pack(side="left", padx=(10, 0))
        else:
            c.grid(row=row, column=1, sticky="w" if width else "ew", pady=3)
        return c

    def _check(self, parent, text, key, row, col=0, span=3):
        c = ttk.Checkbutton(parent, text=text, variable=self.v[key], style="Tab.TCheckbutton")
        c.grid(row=row, column=col, columnspan=span, sticky="w", pady=2)
        return self._flagged(c, text)

    def _hint(self, parent, text, row):
        ttk.Label(parent, text=text, style="Tab.Muted.TLabel").grid(
            row=row, column=1, columnspan=2, sticky="w", pady=(0, 4))

    def _tab_general(self, nb):
        f = self._tab(nb, "General")
        self._entry(f, "Output folder", "output_dir", 0, browse=self._browse_output)
        self._combo(f, "Filename template", "template", TEMPLATES, 1, readonly=False, width=None)
        self._hint(f, "Uses yt-dlp output template fields, e.g. %(title)s, %(id)s, %(ext)s", 2)
        self._check(f, "Restrict filenames to ASCII, no spaces (--restrict-filenames)", "restrict_filenames", 3)
        self._check(f, "Do not overwrite existing files (--no-overwrites)", "no_overwrites", 4)
        self._check(f, "Use download time as file date, not upload date (--no-mtime)", "no_mtime", 5)

    def _tab_format(self, nb):
        f = self._tab(nb, "Format")
        mf = ttk.Frame(f, style="Tab.TFrame")
        mf.grid(row=0, column=0, columnspan=3, sticky="w", pady=(0, 6))
        for text, val in (("Video + audio", "video"), ("Audio only", "audio"), ("Custom format string", "custom")):
            ttk.Radiobutton(mf, style="Tab.TRadiobutton", text=text, value=val, variable=self.v["mode"]).pack(side="left", padx=(0, 14))

        cols = ttk.Frame(f, style="Tab.TFrame")
        cols.grid(row=1, column=0, columnspan=3, sticky="ew")
        cols.columnconfigure((0, 1), weight=1, uniform="fmt")

        vf = ttk.LabelFrame(cols, text="Video", padding=8, style="Tab.TLabelframe")
        vf.grid(row=0, column=0, sticky="nsew", padx=(0, 5))
        vf.columnconfigure(1, weight=1)
        self.video_widgets = [
            self._combo(vf, "Max resolution", "max_height", RESOLUTIONS, 0, width=12),
            self._combo(vf, "Container", "container", CONTAINERS, 1, width=12),
            self._check(vf, "Prefer H.264 / AAC (most compatible)", "prefer_compat", 2),
        ]

        af = self._flagged(ttk.LabelFrame(cols, text="Audio only (-x)", padding=8, style="Tab.TLabelframe"),
                           "Audio only (-x)")
        af.grid(row=0, column=1, sticky="nsew", padx=(5, 0))
        af.columnconfigure(1, weight=1)
        self.audio_widgets = [
            self._combo(af, "Audio format", "audio_format", AUDIO_FORMATS, 0, width=14),
            self._combo(af, "Audio quality", "audio_quality", AUDIO_QUALITIES, 1, readonly=False, width=14),
        ]

        cf = self._flagged(ttk.LabelFrame(f, text="Custom (-f)", padding=8, style="Tab.TLabelframe"),
                           "Custom (-f)")
        cf.grid(row=3, column=0, columnspan=3, sticky="ew", pady=(10, 0))
        cf.columnconfigure(1, weight=1)
        self.custom_widgets = [self._entry(cf, "Format string", "custom_format", 0)]
        ttk.Label(cf, text="Tip: use \"List formats\" to see format IDs, e.g. 137+140",
                  style="Tab.Muted.TLabel").grid(row=1, column=1, sticky="w")

    def _tab_subtitles(self, nb):
        f = self._tab(nb, "Subtitles")
        self._check(f, "Download subtitles (--write-subs)", "write_subs", 0)
        self._check(f, "Download auto-generated subtitles (--write-auto-subs)", "auto_subs", 1)
        self._check(f, "Embed subtitles into video (--embed-subs)", "embed_subs", 2)
        self._entry(f, "Languages", "sub_langs", 3, width=20,
                    hint="Comma-separated, regex allowed: en.*,de  or  all,-live_chat")
        self._combo(f, "Convert to", "sub_format", SUB_FORMATS, 5)

    def _tab_post(self, nb):
        f = self._tab(nb, "Post-processing")
        f.columnconfigure((0, 1), weight=1, uniform="post")
        self._check(f, "Embed metadata (--embed-metadata)", "embed_metadata", 0, span=1)
        self._check(f, "Embed thumbnail as cover art (--embed-thumbnail)", "embed_thumbnail", 1, span=1)
        self._check(f, "Embed chapters (--embed-chapters)", "embed_chapters", 2, span=1)
        self._check(f, "Save thumbnail image (--write-thumbnail)", "write_thumbnail", 0, col=1, span=1)
        self._check(f, "Save description file (--write-description)", "write_description", 1, col=1, span=1)
        self._check(f, "Save metadata .info.json (--write-info-json)", "write_info_json", 2, col=1, span=1)

        sf = ttk.LabelFrame(f, text="SponsorBlock (YouTube)", padding=8, style="Tab.TLabelframe")
        sf.grid(row=6, column=0, columnspan=2, sticky="ew", pady=(10, 0))
        sf.columnconfigure(1, weight=1)
        self._combo(sf, "Mode", "sb_mode", SB_MODES, 0)
        cats = ttk.Frame(sf, style="Tab.TFrame")
        cats.grid(row=1, column=0, columnspan=3, sticky="w", pady=(4, 0))
        for i, c in enumerate(SB_CATEGORIES):
            ttk.Checkbutton(cats, style="Tab.TCheckbutton", text=c, variable=self.v[f"sb_{c}"]).grid(
                row=i // 4, column=i % 4, sticky="w", padx=(0, 16))

    def _tab_playlist(self, nb):
        f = self._tab(nb, "Playlist & clips")
        self._combo(f, "When URL is in a playlist", "playlist_mode", PLAYLIST_MODES, 0)
        self._entry(f, "Items to download (-I)", "playlist_items", 1, width=20,
                    hint="e.g. 1-5,8,10:  or  -3:: (last three). Blank = all.")
        self._check(f, "Skip videos already downloaded, using an archive file (--download-archive)",
                    "use_archive", 2)
        self._entry(f, "Archive file", "archive_file", 3, browse=self._browse_archive)
        self._entry(f, "Download only section", "sections", 4, width=20,
                    hint="e.g. *1:00-2:30 (needs ffmpeg). Blank = full video.")
        self._check(f, "Split into separate files by chapter (--split-chapters)", "split_chapters", 5)

    def _tab_network(self, nb):
        f = self._tab(nb, "Network")
        self._entry(f, "Rate limit (-r)", "rate_limit", 0, width=14, hint="e.g. 2M or 500K. Blank = unlimited.")
        self._entry(f, "Retries (-R)", "retries", 2, width=14)
        self._entry(f, "Concurrent fragments (-N)", "fragments", 3, width=14)
        self._entry(f, "Sleep between downloads, sec", "sleep", 4, width=14)
        self._entry(f, "Proxy (--proxy)", "proxy", 5)
        self._hint(f, "e.g. socks5://127.0.0.1:1080 or http://user:pass@host:port", 6)

    def _tab_auth(self, nb):
        f = self._tab(nb, "Authentication")
        browser = self._combo(
            f, "Cookies from browser", "cookies_browser", BROWSERS, 0, width=14,
            hint=("Not available in the Flatpak: the sandbox can't read your browser. Use a cookies file instead."
                  if FLATPAK else
                  "Easiest for age-restricted or members-only videos. Close the browser if it fails."))
        if FLATPAK:
            browser.configure(state="disabled")
        self._entry(f, "Cookies file (--cookies)", "cookies_file", 1, browse=self._browse_cookies)
        self._hint(f, "A Netscape-format cookies.txt exported from your browser.", 2)
        self._entry(f, "Username (-u)", "username", 3, width=30)
        self._entry(f, "Password (-p)", "password", 4, width=30, show="\u2022",
                    hint="Not saved between sessions.")
        self._entry(f, "2FA code (-2)", "twofactor", 5, width=12, show="\u2022")
        self._entry(f, "Video password", "video_password", 6, width=30, show="\u2022",
                    hint="For password-protected videos, e.g. Vimeo.")
        self._check(f, "Read logins from a .netrc file (--netrc)", "use_netrc", 7)

    def _tab_advanced(self, nb):
        f = self._tab(nb, "Advanced")
        self._entry(f, "Extra arguments", "extra_args", 0)
        self._hint(f, "Passed to yt-dlp as-is, e.g.  --limit-rate 1M --no-part", 1)
        ttk.Button(f, text="Reset all options\u2026", command=self._reset).grid(
            row=2, column=0, sticky="w", pady=(14, 0))

    def _build_settings(self):
        """Tools, updates and custom paths live in their own window (Ctrl+,), out of the download flow."""
        win = self.settings_win = tk.Toplevel(self, background=BG)
        win.withdraw()
        win.title(f"{APP_NAME} Settings")
        win.transient(self)
        win.protocol("WM_DELETE_WINDOW", win.withdraw)
        win.bind("<Escape>", lambda e: win.withdraw())
        win.geometry(f"{int(760 * self.scale)}x{int(640 * self.scale)}")
        win.minsize(int(640 * self.scale), int(380 * self.scale))
        nb = ttk.Notebook(win)
        nb.pack(fill="both", expand=True, padx=12, pady=12)
        old, self.tab_height = self.tab_height, int(520 * self.scale)
        self._tab_setup(nb)
        self.tab_height = old
        self.tabs.pop("Tools and updates", None)  # not part of the main window's tab strip
        self._settings_ready = False

    def _open_settings(self):
        win = self.settings_win
        if not self._settings_ready:
            self._settings_ready = True
            x = self.winfo_rootx() + (self.winfo_width() - win.winfo_reqwidth()) // 2
            y = self.winfo_rooty() + 60
            win.geometry(f"+{max(0, x)}+{max(0, y)}")
        win.deiconify()
        win.lift()
        dark_title_bar(win)
        win.focus_set()

    def _tab_setup(self, nb):
        f = self._tab(nb, "Tools and updates")
        f.columnconfigure(1, weight=0)
        f.columnconfigure(2, weight=1)
        loc = ttk.Frame(f, style="Tab.TFrame")
        loc.grid(row=0, column=0, columnspan=4, sticky="ew", pady=(0, 6))
        ttk.Button(loc, text="Open folder", command=lambda: open_path(TOOLS_DIR)).pack(side="right")
        ttk.Label(loc, text=f"Components are stored in  {TOOLS_DIR}", style="Tab.Muted.TLabel",
                  wraplength=int(self.winfo_fpixels("1i") * 6.5)).pack(side="left", fill="x", expand=True)

        for i, name in enumerate(COMPONENTS, start=1):
            self.comp_vars[name] = tk.BooleanVar(value=False)
            ttk.Checkbutton(f, text=name, variable=self.comp_vars[name], style="Tab.TCheckbutton").grid(
                row=i, column=0, sticky="w", pady=2, padx=(0, 14))
            self.comp_status[name] = ttk.Label(f, style="Tab.TLabel", width=12)
            self.comp_status[name].grid(row=i, column=1, sticky="w")
            ttk.Label(f, text=COMPONENTS[name]["desc"], style="Tab.Muted.TLabel").grid(
                row=i, column=2, columnspan=2, sticky="w")

        btns = ttk.Frame(f, style="Tab.TFrame")
        btns.grid(row=4, column=0, columnspan=4, sticky="w", pady=(8, 10))
        self.btn_get = ttk.Button(btns, text="Install checked items", command=self._download_components)
        self.btn_get.pack(side="left")
        ttk.Label(btns, text="Ticked items are fetched (or updated) from their official GitHub releases.",
                  style="Tab.Muted.TLabel").pack(side="left", padx=(12, 0))

        own = ttk.LabelFrame(f, text="Or use your own copies", padding=8, style="Tab.TLabelframe")
        upd = ttk.Frame(f, style="Tab.TFrame")
        upd.grid(row=5, column=0, columnspan=4, sticky="ew", pady=(0, 10))
        ttk.Checkbutton(upd, text="Keep yt-dlp, ffmpeg and Deno up to date", variable=self.v["auto_update"],
                        style="Tab.Switch.TCheckbutton").pack(side="left")
        ttk.Label(upd, text="Check", style="Tab.TLabel").pack(side="left", padx=(16, 6))
        ttk.Combobox(upd, textvariable=self.v["update_frequency"], values=list(UPDATE_FREQUENCIES), width=11,
                     state="readonly").pack(side="left")
        ttk.Button(upd, text="Check now", command=lambda: self._check_updates(True)).pack(side="left", padx=(12, 0))
        ttk.Label(upd, text=f"{APP_NAME} {APP_VERSION} by {APP_AUTHOR}  \u00b7  {system_label()}", style="Tab.Data.TLabel").pack(side="left", padx=(12, 0))

        dl = ttk.LabelFrame(f, text="Downloads", padding=8, style="Tab.TLabelframe")
        dl.grid(row=6, column=0, columnspan=4, sticky="ew", pady=(0, 10))
        ttk.Label(dl, text="Downloads at once", style="Tab.TLabel").grid(row=0, column=0, sticky="w", pady=2)
        ttk.Combobox(dl, textvariable=self.v["parallel"], values=["1", "2", "3"], width=4,
                     state="readonly").grid(row=0, column=1, sticky="w", padx=(12, 0), pady=2)
        for r, (text, key) in enumerate((
                ("Show titles and thumbnails while links wait", "thumbnails"),
                ("Notify me when downloads finish", "notify"),
                ("Offer links from the clipboard", "watch_clipboard")), start=1):
            ttk.Checkbutton(dl, text=text, variable=self.v[key], style="Tab.TCheckbutton").grid(
                row=r, column=0, columnspan=3, sticky="w", pady=2)

        own.grid(row=7, column=0, columnspan=4, sticky="ew")
        own.columnconfigure(1, weight=1)
        self._entry(own, "yt-dlp" + EXE, "ytdlp_path", 0, browse=self._browse_ytdlp)
        self._entry(own, "ffmpeg folder", "ffmpeg_path", 1, browse=self._browse_ffmpeg)
        ttk.Label(own, text="Leave blank to use the components above (or anything on PATH).",
                  style="Tab.Muted.TLabel").grid(row=2, column=1, sticky="w")

    def _apply_mode(self):
        advanced = self.v["advanced_mode"].get()
        for title, frame in self.tabs.items():
            if advanced or title in SIMPLE_TABS:
                self.nb.add(frame)  # re-adding a hidden tab restores it in place
            else:
                self.nb.hide(frame)
        if advanced and not self._log_expanded:
            self.cmd_frame.grid()
        else:
            self.cmd_frame.grid_remove()
        if advanced:
            self.btn_formats.pack(side="left", padx=(6, 0), after=self.btn_stop)
        else:
            self.btn_formats.pack_forget()
        for widget, text in self._flag_widgets:  # flags are jargon outside advanced mode
            widget.configure(text=text if advanced else FLAG_RE.sub("", text))
        self._update_adv_note()

    def _update_adv_note(self):
        changed = sum(str(self.v[k].get()) != str(DEFAULTS[k]) for k in ADVANCED_KEYS)
        self.adv_note.pack_forget()
        self.adv_show.pack_forget()
        if changed and not self.v["advanced_mode"].get():
            self.adv_show.pack(side="right", padx=(0, 16), pady=(4, 0))
            self.adv_note.configure(text=f"{changed} advanced setting{'s' if changed > 1 else ''} active \u00b7")
            self.adv_note.pack(side="right", pady=(4, 0))

    def _refresh_components(self):
        found = {"yt-dlp": self._resolve_ytdlp(), "ffmpeg": self._ffmpeg_found(), "Deno": find_tool("deno")}
        for name, label in self.comp_status.items():
            ok = bool(found[name])
            label.configure(text="Installed" if ok else "Missing", foreground=LOG_OK if ok else LOG_WARN)
            self.comp_vars[name].set(not ok)  # pre-tick whatever is missing
        if hasattr(self, "banner_text"):
            self._update_banner(found)
        return found

    # ------------------------------------------------------------ helpers
    def _get_urls(self):
        return [u.strip() for u in self.urls.get("1.0", "end").splitlines() if u.strip()]

    def _val(self, key):
        v = self.v[key].get()
        return v.strip() if isinstance(v, str) else v

    def _resolve_ytdlp(self):
        p = self._val("ytdlp_path")
        if p:
            return [p]
        found = find_tool("yt-dlp")
        if found:
            return [found]
        if not FROZEN:  # running from source: fall back to an installed Python module
            importlib.invalidate_caches()
            if importlib.util.find_spec("yt_dlp"):
                return [sys.executable, "-m", "yt_dlp"]
        return None

    def _ffmpeg_found(self):
        own = self._val("ffmpeg_path")
        if own:
            return own if os.path.exists(own) else None
        return find_tool("ffmpeg")

    def _common_args(self):
        """Options that also apply to listing formats (auth, network, tools)."""
        a = []
        if self._val("ffmpeg_path"):
            a += ["--ffmpeg-location", self._val("ffmpeg_path")]
        if self._val("proxy"):
            a += ["--proxy", self._val("proxy")]
        if self._val("cookies_browser") not in ("", "None") and not FLATPAK:
            a += ["--cookies-from-browser", self._val("cookies_browser")]
        if self._val("cookies_file"):
            a += ["--cookies", self._val("cookies_file")]
        for key, flag in (("username", "-u"), ("password", "-p"), ("twofactor", "-2"),
                          ("video_password", "--video-password")):
            if self._val(key):
                a += [flag, self._val(key)]
        if self._val("use_netrc"):
            a.append("--netrc")
        return a

    def _download_args(self):
        a = ["-P", self._val("output_dir") or ".", "-o", self._val("template") or TEMPLATES[0]]
        if self._val("restrict_filenames"):
            a.append("--restrict-filenames")
        if self._val("no_overwrites"):
            a.append("--no-overwrites")
        if self._val("no_mtime"):
            a.append("--no-mtime")

        mode = self._val("mode")
        if mode == "video":
            h = self._val("max_height")
            if h and h != "Best":
                a += ["-f", f"bv*[height<={h}]+ba/b[height<={h}]"]
            else:
                a += ["-f", "bv*+ba/b"]
            if self._val("prefer_compat"):
                a += ["-S", "vcodec:h264,res,acodec:m4a"]
            if self._val("container") not in ("", "Any"):
                a += ["--merge-output-format", self._val("container")]
        elif mode == "audio":
            a += ["-f", "ba/b", "-x", "--audio-format", self._val("audio_format")]
            q = first_token(self._val("audio_quality"))
            if q:
                a += ["--audio-quality", q]
        elif self._val("custom_format"):
            a += ["-f", self._val("custom_format")]

        if self._val("sections"):
            a += ["--download-sections", self._val("sections")]
        if self._val("split_chapters"):
            a.append("--split-chapters")

        if self._val("write_subs"):
            a.append("--write-subs")
        if self._val("auto_subs"):
            a.append("--write-auto-subs")
        if self._val("embed_subs"):
            a.append("--embed-subs")
        if (self._val("write_subs") or self._val("auto_subs") or self._val("embed_subs")) \
                and self._val("sub_langs"):
            a += ["--sub-langs", self._val("sub_langs")]
        if self._val("sub_format") in SUB_FORMATS[1:]:
            a += ["--convert-subs", self._val("sub_format")]

        for key, flag in (("embed_metadata", "--embed-metadata"),
                          ("embed_thumbnail", "--embed-thumbnail"),
                          ("embed_chapters", "--embed-chapters"),
                          ("write_thumbnail", "--write-thumbnail"),
                          ("write_description", "--write-description"),
                          ("write_info_json", "--write-info-json")):
            if self._val(key):
                a.append(flag)

        sb = self._val("sb_mode")
        cats = [c for c in SB_CATEGORIES if self._val(f"sb_{c}")]
        if sb != "Off" and cats:
            flag = "--sponsorblock-mark" if sb == "Mark as chapters" else "--sponsorblock-remove"
            a += [flag, ",".join(cats)]

        pm = self._val("playlist_mode")
        if pm == "Single video only":
            a.append("--no-playlist")
        elif pm == "Whole playlist":
            a.append("--yes-playlist")
        if self._val("playlist_items"):
            a += ["-I", self._val("playlist_items")]
        if self._val("use_archive") and self._val("archive_file"):
            a += ["--download-archive", self._val("archive_file")]

        if self._val("rate_limit"):
            a += ["-r", self._val("rate_limit")]
        if self._val("retries") and self._val("retries") != "10":
            a += ["-R", self._val("retries")]
        if self._val("fragments") and self._val("fragments") != "1":
            a += ["-N", self._val("fragments")]
        if self._val("sleep"):
            a += ["--sleep-interval", self._val("sleep")]

        a += self._common_args()
        a += self._extra_args()
        return a

    def _extra_args(self):
        raw = self._val("extra_args")
        if not raw:
            return []
        try:
            if not WINDOWS:
                return shlex.split(raw)
            # posix=False keeps Windows backslashes intact; strip the quotes it leaves behind
            return [t[1:-1] if len(t) > 1 and t[0] == t[-1] and t[0] in "\"'" else t
                    for t in shlex.split(raw, posix=False)]
        except ValueError:
            return raw.split()

    def _build_cmd(self, urls=None):
        exe = self._resolve_ytdlp() or ["yt-dlp"]
        return exe + self._download_args() + ["--"] + (self._get_urls() if urls is None else urls)

    def _on_change(self):
        mode = self.v["mode"].get()
        for group, active in ((self.video_widgets, mode == "video"),
                              (self.audio_widgets, mode == "audio"),
                              (self.custom_widgets, mode == "custom")):
            for w in group:
                if isinstance(w, ttk.Combobox):
                    on_state = "normal" if w is self.audio_widgets[1] else "readonly"
                    w.configure(state=on_state if active else "disabled")
                else:
                    w.configure(state="normal" if active else "disabled")
        urls = self._get_urls()
        if urls:
            self.url_hint.place_forget()
        else:
            self.url_hint.place(x=8, y=5)
        if not self.busy:
            self.btn_formats.configure(state="normal" if urls else "disabled")
        self._update_adv_note()
        cmd = cmd_text(mask_secrets(self._build_cmd()))
        self.cmd_preview.configure(state="normal")
        self.cmd_preview.delete("1.0", "end")
        self.cmd_preview.insert("1.0", cmd)
        self.cmd_preview.configure(state="disabled")

    def _log(self, text, tag=None, live=False):
        """Append a line. A live line (download progress) is overwritten by the next live line."""
        follow = self.log.yview()[1] >= 0.999  # only auto-scroll if the user is at the bottom
        self.log.configure(state="normal")
        if live and self._live_line:
            self.log.delete("end-1c linestart", "end-1c")
        elif self.log.index("end-1c") != "1.0":
            self.log.insert("end", "\n")
        self.log.insert("end", text, tag)
        self._live_line = live
        self.log.configure(state="disabled")
        if follow:
            self.log.see("end")

    def _check_tools(self):
        found = self._refresh_components()
        if found["yt-dlp"]:
            self._log(f"Using yt-dlp: {' '.join(found['yt-dlp'])}", "info")
        self._update_banner(found)

    def _update_banner(self, found):
        missing = [n for n, ok in found.items() if not ok]
        # While tools are missing, Install now is the primary action, not Download
        self.btn_download.configure(style="TButton" if "yt-dlp" in missing else "Accent.TButton")
        if not missing:
            self.banner.pack_forget()
            self._trim_notices()
            return
        needs = {"yt-dlp": "downloading", "ffmpeg": "merging and audio conversion", "Deno": "YouTube"}
        names = " and ".join(missing) if len(missing) < 3 else ", ".join(missing[:-1]) + " and " + missing[-1]
        self.banner_text.configure(
            text=f"{names} {'is' if len(missing) == 1 else 'are'} missing. "
                 f"Without {'it' if len(missing) == 1 else 'them'}, {' and '.join(needs[n] for n in missing)} "
                 f"won't work.")
        self.banner.pack(fill="x", pady=(10, 0))

    def _install_missing(self):
        self._refresh_components()  # ticks exactly what is missing
        self._download_components()

    # ------------------------------------------------------------ actions
    def _start(self, label, target, *args):
        if self.busy:
            return
        self.busy = True
        self.cancelled = False
        self.progress["value"] = 0
        self.progress.grid()
        self.status.set(label + "\u2026")
        if not self.v["log_open"].get():
            self._show_log(True)
        self._set_running(True)
        threading.Thread(target=target, args=args, daemon=True).start()

    def _run(self, cmd, label):
        if not self.busy:
            self._log("> " + cmd_text(mask_secrets(cmd)), "info")
        self._start(label, self._worker, cmd)

    @staticmethod
    def _tool_env():
        # Put our bin folders first so yt-dlp finds the installed ffmpeg and Deno
        return dict(os.environ, PYTHONIOENCODING="utf-8", PYTHONUTF8="1",
                    PATH=os.pathsep.join(tool_dirs() + [os.environ.get("PATH", "")]))

    def _worker(self, cmd):
        env = self._tool_env()
        try:
            self.proc = subprocess.Popen(
                cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                text=True, encoding="utf-8", errors="replace", env=env,
                creationflags=CREATE_NO_WINDOW, start_new_session=not WINDOWS)
        except OSError as e:
            self.q.put(("err", f"Could not start {cmd[0]}: {e}"))
            self.q.put(("done", -1))
            return
        for line in self.proc.stdout:
            self.q.put(("line", line.rstrip("\r\n")))
        self.q.put(("done", self.proc.wait()))

    def _components_worker(self, names):
        rc = 0
        for name in names:
            if self.cancelled:
                break
            try:
                self._fetch_component(name, COMPONENTS[name])
            except (OSError, ValueError, zipfile.BadZipFile, tarfile.TarError) as e:
                self.q.put(("err", f"{name}: download failed: {e}"))
                rc = 1
        self.q.put(("refresh", None))
        self.q.put(("done", rc))

    def _fetch_component(self, name, info, stamp=None):
        url = info["url"]
        self.q.put(("line", f"Downloading {name} from {url}"))
        tmp = os.path.join(TOOLS_DIR, f"{name}.download")
        try:
            with urllib.request.urlopen(url, timeout=30) as r, open(tmp, "wb") as fh:
                total = int(r.headers.get("Content-Length") or 0)
                done = 0
                while chunk := r.read(1 << 16):
                    if self.cancelled:
                        raise OSError("cancelled")
                    fh.write(chunk)
                    done += len(chunk)
                    if total:
                        self.q.put(("progress", (done * 100 / total,
                                                 f"{name}: {done / 1e6:.1f} of {total / 1e6:.1f} MB")))
            if url.endswith(".zip"):
                with zipfile.ZipFile(tmp) as z:
                    for member in z.namelist():
                        base = os.path.basename(member)
                        if base in info["files"]:
                            with z.open(member) as src:
                                self._install_file(src, base)
            elif url.endswith(".tar.xz"):
                with tarfile.open(tmp, "r:xz") as t:
                    for member in t:
                        base = os.path.basename(member.name)
                        if member.isfile() and base in info["files"]:
                            self._install_file(t.extractfile(member), base)
            else:
                dest = os.path.join(TOOLS_DIR, info["files"][0])
                os.replace(tmp, dest)
                self._make_executable(dest)
                self.q.put(("line", f"Installed {dest}"))
        finally:
            if os.path.exists(tmp):
                os.remove(tmp)
        try:  # remember which release this is, so later checks know whether it is current
            save_version(name, stamp or latest_stamp(name))
        except (OSError, ValueError, KeyError):
            pass

    def _update_worker(self, manual):
        """Refresh installed components and look for a newer app release."""
        updated = 0
        versions = load_versions()
        for name, info in COMPONENTS.items():
            if self.cancelled:
                break
            if not all(os.path.isfile(os.path.join(TOOLS_DIR, f)) for f in info["files"]):
                continue  # not installed by this app, so not ours to update
            try:
                latest = latest_stamp(name)
            except (OSError, ValueError, KeyError) as e:
                self.q.put(("err", f"{name}: could not check for updates: {e}"))
                continue
            have = versions.get(name)
            if have == latest:
                continue
            if have is None and name != "yt-dlp":
                save_version(name, latest)  # installed before versions were tracked: assume current
                continue
            if name == "ffmpeg" and have and not manual and age_days(have) < FFMPEG_MAX_AGE_DAYS:
                continue
            try:
                self._fetch_component(name, info, latest)
                updated += 1
            except (OSError, ValueError, zipfile.BadZipFile, tarfile.TarError) as e:
                self.q.put(("err", f"{name}: update failed: {e}"))
        try:
            tag = latest_app_tag()
            if version_tuple(tag) > version_tuple(APP_VERSION):
                self.q.put(("appupdate", tag))
                self.q.put(("line", f"{APP_NAME} {tag} is available (you have {APP_VERSION})."))
                if not manual and app_update_mode() and self.v["auto_update"].get():
                    try:  # automatic updates install the app too (a script is replaced; Windows stages it)
                        self._install_app_update(tag)
                        self.q.put(("appupdated", tag))
                    except (OSError, ValueError, KeyError, zipfile.BadZipFile) as e:
                        self.q.put(("line" if FLATPAK else "err", f"Could not update {APP_NAME}: {e}"))
            elif manual:
                self.q.put(("line", f"{APP_NAME} {APP_VERSION} is the latest version."))
        except (OSError, ValueError, KeyError) as e:
            self.q.put(("err", f"Could not check for a new {APP_NAME}: {e}"))
        self.q.put(("line", f"Updated {updated} component{'s' if updated != 1 else ''}."
                    if updated else "Components are up to date."))
        self.q.put(("refresh", None))
        self.q.put(("done", 0))

    def _check_updates(self, manual=False):
        if self.busy or self.running:
            if manual:
                self._dialog("Wait for the current job to finish, then check again.")
            return
        self.v["last_update_check"].set(str(time.time()))
        self._save_settings()
        self._start("Checking for updates", self._update_worker, manual)

    def _maybe_auto_update(self):
        if not self.v["auto_update"].get() or self.busy or self.running:
            return
        try:
            last = float(self.v["last_update_check"].get())
        except ValueError:
            last = 0.0
        if time.time() - last >= UPDATE_FREQUENCIES.get(self.v["update_frequency"].get(), UPDATE_FREQUENCIES[DEFAULT_FREQUENCY]):
            self._check_updates()

    def _ask_auto_update(self):
        """One-time question on first start, shown inline so it never blocks the window."""
        self.ask_strip.pack(fill="x", pady=(10, 0))

    def _answer_auto_update(self, on):
        self.ask_strip.pack_forget()
        self._trim_notices()
        self.v["auto_update_asked"].set(True)
        self.v["auto_update"].set(on)
        self._save_settings()
        if on:
            self.after(300, self._maybe_auto_update)

    def _show_app_update(self, tag):
        self.new_tag = tag
        can = app_update_mode()
        self.upd_btn.configure(text=f"Update to {tag}" if can else f"{APP_NAME} {tag} is available")
        self.upd_btn.pack(side="right", padx=(0, 16), pady=(4, 0))

    def _open_releases(self):
        webbrowser.open(f"https://github.com/{APP_REPO}/releases/latest")

    def _upd_clicked(self):
        """Update in place where we can; otherwise send the user to the release page."""
        tag = getattr(self, "new_tag", None)
        if getattr(self, "staged_update", None):
            if FLATPAK:
                self._show_flatpak_install()
            else:
                self._restart_into_update()
        elif tag and app_update_mode():
            self._start(f"Updating to {tag}", self._app_update_worker, tag)
        else:
            self._open_releases()

    def _app_update_worker(self, tag):
        try:
            self._install_app_update(tag)
            self.q.put(("appupdated", tag))
            self.q.put(("done", 0))
        except (OSError, ValueError, KeyError, zipfile.BadZipFile) as e:
            self.q.put(("err", f"Could not update {APP_NAME}: {e}"))
            self.q.put(("done", 1))

    def _get_bytes(self, url, limit=300 << 20):
        req = urllib.request.Request(url, headers={"User-Agent": "yt-dlp-gui"})
        with urllib.request.urlopen(req, timeout=60) as r:
            data = r.read(limit + 1)
        if len(data) > limit:
            raise ValueError("download is larger than expected")
        return data

    def _release_sums(self, assets):
        """The release's SHA256SUMS.txt as {file name: sha256}, after checking its signature.
        Returns None only when the release has no checksums and this build has no signing key."""
        if "SHA256SUMS.txt" not in assets:
            if RELEASE_PUBKEY:
                raise ValueError("this release has no signed checksums")
            return None
        raw = self._get_bytes(assets["SHA256SUMS.txt"], 1 << 20)
        if RELEASE_PUBKEY:
            if "SHA256SUMS.txt.sig" not in assets:
                raise ValueError("this release's checksums are not signed")
            sig = self._get_bytes(assets["SHA256SUMS.txt.sig"], 4096)
            if not verify_release_signature(raw, sig):
                raise ValueError("the release's signature is not valid; the update was not installed")
            self.q.put(("line", "Release signature verified."))
        sums = {}
        for ln in raw.decode("utf-8", "replace").splitlines():
            parts = ln.split()
            if len(parts) >= 2:
                sums[parts[-1].lstrip("*")] = parts[0].lower()
        return sums

    def _checked(self, sums, name, blob):
        import hashlib
        want = (sums or {}).get(name)
        if not want:
            raise ValueError(f"no checksum is listed for {name}")
        if hashlib.sha256(blob).hexdigest() != want:
            raise ValueError("the download does not match its checksum")
        return blob

    def _install_app_update(self, tag):
        """Fetch release `tag` and put it in place (a script) or stage it for the next restart (Windows)."""
        mode = app_update_mode()
        rel = github_json(f"repos/{APP_REPO}/releases/tags/{tag}")
        self.q.put(("line", f"Downloading yt-dlp GUI {tag}"))
        assets = {a["name"]: a["browser_download_url"] for a in rel.get("assets", [])}
        sums = self._release_sums(assets)
        if mode == "script":
            src = self._get_bytes(f"https://raw.githubusercontent.com/{APP_REPO}/{tag}/yt_dlp_gui.pyw", 5 << 20)
            if RELEASE_PUBKEY or (sums and "yt_dlp_gui.pyw" in sums):  # older releases did not list the script
                self._checked(sums, "yt_dlp_gui.pyw", src)
            text = src.decode("utf-8")
            compile(text, "yt_dlp_gui.pyw", "exec")  # refuse anything that is not valid Python
            if f'APP_VERSION = "{tag.lstrip("v")}"' not in text:
                raise ValueError("the downloaded file is not that version")
            path = os.path.abspath(sys.argv[0])
            shutil.copy2(path, path + ".bak")  # one step back if the new version misbehaves
            with open(path + ".new", "wb") as fh:
                fh.write(src)
            os.replace(path + ".new", path)
            self.q.put(("line", f"Replaced {path} (previous version kept as .bak)."))
            return
        if mode == "bundle":
            arch = "aarch64" if ARM else "x86_64"
            fname = next((n for n in assets if n.lower().endswith(".flatpak") and arch in n.lower()), None) or \
                next((n for n in assets if n.lower().endswith(".flatpak")), None)
            if not fname or sums is None:
                raise ValueError(f"this release has no Flatpak for {arch} with checksums")
            blob = self._checked(sums, fname, self._get_bytes(assets[fname]))
            stage = os.path.join(DATA_DIR, "yt-dlp-gui", "update")
            shutil.rmtree(stage, ignore_errors=True)
            os.makedirs(stage)
            self.staged_update = os.path.join(stage, fname)
            with open(self.staged_update, "wb") as fh:
                fh.write(blob)
            self.q.put(("line", f"Update {tag} is downloaded and verified: {self.staged_update}"))
            return
        zname = next((n for n in assets if n.lower().endswith(".zip") and "win" in n.lower()), None)
        if not zname or sums is None:
            raise ValueError("this release has no Windows build with checksums")
        blob = self._checked(sums, zname, self._get_bytes(assets[zname]))
        stage = os.path.join(DATA_DIR, "yt-dlp-gui", "update")
        shutil.rmtree(stage, ignore_errors=True)
        os.makedirs(stage)
        zpath = os.path.join(stage, zname)
        with open(zpath, "wb") as fh:
            fh.write(blob)
        out = os.path.join(stage, "new")
        with zipfile.ZipFile(zpath) as z:
            for m in z.namelist():  # never write outside the staging folder
                if os.path.isabs(m) or ".." in Path(m).parts:
                    raise ValueError("the download contains unsafe paths")
            z.extractall(out)
        os.remove(zpath)
        entries = os.listdir(out)
        root = os.path.join(out, entries[0]) if len(entries) == 1 and os.path.isdir(os.path.join(out, entries[0])) else out
        if not os.path.isfile(os.path.join(root, os.path.basename(sys.executable))):
            raise ValueError("the download does not contain the app")
        self.staged_update = root
        self.q.put(("line", f"Update {tag} is ready; it installs when the app restarts."))

    def _restart_into_update(self):
        """Windows: a small script waits for this process to exit, copies the new files over, and reopens the app."""
        root = self.staged_update
        exe = sys.executable
        bat = os.path.join(os.path.dirname(root.rstrip("\\/")), "apply-update.bat")
        with open(bat, "w") as fh:
            fh.write("@echo off\r\n"
                     f":wait\r\ntasklist /fi \"PID eq {os.getpid()}\" 2>nul | find \"{os.getpid()}\" >nul\r\n"
                     "if not errorlevel 1 (timeout /t 1 /nobreak >nul & goto wait)\r\n"
                     f"robocopy \"{root}\" \"{APP_DIR}\" /E /NFL /NDL /NJH /NJS /R:5 /W:1 >nul\r\n"
                     f"start \"\" \"{exe}\"\r\n"
                     f"rmdir /s /q \"{os.path.dirname(root.rstrip(chr(92) + '/'))}\"\r\n")
        self._on_close()
        try:
            gone = not self.winfo_exists()
        except tk.TclError:
            gone = True
        if gone:
            subprocess.Popen(["cmd", "/c", bat], creationflags=0x08000000 | 0x00000008, close_fds=True)

    def _show_flatpak_install(self):
        """A sandboxed app cannot install itself, so give the exact command and copy it for the user."""
        cmd = f"flatpak install --user --reinstall -y '{self.staged_update}'"
        self.clipboard_clear()
        self.clipboard_append(cmd)
        self._dialog("The update is downloaded and checked. Close the app, then run this in a terminal "
                     "(it is already copied to your clipboard):\n\n" + cmd)

    def _app_updated(self, tag):
        if app_update_mode() == "bundle":
            self.upd_btn.configure(text="How to install the update")
        elif app_update_mode() == "zip":
            self.upd_btn.configure(text="Restart to finish update")
        else:  # the new script is already on disk; it runs the next time the app opens
            self.new_tag = None
            self.upd_btn.pack_forget()
            self.status.set(f"Updated to {tag}. Reopen the app to use it.")
            self._log(f"yt-dlp GUI {tag} is installed. Reopen the app to use it.", "info")

    def _install_file(self, src, base):
        dest = os.path.join(TOOLS_DIR, base)
        with open(dest + ".new", "wb") as dst:
            shutil.copyfileobj(src, dst)
        self._make_executable(dest + ".new")
        os.replace(dest + ".new", dest)
        self.q.put(("line", f"Installed {dest}"))

    @staticmethod
    def _make_executable(path):
        if not WINDOWS:
            os.chmod(path, 0o755)

    def _poll(self):
        try:
            while True:
                kind, payload = self.q.get_nowait()
                if kind == "line":
                    self._handle_line(payload)
                elif kind == "progress":
                    value, text = payload
                    self.progress["value"] = value
                    self.status.set(text)
                elif kind == "refresh":
                    self._refresh_components()
                elif kind == "appupdate":
                    self._show_app_update(payload)
                elif kind == "appupdated":
                    self._app_updated(payload)
                elif kind == "iline":
                    self._handle_iline(*payload)
                elif kind == "idone":
                    self._item_done(*payload)
                elif kind == "meta":
                    self._apply_meta(*payload)
                elif kind == "thumb":
                    self._apply_thumb(*payload)
                elif kind == "err":
                    self._log(payload, "err")
                elif kind == "done":
                    self._finish(payload)
        except queue.Empty:
            pass
        self.after(100, self._poll)

    def _handle_line(self, line):
        """Output of a one-off job (listing formats, setup)."""
        if line.strip():
            self._log(line, "err" if line.startswith("ERROR") else None)

    def _finish(self, rc):
        self.proc = None
        self.busy = False
        self._refresh_controls()
        if self.cancelled:
            self.status.set("Stopped")
            self._log("Stopped by user.", "err")
        elif rc == 0:
            self.progress["value"] = 100
            self.status.set("Finished")
            self._log("Done.", "ok")
        else:
            self.status.set(f"Finished with errors (exit code {rc})")
            self._log(f"Process exited with code {rc}.", "err")
        self._on_change()
        self._pump_queue()  # links added while this job was running

    def _set_running(self, running):
        self._refresh_controls()

    def _refresh_controls(self):
        working = self.busy or bool(self.running)
        self.btn_formats.configure(state="disabled" if self.busy or not self._get_urls() else "normal")
        self.btn_get.configure(state="disabled" if working else "normal")
        self.btn_stop.configure(state="normal" if working else "disabled")

    def _require_ytdlp(self):
        exe = self._resolve_ytdlp()
        if not exe:
            self._dialog("yt-dlp was not found.\n\nUse Install now at the top of the window, or "
                         "choose your own yt-dlp" + EXE + " in Settings.")
            self._open_settings()
        return exe

    def _download(self):
        urls = self._get_urls()
        if not urls:
            self._need_link()
            return
        if not self._require_ytdlp():
            return
        out = self._val("output_dir")
        if out and not self._ensure_writable(out):
            return
        self._save_settings()
        waiting = {i["url"] for i in self.items if i["state"] in ("queued", "running")}
        fresh = [u for u in dict.fromkeys(urls) if u not in waiting]
        for url in fresh:
            self._fetch_meta(self._enqueue(url))
        if len(fresh) < len(urls):
            self.status.set("Already in the queue: " + str(len(urls) - len(fresh)) + " link"
                            + ("s" if len(urls) - len(fresh) != 1 else ""))
        self._clear_urls()
        self._pump_queue()

    def _ensure_writable(self, path):
        """True if downloads can go into this folder; otherwise say why and how to fix it."""
        try:
            os.makedirs(path, exist_ok=True)
            probe = os.path.join(path, ".yt-dlp-gui-write-test")
            open(probe, "w").close()
            os.remove(probe)
            return True
        except OSError as e:
            if FLATPAK:
                cmd = f"flatpak override --user --filesystem={shlex.quote(path)} {APP_ID}"
                pick = self._dialog(
                    f"The Flatpak sandbox doesn't allow writing to\n{path}\n\nIt can write to Downloads, "
                    "Videos and Music. Choose a folder inside one of those, or allow this folder by running "
                    f"this in a terminal and restarting the app:\n\n{cmd}",
                    ("Choose folder", "Copy command", "Cancel"), choice=True)
                if pick == 1:
                    self.clipboard_clear()
                    self.clipboard_append(cmd)
                    self.status.set("Copied the command. Run it in a terminal, then restart the app.")
            else:
                pick = self._dialog(f"Can't write to {path}\n({e.strerror or e}).\n\nChoose another folder.",
                                    ("Choose folder", "Cancel"), choice=True)
            if pick == 0:
                self._browse_output()
            return False

    def _list_formats(self):
        urls = self._get_urls()
        if not urls:
            self._need_link()
            return
        exe = self._require_ytdlp()
        if exe:
            self._run(exe + ["-F", "--no-playlist"] + self._common_args() + ["--", urls[0]],
                      "Listing formats")

    # ------------------------------------------------------------ queue
    def _build_queue(self, parent):
        """One row per link: thumbnail, title, live status and its own progress bar."""
        self.items = []
        self.running = []
        self._batch = {"done": 0, "failed": 0}
        self._batch_active = False  # true from the first start until the queue runs dry
        self._item_count = 0
        self._meta_slots = threading.Semaphore(2)  # at most two metadata lookups at a time
        self.queue_box = ttk.Frame(parent)  # packed once the first link is queued
        head = ttk.Frame(self.queue_box)
        head.pack(fill="x", pady=(12, 2))
        self.queue_title = ttk.Label(head, text="Queue", style="Muted.TLabel")
        self.queue_title.pack(side="left")
        ttk.Button(head, text="Clear finished", style="Link.TButton",
                   command=self._clear_finished).pack(side="right")
        self.retry_all = ttk.Button(head, text="Retry all", style="Accent.Link.TButton", command=self._retry_all)
        holder = ttk.Frame(self.queue_box)
        holder.pack(fill="x")
        holder.columnconfigure(0, weight=1)
        self.queue_canvas = tk.Canvas(holder, background=BG, highlightthickness=0, borderwidth=0, height=1,
                                      yscrollincrement=int(20 * self.scale))
        self.queue_canvas.grid(row=0, column=0, sticky="ew")
        sb = ttk.Scrollbar(holder, orient="vertical", command=self.queue_canvas.yview)
        self.queue_canvas.configure(yscrollcommand=sb.set)
        self.queue_rows = ttk.Frame(self.queue_canvas)
        self.queue_rows.columnconfigure(0, weight=1)
        win = self.queue_canvas.create_window(0, 0, window=self.queue_rows, anchor="nw")
        max_h = int(260 * self.scale)

        def sync(_=None):
            self.queue_canvas.itemconfigure(win, width=self.queue_canvas.winfo_width())
            need = self.queue_rows.winfo_reqheight()
            self.queue_canvas.configure(height=min(need, max_h), scrollregion=(0, 0, 0, need))
            if need > max_h:
                sb.grid(row=0, column=1, sticky="ns")
            else:
                sb.grid_remove()
                self.queue_canvas.yview_moveto(0)
        self.queue_rows.bind("<Configure>", sync)
        self.queue_canvas.bind("<Configure>", sync)
        self._scrollers.append(self.queue_canvas)

    def _enqueue(self, url):
        self._item_count += 1
        # a panel: 1px rule border, slim coloured left edge that encodes the state
        row = tk.Frame(self.queue_rows, background=PANEL, highlightthickness=1, highlightbackground=RULE,
                       highlightcolor=RULE)
        edge = tk.Frame(row, width=4, background=STATE_COLOUR["queued"])
        edge.grid(row=0, column=0, rowspan=3, sticky="ns")
        body = ttk.Frame(row, style="Panel.TFrame", padding=(12, 8, 8, 8))
        body.grid(row=0, column=1, rowspan=3, sticky="nsew")
        row.columnconfigure(1, weight=1)
        row.rowconfigure(0, weight=1)
        body.columnconfigure(1, weight=1)
        thumb = tk.Label(body, background=PANEL, borderwidth=0)  # gridded once a thumbnail arrives
        title = ttk.Label(body, text=self._short(url), anchor="w", width=1, style="Panel.TLabel")
        title.grid(row=0, column=1, sticky="ew")
        status = ttk.Label(body, text="Waiting", style="Panel.Data.TLabel", anchor="w")
        status.grid(row=1, column=1, sticky="ew", pady=(1, 0))
        item = {"url": url, "state": "queued", "title": url, "row": row, "label": title, "status": status,
                "n": self._item_count, "thumb": thumb, "cancelled": False, "prefix": "", "proc": None,
                "edge": edge}
        retry = ttk.Button(body, text="Retry", style="Accent.Panel.Link.TButton",
                           command=lambda it=item: self._retry(it))
        item["retry"] = retry  # shown only for failed or stopped rows
        btn = ttk.Button(body, text="Remove", style="Panel.Link.TButton",
                         command=lambda it=item: self._dismiss(it))
        btn.grid(row=0, column=4, rowspan=2, padx=(4, 0))
        slot = tk.Frame(body, height=4, background=RULE)  # clam ignores thickness
        slot.grid(row=2, column=1, columnspan=4, sticky="ew", pady=(7, 0))
        bar = tk.Frame(slot, background=STATE_COLOUR["queued"])  # the fill; its width is the percentage
        item["bar"] = bar
        item["btn"] = btn
        row.pack(fill="x", pady=(0, 6))
        self.items.append(item)
        if not self.queue_box.winfo_ismapped():
            self.queue_box.pack(fill="x")
        self._update_queue_title()
        self._save_queue()
        return item

    @staticmethod
    def _short(text, n=88):
        return text if len(text) <= n else text[:n - 1] + "\u2026"

    def _item_update(self, item, state=None, status=None, title=None, progress=None):
        if state:
            item["state"] = state
            colour = STATE_COLOUR.get(state, RULE)
            item["status"].configure(foreground=colour if state != "queued" else DIM)
            item["btn"].configure(text="Stop" if state == "running" else "Remove")
            item["edge"].configure(background=colour)
            item["bar"].configure(background=colour)
            if state in ("failed", "stopped"):
                item["retry"].grid(row=0, column=3, rowspan=2)
            else:
                item["retry"].grid_remove()
            self._save_queue()
        if status is not None:
            item["status"].configure(text=status)
        if title:
            item["title"] = title
            item["label"].configure(text=self._short(title))
        if progress is not None:
            if progress <= 0:
                item["bar"].place_forget()  # a zero-width place still draws a 1 px sliver
            else:
                item["bar"].place(x=0, y=0, relheight=1, relwidth=min(progress, 100.0) / 100)
        self._update_queue_title()

    def _update_queue_title(self):
        n = lambda st: sum(i["state"] == st for i in self.items)
        to_go = n("queued") + len(self.running)
        parts = [f"{to_go} to go"] if to_go else []
        if n("done"):
            parts.append(f"{n('done')} done")
        if n("failed"):
            parts.append(f"{n('failed')} failed")
        self.queue_title.configure(text="Queue" + (" \u2014 " + ", ".join(parts) if parts else ""))
        if any(i["state"] in ("failed", "stopped") for i in self.items):
            self.retry_all.pack(side="right", padx=(0, 8))
        else:
            self.retry_all.pack_forget()

    def _dismiss(self, item):
        """The row's button: stop it if it is running, otherwise remove it."""
        if item in self.running:
            self._stop_item(item)
            return
        item["row"].destroy()
        if item in self.items:
            self.items.remove(item)
        if not self.items:
            self.queue_box.pack_forget()
        self._update_queue_title()
        self._save_queue()

    def _retry(self, item):
        if item["state"] not in ("failed", "stopped"):
            return
        item["error"] = None
        self._item_update(item, state="queued", status="Waiting", progress=0)
        self._pump_queue()

    def _retry_all(self):
        for item in self.items:
            if item["state"] in ("failed", "stopped"):
                item["error"] = None
                self._item_update(item, state="queued", status="Waiting", progress=0)
        self._pump_queue()

    def _queue_file(self):
        return os.path.join(os.path.dirname(SETTINGS_FILE), "queue.json")

    def _save_queue(self):
        if getattr(self, "_restoring", False):
            return
        data = [{"url": i["url"], "state": i["state"], "title": i["title"],
                 "status": i["status"].cget("text"), "error": i.get("error")} for i in self.items[-200:]]
        try:
            os.makedirs(os.path.dirname(self._queue_file()), exist_ok=True)
            with open(self._queue_file(), "w", encoding="utf-8") as fh:
                json.dump({"items": data}, fh, indent=1)
        except OSError:
            pass

    def _restore_queue(self):
        """Bring back the previous session's rows. Unfinished ones wait for Retry, nothing starts by itself."""
        try:
            with open(self._queue_file(), encoding="utf-8") as fh:
                saved = json.load(fh).get("items", [])
        except (OSError, ValueError, AttributeError):
            return
        self._restoring = True
        try:
            for d in saved:
                if not isinstance(d, dict) or not isinstance(d.get("url"), str):
                    continue
                item = self._enqueue(d["url"])
                state = d.get("state")
                item["error"] = d.get("error")
                if state in ("done", "failed"):
                    self._item_update(item, state=state, status=d.get("status") or state.title(),
                                      title=d.get("title"), progress=100 if state == "done" else None)
                else:  # was waiting or running when the app closed
                    interrupted = state == "running"
                    self._item_update(item, state="stopped",
                                      status="Interrupted" if interrupted else "Not started",
                                      title=d.get("title") if interrupted else None)
        finally:
            self._restoring = False
        self._save_queue()

    def _clear_finished(self):
        for item in [i for i in self.items if i["state"] in ("done", "failed", "stopped")]:
            self._dismiss(item)

    def _parallel(self):
        try:
            return max(1, min(3, int(self.v["parallel"].get())))
        except ValueError:
            return 1

    def _pump_queue(self):
        """Start waiting links until the 'downloads at once' limit is reached."""
        if self.busy:
            return  # a one-off job is running; _finish calls this again
        while len(self.running) < self._parallel():
            nxt = next((i for i in self.items if i["state"] == "queued"), None)
            if not nxt:
                break
            if not self._batch_active:
                self._batch = {"done": 0, "failed": 0}
                self._batch_active = True
            self._start_item(nxt)

    def _start_item(self, item):
        item["cancelled"] = False
        item["prefix"] = ""
        item["error"] = None
        self.running.append(item)
        self._item_update(item, state="running", status="Starting\u2026")
        cmd = self._build_cmd([item["url"]])
        self._log("> " + cmd_text(mask_secrets(cmd)), "info")
        threading.Thread(target=self._item_worker, args=(item, cmd), daemon=True).start()
        self._refresh_controls()
        self._update_run_status()

    def _item_worker(self, item, cmd):
        try:
            proc = subprocess.Popen(
                cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                text=True, encoding="utf-8", errors="replace", env=self._tool_env(),
                creationflags=CREATE_NO_WINDOW, start_new_session=not WINDOWS)
        except OSError as e:
            self.q.put(("err", f"Could not start {cmd[0]}: {e}"))
            item["error"] = str(e)
            self.q.put(("idone", (item, -1)))
            return
        item["proc"] = proc
        if item["cancelled"]:  # Stop was pressed before the process existed
            kill_tree(proc)
        for line in proc.stdout:
            self.q.put(("iline", (item, line.rstrip("\r\n"))))
        self.q.put(("idone", (item, proc.wait())))

    def _handle_iline(self, item, line):
        if not line.strip():
            return
        m = PROGRESS_RE.match(line)
        if m:
            detail = item["prefix"] + line[len("[download]"):].strip()
            self._item_update(item, status=detail, progress=float(m.group(1)))
            if len(self.running) == 1:  # with several at once the log would only be noise
                self.status.set(detail)
                self._log(line, live=True)  # one line that updates in place
            return
        m = ITEM_RE.match(line)
        if m:
            item["prefix"] = f"Item {m.group(1)}/{m.group(2)}: "
        tag = "err" if line.startswith("ERROR") else None
        if tag:
            item["error"] = re.sub(r"^ERROR:\s*(\[[^\]]*\]\s*)?", "", line)
        d = DEST_RE.match(line)
        if d:
            name = os.path.splitext(os.path.basename(d.group(1)))[0]
            self._item_update(item, title=re.sub(r"\.f\d+$", "", name))  # drop yt-dlp's per-format suffix
        self._log((f"[{item['n']}] " if len(self.running) > 1 else "") + line, tag)

    def _update_run_status(self):
        waiting = sum(i["state"] == "queued" for i in self.items)
        if len(self.running) > 1 or (self.running and waiting):
            self.status.set(f"Downloading {len(self.running)} at once" + (f", {waiting} waiting" if waiting else ""))

    def _finish_item(self, item, rc):
        if item["cancelled"]:
            self._item_update(item, state="stopped", status="Stopped")
        elif rc == 0:
            self._item_update(item, state="done", status="Done", progress=100)
        else:
            why = item.get("error") or f"exit code {rc}"
            self._item_update(item, state="failed", status="Failed: " + self._short(why, 60))

    def _item_done(self, item, rc):
        item["proc"] = None
        if item in self.running:
            self.running.remove(item)
        if item not in self.items:  # removed while it was stopping
            self._refresh_controls()
            return
        self._finish_item(item, rc)
        if item["state"] in ("done", "failed"):
            self._batch[item["state"]] += 1
        self._refresh_controls()
        if any(i["state"] == "queued" for i in self.items):
            self.after(50, self._pump_queue)
            self._update_run_status()
        elif not self.running:
            self._batch_active = False
            done, failed = self._batch["done"], self._batch["failed"]
            if done or failed:
                text = f"Finished: {done} downloaded" + (f", {failed} failed" if failed else "")
                self.status.set(text)
                self._notify_finished(text)
            else:
                self.status.set("Stopped")
        self._on_change()

    # --- thumbnails and titles while a link waits
    def _ffmpeg_exe(self):
        own = self._val("ffmpeg_path")
        if own:
            exe = os.path.join(own, "ffmpeg" + EXE)
            return exe if os.path.isfile(exe) else None
        return find_tool("ffmpeg")

    def _fetch_meta(self, item):
        exe = self._resolve_ytdlp()
        if not exe or not self.v["thumbnails"].get():
            return
        cmd = exe + self._common_args() + [
            "--skip-download", "--no-warnings", "--playlist-items", "1",
            "--print", "%(playlist_title|)s\t%(title)s\t%(thumbnail)s", "--", item["url"]]
        threading.Thread(target=self._meta_worker, args=(item, cmd, self._ffmpeg_exe(), self._tool_env()),
                         daemon=True).start()

    def _meta_worker(self, item, cmd, ffmpeg, env):
        with self._meta_slots:
            try:
                out = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace",
                                     timeout=60, env=env, stdin=subprocess.DEVNULL,
                                     creationflags=CREATE_NO_WINDOW, start_new_session=not WINDOWS).stdout
            except (OSError, subprocess.SubprocessError):
                return
            rows = [r.split("\t") for r in out.splitlines() if r.count("\t") == 2]
            if not rows:
                return
            playlist, title, thumb = (("" if v == "NA" else v) for v in rows[0])
            label = f"Playlist: {playlist}" if playlist else title
            if label:
                self.q.put(("meta", (item, label)))
            if ffmpeg and thumb.startswith("http"):
                path = self._thumb_png(thumb, ffmpeg)
                if path:
                    self.q.put(("thumb", (item, path)))

    @staticmethod
    def _thumb_png(url, ffmpeg):
        """Download a thumbnail and make a small PNG (Tk can't read JPEG or WebP)."""
        raw = out = None
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "yt-dlp-gui"})
            with urllib.request.urlopen(req, timeout=20) as r:
                data = r.read(5_000_000)
            fd, raw = tempfile.mkstemp(suffix=".img")
            with os.fdopen(fd, "wb") as fh:
                fh.write(data)
            fd, out = tempfile.mkstemp(suffix=".png")
            os.close(fd)
            done = subprocess.run([ffmpeg, "-y", "-loglevel", "error", "-i", raw, "-vf", "scale=64:-2",
                                   "-frames:v", "1", out], capture_output=True, timeout=30,
                                  creationflags=CREATE_NO_WINDOW)
            if done.returncode == 0 and os.path.getsize(out) > 0:
                result, out = out, None
                return result
        except (OSError, subprocess.SubprocessError, ValueError):
            pass
        finally:
            for f in (raw, out):
                if f and os.path.exists(f):
                    os.remove(f)
        return None

    def _apply_meta(self, item, label):
        if item in self.items and item["title"] == item["url"]:  # the download's own title wins once it has one
            self._item_update(item, title=label)

    def _apply_thumb(self, item, path):
        try:
            img = tk.PhotoImage(master=self, file=path)
        except tk.TclError:
            img = None
        finally:
            try:
                os.remove(path)
            except OSError:
                pass
        if img and item in self.items and item["row"].winfo_exists():
            item["img"] = img  # keep a reference or Tk drops it
            item["thumb"].configure(image=img)
            item["thumb"].grid(row=0, column=0, rowspan=2, padx=(0, 12))

    def _notify_finished(self, text):
        if not self.v["notify"].get() or self.focus_displayof() is not None:
            return  # you're looking at the window already
        if WINDOWS:
            try:
                import ctypes

                class FLASHWINFO(ctypes.Structure):
                    _fields_ = [("cbSize", ctypes.c_uint), ("hwnd", ctypes.c_void_p), ("dwFlags", ctypes.c_uint),
                                ("uCount", ctypes.c_uint), ("dwTimeout", ctypes.c_uint)]
                hwnd = ctypes.windll.user32.GetParent(self.winfo_id())
                info = FLASHWINFO(ctypes.sizeof(FLASHWINFO), hwnd, 0x0F, 0, 0)  # flash until the window is focused
                ctypes.windll.user32.FlashWindowEx(ctypes.byref(info))
            except Exception:
                pass
        else:
            desktop_notify(APP_NAME, text)

    # ------------------------------------------------------------ clipboard + drag and drop
    def _check_clipboard(self):
        """When the window gains focus, offer any link that is on the clipboard (never reads it otherwise)."""
        if not self.v["watch_clipboard"].get():
            return
        try:
            text = self.clipboard_get()
        except tk.TclError:
            return
        if len(text) > 4000:
            return
        links = [ln.strip() for ln in text.splitlines() if re.fullmatch(r"https?://\S+", ln.strip())]
        key = "\n".join(links)
        if not links or key == self._clip_seen:
            return
        self._clip_seen = key  # offered once; copying something else offers again
        have = set(self._get_urls()) | {i["url"] for i in self.items}
        links = [ln for ln in links if ln not in have]
        if not links:
            return
        self._clip_links = links
        more = f" and {len(links) - 1} more" if len(links) > 1 else ""
        self.clip_label.configure(text=f"Add {self._short(links[0], 60)}{more} from the clipboard?")
        self.clip_strip.pack(fill="x", pady=(10, 0))

    def _trim_notices(self):
        """A frame whose children are all removed keeps its old height; collapse it."""
        if not self.notices.pack_slaves():
            self.notices.configure(height=1)

    def _hide_clip(self):
        self.clip_strip.pack_forget()
        self._trim_notices()

    def _add_clip(self):
        self._add_links(self._clip_links)
        self._hide_clip()

    def _add_links(self, links):
        have = set(self._get_urls())
        links = [ln for ln in links if ln not in have]
        if links:
            existing = self.urls.get("1.0", "end").strip()
            self.urls.insert("end", ("\n" if existing else "") + "\n".join(links))
            self._on_change()

    def _setup_dnd(self):
        """Accept links dragged onto the window, if the tkdnd package is available (it is in the Flatpak)."""
        try:
            for base in (BUNDLE_DIR, APP_DIR):
                folder = os.path.join(base, "tkdnd")
                if os.path.isdir(folder):
                    self.tk.call("lappend", "auto_path", folder)
            self.tk.call("package", "require", "tkdnd")
            command = self.register(self._on_drop)
            for widget in (self, self.urls):
                self.tk.call("tkdnd::drop_target", "register", str(widget), "*")
                self.tk.call("bind", str(widget), "<<Drop>>", f"{command} [list %D]")
            self.dnd = True
        except tk.TclError:
            self.dnd = False  # no tkdnd: pasting still works

    def _on_drop(self, data):
        self._add_links(LINK_RE.findall(data))
        return "copy"

    def _need_link(self):
        self.status.set("Paste a link to start.")
        self.urls.focus_set()

    def _download_components(self):
        names = [n for n, var in self.comp_vars.items() if var.get()]
        if not names:
            self._dialog("Tick at least one component to install.")
            return
        if self.running:
            self._dialog("Wait for the downloads to finish, then install.")
            return
        self._start("Downloading " + ", ".join(names), self._components_worker, names)

    def _stop(self):
        """Stop everything: running links, waiting links and any setup job."""
        for item in self.items:
            if item["state"] == "queued":
                self._item_update(item, state="stopped", status="Stopped")
        for item in list(self.running):
            self._stop_item(item)
        self._stop_job()

    def _stop_job(self):
        self.cancelled = True
        kill_tree(self.proc)

    def _stop_item(self, item):
        item["cancelled"] = True
        kill_tree(item.get("proc"))

    def _open_folder(self):
        out = self._val("output_dir")
        if out and os.path.isdir(out):
            open_path(out)
        else:
            self._dialog("The output folder doesn't exist yet. It's created by the first download.")

    def _reset(self):
        if not self._dialog("Reset every option to its default?", ("Reset", "Cancel")):
            return
        for key, default in DEFAULTS.items():
            if key not in PERSISTENT_KEYS:
                self.v[key].set(default)

    def _dialog(self, message, buttons=("OK",), choice=False):
        """Small dark modal dialog. Returns True if the first button was chosen.

        With choice=True it returns the index of the chosen button instead (-1 if dismissed).
        """
        top = tk.Toplevel(self, background=SURFACE, padx=22, pady=18)
        top.title(APP_NAME)
        top.transient(self)
        top.resizable(False, False)
        result = {"ok": -1 if choice else False}
        ttk.Label(top, text=message, style="Tab.TLabel", wraplength=int(420 * self.scale),
                  justify="left").pack(anchor="w")
        row = ttk.Frame(top, style="Tab.TFrame")
        row.pack(anchor="e", pady=(18, 0))

        def close(value):
            result["ok"] = value
            top.destroy()
        for i, text in enumerate(buttons):
            b = ttk.Button(row, text=text, style="Accent.TButton" if i == 0 and len(buttons) > 1 else "TButton",
                           command=lambda i=i: close(i if choice else i == 0))
            b.pack(side="left", padx=(0 if i == 0 else 8, 0))
            if i == len(buttons) - 1:
                b.focus_set()  # safest choice gets keyboard focus
        top.bind("<Escape>", lambda e: close(-1 if choice else False))
        dark_title_bar(top)
        top.update_idletasks()
        x = self.winfo_rootx() + (self.winfo_width() - top.winfo_width()) // 2
        y = self.winfo_rooty() + (self.winfo_height() - top.winfo_height()) // 3
        top.geometry(f"+{x}+{y}")
        top.grab_set()
        self.wait_window(top)
        return result["ok"]

    def _clear_urls(self):
        self.urls.delete("1.0", "end")
        self._on_change()

    def _clear_log(self):
        self.log.configure(state="normal")
        self.log.delete("1.0", "end")
        self.log.configure(state="disabled")
        self._live_line = False

    def _copy_cmd(self):
        self.clipboard_clear()
        self.clipboard_append(self.cmd_preview.get("1.0", "end").strip())
        self.status.set("Command copied to clipboard")

    # ------------------------------------------------------------ browse
    def _browse_output(self):
        d = filedialog.askdirectory(initialdir=self._val("output_dir") or str(Path.home()))
        if d:
            self.v["output_dir"].set(os.path.normpath(d))
            if FLATPAK:
                self._ensure_writable(d)  # tell them now, not at the first download

    def _browse_file(self, key, title, types, save=False):
        fn = filedialog.asksaveasfilename if save else filedialog.askopenfilename
        p = fn(title=title, filetypes=types)
        if p:
            self.v[key].set(os.path.normpath(p))

    def _browse_archive(self):
        self._browse_file("archive_file", "Archive file", [("Text files", "*.txt"), ("All files", "*.*")],
                          save=True)

    def _browse_cookies(self):
        self._browse_file("cookies_file", "Cookies file", [("Text files", "*.txt"), ("All files", "*.*")])

    def _browse_ytdlp(self):
        self._browse_file("ytdlp_path", "yt-dlp executable", [("yt-dlp", "yt-dlp*"), ("All files", "*.*")])
        self._refresh_components()

    def _browse_ffmpeg(self):
        d = filedialog.askdirectory(title="Folder containing ffmpeg" + EXE)
        if d:
            self.v["ffmpeg_path"].set(os.path.normpath(d))
            self._refresh_components()

    # ------------------------------------------------------------ settings
    def _load_settings(self):
        try:
            with open(SETTINGS_FILE, encoding="utf-8") as fh:
                return json.load(fh)
        except (OSError, ValueError):
            return {}

    def _save_settings(self):
        data = {k: v.get() for k, v in self.v.items() if k not in SECRET_KEYS}
        try:
            os.makedirs(os.path.dirname(SETTINGS_FILE), exist_ok=True)
            with open(SETTINGS_FILE, "w", encoding="utf-8") as fh:
                json.dump(data, fh, indent=2)
        except OSError as e:
            self._log(f"Could not save settings: {e}", "err")

    def _on_close(self):
        if (self.busy or self.running) and not self._dialog("A download is running. Stop it and quit?",
                                                            ("Stop and quit", "Keep running")):
            return
        for item in list(self.running):  # waiting links stay in the queue for next time
            self._stop_item(item)
        self._stop_job()
        self._save_queue()
        self._save_settings()
        self.destroy()


def main():
    if WINDOWS:
        try:  # crisp text on high-DPI screens
            import ctypes
            ctypes.windll.shcore.SetProcessDpiAwareness(1)
        except Exception:
            pass
    App().mainloop()


if __name__ == "__main__":
    main()
