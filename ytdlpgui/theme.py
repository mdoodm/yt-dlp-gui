"""Palettes, fonts, ttk styles and the drawn indicator images.

Design language: true black (or, in Light, a soft grey-white) window, raised panels with hairline
rules, and colour only ever carries meaning. Every colour the app uses comes from the active palette
`C`, so switching palettes (apply_theme + repaint) recolours the whole app live.
"""
import base64
import math
import struct
import sys
import tkinter as tk
import tkinter.font as tkfont
import zlib
from tkinter import ttk

from .config import WINDOWS

# ------------------------------------------------------------------ palettes
DARK = {
    "DARK": True,
    "BG": "#000000",               # the window
    "PANEL": "#0E1218",            # raised panels, tab pages, queue rows
    "SURFACE": "#0E1218",
    "FIELD": "#000000",            # inputs sit inset in their panel
    "RULE": "#222A36",             # hairlines, empty progress, waiting rows
    "HOVER": "#1A212C",
    "RAISED": "#151A22",           # the header Settings button, one step above a panel
    "RAISED_HOVER": "#212A37",
    "BORDER": "#222A36",
    "FG": "#E8EDF3",
    "MUTED": "#8A96A8",
    "DISABLED": "#566073",
    "ACCENT": "#6EA8FF",           # primary actions, focus, ticks, selected tab and the running state
    "ON_ACCENT": "#000000",        # text and marks on an accent fill (11:1)
    "PRIMARY_HOVER": "#8DBBFF",
    "PRIMARY_PRESSED": "#5A93E6",
    "PRIMARY_FOCUS": "#E8EDF3",    # focus edge of the filled primary button
    "BUTTON": "#0E1218",
    "BUTTON_EDGE": "#3A4556",
    "FIELD_EDGE": "#3A4556",       # visible against both the panel and the window
    "GREEN": "#5FD68D",            # done
    "GREEN_DIM": "#1F5A3A",        # the off phase of the blinking cursor
    "YELLOW": "#F2C94C",           # stopped, waiting, warnings
    "RED": "#FF6B6B",              # failed
    "SEL_FG": "#000000",           # selected text on the accent
    # drawn indicators (checkbox, radio button, switch)
    "CHECK_EDGE": "#49566A",
    "CHECK_DIS_EDGE": "#222A36",
    "CHECK_DIS_FILL": "#2A3340",
    "CHECK_DIS_MARK": "#4A566A",
    "SWITCH_TRACK": "#0E1218",
    "SWITCH_EDGE": "#3E4A5C",
    "SWITCH_EDGE_HOVER": "#5C687B",
    "SWITCH_KNOB": "#8A96A8",
    "SWITCH_ON_HOVER": "#9CC4FF",
}
LIGHT = {
    "DARK": False,
    "BG": "#EEF1F5",
    "PANEL": "#FFFFFF",
    "SURFACE": "#FFFFFF",
    "FIELD": "#FFFFFF",
    "RULE": "#D5DBE3",
    "HOVER": "#E3E8EF",
    "RAISED": "#FFFFFF",
    "RAISED_HOVER": "#E6EBF2",
    "BORDER": "#D5DBE3",
    "FG": "#141A22",               # 15.4:1 on BG, 17.5:1 on white
    "MUTED": "#535E6E",            # 5.8:1 on BG, 6.6:1 on white
    "DISABLED": "#9AA3AF",
    "ACCENT": "#1F62D0",           # 5.0:1 on BG, 5.6:1 on white
    "ON_ACCENT": "#FFFFFF",        # 5.6:1 on the accent
    "PRIMARY_HOVER": "#1A52B0",    # white text 7.3:1
    "PRIMARY_PRESSED": "#16438F",  # white text 9.4:1
    "PRIMARY_FOCUS": "#141A22",
    "BUTTON": "#FFFFFF",
    "BUTTON_EDGE": "#A9B3C1",
    "FIELD_EDGE": "#8C97A6",
    "GREEN": "#137A3A",            # 4.8:1 on BG, 5.4:1 on white
    "GREEN_DIM": "#B9DEC6",
    "YELLOW": "#8A5D00",           # 5.1:1 on BG, 5.8:1 on white
    "RED": "#C42B2B",              # 5.0:1 on BG, 5.6:1 on white
    "SEL_FG": "#FFFFFF",
    "CHECK_EDGE": "#8592A4",
    "CHECK_DIS_EDGE": "#CDD3DC",
    "CHECK_DIS_FILL": "#D5DBE3",
    "CHECK_DIS_MARK": "#9AA3AF",
    "SWITCH_TRACK": "#DDE2E9",
    "SWITCH_EDGE": "#A9B3C1",
    "SWITCH_EDGE_HOVER": "#7D899B",
    "SWITCH_KNOB": "#FFFFFF",
    "SWITCH_ON_HOVER": "#1A52B0",
}
PALETTES = {"Dark": DARK, "Light": LIGHT}


