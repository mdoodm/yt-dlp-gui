"""The main window."""
import importlib.util
import os
import queue
import re
import shlex
import subprocess
import sys
import threading
import tkinter as tk
from pathlib import Path
from tkinter import filedialog, ttk

from . import theme
from .command import LINK_RE, cmd_text, common_args, download_args, extra_args, mask_secrets
from .config import APP_DIR, APP_ID, APP_NAME, BUNDLE_DIR, CREATE_NO_WINDOW, EXE, FLATPAK, FROZEN, WINDOWS
from .downloads import QueueMixin
from .links import clean_link_info, summary as clean_summary
from .settings import (ADVANCED_KEYS, AUDIO_FORMATS, AUDIO_QUALITIES, BROWSERS, CONTAINERS, DEFAULTS, FLAG_RE,
                       PERSISTENT_KEYS, PLAYLIST_MODES, RESOLUTIONS, SB_CATEGORIES, SB_MODES, SIMPLE_TABS,
                       SUB_FORMATS, TEMPLATES, THEMES, load_settings, save_settings)
from .settings_window import SettingsWindowMixin
from .theme import C, apply_theme, paint, style_text, title_bar
from .tools import ToolsMixin, find_tool, seed_bundled_ytdlp
from .updater import UpdaterMixin
from .widgets import WidgetsMixin
from .osutil import kill_tree, open_path


