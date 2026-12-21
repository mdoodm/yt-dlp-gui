"""Option lists, defaults and the settings file."""
import json
import os
import re
from pathlib import Path

from . import config
from .config import DEFAULT_FREQUENCY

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
THEMES = ["Dark", "Light"]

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
    "clean_links": True,
    # Appearance
    "theme": THEMES[0],
}
# Remembered across "Reset all options", which only covers the download options
PERSISTENT_KEYS = ("advanced_mode", "log_open", "auto_update", "auto_update_asked", "last_update_check", "update_frequency",
                   "parallel", "thumbnails", "notify", "watch_clipboard", "clean_links", "theme")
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


def load_settings():
    try:
        with open(config.SETTINGS_FILE, encoding="utf-8") as fh:
            return json.load(fh)
    except (OSError, ValueError):
        return {}


def save_settings(data):
    """Write the settings (minus secrets). Raises OSError if the file can't be written."""
    data = {k: v for k, v in data.items() if k not in SECRET_KEYS}
    os.makedirs(os.path.dirname(config.SETTINGS_FILE), exist_ok=True)
    with open(config.SETTINGS_FILE, "w", encoding="utf-8") as fh:
        json.dump(data, fh, indent=2)


def queue_file():
    return os.path.join(os.path.dirname(config.SETTINGS_FILE), "queue.json")
