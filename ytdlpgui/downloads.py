"""The download queue: one row per link, run by yt-dlp a few at a time."""
import json
import os
import re
import subprocess
import tempfile
import threading
import tkinter as tk
import urllib.request
from tkinter import ttk

from .command import DEST_RE, ITEM_RE, PROGRESS_RE, cmd_text, mask_secrets
from .config import APP_NAME, CREATE_NO_WINDOW, EXE, WINDOWS
from .osutil import desktop_notify, kill_tree
from .settings import queue_file
from .theme import C, paint, state_colour
from .tools import find_tool


class QueueMixin:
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
        self.queue_canvas = tk.Canvas(holder, highlightthickness=0, borderwidth=0, height=1,
                                      yscrollincrement=int(20 * self.scale))
        paint(self.queue_canvas, background="BG")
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
        row = paint(tk.Frame(self.queue_rows, highlightthickness=1),
                    background="PANEL", highlightbackground="RULE", highlightcolor="RULE")
        edge = tk.Frame(row, width=4, background=state_colour("queued"))
        edge.grid(row=0, column=0, rowspan=3, sticky="ns")
        body = ttk.Frame(row, style="Panel.TFrame", padding=(12, 8, 8, 8))
        body.grid(row=0, column=1, rowspan=3, sticky="nsew")
        row.columnconfigure(1, weight=1)
        row.rowconfigure(0, weight=1)
        body.columnconfigure(1, weight=1)
        thumb = paint(tk.Label(body, borderwidth=0), background="PANEL")  # gridded once a thumbnail arrives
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
        slot = paint(tk.Frame(body, height=4), background="RULE")  # clam ignores thickness
        slot.grid(row=2, column=1, columnspan=4, sticky="ew", pady=(7, 0))
        bar = tk.Frame(slot, background=state_colour("queued"))  # the fill; its width is the percentage
        item["bar"] = bar
        item["btn"] = btn
        row.pack(fill="x", pady=(0, 6))
        self.items.append(item)
        if not self.queue_box.winfo_ismapped():
            self.queue_box.pack(fill="x")
        self._update_queue_title()
        self._save_queue()
        return item

    def _colour_item(self, item):
        colour = state_colour(item["state"])
        item["status"].configure(foreground=colour if item["state"] != "queued" else C.MUTED)
        item["edge"].configure(background=colour)
        item["bar"].configure(background=colour)

    def _recolour_queue(self):
        for item in self.items:
            try:
                self._colour_item(item)
            except tk.TclError:
                pass

    @staticmethod
    def _short(text, n=88):
        return text if len(text) <= n else text[:n - 1] + "…"

    def _item_update(self, item, state=None, status=None, title=None, progress=None):
        if state:
            item["state"] = state
            self._colour_item(item)
            item["btn"].configure(text="Stop" if state == "running" else "Remove")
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
        self.queue_title.configure(text="Queue" + (" — " + ", ".join(parts) if parts else ""))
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
        return queue_file()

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
        saved = [d for d in saved if isinstance(d, dict) and isinstance(d.get("url"), str)]
        urls = self._clean_urls([d["url"] for d in saved])  # rows saved before the setting existed
        self._restoring = True
        try:
            for d, url in zip(saved, urls):
                item = self._enqueue(url)
                if d.get("title") == d["url"]:
                    d["title"] = url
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
        self._item_update(item, state="running", status="Starting…")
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

    def _stop_item(self, item):
        item["cancelled"] = True
        kill_tree(item.get("proc"))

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
