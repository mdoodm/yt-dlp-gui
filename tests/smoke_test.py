"""Smoke test for yt_dlp_gui.pyw and the ytdlpgui package on Windows and Linux (stdlib only). Run: python tests/smoke_test.py
On Linux without a display, run it under xvfb-run."""
import io
import re
import zipfile
import os
import sys
import tempfile
import time
import traceback
import urllib.request
from tkinter import ttk

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
FAILS = []


def check(name, ok, detail=""):
    print(("PASS" if ok else "FAIL") + f": {name}" + (f"  [{detail}]" if detail and not ok else ""), flush=True)
    if not ok:
        FAILS.append(name)


def guard(name):
    def deco(fn):
        def run(*a, **k):
            try:
                return fn(*a, **k)
            except Exception:
                check(name, False, traceback.format_exc())
        return run
    return deco


sys.path.insert(0, ROOT)
from ytdlpgui import app as gapp, config, settings, theme, tools, updater  # noqa: E402

tmp = tempfile.mkdtemp(prefix="ytgui-test-")
config.SETTINGS_FILE = os.path.join(tmp, "cfg", "settings.json")
gapp.App._maybe_auto_update = lambda self: None
gapp.App._ask_auto_update = lambda self: None
gapp.App._dialog = lambda self, *a, **k: True
gapp.App._check_clipboard = lambda self: None

# Signature test vector: a throwaway P-256 key (not the release key) and a signature made with
# `openssl dgst -sha256 -sign` over the message below.
TV_PUB = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE7pXhch9QafvqZfS152XSs3ikdpkLf6/kI+rB+f3wqKerWTlY11WWViN4b2YBQQYLISpbkSRFgt6G09Pc33jugA=="
TV_SIG = "MEYCIQD8+goYF734N5j7XPKRLWBURkaVN7eKEzFWUcxJEjh1DwIhAI/I6KAPlafYze5PxemSo/HUD9cYa28jx4R7f3Tz0rQT"
TV_MSG = b"abc123  example.zip\n"


def pump(app, secs):
    end = time.time() + secs
    while time.time() < end:
        app.update()
        time.sleep(0.02)


def reachable(url):
    last = None
    for method in ("HEAD", "GET"):
        try:
            req = urllib.request.Request(url, method=method, headers={"User-Agent": "smoke-test"})
            with urllib.request.urlopen(req, timeout=30) as r:
                if method == "GET":
                    r.read(16)
                return True, r.status
        except Exception as e:
            last = repr(e)
    return False, last


def source_zip(extra=None, replace=None):
    """yt-dlp-GUI-source.zip as release.sh makes it (the launcher and ytdlpgui/), plus test tampering."""
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("ytdlpgui/", b"")
        for name in ["yt_dlp_gui.pyw"] + ["ytdlpgui/" + f for f in sorted(os.listdir(os.path.join(ROOT, "ytdlpgui")))
                                          if f.endswith(".py")]:
            with open(os.path.join(ROOT, *name.split("/")), "rb") as fh:
                data = fh.read()
            z.writestr(name, (replace or {}).get(name, data))
        for name, data in (extra or {}).items():
            z.writestr(name, data)
    return buf.getvalue()


def run_queue(app, timeout=60):
    app._download()
    mx = 0
    end = time.time() + timeout
    while time.time() < end:
        app.update()
        mx = max(mx, len(app.running))
        if not app.running and not any(i["state"] == "queued" for i in app.items):
            break
        time.sleep(0.02)
    pump(app, 0.5)
    return mx


