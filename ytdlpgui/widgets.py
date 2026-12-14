"""Small widget builders shared by the main window and Settings, and the app's own dialog."""
import tkinter as tk
from tkinter import ttk

from .config import APP_NAME
from .settings import FLAG_RE
from .theme import C, paint, title_bar


class WidgetsMixin:
    # ------------------------------------------------------------ keyboard
    def _bind_editing_keys(self):
        """Windows-style editing keys on every platform.

        Tk on X11 binds Ctrl+A to "start of line" and doesn't replace the selection when
        pasting, so Ctrl+A, and paste-over-selection, need explicit bindings.
        """
        def select_all(e):
            w = e.widget
            if isinstance(w, tk.Text):
                w.tag_add("sel", "1.0", "end-1c")
                w.mark_set("insert", "end-1c")
            else:
                w.selection_range(0, "end")
                w.icursor("end")
            return "break"

        def paste(e):
            w = e.widget
            try:
                text = w.clipboard_get()
            except tk.TclError:
                return "break"
            if str(w.cget("state")) == "disabled":
                return "break"
            try:
                if isinstance(w, tk.Text):
                    if w.tag_ranges("sel"):
                        w.delete("sel.first", "sel.last")
                    w.insert("insert", text)
                else:
                    if w.selection_present():
                        w.delete("sel.first", "sel.last")
                    w.insert("insert", text)
            except tk.TclError:
                pass
            w.event_generate("<<TkPasted>>")
            return "break"

        for cls in ("Entry", "TEntry", "TCombobox", "Text"):
            for seq in ("<Control-a>", "<Control-A>"):
                self.bind_class(cls, seq, select_all)
            for seq in ("<Control-v>", "<Control-V>", "<<Paste>>"):
                self.bind_class(cls, seq, paste)
        self.bind_class("Text", "<Control-y>", lambda e: e.widget.event_generate("<<Redo>>"))

    # ------------------------------------------------------------ tabs and fields
    def _tab(self, nb, title):
        outer = ttk.Frame(nb, style="Tab.TFrame")
        outer.columnconfigure(0, weight=1)
        outer.rowconfigure(0, weight=1)
        canvas = tk.Canvas(outer, highlightthickness=0, borderwidth=0,
                           height=self.tab_height, yscrollincrement=int(20 * self.scale))
        paint(canvas, background="SURFACE")
        canvas.grid(row=0, column=0, sticky="nsew")
        sb = ttk.Scrollbar(outer, orient="vertical", command=canvas.yview)
        canvas.configure(yscrollcommand=sb.set)
        f = ttk.Frame(canvas, padding=14, style="Tab.TFrame")
        f.columnconfigure(1, weight=1)
        item = canvas.create_window(0, 0, window=f, anchor="nw")

        def sync(_=None):
            canvas.itemconfigure(item, width=canvas.winfo_width())
            canvas.configure(scrollregion=(0, 0, 0, f.winfo_reqheight()))
            if f.winfo_reqheight() > canvas.winfo_height() + 1:
                sb.grid(row=0, column=1, sticky="ns")
            else:
                sb.grid_remove()
                canvas.yview_moveto(0)
        f.bind("<Configure>", sync)
        canvas.bind("<Configure>", sync)
        self._scrollers.append(canvas)
        nb.add(outer, text=title)
        self.tabs[title] = outer
        return f

    def _on_wheel(self, e):
        w = self.winfo_containing(e.x_root, e.y_root)
        while w is not None and not isinstance(w, tk.Text):  # text boxes scroll themselves
            if w in self._scrollers:
                if w.yview() != (0.0, 1.0):
                    if e.num in (4, 5):  # X11 wheel buttons
                        step = -1 if e.num == 4 else 1
                    else:
                        step = int(-e.delta / 120)
                    w.yview_scroll(step, "units")
                return
            w = w.master

    def _flagged(self, widget, text):
        """Remember widgets whose text ends in a yt-dlp flag, so simple mode can hide the flag."""
        if FLAG_RE.search(text):
            self._flag_widgets.append((widget, text))
        return widget

    def _entry(self, parent, label, key, row, browse=None, width=None, hint=None, show=None):
        self._flagged(ttk.Label(parent, text=label, style="Tab.TLabel"), label).grid(
            row=row, column=0, sticky="w", pady=3, padx=(0, 8))
        extra = {"show": show} if show else {}
        if hint:  # short entry with its hint alongside, saving a row
            holder = ttk.Frame(parent, style="Tab.TFrame")
            holder.grid(row=row, column=1, columnspan=2, sticky="ew", pady=3)
            e = ttk.Entry(holder, textvariable=self.v[key], width=width or 30, **extra)
            e.pack(side="left")
            ttk.Label(holder, text=hint, style="Tab.Muted.TLabel").pack(side="left", padx=(10, 0))
            return e
        e = ttk.Entry(parent, textvariable=self.v[key], width=width or 50, **extra)
        e.grid(row=row, column=1, sticky="ew" if not width else "w", pady=3)
        if browse:
            ttk.Button(parent, text="Browse…", command=browse).grid(row=row, column=2, padx=(6, 0))
        return e

    def _combo(self, parent, label, key, values, row, readonly=True, width=22, hint=None):
        self._flagged(ttk.Label(parent, text=label, style="Tab.TLabel"), label).grid(
            row=row, column=0, sticky="w", pady=3, padx=(0, 8))
        holder = parent
        if hint:
            holder = ttk.Frame(parent, style="Tab.TFrame")
            holder.grid(row=row, column=1, columnspan=2, sticky="ew", pady=3)
        c = ttk.Combobox(holder, textvariable=self.v[key], values=values, width=width,
                         state="readonly" if readonly else "normal")
        if hint:
            c.pack(side="left")
            ttk.Label(holder, text=hint, style="Tab.Muted.TLabel").pack(side="left", padx=(10, 0))
        else:
            c.grid(row=row, column=1, sticky="w" if width else "ew", pady=3)
        return c

    def _check(self, parent, text, key, row, col=0, span=3):
        c = ttk.Checkbutton(parent, text=text, variable=self.v[key], style="Tab.TCheckbutton")
        c.grid(row=row, column=col, columnspan=span, sticky="w", pady=2)
        return self._flagged(c, text)

    def _hint(self, parent, text, row):
        ttk.Label(parent, text=text, style="Tab.Muted.TLabel").grid(
            row=row, column=1, columnspan=2, sticky="w", pady=(0, 4))

    # ------------------------------------------------------------ dialog
    def _dialog(self, message, buttons=("OK",), choice=False):
        """Small modal dialog in the app's colours. Returns True if the first button was chosen.

        With choice=True it returns the index of the chosen button instead (-1 if dismissed).
        """
        top = tk.Toplevel(self, background=C.SURFACE, padx=22, pady=18)
        top.title(APP_NAME)
        top.transient(self)
        top.resizable(False, False)
        result = {"ok": -1 if choice else False}
        ttk.Label(top, text=message, style="Tab.TLabel", wraplength=int(420 * self.scale),
                  justify="left").pack(anchor="w")
        row = ttk.Frame(top, style="Tab.TFrame")
        row.pack(anchor="e", pady=(18, 0))

        def close(value):
            result["ok"] = value
            top.destroy()
        for i, text in enumerate(buttons):
            b = ttk.Button(row, text=text, style="Accent.TButton" if i == 0 and len(buttons) > 1 else "TButton",
                           command=lambda i=i: close(i if choice else i == 0))
            b.pack(side="left", padx=(0 if i == 0 else 8, 0))
            if i == len(buttons) - 1:
                b.focus_set()  # safest choice gets keyboard focus
        top.bind("<Escape>", lambda e: close(-1 if choice else False))
        title_bar(top)
        top.update_idletasks()
        x = self.winfo_rootx() + (self.winfo_width() - top.winfo_width()) // 2
        y = self.winfo_rooty() + (self.winfo_height() - top.winfo_height()) // 3
        top.geometry(f"+{x}+{y}")
        top.grab_set()
        self.wait_window(top)
        return result["ok"]
