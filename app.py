"""LiteIPTV - مشغل IPTV خفيف لويندوز (Xtream Codes / M3U)."""
import os
import sys
import threading
import tkinter as tk
from tkinter import filedialog, messagebox, ttk

import iptv_core as core

# ---- لو كانت مكتبة VLC مرفقة مع البرنامج (نسخة مستقلة) نستخدمها ----
_HERE = os.path.dirname(sys.executable if getattr(sys, "frozen", False) else os.path.abspath(__file__))
_BUNDLED_VLC = os.path.join(_HERE, "vlc")
if os.path.isfile(os.path.join(_BUNDLED_VLC, "libvlc.dll")):
    os.environ["PYTHON_VLC_LIB_PATH"] = os.path.join(_BUNDLED_VLC, "libvlc.dll")
    os.environ["PYTHON_VLC_MODULE_PATH"] = os.path.join(_BUNDLED_VLC, "plugins")
    if hasattr(os, "add_dll_directory"):
        os.add_dll_directory(_BUNDLED_VLC)

try:
    import vlc
except Exception:  # noqa: BLE001
    vlc = None

FAV = "★ المفضلة"
ALL = "• كل القنوات"

BG = "#16181d"
PANEL = "#1f2229"
FG = "#e6e6e6"
MUTED = "#8a8f98"
ACCENT = "#4f8cff"
FONT = ("Segoe UI", 10)


class LoginDialog(tk.Toplevel):
    def __init__(self, master, settings):
        super().__init__(master)
        self.title("إعداد الاشتراك")
        self.configure(bg=BG)
        self.resizable(False, False)
        self.transient(master)
        self.result = None

        nb = ttk.Notebook(self)
        nb.pack(fill="both", expand=True, padx=12, pady=12)

        xt = ttk.Frame(nb, padding=12)
        m3 = ttk.Frame(nb, padding=12)
        nb.add(xt, text="Xtream Codes")
        nb.add(m3, text="رابط M3U")
        self.nb = nb

        x = settings.get("xtream", {})
        self.server = self._row(xt, "السيرفر (مع المنفذ):", x.get("server", ""), 0)
        self.user = self._row(xt, "اسم المستخدم:", x.get("username", ""), 1)
        self.pwd = self._row(xt, "كلمة المرور:", x.get("password", ""), 2, show="•")
        ttk.Label(xt, text="مثال: http://example.com:8080", foreground=MUTED).grid(
            row=3, column=1, sticky="w", pady=(4, 0))

        self.m3u = self._row(m3, "الرابط أو الملف:", settings.get("m3u", ""), 0, width=48)
        ttk.Button(m3, text="اختيار ملف…", command=self._browse).grid(row=1, column=1, sticky="w", pady=6)

        if settings.get("mode") == "m3u":
            nb.select(1)

        bar = ttk.Frame(self, padding=(12, 0, 12, 12))
        bar.pack(fill="x")
        ttk.Button(bar, text="دخول", style="Accent.TButton", command=self._ok).pack(side="right")
        ttk.Button(bar, text="إلغاء", command=self.destroy).pack(side="right", padx=6)
        self.bind("<Return>", lambda e: self._ok())
        self.bind("<Escape>", lambda e: self.destroy())

        self.grab_set()
        self.update_idletasks()
        px = master.winfo_rootx() + (master.winfo_width() - self.winfo_width()) // 2
        py = master.winfo_rooty() + (master.winfo_height() - self.winfo_height()) // 3
        self.geometry(f"+{max(px, 0)}+{max(py, 0)}")

    @staticmethod
    def _row(parent, label, value, r, show=None, width=36):
        ttk.Label(parent, text=label).grid(row=r, column=0, sticky="e", padx=(0, 8), pady=4)
        var = tk.StringVar(value=value)
        ttk.Entry(parent, textvariable=var, width=width, show=show or "").grid(row=r, column=1, sticky="we", pady=4)
        return var

    def _browse(self):
        f = filedialog.askopenfilename(parent=self, filetypes=[("M3U", "*.m3u *.m3u8"), ("الكل", "*.*")])
        if f:
            self.m3u.set(f)

    def _ok(self):
        if self.nb.index(self.nb.select()) == 0:
            s, u, p = self.server.get().strip(), self.user.get().strip(), self.pwd.get().strip()
            if not (s and u and p):
                messagebox.showwarning("تنبيه", "عبّ كل الحقول", parent=self)
                return
            self.result = {"mode": "xtream", "xtream": {"server": s, "username": u, "password": p}}
        else:
            m = self.m3u.get().strip()
            if not m:
                messagebox.showwarning("تنبيه", "حط الرابط أو اختر ملف", parent=self)
                return
            self.result = {"mode": "m3u", "m3u": m}
        self.destroy()


