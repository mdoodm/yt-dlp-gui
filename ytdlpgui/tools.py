"""yt-dlp, ffmpeg and Deno: where they live, which release is installed, fetching and updating them."""
import json
import os
import shutil
import tarfile
import urllib.request
import zipfile
from datetime import datetime, timezone

from .config import APP_DIR, ARM, BUNDLE_DIR, DATA_DIR, EXE, FROZEN, WINDOWS
from .osutil import make_executable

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


def age_days(iso_stamp):
    then = datetime.fromisoformat(iso_stamp.replace("Z", "+00:00"))
    return (datetime.now(timezone.utc) - then).days


def tool_env():
    """The environment for yt-dlp: our bin folders first on PATH, so it finds the installed ffmpeg and Deno."""
    return dict(os.environ, PYTHONIOENCODING="utf-8", PYTHONUTF8="1",
                PATH=os.pathsep.join(tool_dirs() + [os.environ.get("PATH", "")]))


class ToolsMixin:
    """App methods that install components (run on a worker thread, reporting through self.q)."""

    @staticmethod
    def _tool_env():
        return tool_env()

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
                make_executable(dest)
                self.q.put(("line", f"Installed {dest}"))
        finally:
            if os.path.exists(tmp):
                os.remove(tmp)
        try:  # remember which release this is, so later checks know whether it is current
            save_version(name, stamp or latest_stamp(name))
        except (OSError, ValueError, KeyError):
            pass

    def _install_file(self, src, base):
        dest = os.path.join(TOOLS_DIR, base)
        with open(dest + ".new", "wb") as dst:
            shutil.copyfileobj(src, dst)
        make_executable(dest + ".new")
        os.replace(dest + ".new", dest)
        self.q.put(("line", f"Installed {dest}"))