class App(WidgetsMixin, SettingsWindowMixin, QueueMixin, ToolsMixin, UpdaterMixin, tk.Tk):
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
        if self.v["theme"].get() not in THEMES:
            self.v["theme"].set(DEFAULTS["theme"])

        apply_theme(self, self.v["theme"].get())
        self._bind_editing_keys()
        self._build_ui()
        title_bar(self)
        for var in self.v.values():
            var.trace_add("write", lambda *_: self._on_change())
        self.v["theme"].trace_add("write", lambda *_: self._switch_theme())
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

    # ------------------------------------------------------------------ UI
    def _build_ui(self):
        header = ttk.Frame(self, padding=(16, 12, 16, 0))
        header.pack(fill="x")
        ttk.Label(header, text="YT-DLP GUI", style="Word.TLabel").pack(side="left")
        # block cursor: always blinks green, faster while downloads run
        self.cursor = tk.Frame(header, width=max(8, int(10 * self.scale)), height=max(14, int(18 * self.scale)),
                               background=C.MUTED)
        self.cursor.pack(side="left", padx=(3, 0), pady=(6, 0))
        self._cursor_on = True
        self._blink_cursor()
        ttk.Label(header, text="Paste links, pick options, download.", style="Muted.TLabel").pack(
            side="left", padx=(14, 0), pady=(6, 0))
        ttk.Checkbutton(header, text="Advanced mode", variable=self.v["advanced_mode"], style="Switch.TCheckbutton",
                        command=self._apply_mode).pack(side="right", pady=(4, 0))
        ttk.Button(header, text="Settings", style="Settings.TButton", command=self._open_settings).pack(
            side="right", padx=(0, 14), pady=(0, 0))
        self.adv_show = ttk.Button(header, text="Show", style="Accent.Link.TButton",
                                   command=lambda: (self.v["advanced_mode"].set(True), self._apply_mode()))
        self.adv_note = ttk.Label(header, style="Muted.TLabel")
        self.upd_btn = ttk.Button(header, style="Accent.Link.TButton", command=self._upd_clicked)

        self.notices = ttk.Frame(self)  # holds the banner and the first-start question; empty = zero height
        self.notices.pack(fill="x", padx=16)
        self.banner = paint(tk.Frame(self.notices, highlightthickness=1),
                            background="SURFACE", highlightbackground="LOG_WARN")
        self.banner_text = paint(tk.Label(self.banner, font=theme.FONT, anchor="w", justify="left"),
                                 background="SURFACE", foreground="FG")
        self.banner_text.pack(side="left", padx=(14, 10), pady=10)
        ttk.Button(self.banner, text="Install now", style="Accent.TButton",
                   command=self._install_missing).pack(side="right", padx=(0, 12), pady=8)

        self.ask_strip = paint(tk.Frame(self.notices, highlightthickness=1),
                               background="SURFACE", highlightbackground="BORDER")
        ttk.Button(self.ask_strip, text="Not now", width=9,
                   command=lambda: self._answer_auto_update(False)).pack(side="right", padx=(0, 12), pady=8)
        ttk.Button(self.ask_strip, text="Turn on", width=9,
                   command=lambda: self._answer_auto_update(True)).pack(side="right", padx=(0, 6), pady=8)
        paint(tk.Label(self.ask_strip, font=theme.FONT, anchor="w", justify="left",
                       text="Keep yt-dlp, ffmpeg and Deno up to date automatically?"),
              background="SURFACE", foreground="FG").pack(side="left", padx=(14, 10), pady=10)

        self.clip_strip = paint(tk.Frame(self.notices, highlightthickness=1),
                                background="SURFACE", highlightbackground="BORDER")
        ttk.Button(self.clip_strip, text="Dismiss", width=9, command=self._hide_clip).pack(
            side="right", padx=(0, 12), pady=8)
        ttk.Button(self.clip_strip, text="Add link", width=9, command=self._add_clip).pack(
            side="right", padx=(0, 6), pady=8)
        self.clip_label = paint(tk.Label(self.clip_strip, font=theme.FONT, anchor="w", justify="left"),
                                background="SURFACE", foreground="FG")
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
        style_text(self.urls, font=theme.MONO)
        self.urls.grid(row=0, column=0, sticky="nsew")
        self.urls.bind("<KeyRelease>", lambda e: self._on_change())
        self.urls.bind("<<Paste>>", lambda e: self.after(10, self._on_change))
        self.url_hint = paint(tk.Label(self.urls, text="Paste one or more links, one per line…",
                                       font=theme.FONT, cursor="xterm"),
                              background="FIELD", foreground="MUTED")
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
        style_text(self.cmd_preview, font=theme.MONO)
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
        style_text(self.log, font=theme.MONO)
        self.log.grid(row=0, column=0, sticky="nsew")
        sb = ttk.Scrollbar(self.log_body, orient="vertical", command=self.log.yview)
        sb.grid(row=0, column=1, sticky="ns")
        self.log.configure(yscrollcommand=sb.set)
        self._colour_log_tags()
        self._log_expanded = False
        self._live_line = False
        self._show_log(self.v["log_open"].get())

    def _colour_log_tags(self):
        self.log.tag_configure("err", foreground=C.LOG_ERR)
        self.log.tag_configure("info", foreground=C.LOG_INFO)
        self.log.tag_configure("ok", foreground=C.LOG_OK)

    def _switch_theme(self):
        """Apply the chosen palette to everything that is already on screen."""
        name = self.v["theme"].get()
        if name not in THEMES or name == C.name:
            return
        apply_theme(self, name)
        theme.repaint()
        theme.recolour_popdowns(self)
        self._colour_log_tags()
        self._recolour_queue()
        self._refresh_components()
        self.cursor.configure(background=C.GREEN if self._cursor_on else C.GREEN_DIM)
        for win in (self, self.settings_win):
            try:
                if win.state() != "withdrawn":
                    title_bar(win)
            except tk.TclError:
                pass
        self._save_settings()

    def _blink_cursor(self):
        """Green block cursor: it always blinks, and blinks faster while work is running."""
        active = bool(getattr(self, "running", None) or getattr(self, "busy", False))
        self._cursor_on = not self._cursor_on
        try:
            self.cursor.configure(background=C.GREEN if self._cursor_on else C.GREEN_DIM)
        except tk.TclError:
            return
        self.after(380 if active else 650, self._blink_cursor)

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

    # ------------------------------------------------------------ option tabs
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
        self._entry(f, "Password (-p)", "password", 4, width=30, show="•",
                    hint="Not saved between sessions.")
        self._entry(f, "2FA code (-2)", "twofactor", 5, width=12, show="•")
        self._entry(f, "Video password", "video_password", 6, width=30, show="•",
                    hint="For password-protected videos, e.g. Vimeo.")
        self._check(f, "Read logins from a .netrc file (--netrc)", "use_netrc", 7)

    def _tab_advanced(self, nb):
        f = self._tab(nb, "Advanced")
        self._entry(f, "Extra arguments", "extra_args", 0)
        self._hint(f, "Passed to yt-dlp as-is, e.g.  --limit-rate 1M --no-part", 1)
        ttk.Button(f, text="Reset all options…", command=self._reset).grid(
            row=2, column=0, sticky="w", pady=(14, 0))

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
            self.adv_note.configure(text=f"{changed} advanced setting{'s' if changed > 1 else ''} active ·")
            self.adv_note.pack(side="right", pady=(4, 0))

    def _refresh_components(self):
        found = {"yt-dlp": self._resolve_ytdlp(), "ffmpeg": self._ffmpeg_found(), "Deno": find_tool("deno")}
        for name, label in self.comp_status.items():
            ok = bool(found[name])
            label.configure(text="Installed" if ok else "Missing", foreground=C.LOG_OK if ok else C.LOG_WARN)
            self.comp_vars[name].set(not ok)  # pre-tick whatever is missing
        if hasattr(self, "banner_text"):
            self._update_banner(found)
        return found

    # ------------------------------------------------------------ helpers
    def _raw_urls(self):
        return [u.strip() for u in self.urls.get("1.0", "end").splitlines() if u.strip()]

    def _get_urls(self):
        """The links in the box, without tracking parameters if that setting is on."""
        return self._clean_urls(self._raw_urls(), log=False)

    def _clean_urls(self, urls, log=True):
        """Strip known tracking parameters (si=, utm_…) when the setting is on; log one line if any went."""
        if not self.v["clean_links"].get():
            return list(urls)
        out, changed, names = [], 0, []
        for url in urls:
            new, gone = clean_link_info(url)
            out.append(new)
            if gone:
                changed += 1
                names.extend(n for n in gone if n not in names)
        if log and changed:
            self._log(clean_summary(changed, names), "info")
        return out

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
        return common_args(self._val)

    def _download_args(self):
        return download_args(self._val)

    def _extra_args(self):
        return extra_args(self._val)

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
        self.status.set(label + "…")
        if not self.v["log_open"].get():
            self._show_log(True)
        self._set_running(True)
        threading.Thread(target=target, args=args, daemon=True).start()

    def _run(self, cmd, label):
        if not self.busy:
            self._log("> " + cmd_text(mask_secrets(cmd)), "info")
        self._start(label, self._worker, cmd)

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
        urls = self._clean_urls(self._raw_urls())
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
        links = [ln for ln in links if self._clean_urls([ln], log=False)[0] not in have]
        if not links:
            return
        self._clip_links = links  # cleaned (and logged) when they are added
        more = f" and {len(links) - 1} more" if len(links) > 1 else ""
        first = self._clean_urls(links[:1], log=False)[0]
        self.clip_label.configure(text=f"Add {self._short(first, 60)}{more} from the clipboard?")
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
        """Links from the clipboard offer or drag and drop go into the box already cleaned."""
        have = set(self._get_urls())
        links = [ln for ln in dict.fromkeys(links) if self._clean_urls([ln], log=False)[0] not in have]
        links = list(dict.fromkeys(self._clean_urls(links)))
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
        return load_settings()

    def _save_settings(self):
        try:
            save_settings({k: v.get() for k, v in self.v.items()})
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
