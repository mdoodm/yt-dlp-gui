"""YT-DLP GUI by mdoodm - a Tkinter front end for yt-dlp on Windows and Linux.

This file only starts the app; the app itself is the "ytdlpgui" folder next to it, and both are
needed. Windows: double-click this .pyw file to run it without a console window, or build a
standalone .exe with build.bat. Linux: run it with python3 (needs Tk), or install the Flatpak.
"""
import os
import sys

# Same as ytdlpgui/config.py (release.sh sets both). Copies of version 1.3.0 update themselves by
# fetching only this file and look for this line, so it must name the release it belongs to.
APP_VERSION = "1.4.1"
RELEASES = "https://github.com/mdoodm/yt-dlp-gui/releases/latest"

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))


def _missing_package():
    """Explain an update that fetched this launcher without the ytdlpgui folder, then exit."""
    here = os.path.dirname(os.path.abspath(__file__))
    message = (f"YT-DLP GUI {APP_VERSION} is now several files: yt_dlp_gui.pyw and a folder called "
               "\"ytdlpgui\" next to it. The folder is missing from\n\n" + here + "\n\n"
               "This happens when an older version updates itself, because it fetches only "
               "yt_dlp_gui.pyw. Download yt-dlp-GUI-source.zip from the releases page and extract it here"
               + (" (your previous version is still here as yt_dlp_gui.pyw.bak)."
                  if os.path.exists(os.path.join(here, "yt_dlp_gui.pyw.bak")) else ".")
               + "\n\nOpen the releases page now?")
    try:
        import tkinter as tk
        from tkinter import messagebox
        root = tk.Tk()
        root.withdraw()
        if messagebox.askyesno("YT-DLP GUI needs its other files", message, parent=root):
            import webbrowser
            webbrowser.open(RELEASES)
        root.destroy()
    except Exception:  # no display or no Tk: say it on the console instead
        print(message.replace("\n\nOpen the releases page now?", "\n\n" + RELEASES), file=sys.stderr)
    sys.exit(1)


try:
    import ytdlpgui.app  # a plain import, so PyInstaller bundles the package
except ModuleNotFoundError as e:
    if not (e.name or "").startswith("ytdlpgui"):
        raise
    _missing_package()

if __name__ == "__main__":
    ytdlpgui.app.main()
