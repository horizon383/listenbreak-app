"""听歇（ListenBreak）桌面端 —— Python 3 + tkinter 标准库实现的 Windows 听歌休息提醒器。

运行：python listenbreak_desktop.py   （或双击 ListenBreak.pyw / 启动听歇.bat）
数据：%APPDATA%\\ListenBreak\\state.json（可用环境变量 LISTENBREAK_HOME 改目录）
"""
from __future__ import annotations

import datetime as dt
import os
import sys
import traceback
import webbrowser

import tkinter as tk
from tkinter import filedialog, font as tkfont, messagebox

import listenbreak_core as core
from listenbreak_core import VERSION
from win_probe import IS_WINDOWS, WinProbe

try:
    import winsound
except Exception:  # 非 Windows
    winsound = None

APP_DIR = os.path.dirname(os.path.abspath(__file__))

# ---------------------------------------------------------------- 配色（与 Android 端 Ui 同一套）
DARK = {
    "bg": "#05080A", "bgTop": "#0A1411", "surface": "#11181C", "surfaceTop": "#161F23",
    "surface2": "#1B262B", "surface3": "#26343B", "text": "#F4F8F6", "sub": "#A4B2B9",
    "faint": "#77868D", "accent": "#9BF2C4", "accentHi": "#C8FFE2", "accentInk": "#04150C",
    "accentSoft": "#15382A", "good": "#8CE6B0", "warn": "#F5C56B", "danger": "#FF9087",
    "line": "#1E2A30", "border": "#243239", "heroTop": "#122B21", "heroBottom": "#0C1518",
    "heroLine": "#27483B", "warnSoft": "#33280F", "dangerSoft": "#351B1A", "info": "#87C9FF",
}
LIGHT = {
    "bg": "#EEF5F0", "bgTop": "#F8FCF9", "surface": "#FFFFFF", "surfaceTop": "#FFFEFF",
    "surface2": "#E8F1EB", "surface3": "#D7E5DC", "text": "#0B1A12", "sub": "#556A5E",
    "faint": "#7F9187", "accent": "#12875A", "accentHi": "#2AA675", "accentInk": "#FFFFFF",
    "accentSoft": "#D8EFE2", "good": "#1C9D62", "warn": "#A66A00", "danger": "#C93B30",
    "line": "#E0EBE3", "border": "#D6E5DB", "heroTop": "#E3F5EB", "heroBottom": "#FFFFFF",
    "heroLine": "#C2E1D0", "warnSoft": "#FBF0D6", "dangerSoft": "#FBE4E1", "info": "#1B6FA8",
}

TABS = (
    ("概览", "听到哪了，离休息还有多远"),
    ("记录", "这一周听得多不多"),
    ("设置", "规则、数据与排查"),
)

FONT_CANDIDATES = ("Microsoft YaHei UI", "Microsoft YaHei", "PingFang SC", "Noto Sans CJK SC",
                   "Source Han Sans SC", "Segoe UI", "Arial")


def system_prefers_dark() -> bool:
    if IS_WINDOWS:
        try:
            import winreg
            key = winreg.OpenKey(winreg.HKEY_CURRENT_USER,
                                 r"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize")
            val, _ = winreg.QueryValueEx(key, "AppsUseLightTheme")
            winreg.CloseKey(key)
            return int(val) == 0
        except Exception:
            pass
    return True


# ---------------------------------------------------------------- 小组件


class ProgressBar(tk.Canvas):
    def __init__(self, parent, app, height: int = 8, track: str = None, color: str = None):
        super().__init__(parent, height=height, bg=parent["bg"], highlightthickness=0, bd=0)
        self.app = app
        self.px_h = height
        self.track = track or app.c["surface3"]
        self.color = color or app.c["accent"]
        self.ratio = 0.0
        self.bind("<Configure>", lambda e: self._draw())

    def set(self, ratio, color=None):
        try:
            r = max(0.0, min(1.0, float(ratio or 0.0)))
        except (TypeError, ValueError):
            r = 0.0
        changed = abs(r - self.ratio) > 0.002 or (color is not None and color != self.color)
        self.ratio = r
        if color is not None:
            self.color = color
        if changed:
            self._draw()

    def _draw(self):
        self.delete("all")
        w = max(1, self.winfo_width())
        h = self.px_h
        self.create_rectangle(0, 0, w, h, fill=self.track, outline="")
        fw = int(round(w * self.ratio))
        if fw > 0:
            self.create_rectangle(0, 0, max(1, fw), h, fill=self.color, outline="")


class Ring(tk.Canvas):
    """今日额度圆环：外圈表示已用比例，中间大字是今日还可用的百分比。"""

    def __init__(self, parent, app, size: int = 132):
        super().__init__(parent, width=size, height=size, bg=parent["bg"], highlightthickness=0, bd=0)
        self.app = app
        self.size = size
        self.ratio = 0.0
        self.color = app.c["warn"]
        self.pct_text = "—"
        self.pct_color = app.c["text"]
        self._draw()

    def set(self, ratio, color=None, pct_text=None, pct_color=None):
        try:
            r = max(0.0, min(1.0, float(ratio or 0.0)))
        except (TypeError, ValueError):
            r = 0.0
        changed = abs(r - self.ratio) > 0.002
        self.ratio = r
        if color is not None and color != self.color:
            self.color = color
            changed = True
        if pct_text is not None and pct_text != self.pct_text:
            self.pct_text = pct_text
            changed = True
        if pct_color is not None and pct_color != self.pct_color:
            self.pct_color = pct_color
            changed = True
        if changed:
            self._draw()

    def _draw(self):
        c = self.app.c
        s = self.size
        self.delete("all")
        self.create_oval(7, 7, s - 7, s - 7, outline=c["surface3"], width=10)
        if self.ratio > 0.004:
            extent = -359.999 * self.ratio
            if extent <= -359.0:
                self.create_oval(7, 7, s - 7, s - 7, outline=self.color, width=10)
            else:
                self.create_arc(7, 7, s - 7, s - 7, start=90, extent=extent,
                                style="arc", outline=self.color, width=10)
        self.create_text(s / 2, s / 2 - 9, text=self.pct_text, fill=self.pct_color,
                         font=self.app.font(24, True))
        self.create_text(s / 2, s / 2 + 20, text="今日可用", fill=c["sub"],
                         font=self.app.font(9))


class ScrollFrame(tk.Frame):
    """可纵向滚动的页面容器；内容不够高时自动隐藏滚动条。"""

    def __init__(self, parent, app):
        super().__init__(parent, bg=app.c["bg"])
        self.app = app
        self.canvas = tk.Canvas(self, bg=app.c["bg"], highlightthickness=0, bd=0)
        self.vsb = tk.Scrollbar(self, orient="vertical", command=self.canvas.yview, width=10)
        self.canvas.configure(yscrollcommand=self._on_scroll)
        self.canvas.pack(side="left", fill="both", expand=True)
        self.inner = tk.Frame(self.canvas, bg=app.c["bg"])
        self.win = self.canvas.create_window((0, 0), window=self.inner, anchor="nw")
        self.inner.bind("<Configure>", self._on_inner)
        self.canvas.bind("<Configure>", self._on_canvas)
        self._sb_shown = False

    def _on_scroll(self, lo, hi):
        if float(lo) <= 0.0 and float(hi) >= 1.0:
            if self._sb_shown:
                self.vsb.pack_forget()
                self._sb_shown = False
        else:
            if not self._sb_shown:
                self.vsb.pack(side="right", fill="y")
                self._sb_shown = True
        self.vsb.set(lo, hi)

    def _on_inner(self, _e=None):
        self.canvas.configure(scrollregion=self.canvas.bbox("all"))

    def _on_canvas(self, e):
        self.canvas.itemconfigure(self.win, width=e.width)

    def scroll_units(self, units: int):
        if self._sb_shown:
            self.canvas.yview_scroll(units, "units")


class Segmented(tk.Frame):
    def __init__(self, parent, app, options, value, on_change):
        super().__init__(parent, bg=app.c["surface2"], highlightthickness=1,
                         highlightbackground=app.c["line"])
        self.app = app
        self.value = value
        self.on_change = on_change
        self.btns = {}
        for key, label in options:
            b = tk.Label(self, text=label, padx=14, pady=6, cursor="hand2", font=app.font(10, True))
            b.pack(side="left", padx=3, pady=3)
            b.bind("<Button-1>", lambda e, k=key: self.select(k))
            self.btns[key] = b
        self._paint()

    def select(self, key):
        if key == self.value:
            return
        self.value = key
        self._paint()
        self.on_change(key)

    def _paint(self):
        c = self.app.c
        for k, b in self.btns.items():
            if k == self.value:
                b.configure(bg=c["accent"], fg=c["accentInk"])
            else:
                b.configure(bg=c["surface2"], fg=c["sub"])


# ---------------------------------------------------------------- 主程序