def main():
    app = gapp.App()
    check("App constructs", True)
    app.update()

    if sys.platform == "win32":
        check("WINDOWS is True and EXE == '.exe'", config.WINDOWS is True and config.EXE == ".exe", f"{config.WINDOWS!r} {config.EXE!r}")
    else:
        check("WINDOWS is False and EXE == ''", config.WINDOWS is False and config.EXE == "", f"{config.WINDOWS!r} {config.EXE!r}")

    c = tools.COMPONENTS
    if sys.platform == "win32":
        check("COMPONENTS urls are the Windows ones",
              c["yt-dlp"]["url"].endswith("yt-dlp.exe") and c["ffmpeg"]["url"].endswith("win64-gpl.zip")
              and c["Deno"]["url"].endswith("pc-windows-msvc.zip"), repr({k: v["url"] for k, v in c.items()}))

    import base64
    sig = base64.b64decode(TV_SIG)
    check("Signature: valid one is accepted", updater.verify_release_signature(TV_MSG, sig, TV_PUB))
    check("Signature: changed file is refused", not updater.verify_release_signature(TV_MSG.replace(b"abc", b"abd"), sig, TV_PUB))
    bad = bytearray(sig); bad[-1] ^= 1
    check("Signature: changed signature is refused", not updater.verify_release_signature(TV_MSG, bytes(bad), TV_PUB))
    check("Signature: garbage is refused", not updater.verify_release_signature(TV_MSG, b"\x30\x00", TV_PUB))
    if config.RELEASE_PUBKEY:
        check("Release key decodes to a P-256 point", base64.b64decode(config.RELEASE_PUBKEY)[-65] == 4)

    @guard("Launcher and package versions match")
    def t_versions():
        with open(os.path.join(ROOT, "yt_dlp_gui.pyw"), encoding="utf-8") as fh:
            m = re.search(r'^APP_VERSION = "(.*)"', fh.read(), re.M)
        check("Launcher APP_VERSION matches ytdlpgui/config.py", m and m.group(1) == config.APP_VERSION,
              f"{m and m.group(1)!r} vs {config.APP_VERSION!r}")
    t_versions()

    @guard("Source zip update")
    def t_source_zip():
        ver = config.APP_VERSION
        dest = os.path.join(tmp, "srcinstall")
        os.makedirs(os.path.join(dest, "ytdlpgui"))
        launcher = os.path.join(dest, "yt_dlp_gui.pyw")
        with open(launcher, "w") as fh:
            fh.write("# old launcher\n")
        with open(os.path.join(dest, "ytdlpgui", "old_only.py"), "w") as fh:
            fh.write("# old package\n")

        def refused(blob, why):
            try:
                updater.install_source_zip(blob, ver, launcher)
            except ValueError:
                untouched = open(launcher).read() == "# old launcher\n" and \
                    os.path.isfile(os.path.join(dest, "ytdlpgui", "old_only.py"))
                check(f"Source zip: {why} is refused, install untouched", untouched)
                return
            check(f"Source zip: {why} is refused", False, "it was installed")
        refused(source_zip(extra={"../evil.py": b"x = 1\n"}), "'..' entry")
        refused(source_zip(extra={"/abs.py": b"x = 1\n"}), "absolute path")
        refused(source_zip(extra={"other/thing.py": b"x = 1\n"}), "unexpected top-level name")
        refused(source_zip(replace={"ytdlpgui/app.py": b"def broken(:\n"}), "invalid Python")
        try:
            updater.install_source_zip(source_zip(), "0.0.1", launcher)
            check("Source zip: wrong version is refused", False)
        except ValueError:
            check("Source zip: wrong version is refused", True)

        updater.install_source_zip(source_zip(), ver, launcher)
        same = all(open(os.path.join(dest, *n.split("/")), "rb").read() == open(os.path.join(ROOT, *n.split("/")), "rb").read()
                   for n in ["yt_dlp_gui.pyw", "ytdlpgui/config.py", "ytdlpgui/app.py"])
        check("Source zip: good zip installs launcher and package", same)
        check("Source zip: previous copies kept as .bak",
              os.path.isfile(launcher + ".bak") and os.path.isfile(os.path.join(dest, "ytdlpgui.bak", "old_only.py")))
        check("Source zip: no leftover temp folder",
              not [n for n in os.listdir(dest) if n.startswith(".ytdlpgui-update-")], repr(os.listdir(dest)))
    t_source_zip()

    for name, comp in c.items():
        ok, info = reachable(comp["url"])
        check(f"COMPONENTS url reachable: {name}", ok, info)

    @guard("Ctrl+A selects all in links Text")
    def t_text():
        app.urls.delete("1.0", "end")
        app.urls.insert("1.0", "https://example.com/a\nhttps://example.com/b")
        app.urls.focus_force()
        app.update()
        app.urls.event_generate("<Control-a>")
        app.update()
        sel = app.urls.tag_ranges("sel")
        got = app.urls.get(*sel) if sel else ""
        check("Ctrl+A selects all in links Text", got != "" and got.strip() == app.urls.get("1.0", "end").strip(),
              repr(got))
        app.urls.delete("1.0", "end")
    t_text()

    @guard("Ctrl+A selects all in ttk Entry")
    def t_entry():
        e = ttk.Entry(app)
        e.pack()
        e.insert(0, "hello world")
        app.update()
        e.focus_force()
        app.update()
        if app.focus_get() is not e:  # simulated keys only reach a focused widget; CI desktops can refuse focus
            print("SKIP: Ctrl+A selects all in ttk Entry  [the window could not take keyboard focus]", flush=True)
            e.destroy()
            return
        e.event_generate("<Control-a>")
        app.update()
        check("Ctrl+A selects all in ttk Entry", bool(e.selection_present()) and e.selection_get() == "hello world",
              "selection_present=%s" % e.selection_present())
        e.destroy()
    t_entry()

    @guard("Settings window opens")
    def t_settings():
        app._open_settings()
        app.update()
        win = app.settings_win
        check("Settings window opens", win.winfo_exists() and win.state() != "withdrawn", win.state())
        win.withdraw()
        app.update()
    t_settings()

    @guard("Theme switch")
    def t_theme():
        check("Theme defaults to Dark", app.v["theme"].get() == "Dark" and theme.C.name == "Dark",
              f"{app.v['theme'].get()} {theme.C.name}")
        app._open_settings()
        app.update()
        app.v["theme"].set("Light")
        app.update()
        check("Switching to Light applies the palette", theme.C.name == "Light" and app.cget("bg") == theme.LIGHT["BG"]
              and app.urls.cget("background") == theme.LIGHT["FIELD"], f"{theme.C.name} {app.cget('bg')}")
        check("Theme setting round-trips through settings.json", settings.load_settings().get("theme") == "Light")
        low = [(fg, bg, round(theme.contrast(theme.LIGHT[fg], theme.LIGHT[bg]), 2))
               for fg in ("FG", "MUTED", "ACCENT", "GREEN", "YELLOW", "RED")
               for bg in ("BG", "PANEL", "SURFACE", "FIELD")
               if theme.contrast(theme.LIGHT[fg], theme.LIGHT[bg]) < 4.5]
        low += [("ON_ACCENT", "ACCENT", 0)] if theme.contrast(theme.LIGHT["ON_ACCENT"], theme.LIGHT["ACCENT"]) < 4.5 else []
        check("Light text colours reach 4.5:1", not low, repr(low))
        app.v["theme"].set("Dark")
        app.update()
        check("Switching back to Dark applies the palette", theme.C.name == "Dark" and app.cget("bg") == theme.DARK["BG"])
        app.settings_win.withdraw()
        app.update()
    t_theme()

    # fake yt-dlp
    fake_dir = os.path.join(tmp, "fake")
    os.makedirs(fake_dir)
    if sys.platform == "win32":
        bat = os.path.join(fake_dir, "yt-dlp.bat")
        with open(bat, "w") as fh:
            fh.write('@echo off\r\n"%s" "%s" %%*\r\n' % (sys.executable, os.path.join(HERE, "fake_ytdlp.py")))
    else:
        bat = os.path.join(fake_dir, "yt-dlp")
        with open(bat, "w") as fh:
            fh.write('#!/bin/sh\nexec "%s" "%s" "$@"\n' % (sys.executable, os.path.join(HERE, "fake_ytdlp.py")))
        os.chmod(bat, 0o755)
    out_dir = os.path.join(tmp, "out")
    app.v["ytdlp_path"].set(bat)
    app.v["output_dir"].set(out_dir)
    app.v["parallel"].set("1")

    @guard("Queue end to end")
    def t_queue():
        app.urls.delete("1.0", "end")
        app.urls.insert("1.0", "https://example.com/watch?v=ok1\nhttps://example.com/watch?v=fail123\n"
                               "https://example.com/watch?v=ok2")
        run_queue(app)
        states = [i["state"] for i in app.items]
        check("Queue states are done/failed/done", states == ["done", "failed", "done"], repr(states))
        st = app.items[1]["status"].cget("text") if len(app.items) > 1 else ""
        check("Failed item status mentions 'Video unavailable'", "Video unavailable" in st, repr(st))
        t = app.items[0]["title"]
        check("Done item title parsed from Destination", t == "Great Video", repr(t))
    t_queue()

    @guard("Queue survives restart")
    def t_restart():
        app.v["theme"].set("Light")
        app.update()
        app._on_close()
        time.sleep(0.2)
        app2 = gapp.App()
        app2.update()
        states = [i["state"] for i in app2.items]
        check("Restored rows after restart", states == ["done", "failed", "done"], repr(states))
        check("Light theme restored after restart", app2.v["theme"].get() == "Light" and theme.C.name == "Light")
        app2.v["theme"].set("Dark")
        app2.update()
        app2.v["ytdlp_path"].set(bat)
        app2.v["output_dir"].set(out_dir)
        return app2
    app2 = t_restart()

    @guard("Parallel downloads")
    def t_parallel():
        a = app2
        a.v["parallel"].set("2")
        a.update()
        a.urls.delete("1.0", "end")
        a.urls.insert("1.0", "\n".join(f"https://example.com/watch?v=p{i}" for i in range(4)))
        mx = run_queue(a)
        done = sum(i["state"] == "done" for i in a.items)
        check("parallel=2 runs two at once", mx == 2, f"max running={mx}")
        check("parallel run completes all", done >= 6, f"done={done}")
    if app2:
        t_parallel()
        try:
            app2._on_close()
        except Exception:
            pass

    print("\n%d check(s) failed" % len(FAILS) if FAILS else "\nAll checks passed")
    return 1 if FAILS else 0


if __name__ == "__main__":
    try:
        rc = main()
    except Exception:
        traceback.print_exc()
        rc = 1
    sys.stdout.flush()
    os._exit(rc)
