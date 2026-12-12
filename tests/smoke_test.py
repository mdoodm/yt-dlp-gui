"""Smoke test for yt_dlp_gui.pyw on Windows and Linux (stdlib only). Run: python tests/smoke_test.py
On Linux without a display, run it under xvfb-run."""
import importlib.machinery
import importlib.util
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


loader = importlib.machinery.SourceFileLoader("g", os.path.join(ROOT, "yt_dlp_gui.pyw"))
spec = importlib.util.spec_from_loader("g", loader)
g = importlib.util.module_from_spec(spec)
sys.modules["g"] = g
loader.exec_module(g)

tmp = tempfile.mkdtemp(prefix="ytgui-test-")
g.SETTINGS_FILE = os.path.join(tmp, "cfg", "settings.json")
g.App._maybe_auto_update = lambda self: None
g.App._ask_auto_update = lambda self: None
g.App._dialog = lambda self, *a, **k: True
g.App._check_clipboard = lambda self: None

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
    app = g.App()
    check("App constructs", True)
    app.update()

    if sys.platform == "win32":
        check("WINDOWS is True and EXE == '.exe'", g.WINDOWS is True and g.EXE == ".exe", f"{g.WINDOWS!r} {g.EXE!r}")
    else:
        check("WINDOWS is False and EXE == ''", g.WINDOWS is False and g.EXE == "", f"{g.WINDOWS!r} {g.EXE!r}")

    c = g.COMPONENTS
    if sys.platform == "win32":
        check("COMPONENTS urls are the Windows ones",
              c["yt-dlp"]["url"].endswith("yt-dlp.exe") and c["ffmpeg"]["url"].endswith("win64-gpl.zip")
              and c["Deno"]["url"].endswith("pc-windows-msvc.zip"), repr({k: v["url"] for k, v in c.items()}))

    import base64
    sig = base64.b64decode(TV_SIG)
    check("Signature: valid one is accepted", g.verify_release_signature(TV_MSG, sig, TV_PUB))
    check("Signature: changed file is refused", not g.verify_release_signature(TV_MSG.replace(b"abc", b"abd"), sig, TV_PUB))
    bad = bytearray(sig); bad[-1] ^= 1
    check("Signature: changed signature is refused", not g.verify_release_signature(TV_MSG, bytes(bad), TV_PUB))
    check("Signature: garbage is refused", not g.verify_release_signature(TV_MSG, b"\x30\x00", TV_PUB))
    if g.RELEASE_PUBKEY:
        check("Release key decodes to a P-256 point", base64.b64decode(g.RELEASE_PUBKEY)[-65] == 4)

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
        app._on_close()
        time.sleep(0.2)
        app2 = g.App()
        app2.update()
        states = [i["state"] for i in app2.items]
        check("Restored rows after restart", states == ["done", "failed", "done"], repr(states))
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
