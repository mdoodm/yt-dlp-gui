"""The Settings window (Ctrl+,): tools, updates, downloads, appearance and custom paths."""
import tkinter as tk
from tkinter import ttk

from .config import APP_AUTHOR, APP_NAME, APP_VERSION, EXE, UPDATE_FREQUENCIES
from .osutil import open_path
from .settings import THEMES
from .theme import paint, title_bar
from .tools import COMPONENTS, TOOLS_DIR
from .updater import system_label


class SettingsWindowMixin:
    def _build_settings(self):
        """Tools, updates and custom paths live in their own window (Ctrl+,), out of the download flow."""
        win = self.settings_win = paint(tk.Toplevel(self), background="BG")
        win.withdraw()
        win.title(f"{APP_NAME} Settings")
        win.transient(self)
        win.protocol("WM_DELETE_WINDOW", win.withdraw)
        win.bind("<Escape>", lambda e: win.withdraw())
        win.geometry(f"{int(760 * self.scale)}x{int(640 * self.scale)}")
        win.minsize(int(640 * self.scale), int(380 * self.scale))
        nb = ttk.Notebook(win)
        nb.pack(fill="both", expand=True, padx=12, pady=12)
        old, self.tab_height = self.tab_height, int(520 * self.scale)
        self._tab_setup(nb)
        self.tab_height = old
        self.tabs.pop("Tools and updates", None)  # not part of the main window's tab strip
        self._settings_ready = False

    def _open_settings(self):
        win = self.settings_win
        if not self._settings_ready:
            self._settings_ready = True
            x = self.winfo_rootx() + (self.winfo_width() - win.winfo_reqwidth()) // 2
            y = self.winfo_rooty() + 60
            win.geometry(f"+{max(0, x)}+{max(0, y)}")
        win.deiconify()
        win.lift()
        title_bar(win)
        win.focus_set()

    def _tab_setup(self, nb):
        f = self._tab(nb, "Tools and updates")
        f.columnconfigure(1, weight=0)
        f.columnconfigure(2, weight=1)
        loc = ttk.Frame(f, style="Tab.TFrame")
        loc.grid(row=0, column=0, columnspan=4, sticky="ew", pady=(0, 6))
        ttk.Button(loc, text="Open folder", command=lambda: open_path(TOOLS_DIR)).pack(side="right")
        ttk.Label(loc, text=f"Components are stored in  {TOOLS_DIR}", style="Tab.Muted.TLabel",
                  wraplength=int(self.winfo_fpixels("1i") * 6.5)).pack(side="left", fill="x", expand=True)

        for i, name in enumerate(COMPONENTS, start=1):
            self.comp_vars[name] = tk.BooleanVar(value=False)
            ttk.Checkbutton(f, text=name, variable=self.comp_vars[name], style="Tab.TCheckbutton").grid(
                row=i, column=0, sticky="w", pady=2, padx=(0, 14))
            self.comp_status[name] = ttk.Label(f, style="Tab.TLabel", width=12)
            self.comp_status[name].grid(row=i, column=1, sticky="w")
            ttk.Label(f, text=COMPONENTS[name]["desc"], style="Tab.Muted.TLabel").grid(
                row=i, column=2, columnspan=2, sticky="w")

        btns = ttk.Frame(f, style="Tab.TFrame")
        btns.grid(row=4, column=0, columnspan=4, sticky="w", pady=(8, 10))
        self.btn_get = ttk.Button(btns, text="Install checked items", command=self._download_components)
        self.btn_get.pack(side="left")
        ttk.Label(btns, text="Ticked items are fetched (or updated) from their official GitHub releases.",
                  style="Tab.Muted.TLabel").pack(side="left", padx=(12, 0))

        own = ttk.LabelFrame(f, text="Or use your own copies", padding=8, style="Tab.TLabelframe")
        upd = ttk.Frame(f, style="Tab.TFrame")
        upd.grid(row=5, column=0, columnspan=4, sticky="ew", pady=(0, 10))
        ttk.Checkbutton(upd, text="Keep yt-dlp, ffmpeg and Deno up to date", variable=self.v["auto_update"],
                        style="Tab.Switch.TCheckbutton").pack(side="left")
        ttk.Label(upd, text="Check", style="Tab.TLabel").pack(side="left", padx=(16, 6))
        ttk.Combobox(upd, textvariable=self.v["update_frequency"], values=list(UPDATE_FREQUENCIES), width=11,
                     state="readonly").pack(side="left")
        ttk.Button(upd, text="Check now", command=lambda: self._check_updates(True)).pack(side="left", padx=(12, 0))
        ttk.Label(upd, text=f"{APP_NAME} {APP_VERSION} by {APP_AUTHOR}  ·  {system_label()}", style="Tab.Data.TLabel").pack(side="left", padx=(12, 0))

        dl = ttk.LabelFrame(f, text="Downloads", padding=8, style="Tab.TLabelframe")
        dl.grid(row=6, column=0, columnspan=4, sticky="ew", pady=(0, 10))
        ttk.Label(dl, text="Downloads at once", style="Tab.TLabel").grid(row=0, column=0, sticky="w", pady=2)
        ttk.Combobox(dl, textvariable=self.v["parallel"], values=["1", "2", "3"], width=4,
                     state="readonly").grid(row=0, column=1, sticky="w", padx=(12, 0), pady=2)
        for r, (text, key) in enumerate((
                ("Show titles and thumbnails while links wait", "thumbnails"),
                ("Notify me when downloads finish", "notify"),
                ("Offer links from the clipboard", "watch_clipboard"),
                ("Remove tracking from links (si=, utm_…)", "clean_links")), start=1):
            ttk.Checkbutton(dl, text=text, variable=self.v[key], style="Tab.TCheckbutton").grid(
                row=r, column=0, columnspan=3, sticky="w", pady=2)

        look = ttk.LabelFrame(f, text="Appearance", padding=8, style="Tab.TLabelframe")
        look.grid(row=7, column=0, columnspan=4, sticky="ew", pady=(0, 10))
        ttk.Label(look, text="Theme", style="Tab.TLabel").grid(row=0, column=0, sticky="w", pady=2)
        self.theme_combo = ttk.Combobox(look, textvariable=self.v["theme"], values=THEMES, width=8,
                                        state="readonly")
        self.theme_combo.grid(row=0, column=1, sticky="w", padx=(12, 0), pady=2)
        ttk.Label(look, text="Applies straight away.", style="Tab.Muted.TLabel").grid(
            row=0, column=2, sticky="w", padx=(12, 0))

        own.grid(row=8, column=0, columnspan=4, sticky="ew")
        own.columnconfigure(1, weight=1)
        self._entry(own, "yt-dlp" + EXE, "ytdlp_path", 0, browse=self._browse_ytdlp)
        self._entry(own, "ffmpeg folder", "ffmpeg_path", 1, browse=self._browse_ffmpeg)
        ttk.Label(own, text="Leave blank to use the components above (or anything on PATH).",
                  style="Tab.Muted.TLabel").grid(row=2, column=1, sticky="w")