class _Palette:
    """The active palette: C.BG, C.ACCENT ... (attributes are swapped in place by set_palette)."""
    name = "Dark"


C = _Palette()


def set_palette(name):
    C.name = name if name in PALETTES else "Dark"
    C.__dict__.update(PALETTES[C.name])
    C.LOG_ERR, C.LOG_WARN, C.LOG_INFO, C.LOG_OK = C.RED, C.YELLOW, C.ACCENT, C.GREEN


set_palette("Dark")


def state_colour(state):
    """Colour of a queue row's edge, bar and status for each state."""
    return {"queued": C.RULE, "running": C.ACCENT, "done": C.GREEN, "failed": C.RED,
            "stopped": C.YELLOW}.get(state, C.RULE)


def contrast(a, b):
    """WCAG contrast ratio of two #RRGGBB colours."""
    def lum(h):
        def f(c):
            return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4
        r, g, b_ = (int(h[i:i + 2], 16) / 255 for i in (1, 3, 5))
        return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b_)
    hi, lo = sorted((lum(a), lum(b)), reverse=True)
    return (hi + 0.05) / (lo + 0.05)


# ------------------------------------------------------------------ fonts
if WINDOWS:
    FONT = ("Segoe UI", 10)
    FONT_BOLD = ("Segoe UI Semibold", 10)
    FONT_WORD = ("Consolas", 18, "bold")
    MONO = ("Cascadia Mono", 10) if sys.getwindowsversion().build >= 22000 else ("Consolas", 10)
    MONO_SMALL = (MONO[0], 9)
    MONO_FAMILIES = ("IBM Plex Mono", "Cascadia Mono", "Consolas")
else:  # Tk falls back to a default font when a family is missing
    FONT = ("sans-serif", 10)  # resolved by fontconfig, so it follows the desktop's fonts
    FONT_BOLD = ("sans-serif", 10, "bold")
    FONT_WORD = ("monospace", 18, "bold")
    MONO = ("monospace", 10)
    MONO_SMALL = ("monospace", 9)
    MONO_FAMILIES = ("IBM Plex Mono", "DejaVu Sans Mono", "Liberation Mono", "Noto Sans Mono")


def pick_mono(win):
    """Use IBM Plex Mono for measured data when installed, else the first available fallback."""
    global MONO, MONO_SMALL, FONT_WORD
    try:
        have = set(tkfont.families(win))
    except tk.TclError:
        return
    for fam in MONO_FAMILIES:
        if fam in have:
            MONO, MONO_SMALL, FONT_WORD = (fam, 10), (fam, 9), (fam, 18, "bold")
            return


# ------------------------------------------------------------------ drawn indicators
# 20px checkbox / radio indicators and a 40x22 switch, antialiased by signed distance fields and
# written as PNG, so they follow the palette.
def _rgb(h):
    return tuple(int(h[i:i + 2], 16) for i in (1, 3, 5))


def _box(cx, cy, hx, hy, r):
    def sd(x, y):
        qx, qy = abs(x - cx) - hx + r, abs(y - cy) - hy + r
        return math.hypot(max(qx, 0), max(qy, 0)) + min(max(qx, qy), 0) - r
    return sd


def _circle(cx, cy, r):
    return lambda x, y: math.hypot(x - cx, y - cy) - r


def _ring(shape, width):
    """The inner `width` px of a filled shape: its outline."""
    return lambda x, y: max(shape(x, y), -shape(x, y) - width)


def _stroke(points, width):
    def sd(x, y):
        best = 1e9
        for (ax, ay), (bx, by) in zip(points, points[1:]):
            dx, dy = bx - ax, by - ay
            t = max(0.0, min(1.0, ((x - ax) * dx + (y - ay) * dy) / (dx * dx + dy * dy)))
            best = min(best, math.hypot(x - ax - t * dx, y - ay - t * dy))
        return best - width / 2
    return sd