class App:
    def __init__(self):
        self.root = tk.Tk()
        self.root.title("听歇 ListenBreak")
        try:
            self._icon = tk.PhotoImage(file=os.path.join(APP_DIR, "assets", "app.png"))
            self.root.iconphoto(True, self._icon)
        except Exception:
            self._icon = None

        self.data_dir = core.default_data_dir()
        try:
            os.makedirs(self.data_dir, exist_ok=True)
        except OSError:
            pass
        self.store = core.StateStore(os.path.join(self.data_dir, "state.json"))
        self.engine = core.ListenBreakEngine(self.store)
        self.engine.notify = self.on_engine_event
        self.probe = WinProbe(interval=0.5)
        self.probe.start()

        self.current_tab = 0
        self.theme_mode = self.store.settings.get("theme", "dark")
        self.dark = self._resolve_dark()
        self.c = DARK if self.dark else LIGHT
        self.family = self._pick_font()

        self.strong_win = None
        self._strong_is_test = False
        self.toasts = []
        self._active_dialog = None
        self._closing = False
        self._hist_sig = None
        self._chart_sig = None
        self._chart_data = [0.0] * 30
        self._chart_labels = ("", "")
        self._pause_shown = None
        self._welcome_card = None
        self._rest_packed = False

        self._setup_window()
        self.build_ui()
        self.root.protocol("WM_DELETE_WINDOW", self.on_close)
        self.root.bind_all("<MouseWheel>", self._on_wheel)
        self.root.after(600, self._tick)

    # ------------------------------------------------ 基础

    def font(self, size: int, bold: bool = False):
        return (self.family, size, "bold") if bold else (self.family, size)

    def _pick_font(self) -> str:
        try:
            fams = set(tkfont.families(self.root))
        except Exception:
            fams = set()
        for name in FONT_CANDIDATES:
            if name in fams:
                return name
        return "TkDefaultFont"

    def _resolve_dark(self) -> bool:
        mode = self.store.settings.get("theme", "dark")
        if mode == "light":
            return False
        if mode == "dark":
            return True
        return system_prefers_dark()

    def _setup_window(self):
        sw = self.root.winfo_screenwidth()
        sh = self.root.winfo_screenheight()
        w = 540
        h = max(600, min(900, sh - 90))
        x = max(0, (sw - w) // 2)
        y = max(0, (sh - h) // 2 - 12)
        self.root.geometry(f"{w}x{h}+{x}+{y}")
        self.root.minsize(480, 560)

    def _log_error(self, where: str):
        try:
            with open(os.path.join(self.data_dir, "error.log"), "a", encoding="utf-8") as f:
                f.write(f"[{dt.datetime.now().isoformat(timespec='seconds')}] {where}\n"
                        f"{traceback.format_exc()}\n")
        except OSError:
            pass

    # ------------------------------------------------ 控件工厂

    def card(self, parent, bg: str = None, pad: int = 0):
        c = self.c
        return tk.Frame(parent, bg=bg or c["surface"], highlightthickness=1,
                        highlightbackground=c["border"])

    def button(self, parent, text, command, kind: str = "primary", **kw):
        c = self.c
        if kind == "primary":
            bg, fg, hover = c["accent"], c["accentInk"], c["accentHi"]
        elif kind == "danger":
            bg, fg, hover = c["dangerSoft"], c["danger"], c["dangerSoft"]
        else:
            bg, fg, hover = c["surface2"], c["text"], c["surface3"]
        b = tk.Button(parent, text=text, command=command, bg=bg, fg=fg,
                      activebackground=hover, activeforeground=fg, relief="flat", bd=0,
                      highlightthickness=0, cursor="hand2",
                      font=self.font(10, kind == "primary"), padx=12, pady=8, **kw)
        b._base_bg = bg
        b._hover_bg = hover
        b.bind("<Enter>", lambda e, w=b: self._btn_hover(w, True))
        b.bind("<Leave>", lambda e, w=b: self._btn_hover(w, False))
        return b

    def _btn_hover(self, w, inside: bool):
        try:
            if str(w["state"]) == "disabled":
                return
            w.configure(bg=w._hover_bg if inside else w._base_bg)
        except tk.TclError:
            pass

    def _set_btn_kind(self, btn, kind: str):
        c = self.c
        if kind == "primary":
            bg, fg, hover = c["accent"], c["accentInk"], c["accentHi"]
        else:
            bg, fg, hover = c["surface2"], c["text"], c["surface3"]
        btn._base_bg = bg
        btn._hover_bg = hover
        btn.configure(bg=bg, fg=fg, activebackground=hover, activeforeground=fg)

    # ------------------------------------------------ 界面搭建

    def build_ui(self):
        c = self.c
        self.root.configure(bg=c["bg"])
        old = getattr(self, "main", None)
        if old is not None:
            try:
                old.destroy()
            except tk.TclError:
                pass

        self.main = tk.Frame(self.root, bg=c["bg"])
        self.main.pack(fill="both", expand=True, padx=14, pady=(10, 0))

        head = tk.Frame(self.main, bg=c["bg"])
        head.pack(fill="x", padx=6)
        tk.Label(head, text="听歇", font=self.font(18, True), bg=c["bg"], fg=c["text"]).pack(side="left")
        tk.Label(head, text="听歌的时候，也看一眼耳朵还剩多少", font=self.font(9),
                 bg=c["bg"], fg=c["faint"]).pack(side="left", padx=(10, 0), pady=(8, 0))
        tk.Label(head, text=f"桌面端 {VERSION}", font=self.font(9),
                 bg=c["bg"], fg=c["faint"]).pack(side="right", pady=(8, 0))

        tabs = tk.Frame(self.main, bg=c["bg"])
        tabs.pack(fill="x", padx=2, pady=(8, 8))
        self.tab_widgets = []
        for i, (title, sub) in enumerate(TABS):
            cell = tk.Frame(tabs, bg=c["bg"], cursor="hand2")
            cell.pack(side="left", expand=True, fill="x")
            lab = tk.Label(cell, text=title, font=self.font(12, True), bg=c["bg"], anchor="w")
            sublab = tk.Label(cell, text=sub, font=self.font(8), bg=c["bg"], fg=c["faint"], anchor="w")
            ind = tk.Frame(cell, height=2, bg=c["bg"])
            lab.pack(fill="x", padx=(6, 0))
            sublab.pack(fill="x", padx=(6, 0), pady=(1, 6))
            ind.pack(fill="x")
            for w in (cell, lab, sublab, ind):
                w.bind("<Button-1>", lambda e, idx=i: self.switch_tab(idx))
            self.tab_widgets.append((cell, lab, sublab, ind))

        self._hist_sig = None
        self._chart_sig = None
        self._pause_shown = None
        self._welcome_card = None
        self._rest_packed = False
        self.pages = []
        for _ in range(3):
            page = ScrollFrame(self.main, self)
            self.pages.append(page)

        self._build_overview(self.pages[0].inner)
        self._build_history(self.pages[1].inner)
        self._build_settings(self.pages[2].inner)
        self._paint_tabs()
        self.switch_tab(self.current_tab, rebuild=False)

    def _paint_tabs(self):
        c = self.c
        for i, (_cell, lab, sublab, ind) in enumerate(self.tab_widgets):
            active = i == self.current_tab
            lab.configure(fg=c["text"] if active else c["sub"])
            sublab.configure(fg=c["sub"] if active else c["faint"])
            ind.configure(bg=c["accent"] if active else c["bg"])

    def switch_tab(self, idx: int, rebuild: bool = True):
        if idx < 0 or idx >= len(self.pages):
            return
        self.current_tab = idx
        for i, page in enumerate(self.pages):
            if i == idx:
                page.pack(fill="both", expand=True, pady=(0, 8))
            else:
                page.pack_forget()
        if rebuild:
            self._paint_tabs()
        try:
            self.pages[idx].canvas.yview_moveto(0)
        except tk.TclError:
            pass
        self.refresh_current()

    def _on_wheel(self, event):
        try:
            page = self.pages[self.current_tab]
        except Exception:
            return
        canvas = page.canvas
        x, y = event.x_root, event.y_root
        cx, cy = canvas.winfo_rootx(), canvas.winfo_rooty()
        if cx <= x <= cx + canvas.winfo_width() and cy <= y <= cy + canvas.winfo_height():
            d = getattr(event, "delta", 0) or 0
            steps = int(-d / 120)
            if steps == 0:
                steps = -1 if d > 0 else 1
            page.scroll_units(steps * 3)

    # ------------------------------------------------ 概览页

    def _build_overview(self, parent):
        c = self.c
        wrap = 440
        parent.configure(bg=c["bg"])

        # 休息倒计时条（有休息倒计时时才显示）
        rc = tk.Frame(parent, bg=c["accentSoft"], highlightthickness=1,
                      highlightbackground=c["accent"])
        self.rest_card = rc
        rin = tk.Frame(rc, bg=c["accentSoft"])
        rin.pack(fill="x", padx=16, pady=12)
        rtop = tk.Frame(rin, bg=c["accentSoft"])
        rtop.pack(fill="x")
        tk.Label(rtop, text="休息中 · 摘下耳机，让耳朵安静一会儿", font=self.font(10, True),
                 bg=c["accentSoft"], fg=c["accent"], anchor="w").pack(side="left")
        self.rest_lbl = tk.Label(rtop, text="5:00", font=self.font(14, True),
                                 bg=c["accentSoft"], fg=c["text"])
        self.rest_lbl.pack(side="right")
        self.rest_bar = ProgressBar(rin, self, height=6, track=c["surface3"], color=c["accent"])
        self.rest_bar.pack(fill="x", pady=(8, 0))
        rbot = tk.Frame(rin, bg=c["accentSoft"])
        rbot.pack(fill="x", pady=(8, 0))
        tk.Label(rbot, text="安静休息 5–10 分钟。音乐继续播放也不会中断倒计时。",
                 font=self.font(8), bg=c["accentSoft"], fg=c["sub"], anchor="w").pack(side="left")
        self.button(rbot, "休息好了", self.on_rest_done, "ghost").pack(side="right")

        # 现在：主卡
        now = tk.Frame(parent, bg=c["heroTop"], highlightthickness=1,
                       highlightbackground=c["heroLine"])
        now.pack(fill="x", pady=(0, 10))
        self.now_card = now
        body = tk.Frame(now, bg=c["heroTop"])
        body.pack(fill="x", padx=18, pady=16)

        row = tk.Frame(body, bg=c["heroTop"])
        row.pack(fill="x")
        tk.Label(row, text="现在", font=self.font(9, True), bg=c["heroTop"],
                 fg=c["sub"]).pack(side="left")
        self.chip = tk.Label(row, text="监听中", font=self.font(9, True), bg=c["accentSoft"],
                             fg=c["accent"], padx=9, pady=3)
        self.chip.pack(side="right")

        self.lbl_track = tk.Label(body, text="没有在放音乐", font=self.font(18, True),
                                  bg=c["heroTop"], fg=c["sub"], anchor="w", justify="left",
                                  wraplength=wrap)
        self.lbl_track.pack(fill="x", pady=(8, 0))
        self.lbl_track_sub = tk.Label(body, text="", font=self.font(9), bg=c["heroTop"],
                                      fg=c["faint"], anchor="w", justify="left", wraplength=wrap)
        self.lbl_track_sub.pack(fill="x", pady=(3, 0))

        self.lbl_round = tk.Label(body, text="本轮已听 0 分 · 未到提醒点", font=self.font(10),
                                  bg=c["heroTop"], fg=c["sub"], anchor="w", justify="left",
                                  wraplength=wrap)
        self.lbl_round.pack(fill="x", pady=(10, 0))
        self.round_bar = ProgressBar(body, self, height=6, track=c["heroLine"], color=c["accent"])
        self.round_bar.pack(fill="x", pady=(6, 0))

        self.lbl_vol = tk.Label(body, text="音量 —", font=self.font(9), bg=c["heroTop"],
                                fg=c["faint"], anchor="w")
        self.lbl_vol.pack(fill="x", pady=(8, 0))
        self.lbl_device = tk.Label(body, text="", font=self.font(9), bg=c["heroTop"],
                                   fg=c["faint"], anchor="w", justify="left", wraplength=wrap)
        self.lbl_device.pack(fill="x", pady=(2, 0))

        act = tk.Frame(body, bg=c["heroTop"])
        act.pack(fill="x", pady=(12, 0))
        self.btn_pause = self.button(act, "暂停提醒 1 小时", self.on_pause_toggle)
        self.btn_pause.pack(side="left", fill="x", expand=True)
        self.button(act, "记一次暴露", self.open_exposure_dialog, "ghost").pack(side="left", padx=(8, 0))

        # 今天的额度
        dose = self.card(parent)
        dose.pack(fill="x", pady=(0, 10))
        db = tk.Frame(dose, bg=c["surface"])
        db.pack(fill="x", padx=18, pady=16)

        top = tk.Frame(db, bg=c["surface"])
        top.pack(fill="x")
        ring_wrap = tk.Frame(top, bg=c["surface"], width=132, height=132)
        ring_wrap.pack(side="left")
        ring_wrap.pack_propagate(False)
        self.ring = Ring(ring_wrap, self, size=132)
        self.ring.place(relx=0.5, rely=0.5, anchor="center")

        right = tk.Frame(top, bg=c["surface"])
        right.pack(side="left", fill="x", expand=True, padx=(14, 0))
        tk.Label(right, text="今天的额度", font=self.font(9, True), bg=c["surface"],
                 fg=c["sub"], anchor="w").pack(anchor="w")
        self.lbl_left_cap = tk.Label(right, text="按当前音量还能听", font=self.font(9),
                                     bg=c["surface"], fg=c["sub"], anchor="w", justify="left")
        self.lbl_left_cap.pack(anchor="w", pady=(7, 0))
        self.lbl_left = tk.Label(right, text="—", font=self.font(16, True), bg=c["surface"],
                                 fg=c["text"], anchor="w", justify="left", wraplength=260)
        self.lbl_left.pack(anchor="w", pady=(2, 0))
        self.lbl_ref = tk.Label(right, text="成人 · 80 dB 参照", font=self.font(9),
                                bg=c["surface"], fg=c["accent"], anchor="w")
        self.lbl_ref.pack(anchor="w", pady=(7, 0))

        leg = tk.Frame(db, bg=c["surface"])
        leg.pack(fill="x", pady=(12, 0))
        self.lbl_used = tk.Label(leg, text="今日已用 0%", font=self.font(9, True),
                                 bg=c["surface"], fg=c["warn"])
        self.lbl_used.pack(side="left")
        self.lbl_remain = tk.Label(leg, text="本周剩 100%", font=self.font(9, True),
                                   bg=c["surface"], fg=c["accent"])
        self.lbl_remain.pack(side="left", padx=(12, 0))

        wb = tk.Frame(db, bg=c["surface2"], highlightthickness=1, highlightbackground=c["line"])
        wb.pack(fill="x", pady=(12, 0))
        wbi = tk.Frame(wb, bg=c["surface2"])
        wbi.pack(fill="x", padx=12, pady=10)
        self.lbl_week = tk.Label(wbi, text="本周总额度", font=self.font(9, True),
                                 bg=c["surface2"], fg=c["sub"], anchor="w")
        self.lbl_week.pack(fill="x")
        self.week_bar = ProgressBar(wbi, self, height=8, track=c["surface3"], color=c["accent"])
        self.week_bar.pack(fill="x", pady=(8, 0))

        self.lbl_foot = tk.Label(
            db, text="日额度 = 周总额度 ÷ 7；提醒与累计上限仍按周总额度。"
                     "音量按系统音量条估算，不是声级计。",
            font=self.font(8), bg=c["surface"], fg=c["sub"], anchor="w", justify="left",
            wraplength=wrap)
        self.lbl_foot.pack(fill="x", pady=(10, 0))

        # 今天三格
        today = self.card(parent)
        today.pack(fill="x", pady=(0, 10))
        tb = tk.Frame(today, bg=c["surface"])
        tb.pack(fill="x", padx=18, pady=14)
        tk.Label(tb, text="今天", font=self.font(9, True), bg=c["surface"],
                 fg=c["sub"], anchor="w").pack(anchor="w")
        cols = tk.Frame(tb, bg=c["surface"])
        cols.pack(fill="x", pady=(10, 0))
        self.tiles = []
        for i, name in enumerate(("耳机", "外放", "提醒")):
            if i > 0:
                tk.Frame(cols, bg=c["line"], width=1, height=40).pack(side="left", padx=(4, 10))
            col = tk.Frame(cols, bg=c["surface"])
            col.pack(side="left", fill="x", expand=True)
            tk.Label(col, text=name, font=self.font(9), bg=c["surface"],
                     fg=c["sub"], anchor="w").pack(anchor="w")
            val = tk.Label(col, text="0", font=self.font(16, True), bg=c["surface"],
                           fg=c["text"], anchor="w")
            val.pack(anchor="w", pady=(4, 0))
            self.tiles.append(val)

        # 欢迎卡（未点「知道了」且还没有任何记录时显示）
        if not bool(self.store.settings.get("welcome_done", False)):
            wc = self.card(parent)
            wc.pack(fill="x", pady=(0, 10))
            self._welcome_card = wc
            wb2 = tk.Frame(wc, bg=c["surface"])
            wb2.pack(fill="x", padx=18, pady=14)
            tk.Label(wb2, text="欢迎使用听歇", font=self.font(9, True), bg=c["surface"],
                     fg=c["sub"], anchor="w").pack(anchor="w")
            tk.Label(wb2, text="播放一首歌，开始第一轮", font=self.font(14, True),
                     bg=c["surface"], fg=c["text"], anchor="w").pack(anchor="w", pady=(4, 0))
            trigger = int(self.store.settings.get("trigger_min", 40))
            unit = "秒" if self.store.settings.get("debug_thresholds") else "分钟"
            tk.Label(wb2, text=f"打开任意播放器放音乐，听满 {trigger} {unit}我会提醒你歇一会儿。"
                               "只读取系统媒体会话和系统音量，不录音、不读通知内容。",
                     font=self.font(9), bg=c["surface"], fg=c["sub"], anchor="w",
                     justify="left", wraplength=wrap).pack(anchor="w", pady=(8, 0))
            foot = tk.Frame(wb2, bg=c["surface"])
            foot.pack(fill="x", pady=(8, 0))
            tk.Label(foot, text="不录音 · 只看播放状态和音量", font=self.font(8),
                     bg=c["surface"], fg=c["sub"]).pack(side="left")
            ok = tk.Label(foot, text="知道了", font=self.font(10, True), bg=c["surface"],
                          fg=c["accent"], cursor="hand2", padx=8, pady=3)
            ok.pack(side="right")
            ok.bind("<Button-1>", lambda e: self.hide_welcome())

    def hide_welcome(self):
        s = self.store.settings
        s["welcome_done"] = True
        self.store.save()
        wc = self._welcome_card
        self._welcome_card = None
        if wc is not None:
            try:
                wc.pack_forget()
            except tk.TclError:
                pass

    # ------------------------------------------------ 记录页

    def _build_history(self, parent):
        c = self.c
        wrap = 440
        parent.configure(bg=c["bg"])

        # 本周复盘
        recap = self.card(parent)
        recap.pack(fill="x", pady=(0, 10))
        rb = tk.Frame(recap, bg=c["surface"])
        rb.pack(fill="x", padx=18, pady=16)
        head = tk.Frame(rb, bg=c["surface"])
        head.pack(fill="x")
        tk.Label(head, text="本周复盘", font=self.font(9, True), bg=c["surface"],
                 fg=c["sub"]).pack(side="left")
        tk.Label(head, text="周一至今", font=self.font(8), bg=c["surface"],
                 fg=c["faint"]).pack(side="right")
        cols = tk.Frame(rb, bg=c["surface"])
        cols.pack(fill="x", pady=(12, 0))
        self.week_tiles = []
        for i, name in enumerate(("耳机", "外放", "提醒")):
            if i > 0:
                tk.Frame(cols, bg=c["line"], width=1, height=38).pack(side="left", padx=(4, 10))
            col = tk.Frame(cols, bg=c["surface"])
            col.pack(side="left", fill="x", expand=True)
            tk.Label(col, text=name, font=self.font(9), bg=c["surface"],
                     fg=c["sub"], anchor="w").pack(anchor="w")
            v = tk.Label(col, text="0 分", font=self.font(15, True), bg=c["surface"],
                         fg=c["text"], anchor="w")
            v.pack(anchor="w", pady=(4, 0))
            self.week_tiles.append(v)

        # 近 30 天剂量柱状图
        chart = self.card(parent)
        chart.pack(fill="x", pady=(0, 10))
        cb = tk.Frame(chart, bg=c["surface"])
        cb.pack(fill="x", padx=18, pady=16)
        ch = tk.Frame(cb, bg=c["surface"])
        ch.pack(fill="x")
        tk.Label(ch, text="近 30 天", font=self.font(9, True), bg=c["surface"],
                 fg=c["sub"]).pack(side="left")
        self.lbl_peak = tk.Label(ch, text="还没有记录", font=self.font(9, True),
                                 bg=c["surface"], fg=c["accent"])
        self.lbl_peak.pack(side="right")
        self.chart = tk.Canvas(cb, height=140, bg=c["surface"], highlightthickness=0, bd=0)
        self.chart.pack(fill="x", pady=(8, 4))
        self.chart.bind("<Configure>", lambda e: self._draw_chart(force=True))
        tk.Label(cb, text="柱高 = 当天剂量占周额度的百分比", font=self.font(8),
                 bg=c["surface"], fg=c["sub"], anchor="w").pack(anchor="w")

        # 最近 7 天
        lst = self.card(parent)
        lst.pack(fill="x", pady=(0, 10))
        lb = tk.Frame(lst, bg=c["surface"])
        lb.pack(fill="x", padx=18, pady=14)
        tk.Label(lb, text="最近 7 天", font=self.font(9, True), bg=c["surface"],
                 fg=c["sub"], anchor="w").pack(anchor="w")
        self.hist_rows = []
        for i in range(7):
            if i > 0:
                tk.Frame(lb, bg=c["line"], height=1).pack(fill="x", pady=(6, 0))
            row = tk.Frame(lb, bg=c["surface"])
            row.pack(fill="x", pady=(8, 0))
            left = tk.Label(row, text="", font=self.font(10, True), bg=c["surface"],
                            fg=c["text"], width=5, anchor="w")
            left.pack(side="left")
            midbox = tk.Frame(row, bg=c["surface"])
            midbox.pack(side="left", fill="x", expand=True)
            m1 = tk.Label(midbox, text="耳机 —", font=self.font(10), bg=c["surface"],
                          fg=c["text"], anchor="w")
            m1.pack(anchor="w")
            m2 = tk.Label(midbox, text="—", font=self.font(8), bg=c["surface"],
                          fg=c["sub"], anchor="w")
            m2.pack(anchor="w")
            right = tk.Label(row, text="—", font=self.font(10, True), bg=c["surface"],
                             fg=c["faint"], anchor="e")
            right.pack(side="right")
            self.hist_rows.append((left, m1, m2, right))

        # 操作
        act = tk.Frame(parent, bg=c["bg"])
        act.pack(fill="x", pady=(0, 10))
        self.button(act, "导出 CSV", self.export_csv, "ghost").pack(side="left", fill="x", expand=True)
        self.button(act, "生成本周复盘", self.show_current_digest, "ghost").pack(
            side="left", fill="x", expand=True, padx=(8, 0))

        # 电脑之外的暴露
        ex = self.card(parent)
        ex.pack(fill="x", pady=(0, 10))
        eb = tk.Frame(ex, bg=c["surface"])
        eb.pack(fill="x", padx=18, pady=16)
        tk.Label(eb, text="电脑之外的暴露", font=self.font(13, True), bg=c["surface"],
                 fg=c["text"], anchor="w").pack(anchor="w")
        tk.Label(eb, text="演唱会、夜店、KTV、摩托风噪", font=self.font(9), bg=c["surface"],
                 fg=c["sub"], anchor="w").pack(anchor="w", pady=(3, 0))
        tk.Label(eb, text="一次可能顶好几天的额度。这里手动记一笔，会算进当天的剂量。",
                 font=self.font(9), bg=c["surface"], fg=c["sub"], anchor="w",
                 justify="left", wraplength=wrap).pack(anchor="w", pady=(8, 0))
        self.button(eb, "记一次暴露", self.open_exposure_dialog).pack(fill="x", pady=(10, 0))

    def _draw_chart(self, force: bool = False):
        if not hasattr(self, "chart"):
            return
        data = self._chart_data
        sig = tuple(int(round(max(0.0, v) * 10)) for v in data)
        if not force and sig == self._chart_sig:
            return
        self._chart_sig = sig
        c = self.c
        cv = self.chart
        try:
            cv.delete("all")
            w = cv.winfo_width()
            h = cv.winfo_height()
        except tk.TclError:
            return
        if w < 60:
            w = 440
        if h < 40:
            h = 140
        n = len(data)
        pad = 2
        base_y = h - 16
        top_y = 6
        peak = max(data) if data else 0.0
        scale = max(peak * 1.1, 8.0)
        gap = 3
        bar_w = max(2.0, (w - 2 * pad - gap * (n - 1)) / float(n))
        cv.create_line(pad, base_y, w - pad, base_y, fill=c["line"])
        for i, p in enumerate(data):
            x0 = pad + i * (bar_w + gap)
            v = max(0.0, p)
            bh = (base_y - top_y) * min(1.0, v / scale) if v > 0 else 0.0
            if v > 0:
                bh = max(2.0, bh)
                if i == n - 1:
                    color = c["accent"]
                elif v >= 100.0:
                    color = c["danger"]
                elif v >= 50.0:
                    color = c["warn"]
                else:
                    color = c["surface3"]
                cv.create_rectangle(x0, base_y - bh, x0 + bar_w, base_y, fill=color, outline="")
        first_lbl, last_lbl = self._chart_labels
        if first_lbl:
            cv.create_text(pad, h - 1, text=first_lbl, anchor="sw", fill=c["faint"],
                           font=self.font(8))
        if last_lbl:
            cv.create_text(w - pad, h - 1, text=last_lbl, anchor="se", fill=c["faint"],
                           font=self.font(8))

    # ------------------------------------------------ 设置页

    def _build_settings(self, parent):
        c = self.c
        wrap = 420
        parent.configure(bg=c["bg"])
        s = self.store.settings

        # 外观
        card = self.card(parent)
        card.pack(fill="x", pady=(0, 10))
        b = tk.Frame(card, bg=c["surface"])
        b.pack(fill="x", padx=18, pady=14)
        tk.Label(b, text="外观", font=self.font(9, True), bg=c["surface"],
                 fg=c["sub"], anchor="w").pack(anchor="w")
        Segmented(b, self, (("dark", "深色"), ("system", "跟随系统"), ("light", "浅色")),
                  self.theme_mode, self.on_theme_change).pack(anchor="w", pady=(8, 0))

        # 提醒与剂量
        card = self.card(parent)
        card.pack(fill="x", pady=(0, 10))
        b = tk.Frame(card, bg=c["surface"])
        b.pack(fill="x", padx=18, pady=14)
        tk.Label(b, text="提醒与剂量", font=self.font(9, True), bg=c["surface"],
                 fg=c["sub"], anchor="w").pack(anchor="w")
        self.row_timing = self._setting_row(b, "提醒时机", "", self.open_timing_dialog)
        self.row_style = self._setting_row(b, "提醒方式", "", self.open_style_dialog)
        self.row_dose = self._setting_row(b, "剂量与音量", "", self.open_dose_dialog)
        self.row_output = self._setting_row(b, "输出设备识别", "", self.open_output_dialog)
        self.lbl_debug_hint = tk.Label(b, text="", font=self.font(9), bg=c["surface"],
                                       fg=c["warn"], anchor="w")
        self.lbl_debug_hint.pack(fill="x", pady=(6, 0))
        self.var_debug = tk.BooleanVar(value=bool(s.get("debug_thresholds", False)))
        tk.Checkbutton(b, text="调试模式（阈值按秒计时，便于验证提醒）",
                       variable=self.var_debug, command=self.on_debug_toggle,
                       bg=c["surface"], fg=c["sub"], activebackground=c["surface"],
                       activeforeground=c["text"], selectcolor=c["surface2"],
                       highlightthickness=0, bd=0, font=self.font(9), anchor="w",
                       cursor="hand2").pack(anchor="w", pady=(6, 0))

        # 本机数据
        card = self.card(parent)
        card.pack(fill="x", pady=(0, 10))
        b = tk.Frame(card, bg=c["surface"])
        b.pack(fill="x", padx=18, pady=14)
        tk.Label(b, text="本机数据", font=self.font(9, True), bg=c["surface"],
                 fg=c["sub"], anchor="w").pack(anchor="w")
        tk.Label(b, text="数据只存在本机，不联网、不上传。", font=self.font(9),
                 bg=c["surface"], fg=c["sub"], anchor="w").pack(anchor="w", pady=(4, 0))
        tk.Label(b, text=self.data_dir, font=self.font(8), bg=c["surface"], fg=c["faint"],
                 anchor="w", justify="left", wraplength=wrap).pack(anchor="w", pady=(4, 0))
        r1 = tk.Frame(b, bg=c["surface"])
        r1.pack(fill="x", pady=(10, 0))
        self.button(r1, "打开数据文件夹", self.open_data_dir, "ghost").pack(
            side="left", fill="x", expand=True)
        self.button(r1, "导入 Android 历史 CSV", self.import_csv, "ghost").pack(
            side="left", fill="x", expand=True, padx=(8, 0))
        r2 = tk.Frame(b, bg=c["surface"])
        r2.pack(fill="x", pady=(8, 0))
        self.button(r2, "导出 CSV", self.export_csv, "ghost").pack(
            side="left", fill="x", expand=True)

        # 工具
        card = self.card(parent)
        card.pack(fill="x", pady=(0, 10))
        b = tk.Frame(card, bg=c["surface"])
        b.pack(fill="x", padx=18, pady=14)
        tk.Label(b, text="工具", font=self.font(9, True), bg=c["surface"],
                 fg=c["sub"], anchor="w").pack(anchor="w")
        grid = tk.Frame(b, bg=c["surface"])
        grid.pack(fill="x", pady=(8, 0))
        tools = (
            ("测试强提醒", self.test_strong),
            ("测试弱提醒", self.test_weak),
            ("重置本轮计时", self.reset_round),
            ("重置今日统计", self.reset_today),
            ("查看诊断", self.show_diagnostics),
            ("生成本周复盘", self.show_current_digest),
        )
        for i, (label, cmd) in enumerate(tools):
            bt = self.button(grid, label, cmd, "ghost")
            bt.grid(row=i // 2, column=i % 2, sticky="ew", padx=(0 if i % 2 == 0 else 4, 0), pady=3)
        grid.grid_columnconfigure(0, weight=1)
        grid.grid_columnconfigure(1, weight=1)

        # 依据
        card = self.card(parent)
        card.pack(fill="x", pady=(0, 10))
        b = tk.Frame(card, bg=c["surface"])
        b.pack(fill="x", padx=18, pady=14)
        tk.Label(b, text="依据", font=self.font(9, True), bg=c["surface"],
                 fg=c["sub"], anchor="w").pack(anchor="w")
        tk.Label(b, text="WHO–ITU H.870：成人 80 dB × 40 小时/周；儿童 75 dB × 40 小时/周。"
                        "单次连续不超过 60 分钟，每 45–60 分钟休息 5–10 分钟。",
                 font=self.font(9), bg=c["surface"], fg=c["sub"], anchor="w",
                 justify="left", wraplength=wrap).pack(anchor="w", pady=(6, 0))
        tk.Label(b, text="突发性耳聋是耳科急症：出现耳鸣、耳闷、听力突然下降请尽快就医。"
                        "毛细胞不会再生。",
                 font=self.font(9), bg=c["surface"], fg=c["warn"], anchor="w",
                 justify="left", wraplength=wrap).pack(anchor="w", pady=(6, 0))
        tk.Label(b, text=f"听歇 {VERSION} 桌面端 · 本地运行，不联网", font=self.font(8),
                 bg=c["surface"], fg=c["faint"], anchor="w").pack(anchor="w", pady=(10, 0))

    def _setting_row(self, parent, title: str, sub: str, command):
        c = self.c
        row = tk.Frame(parent, bg=c["surface2"], cursor="hand2")
        row.pack(fill="x", pady=(8, 0))
        inner = tk.Frame(row, bg=c["surface2"])
        inner.pack(fill="x", padx=12, pady=9)
        tl = tk.Label(inner, text=title, font=self.font(11, True), bg=c["surface2"],
                      fg=c["text"], anchor="w")
        tl.pack(anchor="w")
        sl = tk.Label(inner, text=sub, font=self.font(9), bg=c["surface2"], fg=c["sub"],
                      anchor="w", justify="left", wraplength=330)
        sl.pack(anchor="w", pady=(2, 0))
        chev = tk.Label(row, text="›", font=self.font(16), bg=c["surface2"], fg=c["faint"])
        chev.place(relx=0.97, rely=0.5, anchor="e")
        for w in (row, inner, tl, sl, chev):
            w.bind("<Button-1>", lambda e, c_=command: c_())
        return sl

    # ------------------------------------------------ 刷新

    def refresh_current(self):
        try:
            if self.current_tab == 0:
                self.refresh_overview()
            elif self.current_tab == 1:
                self.refresh_history()
            else:
                self.refresh_settings()
        except tk.TclError:
            pass
        except Exception:
            self._log_error("refresh_current")

    def refresh_all(self):
        for fn in (self.refresh_overview, self.refresh_history, self.refresh_settings):
            try:
                fn()
            except tk.TclError:
                pass
            except Exception:
                self._log_error("refresh_all")

    def refresh_overview(self):
        c = self.c
        e = self.engine
        s = e.summary_dict()
        sample = self.probe.latest() if self.probe is not None else None
        alive = self.probe is not None and self.probe.is_alive()

        if alive:
            self.chip.configure(text="监听中", bg=c["accentSoft"], fg=c["accent"])
        else:
            self.chip.configure(text="未连接", bg=c["surface2"], fg=c["warn"])

        if alive:
            track = e.current_track()
            playing = e.is_playing_now() and bool(track or e.cur_app)
            if playing:
                self.lbl_track.configure(text=track or (e.cur_app or "正在播放"), fg=c["text"])
                sub = []
                if sample is not None and sample.app:
                    sub.append(sample.app)
                if e.last_source == "smtc":
                    sub.append("系统媒体会话")
                elif e.last_source == "peak":
                    sub.append("按输出峰值估算（未识别曲目）")
                self.lbl_track_sub.configure(text=" · ".join(sub))
            else:
                self.lbl_track.configure(text="没有在放音乐", fg=c["sub"])
                err = (sample.error if sample is not None else "") or ""
                if err:
                    self.lbl_track_sub.configure(text=err[:80])
                else:
                    self.lbl_track_sub.configure(text="打开任意播放器放首歌，就会开始计时")
        else:
            self.lbl_track.configure(text="监听未连接", fg=c["sub"])
            self.lbl_track_sub.configure(text="后台采样线程没有在运行，请重新打开听歇")

        trigger_ms = int(e.settings.get("trigger_min", 40)) * (1000 if e.debug else 60000)
        ratio = min(1.0, (e.session_ms / float(trigger_ms)) if trigger_ms > 0 else 0.0)
        self.lbl_round.configure(
            text="本轮已听 " + core.fmt_short(e.session_ms)
                 + (" · 已到待提醒，等这首结束" if e.armed else " · 未到提醒点"))
        self.round_bar.set(ratio, c["warn"] if e.armed else c["accent"])

        child = s["child"]
        self.lbl_vol.configure(
            text=f"音量 {e.volume_pct}% · 估计 {e.current_db()} dB · "
                 f"{'儿童' if child else '成人'}参照")
        dev = e.device_name or ""
        if dev:
            hp = e.is_headphone(dev)
            mode_txt = {"auto": "按设备名识别", "headphone": "一律算耳机",
                        "speaker": "一律算外放"}.get(e.settings.get("output_mode", "auto"), "")
            self.lbl_device.configure(
                text=f"输出：{dev} · {'耳机（计入剂量）' if hp else '外放（只记时长）'} · {mode_txt}")
        else:
            self.lbl_device.configure(text="")

        # 暂停提醒按钮
        paused = e.pause_until() > e.now_ms()
        if paused != self._pause_shown:
            self._pause_shown = paused
            if paused:
                self.btn_pause.configure(text="已暂停提醒 · 点此恢复")
                self._set_btn_kind(self.btn_pause, "ghost")
            else:
                self.btn_pause.configure(text="暂停提醒 1 小时")
                self._set_btn_kind(self.btn_pause, "primary")

        # 额度
        remain_pct = s["remain_pct"]
        over = s["over"]
        self.lbl_ref.configure(text=("儿童 · 75 dB 参照" if child else "成人 · 80 dB 参照"))
        self.ring.set(1.0 - remain_pct / 100.0, c["danger"] if over else c["warn"],
                      f"{remain_pct}%", c["danger"] if remain_pct <= 0 else c["text"])
        self.lbl_left.configure(fg=c["danger"] if over else c["text"])
        self.lbl_used.configure(text=f"今日已用 {s['today_used_pct']}%",
                                fg=c["danger"] if s["today_used_pct"] >= 100 else c["warn"])
        self.lbl_remain.configure(text=f"本周剩 {s['week_remain_pct']}%",
                                  fg=c["danger"] if s["week_over"] else c["accent"])
        self.lbl_week.configure(fg=c["danger"] if s["week_over"] else c["sub"])
        allow = s["allowance"]
        self.week_bar.set((s["week_dose"] / allow) if allow > 0 else 0.0,
                          c["danger"] if s["week_over"] else c["accent"])

        if s["week_remain_dose"] <= 1e-12:
            cap, left_txt = "本周总额度已用完", "已用完"
        elif s["day_remain"] <= 1e-12:
            cap, left_txt = "今天的额度已用完", f"本周还剩 {s['week_remain_pct']}%"
        elif e.current_db() <= 0 or e.volume_pct <= 0:
            cap, left_txt = "按当前音量还能听", "播放后估算"
        else:
            week_binds = s["week_remain_dose"] < s["day_remain"]
            cap = "本周额度先到 · 还能听" if week_binds else "按当前音量还能听"
            left = e.minutes_left_today_at_current_volume()
            if left <= 0:
                left_txt = "不足 1 分钟"
            elif left >= 24 * 60:
                left_txt = "今天够听"
            else:
                left_txt = core.fmt_short(left * 60000)
        self.lbl_left_cap.configure(text=cap)
        self.lbl_left.configure(text=left_txt)

        self.tiles[0].configure(text=core.fmt_short(e.day_hp))
        self.tiles[1].configure(text=core.fmt_short(e.day_sp))
        self.tiles[2].configure(text=f"{e.day_rem} 次")

        # 欢迎卡
        wc = self._welcome_card
        if wc is not None:
            usage = (e.day_hp > 0 or e.day_sp > 0 or e.day_rem > 0 or e.session_ms > 0)
            if usage or bool(self.store.settings.get("welcome_done", False)):
                self.hide_welcome()

        # 休息倒计时条
        rest_left = e.rest_remaining_ms()
        if rest_left > 0:
            self.rest_lbl.configure(text=core.fmt_clock(rest_left), fg=c["text"])
            self.rest_bar.set(rest_left / float(e.REST_MS), c["accent"])
            if not self._rest_packed:
                try:
                    self.rest_card.pack(fill="x", pady=(0, 10), before=self.now_card)
                except tk.TclError:
                    self.rest_card.pack(fill="x", pady=(0, 10))
                self._rest_packed = True
        elif self._rest_packed:
            self.rest_card.pack_forget()
            self._rest_packed = False

    def refresh_history(self):
        if not hasattr(self, "week_tiles"):
            return
        c = self.c
        e = self.engine
        now = e.now_ms()

        # 本周合计
        hp = sp = rem = 0
        for k in core.week_days_ms(now):
            if k == e.day:
                hp += e.day_hp
                sp += e.day_sp
                rem += e.day_rem
            else:
                o = e.history.get(k) or {}
                hp += int(o.get("hp", 0) or 0)
                sp += int(o.get("sp", 0) or 0)
                rem += int(o.get("rem", 0) or 0)
        self.week_tiles[0].configure(text=core.fmt_short(hp))
        self.week_tiles[1].configure(text=core.fmt_short(sp))
        self.week_tiles[2].configure(text=f"{rem} 次")

        child = e._is_child()
        allow = core.allowance_pa2h(child)
        today = dt.date.fromtimestamp(now / 1000.0)

        def day_dose(k: str) -> float:
            if k == e.day:
                return e.day_dose
            o = e.history.get(k) or {}
            try:
                return float(o.get("dose", 0.0) or 0.0)
            except (TypeError, ValueError):
                return 0.0

        # 30 天剂量
        pcts = []
        for i in range(30):
            d = today - dt.timedelta(days=29 - i)
            dose = day_dose(d.isoformat())
            pcts.append(core.dose_pct(dose, child) if allow > 0 else 0.0)
        self._chart_data = pcts
        first = today - dt.timedelta(days=29)
        self._chart_labels = (f"{first.month}/{first.day}", "今天")
        peak = max(pcts) if pcts else 0.0
        if peak > 0.0001:
            self.lbl_peak.configure(text=f"最高 {core.fmt_pct(peak)}", fg=c["accent"])
        else:
            self.lbl_peak.configure(text="还没有记录", fg=c["faint"])

        # 最近 7 天行
        week_words = "一二三四五六日"
        for i in range(7):
            d = today - dt.timedelta(days=6 - i)
            k = d.isoformat()
            left, m1, m2, right = self.hist_rows[i]
            if i == 6:
                day_label = "今天"
            elif i == 5:
                day_label = "昨天"
            else:
                day_label = "周" + week_words[d.weekday()]
            left.configure(text=day_label, fg=c["accent"] if i == 6 else c["text"])
            if k == e.day:
                d_hp, d_sp, d_rem = e.day_hp, e.day_sp, e.day_rem
            else:
                o = e.history.get(k) or {}
                d_hp = int(o.get("hp", 0) or 0)
                d_sp = int(o.get("sp", 0) or 0)
                d_rem = int(o.get("rem", 0) or 0)
            pct = core.dose_pct(day_dose(k), child) if allow > 0 else 0.0
            if d_hp <= 0 and d_sp <= 0 and d_rem <= 0 and pct <= 0.0001:
                left.configure(fg=c["faint"] if i != 6 else c["accent"])
                m1.configure(text="耳机 0 分", fg=c["faint"])
                m2.configure(text=f"{d.month}/{d.day} · 没有记录", fg=c["faint"])
                right.configure(text="—", fg=c["faint"])
            else:
                m1.configure(text=f"耳机 {core.fmt_short(d_hp)}", fg=c["text"])
                m2.configure(text=f"{d.month}/{d.day} · 外放 {core.fmt_short(d_sp)} · 提醒 {d_rem} 次",
                             fg=c["sub"])
                if pct > 0.0001:
                    right.configure(text="剂量 " + core.fmt_pct(pct),
                                    fg=c["danger"] if pct >= 100 else c["accent"])
                else:
                    right.configure(text="剂量 0%", fg=c["faint"])

        self._draw_chart(force=False)

    def refresh_settings(self):
        if not hasattr(self, "row_timing"):
            return
        s = self.store.settings
        debug = bool(s.get("debug_thresholds", False))
        unit = "秒" if debug else "分钟"
        self.row_timing.configure(
            text=f"听满 {s.get('trigger_min', 40)} {unit} · 长曲 {s.get('long_min', 10)} {unit}")
        enabled = []
        if s.get("long_weak", True):
            enabled.append("长曲弱提醒")
        if s.get("strong_on", True):
            enabled.append("曲末强提醒")
        if s.get("vol_nag", True):
            enabled.append("音量提醒")
        if s.get("snooze_enabled", False):
            enabled.append("再听 10 分钟")
        self.row_style.configure(text=" · ".join(enabled) if enabled else "只按提醒时机提醒")
        child = s.get("profile", "adult") == "child"
        self.row_dose.configure(
            text=f"{'儿童' if child else '成人'} · 满音量约 {s.get('max_db', 95)} dB · "
                 f"上限 {s.get('dose_limit_pct', 100)}% · "
                 f"音量提醒 {s.get('vol_nag_pct', 85)}% 持续 {s.get('vol_nag_min', 5)} 分钟")
        out = s.get("output_mode", "auto")
        self.row_output.configure(text={
            "auto": "自动：按输出设备名识别耳机 / 外放",
            "headphone": "一律当作耳机（计入剂量）",
            "speaker": "一律当作外放（只记时长，不计剂量）",
        }.get(out, str(out)))
        self.lbl_debug_hint.configure(
            text="调试模式开着：提醒阈值里的分钟会按秒计时，顶栏说「分钟」的项也换成秒。" if debug else "")

    # ------------------------------------------------ 引擎事件

    def on_engine_event(self, kind: str, payload: dict):
        try:
            if kind == "strong":
                self.show_strong(payload)
            elif kind == "weak_track":
                self.toast(payload.get("title") or "这首歌挺长的", payload.get("body", ""),
                           "info", 12000)
                self._beep(False)
            elif kind == "volume_nag":
                p = self.engine.volume_nag_payload(int(payload.get("pct", 0) or 0))
                self.toast(p["title"], p["body"], "warn", 12000)
                self._beep(False)
            elif kind == "daily_budget":
                body = (f"今天戴耳机已经 {payload.get('used', 0)} 分钟，"
                        f"超过你设的参考上限 {payload.get('limit', 120)} 分钟。"
                        "接下来可以换外放，或者让耳朵安静一会儿。")
                self.toast("今天的耳机时间到参考上限了", body, "warn", 10000)
                self._beep(False)
            elif kind == "speaker_budget":
                body = (f"今天外放已经 {payload.get('used', 0)} 分钟，"
                        f"超过你设的参考上限 {payload.get('limit', 240)} 分钟。"
                        "外放也会让耳朵一直暴露在声音里，可以顺手把音量降一档。")
                self.toast("今天的外放时间到参考上限了", body, "warn", 10000)
                self._beep(False)
            elif kind == "week_limit":
                p = self.engine.week_limit_payload()
                self._info_dialog(p["title"], p["lead"], p["body"], topmost=True)
            elif kind == "digest":
                self._info_dialog(payload.get("title", "上周听歌复盘"), "",
                                  payload.get("text", ""), topmost=True,
                                  copy_text=payload.get("text", ""))
            # rest_start / rest_update / rest_cancel 由主循环刷新与强提醒窗口自行读取
        except Exception:
            self._log_error(f"engine_event:{kind}")

    # ------------------------------------------------ 强提醒 / 提示音

    def _beep(self, strong: bool = False):
        """异步播放系统提示音；绝不让声音阻塞界面。"""
        if winsound is None:
            return
        alias = "SystemHand" if strong else "SystemAsterisk"
        try:
            winsound.PlaySound(alias, winsound.SND_ALIAS | winsound.SND_ASYNC)
        except Exception:
            try:
                winsound.MessageBeep(winsound.MB_ICONHAND if strong else winsound.MB_ICONASTERISK)
            except Exception:
                pass
            return
        if strong:
            for delay in (480, 960):
                self.root.after(delay, lambda a=alias: self._safe_sound(a))

    @staticmethod
    def _safe_sound(alias: str):
        try:
            winsound.PlaySound(alias, winsound.SND_ALIAS | winsound.SND_ASYNC)
        except Exception:
            pass

    def show_strong(self, payload: dict):
        c = self.c
        self._strong_is_test = False
        self._close_strong()
        win = tk.Toplevel(self.root)
        self.strong_win = win
        win.title("听歇 · 护耳提醒")
        win.configure(bg=c["bg"])
        win.resizable(False, False)
        try:
            win.attributes("-topmost", True)
        except tk.TclError:
            pass

        wrap_w = 404
        outer = tk.Frame(win, bg=c["heroTop"], highlightthickness=1,
                         highlightbackground=c["heroLine"])
        outer.pack(fill="both", padx=12, pady=12)
        wrap = tk.Frame(outer, bg=c["heroTop"])
        wrap.pack(fill="both", padx=22, pady=20)

        tk.Label(wrap, text="听歇 · 护耳提醒", font=self.font(9, True), bg=c["heroTop"],
                 fg=c["accent"], anchor="w").pack(fill="x")
        tk.Label(wrap, text=payload.get("title") or "该让耳朵歇歇了", font=self.font(20, True),
                 bg=c["heroTop"], fg=c["text"], anchor="w", justify="left",
                 wraplength=wrap_w).pack(fill="x", pady=(10, 0))
        tk.Label(wrap, text=payload.get("lead") or "", font=self.font(12), bg=c["heroTop"],
                 fg=c["text"], anchor="w", justify="left",
                 wraplength=wrap_w).pack(fill="x", pady=(10, 0))
        body_txt = payload.get("body") or ""
        if body_txt:
            tk.Label(wrap, text=body_txt, font=self.font(10), bg=c["heroTop"], fg=c["sub"],
                     anchor="w", justify="left", wraplength=wrap_w).pack(fill="x", pady=(10, 0))

        rb = tk.Frame(wrap, bg=c["surface2"])
        rb.pack(fill="x", pady=(14, 0))
        rin = tk.Frame(rb, bg=c["surface2"])
        rin.pack(fill="x", padx=14, pady=10)
        top = tk.Frame(rin, bg=c["surface2"])
        top.pack(fill="x")
        tk.Label(top, text="建议安静休息", font=self.font(9, True), bg=c["surface2"],
                 fg=c["sub"]).pack(side="left")
        rest_lbl = tk.Label(top, text="5:00", font=self.font(15, True), bg=c["surface2"],
                            fg=c["accent"])
        rest_lbl.pack(side="right")
        rest_bar = ProgressBar(rin, self, height=6, track=c["surface3"], color=c["accent"])
        rest_bar.pack(fill="x", pady=(8, 0))
        cool = int(self.store.settings.get("cooldown_sec", 60))
        tk.Label(rin, text=f"安静休息 5–10 分钟，摘下耳机。{cool} 秒后重新计时。",
                 font=self.font(8), bg=c["surface2"], fg=c["faint"], anchor="w").pack(
            fill="x", pady=(6, 0))

        def ack():
            if self._strong_is_test:
                self.engine.cancel_rest()
                self._strong_is_test = False
            self._close_strong()
            self.refresh_current()

        self.button(wrap, "知道了，休息一下", ack).pack(fill="x", pady=(16, 0))
        if bool(self.store.settings.get("snooze_enabled", False)):
            def do_snooze():
                self.engine.snooze(10)
                self._strong_is_test = False
                self.toast("已贪睡 10 分钟", "未来 10 分钟不弹提醒，计时照常。")
                self._close_strong()
                self.refresh_current()

            self.button(wrap, "再听 10 分钟", do_snooze, "ghost").pack(fill="x", pady=(8, 0))

        win.protocol("WM_DELETE_WINDOW", ack)
        win.bind("<Escape>", lambda e: ack())
        self._place_center(win, 468, 0)
        try:
            win.grab_set()
        except tk.TclError:
            pass
        try:
            win.focus_force()
        except tk.TclError:
            pass
        self._beep(True)

        def tick_rest():
            if not win.winfo_exists():
                return
            try:
                active = self.engine.rest_end > 0
                left = self.engine.rest_remaining_ms() if active else 0
                if active and left > 0:
                    rest_lbl.configure(text=core.fmt_clock(left), fg=c["accent"])
                    rest_bar.set(left / float(self.engine.REST_MS), c["accent"])
                    win.after(500, tick_rest)
                else:
                    rest_lbl.configure(text="休息完成", fg=c["good"])
                    rest_bar.set(1.0, c["good"])
            except tk.TclError:
                return

        win.after(300, tick_rest)

    def _close_strong(self):
        win = self.strong_win
        self.strong_win = None
        if win is not None:
            try:
                if win.winfo_exists():
                    try:
                        win.grab_release()
                    except tk.TclError:
                        pass
                    win.destroy()
            except tk.TclError:
                pass

    # ------------------------------------------------ 轻提示（Toast）

    def toast(self, title: str, body: str = "", kind: str = "info", timeout: int = 9000):
        c = self.c
        win = tk.Toplevel(self.root)
        win.overrideredirect(True)
        try:
            win.attributes("-topmost", True)
        except tk.TclError:
            pass
        border = c["accent"] if kind == "info" else (c["warn"] if kind == "warn" else c["danger"])
        fr = tk.Frame(win, bg=c["surface"], highlightthickness=1, highlightbackground=border)
        fr.pack(fill="both", expand=True)
        inner = tk.Frame(fr, bg=c["surface"])
        inner.pack(fill="both", padx=14, pady=10)
        top = tk.Frame(inner, bg=c["surface"])
        top.pack(fill="x")
        tk.Label(top, text="听歇", font=self.font(8, True), bg=c["surface"],
                 fg=border).pack(side="left")
        close = tk.Label(top, text="×", font=self.font(11, True), bg=c["surface"],
                         fg=c["faint"], cursor="hand2", padx=4)
        close.pack(side="right")
        tk.Label(inner, text=title, font=self.font(10, True), bg=c["surface"], fg=c["text"],
                 anchor="w", justify="left", wraplength=304).pack(fill="x", pady=(4, 0))
        if body:
            tk.Label(inner, text=body, font=self.font(9), bg=c["surface"], fg=c["sub"],
                     anchor="w", justify="left", wraplength=304).pack(fill="x", pady=(3, 0))
        item = {"win": win, "after": None}
        self.toasts.append(item)
        for w in (fr, inner, top):
            w.bind("<Button-1>", lambda e: self._raise_main())
        close.bind("<Button-1>", lambda e, it=item: self._dismiss_toast(it))
        win.update_idletasks()
        win.geometry(f"340x{win.winfo_reqheight()}+0+0")
        self._layout_toasts()
        item["after"] = self.root.after(timeout, lambda it=item: self._dismiss_toast(it))

        # 最多保留 4 条
        while len(self.toasts) > 4:
            self._dismiss_toast(self.toasts[0])

    def _layout_toasts(self):
        sw = self.root.winfo_screenwidth()
        sh = self.root.winfo_screenheight()
        y_cursor = sh - 70
        for item in reversed(self.toasts):
            win = item["win"]
            try:
                if not win.winfo_exists():
                    continue
                win.update_idletasks()
                h = max(60, win.winfo_reqheight())
                x = sw - 340 - 16
                y = max(10, y_cursor - h)
                win.geometry(f"340x{h}+{x}+{y}")
                y_cursor = y - 8
            except tk.TclError:
                continue

    def _dismiss_toast(self, item):
        if item not in self.toasts:
            return
        self.toasts.remove(item)
        try:
            if item.get("after") is not None:
                self.root.after_cancel(item["after"])
        except Exception:
            pass
        try:
            if item["win"].winfo_exists():
                item["win"].destroy()
        except tk.TclError:
            pass
        self._layout_toasts()

    def _raise_main(self):
        try:
            self.root.deiconify()
            self.root.lift()
            self.root.focus_force()
        except tk.TclError:
            pass

    # ------------------------------------------------ 通用对话框

    def _dialog(self, title: str):
        old = self._active_dialog
        if old is not None:
            try:
                if old.winfo_exists():
                    old.destroy()
            except tk.TclError:
                pass
        c = self.c
        win = tk.Toplevel(self.root)
        win.title(title)
        win.configure(bg=c["surface"])
        win.transient(self.root)
        win.resizable(False, False)
        win.protocol("WM_DELETE_WINDOW", win.destroy)
        win.bind("<Escape>", lambda e: win.destroy())
        self._active_dialog = win
        return win

    def _place_center(self, win, width: int, height: int = 0):
        try:
            win.update_idletasks()
            w = width
            h = height if height > 0 else win.winfo_reqheight()
            rx, ry = self.root.winfo_rootx(), self.root.winfo_rooty()
            rw, rh = self.root.winfo_width(), self.root.winfo_height()
            sw, sh = win.winfo_screenwidth(), win.winfo_screenheight()
            x = max(0, min(sw - w, rx + (rw - w) // 2))
            y = max(0, min(sh - h - 50, ry + (rh - h) // 2))
            win.geometry(f"{w}x{h}+{x}+{y}")
        except tk.TclError:
            pass

    def _show_dialog(self, win, width: int):
        self._place_center(win, width, 0)
        try:
            win.grab_set()
            win.focus_force()
        except tk.TclError:
            pass

    def _dialog_shell(self, title: str, subtitle: str):
        c = self.c
        win = self._dialog(title)
        wrap = tk.Frame(win, bg=c["surface"])
        wrap.pack(fill="both", padx=20, pady=18)
        tk.Label(wrap, text=title, font=self.font(15, True), bg=c["surface"],
                 fg=c["text"], anchor="w").pack(fill="x")
        tk.Label(wrap, text=subtitle, font=self.font(9), bg=c["surface"], fg=c["sub"],
                 anchor="w", justify="left", wraplength=410).pack(fill="x", pady=(4, 10))
        return win, wrap

    def _entry_row(self, parent, label: str, value, unit: str = ""):
        c = self.c
        row = tk.Frame(parent, bg=c["surface"])
        row.pack(fill="x", pady=5)
        tk.Label(row, text=label, font=self.font(10), bg=c["surface"], fg=c["text"],
                 anchor="w").pack(side="left", fill="x", expand=True)
        var = tk.StringVar(value=str(value))
        ent = tk.Entry(row, textvariable=var, width=7, bg=c["surface2"], fg=c["text"],
                       insertbackground=c["text"], relief="flat", highlightthickness=1,
                       highlightbackground=c["border"], highlightcolor=c["accent"],
                       font=self.font(10), justify="center")
        ent.pack(side="left", padx=(6, 6), ipady=4)
        if unit:
            tk.Label(row, text=unit, font=self.font(9), bg=c["surface"], fg=c["sub"],
                     width=4, anchor="w").pack(side="left")
        return var

    def _check_row(self, parent, label: str, value: bool):
        c = self.c
        var = tk.BooleanVar(value=bool(value))
        tk.Checkbutton(parent, text=label, variable=var, bg=c["surface"], fg=c["text"],
                       activebackground=c["surface"], activeforeground=c["text"],
                       selectcolor=c["surface2"], highlightthickness=0, bd=0,
                       font=self.font(10), anchor="w", cursor="hand2").pack(fill="x", pady=4)
        return var

    def _need_int(self, var, label: str, lo: int, hi: int) -> int:
        txt = (var.get() or "").strip()
        try:
            v = int(float(txt))
        except ValueError:
            raise ValueError(f"「{label}」需要填数字。")
        if v < lo or v > hi:
            raise ValueError(f"「{label}」要在 {lo}–{hi} 之间。")
        return v

    def _dialog_buttons(self, win, wrap, on_save, save_text: str = "保存"):
        c = self.c
        err = tk.Label(wrap, text="", font=self.font(9), bg=c["surface"], fg=c["danger"],
                       anchor="w", justify="left", wraplength=410)

        def do_save():
            try:
                on_save()
            except ValueError as ex:
                err.configure(text=str(ex))
                err.pack(fill="x", pady=(6, 0))
                return
            try:
                win.destroy()
            except tk.TclError:
                pass

        btns = tk.Frame(wrap, bg=c["surface"])
        btns.pack(fill="x", pady=(12, 0))
        self.button(btns, "取消", win.destroy, "ghost").pack(side="right")
        self.button(btns, save_text, do_save).pack(side="right", padx=(0, 8))
        win.bind("<Return>", lambda e: do_save())
        self._show_dialog(win, 450)

    # ------------------------------------------------ 设置弹窗

    def open_timing_dialog(self):
        c = self.c
        s = self.store.settings
        win, wrap = self._dialog_shell("提醒时机", "听多久提醒，中途暂停、切歌怎么算。"
                                                  "调试模式下分钟类阈值按秒计时。")
        v_trigger = self._entry_row(wrap, "听满多久提醒", s.get("trigger_min", 40), "分钟")
        v_long = self._entry_row(wrap, "长曲阈值", s.get("long_min", 10), "分钟")
        v_pause = self._entry_row(wrap, "暂停多久算结束", s.get("pause_reset_min", 10), "分钟")
        v_grace = self._entry_row(wrap, "暂停宽限", s.get("grace_pause_sec", 30), "秒")
        v_cool = self._entry_row(wrap, "提醒后冷却", s.get("cooldown_sec", 60), "秒")
        v_deb = self._entry_row(wrap, "短曲防抖", s.get("debounce_track_sec", 20), "秒")
        tk.Label(wrap, text="暂停短于宽限不打断计时；短于防抖的曲子不算听完一首。",
                 font=self.font(8), bg=c["surface"], fg=c["sub"], anchor="w",
                 justify="left", wraplength=410).pack(fill="x", pady=(6, 0))

        def save():
            vals = {
                "trigger_min": self._need_int(v_trigger, "听满多久提醒", 1, 600),
                "long_min": self._need_int(v_long, "长曲阈值", 1, 600),
                "pause_reset_min": self._need_int(v_pause, "暂停多久算结束", 1, 240),
                "grace_pause_sec": self._need_int(v_grace, "暂停宽限", 0, 600),
                "cooldown_sec": self._need_int(v_cool, "提醒后冷却", 0, 600),
                "debounce_track_sec": self._need_int(v_deb, "短曲防抖", 0, 300),
            }
            s.update(vals)
            self.store.save()
            self.toast("已保存", "下一轮计时起生效。")
            self.refresh_current()
            self.refresh_settings()

        self._dialog_buttons(win, wrap, save)

    def open_style_dialog(self):
        s = self.store.settings
        win, wrap = self._dialog_shell("提醒方式", "提醒什么时候弹、怎么弹。")
        v_long = self._check_row(wrap, "长曲先发弱提醒（长曲到阈值先轻提醒一次）",
                                 s.get("long_weak", True))
        v_strong = self._check_row(wrap, "曲末发强提醒（等这首播完再强提醒）",
                                   s.get("strong_on", True))
        v_vol = self._check_row(wrap, "音量过高提醒（音量过高并持续一段时间时轻提醒）",
                                s.get("vol_nag", True))
        v_snooze = self._check_row(wrap, "给「再听 10 分钟」（强提醒里多一个贪睡按钮）",
                                   s.get("snooze_enabled", False))

        def save():
            s.update({
                "long_weak": bool(v_long.get()),
                "strong_on": bool(v_strong.get()),
                "vol_nag": bool(v_vol.get()),
                "snooze_enabled": bool(v_snooze.get()),
            })
            self.store.save()
            self.toast("已保存", "提醒方式已更新。")
            self.refresh_current()
            self.refresh_settings()

        self._dialog_buttons(win, wrap, save)

    def open_dose_dialog(self):
        s = self.store.settings
        win, wrap = self._dialog_shell("剂量与音量", "按系统音量估算听力剂量，数值不用太精确。")
        v_child = self._check_row(wrap, "儿童模式（75 dB 参照，额度更严）",
                                  s.get("profile", "adult") == "child")
        v_max = self._entry_row(wrap, "耳机满音量约", s.get("max_db", 95), "dB")
        v_limit = self._entry_row(wrap, "周剂量上限", s.get("dose_limit_pct", 100), "%")
        v_volpct = self._entry_row(wrap, "音量提醒阈值", s.get("vol_nag_pct", 85), "%")
        v_volmin = self._entry_row(wrap, "持续多久提醒", s.get("vol_nag_min", 5), "分钟")
        v_hp = self._entry_row(wrap, "每日耳机参考", s.get("hp_daily_min", 120), "分钟")
        v_sp = self._entry_row(wrap, "每日外放参考", s.get("sp_daily_min", 240), "分钟")

        def save():
            vals = {
                "profile": "child" if v_child.get() else "adult",
                "max_db": self._need_int(v_max, "耳机满音量约", 60, 120),
                "dose_limit_pct": self._need_int(v_limit, "周剂量上限", 50, 200),
                "vol_nag_pct": self._need_int(v_volpct, "音量提醒阈值", 50, 100),
                "vol_nag_min": self._need_int(v_volmin, "持续多久提醒", 1, 60),
                "hp_daily_min": self._need_int(v_hp, "每日耳机参考", 30, 720),
                "sp_daily_min": self._need_int(v_sp, "每日外放参考", 30, 720),
            }
            s.update(vals)
            self.engine.week_cache_at = 0
            self.store.save()
            self.toast("已保存", "剂量与音量设置已更新。")
            self.refresh_current()
            self.refresh_settings()

        self._dialog_buttons(win, wrap, save)

    def open_output_dialog(self):
        c = self.c
        s = self.store.settings
        win, wrap = self._dialog_shell("输出设备识别",
                                       "电脑端通过默认输出设备的名称判断耳机还是外放。"
                                       "蓝牙音箱名字里没有 speaker / 音箱 时可能被误判成耳机。")
        var = tk.StringVar(value=s.get("output_mode", "auto"))
        options = (
            ("auto", "自动：按输出设备名识别耳机 / 外放"),
            ("headphone", "一律当作耳机（计入剂量）"),
            ("speaker", "一律当作外放（只记时长，不计剂量）"),
        )
        for val, label in options:
            tk.Radiobutton(wrap, text=label, value=val, variable=var, bg=c["surface"],
                           fg=c["text"], activebackground=c["surface"],
                           activeforeground=c["text"], selectcolor=c["surface2"],
                           highlightthickness=0, bd=0, font=self.font(10), anchor="w",
                           cursor="hand2").pack(fill="x", pady=4)

        def save():
            s["output_mode"] = var.get() if var.get() in ("auto", "headphone", "speaker") else "auto"
            self.store.save()
            self.toast("已保存", "输出设备识别方式已更新。")
            self.refresh_current()
            self.refresh_settings()

        self._dialog_buttons(win, wrap, save)

    # ------------------------------------------------ 手动暴露

    def open_exposure_dialog(self):
        c = self.c
        win = self._dialog("记一次暴露")
        wrap = tk.Frame(win, bg=c["surface"])
        wrap.pack(fill="both", padx=20, pady=18)
        tk.Label(wrap, text="电脑之外的暴露", font=self.font(15, True), bg=c["surface"],
                 fg=c["text"], anchor="w").pack(fill="x")
        tk.Label(wrap, text="一次可能顶好几天的额度。选一个场景或自己填分贝，记一笔会算进今天的剂量。",
                 font=self.font(9), bg=c["surface"], fg=c["sub"], anchor="w",
                 justify="left", wraplength=410).pack(fill="x", pady=(4, 8))

        sel = {"idx": 0}
        rows = []
        scene_box = tk.Frame(wrap, bg=c["surface"])
        scene_box.pack(fill="x")

        mins_var = tk.StringVar(value="60")
        db_var = tk.StringVar(value=str(core.SCENES[0][1]))

        def paint():
            for i, (fr, widgets, nl, dl) in enumerate(rows):
                on = i == sel["idx"]
                bg = c["surface2"] if on else c["surface"]
                fr.configure(bg=bg, highlightbackground=c["accent"] if on else c["line"])
                for w in widgets:
                    w.configure(bg=bg)
                nl.configure(fg=c["text"] if on else c["sub"])
                dl.configure(fg=c["accent"] if on else c["sub"])

        def choose(i):
            sel["idx"] = i
            db_var.set(str(core.SCENES[i][1]))
            paint()

        for i, (name, db, desc) in enumerate(core.SCENES):
            fr = tk.Frame(scene_box, bg=c["surface"], highlightthickness=1,
                          highlightbackground=c["line"], cursor="hand2")
            fr.pack(fill="x", pady=2)
            inner = tk.Frame(fr, bg=c["surface"])
            inner.pack(fill="x", padx=10, pady=5)
            top = tk.Frame(inner, bg=c["surface"])
            top.pack(fill="x")
            nl = tk.Label(top, text=name, font=self.font(10, True), bg=c["surface"],
                          fg=c["sub"], anchor="w")
            nl.pack(side="left")
            dl = tk.Label(top, text=f"{db} dB", font=self.font(9, True), bg=c["surface"],
                          fg=c["sub"])
            dl.pack(side="right")
            desc_l = tk.Label(inner, text=desc, font=self.font(8), bg=c["surface"],
                              fg=c["faint"], anchor="w", justify="left")
            desc_l.pack(fill="x")
            for w in (fr, inner, top, nl, dl, desc_l):
                w.bind("<Button-1>", lambda e, idx=i: choose(idx))
            rows.append((fr, [inner, top], nl, dl))
            # desc_l 的 bg 也要跟着换
            rows[-1][1].append(desc_l)

        paint()

        form = tk.Frame(wrap, bg=c["surface"])
        form.pack(fill="x", pady=(8, 0))
        row1 = tk.Frame(form, bg=c["surface"])
        row1.pack(fill="x", pady=4)
        tk.Label(row1, text="声级", font=self.font(10), bg=c["surface"], fg=c["text"]).pack(side="left")
        tk.Entry(row1, textvariable=db_var, width=6, bg=c["surface2"], fg=c["text"],
                 insertbackground=c["text"], relief="flat", highlightthickness=1,
                 highlightbackground=c["border"], highlightcolor=c["accent"],
                 font=self.font(10), justify="center").pack(side="left", padx=(8, 4), ipady=4)
        tk.Label(row1, text="dB（选场景后仍可微调）", font=self.font(9), bg=c["surface"],
                 fg=c["sub"]).pack(side="left")
        row2 = tk.Frame(form, bg=c["surface"])
        row2.pack(fill="x", pady=4)
        tk.Label(row2, text="持续", font=self.font(10), bg=c["surface"], fg=c["text"]).pack(side="left")
        tk.Entry(row2, textvariable=mins_var, width=6, bg=c["surface2"], fg=c["text"],
                 insertbackground=c["text"], relief="flat", highlightthickness=1,
                 highlightbackground=c["border"], highlightcolor=c["accent"],
                 font=self.font(10), justify="center").pack(side="left", padx=(8, 4), ipady=4)
        tk.Label(row2, text="分钟", font=self.font(9), bg=c["surface"], fg=c["sub"]).pack(side="left")

        err = tk.Label(wrap, text="", font=self.font(9), bg=c["surface"], fg=c["danger"],
                       anchor="w", wraplength=410)

        def do_save():
            try:
                db = self._need_int(db_var, "声级", 60, 140)
                mins = self._need_int(mins_var, "持续", 1, 600)
            except ValueError as ex:
                err.configure(text=str(ex))
                err.pack(fill="x", pady=(4, 0))
                return
            src = core.SCENES[sel["idx"]][0]
            self.engine.add_manual_exposure(db, mins, src)
            self._hist_sig = None
            self._chart_sig = None
            try:
                win.destroy()
            except tk.TclError:
                pass
            self.toast("已记入今天", f"{src} · {db} dB × {mins} 分钟")
            self.refresh_current()

        btns = tk.Frame(wrap, bg=c["surface"])
        btns.pack(fill="x", pady=(10, 0))
        self.button(btns, "取消", win.destroy, "ghost").pack(side="right")
        self.button(btns, "记一笔", do_save).pack(side="right", padx=(0, 8))
        win.bind("<Return>", lambda e: do_save())
        self._show_dialog(win, 460)

    # ------------------------------------------------ 复盘 / 提示框

    def _info_dialog(self, title: str, lead: str = "", body: str = "", topmost: bool = False,
                     copy_text: str = None, width: int = 460):
        c = self.c
        win = tk.Toplevel(self.root)
        win.title(title)
        win.configure(bg=c["surface"])
        win.resizable(False, False)
        if topmost:
            try:
                win.attributes("-topmost", True)
            except tk.TclError:
                pass
        wrap = tk.Frame(win, bg=c["surface"])
        wrap.pack(fill="both", padx=20, pady=18)
        tk.Label(wrap, text="听歇", font=self.font(9, True), bg=c["surface"],
                 fg=c["accent"], anchor="w").pack(fill="x")
        tk.Label(wrap, text=title, font=self.font(16, True), bg=c["surface"], fg=c["text"],
                 anchor="w", justify="left", wraplength=width - 46).pack(fill="x", pady=(8, 0))
        if lead:
            tk.Label(wrap, text=lead, font=self.font(11), bg=c["surface"], fg=c["text"],
                     anchor="w", justify="left", wraplength=width - 46).pack(fill="x", pady=(8, 0))
        if body:
            tk.Label(wrap, text=body, font=self.font(10), bg=c["surface"], fg=c["sub"],
                     anchor="w", justify="left", wraplength=width - 46).pack(fill="x", pady=(8, 0))
        btns = tk.Frame(wrap, bg=c["surface"])
        btns.pack(fill="x", pady=(14, 0))
        if copy_text:
            def do_copy():
                try:
                    self.root.clipboard_clear()
                    self.root.clipboard_append(copy_text)
                    self.toast("已复制到剪贴板", "")
                except tk.TclError:
                    pass

            self.button(btns, "复制", do_copy, "ghost").pack(side="left")
        self.button(btns, "知道了", win.destroy).pack(side="right")
        win.bind("<Escape>", lambda e: win.destroy())
        self._show_dialog(win, width)
        if topmost:
            try:
                win.lift()
                win.focus_force()
            except tk.TclError:
                pass
            self._beep(False)
        return win

    def show_current_digest(self):
        try:
            text = self.engine.run_current_digest()
        except Exception as ex:
            messagebox.showerror("生成失败", str(ex), parent=self.root)
            return
        self._raise_main()
        self._info_dialog("本周听歌复盘", body=text, copy_text=text)

    # ------------------------------------------------ 诊断

    def _diag_text(self) -> str:
        e = self.engine
        p = self.probe
        sample = p.latest() if p is not None else None
        lines = [
            f"听歇桌面端 {VERSION}",
            f"数据目录：{self.data_dir}",
            "",
            "【采样线程】",
            f"alive={p.is_alive() if p is not None else False}",
            f"SMTC available={p.media.available} ready={p.media.ready} "
            f"sessions={p.media.session_count} error={p.media.error or '无'}",
            f"CoreAudio ok={p.audio_ok} error={p.audio_error or '无'}",
            f"最新采样：{sample}",
            "",
            f"【引擎】played={e.last_playing} armed={e.armed} session={e.session_ms // 1000}s "
            f"today_hp={e.day_hp // 60000}min today_sp={e.day_sp // 60000}min "
            f"dose={e.day_dose:.4f}Pa2h",
            "",
            "【最近事件】",
            e.diag_dump() or "（暂无）",
        ]
        return "\n".join(lines)

    def show_diagnostics(self):
        c = self.c
        win = tk.Toplevel(self.root)
        win.title("诊断")
        win.configure(bg=c["surface"])
        win.transient(self.root)
        wrap = tk.Frame(win, bg=c["surface"])
        wrap.pack(fill="both", expand=True, padx=16, pady=14)
        tk.Label(wrap, text="运行状态与最近事件", font=self.font(13, True), bg=c["surface"],
                 fg=c["text"], anchor="w").pack(fill="x", pady=(0, 8))
        txt_wrap = tk.Frame(wrap, bg=c["surface"])
        txt_wrap.pack(fill="both", expand=True)
        txt = tk.Text(txt_wrap, width=64, height=20, bg=c["surface2"], fg=c["text"],
                      insertbackground=c["text"], relief="flat", highlightthickness=1,
                      highlightbackground=c["line"], font=self.font(9), wrap="word",
                      padx=8, pady=8)
        sb = tk.Scrollbar(txt_wrap, orient="vertical", command=txt.yview, width=10)
        txt.configure(yscrollcommand=sb.set)
        txt.pack(side="left", fill="both", expand=True)
        sb.pack(side="right", fill="y")

        def refresh():
            txt.configure(state="normal")
            txt.delete("1.0", "end")
            txt.insert("1.0", self._diag_text())
            txt.configure(state="disabled")

        refresh()
        btns = tk.Frame(wrap, bg=c["surface"])
        btns.pack(fill="x", pady=(10, 0))

        def copy():
            try:
                self.root.clipboard_clear()
                self.root.clipboard_append(self._diag_text())
                self.toast("已复制诊断信息", "")
            except tk.TclError:
                pass

        self.button(btns, "复制诊断", copy, "ghost").pack(side="left")
        self.button(btns, "刷新", refresh, "ghost").pack(side="left", padx=(8, 0))
        self.button(btns, "关闭", win.destroy).pack(side="right")
        win.bind("<Escape>", lambda e: win.destroy())
        self._place_center(win, 560, 520)
        try:
            win.grab_set()
            win.focus_force()
        except tk.TclError:
            pass

    # ------------------------------------------------ 操作

    def on_pause_toggle(self):
        e = self.engine
        now = e.now_ms()
        if e.pause_until() > now:
            e.clear_reminder_pause()
            self.toast("已恢复提醒", "接下来会照常提醒。")
        else:
            e.set_reminder_pause(60)
            self.toast("已暂停提醒 1 小时", "未来 1 小时不弹提醒，计时照常。")
        self._pause_shown = None
        self.refresh_current()

    def on_rest_done(self):
        self.engine.cancel_rest()
        self.toast("休息好了", "休息倒计时已结束。")
        self.refresh_current()

    def on_theme_change(self, mode: str):
        self.theme_mode = mode
        self.store.settings["theme"] = mode
        self.store.save()
        self.root.after_idle(self.apply_theme)

    def apply_theme(self):
        try:
            new_dark = self._resolve_dark()
            self.dark = new_dark
            self.c = DARK if new_dark else LIGHT
            self._close_strong()
            for item in list(self.toasts):
                self._dismiss_toast(item)
            self._active_dialog = None
            self.build_ui()
            self.refresh_all()
        except Exception:
            self._log_error("apply_theme")

    def on_debug_toggle(self):
        debug = bool(self.var_debug.get())
        self.store.settings["debug_thresholds"] = debug
        self.store.save()
        self.engine._diag("调试模式：" + ("开" if debug else "关"))
        self.refresh_current()

    def test_strong(self):
        e = self.engine
        e.rest_end = e.now_ms() + e.REST_MS
        e.last_rest_update = 0
        self.show_strong(e.strong_payload())
        self._strong_is_test = True

    def test_weak(self):
        p = self.engine.weak_track_payload()
        self.toast(p["title"], p["body"], "info", 12000)
        self._beep(False)

    def reset_round(self):
        self.engine.reset_round()
        self._pause_shown = None
        self.toast("本轮已清零", "重新开始计时。")
        self.refresh_current()

    def reset_today(self):
        ok = messagebox.askyesno(
            "重置今日统计",
            "只清空今天的耳机 / 外放 / 提醒次数与剂量，历史里的其他日期不受影响。继续吗？",
            parent=self.root)
        if not ok:
            return
        self.engine.reset_today()
        self._hist_sig = None
        self._chart_sig = None
        self.toast("今日统计已清零", "今天重新开始记录。")
        self.refresh_current()

    def export_csv(self):
        default = f"听歇-历史-{core.today_key()}.csv"
        path = filedialog.asksaveasfilename(
            parent=self.root, title="导出 CSV", defaultextension=".csv",
            initialfile=default, filetypes=[("CSV 文件", "*.csv"), ("所有文件", "*.*")])
        if not path:
            return
        try:
            text = self.engine.export_csv_text()
            with open(path, "w", encoding="utf-8-sig", newline="") as f:
                f.write(text)
            self.toast("已导出 CSV", path)
        except OSError as ex:
            messagebox.showerror("导出失败", str(ex), parent=self.root)

    def import_csv(self):
        path = filedialog.askopenfilename(
            parent=self.root, title="导入 Android 历史 CSV",
            filetypes=[("CSV 文件", "*.csv"), ("所有文件", "*.*")])
        if not path:
            return
        try:
            with open(path, "rb") as f:
                raw = f.read()
        except OSError as ex:
            messagebox.showerror("导入失败", str(ex), parent=self.root)
            return
        text = None
        for enc in ("utf-8-sig", "gbk", "utf-8"):
            try:
                text = raw.decode(enc)
                break
            except UnicodeDecodeError:
                continue
        if text is None:
            messagebox.showerror("导入失败", "无法识别这个文件的文字编码。", parent=self.root)
            return
        try:
            n = self.engine.import_csv_history(text)
        except Exception as ex:
            messagebox.showerror("导入失败", str(ex), parent=self.root)
            return
        self._hist_sig = None
        self._chart_sig = None
        if n > 0:
            self.toast("导入完成", f"更新了 {n} 天的历史（同一天取较大值合并，重复导入不会翻倍）。")
        else:
            self.toast("导入完成", "没有发现需要更新的日期。")
        self.refresh_current()

    def open_data_dir(self):
        try:
            if IS_WINDOWS:
                os.startfile(self.data_dir)  # type: ignore[attr-defined]
            else:
                webbrowser.open("file://" + self.data_dir)
        except Exception as ex:
            messagebox.showerror("打不开文件夹", str(ex), parent=self.root)

    # ------------------------------------------------ 主循环

    def _tick(self):
        if self._closing:
            return
        try:
            sample = self.probe.latest() if self.probe is not None else None
            self.engine.tick(sample)
            self.refresh_current()
        except Exception:
            self._log_error("tick")
        if not self._closing:
            self.root.after(1000, self._tick)

    def on_close(self):
        self._closing = True
        try:
            self.engine.flush_now()
            self.store.save()
        except Exception:
            pass
        try:
            if self.probe is not None:
                self.probe.stop()
        except Exception:
            pass
        for item in list(self.toasts):
            try:
                if item.get("after") is not None:
                    self.root.after_cancel(item["after"])
            except Exception:
                pass
        self._close_strong()
        try:
            self.root.destroy()
        except tk.TclError:
            pass


def main():
    if IS_WINDOWS:
        try:
            import ctypes
            try:
                ctypes.windll.shcore.SetProcessDpiAwareness(1)
            except Exception:
                ctypes.windll.user32.SetProcessDPIAware()
        except Exception:
            pass
    try:
        app = App()
    except Exception:
        try:
            with open(os.path.join(core.default_data_dir(), "error.log"), "a", encoding="utf-8") as f:
                f.write(f"[{dt.datetime.now().isoformat(timespec='seconds')}] startup\n"
                        f"{traceback.format_exc()}\n")
        except OSError:
            pass
        raise
    app.root.mainloop()


if __name__ == "__main__":
    main()
