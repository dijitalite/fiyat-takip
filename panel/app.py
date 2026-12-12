"""Fiyat Takip — masaüstü panel (koyu tema).

Açılışta GitHub deposundaki son verileri çeker, ürünlerin mağaza karşılaştırmasını gösterir.
Ürün ekleme/silme/düzenleme, hedef fiyat ve mağaza hariç tutma buradan yapılır.
Fiyat izleme ve Telegram uyarıları GitHub'da 7/24 çalışır; panel kapalıyken de sürer.
"""
from __future__ import annotations

import json
import os
import sys
import threading
import tkinter as tk
import webbrowser
from datetime import datetime
from tkinter import ttk

import customtkinter as ctk

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from panel import model  # noqa: E402
from panel.github_api import GitHub  # noqa: E402

APP_NAME = "Fiyat Takip"
CONF_DIR = os.path.join(os.environ.get("APPDATA") or os.path.expanduser("~"), "FiyatTakip")
CONF_PATH = os.path.join(CONF_DIR, "ayarlar.json")

# Renkler: koyu gri + turuncu
BG = "#1c1d20"        # pencere
CARD = "#26282c"      # kartlar
CARD2 = "#2f3237"     # başlıklar, giriş alanları
LINE = "#3a3d43"
TEXT = "#e9e9ea"
MUTED = "#9a9ca3"
DIM = "#6c6f76"
ORANGE = "#ff8a1f"
ORANGE_H = "#ff9f4a"
ORANGE_DARK = "#4a2f17"  # seçili satır
GREEN = "#7cc96b"
RED = "#ef5b51"

FONT = "Segoe UI"


def F(size=11, weight="normal"):
    return ctk.CTkFont(family=FONT, size=size, weight=weight)