class App(tk.Tk):
    def __init__(self):
        super().__init__()
        self.title("LiteIPTV")
        self.geometry("1150x680")
        self.minsize(800, 480)
        self.configure(bg=BG)
        self._style()

        self.settings = core.load_settings()
        self.favs = set(self.settings.get("favorites", []))
        self.channels = []
        self.groups = {}
        self.visible = []          # القنوات المعروضة حاليا في القائمة
        self.current = None        # القناة الشغالة
        self.fullscreen = False
        self._search_job = None

        self._build_ui()
        self._init_player()
        self._bind_keys()
        self.protocol("WM_DELETE_WINDOW", self._on_close)

        if self.settings.get("mode"):
            self.after(200, self.reload)
        else:
            self.after(200, self.open_login)

    # ------------------------------------------------------------ UI
    def _style(self):
        st = ttk.Style(self)
        st.theme_use("clam")
        st.configure(".", background=BG, foreground=FG, fieldbackground=PANEL, font=FONT, bordercolor=PANEL)
        st.configure("TFrame", background=BG)
        st.configure("Panel.TFrame", background=PANEL)
        st.configure("TLabel", background=BG, foreground=FG)
        st.configure("Panel.TLabel", background=PANEL, foreground=FG)
        st.configure("Muted.TLabel", background=PANEL, foreground=MUTED)
        st.configure("TButton", background=PANEL, foreground=FG, padding=(10, 5), borderwidth=0)
        st.map("TButton", background=[("active", "#2b2f38")])
        st.configure("Accent.TButton", background=ACCENT, foreground="white")
        st.map("Accent.TButton", background=[("active", "#3a76e8")])
        st.configure("Icon.TButton", padding=(4, 4), font=("Segoe UI", 11))
        st.configure("TEntry", foreground=FG, insertcolor=FG, padding=5,
                     bordercolor=PANEL, lightcolor=PANEL, darkcolor=PANEL)
        st.map("TEntry", bordercolor=[("focus", ACCENT)], lightcolor=[("focus", ACCENT)])
        st.configure("TNotebook", background=BG, borderwidth=0)
        st.configure("TNotebook.Tab", background=PANEL, foreground=FG, padding=(12, 5))
        st.map("TNotebook.Tab", background=[("selected", ACCENT)])
        st.configure("Horizontal.TScale", background=ACCENT, troughcolor=BG, bordercolor=PANEL,
                     lightcolor=ACCENT, darkcolor=ACCENT, sliderlength=14, sliderthickness=14)
        st.configure("Vertical.TScrollbar", background="#2b2f38", troughcolor=PANEL, arrowcolor=MUTED,
                     bordercolor=PANEL, lightcolor="#2b2f38", darkcolor="#2b2f38", gripcount=0, arrowsize=12)
        st.map("Vertical.TScrollbar", background=[("active", "#3a3f4b")])

    def _listbox(self, parent):
        wrap = ttk.Frame(parent, style="Panel.TFrame")
        lb = tk.Listbox(wrap, bg=PANEL, fg=FG, selectbackground=ACCENT, selectforeground="white",
                        highlightthickness=0, borderwidth=0, activestyle="none", font=("Segoe UI", 11),
                        justify="right", exportselection=False)
        sb = ttk.Scrollbar(wrap, orient="vertical", command=lb.yview)
        lb.configure(yscrollcommand=sb.set)
        sb.pack(side="left", fill="y")
        lb.pack(side="right", fill="both", expand=True)
        return wrap, lb

    def _build_ui(self):
        # الشريط العلوي
        self.top = ttk.Frame(self, padding=(10, 8))
        self.top.pack(side="top", fill="x")
        ttk.Button(self.top, text="⚙ الاشتراك", command=self.open_login).pack(side="right")
        ttk.Button(self.top, text="⟳ تحديث", command=self.reload).pack(side="right", padx=6)
        self.search_var = tk.StringVar()
        self.search_var.trace_add("write", lambda *a: self._schedule_filter())
        self.search = ttk.Entry(self.top, textvariable=self.search_var, width=30, justify="right")
        self.search.pack(side="right", padx=(18, 6))
        ttk.Label(self.top, text="🔍").pack(side="right")
        self.account_lbl = ttk.Label(self.top, text="", foreground=MUTED)
        self.account_lbl.pack(side="left")

        body = ttk.Frame(self)
        body.pack(fill="both", expand=True)

        # القائمة الجانبية (يمين)
        self.side = ttk.Frame(body, style="Panel.TFrame", width=330)
        self.side.pack(side="right", fill="y", padx=(0, 10), pady=(0, 10))
        self.side.pack_propagate(False)
        ttk.Label(self.side, text="التصنيفات", style="Muted.TLabel", anchor="e").pack(fill="x", padx=10, pady=(8, 2))
        cw, self.cat_lb = self._listbox(self.side)
        cw.pack(fill="x", padx=6)
        self.cat_lb.configure(height=9)
        self.cat_lb.bind("<<ListboxSelect>>", lambda e: self._filter())
        ttk.Label(self.side, text="القنوات", style="Muted.TLabel", anchor="e").pack(fill="x", padx=10, pady=(10, 2))
        chw, self.ch_lb = self._listbox(self.side)
        chw.pack(fill="both", expand=True, padx=6, pady=(0, 6))
        self.ch_lb.bind("<Double-Button-1>", lambda e: self.play_selected())
        self.ch_lb.bind("<Return>", lambda e: self.play_selected())

        # منطقة الفيديو
        main = ttk.Frame(body)
        main.pack(side="left", fill="both", expand=True, padx=(10, 10), pady=(0, 10))
        self.video = tk.Frame(main, bg="black", highlightthickness=0)
        self.video.pack(fill="both", expand=True)
        self.overlay = tk.Label(self.video, text="اختر قناة من القائمة", bg="black", fg=MUTED,
                                font=("Segoe UI", 14))
        self.overlay.place(relx=0.5, rely=0.5, anchor="center")
        for w in (self.video, self.overlay):
            w.bind("<Double-Button-1>", lambda e: self.toggle_fullscreen())

        # أزرار التحكم
        self.controls = ttk.Frame(main, style="Panel.TFrame", padding=(8, 6))
        self.controls.pack(fill="x", pady=(8, 0))
        ttk.Button(self.controls, text="⏹", width=3, style="Icon.TButton", command=self.stop).pack(side="left")
        ttk.Button(self.controls, text="▲", width=3, style="Icon.TButton", command=lambda: self.step(-1)).pack(side="left", padx=(6, 0))
        ttk.Button(self.controls, text="▼", width=3, style="Icon.TButton", command=lambda: self.step(1)).pack(side="left", padx=(4, 0))
        ttk.Button(self.controls, text="⛶", width=3, style="Icon.TButton", command=self.toggle_fullscreen).pack(side="left", padx=(6, 0))
        self.fav_btn = ttk.Button(self.controls, text="☆", width=3, style="Icon.TButton", command=self.toggle_fav)
        self.fav_btn.pack(side="left", padx=(6, 0))
        self.vol = tk.IntVar(value=self.settings.get("volume", 80))
        ttk.Scale(self.controls, from_=0, to=100, variable=self.vol, length=120,
                  command=lambda v: self._set_volume()).pack(side="left", padx=(14, 0))
        ttk.Label(self.controls, text="🔊", style="Panel.TLabel").pack(side="left", padx=(4, 0))
        self.status = ttk.Label(self.controls, text="", style="Panel.TLabel", anchor="e")
        self.status.pack(side="right", fill="x", expand=True)

    def _bind_keys(self):
        self.bind("<F11>", lambda e: self.toggle_fullscreen())
        self.bind("<Escape>", lambda e: self.fullscreen and self.toggle_fullscreen())
        self.bind("<Control-f>", lambda e: self.search.focus_set())
        self.bind("<Prior>", lambda e: self.step(-1))   # Page Up
        self.bind("<Next>", lambda e: self.step(1))     # Page Down
        self.bind("<Control-Up>", lambda e: self._nudge_volume(5))
        self.bind("<Control-Down>", lambda e: self._nudge_volume(-5))
        self.bind("<Control-m>", lambda e: self.player and self.player.audio_toggle_mute())

    # ------------------------------------------------------------ player
    def _init_player(self):
        self.player = None
        if vlc is None:
            self.overlay.configure(text="مكتبة VLC غير موجودة.\nثبّت VLC نسخة 64-bit من videolan.org ثم أعد التشغيل.")
            return
        try:
            self.vlc = vlc.Instance(["--network-caching=1500", "--no-video-title-show", "--quiet",
                                     f"--http-user-agent={core.USER_AGENT}"])
            self.player = self.vlc.media_player_new()
        except Exception as e:  # noqa: BLE001
            self.overlay.configure(text=f"تعذر تشغيل VLC:\n{e}")
            return
        self.player.video_set_mouse_input(False)
        self.player.video_set_key_input(False)
        self.update_idletasks()
        wid = self.video.winfo_id()
        if sys.platform.startswith("win"):
            self.player.set_hwnd(wid)
        elif sys.platform == "darwin":
            self.player.set_nsobject(wid)
        else:
            self.player.set_xwindow(wid)
        self._set_volume()
        em = self.player.event_manager()
        em.event_attach(vlc.EventType.MediaPlayerPlaying, lambda e: self.after(0, self._on_playing))
        em.event_attach(vlc.EventType.MediaPlayerEncounteredError, lambda e: self.after(0, self._on_error))
        em.event_attach(vlc.EventType.MediaPlayerBuffering, lambda e: self.after(0, self._on_buffer, e.u.new_cache))

    def play(self, ch):
        if not self.player:
            return
        self.current = ch
        self.overlay.place_forget()
        self.player.set_media(self.vlc.media_new(ch.url))
        self.player.play()
        self.status.configure(text=f"جاري الاتصال… {ch.name}")
        self.fav_btn.configure(text="★" if ch.url in self.favs else "☆")
        self.title(f"{ch.name} — LiteIPTV")

    def play_selected(self):
        sel = self.ch_lb.curselection()
        if sel:
            self.play(self.visible[sel[0]])

    def step(self, d):
        if not self.visible:
            return
        sel = self.ch_lb.curselection()
        i = (sel[0] + d) if sel else 0
        i = max(0, min(len(self.visible) - 1, i))
        self.ch_lb.selection_clear(0, "end")
        self.ch_lb.selection_set(i)
        self.ch_lb.see(i)
        self.play(self.visible[i])

    def stop(self):
        if self.player:
            self.player.stop()
        self.current = None
        self.status.configure(text="متوقف")
        self.overlay.configure(text="اختر قناة من القائمة")
        self.overlay.place(relx=0.5, rely=0.5, anchor="center")
        self.title("LiteIPTV")

    def _on_playing(self):
        if self.current:
            self.status.configure(text=f"▶ {self.current.name}")

    def _on_buffer(self, pct):
        if self.current and pct < 100:
            self.status.configure(text=f"تحميل {int(pct)}% — {self.current.name}")
        elif self.current:
            self._on_playing()

    def _on_error(self):
        name = self.current.name if self.current else ""
        self.status.configure(text=f"✖ تعذر تشغيل القناة {name}")
        self.overlay.configure(text="القناة لا تعمل حالياً — جرّب قناة ثانية")
        self.overlay.place(relx=0.5, rely=0.5, anchor="center")

    def _set_volume(self):
        if self.player:
            self.player.audio_set_volume(int(self.vol.get()))

    def _nudge_volume(self, d):
        self.vol.set(max(0, min(100, self.vol.get() + d)))
        self._set_volume()

    def toggle_fullscreen(self):
        self.fullscreen = not self.fullscreen
        self.attributes("-fullscreen", self.fullscreen)
        if self.fullscreen:
            self.top.pack_forget()
            self.side.pack_forget()
            self.controls.pack_forget()
        else:
            self.top.pack(side="top", fill="x", before=self.nametowidget(self.side.winfo_parent()))
            self.side.pack(side="right", fill="y", padx=(0, 10), pady=(0, 10),
                           before=self.nametowidget(self.video.winfo_parent()))
            self.controls.pack(fill="x", pady=(8, 0))

    def toggle_fav(self):
        if not self.current:
            return
        u = self.current.url
        if u in self.favs:
            self.favs.discard(u)
        else:
            self.favs.add(u)
        self.fav_btn.configure(text="★" if u in self.favs else "☆")
        self.settings["favorites"] = sorted(self.favs)
        core.save_settings(self.settings)
        if self._selected_group() == FAV:
            self._filter()

    # ------------------------------------------------------------ data
    def open_login(self):
        dlg = LoginDialog(self, self.settings)
        self.wait_window(dlg)
        if dlg.result:
            self.settings.update(dlg.result)
            core.save_settings(self.settings)
            self.reload()

    def reload(self):
        s = dict(self.settings)
        if not s.get("mode"):
            return
        self.status.configure(text="جاري تحميل القنوات…")
        self.config(cursor="watch")

        def work():
            try:
                info = {}
                if s["mode"] == "xtream":
                    x = s["xtream"]
                    chans, info = core.load_xtream(x["server"], x["username"], x["password"])
                else:
                    chans = core.load_m3u(s["m3u"])
                self.after(0, self._loaded, chans, info, None)
            except Exception as e:  # noqa: BLE001
                self.after(0, self._loaded, [], {}, e)

        threading.Thread(target=work, daemon=True).start()

    def _loaded(self, chans, info, err):
        self.config(cursor="")
        if err:
            self.status.configure(text="فشل التحميل")
            messagebox.showerror("خطأ", f"تعذر تحميل القنوات:\n{err}")
            return
        self.channels = chans
        self.groups = {}
        for c in chans:
            self.groups.setdefault(c.group, []).append(c)
        self.cat_lb.delete(0, "end")
        for g in [ALL, FAV, *self.groups.keys()]:
            self.cat_lb.insert("end", g)
        self.cat_lb.selection_set(0)
        self._filter()
        self.status.configure(text=f"تم تحميل {len(chans)} قناة")

        exp = info.get("exp_date")
        if exp and str(exp).isdigit():
            import datetime as dt
            d = dt.datetime.fromtimestamp(int(exp)).strftime("%Y-%m-%d")
            self.account_lbl.configure(text=f"الاشتراك ينتهي: {d}")
        else:
            self.account_lbl.configure(text="")

    def _selected_group(self):
        sel = self.cat_lb.curselection()
        return self.cat_lb.get(sel[0]) if sel else ALL

    def _schedule_filter(self):
        if self._search_job:
            self.after_cancel(self._search_job)
        self._search_job = self.after(200, self._filter)

    def _filter(self):
        g = self._selected_group()
        if g == ALL:
            items = self.channels
        elif g == FAV:
            items = [c for c in self.channels if c.url in self.favs]
        else:
            items = self.groups.get(g, [])
        q = self.search_var.get().strip().lower()
        if q:
            items = [c for c in items if q in c.name.lower()]
        self.visible = items
        self.ch_lb.delete(0, "end")
        self.ch_lb.insert("end", *[c.name for c in items])

    def _on_close(self):
        self.settings["volume"] = int(self.vol.get())
        core.save_settings(self.settings)
        if self.player:
            self.player.stop()
        self.destroy()


if __name__ == "__main__":
    if sys.platform.startswith("win"):
        try:  # نص واضح على الشاشات عالية الدقة
            import ctypes
            ctypes.windll.shcore.SetProcessDpiAwareness(1)
        except Exception:  # noqa: BLE001
            pass
    App().mainloop()