def _png(w, h, layers):
    """RGBA PNG (base64) of `layers` [(signed distance function, #colour)] painted in order."""
    px = [[0.0, 0.0, 0.0, 0.0] for _ in range(w * h)]
    for sd, colour in layers:
        r, g, b = _rgb(colour)
        for y in range(h):
            for x in range(w):
                a = min(1.0, max(0.0, 0.5 - sd(x + 0.5, y + 0.5)))
                if a <= 0:
                    continue
                p = px[y * w + x]
                out = a + p[3] * (1 - a)
                p[0] = (r * a + p[0] * p[3] * (1 - a)) / out
                p[1] = (g * a + p[1] * p[3] * (1 - a)) / out
                p[2] = (b * a + p[2] * p[3] * (1 - a)) / out
                p[3] = out
    raw = bytearray()
    for y in range(h):
        raw.append(0)
        for p in px[y * w:(y + 1) * w]:
            raw += bytes((round(p[0]), round(p[1]), round(p[2]), round(p[3] * 255)))

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xffffffff)
    png = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
           + chunk(b"IDAT", zlib.compress(bytes(raw), 9)) + chunk(b"IEND", b""))
    return base64.b64encode(png).decode("ascii")


_icon_cache = {}


def make_icons():
    """{name: base64 PNG} for every indicator state, in the active palette's colours."""
    if C.name in _icon_cache:
        return _icon_cache[C.name]
    box = _box(10, 10, 9, 9, 4)
    tick = _stroke([(5.6, 10.2), (8.6, 13.1), (14.4, 7.0)], 2.1)
    dot = _circle(10, 10, 9)
    pill = _box(20, 11, 19, 10, 10)
    edge = 1.5
    icons = {
        "cb_off": _png(20, 20, [(_ring(box, edge), C.CHECK_EDGE)]),
        "cb_hover": _png(20, 20, [(_ring(box, edge), C.ACCENT)]),
        "cb_on": _png(20, 20, [(box, C.ACCENT), (tick, C.ON_ACCENT)]),
        "cb_dis": _png(20, 20, [(_ring(box, edge), C.CHECK_DIS_EDGE)]),
        "cb_dis_on": _png(20, 20, [(box, C.CHECK_DIS_FILL), (tick, C.CHECK_DIS_MARK)]),
        "rb_off": _png(20, 20, [(_ring(dot, edge), C.CHECK_EDGE)]),
        "rb_hover": _png(20, 20, [(_ring(dot, edge), C.ACCENT)]),
        "rb_on": _png(20, 20, [(dot, C.ACCENT), (_circle(10, 10, 4), C.ON_ACCENT)]),
        "rb_dis": _png(20, 20, [(_ring(dot, edge), C.CHECK_DIS_EDGE)]),
        "rb_dis_on": _png(20, 20, [(dot, C.CHECK_DIS_FILL), (_circle(10, 10, 4), C.CHECK_DIS_MARK)]),
        "sw_off": _png(40, 22, [(pill, C.SWITCH_TRACK), (_ring(pill, edge), C.SWITCH_EDGE),
                                (_circle(10.5, 11, 5), C.SWITCH_KNOB if C.DARK else C.CHECK_EDGE)]),
        "sw_off_hover": _png(40, 22, [(pill, C.SWITCH_TRACK), (_ring(pill, edge), C.SWITCH_EDGE_HOVER),
                                      (_circle(10.5, 11, 5), C.SWITCH_KNOB if C.DARK else C.SWITCH_EDGE_HOVER)]),
        "sw_on": _png(40, 22, [(pill, C.ACCENT), (_circle(29.5, 11, 7), C.ON_ACCENT)]),
        "sw_on_hover": _png(40, 22, [(pill, C.SWITCH_ON_HOVER), (_circle(29.5, 11, 7), C.ON_ACCENT)]),
    }
    _icon_cache[C.name] = icons
    return icons


# ------------------------------------------------------------------ live recolouring of tk widgets
_painted = []  # (widget, {option: palette key}) for plain tk widgets, which ttk styles don't reach


def paint(widget, **roles):
    """Colour a tk widget from the palette now, and again whenever the palette changes.

    paint(frame, background="SURFACE", highlightbackground="RULE")"""
    widget.configure(**{opt: getattr(C, key) for opt, key in roles.items()})
    _painted.append((widget, roles))
    if len(_painted) % 200 == 0:
        _prune()
    return widget


def _alive(widget):
    try:
        return bool(widget.winfo_exists())
    except tk.TclError:
        return False


def _prune():
    _painted[:] = [(w, r) for w, r in _painted if _alive(w)]


