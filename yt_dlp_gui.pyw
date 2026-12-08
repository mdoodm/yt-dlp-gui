"""yt-dlp GUI - a Tkinter front end for yt-dlp on Windows and Linux.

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
import urllib.request
import webbrowser
import zipfile
from datetime import datetime, timezone
from pathlib import Path
from tkinter import filedialog, ttk

APP_NAME = "yt-dlp GUI"
APP_VERSION = "1.2.0"
APP_REPO = "mdoodm/yt-dlp-gui"
UPDATE_INTERVAL = 24 * 3600  # automatic checks run at most once a day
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


def version_tuple(tag):
    return tuple(int(n) for n in re.findall(r"\d+", tag)[:4])


def app_update_mode():
    """How this copy of the app can replace itself: "zip" (Windows folder build), "script" (a .pyw
    run from source), or None (Flatpak and other managed installs update through their own tool)."""
    if FLATPAK:
        return None
    if FROZEN:
        return "zip" if WINDOWS and os.access(APP_DIR, os.W_OK) else None
    path = os.path.abspath(sys.argv[0])
    return "script" if path.endswith((".pyw", ".py")) and os.access(path, os.W_OK) else None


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
    # Downloads
    "parallel": "1",
    "thumbnails": True,
    "notify": True,
    "watch_clipboard": True,
}
# Remembered across "Reset all options", which only covers the download options
PERSISTENT_KEYS = ("advanced_mode", "log_open", "auto_update", "auto_update_asked", "last_update_check",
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
BG = "#17181c"
SURFACE = "#22242a"
FIELD = "#2a2d34"
HOVER = "#33363f"
BORDER = "#3a3d46"
FG = "#e8e9ed"
MUTED = "#9096a3"
DISABLED = "#5c616c"
ACCENT = "#ff4f5e"          # highlights: ticks, focus, selected tab, progress
PRIMARY = "#d13644"         # filled primary button; white text on it is 4.9:1
PRIMARY_HOVER = "#c02f3c"
PRIMARY_PRESSED = "#a92935"
BUTTON = "#2c2f36"
BUTTON_EDGE = "#555a66"
FIELD_EDGE = "#6b7080"      # 3:1 against the tab surface, so empty fields stay visible
LOG_ERR = "#ffb454"  # amber: problems and warnings. Red is kept for the primary action and focus
LOG_INFO = "#79b8ff"
LOG_OK = "#7ee787"
if WINDOWS:
    FONT = ("Segoe UI", 10)
    FONT_BOLD = ("Segoe UI Semibold", 10)
    FONT_TITLE = ("Segoe UI Semibold", 17)
    MONO = ("Cascadia Mono", 10) if sys.getwindowsversion().build >= 22000 else ("Consolas", 10)
else:  # Tk falls back to a default font when a family is missing
    FONT = ("sans-serif", 10)  # resolved by fontconfig, so it follows the desktop's fonts
    FONT_BOLD = ("sans-serif", 10, "bold")
    FONT_TITLE = ("sans-serif", 18, "bold")
    MONO = ("monospace", 10)

# 20px checkbox / radio indicators and 40x22 switch (antialiased PNGs, base64)
ICONS = {
    "cb_off": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAAB/0lEQVR42tWVsWsUQRTGv/d2JsdeTDiSIBLlMN4hV4iVhYWSSsw/cP+ASAqtLKxCmDuClYWVV6TwH9g2RSzFxsJKLETUhJAEEQlHvNtld2bnWdwFVs0ZE67xgylm4PvxZt7HG6AgESFjjMI/yhijRISKZ4WNEEACAM3mo7A8P11Ct3s8qVJBvH+YRtGz5HcvFQ/uPXw8PxVW2kqpu97LORFPf1RAJEQszNRzzr38kXTNi+dP948YZIzhdrsly8srF8Lp8hsOVHXr8wdYZ8FEEPm1OCLAi0ArjYVaAz53O8lhfHN9/clXY1qkADBATpfba0Ggqq9fbaYHB98nmBmQEY9HgPcee7vb2e3Fpaoul9YAug+YgABQs/lg8uLlS5+2vnw8//7dW4TlSRLxf20IESOJ+3Lt+g0sXLn6bW97tx5Fnb4CIFqLBhA6Z4k5EBEPETmhxx7MAZyzBCAcMoQBQOsJAeCJCKPveZwEAw/8kAEuZhBnVNHLGLP+IyARyVkhRS8DgLUZAeBBVE7TGzqKFw8ZUADIWrIAEqX0lPc5iBjAycH2PodSWgAkQwaxMSaIok7PWrtRqzdoZnYuS5K+ZFkqWTpiZakkSV9mZueyWr1B1tqNKOr0jDGBGpQiZOOVVaWCO7cWl04zHEp57nZsnK4Opk3Lj398jXvAYtxfwE9EcTxIAcYfpgAAAABJRU5ErkJggg==",
    "cb_hover": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAACN0lEQVR42tWVzUocQRSFz63qHrvEMf4GYmAWgQh5g+xig2kZ8AncxqU7tzHtz9rdPIO7EQKGzoyBmo1M8gTCLLLIQgLCKM7EaqetulmEkY6KjsFNzvJCfdyqe88pICdmJq21hwGltfaYmfI1Lw8jIgZwub29rSYmXgydnp7eChobG0O7/f0iDENz7ewfYL+ws1OfmZ6Z2FBKLVhrR6xzRNc6YCKWQvBLOdvdb7ypHR+1YyI66jO8OI4FAK5Wk2dPpiabJETp095HGGMgpQQz/9UdEcFaC6XU+HxUXn76fDKqVpPXAH7GcSy8ubk5QUSXyf7BlhCitLXx4aLVOiz4vn8DlodmWYavzWZvLd4sDY+ObhHRstZaemEY2kqlMhKo4cVaLeFW67AwOTVNzto7ByKkRKt1WKjXE15YKC9WKpWRMAx/eQC40xn3wVCpMeT7Pjtr4Zy7d8q+7yM1hsBQnc64D4AFAARBj4nIiVve7C4xM4SUICIXBD0GAJFfGzwAlqMiv4sCj6z/CEhEDKKHE4jQt90VME0LxMzCWQt6AJSI4KwFM4s0LVDfy1QsnmQgmECpYpZlEFLefzUpkWUZAqUYBFMsnmQAyNNayzAMu8n+wV4Uld99azYHtt7s7KteFJWHUnO+t7Ky0tVae16j0XDMTLu7n9f8QvD2fbxZ+lJPBgkHzEflIefcj/OzszVmpvX1dUf/Gl9Syq4xpnZ81I6XlqKr+KJbAhaDBuzq6uqNgMVjfwG/ATsdTDTmKc7VAAAAAElFTkSuQmCC",
    "cb_on": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAACW0lEQVR42q2VO2gUYRDHf/Pt4x5JfCTxWaRRiGCKFAp2h40phIBCQBC0UEijooWoWJwawcpXlT4gGK8wSEBik9bWQhDUQsEHMYiJl9vcvsbiS87N3XFaZGBh99vv+838Z2dmIWOKipZKLv9pWiq5ikp2Tf7CEAEF0LErBcKfuY40v7culYdB81nJLujoqb24hdsoI2jaTZpK1mnDtzGKmCrCHHFQlhdPv64zRMEAyonTu1HvNZ4/QByCahtWkx7Xhyj8jERHeP7kOyCGUtkIKImZwPcHCIM6aaKoKpq2vwQlTZV6UMf3B0jMhIBSKhtREMbGugjzHxBnJ5rSITQwBmo1yOdtqGJAkwX81f1UKis2uprnoRQ6ghqwAA4NW8lJYp0rBWqeJ6AGANdTIN1wWJrYrgu/lmDkKNy9AZfOQxyv70vXGJh2JYSR7GZwHFhahuEhGD8DqcLHT1mnjRvTIksEVgLYthXCyEb2uwpDB+DWVSgWYHoGpqYhn1urhkxWNj4JrNbh8DA8moDRY/DlGwzugzvXYEsPzM3D1DPo77ORNllrmyUJ7NkFfb0wfhZ29MPBQejptrAHk1AotETWDqikCl1FmHkJy1W4eA5OHrdv37yF+5NWsu2rpkrPAuNIcBwrX9VKezUPC4tw8zL8WIR7j23OjIE0bSko4kgAXAWhGEWETgD0NGT3bod37+HCdftxwhA8rx1MEQKKUaRrredIpVJFmcX3BTQElDhW8jmlFihJoniebTcrT60UDfF9QZmVSqVKqez8ezhIc5Y6D4fNH1+bPWDZ7F/AHxdQNJMUbZMEAAAAAElFTkSuQmCC",
    "cb_dis": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAABmUlEQVR42tVVsWobQRB9b/Z8xzkXSRAwJgFVqdwZNyIQtsyP+D9C8C+5SXkEghrj7qpUgQRjCCjJWcedb/elsIRzKoQRSpEHC8uw83Z23s4MMAS99wmeiNVZDgg29gKA2WyWN02WAQsAkw2aB1uet+18Pm82ffm34fT0zUuXZh/M+E5CIYmEBhEIFEmRqGPUx9C176+vP39fcxCAAdDZ2dtjJsncnE3r3z+hGDdfM6Q1Q/F8jBjiV/X97Orq0w0AJt57K8uyV2IXztn09uZb23VtSnJr/iRheVd3R8evpj3sAsC5994RAE9O/LPDEb8s6/posfgB5xKuUrIFRAi9JpMXOCyK2+Uvva6q8s4AyLlwACGXxIfI9ASNBZKQRAi5c+EAgAwAzJwIRuwIgtHMCStB1jcSO+PR17Bn/FeE1O40j74GADEGaqX4TpJAFmPgmpAhuHsQDUlJ2lJyw88iCSQFognB3QOgee9dVZV1lC6L0ZhpmnUh9Ioxbl0h9ErTrCtGY0bpsqrKel16e20O/6R97bXBYt8j4A8W0AcyP/2hkAAAAABJRU5ErkJggg==",
    "cb_dis_on": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAACmElEQVR42q2VTWsUSRjHf0/120yPmoRhl1XceAloRnAxl8S99GUht70NCPpdgvhZFsW+iQjB/QC5+3bJjKCQWZY9JZPp6erqevYwmXGSTKIHC4p+uqj+1fNW/4ZTQyXLspDvHJO9KvNrcsZWgG6327Q2TS6DxfGozPO8OPutzC/88efDG4kJn4Buo3rFey+CnPJAUTXGKCJDkN3Su52/Xz4/mDIEMIBubz/6JWjoXhwlq85ZVPVMAKexIkIYxtiq/FyPZWt3969/ADFZtmMANUn9NI6TVWuL0nuvk+EvmKree7W2KOM4WTVJ/RTQLNsxAki3220dl+G+iPlZ1XOJa4gIzjmCIJhUUQyq/t9W4tbyPD82gI5GUYTSvAw0D2u325PA9aQOSnM0iiJADUAYRgr4y2DGGKy1XL9xnc2tTe6s38F7Py2ZP2FgFrWQiExPn71ba1lZWWF9fR3nHMOjIfK1AWaGWeSNc44oik48EFzlWFpe4v7GfZrNJvv7+/R6PYwxzJ17HigCdV3Tbrd58PsDbv56k2JUcG3pGhsbG6RpSr/f51PvE41GY2Fqzl0zVaWZNknTlE6nQ6PRYHl5mVarRb/f5+P7jwRhcColFwFVFcIw5MvnL1S2onO3w9raGggMBgM+vP9AGIaLO30e6FwlmK/hR1HE4GDAeDzm3m/3GBdj3r19RxAE5wo2TZ1zlUyBkqZVdVyGBXB16mqcxBweHrK3t4evPd57gmBhqIpQpGlVTa9ekOf5UNFXURwLqJ0wJyJQu3pm64Q2N9VGcSyKvsrzfJhlO8G3xWEmTPNicbE4BNOdvd7bo1u3774QZQn4CfDe+xKlRHX2VPVjESkQ+c97n1utH795/WwwL18/VGD50b+A/wFa/4IdEXqtTgAAAABJRU5ErkJggg==",
    "rb_off": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAACqUlEQVR42rVVzUuUYRD/zfO8H7u2uyrksn3RGhYkUmlFUBRSty6dXjruoYPWRfAgdHraDgVSQkEvWpcWvPUPdKm06FJRELKFSnopdNtDubvuvh/7TIe2jFJRsIE5zMzzm4GZ38wDrCFKKaGUMlbxG0opgU0IOY4jV0xHZgZUS2ZAtQAr/sYb+ge8is0A0N9/tcuOxQekIU+x5hQAkKCFelh/6ZVLd0ZHb079jfk7ITEz+vr6DKtp57Adabri+55V/LqAUuk7ACAeb8b2thQsy/a92rLrL38ZGhsbC4kIv5I2EjIpdY0mJiZEV/fZJ9tisTP5qbeYn5sNPa8q/ijMth3V6fYOo7OrB5Vy+fnUu6fnent7dTZ7jQFi+bMfeem6rj5/IXM7Fk9cfPPqRTA780EIIaRhmCSl8Vu1rovFhc+8XCmH6fb9+5pbU4lbw9cfO05e5vN5lkop4bquvnR56GA8lnj48cN7np3Jy2i0iVadGBEsy6JicVGAoXekdp3oPNTzaDz3oKCUEgKAAIBoJD4YhIGcn5tmy7JJa70mDbTWsCyb5uemOQgDGY3EBxshQQAok1F2S9KaKix82ffm9Qu2LFsw8/rcIoLve/rY8dOUTO389K3gd+VyWU8A4CAoRMFILi19IzBow4xlUAOTDIJCFABvivEbEQGATDNZBaGQSLQwCLzxnQI3MAXTTFYBkFBKyVwuW6uH+llbMkW2HdHrDeTPwdh2RLclU1QP9bNcLltTSkkBQANAtVYaMQ2znm4/QL7vsRBrd0MIAd/3ON1+gEzDrFdrpZFfdeTk5CQ7jiPHcw8KR46ebN29J31yuVIOi8VFIaUkIQSI6LcyMzyvxnvTHeHh7hNGpVK+e//ejXHHcaTrunrLV+9/HYetO19bfmCx1V/AD/5zdIijHZ4OAAAAAElFTkSuQmCC",
    "rb_hover": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAACz0lEQVR42rWVT0hUURTGv3Pv480MzPQ0/wUjRC6CnHHdQqg3+G/jogizqYXMxkWbqIXraRsklNHCzdCizCcyQgVZxjyCFi2qhZPujMCBtHnWawbGnu++00ZDzULBDtzFPdzzu5fDd74L/CWYWRQKBW13vlAoaMwscIAgy7Lktr3M5fN1uXy+DsDv/OYZ+qN416uIiBgAHk/PJpuaGq/peqhTcXAMACSJL573883Xr+U7ly70FXfX7AAyMwHA+Pi41tqWvGUY9Vd/uN/1hY9FlErLAIB4vBXtiSSOGHWe6367v7xUHBkeHvYBYAtK22CUzWbF6c6+V/UNDWemJh/h1dwL33VdsXUZEbFhGEFXd682MHgZ3xzn9ds3s13ZbDYAwETEEgASiYRMJpPB9ZGbt5uamwfv37u78ezJjJBSynA4TKFQiEKhEOm6ThsbG+LD+3dcLpf9s2aqLWY0Hjl18sTzRCIhp6ammJhZEFHwYOLpqbYTx+dn8tOYnHgojjY0kFIKzLyz6USQUmLNcXgwfSU4d/4Clj597hhK9y8ysxC2bQsAaGlpvFGpVuXcy1mOxmJ7wjbbA6UUorEYzb2c5Uq1KltaGm8AgG3bQpimqXK5XFjX9NRCcZ5d1xWapu0J2w7VNA2u64qF4jzrmp7K5XJh0zSVICKu1fQIgOZSaZmYA9qvYJkDKpWWCUBzraZHiOhgit9PCGamSMSrAViNx1uZSPC+R4oEx+OtDGA1EvFqzEzCtm2ZyWTWPd8rtCc7yDCMwPd9ENE/QATf92EYRtCe7CDP9wqZTGbdtm0pTNMMAGBlpTwai0ZVd08fVSsVllLuCd2STbVS4e6ePopFo2plpTwKAKZpBoKIAsuy5FC6f9FxnLGBi2mZ6ur11xyHlVIQQuxYSimsOQ6nunr9gYtp6TjO2FC6f9GyLElEwaGP3v8xh8O0r0M3WBz2F/AL+iqwvaXnQAsAAAAASUVORK5CYII=",
    "rb_on": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAACmklEQVR42rWVP4jcRRTHP983c7u/3VOiEILNiaiFQqwUFAK3AQvBImKx2ESihQQFUVMIVj+2EgwkSoJiIbiYbgvhCiGFJCcEFLQyoBFPJDYSAh7R3O5v9zfzUoxniMl1l9fM8P58hjfz3hvYQbyuzQeDeJt+MIhe17ZTnG4LADEcmiaTBODDYaDfvxeAra2/b9FPJlngOwIdtO3gLx7ejy+9hfwA7g8Ub/2J6wJafKQvz1z8f8wtQIeif/JoZGX2AQpvEEKHnCDn4mQGFiClOZ4+5o/qXX74tAWxDdV/sLoW588b9z34NZ3eKvMZ4C0yw1QOzu54zqBIp4L59Bs2Lz/LwYOZ0cgFXi53ODSNRpk9K8fp9lZppgvAsRBpGmPzmti8JprGsBABp5ku6PZW2bNyXKNRZjg0ADm1iVH2519+nE74EXfADUlc34LHHoVnniopf/s9/PwrLPfB3UEZCebpCX31xU9ObZEBxjqZyDFiDCyaFgvin+tw6Dl4/RUIoQBfegE++RzWzsI9yyInJ3YjOR0DXmOAyUEcOdLlr3yREB/Gs9M0xiMPwan3C6hNZY3/gt98DzZ+h243IxOp/Y37bT/jcWMC5+qih7MPd2ESzRwOPA3u0LYFFEPZuxdbMweTcBfOPq4uejcfZRfFHMTepSniCpKT3el24MJ3pWRjLCm3qeylYut2ShlJjrjC3qWpg4xBHTQez4BzhCA8Z6oKLm3A6c8gpZspp1R0lzagqsBzJgQB5zQezxjUIbJOaYOWE1j7KpjI2Vnui7Wz8MvGncsmZwcTbZtoOQHAOlnbja7JJPmhwyep+m8zmy6QImZiNisPACXNqiow95aqt8Rs60OtnXlnm7HrrXd3hsNdGV+7NWDZ7S/gBlIkdzKudFwWAAAAAElFTkSuQmCC",
    "rb_dis": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAACHUlEQVR42rVVwUobURQ9996ZZEYTnSYQuiu4K1iC6E7wCf2Gof/QTaGLboPbQhdF8AO66Dd0U3QC3SlZVMyuaxFNxSRmknnv3S6UEqy1EdKzu5d7Drz7zjsP+CtabIwJ7nZvei3GI0BpmspULc2mSZpNkwD43b+doT/I99QKABsbZpWF34BpUxVPAYAIp/D6zTv/8fAwO77LuStIALC+vh6Aq+8lkNeqvpTnI9hiAgAIwhKiKAYRT5x1e/D9d0dHR/aWr9OChFaLzMEBD0b4GoalrcvLC1wP+9Y5x1NzKiJ+YbEaJEkdRTFpV2K8zLa3PXZ2FIDK7UIEe3u+1nj2oVQqvzo/Py2GgysmghAxTQNQHucjLYqJrVaXV65zu3T6+dMXpKng5EQJAAPwa2tbz4Ny8H3Qv8TV1U9mFnro5rx3urT0xFeqCezYvuh02l0AzMYYBgAu8VtAZTjo67/EAIBZaDjoK6BywwWMMUwAyBhTHuZ0PB7nK72LM2XmmXzmvfe1eoPK5ejHYqSrWZaNGYD2ei6GomGLgu7z1kOetUVBUDR6PRcD0Ec5fhYwAKrVZATCWRCGOm3SGaBBGCoIZ7WajAAQG2Mky7Jcgf0oiklY/KxqwuKjKCYF9rMsy40xMn/bAPBIU+l02l3r7O5yUpd4oWK9d3r/6RXeO40XKnY5qYt1drfTaXdxExZ+7k/vv4XD3OJr7gGLeX8BvwBW+DZvFd/qYwAAAABJRU5ErkJggg==",
    "rb_dis_on": "iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAYAAACNiR0NAAAC0UlEQVR42rVVPYhcVRT+vnPuvjcT1myU3afipglOYUiqwDIo5C3YxWKxeKQRBivBRkhh+9hWMGDAAdFmIE3ShBT5aSQ7AWGbVIaxszGivh0XZnYx83PvPRZvV2SNhTCe7px7fjjf/e53gX+xsiwlz3N3Mp7nuSvLUvAfjEVR6LFTFIVubXXObG11zpyMA+A/il/gGwC89/4HF2D4hGbvGOy1+pC/GvkdiC/u3bn59GTNyYYEDJcufeRefePwMxH5WFWTEAMsxjpBBCqKEMIsxtj97eflT588+coftbG/N2RZltzZ2ZFTp1//Nk0bl2ezKQDzAIVkXWFmgEWALklSTKeTx3+Mf3l3c3Mzbm9vGwDTYzy63W48f7H9edo8dXU6ncxJCikaY6T3niEEkqSICgDz3vu00Twnkp7+5usvHxZFoYPBwAiUAmzHK1euvsUl972ZATABQO89VlZWsJatAQD2qj2MRiM4545WZCQJm/uL9+/f+gEoRfIcNQWU15xzCkQjSe891s+uY6O9gVarhVarhY32BtbPrsN7jxqGaM45hfJaTSkIAbDT6aR7+7OnonouxmAxRll+aRntdhtmhnh0KSICktjd3cXhwSFEJIooYwg/rr2SXOj1elMBYMPhvGmGzMxIkiEEZFkGVUWMESRBEjFGqCqyLEMIASRpZjRDNhzOm8dYLdQEAFdXl56TqOqBZqqKqqoQQoCIwMxgZhARhBBQVRVUFVavZCSq1dWl5wAoeV5qr9ebAPZIVQlYVFWMR2MMBgOAQJIkSJIEIDAYDDAejaGqOMolYI96vd4kz0t1/T5qxINd995/CAjNzJxzfPbTMxyMD15Im5rkQu99QLDrANDvIyrQt6Io9O7d29WbrfMvp43m297PPUlRVU4mEwyHQ+z/vo/5fP4XB83Mp42G87PpjQf3bt2sid2NC396/5s4LEy+Fi6wWPQX8CdCp6SyFCK60QAAAABJRU5ErkJggg==",
    "sw_off": "iVBORw0KGgoAAAANSUhEUgAAACgAAAAWCAYAAACyjt6wAAAErklEQVR42tWXXWwUVRTH/+femd3tzrbb/aAFpNhuS6GVipBIJDyUB4WQoIbYLfGZxIhBQp+NLAvxRR/aoAFeiIlvbDVglCbii0SMmGiMlBYo3Q/KZ0u77W53dtqduff6wJc1gLXLA5xkksnN5Px/53/m3pxLeEREowne29sp/rHEd+6M+S1rTNkVJUIZoVsuVVFRQ8eOxXMAxBM0AQD0OLjW1lbXps2dOzwuz5sgrITCEqkkFFRZgARSjBhAuAWFyzOlme9+Op04Pjg4WHoU5ByxWCzG4vG43LX7ox0VRtU+znlrwcwjO3EHZmEajLEH3yqlFgwppYRh+BAM1aCy0g8hxKBl5g8c+eKT4/cZ/g1I0WiC9fZ2ig/27u82DN/eO2O3MHTpgjM6eoNsu0SMcQIAIQQYY3C53AAUoBZspeJcU4FAWDWvWq3V1C6FaRZ6Dvfs77rnpATuteu+tbv27Ouu8lfvHej/w7l8sZ8JKVhjUzMaIisQDAahAExls0ink8ikk+BcA+dswW4qpeA4DgDIphUtsm3Nei2fm+w5cujAfUhB7e0x7cyZuPP+no/fqar0fz144U+7//zvWiAYoje2bEN9QwSccwhx13XGGaQQSKeSOP3D95ixLOi6vmBIortNtKyiWtWyxlndtk7PT+c6jh46+E17e0yjWCzGstmsTq7agXx+svGXn3+UXsPH3nq7A8vqlqNYNKHUw0RKKRAAr2Hg+rURfHuyF6XZ2Tn/50JBbbskN2x8nfn9gaQqjb4UDAZtFo/HpUCgw+3xNA5d6heOEGzzlm1YVrcchUIBRAyMMRARiOjuO2MoFApYVrccm7dsgxDiQQHlBbGhS+eF2+NpFAh0xONxyQBAd+nbzcK0Gh29qZqamlHfEIFpmuCcPzYV5xymaaIh0oj6hghmZ2fLglRKQdM0TE5OqEI+p3SXvh0AWLSrq4IYb5mYGCPbtlkksuKJYI8CrY80QUpZtotEBCEcNjExRsR4S7Srq4LZ4+NeBbW4aBbAGKPqQHDeYkQEKSUC1UFwzss6Gx9aCSoWTSioxfb4uJfhGQ+mh8NFAt32Gj5IKdXUZBaMze9sU0qBMYbJqezT2ygE5fUaINBtPRwust7ubktJcTEUqlG6rstU6gqEEPPOJ4RAJjU876L+q2DONRkK1SglxcXe7m6LAYBdsk8YvkqqrV1Kw8NDyKRTMAzjiaBCCBiGgXQqiUw6BbfbXRYgEcFxHAQCIfJV+cku2ScAgMdiMTZrTV4WyvOur7IqdONaWo6MZGjJkhcQXrQItl2aI6yUApSC4fPh+rUR9J06CfWUdrCUQr6ybgPXND1JYnz31q1bFQc28UTiU3vtqxtvBIPhTiWlM5JJspGRDAUCIYTCi+B2u8EYB+caXG4XGGNIDl9B36mTmLEsaJpWFhgRwbKKqnllm4hEmnnRMt87/Pln/cAmzq9ePSOj0QT/6ssPB15e+1p13YuRjUQkbt28joGBv2hs9DZmZmZgl2aRy00hk0ri3K9n8du5s1AK0HVtjtD/eQDAcRxIKWXzytWybc16fTqf6zl66GB3NJrgfX27xfMxbj0PA+vzMfI/i5emvwF+z71QApIX7wAAAABJRU5ErkJggg==",
    "sw_off_hover": "iVBORw0KGgoAAAANSUhEUgAAACgAAAAWCAYAAACyjt6wAAAE+UlEQVR42s1XXUxURxg938zdhb0LCIUFliVCosDaplBAYjB9oLZpm1SoID+1jdEHaWxiuxgerGlSYlPbJi3RxqSN5aGpTX9YtbS0Ju2LQtqKKGgFhRVjUhN3UVxAurDL7r13pg8sVI0/FGLC93Rz5975zsyZ831nCPcIt9vNa2trjdte8Rb3r8s0/6gMhYKERYTFokpTSjLV1744AcB4QE4AAN0PXE1NjXlLfUNdfFx8ORjlQUq7YRgz/8hFICRIzjlANAwhLwUmAz9/1bK/9fDhw5F7gbwDoJSSEZE40n68Li3N9i5nyuPDwz4MXfJgZGQEisJnvgMghVgwRsMwYLOlIjfPCYcjE4bQB27cuPledcW61lkMdwOk6IDxy29/7EtOTmno7+9D+08/6P3n/6JgMEhc4QQAuqaDcQ5VVQFISCHvwcM8NpJIxsTEypUrc2TFho1KfkEBRv3+/etfeHqnlJJHQUolSisjIqP9WMc+my2t4btvD+k/th1hmqYrpaVrUVJSggxHJgDA5/Oit6cH586dhclkgqIoEAvbTRJCwDM4gMHBAbG+/GXx2uatDe3HOkBEO2fppqamE8qePc/obe3HN9odjiOt33+jfX3oSyUrK5t2vOlCUVEROOeInr+5596eHhw48CkCk5OIjYlZKEgwxgAAY6OjsqZuk77p1c2mYa+3urJi3dGmphMKLyvLRlVVlTkzO6fN4/E81nLwM7LbM9jbu99BYWEhAoEAwuEwdF2HpmkIh8PQNA0rc3LgdDpxuvsUwpEIeDTR/w0pZxSnqipdvNBPOTl5lG7PKC4ufOJgKDRo8M7OTrn9rd2vJCYmbWv54nPD5/Xy3VFw42NjUBQFjDEQEYgIjDEwxhCcmsLy7Gw4Mhzo7DgOxWQG5MLlTUTQNY38fr/x7HPPJ5ti4z1vvL61jwFAnGqtHB72yf6+87K0dC0Ki4owcesWFJPpvhMqJhMmxsdRvHo1CguLEZyamqNrISGEQExsLK5cuSy9vmsyTrVWAgBrbnZbmMJXDQ15KBQMspKSEnDO51XqZPRMFhcXQwgBokXVcDDGEA5PsyGPhxjnq5qb3RZmNodUAtJvjoyAc04OR+a8kxERhBDIcDhm1CwlFhtSSvL7b4KAdLM5pDIs8WCRiCUogeu21FQYhiG93mtgjM2p62EKZIzB5/VC13WwRVI8W8BTUmyQwPVIxBJkjY21IaEbg7m5TmlRVXHmzBkYhjGv5kDRttXb2zvvRT1UKDGxItfplMIwBhsba0MMACaDU212ewY9mV9AXV0nce7sWSxLTISuafedTNc0LEtKinaVXqhW64KL9ZxApqexYkUOOTIyaTI41QYAvKmpiUVCE5eSktM3paXZk0/++bvo7++jvDwnlmdlIRQKze2MlBJCCEgpkZSUhIsXL6D5k49hCLkoemdrrKZpYlv9dh4XH3/l8sDpHWvWrJEMKGMulyscmPhnV35+ASqrqo2rV/+WH324F93d3bBarUhISICqqlBVFQkJCbBarTjV1YUP9r6PwOQkTIqyYHpnm8DY6Kgsr9hg5Bc8hcDExC6XyxUGyhjd7gHbj3XsS7M7bjcL7BGaBQghEJ6ehgRmzYJyw+fdX/FS2X9mYanbrSVvWJW7ViXcbjevrljXWlNT07alvqEuJcVWnpKa+sgs/9j42B2Wn4iMB95Jltql6V93cNEsydtEYgAAAABJRU5ErkJggg==",
    "sw_on": "iVBORw0KGgoAAAANSUhEUgAAACgAAAAWCAYAAACyjt6wAAADzklEQVR42tWXTWhdRRTHf2dm7kteeElqVIxiiVGJtEIp6UeSmjaRrBWKpkXqogtXRbFKoQjFoHQrrSsRXeqiRsmim25Ck7Zp0ighCLZU0tZStAGxTfJe8/HuzBwXL/2wJGjyEJo/3MUwM/f85sz/zpwrLCHt7rbS2xsebN+4MV075RIt+FQoQzmX6Dqfyvr1tdMPx3iwfVeyHNx3GzdmXs49s9eKec2rvqTo00EVRMoCBFWHAHLTiVwOGk/+UvjjxJ6LF4tLQf4jmNJjhE/i+NauvZXOflxh7EZFSaPiNSKArgJJELDmLh8KJMaQiIEYWYjh4rwPn27+qf/EXYaHAUW7u4309obxbV3Hci45GFSZC8GDSinCajKnICWwWLiDhoAkrtSTehVr1OZyWmmssygF749v/rH/g8VMRkDlwW0d29Z1rD5TefDP4oJX1Igsvn2VEmOIaYoWU2p2tlKzs43KFxsBmJ+4xszZYfJnR9DERZtk4hMucZPF+ePN9yGDnO7ocK8ODvrxlq43cib5fjb4NIKTJfy5UrgwN497rJaGo0eofmX7kuPyQ6NcP3IUf3tKXVXWZzFJIaZvbr7Q/8Ppjg5nn9u/n69+z2bSrPZZkbpijGLKzBwiqPe4mmqe/+Izcs2b0BBB4z0fEiMoVDQ8S65lC9P9g+Jn58U5Jz7qlg+zTV+efL09CMDPrV37akzyze00DUbEUq6MId6Z5YWvP6d6ezPqPeLc0i5d7MuPjnHlnfeRqmxYZ52dicW3N430f2sANMhuVVQQLZdNjCHmC9TsaivBhbAsHIA4h4ZA9fZmana1oYWCYoxqkN0A5nxrd1ZhQ1GjIJiysyeChkBtZ/uKp9Z2thNDMEWiKGw439qdNTbcqgLqveqSB/fKj2FFkoSKxoZ7wP9lUQAVjQ1IkogPEaDehltV5Wfsf5YJtm4WmHSlVZTvQRE0TVm4dv3+F/vvaQdg4dp1NE3VlW6dyWDrZs2Okd45gUsZMYoSKX+PEWuZHji34qnTA+cw1sYMRgUu7RjpnTMAYrVPBNHFm6Usvhgx1TlmzgyTHx1DrEW9X36894i15EfHmDkzjORyQowiVvsAbE9Pj2m+cPNyvsK/VWXd48UYo5RdsZSMPzM4RK5lK5mnnlz2oBZnmb30K78d/IjoQ6xKElsI/kr2r+Tduvf2qekcGDBNE6cWED1sRbAiQcv1oiomSfBTM1w9cIj80ChiDWItYkzpsRaxhvzQKFcPHMJPTaurSIItlS6HmyZOLXQODJhHv1hYE+XWWihY10bJ/yj+NP0NtilyyFLjdgMAAAAASUVORK5CYII=",
    "sw_on_hover": "iVBORw0KGgoAAAANSUhEUgAAACgAAAAWCAYAAACyjt6wAAAD00lEQVR42tWXT2xUVRTGf+fc96btTCelpZq6MCEpRikJ6KKhVGCgSxIXRAsxGFeyMBoCC2Vno0s3EDduXBldQDUs3LBqKa3tEBZaTAvENiFxIYmlHZzOtJ337j0uhhqCJQGmJvAlb3Hz7p/vft/3Ts4TNsCFwUF3dHjYPzju+eNe21KlahWfCg0g5yJrz2Vl9uW2ew+f8eB4HfIochd6ejJdTR3HItxbPoRXgZdSC8gGa54EBhaJAvzpVG+l+J/urC2ePzo7W9uIpDy0WAXCyK79x5qdfNYk2mNAYgFv1ggvRF39NDMMiFSJRcAH1izMrnr7YuD6+Pl1Dg8TFBscVBke9pdf33c2q+6UN2PN+9RARETsaZUTQYB0uYJ5j8RRXYwkMXHOotacNauLFKgGf+7grxOnbXDQyfBwAEwetHVkV//ZFzLNp+7W1lIDFal78fSqKSFJCLWErYV+thbeJPdKNwCV3+e5O/Yzi2OTEEfBZeLQ4eLor9rquYHrk6fXOclooRAdGhtLR3b1v52PMj9U0jQxIWo0a6KKX1khbt9Cz5ef07Fv74bzFiemmP10iNpSyaKWljQrEpfT5J2B65M/jhYKkQwxpHu2X41bssszzU67V70PjSqHCJamRK2t7P7mK/I7X8N8qKdc7t/bDBDEKeWZm0x/cJKkXA7ZpiZdSf38SrV159W5PYkAjOzuP97mMt/9nSZeRBwNQlRJlyu88e3XtPf1Ykn6b/b+81Xff7dUvMYv73+I5rK+TZ0r+dp7A9OT3yuABDliYAq2KeTKZToP7a+TS/0jyQFIHGGpp72vl85D+/HlZcM5kyBHAHSyr68FYUdiQaxRawFUCKmnc+DAk13XoHPgAOa91iwIwo7Jvr4WrZR8VqDL1+uTNEwwGJqJyXZvq++m8liXQiDbvQ2JY/EhINBVKfls44r9z9DcFlc1uOPqBdU2xeJaQnX+dn23YI+lOgbV+dtYkphTxeBObouran+xuIJxIxY1MQubYnHkWBi58mSBEVgYuYI4FzKihnGjv1hcUQBTuyggYRMyaCEQ5fMsjI6zVLyGRA5L0kfPT1IkciwVr7EwOo7Ltwrei6ldBHBDDGlXfuFWcKvvNju3NQ0hiIg0Xm6Eu6MTtO/tpanrxXqhXjfIDEKo1+3IUZ65yW8ffULwacjGsVtO/fxqNf/x9sXjpgcLl/Xw3KU1I5yJRBHEW6NZNEPjmKRUYvrESRYnphCniHOIav1xDnHK4sQU0ydOUiuVzGUy3gFGOHN47tLawcJlffabheei3XoeGtbno+V/Fn+a/gEP+Wc6iPfj8AAAAABJRU5ErkJggg==",
}

def apply_dark_theme(win):
    s = ttk.Style(win)
    s.theme_use("clam")  # the only built-in theme that honours custom colours everywhere
    win.configure(bg=BG)

    s.configure(".", background=BG, foreground=FG, fieldbackground=FIELD, bordercolor=BORDER,
                lightcolor=BORDER, darkcolor=BORDER, troughcolor=SURFACE, focuscolor=ACCENT,
                selectbackground=ACCENT, selectforeground="#ffffff", insertcolor=FG,
                arrowcolor=FG, font=FONT)
    s.map(".", foreground=[("disabled", DISABLED)])

    s.configure("TLabel", background=BG, foreground=FG)
    s.configure("Muted.TLabel", foreground=MUTED)
    s.configure("Title.TLabel", font=FONT_TITLE)
    s.configure("TLabelframe", background=BG, bordercolor=BG, lightcolor=BG, darkcolor=BG,
                relief="flat", borderwidth=0)
    s.configure("TLabelframe.Label", background=BG, foreground=MUTED, font=FONT_BOLD)

    # Buttons: the clam focus ring (focuscolor) marks keyboard focus; the edge marks the button itself
    s.configure("TButton", background=BUTTON, foreground=FG, padding=(14, 6), relief="flat",
                bordercolor=BUTTON_EDGE, lightcolor=BUTTON, darkcolor=BUTTON, focusthickness=1)
    s.map("TButton",
          background=[("disabled", BG), ("pressed", BORDER), ("active", HOVER)],
          bordercolor=[("disabled", BORDER), ("focus", ACCENT)],
          lightcolor=[("disabled", BG), ("active", HOVER)],
          darkcolor=[("disabled", BG), ("active", HOVER)])
    s.configure("Accent.TButton", background=PRIMARY, foreground="#ffffff", font=FONT_BOLD,
                padding=(30, 9), bordercolor=PRIMARY, lightcolor=PRIMARY, darkcolor=PRIMARY,
                focuscolor="#ffffff")
    primary = [("disabled", SURFACE), ("pressed", PRIMARY_PRESSED), ("active", PRIMARY_HOVER)]
    s.map("Accent.TButton", background=primary, lightcolor=primary, darkcolor=primary,
          bordercolor=[("disabled", BORDER), ("focus", "#ffffff"), ("pressed", PRIMARY_PRESSED),
                       ("active", PRIMARY_HOVER)],
          foreground=[("disabled", DISABLED)])
    # Quiet text-only buttons (Clear log, Show, the log toggle)
    for name, bg in (("Link.TButton", BG), ("Tab.Link.TButton", SURFACE)):
        s.configure(name, background=bg, foreground=MUTED, padding=(6, 2), relief="flat",
                    bordercolor=bg, lightcolor=bg, darkcolor=bg)
        s.map(name, foreground=[("active", FG)], background=[("active", bg), ("pressed", bg)],
              bordercolor=[("focus", ACCENT)], lightcolor=[("active", bg)], darkcolor=[("active", bg)])
    s.configure("Header.Link.TButton", foreground=FG, font=FONT_BOLD, padding=(0, 2))
    s.configure("Accent.Link.TButton", foreground=ACCENT)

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
    win.option_add("*TCombobox*Listbox.selectForeground", "#ffffff")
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
    s.configure("Tab.TLabelframe.Label", background=SURFACE, foreground=MUTED, font=FONT_BOLD)
    s.configure("Tab.TLabelframe", bordercolor=SURFACE, lightcolor=SURFACE, darkcolor=SURFACE,
                relief="flat", borderwidth=0)
    s.configure("Tab.Muted.TLabel", foreground=MUTED)
    for w in ("Tab.TCheckbutton", "Tab.TRadiobutton"):
        s.map(w, background=[("active", SURFACE)])

    s.configure("Horizontal.TProgressbar", troughcolor=SURFACE, background=ACCENT, bordercolor=SURFACE,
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
                selectforeground="#ffffff", relief="flat", borderwidth=0, highlightthickness=1,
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
        mark = tk.Canvas(header, width=int(30 * self.scale), height=int(30 * self.scale),
                         background=BG, highlightthickness=0)
        self._draw_mark(mark, int(30 * self.scale))
        mark.pack(side="left", padx=(0, 10))
        ttk.Label(header, text="yt-dlp downloader", style="Title.TLabel").pack(side="left")
        ttk.Label(header, text="Paste links, pick options, download.", style="Muted.TLabel").pack(
            side="left", padx=(14, 0), pady=(6, 0))
        ttk.Checkbutton(header, text="Advanced mode", variable=self.v["advanced_mode"], style="Switch.TCheckbutton",
                        command=self._apply_mode).pack(side="right", pady=(4, 0))
        ttk.Button(header, text="Settings", style="Link.TButton", command=self._open_settings).pack(
            side="right", padx=(0, 14), pady=(4, 0))
        self.adv_show = ttk.Button(header, text="Show", style="Accent.Link.TButton",
                                   command=lambda: (self.v["advanced_mode"].set(True), self._apply_mode()))
        self.adv_note = ttk.Label(header, style="Muted.TLabel")
        self.upd_btn = ttk.Button(header, style="Accent.Link.TButton", command=self._upd_clicked)

        self.notices = ttk.Frame(self)  # holds the banner and the first-start question; empty = zero height
        self.notices.pack(fill="x", padx=16)
        self.banner = tk.Frame(self.notices, background=SURFACE, highlightthickness=1, highlightbackground=LOG_ERR)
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
        style_text(self.cmd_preview, font=MONO, foreground=LOG_INFO)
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

    @staticmethod
    def _draw_mark(c, size):
        """App mark: rounded red square with a white download arrow (matches icon.ico)."""
        r, s = size * 0.22, size - 1
        c.create_polygon(r, 0, s - r, 0, s, 0, s, r, s, s - r, s, s, s - r, s, r, s, 0, s, 0, s - r, 0, r, 0, 0,
                         smooth=True, fill=PRIMARY, outline=PRIMARY)
        w = max(2, size // 11)
        c.create_line(size / 2, size * 0.2, size / 2, size * 0.62, fill="white", width=w, capstyle="round")
        c.create_line(size * 0.32, size * 0.46, size / 2, size * 0.64, size * 0.68, size * 0.46,
                      fill="white", width=w, capstyle="round", joinstyle="round")
        c.create_line(size * 0.28, size * 0.8, size * 0.72, size * 0.8, fill="white", width=w, capstyle="round")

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
        ttk.Button(upd, text="Check now", command=lambda: self._check_updates(True)).pack(side="left", padx=(16, 0))
        ttk.Label(upd, text=f"yt-dlp GUI {APP_VERSION}", style="Tab.Muted.TLabel").pack(side="left", padx=(12, 0))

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
            label.configure(text="Installed" if ok else "Missing", foreground=LOG_OK if ok else LOG_ERR)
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
            tag = github_json(f"repos/{APP_REPO}/releases/latest")["tag_name"]
            if version_tuple(tag) > version_tuple(APP_VERSION):
                self.q.put(("appupdate", tag))
                self.q.put(("line", f"yt-dlp GUI {tag} is available (you have {APP_VERSION})."))
                if not manual and app_update_mode() and self.v["auto_update"].get():
                    try:  # automatic updates install the app too (a script is replaced; Windows stages it)
                        self._install_app_update(tag)
                        self.q.put(("appupdated", tag))
                    except (OSError, ValueError, KeyError, zipfile.BadZipFile) as e:
                        self.q.put(("err", f"Could not update yt-dlp GUI: {e}"))
            elif manual:
                self.q.put(("line", f"yt-dlp GUI {APP_VERSION} is the latest version."))
        except (OSError, ValueError, KeyError) as e:
            self.q.put(("err", f"Could not check for a new yt-dlp GUI: {e}"))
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
        if time.time() - last >= UPDATE_INTERVAL:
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
        self.upd_btn.configure(text=f"Update to {tag}" if can else f"yt-dlp GUI {tag} is available")
        self.upd_btn.pack(side="right", padx=(0, 16), pady=(4, 0))

    def _open_releases(self):
        webbrowser.open(f"https://github.com/{APP_REPO}/releases/latest")

    def _upd_clicked(self):
        """Update in place where we can; otherwise send the user to the release page."""
        tag = getattr(self, "new_tag", None)
        if getattr(self, "staged_update", None):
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
            self.q.put(("err", f"Could not update yt-dlp GUI: {e}"))
            self.q.put(("done", 1))

    def _get_bytes(self, url, limit=300 << 20):
        req = urllib.request.Request(url, headers={"User-Agent": "yt-dlp-gui"})
        with urllib.request.urlopen(req, timeout=60) as r:
            data = r.read(limit + 1)
        if len(data) > limit:
            raise ValueError("download is larger than expected")
        return data

    def _install_app_update(self, tag):
        """Fetch release `tag` and put it in place (a script) or stage it for the next restart (Windows)."""
        mode = app_update_mode()
        rel = github_json(f"repos/{APP_REPO}/releases/tags/{tag}")
        self.q.put(("line", f"Downloading yt-dlp GUI {tag}"))
        if mode == "script":
            src = self._get_bytes(f"https://raw.githubusercontent.com/{APP_REPO}/{tag}/yt_dlp_gui.pyw", 5 << 20)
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
        assets = {a["name"]: a["browser_download_url"] for a in rel.get("assets", [])}
        zname = next((n for n in assets if n.lower().endswith(".zip") and "win" in n.lower()), None)
        if not zname or "SHA256SUMS.txt" not in assets:
            raise ValueError("this release has no Windows build with checksums")
        sums = self._get_bytes(assets["SHA256SUMS.txt"], 1 << 20).decode("utf-8", "replace")
        want = next((ln.split()[0].lower() for ln in sums.splitlines()
                     if ln.split() and ln.split()[-1].lstrip("*") == zname), None)
        if not want:
            raise ValueError("no checksum is listed for the download")
        blob = self._get_bytes(assets[zname])
        import hashlib
        if hashlib.sha256(blob).hexdigest() != want:
            raise ValueError("the download does not match its checksum")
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

    def _app_updated(self, tag):
        if app_update_mode() == "zip":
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
        self.queue_title = ttk.Label(head, text="Queue", font=FONT_BOLD, style="Muted.TLabel")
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
        max_h = int(190 * self.scale)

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
        row = ttk.Frame(self.queue_rows, padding=(0, 5))
        row.columnconfigure(1, weight=1)
        thumb = tk.Label(row, background=BG, borderwidth=0)  # gridded once a thumbnail arrives
        title = ttk.Label(row, text=self._short(url), anchor="w", width=1)
        title.grid(row=0, column=1, sticky="ew")
        status = ttk.Label(row, text="Waiting", style="Muted.TLabel", anchor="e")
        status.grid(row=0, column=2, padx=(10, 2))
        item = {"url": url, "state": "queued", "title": url, "row": row, "label": title, "status": status,
                "n": self._item_count, "thumb": thumb, "cancelled": False, "prefix": "", "proc": None}
        retry = ttk.Button(row, text="Retry", style="Accent.Link.TButton", command=lambda it=item: self._retry(it))
        item["retry"] = retry  # shown only for failed or stopped rows
        btn = ttk.Button(row, text="\u2715", style="Link.TButton", width=3,
                         command=lambda it=item: self._dismiss(it))
        btn.grid(row=0, column=4)
        slot = tk.Frame(row, height=max(5, int(6 * self.scale)), background=FIELD)  # clam ignores thickness
        slot.grid(row=1, column=0, columnspan=5, sticky="ew", pady=(5, 0))
        bar = tk.Frame(slot, background=ACCENT)  # the fill; its width is the percentage
        item["bar"] = bar
        item["btn"] = btn
        row.pack(fill="x")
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
            colour = {"done": LOG_OK, "failed": LOG_ERR, "stopped": MUTED}.get(state, MUTED)
            item["status"].configure(foreground=colour)
            item["btn"].configure(text="\u2715")
            item["bar"].configure(background={"done": LOG_OK, "failed": LOG_ERR}.get(state, ACCENT))
            if state in ("failed", "stopped"):
                item["retry"].grid(row=0, column=3)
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
            item["thumb"].grid(row=0, column=0, padx=(0, 10))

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
