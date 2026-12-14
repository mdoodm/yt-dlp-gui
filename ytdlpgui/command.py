"""Building the yt-dlp command line from the options, and parsing what yt-dlp prints."""
import re
import shlex
import subprocess

from .config import FLATPAK, WINDOWS
from .settings import SB_CATEGORIES, SECRET_FLAGS, SUB_FORMATS, TEMPLATES, first_token

PROGRESS_RE = re.compile(r"^\[download\]\s+(\d+(?:\.\d+)?)%")
LINK_RE = re.compile(r"https?://[^\s<>\"']+")
DEST_RE = re.compile(r"^\[(?:download|Merger|ExtractAudio)\][^\n]*?(?:Destination: |into \")(.+?)\"?$")
ITEM_RE = re.compile(r"^\[download\] Downloading (?:item|video) (\d+) of (\d+)")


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


def common_args(val):
    """Options that also apply to listing formats (auth, network, tools). `val(key)` reads an option."""
    a = []
    if val("ffmpeg_path"):
        a += ["--ffmpeg-location", val("ffmpeg_path")]
    if val("proxy"):
        a += ["--proxy", val("proxy")]
    if val("cookies_browser") not in ("", "None") and not FLATPAK:
        a += ["--cookies-from-browser", val("cookies_browser")]
    if val("cookies_file"):
        a += ["--cookies", val("cookies_file")]
    for key, flag in (("username", "-u"), ("password", "-p"), ("twofactor", "-2"),
                      ("video_password", "--video-password")):
        if val(key):
            a += [flag, val(key)]
    if val("use_netrc"):
        a.append("--netrc")
    return a


def extra_args(val):
    raw = val("extra_args")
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


def download_args(val):
    a = ["-P", val("output_dir") or ".", "-o", val("template") or TEMPLATES[0]]
    if val("restrict_filenames"):
        a.append("--restrict-filenames")
    if val("no_overwrites"):
        a.append("--no-overwrites")
    if val("no_mtime"):
        a.append("--no-mtime")

    mode = val("mode")
    if mode == "video":
        h = val("max_height")
        if h and h != "Best":
            a += ["-f", f"bv*[height<={h}]+ba/b[height<={h}]"]
        else:
            a += ["-f", "bv*+ba/b"]
        if val("prefer_compat"):
            a += ["-S", "vcodec:h264,res,acodec:m4a"]
        if val("container") not in ("", "Any"):
            a += ["--merge-output-format", val("container")]
    elif mode == "audio":
        a += ["-f", "ba/b", "-x", "--audio-format", val("audio_format")]
        q = first_token(val("audio_quality"))
        if q:
            a += ["--audio-quality", q]
    elif val("custom_format"):
        a += ["-f", val("custom_format")]

    if val("sections"):
        a += ["--download-sections", val("sections")]
    if val("split_chapters"):
        a.append("--split-chapters")

    if val("write_subs"):
        a.append("--write-subs")
    if val("auto_subs"):
        a.append("--write-auto-subs")
    if val("embed_subs"):
        a.append("--embed-subs")
    if (val("write_subs") or val("auto_subs") or val("embed_subs")) \
            and val("sub_langs"):
        a += ["--sub-langs", val("sub_langs")]
    if val("sub_format") in SUB_FORMATS[1:]:
        a += ["--convert-subs", val("sub_format")]

    for key, flag in (("embed_metadata", "--embed-metadata"),
                      ("embed_thumbnail", "--embed-thumbnail"),
                      ("embed_chapters", "--embed-chapters"),
                      ("write_thumbnail", "--write-thumbnail"),
                      ("write_description", "--write-description"),
                      ("write_info_json", "--write-info-json")):
        if val(key):
            a.append(flag)

    sb = val("sb_mode")
    cats = [c for c in SB_CATEGORIES if val(f"sb_{c}")]
    if sb != "Off" and cats:
        flag = "--sponsorblock-mark" if sb == "Mark as chapters" else "--sponsorblock-remove"
        a += [flag, ",".join(cats)]

    pm = val("playlist_mode")
    if pm == "Single video only":
        a.append("--no-playlist")
    elif pm == "Whole playlist":
        a.append("--yes-playlist")
    if val("playlist_items"):
        a += ["-I", val("playlist_items")]
    if val("use_archive") and val("archive_file"):
        a += ["--download-archive", val("archive_file")]

    if val("rate_limit"):
        a += ["-r", val("rate_limit")]
    if val("retries") and val("retries") != "10":
        a += ["-R", val("retries")]
    if val("fragments") and val("fragments") != "1":
        a += ["-N", val("fragments")]
    if val("sleep"):
        a += ["--sleep-interval", val("sleep")]

    a += common_args(val)
    a += extra_args(val)
    return a