def repaint():
    """Re-apply the palette to every widget registered with paint()."""
    _prune()
    for widget, roles in _painted:
        try:
            widget.configure(**{opt: getattr(C, key) for opt, key in roles.items()})
        except tk.TclError:
            pass


def style_text(widget, **kw):
    """The look of the app's Text boxes. Colour options given as palette keys stay live."""
    roles = dict(background="FIELD", foreground="FG", insertbackground="FG", selectbackground="ACCENT",
                 selectforeground="SEL_FG", highlightbackground="FIELD_EDGE", highlightcolor="ACCENT")
    for opt in list(kw):
        if opt in roles:
            roles[opt] = kw.pop(opt)
    widget.configure(**{**dict(relief="flat", borderwidth=0, highlightthickness=1, padx=8, pady=6), **kw})
    paint(widget, **roles)


def _walk(widget):
    for child in widget.winfo_children():
        yield child
        yield from _walk(child)


def recolour_popdowns(root):
    """Combobox drop-down lists that already exist keep their colours; give them the new ones."""
    for w in _walk(root):
        if isinstance(w, ttk.Combobox):
            lb = f"{w}.popdown.f.l"
            try:
                if int(w.tk.call("winfo", "exists", lb)):
                    w.tk.call(lb, "configure", "-background", C.FIELD, "-foreground", C.FG,
                              "-selectbackground", C.ACCENT, "-selectforeground", C.SEL_FG)
            except tk.TclError:
                pass


def title_bar(win):
    """Ask Windows 10 (20H1+) / 11 to draw a dark (or light) title bar for this window."""
    if not WINDOWS:
        return
    try:
        import ctypes
        win.update_idletasks()
        hwnd = ctypes.windll.user32.GetParent(win.winfo_id())
        on = ctypes.c_int(1 if C.DARK else 0)
        for attr in (20, 19):  # DWMWA_USE_IMMERSIVE_DARK_MODE (new id, then pre-20H1 id)
            if ctypes.windll.dwmapi.DwmSetWindowAttribute(hwnd, attr, ctypes.byref(on), ctypes.sizeof(on)) == 0:
                break
        win.withdraw()  # force the frame to repaint with the new colour
        win.deiconify()
    except Exception:
        pass