def load_conf() -> dict:
    try:
        with open(CONF_PATH, encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return {"owner": "dijitalite", "repo": "fiyat-takip", "token": "", "auto_check": True}


def save_conf(c: dict) -> None:
    os.makedirs(CONF_DIR, exist_ok=True)
    with open(CONF_PATH, "w", encoding="utf-8") as f:
        json.dump(c, f, ensure_ascii=False, indent=1)


def fmt_time(s: str | None) -> str:
    t = model.parse_dt(s)
    if not t:
        return "–"
    mins = int((datetime.now(t.tzinfo) - t).total_seconds() // 60)
    if mins < 1:
        return "az önce"
    if mins < 60:
        return f"{mins} dk önce"
    if mins < 24 * 60:
        return f"{mins // 60} sa önce"
    return t.strftime("%d.%m %H:%M")


# ====================================================================== ortak parçalar

def btn(master, text, command, primary=False, danger=False, width=None):
    kw = dict(text=text, command=command, height=34, corner_radius=8, font=F(11, "bold" if primary else "normal"))
    if width:
        kw["width"] = width
    if primary:
        kw.update(fg_color=ORANGE, hover_color=ORANGE_H, text_color="#1c1d20")
    elif danger:
        kw.update(fg_color=CARD2, hover_color="#4a2a28", text_color=RED, border_width=1, border_color=LINE)
    else:
        kw.update(fg_color=CARD2, hover_color=LINE, text_color=TEXT, border_width=1, border_color=LINE)
    return ctk.CTkButton(master, **kw)


class Dialog(ctk.CTkToplevel):
    def __init__(self, master, title):
        super().__init__(master, fg_color=BG)
        self.title(title)
        self.resizable(False, False)
        self.transient(master)
        self.result = None
        self.body = ctk.CTkFrame(self, fg_color=CARD, corner_radius=12)
        self.body.pack(fill="both", expand=True, padx=14, pady=14)
        self.after(50, self._center)

    def _center(self):
        self.update_idletasks()
        m = self.master
        x = m.winfo_rootx() + (m.winfo_width() - self.winfo_width()) // 2
        y = m.winfo_rooty() + (m.winfo_height() - self.winfo_height()) // 3
        self.geometry(f"+{max(x, 0)}+{max(y, 0)}")
        self.grab_set()
        self.focus_force()

    def buttons(self, items):
        bar = ctk.CTkFrame(self.body, fg_color="transparent")
        bar.pack(fill="x", padx=18, pady=(6, 16))
        for text, value, primary in reversed(items):
            btn(bar, text, lambda v=value: self._close(v), primary=primary).pack(side="right", padx=(8, 0))

    def _close(self, value):
        self.result = value
        self.destroy()


def ask(master, title, text, items=(("Tamam", True, True),)):
    """Temaya uygun mesaj kutusu. items: (metin, dönüş değeri, birincil_mi)."""
    d = Dialog(master, title)
    ctk.CTkLabel(d.body, text=text, font=F(11), text_color=TEXT, justify="left",
                 wraplength=420).pack(anchor="w", padx=18, pady=(18, 10))
    d.buttons(items)
    master.wait_window(d)
    return d.result


def labeled_entry(parent, label, value="", show=None, width=360, hint=None):
    ctk.CTkLabel(parent, text=label, font=F(10), text_color=MUTED).pack(anchor="w", padx=18, pady=(10, 2))
    v = tk.StringVar(value=value)
    e = ctk.CTkEntry(parent, textvariable=v, width=width, height=34, corner_radius=8, show=show,
                     fg_color=CARD2, border_color=LINE, text_color=TEXT, font=F(11))
    e.pack(anchor="w", padx=18)
    if hint:
        ctk.CTkLabel(parent, text=hint, font=F(9), text_color=DIM).pack(anchor="w", padx=18)
    return v, e


# ====================================================================== diyaloglar

class SettingsDialog(Dialog):
    def __init__(self, master, conf):
        super().__init__(master, "Bağlantı ayarları")
        ctk.CTkLabel(self.body, text="GitHub bağlantısı", font=F(15, "bold"), text_color=TEXT
                     ).pack(anchor="w", padx=18, pady=(16, 0))
        ctk.CTkLabel(self.body, text="Panel, fiyat takip sisteminin çalıştığı depoya bağlanır.",
                     font=F(10), text_color=MUTED).pack(anchor="w", padx=18)
        self.v_owner, _ = labeled_entry(self.body, "Kullanıcı adı", conf.get("owner", ""))
        self.v_repo, _ = labeled_entry(self.body, "Depo adı", conf.get("repo", ""))
        self.v_token, _ = labeled_entry(self.body, "Erişim anahtarı (token)", conf.get("token", ""), show="•",
                                        hint="Yalnızca bu bilgisayarda, kullanıcı klasöründe saklanır.")
        self.v_auto = tk.BooleanVar(value=conf.get("auto_check", True))
        ctk.CTkCheckBox(self.body, text="Panel açılınca yeni fiyat kontrolü başlat", variable=self.v_auto,
                        font=F(10), text_color=TEXT, fg_color=ORANGE, hover_color=ORANGE_H,
                        border_color=LINE, corner_radius=5).pack(anchor="w", padx=18, pady=(14, 4))
        bar = ctk.CTkFrame(self.body, fg_color="transparent")
        bar.pack(fill="x", padx=18, pady=(10, 16))
        btn(bar, "Kaydet", self._ok, primary=True).pack(side="right")
        btn(bar, "İptal", self.destroy).pack(side="right", padx=8)

    def _ok(self):
        vals = [self.v_owner.get().strip(), self.v_repo.get().strip(), self.v_token.get().strip()]
        if not all(vals):
            ask(self, APP_NAME, "Üç alanın da doldurulması gerekiyor.")
            return
        self.result = {"owner": vals[0], "repo": vals[1], "token": vals[2], "auto_check": self.v_auto.get()}
        self.destroy()


def parse_price(s: str) -> float:
    s = s.strip().replace("TL", "").replace("₺", "").strip()
    if "," in s:
        s = s.replace(".", "").replace(",", ".")
    elif s.count(".") == 1 and len(s.split(".")[1]) == 3:
        s = s.replace(".", "")
    return float(s)


class ProductDialog(Dialog):
    def __init__(self, master, product: dict | None, existing_codes: set[str]):
        super().__init__(master, "Ürünü düzenle" if product else "Yeni ürün")
        self.existing = existing_codes - ({product["model_kodu"]} if product else set())
        p = product or {}
        ctk.CTkLabel(self.body, text="Ürünü düzenle" if product else "Yeni ürün", font=F(15, "bold"),
                     text_color=TEXT).pack(anchor="w", padx=18, pady=(16, 0))
        self.v = {}
        self.v["ad"], _ = labeled_entry(self.body, "Ürün adı", p.get("ad", ""), width=460)
        self.v["model_kodu"], _ = labeled_entry(
            self.body, "Model kodu", p.get("model_kodu", ""), width=460,
            hint="Tam kod, varyant eki dahil (ör. MLE.41910.LDV). Eşleştirme buna göre yapılır.")
        row = ctk.CTkFrame(self.body, fg_color="transparent")
        row.pack(fill="x")
        left, right = ctk.CTkFrame(row, fg_color="transparent"), ctk.CTkFrame(row, fg_color="transparent")
        left.pack(side="left")
        right.pack(side="left")
        self.v["barkod"], _ = labeled_entry(left, "Barkod (biliyorsan)", p.get("barkod") or "", width=215)
        tgt = "" if p.get("hedef_fiyat") in (None, "") else f"{float(p['hedef_fiyat']):.0f}"
        self.v["hedef_fiyat"], _ = labeled_entry(right, "Hedef fiyat (TL)", tgt, width=215)
        self.v["haric_kodlar"], _ = labeled_entry(
            self.body, "Karışabilecek kodlar (virgülle)", ", ".join(p.get("haric_kodlar") or []), width=460)
        ctk.CTkLabel(self.body, text="Bildiğin mağaza bağlantıları (her satıra bir tane)", font=F(10),
                     text_color=MUTED).pack(anchor="w", padx=18, pady=(10, 2))
        self.links = ctk.CTkTextbox(self.body, width=460, height=90, corner_radius=8, fg_color=CARD2,
                                    border_color=LINE, border_width=1, text_color=TEXT, font=F(10), wrap="none")
        self.links.pack(anchor="w", padx=18)
        self.links.insert("1.0", "\n".join(p.get("baglantilar") or []))
        bar = ctk.CTkFrame(self.body, fg_color="transparent")
        bar.pack(fill="x", padx=18, pady=(14, 16))
        btn(bar, "Kaydet", self._ok, primary=True).pack(side="right")
        btn(bar, "İptal", self.destroy).pack(side="right", padx=8)

    def _ok(self):
        g = {k: v.get().strip() for k, v in self.v.items()}
        if not g["ad"] or not g["model_kodu"]:
            ask(self, APP_NAME, "Ürün adı ve model kodu zorunlu.")
            return
        if g["model_kodu"] in self.existing:
            ask(self, APP_NAME, "Bu model kodu zaten listede.")
            return
        target = None
        if g["hedef_fiyat"]:
            try:
                target = parse_price(g["hedef_fiyat"])
            except ValueError:
                ask(self, APP_NAME, "Hedef fiyat sayı olmalı (ör. 6500).")
                return
        links = [x.strip() for x in self.links.get("1.0", "end").splitlines() if x.strip().startswith("http")]
        self.result = {
            "ad": g["ad"], "model_kodu": g["model_kodu"], "barkod": g["barkod"] or None, "hedef_fiyat": target,
            "haric_kodlar": [x.strip() for x in g["haric_kodlar"].split(",") if x.strip()],
            "baglantilar": links,
        }
        self.destroy()


class TargetDialog(Dialog):
    def __init__(self, master, p):
        super().__init__(master, "Hedef fiyat")
        ctk.CTkLabel(self.body, text=p["ad"], font=F(14, "bold"), text_color=TEXT,
                     wraplength=360, justify="left").pack(anchor="w", padx=18, pady=(16, 0))
        cur = "" if not p.get("hedef_fiyat") else f"{float(p['hedef_fiyat']):.0f}"
        self.v, e = labeled_entry(self.body, "Bu fiyatın altına inince uyarı gelir (boş: hedef yok)", cur, width=200)
        e.focus_set()
        bar = ctk.CTkFrame(self.body, fg_color="transparent")
        bar.pack(fill="x", padx=18, pady=(14, 16))
        btn(bar, "Kaydet", self._ok, primary=True).pack(side="right")
        btn(bar, "İptal", self.destroy).pack(side="right", padx=8)
        self.bind("<Return>", lambda e: self._ok())

    def _ok(self):
        s = self.v.get().strip()
        if not s:
            self.result = ("clear",)
        else:
            try:
                self.result = ("set", parse_price(s))
            except ValueError:
                ask(self, APP_NAME, "Sayı gir (ör. 6500).")
                return
        self.destroy()


# ====================================================================== ana pencere

class App(ctk.CTk):
    def __init__(self):
        ctk.set_appearance_mode("dark")
        super().__init__(fg_color=BG)
        self.title(APP_NAME)
        self.geometry("1440x860")
        self.minsize(1100, 660)
        self.conf = load_conf()
        self.gh: GitHub | None = None
        self.data = model.load_products(None)
        self.snap = {"listings": {}}
        self.history = ""
        self.selected_code: str | None = None
        self._rows: dict[str, model.Row] = {}
        self._polling = False
        self._tree_style()
        self._build()
        self.after(200, self._startup)

    # ------------------------------------------------------------ görünüm
    def _tree_style(self):
        s = ttk.Style(self)
        s.theme_use("clam")
        s.configure("Dark.Treeview", background=CARD, fieldbackground=CARD, foreground=TEXT,
                    rowheight=34, borderwidth=0, relief="flat", font=(FONT, 10))
        s.map("Dark.Treeview", background=[("selected", ORANGE_DARK)], foreground=[("selected", TEXT)])
        s.configure("Dark.Treeview.Heading", background=CARD, foreground=MUTED, relief="flat",
                    borderwidth=0, font=(FONT, 9, "bold"), padding=(6, 8))
        s.map("Dark.Treeview.Heading", background=[("active", CARD)])
        s.layout("Dark.Treeview", [("Dark.Treeview.treearea", {"sticky": "nswe"})])

    def _card(self, master, **kw):
        return ctk.CTkFrame(master, fg_color=CARD, corner_radius=14, **kw)

    def _build(self):
        # Üst çubuk
        top = ctk.CTkFrame(self, fg_color="transparent")
        top.pack(fill="x", padx=18, pady=(16, 10))
        ctk.CTkLabel(top, text="●", font=F(18), text_color=ORANGE).pack(side="left")
        ctk.CTkLabel(top, text=" Fiyat Takip", font=F(18, "bold"), text_color=TEXT).pack(side="left")
        btn(top, "⚙", self.open_settings, width=38).pack(side="right")
        btn(top, "＋  Ürün ekle", self.add_product, primary=True).pack(side="right", padx=(8, 8))
        btn(top, "Yeni mağaza ara", lambda: self.run_remote("discover")).pack(side="right", padx=(8, 0))
        btn(top, "Şimdi kontrol et", lambda: self.run_remote("check")).pack(side="right", padx=(8, 0))
        btn(top, "Yenile", self.reload).pack(side="right")
        self.status = ctk.CTkLabel(top, text="", font=F(10), text_color=MUTED)
        self.status.pack(side="right", padx=16)

        body = ctk.CTkFrame(self, fg_color="transparent")
        body.pack(fill="both", expand=True, padx=18, pady=(0, 18))
        body.grid_columnconfigure(0, weight=0, minsize=500)
        body.grid_columnconfigure(1, weight=1)
        body.grid_rowconfigure(0, weight=1)

        # Sol kart: ürünler
        left = self._card(body)
        left.grid(row=0, column=0, sticky="nsew", padx=(0, 14))
        ctk.CTkLabel(left, text="Ürünler", font=F(13, "bold"), text_color=TEXT).pack(anchor="w", padx=18, pady=(14, 6))
        wrap = ctk.CTkFrame(left, fg_color=CARD)
        wrap.pack(fill="both", expand=True, padx=10, pady=(0, 12))
        self.tv_products = ttk.Treeview(wrap, style="Dark.Treeview", columns=("best", "target", "n"),
                                        show="tree headings", selectmode="browse")
        for c, t, w, a in [("#0", "ÜRÜN", 200, "w"), ("best", "EN DÜŞÜK", 110, "e"),
                           ("target", "HEDEF", 100, "e"), ("n", "MAĞAZA", 72, "center")]:
            self.tv_products.heading(c, text=t, anchor=a)
            self.tv_products.column(c, width=w, anchor=a, stretch=(c == "#0"))
        self.tv_products.tag_configure("hit", foreground=GREEN)
        self.tv_products.pack(fill="both", expand=True)
        self.tv_products.bind("<<TreeviewSelect>>", lambda e: self._on_product())
        self.lbl_legend = ctk.CTkLabel(left, text="Yeşil: hedef fiyata ulaşıldı", font=F(9), text_color=DIM)
        self.lbl_legend.pack(anchor="w", padx=18, pady=(0, 12))

        # Sağ taraf
        right = ctk.CTkFrame(body, fg_color="transparent")
        right.grid(row=0, column=1, sticky="nsew")
        right.grid_rowconfigure(1, weight=3)
        right.grid_rowconfigure(2, weight=2)
        right.grid_columnconfigure(0, weight=1)

        head = self._card(right)
        head.grid(row=0, column=0, sticky="ew", pady=(0, 14))
        hl = ctk.CTkFrame(head, fg_color="transparent")
        hl.pack(side="left", fill="x", expand=True, padx=18, pady=14)
        self.lbl_title = ctk.CTkLabel(hl, text="Bir ürün seç", font=F(17, "bold"), text_color=TEXT, anchor="w")
        self.lbl_title.pack(anchor="w")
        self.lbl_info = ctk.CTkLabel(hl, text="", font=F(10), text_color=MUTED, anchor="w")
        self.lbl_info.pack(anchor="w")
        hr = ctk.CTkFrame(head, fg_color="transparent")
        hr.pack(side="right", padx=14)
        self.lbl_best = ctk.CTkLabel(hr, text="", font=F(20, "bold"), text_color=ORANGE)
        self.lbl_best.pack(side="left", padx=(0, 18))
        btn(hr, "Hedef", self.set_target, width=80).pack(side="left", padx=3)
        btn(hr, "Düzenle", self.edit_product, width=80).pack(side="left", padx=3)
        btn(hr, "Sil", self.delete_product, danger=True, width=60).pack(side="left", padx=3)

        table = self._card(right)
        table.grid(row=1, column=0, sticky="nsew", pady=(0, 14))
        th = ctk.CTkFrame(table, fg_color="transparent")
        th.pack(fill="x", padx=18, pady=(12, 4))
        ctk.CTkLabel(th, text="Mağaza karşılaştırması", font=F(13, "bold"), text_color=TEXT).pack(side="left")
        btn(th, "Hariç tut / geri al", self.toggle_exclude).pack(side="right")
        btn(th, "Sayfayı aç", self.open_row).pack(side="right", padx=8)
        tw = ctk.CTkFrame(table, fg_color=CARD)
        tw.pack(fill="both", expand=True, padx=10, pady=(0, 12))
        cols = ("store", "seller", "price", "diff", "stock", "seen", "status")
        self.tv_rows = ttk.Treeview(tw, style="Dark.Treeview", columns=cols, show="headings", selectmode="browse")
        for c, t, w, a in [("store", "MAĞAZA", 170, "w"), ("seller", "SATICI", 150, "w"),
                           ("price", "FİYAT", 110, "e"), ("diff", "FARK", 80, "e"),
                           ("stock", "STOK", 60, "center"), ("seen", "SON OKUMA", 95, "center"),
                           ("status", "DURUM", 100, "center")]:
            self.tv_rows.heading(c, text=t, anchor=a)
            self.tv_rows.column(c, width=w, anchor=a)
        self.tv_rows.tag_configure("best", foreground=ORANGE, font=(FONT, 10, "bold"))
        self.tv_rows.tag_configure("dim", foreground=DIM)
        sb = ctk.CTkScrollbar(tw, command=self.tv_rows.yview, fg_color=CARD, button_color=LINE,
                              button_hover_color=DIM)
        self.tv_rows.configure(yscrollcommand=sb.set)
        sb.pack(side="right", fill="y")
        self.tv_rows.pack(fill="both", expand=True)
        self.tv_rows.bind("<Double-1>", lambda e: self.open_row())
        self.tv_rows.bind("<Button-3>", self._row_menu)

        chart = self._card(right)
        chart.grid(row=2, column=0, sticky="nsew")
        ctk.CTkLabel(chart, text="En düşük fiyatın seyri", font=F(13, "bold"), text_color=TEXT
                     ).pack(anchor="w", padx=18, pady=(12, 0))
        self.canvas = tk.Canvas(chart, background=CARD, highlightthickness=0, height=200)
        self.canvas.pack(fill="both", expand=True, padx=14, pady=(4, 12))
        self.canvas.bind("<Configure>", lambda e: self.draw_chart())

        self.menu = tk.Menu(self, tearoff=0, bg=CARD2, fg=TEXT, activebackground=ORANGE,
                            activeforeground="#1c1d20", bd=0, font=(FONT, 10))
        self.menu.add_command(label="Sayfayı tarayıcıda aç", command=self.open_row)
        self.menu.add_command(label="Hariç tut / geri al", command=self.toggle_exclude)

    # ------------------------------------------------------------ yardımcılar
    def set_status(self, text, color=MUTED):
        self.status.configure(text=text, text_color=color)

    def bg(self, work, done=None, busy="Çalışıyor…"):
        self.set_status(busy, ORANGE)

        def runner():
            try:
                res, err = work(), None
            except Exception as e:  # noqa: BLE001
                res, err = None, e
            self.after(0, lambda: self._bg_done(res, err, done))

        threading.Thread(target=runner, daemon=True).start()

    def _bg_done(self, res, err, done):
        if err:
            self.set_status("Hata", RED)
            ask(self, APP_NAME, str(err))
            return
        if done:
            done(res)

    # ------------------------------------------------------------ açılış / veri
    def _startup(self):
        if not self.conf.get("token"):
            self.open_settings(first=True)
            if not self.conf.get("token"):
                self.set_status("Bağlantı ayarı yapılmadı", RED)
                return
        self.gh = GitHub(self.conf["owner"], self.conf["repo"], self.conf["token"])
        self.reload(then_check=self.conf.get("auto_check", True))

    def open_settings(self, first=False):
        d = SettingsDialog(self, self.conf)
        self.wait_window(d)
        if d.result:
            self.conf = d.result
            save_conf(self.conf)
            self.gh = GitHub(self.conf["owner"], self.conf["repo"], self.conf["token"])
            if not first:
                self.reload()

    def reload(self, then_check=False):
        if not self.gh:
            return

        def work():
            return (self.gh.read("products.yaml"), self.gh.read("data/state.json"),
                    self.gh.read("data/history.csv"), self.gh.latest_run())

        def done(res):
            prod, state, hist, run = res
            self.data = model.load_products(prod)
            self.snap = model.load_state(state)
            self.history = hist or ""
            self.refresh_products()
            last = self.snap.get("last_check")
            txt = f"Son kontrol {fmt_time(last)}" if last else "Henüz kontrol yapılmadı"
            color = MUTED
            if run and run.get("status") != "completed":
                txt += "  ·  yeni kontrol sürüyor"
                color = ORANGE
                self._poll_run()
            elif run and run.get("conclusion") == "failure":
                txt += "  ·  son çalıştırma hatalı"
                color = RED
            self.set_status(txt, color)
            if then_check:
                self.run_remote("check", quiet=True)

        self.bg(work, done, "Veriler çekiliyor…")

    def run_remote(self, komut, quiet=False):
        if not self.gh:
            return

        def done(_):
            msg = ("Fiyat kontrolü başlatıldı. Sonuçlar birkaç dakika içinde gelecek."
                   if komut == "check" else
                   "Yeni mağaza taraması başlatıldı. Bulunan mağazalar birkaç dakika içinde listede görünecek.")
            self.set_status("Kontrol sürüyor…" if komut == "check" else "Mağaza taraması sürüyor…", ORANGE)
            if not quiet:
                ask(self, APP_NAME, msg)
            self.after(15000, self._poll_run)

        self.bg(lambda: self.gh.dispatch(komut), done, "Başlatılıyor…")

    def _poll_run(self):
        if self._polling or not self.gh:
            return
        self._polling = True

        def done(run):
            self._polling = False
            if run and run.get("status") != "completed":
                self.after(20000, self._poll_run)
            else:
                self.reload()

        self.bg(self.gh.latest_run, done, self.status.cget("text"))

    # ------------------------------------------------------------ çizim
    def refresh_products(self):
        keep = self.selected_code
        self.tv_products.delete(*self.tv_products.get_children())
        for s in model.summaries(self.snap, self.data):
            self.tv_products.insert("", "end", iid=s.code, text="  " + s.name, tags=("hit",) if s.at_target else (),
                                    values=(model.tl(s.best) if s.best else "–",
                                            model.tl(s.target) if s.target else "–", s.stores))
        codes = [p["model_kodu"] for p in self.data["urunler"]]
        if keep in codes:
            self.tv_products.selection_set(keep)
        elif codes:
            self.tv_products.selection_set(codes[0])
        else:
            self.selected_code = None
        self.show_product()

    def _on_product(self):
        sel = self.tv_products.selection()
        self.selected_code = sel[0] if sel else None
        self.show_product()

    def current(self) -> dict | None:
        return model.find_product(self.data, self.selected_code) if self.selected_code else None

    def show_product(self):
        p = self.current()
        self.tv_rows.delete(*self.tv_rows.get_children())
        self._rows = {}
        if not p:
            self.lbl_title.configure(text="Bir ürün seç ya da ekle")
            self.lbl_info.configure(text="")
            self.lbl_best.configure(text="")
            self.draw_chart()
            return
        self.lbl_title.configure(text=p["ad"])
        info = [f"Model {p['model_kodu']}"]
        if p.get("barkod"):
            info.append(f"Barkod {p['barkod']}")
        info.append(f"Hedef {model.tl(float(p['hedef_fiyat']))}" if p.get("hedef_fiyat") else "Hedef yok")
        self.lbl_info.configure(text="   ·   ".join(info))
        rows = model.comparison(self.snap, p)
        best = next((r for r in rows if r.is_best), None)
        self.lbl_best.configure(text=model.tl(best.price) if best else "")
        for i, r in enumerate(rows):
            iid = f"r{i}"
            self._rows[iid] = r
            valid = r.status == "izleniyor" and r.in_stock
            if r.is_best:
                diff = "en ucuz"
            elif valid and r.diff_pct is not None:
                diff = f"+%{r.diff_pct:.1f}".replace(".", ",")
            else:
                diff = ""
            stock = "" if r.in_stock is None else ("var" if r.in_stock else "yok")
            tags = ("best",) if r.is_best else (() if valid else ("dim",))
            self.tv_rows.insert("", "end", iid=iid, tags=tags, values=(
                "  " + r.store, r.seller, model.tl(r.price) if r.price else "–", diff, stock,
                fmt_time(r.last_seen), r.status))
        self.draw_chart()

    def draw_chart(self):
        c = self.canvas
        c.delete("all")
        p = self.current()
        w, h = c.winfo_width(), c.winfo_height()
        if not p or w < 50:
            return
        series = model.lowest_price_series(self.history, p, self.snap)
        target = float(p["hedef_fiyat"]) if p.get("hedef_fiyat") else None
        if not series:
            c.create_text(w / 2, h / 2, text="Fiyat geçmişi ilk kontrollerden sonra burada görünecek.",
                          fill=DIM, font=(FONT, 10))
            return
        now = datetime.now(series[0][0].tzinfo)
        pts = series + [(now, series[-1][1])]
        ys = [v for _, v in pts] + ([target] if target else [])
        lo, hi = min(ys), max(ys)
        pad = max((hi - lo) * 0.15, hi * 0.02)
        lo, hi = lo - pad, hi + pad
        t0, t1 = pts[0][0].timestamp(), pts[-1][0].timestamp()
        if t1 - t0 < 3600:
            t0 = t1 - 3600
        L, R, T, B = 78, 16, 12, 26

        def X(t):
            return L + (t.timestamp() - t0) / (t1 - t0) * (w - L - R)

        def Y(v):
            return T + (hi - v) / (hi - lo) * (h - T - B)

        for k in range(5):
            v = lo + (hi - lo) * k / 4
            y = Y(v)
            c.create_line(L, y, w - R, y, fill=LINE)
            c.create_text(L - 10, y, text=model.tl(v).replace(",00", "").replace(" TL", ""), anchor="e",
                          fill=DIM, font=(FONT, 8))
        line = []
        for i, (t, v) in enumerate(pts):
            if i:
                line += [X(t), Y(pts[i - 1][1])]
            line += [X(t), Y(v)]
        poly = line + [X(pts[-1][0]), h - B, X(pts[0][0]), h - B]
        c.create_polygon(*poly, fill="#33261b", outline="")
        if target:
            y = Y(target)
            c.create_line(L, y, w - R, y, fill=GREEN, dash=(6, 4))
            c.create_text(L + 8, y - 9, text=f"hedef {model.tl(target)}", anchor="w", fill=GREEN, font=(FONT, 8))
        c.create_line(*line, fill=ORANGE, width=2.5)
        for t, v in series:
            c.create_oval(X(t) - 3.5, Y(v) - 3.5, X(t) + 3.5, Y(v) + 3.5, fill=ORANGE, outline=CARD, width=2)
        c.create_text(L, h - 10, text=pts[0][0].strftime("%d.%m.%Y"), anchor="w", fill=DIM, font=(FONT, 8))
        c.create_text(w - R, h - 10, text="şimdi", anchor="e", fill=DIM, font=(FONT, 8))

    # ------------------------------------------------------------ işlemler
    def save_products(self, message, after=None):
        text = model.dump_products(self.data)

        def done(_):
            self.refresh_products()
            self.set_status("Kaydedildi · en geç 15 dk içinde uygulanır", GREEN)
            if after:
                after()

        self.bg(lambda: self.gh.write("products.yaml", text, message), done, "Kaydediliyor…")

    def add_product(self):
        d = ProductDialog(self, None, {p["model_kodu"] for p in self.data["urunler"]})
        self.wait_window(d)
        if not d.result:
            return
        self.data["urunler"].append(d.result)
        self.selected_code = d.result["model_kodu"]
        scan = ask(self, APP_NAME, "Ürün eklendi. Bu ürün için yeni mağaza taraması hemen başlatılsın mı?",
                   (("Şimdi değil", False, False), ("Tara", True, True)))
        self.save_products(f"ürün eklendi: {d.result['ad']}",
                           after=(lambda: self.run_remote("discover")) if scan else None)

    def edit_product(self):
        p = self.current()
        if not p:
            return
        d = ProductDialog(self, p, {x["model_kodu"] for x in self.data["urunler"]})
        self.wait_window(d)
        if d.result:
            excl = p.get("haric_magazalar")
            p.clear()
            p.update(d.result)
            if excl:
                p["haric_magazalar"] = excl
            self.selected_code = p["model_kodu"]
            self.save_products(f"ürün düzenlendi: {p['ad']}")

    def delete_product(self):
        p = self.current()
        if not p:
            return
        if ask(self, APP_NAME, f"“{p['ad']}” takipten çıkarılsın mı?\nFiyat geçmişi silinmez.",
               (("Vazgeç", False, False), ("Takipten çıkar", True, True))):
            self.data["urunler"].remove(p)
            self.selected_code = None
            self.save_products(f"ürün silindi: {p['ad']}")

    def set_target(self):
        p = self.current()
        if not p:
            return
        d = TargetDialog(self, p)
        self.wait_window(d)
        if d.result:
            p["hedef_fiyat"] = d.result[1] if d.result[0] == "set" else None
            self.save_products(f"hedef fiyat: {p['ad']}")

    def selected_row(self) -> model.Row | None:
        sel = self.tv_rows.selection()
        return self._rows.get(sel[0]) if sel else None

    def open_row(self):
        r = self.selected_row()
        if r:
            webbrowser.open(r.url)

    def _row_menu(self, ev):
        iid = self.tv_rows.identify_row(ev.y)
        if iid:
            self.tv_rows.selection_set(iid)
            self.menu.tk_popup(ev.x_root, ev.y_root)

    def toggle_exclude(self):
        p, r = self.current(), self.selected_row()
        if not p or not r:
            ask(self, APP_NAME, "Önce tablodan bir mağaza seç.")
            return
        if model.is_excluded(p, r.url):
            model.toggle_exclusion(p, r.url, whole_store=False)
            self.save_products(f"hariç tutma kaldırıldı: {r.store}")
            return
        warn = ("\n\nDikkat: pazaryerinin tamamını hariç tutarsan oradaki bütün satıcılar da çıkar."
                if r.store in ("hepsiburada.com", "trendyol.com", "n11.com", "amazon.com.tr") else "")
        ans = ask(self, APP_NAME, f"{r.store} izlemeden çıkarılsın.{warn}",
                  (("Vazgeç", None, False), ("Yalnızca bu sayfa", "page", False), ("Tüm mağaza", "store", True)))
        if not ans:
            return
        model.toggle_exclusion(p, r.url, whole_store=(ans == "store"))
        self.save_products(f"mağaza hariç tutuldu: {r.store}")


def main():
    App().mainloop()


if __name__ == "__main__":
    main()
