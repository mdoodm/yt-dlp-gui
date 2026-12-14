"""Process, notification and file-manager helpers."""
import os
import shutil
import signal
import subprocess
import threading

from .config import APP_NAME, CREATE_NO_WINDOW, WINDOWS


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


def make_executable(path):
    if not WINDOWS:
        os.chmod(path, 0o755)
