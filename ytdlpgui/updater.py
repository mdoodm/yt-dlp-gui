"""The app's own updates: finding the newest release, checking its signed checksums and installing it."""
import io
import os
import platform
import re
import shutil
import stat
import subprocess
import tarfile
import sys
import tempfile
import time
import tkinter as tk
import urllib.request
import webbrowser
import zipfile
from pathlib import Path, PurePosixPath

from . import config
from .config import (APP_DIR, APP_NAME, APP_REPO, APP_VERSION, ARM, DATA_DIR, DEFAULT_FREQUENCY,
                     FFMPEG_MAX_AGE_DAYS, FLATPAK, FROZEN, SOURCE_NAMES, SOURCE_ZIP, UPDATE_FREQUENCIES,
                     WINDOWS)
from .tools import (COMPONENTS, TOOLS_DIR, age_days, github_json, latest_stamp, load_versions,
                    save_version)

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
        der = base64.b64decode(pubkey_b64 if pubkey_b64 is not None else config.RELEASE_PUBKEY)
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
    """How this copy of the app can replace itself: "zip" (Windows folder build), "script" (the .pyw
    launcher and the ytdlpgui folder run from source), "bundle" (Flatpak: a .flatpak file is fetched for
    you to install), or None."""
    if FLATPAK:
        return "bundle"
    if FROZEN:
        return "zip" if WINDOWS and os.access(APP_DIR, os.W_OK) else None
    path = os.path.abspath(sys.argv[0])
    folder = os.path.dirname(path)
    return "script" if (path.endswith((".pyw", ".py")) and os.access(path, os.W_OK) and os.access(folder, os.W_OK)
                        and os.path.isdir(os.path.join(folder, "ytdlpgui"))) else None


def system_label():
    """What this copy is running on, as used for choosing which update to fetch."""
    arch = platform.machine().lower() or "unknown"
    kind = "Flatpak" if FLATPAK else "Windows exe" if (WINDOWS and FROZEN) else "Windows" if WINDOWS else "Linux"
    return f"{kind} ({arch})"


# ---- Source updates: yt-dlp-GUI-source.zip holds the launcher and the ytdlpgui package ----
_REQUIRED = ("yt_dlp_gui.pyw", "ytdlpgui/__init__.py", "ytdlpgui/config.py", "ytdlpgui/app.py")


def read_source_zip(blob, version, limit=20 << 20):
    """The files of a source zip as {relative path: bytes}, after checking that it is safe and complete.

    Refuses absolute paths, "..", links, anything outside yt_dlp_gui.pyw and ytdlpgui/, Python that
    doesn't compile, and a version other than `version`."""
    files, total = {}, 0
    with zipfile.ZipFile(io.BytesIO(blob)) as z:
        for info in z.infolist():
            name = info.filename
            parts = PurePosixPath(name).parts
            if ("\\" in name or name.startswith("/") or re.match(r"[A-Za-z]:", name) or not parts
                    or any(p in ("..", ".") for p in parts) or stat.S_ISLNK(info.external_attr >> 16)):
                raise ValueError(f"the download contains an unsafe path: {name!r}")
            if parts[0] not in SOURCE_NAMES or (parts[0] == "yt_dlp_gui.pyw" and len(parts) > 1):
                raise ValueError(f"the download contains an unexpected file: {name!r}")
            if info.is_dir():
                continue
            if parts == ("ytdlpgui",):
                raise ValueError("the download contains an unexpected file: 'ytdlpgui'")
            total += info.file_size
            if total > limit:
                raise ValueError("the download is larger than expected")
            files["/".join(parts)] = z.read(info)
    for need in _REQUIRED:
        if need not in files:
            raise ValueError(f"the download is missing {need}")
    for name, data in files.items():
        if name.endswith((".py", ".pyw")):
            try:
                compile(data.decode("utf-8"), name, "exec")  # refuse anything that is not valid Python
            except SyntaxError as e:
                raise ValueError(f"{name} in the download is not valid Python") from e
    line = f'APP_VERSION = "{version}"'.encode()
    if line not in files["ytdlpgui/config.py"] or line not in files["yt_dlp_gui.pyw"]:
        raise ValueError("the downloaded files are not that version")
    return files


def install_source_zip(blob, version, launcher):
    """Replace `launcher` and the ytdlpgui folder beside it with the contents of a source zip.

    Everything is unpacked into a temporary folder next to the app first, so a bad download changes
    nothing. The swap is two renames; if the second fails, the first is undone. The previous copies stay
    behind as yt_dlp_gui.pyw.bak and ytdlpgui.bak."""
    files = read_source_zip(blob, version)
    app_dir = os.path.dirname(os.path.abspath(launcher))
    tmp = tempfile.mkdtemp(prefix=".ytdlpgui-update-", dir=app_dir)
    try:
        for rel, data in files.items():
            dest = os.path.join(tmp, *rel.split("/"))
            os.makedirs(os.path.dirname(dest), exist_ok=True)
            with open(dest, "wb") as fh:
                fh.write(data)
        pkg, new_pkg = os.path.join(app_dir, "ytdlpgui"), os.path.join(tmp, "ytdlpgui")
        old_pkg = pkg + ".bak"
        shutil.rmtree(old_pkg, ignore_errors=True)
        if os.path.exists(old_pkg):
            raise OSError(f"could not remove the old backup {old_pkg}")
        shutil.copy2(launcher, launcher + ".bak")
        had = os.path.isdir(pkg)
        if had:
            os.rename(pkg, old_pkg)
        try:
            os.rename(new_pkg, pkg)
            try:
                os.replace(os.path.join(tmp, "yt_dlp_gui.pyw"), launcher)
            except OSError:
                os.rename(pkg, new_pkg)  # put the new package aside again, then restore the old one
                raise
        except OSError:
            if had and not os.path.exists(pkg):
                os.rename(old_pkg, pkg)
            raise
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


class UpdaterMixin:
    """App methods for update checks: components (see tools) and the app itself."""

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
            if config.RELEASE_PUBKEY:
                raise ValueError("this release has no signed checksums")
            return None
        raw = self._get_bytes(assets["SHA256SUMS.txt"], 1 << 20)
        if config.RELEASE_PUBKEY:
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
            if SOURCE_ZIP not in assets:
                raise ValueError(f"this release has no {SOURCE_ZIP}")
            blob = self._get_bytes(assets[SOURCE_ZIP], 20 << 20)
            if config.RELEASE_PUBKEY or sums is not None:
                self._checked(sums, SOURCE_ZIP, blob)
            path = os.path.abspath(sys.argv[0])
            install_source_zip(blob, tag.lstrip("v"), path)
            self.q.put(("line", f"Replaced {path} and the ytdlpgui folder (previous version kept as .bak)."))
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
        else:  # the new files are already on disk; they run the next time the app opens
            self.new_tag = None
            self.upd_btn.pack_forget()
            self.status.set(f"Updated to {tag}. Reopen the app to use it.")
            self._log(f"yt-dlp GUI {tag} is installed. Reopen the app to use it.", "info")