# ------------------------------------------------------------------ ttk styles
def apply_theme(win, name=None):
    """Configure every ttk style from the palette (`name`, or the active one). Safe to call again to switch."""
    if name is not None:
        set_palette(name)
    first = not hasattr(win, "_icons")
    if first:
        pick_mono(win)
    s = ttk.Style(win)
    s.theme_use("clam")  # the only built-in theme that honours custom colours everywhere
    win.configure(bg=C.BG)

    s.configure(".", background=C.BG, foreground=C.FG, fieldbackground=C.FIELD, bordercolor=C.BORDER,
                lightcolor=C.BORDER, darkcolor=C.BORDER, troughcolor=C.SURFACE, focuscolor=C.ACCENT,
                selectbackground=C.ACCENT, selectforeground=C.SEL_FG, insertcolor=C.FG,
                arrowcolor=C.FG, font=FONT)
    s.map(".", foreground=[("disabled", C.DISABLED)])

    s.configure("TLabel", background=C.BG, foreground=C.FG)
    s.configure("Muted.TLabel", foreground=C.MUTED)
    s.configure("Word.TLabel", font=FONT_WORD, foreground=C.ACCENT)
    s.configure("Data.TLabel", font=MONO_SMALL, foreground=C.MUTED)
    s.configure("TLabelframe", background=C.BG, bordercolor=C.BG, lightcolor=C.BG, darkcolor=C.BG,
                relief="flat", borderwidth=0)
    s.configure("TLabelframe.Label", background=C.BG, foreground=C.MUTED, font=FONT)

    # Buttons: the clam focus ring (focuscolor) marks keyboard focus; the edge marks the button itself
    s.configure("TButton", background=C.BUTTON, foreground=C.FG, padding=(14, 6), relief="raised",
                bordercolor=C.BUTTON_EDGE, lightcolor=C.BUTTON_EDGE, darkcolor=C.BUTTON_EDGE, focusthickness=1)
    s.map("TButton",
          background=[("disabled", C.BG), ("pressed", C.RULE), ("active", C.HOVER)],
          bordercolor=[("disabled", C.BORDER), ("focus", C.ACCENT)],
          lightcolor=[("disabled", C.RULE)], darkcolor=[("disabled", C.RULE)])
    s.configure("Accent.TButton", background=C.ACCENT, foreground=C.ON_ACCENT, font=FONT_BOLD,
                padding=(30, 9), bordercolor=C.ACCENT, lightcolor=C.ACCENT, darkcolor=C.ACCENT,
                focuscolor=C.ON_ACCENT)
    primary = [("disabled", C.PANEL if C.DARK else C.RULE), ("pressed", C.PRIMARY_PRESSED),
               ("active", C.PRIMARY_HOVER)]
    s.map("Accent.TButton", background=primary, lightcolor=primary, darkcolor=primary,
          bordercolor=[("disabled", C.BORDER), ("focus", C.PRIMARY_FOCUS), ("pressed", C.PRIMARY_PRESSED),
                       ("active", C.PRIMARY_HOVER)],
          foreground=[("disabled", C.DISABLED)])
    # Quiet text-only buttons (Clear log, Show, the log toggle)
    for name_, bg in (("Link.TButton", C.BG), ("Tab.Link.TButton", C.SURFACE), ("Panel.Link.TButton", C.PANEL)):
        s.configure(name_, background=bg, foreground=C.MUTED, padding=(6, 2), relief="flat",
                    bordercolor=bg, lightcolor=bg, darkcolor=bg)
        s.map(name_, foreground=[("active", C.FG)], background=[("active", bg), ("pressed", bg)],
              bordercolor=[("focus", C.ACCENT)], lightcolor=[("active", bg)], darkcolor=[("active", bg)])
    s.configure("Settings.TButton", background=C.RAISED, foreground=C.FG, padding=(14, 5), relief="raised",
                bordercolor=C.RULE if C.DARK else C.BUTTON_EDGE, lightcolor=C.RULE if C.DARK else C.BUTTON_EDGE,
                darkcolor=C.RULE if C.DARK else C.BUTTON_EDGE)
    s.map("Settings.TButton", background=[("pressed", C.RAISED), ("active", C.RAISED_HOVER)],
          foreground=[("active", C.ACCENT)], bordercolor=[("focus", C.ACCENT)],
          lightcolor=[("focus", C.ACCENT)], darkcolor=[("focus", C.ACCENT)])
    s.configure("Header.Link.TButton", foreground=C.FG, padding=(0, 2))
    s.configure("Accent.Link.TButton", foreground=C.ACCENT)
    for name_ in ("Panel.Link.TButton", "Tab.Link.TButton"):
        s.configure("Accent." + name_, foreground=C.ACCENT)
        s.map("Accent." + name_, foreground=[("active", C.PRIMARY_HOVER)])
    s.configure("Panel.TLabel", background=C.PANEL, foreground=C.FG)
    s.configure("Tab.Data.TLabel", background=C.SURFACE, font=MONO_SMALL, foreground=C.MUTED)
    s.configure("Panel.Data.TLabel", background=C.PANEL, font=MONO_SMALL, foreground=C.MUTED)
    s.configure("Panel.TFrame", background=C.PANEL)

    field = dict(fieldbackground=C.FIELD, bordercolor=C.FIELD_EDGE, lightcolor=C.FIELD, darkcolor=C.FIELD, padding=5)
    s.configure("TEntry", **field)
    s.map("TEntry", bordercolor=[("disabled", C.BORDER), ("focus", C.ACCENT)], lightcolor=[("focus", C.FIELD)],
          fieldbackground=[("disabled", C.BG)])
    s.configure("TCombobox", background=C.FIELD, arrowsize=14, **field)
    s.map("TCombobox",
          fieldbackground=[("disabled", C.BG), ("readonly", C.FIELD)],
          background=[("disabled", C.BG), ("active", C.HOVER), ("readonly", C.FIELD)],
          foreground=[("disabled", C.DISABLED), ("readonly", C.FG)],
          selectbackground=[("readonly", C.FIELD)], selectforeground=[("readonly", C.FG)],
          bordercolor=[("disabled", C.BORDER), ("focus", C.ACCENT)], arrowcolor=[("disabled", C.DISABLED)])
    win.option_add("*TCombobox*Listbox.background", C.FIELD)
    win.option_add("*TCombobox*Listbox.foreground", C.FG)
    win.option_add("*TCombobox*Listbox.selectBackground", C.ACCENT)
    win.option_add("*TCombobox*Listbox.selectForeground", C.SEL_FG)
    win.option_add("*TCombobox*Listbox.font", FONT)
    win.option_add("*TCombobox*Listbox.relief", "flat")

    # Replace clam's tiny indicators with image elements; keep references so Tk doesn't drop them.
    # Switching palettes redraws the same images, so the elements follow without being recreated.
    icons = make_icons()
    if first:
        win._icons = {k: tk.PhotoImage(master=win, data=v) for k, v in icons.items()}
        i = win._icons
        for w, p in (("Checkbutton", "cb"), ("Radiobutton", "rb")):
            s.element_create(f"Modern.{w}.indicator", "image", i[f"{p}_off"],
                             ("disabled", "selected", i[f"{p}_dis_on"]), ("disabled", i[f"{p}_dis"]),
                             ("selected", i[f"{p}_on"]), ("active", i[f"{p}_hover"]),
                             width=28, sticky="w")  # extra width = gap before the label
            s.layout("T" + w, [(f"{w}.padding", {"sticky": "nswe", "children": [
                (f"Modern.{w}.indicator", {"side": "left", "sticky": ""}),
                (f"{w}.focus", {"side": "left", "sticky": "w", "children": [
                    (f"{w}.label", {"sticky": "nswe"})]})]})])
        s.element_create("Switch.indicator", "image", i["sw_off"],
                         ("selected", "active", i["sw_on_hover"]), ("selected", i["sw_on"]),
                         ("active", i["sw_off_hover"]), width=50, sticky="w")
        s.layout("Switch.TCheckbutton", [("Checkbutton.padding", {"sticky": "nswe", "children": [
            ("Switch.indicator", {"side": "left", "sticky": ""}),
            ("Checkbutton.focus", {"side": "left", "sticky": "w", "children": [
                ("Checkbutton.label", {"sticky": "nswe"})]})]})])
    else:
        for k, v in icons.items():
            win._icons[k].configure(data=v)
    for w in ("TCheckbutton", "TRadiobutton"):
        s.configure(w, background=C.BG, foreground=C.FG, padding=(0, 3))
        s.map(w, background=[("active", C.BG)])

    s.configure("TNotebook", background=C.BG, bordercolor=C.BORDER, lightcolor=C.BG, darkcolor=C.BG,
                tabmargins=(0, 0, 0, 0))
    s.configure("TNotebook.Tab", background=C.BG, foreground=C.MUTED, padding=(16, 7),
                bordercolor=C.BG, lightcolor=C.BG, darkcolor=C.BG, font=FONT)
    s.map("TNotebook.Tab",
          background=[("selected", C.SURFACE), ("active", C.SURFACE)],
          foreground=[("selected", C.FG), ("active", C.FG)],
          lightcolor=[("selected", C.ACCENT)], bordercolor=[("selected", C.BORDER)])
    s.configure("Tab.Switch.TCheckbutton", background=C.SURFACE)  # the switch on a tab / settings surface
    s.map("Tab.Switch.TCheckbutton", background=[("active", C.SURFACE)])
    s.configure("Tab.TFrame", background=C.SURFACE)
    for w in ("TLabel", "Muted.TLabel", "TCheckbutton", "TRadiobutton", "TLabelframe", "TFrame"):
        # widgets inside a tab sit on the slightly lighter tab surface
        s.configure("Tab." + w, background=C.SURFACE)
    s.configure("Tab.TLabelframe.Label", background=C.SURFACE, foreground=C.MUTED, font=FONT)
    s.configure("Tab.TLabelframe", bordercolor=C.SURFACE, lightcolor=C.SURFACE, darkcolor=C.SURFACE,
                relief="flat", borderwidth=0)
    s.configure("Tab.Muted.TLabel", foreground=C.MUTED)
    for w in ("Tab.TCheckbutton", "Tab.TRadiobutton"):
        s.map(w, background=[("active", C.SURFACE)])

    s.configure("Horizontal.TProgressbar", troughcolor=C.RULE, background=C.ACCENT, bordercolor=C.SURFACE,
                lightcolor=C.ACCENT, darkcolor=C.ACCENT, thickness=6)
    s.configure("Vertical.TScrollbar", background=C.SURFACE if C.DARK else C.RULE, troughcolor=C.FIELD if C.DARK else C.BG,
                bordercolor=C.FIELD if C.DARK else C.BG, lightcolor=C.SURFACE if C.DARK else C.RULE,
                darkcolor=C.SURFACE if C.DARK else C.RULE, arrowcolor=C.MUTED, gripcount=0)
    s.map("Vertical.TScrollbar", background=[("active", C.HOVER if C.DARK else C.BUTTON_EDGE)])
