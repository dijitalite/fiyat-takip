"""Fiyat takip — ana program (GitHub Actions'ta çalışır).

Kullanım:
    python -m tracker.main check      # her 15 dakikada bir
    python -m tracker.main discover   # yeni mağaza taramasını hemen çalıştır

Dosyalar:
    products.yaml     -> genel ayarlar
    urunler.json      -> takip edilen ürünler (telefon uygulaması yazar)
    data/state.json   -> mağazalar, güncel fiyatlar (bu program yazar, panel okur)
    data/history.csv  -> fiyat geçmişi; yalnızca fiyat/stok değişince ya da günde bir kez yazılır
"""
from __future__ import annotations

import html
import re
import sys
import time
from datetime import datetime, timedelta

import yaml

from . import telegram as tg
from .alerts import decide, market_median, needs_recheck
from .browser import fetch_pages
from .discover import find_candidate_urls
from . import akakce
from .okuma import best_offer, make_pass, error_pass
from .prices import clean_url, domain_of, norm_code
from .guvenlik import HATALAR, korumali
from .store import append_history, listing_id, load_state, now_tr, save_state

DISCOVER_EVERY_H = 48
AKAKCE_FIND_EVERY_H = 48
FAIL_NOTIFY_AFTER = 3
HISTORY_KEEPALIVE_H = 24
HOME_STALE_MIN = 45
HOME_PATH = "data/ev_okumalar.json"
# Veri merkezinden gelen istekleri engelleyen siteler: bunları evdeki ajan okur.
DEFAULT_HOME_DOMAINS = ["hepsiburada.com", "trendyol.com", "amazon.com.tr", "n11.com"]


# ---------------------------------------------------------------- yardımcılar

def tl(x: float | None) -> str:
    if x is None:
        return "-"
    s = f"{x:,.2f}".replace(",", "X").replace(".", ",").replace("X", ".")
    return f"{s} TL"


def esc(s: str) -> str:
    return html.escape(str(s or ""))


def load_config(path="products.yaml", urun_yolu="urunler.json"):
    """Ayarlar products.yaml'dan, ürünler urunler.json'dan (telefon uygulaması bu dosyayı yazar)."""
    import json as _json
    import os as _os
    with open(path, encoding="utf-8") as f:
        cfg = yaml.safe_load(f) or {}
    urunler = cfg.get("urunler") or []
    if _os.path.exists(urun_yolu):
        # Dosya bozuksa (ör. yarım yazılmış) hata fırlatır; main() son geçerli listeyle devam eder
        with open(urun_yolu, encoding="utf-8") as f:
            urunler = (_json.load(f) or {}).get("urunler") or []
    products = {}
    for p in urunler:
        if not isinstance(p, dict):
            continue
        p["model_kodu"] = str(p.get("model_kodu") or "").strip()
        if p.get("hedef_fiyat") in ("", 0):
            p["hedef_fiyat"] = None
        if not p.get("model_kodu"):
            continue
        if p.get("barkod"):
            p["barkod"] = str(p["barkod"]).strip()
        products[p["model_kodu"]] = p
    return products, cfg.get("ayarlar") or {}


def is_excluded(p: dict, url: str) -> bool:
    for x in p.get("haric_magazalar") or []:
        x = str(x).strip().lower()
        if not x:
            continue
        if x.startswith("http"):
            if clean_url(x) == url:
                return True
        else:
            d = domain_of(url)
            x = x[4:] if x.startswith("www.") else x
            if d == x or d.endswith("." + x):
                return True
    return False


def sync_products(st, products, cfg=None):
    cfg = cfg or {}
    """urunler.json ile durumu eşitler: başlangıç bağlantıları ekler, hariç tutmaları uygular."""
    for code, p in products.items():
        for u in p.get("baglantilar") or []:
            url = clean_url(u)
            lid = listing_id(url)
            if lid not in st["listings"]:
                st["listings"][lid] = {
                    "id": lid, "product": code, "url": url, "store": domain_of(url),
                    "status": "approved", "source": "elle", "added": now_tr().isoformat(timespec="minutes"),
                }
    for l in st["listings"].values():
        p = products.get(l["product"])
        if not p:
            l["status"] = "pasif"  # ürün listeden çıkarıldı
            continue
        if is_excluded(p, l["url"]):
            l["status"] = "excluded"
        elif l.get("source") == "akakce" and not cfg.get("akakce_kaynak"):
            l["status"] = "pasif"  # akakçe kaynağı kapalı: fiyatlar mağazaların kendi sayfalarından
        elif l.get("source") != "akakce" and is_home(l, cfg) and not ev_enabled(cfg):
            l["status"] = "pasif"
        elif l["status"] in ("excluded", "rejected", "pending", "pasif"):
            l["status"] = "approved"


def product_listings(st, code, status="approved"):
    return [l for l in st["listings"].values() if l["product"] == code and l["status"] == status]


def fmt_age(ts):
    try:
        mins = int((now_tr() - datetime.fromisoformat(ts)).total_seconds() // 60)
    except (TypeError, ValueError):
        return "zamanı bilinmiyor"
    return f"{mins} dk önce" if mins < 120 else f"{mins // 60} sa önce"


def best_listing(st, code, exclude_id=None):
    best = None
    for l in product_listings(st, code):
        if l["id"] == exclude_id or l.get("in_stock") is False or l.get("confirmed_price") is None:
            continue
        if best is None or l["confirmed_price"] < best["confirmed_price"]:
            best = l
    return best


def best_line(st, code):
    b = best_listing(st, code)
    if not b:
        return "henüz geçerli fiyat yok"
    seller = (b.get("offers") or [{}])[0].get("satici") or ""
    name = b["store"] + (f" / {seller}" if seller else "")
    return f'{tl(b["confirmed_price"])} — <a href="{esc(b["url"])}">{esc(name)}</a>'


# ---------------------------------------------------------------- Telegram komutları

def process_updates(st, products) -> bool:
    """Komutları işler. /tara istendiyse True döner."""
    want_discover = False
    for u in tg.get_updates(st["tg_offset"]):
        with korumali("telegram komutu"):
            st["tg_offset"] = u["update_id"] + 1
            if not tg.is_owner(u) or "message" not in u:
                continue
            text = (u["message"].get("text") or "").strip().lower()
            if text.startswith("/durum"):
                send_summary(st, products, title="📊 Güncel durum")
            elif text.startswith("/tara"):
                tg.send("🔎 Yeni mağaza taraması bu çalıştırmada yapılacak.", silent=True)
                want_discover = True
            elif text.startswith(("/yardim", "/start", "/help")):
                tg.send(
                    "<b>Komutlar</b>\n/durum — her ürünün en düşük fiyatı\n"
                    "/tara — yeni mağaza taramasını hemen başlat\n\n"
                    "Ürün ekleme, hedef ve hariç tutma işlemleri masaüstü panelden yapılır.\n"
                    "Komutlar en geç 15 dakika içinde işlenir."
                )
    return want_discover


def send_summary(st, products, title="☀️ Günlük özet — sistem çalışıyor"):
    lines = [f"<b>{title}</b>"]
    for code, p in products.items():
        n = len(product_listings(st, code))
        lines.append(f"\n<b>{esc(p['ad'])}</b> ({n} mağaza)")
        lines.append("En düşük: " + best_line(st, code))
        if p.get("hedef_fiyat"):
            lines.append(f"Hedef: {tl(float(p['hedef_fiyat']))}")
    bad = [l for l in st["listings"].values()
           if l["status"] == "approved" and (l.get("fail_count") or 0) >= FAIL_NOTIFY_AFTER]
    if bad:
        lines.append(f"\n⚠️ Okunamayan sayfa: {len(bad)}")
    ts = st.get("ev_ajan_son")
    if ts:
        mins = int((now_tr() - datetime.fromisoformat(ts)).total_seconds() // 60)
        lines.append(f"\nEv cihazı: son veri {mins} dk önce")
    else:
        lines.append("\nEv cihazı: henüz bağlanmadı")
    lines.append(f"Bu ay yapılan arama: {st['search_usage'].get('count', 0)}")
    tg.send("\n".join(lines), silent=True)


# ---------------------------------------------------------------- fiyat kontrolü

def log_history(l, p, offers, history, stamp):
    """Geçmişe yalnızca fiyat/stok değişince ya da 24 saatte bir yazar (dosya şişmesin)."""
    last = l.setdefault("hist_last", {})
    now = now_tr()
    for o in offers:
        key = o["satici"] or "-"
        prev = last.get(key)
        changed = (
            prev is None
            or abs(prev["fiyat"] - o["fiyat"]) > 0.009
            or prev["stokta"] != o["stokta"]
            or (now - datetime.fromisoformat(prev["zaman"])).total_seconds() > HISTORY_KEEPALIVE_H * 3600
        )
        if changed:
            history.append({"zaman": stamp, "urun": p["model_kodu"], "magaza": l["store"], "satici": o["satici"],
                            "fiyat": f"{o['fiyat']:.2f}", "stokta": int(o["stokta"]), "url": l["url"]})
            last[key] = {"fiyat": o["fiyat"], "stokta": o["stokta"], "zaman": stamp}


def home_domains(cfg) -> list[str]:
    return [d.lower().removeprefix("www.") for d in (cfg.get("ev_alanlari") or DEFAULT_HOME_DOMAINS)]


def ev_enabled(cfg) -> bool:
    """Evdeki cihaz (telefon uygulaması) büyük mağazaları okuyor mu? Varsayılan: evet."""
    return cfg.get("ev_ajani", True) is not False


def is_home(l, cfg) -> bool:
    """Bu ilan telefondan mı okunur? Varsayılan: EVET, hepsi.
    GitHub'ın sunucuları yurt dışında; bazı mağazalar yurt dışı ziyaretçiye fiyatı KDV'siz gösteriyor
    (ör. 724alsak: sunucu 5.551,58 TL, Türkiye'den 6.661,89 TL = %20 KDV). Telefon, alıcının gördüğü
    fiyatı görür. (tum_sayfalar_telefondan: false yapılırsa eski davranışa döner.)"""
    if ev_enabled(cfg) and cfg.get("tum_sayfalar_telefondan", True):
        return True
    d = l["store"]
    return bool(l.get("ev")) or any(d == x or d.endswith("." + x) for x in home_domains(cfg))


def apply_pass(st, products, cfg, l, ps, history, events, notify_fail=True):
    """Bir okumayı (GitHub'dan ya da evdeki ajandan) ilana uygular, gerekirse uyarı üretir."""
    p = products.get(l["product"])
    if not p:
        return
    if not ps["ok"]:
        l["fail_count"] = (l.get("fail_count") or 0) + 1
        l["last_error"] = ps["error"]
        return
    if (not ps["match_ok"] and ps["match_why"] == "model kodu sayfada yok"
            and str(l.get("source", "")).startswith(("kaynak", "akakçe"))):
        # Bu sayfa, karşılaştırma sitesinin (akakçe vb.) tam bu ürüne ait sayfasından geldi; site
        # ürünü zaten eşleştirmiş. Mağaza başlığına model kodu yazmamış olabilir (ör. Amazon).
        # Aksesuar ve başka model denetimleri yine de geçerlidir (onlar farklı gerekçe üretir).
        ps["match_ok"], ps["match_why"] = True, "karşılaştırma sitesi eşleştirdi (başlıkta kod yok)"
    l["match"] = ps["match_why"]
    if ps["match_ok"] and ps.get("image"):
        l["image"] = ps["image"]
        st.setdefault("resimler", {}).setdefault(l["product"], ps["image"])
    if not ps["match_ok"]:
        l["mismatch"] = True
        return
    l["mismatch"] = False
    l["fail_count"] = 0
    l["last_error"] = ""
    stamp = now_tr().isoformat(timespec="minutes")
    l["last_seen"] = stamp
    l["title"] = ps["title"]
    l["offers"] = ps["offers"]
    if ps.get("satista_degil") or not ps["offers"]:
        # Ürün kaldırılmış / satışta değil: fiyatı geçersiz say, uyarı üretme
        l["in_stock"] = False
        l["confirmed_price"] = None
        l["cand_price"], l["cand_count"] = None, 0
        return
    log_history(l, p, ps["offers"], history, stamp)

    best = best_offer(ps["offers"])
    others = [x["confirmed_price"] for x in product_listings(st, l["product"])
              if x["id"] != l["id"] and x.get("in_stock") is not False and x.get("confirmed_price") and is_fresh(x)]
    target = float(p["hedef_fiyat"]) if p.get("hedef_fiyat") else None
    med = market_median(others)
    ev = decide(l, best["fiyat"], best["satici"], best["stokta"], cfg, target, med, min(others) if others else None)
    if ev:
        events.append((l, p, ev, med))


def fetch_pass(fetch, l, products) -> dict:
    if not fetch.ok:
        return error_pass(fetch.error)
    return make_pass(fetch.html, l["url"], products[l["product"]])


def is_fresh(x) -> bool:
    """Son okuması başarılı ve 8 saatten yeni ilan (eski/okunamayan fiyat karşılaştırmaya girmez)."""
    from panel.model import _age_hours, STALE_HOURS
    return not (x.get("fail_count") or 0) and _age_hours(x.get("last_seen")) <= STALE_HOURS


def store_cheapest(st, l, price) -> bool:
    """Bu fiyat, aynı üründe aynı mağazadaki (pazaryerindeki) en ucuz stoktaki fiyat mı?
    Her pazaryerinden yalnızca en ucuz satıcı için uyarı gönderilir."""
    for x in product_listings(st, l["product"]):
        if x["id"] == l["id"] or x["store"] != l["store"] or x.get("in_stock") is False or not is_fresh(x):
            continue
        cp = x.get("confirmed_price")
        if cp and cp < price - 0.01:
            return False
    return True


def alert_blocked(st, l, p, ev) -> str | None:
    """Telegram'a yalnızca şu durumlarda uyarı gider:
    - Ürünün hedef fiyatı varsa: fiyat hedefe ya da altına indiğinde (hedefin altında daha da düşerse yine).
    - Hedef fiyat yoksa: ürünün tüm mağazalardaki en düşük fiyatı düştüğünde.
    Döner: engellenme sebebi ya da None (gönder)."""
    price = ev.new
    if not price:
        return "fiyat yok"
    target = p.get("hedef_fiyat")
    if target:
        if price > target:
            return "hedef fiyatın üstünde"
    else:
        if ev.kind not in ("dusus", "yeni"):
            return f"{ev.kind} uyarısı kapalı"
        others = [x.get("confirmed_price") for x in product_listings(st, l["product"])
                  if x["id"] != l["id"] and x.get("confirmed_price") and x.get("in_stock") is not False
                  and not x.get("mismatch") and is_fresh(x)]
        if others and price >= min(others) - 0.01:
            return "ürünün en düşük fiyatı düşmedi"
    if not store_cheapest(st, l, price):
        return f"{l['store']} içinde daha ucuz satıcı var"
    return None


def send_event(st, l, p, ev, med):
    head = {
        "dusus": "🔻 <b>Fiyat düştü</b>",
        "hedef": "🎯 <b>Hedef fiyatın altında</b>",
        "stok": "📦 <b>Tekrar stokta, hedefin altında</b>",
        "yeni": "🆕 <b>Yeni mağazada daha ucuz</b>",
    }[ev.kind]
    lines = [head, f"<b>{esc(p['ad'])}</b>",
             f"Mağaza: {esc(l['store'])}" + (f" ({esc(ev.seller)})" if ev.seller else "")]
    if ev.old:
        pct = f"{(ev.old - ev.new) / ev.old * 100:.1f}".replace(".", ",")
        label = "Önceki en düşük" if ev.kind == "yeni" else "Önceki fiyat"
        lines.append(f"{label}: {tl(ev.old)} → <b>{tl(ev.new)}</b> (−%{pct})")
    else:
        lines.append(f"Fiyat: <b>{tl(ev.new)}</b>")
    if l.get("source") == "akakce":
        lines.append(f"Kaynak: akakçe satıcı listesi (mağaza verisi {fmt_age(l.get('kaynak_guncelleme'))})")
    if ev.suspicious and med:
        lines.append(f"⚠️ <b>Şüpheli:</b> diğer mağazaların ortancası {tl(med)}. "
                     "Satıcıyı, varyantı ve stok durumunu kontrol et.")
    lines.append("Tüm mağazalarda en düşük: " + best_line(st, l["product"]))
    lines.append(f'<a href="{esc(l["url"])}">Ürüne git</a>')
    return deliver(st, "\n".join(lines))


PENDING_MAX_H = 48


def deliver(st, text: str) -> bool:
    """Uyarıyı gönderir. Telegram'a ulaşılamazsa uyarı kuyruğa alınır ve sonraki turlarda yeniden
    denenir; böylece bir ağ kesintisi yüzünden fiyat uyarısı kaybolmaz."""
    if tg.send(text):
        return True
    if tg.enabled():
        st.setdefault("bekleyen_uyarilar", []).append({"ts": now_tr().isoformat(timespec="minutes"),
                                                        "metin": text})
        print("uyarı gönderilemedi, kuyruğa alındı (sonraki turda yeniden denenecek)")
    return False


def flush_pending(st) -> None:
    """Önceki turlarda gönderilemeyen uyarıları yeniden gönderir (48 saatten eskileri atılır)."""
    queue = st.get("bekleyen_uyarilar") or []
    if not queue:
        return
    keep = []
    for item in queue:
        with korumali("bekleyen uyarı"):
            age = (now_tr() - datetime.fromisoformat(item["ts"])).total_seconds() / 3600
            if age > PENDING_MAX_H:
                print(f"bekleyen uyarı çok eski, atıldı ({item['ts']})")
                continue
            if not tg.send(f"⏱ <i>Gecikmeli uyarı ({item['ts'][11:16]})</i>\n" + item["metin"]):
                keep.append(item)
    st["bekleyen_uyarilar"] = keep


def load_home() -> dict:
    import json
    import os
    if not os.path.exists(HOME_PATH):
        return {}
    try:
        with open(HOME_PATH, encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return {}


def raw_to_pass(raw: dict, l, products) -> dict:
    """Telefon uygulamasının tarayıcıdan aldığı ham veriyi (başlık, JSON-LD, satıcı listesi, metin)
    takip motorunun okuma biçimine çevirir; okuma ve eşleştirme kuralları burada, tek yerde kalır."""
    if raw and str(raw.get("hata", "")).startswith(("HTTP 404", "HTTP 410")):
        # Sayfa kaldırılmış: ürün bu mağazada artık satılmıyor (okuma hatası değil)
        return {"ok": True, "error": "", "title": raw.get("title") or "", "offers": [], "match_ok": True,
                "match_why": "ürün satışta değil (sayfa kaldırılmış)", "currency_ok": True, "satista_degil": True}
    if not raw or raw.get("hata"):
        return error_pass((raw or {}).get("hata") or "boş okuma")
    parts = [f"<title>{html.escape(raw.get('title') or '')}</title>"]
    for ld in raw.get("ld") or []:
        parts.append(f'<script type="application/ld+json">{ld}</script>')
    for n, pr in zip(raw.get("mn") or [], raw.get("mp") or []):
        parts.append(f'<div data-test-id="merchant-name">{html.escape(n)}</div>'
                     f'<div data-test-id="price-current-price">{html.escape(pr)}</div>')
    parts.append(f"<body>{html.escape(raw.get('text') or '')}</body>")
    ps = make_pass("".join(parts), l["url"], products[l["product"]])
    ps["image"] = image_of(raw)
    return ps


def image_of(raw: dict) -> str:
    """Sayfanın ürün fotoğrafı: og:image ya da yapısal verideki image."""
    img = (raw or {}).get("img") or ""
    if not img:
        from .prices import loose_json
        for block in (raw or {}).get("ld") or []:
            d = loose_json(block)
            for node in (d if isinstance(d, list) else [d]):
                if isinstance(node, dict) and "Product" in str(node.get("@type", "")):
                    im = node.get("image")
                    if isinstance(im, list):
                        im = im[0] if im else ""
                    if isinstance(im, dict):
                        im = im.get("url") or im.get("contentUrl") or ""
                    if isinstance(im, str) and im.startswith("http"):
                        img = im
                        break
            if img:
                break
    return img if img.startswith("http") else ""


# Telefonun her ürünü aradığı pazaryerleri: arama sayfası ve ürün sayfası adres kalıbı.
PAZARYERLERI = {
    "hepsiburada": ("https://www.hepsiburada.com/ara?q={q}", r"https://www\.hepsiburada\.com/[^\s\"'?#]*-pm?-[A-Za-z0-9]+"),
    "trendyol": ("https://www.trendyol.com/sr?q={q}", r"https://www\.trendyol\.com/[^\s\"'?#]*-p-\d+"),
    "amazon": ("https://www.amazon.com.tr/s?k={q}", r"https://www\.amazon\.com\.tr/(?:[^\s\"'?#/]+/)?dp/[A-Z0-9]{10}"),
    "n11": ("https://www.n11.com/arama?q={q}", r"https://www\.n11\.com/urun/[^\s\"'?#]+"),
    "pttavm": ("https://www.pttavm.com/arama?q={q}", r"https://www\.pttavm\.com/[^\s\"'?#]*-p-\d+"),
    "teknosa": ("https://www.teknosa.com/arama/?s={q}", r"https://www\.teknosa\.com/[^\s\"'?#]*-p-\d+"),
    "mediamarkt": ("https://www.mediamarkt.com.tr/tr/search.html?query={q}",
                   r"https://www\.mediamarkt\.com\.tr/tr/product/[^\s\"'?#]+\.html"),
    "vatan": ("https://www.vatanbilgisayar.com/arama/{q}/", r"https://www\.vatanbilgisayar\.com/[^\s\"'?#/]+\.html"),
    "idefix": ("https://www.idefix.com/arama?q={q}", r"https://www\.idefix\.com/[^\s\"'?#]*-p-\d+"),
    "beymen": ("https://www.beymen.com/tr/search?q={q}", r"https://www\.beymen\.com/tr/p_[^\s\"'?#]+"),
}
ARAMA_EVERY_H = 48
MAX_PER_STORE = 4


def search_tasks(st, products):
    """Süresi gelen ürünler için her pazaryerinde arama görevleri."""
    from urllib.parse import quote
    now = now_tr()
    done = st.setdefault("ev_arama", {})
    tasks = []
    for code in products:
        # Web araması kendi zamanlamasıyla: pazaryeri aramaları bitmiş olsa da yapılmadıysa sıraya girer
        q = query_of(code, products[code])
        for eng, url in (("web", "https://html.duckduckgo.com/html/?q=" + quote(f'"{q}" fiyat' if not code.startswith("~") else f"{q} fiyat")),
                         ("bing", "https://www.bing.com/search?q=" + quote((f'{q} {brand_of(products[code])} fiyat' if not code.startswith("~") else f"{q} fiyat").replace("  ", " "))
                          + "&setlang=tr&cc=TR&mkt=tr-TR")):
            wts = st.get("ev_arama_islenen", {}).get(f"{eng}|{code}")
            if not wts or (now - datetime.fromisoformat(wts)).total_seconds() >= ARAMA_EVERY_H * 3600:
                tasks.append({"id": f"{eng}|{code}", "url": url, "urun": code, "magaza": eng,
                              "aranan": search_tokens(code)})
        ts = done.get(code)
        if ts and (now - datetime.fromisoformat(ts)).total_seconds() < ARAMA_EVERY_H * 3600:
            continue
        for name, (tpl, _) in PAZARYERLERI.items():
            tasks.append({"id": f"ara|{code}|{name}", "url": tpl.format(q=quote(q)), "urun": code, "magaza": name,
                          "aranan": search_tokens(code)})
            if code.startswith("~"):
                continue        # kodsuz ürün: ad ile arama yukarıdaki aramanın kendisi
            flat = norm_code(code)
            if flat != code.upper().replace(" ", ""):
                tasks.append({"id": f"arak|{code}|{name}", "url": tpl.format(q=quote(flat)), "urun": code,
                              "magaza": name, "aranan": search_tokens(code)})
            # Ürün adıyla da ara: mağazalar kodu farklı yazabilir (T151.422.11.351.00) ya da hiç yazmayabilir.
            # Bulunan sayfalar okunurken sayfada model kodu aranır; kod yoksa ilan "eşleşmiyor" olur.
            ad = name_query(products[code])
            if ad:
                tasks.append({"id": f"aran|{code}|{name}", "url": tpl.format(q=quote(ad)), "urun": code,
                              "magaza": name, "aranan": name_tokens(ad)})
    return tasks


WEB_SKIP = ("duckduckgo.", "bing.com", "microsoft.com", "msn.com", "akakce.com", "cimri.com", "epey.com", "google.", "youtube.com", "facebook.com",
            "instagram.com", "twitter.com", "x.com", "pinterest.", "wikipedia.", "sahibinden.com",
            "letgo.com", "dolap.com", "gittigidiyor.com", "eksisozluk.com", "reddit.com")


def brand_of(p: dict) -> str:
    ad = str(p.get("ad") or "").split()
    return ad[0] if ad and norm_code(ad[0]) != norm_code(p["model_kodu"]) else ""


TR_WORDS = ("erkek", "kadın", "kadin", "kol saati", "fiyat", "fiyatı", "ürün", "urun", "satın", "indirim",
            "kargo", "taksit", "siyah", "beyaz", "çelik", "celik", "akıllı", "şarj", "kablosuz", "mağaza")


def looks_turkish_shop(url: str, text: str) -> bool:
    """Türkiye'ye satış yapan site mi? (.tr uzantısı ya da Türkçe başlık/adres). Yabancı mağazaların
    fiyatı dövizle ve KDV'siz olur; onlar alınmaz."""
    from urllib.parse import urlsplit, unquote
    host = urlsplit(url).netloc.lower()
    known = {d for _, (tpl, _) in PAZARYERLERI.items() for d in [urlsplit(tpl).netloc.replace("www.", "")]}
    if any(host.endswith(k) for k in known):
        return True
    if host.endswith(".tr") or re.search(r"/tr(?:-tr)?(?:/|$)|[?&](?:lang|language)=tr", url.lower()):
        return True
    hay = (text + " " + unquote(url)).lower()
    return any(w in hay for w in TR_WORDS) or bool(re.search(r"[çğışöü]", hay))


def real_result_url(href: str) -> str:
    """Arama motorunun yönlendirme bağlantısından asıl adresi çıkarır (DuckDuckGo uddg=, Bing /ck/a?u=a1...)."""
    import base64
    from urllib.parse import urlsplit, parse_qs, unquote
    sp = urlsplit(href or "")
    q = parse_qs(sp.query)
    if "uddg" in q:
        return unquote(q["uddg"][0])
    if sp.netloc.endswith("bing.com") and sp.path.startswith("/ck/") and q.get("u", [""])[0].startswith("a1"):
        b = q["u"][0][2:]
        try:
            return base64.urlsafe_b64decode(b + "=" * (-len(b) % 4)).decode("utf-8", "ignore")
        except Exception:
            return href
    return href


def links_from_web(raw: dict, p: dict, limit: int = 8, foreign_ok: bool = False) -> list[str]:
    """Web aramasından, adresinde ya da başlığında model kodu geçen mağaza sayfaları."""
    import re as _re
    from urllib.parse import urlsplit, parse_qs, unquote
    from .prices import code_regex
    rx = code_regex(p["model_kodu"])
    out = []
    for a in raw.get("links") or []:
        href, text = (a[0], a[1]) if isinstance(a, list) else (a.get("h", ""), a.get("t", ""))
        href = real_result_url(href)
        if not href.startswith("http") or any(d in href for d in WEB_SKIP):
            continue
        hay = (text + " " + unquote(href).replace("-", " ").replace("_", " ")).upper().replace("İ", "I")
        if not rx.search(hay) or is_accessory(text, p.get("ad", "")) or (not foreign_ok and not looks_turkish_shop(href, text)):
            continue
        url = clean_url(href)
        if urlsplit(url).path in ("", "/") or url in out:
            continue
        out.append(url)
        if len(out) >= limit:
            break
    return out


GENERIC_WORDS = {"erkek", "kadın", "kadin", "unisex", "kol", "saati", "saat", "siyah", "beyaz", "gri", "mavi",
                 "yeni", "orijinal", "ve", "ile", "için", "icin", "model", "mm"}


def name_query(p: dict) -> str:
    """Ürün adından arama sorgusu (model kodu ve genel sözcükler çıkarılmış)."""
    import re as _re
    ad = str(p.get("ad") or "").strip()
    if not ad or norm_code(ad) == norm_code(p["model_kodu"]) or len(name_tokens(ad)) < 2:
        return ""
    return ad


def name_tokens(ad: str) -> list[str]:
    import re as _re
    return sorted({w for w in (_re.sub(r"[^a-z0-9]", "", x) for x in ad.lower().split())
                   if len(w) >= 3 and w not in GENERIC_WORDS})


def query_of(code: str, p: dict) -> str:
    """Aramada kullanılacak metin: model kodu; kodsuz üründe ürünü tanımlayan sözcükler."""
    if code.startswith("~"):
        from .prices import codeless_words
        return " ".join(codeless_words(code)).lower()
    return code


def search_tokens(code: str) -> list[str]:
    """Telefonun bağlantı süzmesi için model kodunun ayırt edici parçaları (MLE.41910.LDV -> 41910, mle41910ldv)."""
    import re as _re
    if code.startswith("~"):
        from .prices import codeless_words
        return sorted({w.lower() for w in codeless_words(code) if len(w) >= 3} or {w.lower() for w in codeless_words(code)})
    parts = [p.lower() for p in _re.findall(r"[A-Za-z0-9]+", code)]
    toks = {"".join(parts)} | {p for p in parts if len(p) >= 5}
    return sorted(toks)


def is_accessory(text: str, own_name: str = "") -> bool:
    from .akakce import accessory_hit
    return accessory_hit(text, own_name) is not None


def links_from_search(raw: dict, store: str, code: str) -> list[str]:
    """Arama sonucundaki ürün bağlantılarından, model kodu geçenleri seçer."""
    import re as _re
    from .prices import code_regex
    pat = _re.compile(PAZARYERLERI[store][1])
    rx = code_regex(code)
    out = []
    for a in raw.get("links") or []:
        href, text = (a[0], a[1]) if isinstance(a, list) else (a.get("h", ""), a.get("t", ""))
        m = pat.match(href or "")
        if not m:
            continue
        url = clean_url(m.group(0))
        hay = (text + " " + url.replace("-", " ")).upper().replace("İ", "I").replace("ı", "I")
        if is_accessory(text + " " + url):
            continue
        if rx.search(hay) and url not in out:
            out.append(url)
        if len(out) >= MAX_PER_STORE:
            break
    return out


def other_variant(text: str, code: str) -> str | None:
    """Metinde aynı ailenin BAŞKA bir kodu geçiyor ve bizim kod geçmiyorsa onu döndürür.
    Aile: harfler aynı, rakam sayısı aynı (T1514221135100 için T1514221109100, T151.822.11.351.00 ...)."""
    import re as _re
    from .prices import code_regex
    up = text.upper().replace("İ", "I")
    if code_regex(code).search(up):
        return None
    flat = norm_code(code)
    shape = _re.sub(r"\d", "9", flat)
    if len(flat) < 6 or not _re.search(r"\d", flat):
        return None
    for tok in _re.findall(r"[A-Z0-9](?:[A-Z0-9.\-_/ ]*[A-Z0-9])?", up):
        f = norm_code(tok)
        for i in range(0, max(1, len(f) - len(flat) + 1)):
            part = f[i:i + len(flat)]
            if len(part) == len(flat) and _re.sub(r"\d", "9", part) == shape and part != flat \
                    and part[:2] == flat[:2]:
                return part
    return None


def links_by_name(raw: dict, store: str, p: dict, limit: int = 3) -> list[str]:
    """Ad ile yapılan aramanın sonuçlarından, adın ayırt edici sözcüklerinin çoğunu taşıyan ürün
    bağlantıları (en fazla 3). Doğru ürün olup olmadığı sayfa okunurken model koduyla denetlenir."""
    import re as _re
    pat = _re.compile(PAZARYERLERI[store][1])
    toks = name_tokens(name_query(p))
    if len(toks) < 2:
        return []
    out = []
    for a in raw.get("links") or []:
        href, text = (a[0], a[1]) if isinstance(a, list) else (a.get("h", ""), a.get("t", ""))
        m = pat.match(href or "")
        if not m:
            continue
        url = clean_url(m.group(0))
        hay = _re.sub(r"[^a-z0-9]", "", (text + " " + url).lower())
        if other_variant(text + " " + url, p["model_kodu"]):
            continue    # aynı serinin başka bir rengi/modeli (ör. T151.422.11.051.00), bizim kod değil
        hit = sum(1 for t in toks if t in hay)
        if hit >= max(2, round(len(toks) * 0.7)) and not is_accessory(text + " " + url, p.get("ad", "")) and url not in out:
            out.append(url)
        if len(out) >= limit:
            break
    return out


def seller_links(raw: dict, l: dict) -> list[tuple[str, str]]:
    """Ürün sayfasındaki 'diğer satıcı' bağlantıları: (adres, satıcı adı)."""
    import re as _re
    from urllib.parse import urlsplit, parse_qs
    base = l["url"].split("?")[0]
    out = []
    for a in raw.get("links") or []:
        href, text = (a[0], a[1]) if isinstance(a, list) else (a.get("h", ""), a.get("t", ""))
        if not href:
            continue
        u = urlsplit(href)
        q = parse_qs(u.query)
        same = href.split("?")[0].split("#")[0] == base
        if l["store"] == "n11.com" and same and q.get("magaza", [""])[0] and "#" not in href:
            out.append((f"{base}?magaza={q['magaza'][0]}", _re.sub(r"\s*\d+([.,]\d)?$", "", text).strip()))
        elif l["store"] == "amazon.com.tr" and "/gp/offer-listing/" in href:
            asin = href.split("/gp/offer-listing/")[1].split("/")[0].split("?")[0]
            out.append((f"https://www.amazon.com.tr/gp/offer-listing/{asin}?condition=NEW", "tüm satıcılar"))
    seen, uniq = set(), []
    for u, t in out:
        if u not in seen and u != l["url"]:
            seen.add(u)
            uniq.append((u, t))
    return uniq[:15]


def process_seller_links(st, products, readings: dict) -> int:
    """Pazaryeri ürün sayfalarındaki diğer satıcıları ayrı ilan olarak takibe alır."""
    added = 0
    for lid, r in readings.items():
        with korumali(f"diğer satıcı {lid}"):
            l = st["listings"].get(lid)
            if not l or l.get("status") != "approved" or l["product"] not in products:
                continue
            raw = (r.get("passes") or [{}])[0].get("raw") or {}
            for url, name in seller_links(raw, l):
                nid = listing_id(url)
                if nid in st["listings"] or is_excluded(products[l["product"]], url):
                    continue
                st["listings"][nid] = {"id": nid, "product": l["product"], "url": url, "store": l["store"],
                                       "status": "approved", "source": "diğer satıcı", "ev": True,
                                       "satici_adi": name, "added": now_tr().isoformat(timespec="minutes")}
                added += 1
    return added


KAYNAK_SITELERI = {
    # site: (telefonla arama adresi, ürün sayfası deseni)
    "cimri": ("https://html.duckduckgo.com/html/?q=site%3Acimri.com+{q}", r"cimri\.com/[^/]+/en-ucuz-[^?#]*,\d+$"),
}
KAYNAK_SAYFA_EVERY_H = 24


def source_tasks(st, products):
    """Telefon görevleri: karşılaştırma sitelerinde ürün sayfasını bul, sayfayı oku,
    'mağazaya git' yönlendirmelerini açıp mağazanın sayfasına var."""
    from urllib.parse import quote
    now = now_tr()
    tasks = []
    pages = st.setdefault("kaynak_sayfa", {})
    read = st.setdefault("kaynak_sayfa_okundu", {})
    for code, p in products.items():
        for site, (tpl, _) in KAYNAK_SITELERI.items():
            url = (p.get("kaynak_sayfalari") or {}).get(site) or pages.get(code, {}).get(site)
            if not url:
                if _hours_since((st.get("kaynak_islenen") or {}).get(f"kara|{code}|{site}")) < ARAMA_EVERY_H:
                    continue  # yakın zamanda arandı, bulunamadı
                tasks.append({"id": f"kara|{code}|{site}", "url": tpl.format(q=quote(code)), "urun": code,
                              "magaza": site, "aranan": search_tokens(code)})
                continue
            ts = read.get(f"{code}|{site}")
            if ts and (now - datetime.fromisoformat(ts)).total_seconds() < KAYNAK_SAYFA_EVERY_H * 3600:
                continue
            tasks.append({"id": f"kaysf|{code}|{site}", "url": url, "urun": code, "magaza": site})
    for code in products:
        cand = (st.get("gorsel_aday") or {}).get(code)
        if cand and not (st.get("resimler") or {}).get(code) and f"gorsel|{code}" not in (st.get("kaynak_islenen") or {}):
            tasks.append({"id": f"gorsel|{code}", "url": cand, "urun": code, "magaza": "fotoğraf"})
    for tid, t in (st.get("yon_gorevleri") or {}).items():
        if t["urun"] in products:
            tasks.append({"id": tid, "url": t["link"], "urun": t["urun"], "magaza": t["magaza"]})
    return tasks


def _ddg_targets(raw):
    from urllib.parse import urlsplit, parse_qs, unquote
    out = []
    for a in raw.get("links") or []:
        h = a[0] if isinstance(a, list) else a.get("h", "")
        q = parse_qs(urlsplit(h).query)
        out.append(unquote(q["uddg"][0]) if "uddg" in q else h)
    return out


# Hepsiburada'da ?magaza= telefonda satıcıyı değiştirmiyor (sayfa yine öne çıkan satıcıyı gösteriyor),
# bu yüzden orada parametre atılır ve aynı sayfa bir kez okunur.
# Trendyol'da da ?merchantId= telefonda sayfayı değiştirmiyor (aynı sayfa okunuyor): atılır.
SELLER_PARAMS = {"idefix.com": "vendorId", "n11.com": "magaza"}


def keep_seller(url: str) -> str:
    """Adresi temizler ama pazaryerinde hangi satıcının seçili olduğunu gösteren parametreyi korur
    (ör. Hepsiburada ?magaza=BakserLTD): o satıcının fiyatı ayrı ilan olarak okunur."""
    from urllib.parse import urlsplit, parse_qs, urlencode
    base = clean_url(url)
    key = SELLER_PARAMS.get(domain_of(url))
    val = parse_qs(urlsplit(url).query).get(key, [""])[0] if key else ""
    if not val or key + "=" in urlsplit(base).query:
        return base
    return base + ("&" if "?" in base else "?") + urlencode({key: val})


def process_sources(st, products, readings: dict) -> int:
    """Telefonun karşılaştırma sitesi okumalarını işler. Döner: takibe alınan yeni mağaza sayfası sayısı."""
    import re as _re
    from .kaynak import _is_aggregator
    from .prices import code_regex
    added = 0
    done = st.setdefault("kaynak_islenen", {})
    for rid, r in readings.items():
        with korumali(f"kaynak okuması {rid}"):
            if rid.startswith("gorsel|"):
                if r.get("ts", "") > done.get(rid, ""):
                    done[rid] = r["ts"]
                    img = image_of((r.get("passes") or [{}])[0].get("raw") or {})
                    if img:
                        st.setdefault("resimler", {})[rid.split("|", 1)[1]] = img
                continue
            if not rid.startswith(("kara|", "kaysf|", "yon|")) or r.get("ts", "") <= done.get(rid, ""):
                continue
            raw = (r.get("passes") or [{}])[0].get("raw") or {}
            if rid.startswith("yon|"):
                # Başarısız denemeler de yazılır: zaman aşımına düşen yönlendirme her turda yeniden denenmez
                st.setdefault("yon_deneme", {})[rid] = r["ts"]
            if raw.get("hata"):
                continue
            done[rid] = r["ts"]
            if rid.startswith("kara|"):
                _, code, site = rid.split("|", 2)
                rx = _re.compile(KAYNAK_SITELERI[site][1])
                hits = [u.split("?")[0] for u in _ddg_targets(raw) if rx.search(u.split("?")[0])
                        and code_regex(code).search(u.upper().replace("-", " "))]
                if hits:
                    st.setdefault("kaynak_sayfa", {}).setdefault(code, {})[site] = hits[0]
                    print(f"kaynak sayfası bulundu {code} {site}: {hits[0]}")
                continue
            if rid.startswith("kaysf|"):
                _, code, site = rid.split("|", 2)
                st.setdefault("kaynak_sayfa_okundu", {})[f"{code}|{site}"] = r["ts"]
                st.setdefault("kaynak_ham", {})[f"{code}|{site}"] = {"git": raw.get("git") or [],
                                                                    "text": (raw.get("text") or "")[:6000]}
                for g in raw.get("git") or []:
                    cand = [g.get("a", "")] + [v for k, v in (g.get("at") or {}).items()
                                               if k in ("href", "data-url", "data-href", "data-link")]
                    for c in cand:
                        if c.startswith("http") and not c.startswith(("https://www.cimri.com/#", "https://www.epey.com/#")):
                            tid = "yon|" + listing_id(c)
                            st.setdefault("yon_gorevleri", {}).setdefault(
                                tid, {"link": c, "urun": code, "magaza": site, "satici": g.get("kap", "")[:60]})
                            break
                continue
            # yon|: telefon yönlendirmeyi izledi; raw.url mağazanın sayfası
            t = (st.get("yon_gorevleri") or {}).pop(rid, None)
            final = raw.get("url") or ""
            if not t or not final.startswith("http") or _is_aggregator(final):
                continue
            url = keep_seller(final)
            code = t["urun"]
            if code not in products or is_excluded(products[code], url):
                continue
            lid = listing_id(url)
            st.setdefault("kaynak", {}).setdefault(code, {}).setdefault("cozulen", {})[t["link"]] = url
            if lid in st["listings"]:
                continue
            st["listings"][lid] = {"id": lid, "product": code, "url": url, "store": domain_of(url),
                                   "status": "approved", "source": "kaynak sitesi", "satici_adi": t.get("satici", ""),
                                   "added": now_tr().isoformat(timespec="minutes")}
            added += 1
            print(f"kaynaktan yeni mağaza sayfası: {t['magaza']} {t.get('satici','')} -> {url}")
    return added


def process_searches(st, products, readings: dict) -> int:
    """Telefonun arama sonuçlarından yeni ürün sayfalarını takibe alır."""
    added = 0
    finished = set()
    for rid, r in readings.items():
        with korumali(f"arama okuması {rid}"):
            if not rid.startswith(("ara|", "aran|", "arak|", "web|", "bing|")) or r.get("ts", "") <= st.setdefault("ev_arama_islenen", {}).get(rid, ""):
                continue
            st["ev_arama_islenen"][rid] = r["ts"]
            if rid.startswith(("web|", "bing|")):
                code, store = rid.split("|", 1)[1], "web"
            else:
                _, code, store = rid.split("|", 2)
            if code not in products or (store not in PAZARYERLERI and store != "web"):
                continue
            raw = (r.get("passes") or [{}])[0].get("raw") or {}
            if raw.get("hata") or "links" not in raw:
                continue  # bağlantı listesi yoksa (eski sürüm/hata) arama yapılmamış sayılır
            finished.add(code)
            if rid.startswith(("web|", "bing|")):
                found = links_from_web(raw, products[code])
                if not (st.get("gorsel_aday") or {}).get(code):
                    fa = links_from_web(raw, products[code], limit=1, foreign_ok=True)
                    if fa:
                        st.setdefault("gorsel_aday", {})[code] = fa[0]
            elif rid.startswith(("ara|", "arak|")):
                found = links_from_search(raw, store, code)
            else:
                found = links_by_name(raw, store, products[code])
            for url in found:
                if is_excluded(products[code], url):
                    continue
                lid = listing_id(url)
                if lid in st["listings"]:
                    continue
                st["listings"][lid] = {"id": lid, "product": code, "url": url, "store": domain_of(url),
                                       "status": "approved", "ev": True,
                                       "source": {"aran": "ad ile arama", "web": "web araması", "bing": "web araması"}.get(rid.split("|")[0], "pazaryeri arama"),
                                       "added": now_tr().isoformat(timespec="minutes")}
                added += 1
    for code in finished:
        st.setdefault("ev_arama", {})[code] = now_tr().isoformat(timespec="minutes")
    return added


# Telefonun ilk turlarında tüm pazaryerlerinin okunabilirliği denenir (arama sayfaları).
ERISIM_TESTI = {
    "test_trendyol": "https://www.trendyol.com/sr?q=MSM6M974",
    "test_amazon": "https://www.amazon.com.tr/s?k=MSM6M974",
    "test_n11": "https://www.n11.com/arama?q=MSM6M974",
    "test_pttavm": "https://www.pttavm.com/arama?q=MSM6M974",
    "test_teknosa": "https://www.teknosa.com/arama/?s=MSM6M974",
    "test_mediamarkt": "https://www.mediamarkt.com.tr/tr/search.html?query=MSM6M974",
    "test_vatan": "https://www.vatanbilgisayar.com/arama/MSM6M974/",
    "test_beymen": "https://www.beymen.com/tr/search?q=MSM6M974",
    "test_idefix": "https://www.idefix.com/arama?q=MSM6M974",
    "test_hepsiburada_arama": "https://www.hepsiburada.com/ara?q=MSM6M974",
}


def product_image(st, p, best) -> str:
    """Kartta gösterilecek ürün fotoğrafı: en ucuz ilanın, yoksa ürün için bulunan ilk fotoğraf."""
    code = p["model_kodu"]
    owners: dict[str, set] = {}
    for x in st["listings"].values():
        if x.get("image"):
            owners.setdefault(x["image"], set()).add(x["product"])
    good = lambda img: img and len(owners.get(img, {code})) <= 1    # birden çok ürüne çıkan görsel genel logodur
    mine = [x for x in st["listings"].values() if x["product"] == code and x.get("image") and not x.get("mismatch")]
    if best:
        l = next((x for x in mine if x["url"] == best.url and good(x["image"])), None)
        if l:
            return l["image"]
    mine.sort(key=lambda x: (x.get("confirmed_price") is None, x.get("confirmed_price") or 0))
    for x in mine:
        if good(x["image"]):
            return x["image"]
    img = (st.get("resimler") or {}).get(code, "")
    return img if good(img) else ""


def availability(st, p, best) -> tuple[str, str]:
    """Ürünün Türkiye'de satılıp satılmadığı:
      var           -> en az bir mağazada stokta, fiyatı okundu
      araniyor      -> aramalar henüz bitmedi
      stokta_yok    -> Türkiye'de satan mağaza bulundu ama hiçbirinde stok yok
      turkiyede_yok -> pazaryerleri, karşılaştırma siteleri ve web araması bitti; Türkiye'de satan yok"""
    if best:
        return "var", ""
    code = p["model_kodu"]
    done = st.get("ev_arama_islenen") or {}
    searched = code in (st.get("ev_arama") or {}) and f"web|{code}" in done and f"bing|{code}" in done
    if not searched:
        return "araniyor", "Mağazalar aranıyor"
    mine = [l for l in st["listings"].values() if l["product"] == code and l["status"] == "approved"]
    real = [l for l in mine if not l.get("mismatch") and (l.get("home_ts") or l.get("last_seen"))]
    if real and any((l.get("match") or "").startswith(("model kodu", "barkod", "ürün adı", "karşılaştırma", "ürün satışta"))
                    for l in real):
        return "stokta_yok", "Türkiye'de şu an stokta yok"
    pending = [l for l in mine if not l.get("mismatch") and not (l.get("home_ts") or l.get("last_seen"))]
    if pending:
        return "araniyor", "Bulunan sayfalar okunuyor"
    return "turkiyede_yok", "Türkiye'de satışı bulunmuyor"


def write_summary(st, products):
    """Telefon uygulamasının Fiyatlar ekranı için özet (data/ozet.json)."""
    import json
    import os
    from panel import model as pm
    from .store import DATA_DIR
    hist_path = os.path.join(DATA_DIR, "history.csv")
    csv_text = open(hist_path, encoding="utf-8").read() if os.path.exists(hist_path) else None
    out = []
    for p in products.values():
        rows = pm.comparison(st, p)
        best = next((r for r in rows if r.is_best), None)
        valid = [r for r in pm.comparison(st, p, tekil=False) if r.status == "izleniyor"]
        h = pm.price_history(csv_text, valid)
        seri = h["seri"]
        if seri:
            # Ürün eklendikten sonraki ilk 6 saatte mağazalar bulunurken en düşük fiyat hızla değişir;
            # bu "keşif" dönemi tek bir başlangıç fiyatı sayılır (eklendiğindeki fiyat).
            t0 = datetime.fromisoformat(seri[0][0])
            end = (t0 + timedelta(hours=6)).isoformat(timespec="minutes")[:16]
            ilk = [x for x in seri if x[0] <= end]
            seri = [(seri[0][0], ilk[-1][1])] + [x for x in seri if x[0] > end]
        gecmis = None
        if seri:
            now_p = best.price if best else seri[-1][1]
            low = min(seri, key=lambda x: x[1])
            day_ago = (now_tr() - timedelta(hours=24)).isoformat(timespec="minutes")[:16]
            dun = next((v for t, v in reversed(seri) if t <= day_ago), None)
            gecmis = {"ilk": seri[0][1], "ilk_ts": seri[0][0], "simdi": now_p,
                      "en_dusuk": low[1], "en_dusuk_ts": low[0], "en_yuksek": max(v for _, v in seri),
                      "dun": dun, "degisim_sayisi": len(seri) - 1,
                      "seri": [[t, v] for t, v in seri[-80:]]}

        def onceki(r):
            v = h["onceki"].get((r.url, r.seller))
            return {"fiyat": v[0], "ts": v[1][:16]} if v else None

        durum, uyari = availability(st, p, best)
        out.append({
            "kod": p["model_kodu"], "ad": p["ad"],
            "hedef": float(p["hedef_fiyat"]) if p.get("hedef_fiyat") else None,
            "en_dusuk": best.price if best else None,
            "en_dusuk_magaza": best.store if best else "",
            "resim": product_image(st, p, best),
            "durum": durum, "uyari": uyari,
            "gecmis": gecmis,
            "magazalar": [{"magaza": r.store, "satici": r.seller, "fiyat": r.price, "stokta": r.in_stock,
                           "son": r.last_seen, "url": r.url, "durum": r.status, "en_ucuz": r.is_best,
                           "onceki": onceki(r),
                           "fark": round(r.diff_pct, 1) if r.diff_pct is not None else None} for r in rows],
        })
    # ev_ts: işlenen son telefon gönderiminin zamanı; telefon, gönderdiği okumaların işlendiğini buradan anlar
    doc = {"guncelleme": now_tr().isoformat(timespec="minutes"), "ev_ts": st.get("ev_ajan_son"), "urunler": out}
    os.makedirs(DATA_DIR, exist_ok=True)
    with open(os.path.join(DATA_DIR, "ozet.json"), "w", encoding="utf-8") as f:
        json.dump(doc, f, ensure_ascii=False, indent=1)


HOME_REREAD_H = 6         # sınır dışında kalan ilanlar en fazla bu sıklıkta okunur
URUN_EN_UCUZ = 6          # her turda okunan: en ucuz bu kadar mağazanın en ucuz ilanı
URUN_YENI = 3             # her turda okunan: hiç okunmamış yeni sayfa
URUN_DONGU = 3            # her turda okunan: kalanlardan en uzun süredir okunmayanlar
YON_EVERY_H = 24          # karşılaştırma sitesi yönlendirmeleri günde bir


def _hours_since(ts: str | None) -> float:
    if not ts:
        return 1e9
    try:
        return (now_tr() - datetime.fromisoformat(ts)).total_seconds() / 3600
    except ValueError:
        return 1e9


def order_home_tasks(st, products, cfg) -> list[dict]:
    """Telefonun okuyacağı sayfalar, önem sırasıyla. Bir ürün için bir turda en fazla
    URUN_EN_UCUZ + URUN_YENI + URUN_DONGU (6+3+3 = 12) fiyat sayfası okunur:
    0) Fiyatı değişip doğrulama bekleyen sayfalar ("tekrar": telefon aynı turda yeniden okur)
    1) Fiyatı henüz olmayan (yeni) ürünlerin aramaları
    2) Her ürünün en ucuz 6 mağazası (mağaza başına en ucuz ilan)
    3) Hiç okunmamış yeni sayfalar (ürün başına 3)
    4) Kalanlar sırayla (ürün başına 3; en uzun süredir okunmayan önce, en sık 6 saatte bir)
    5) Kalan aramalar, karşılaştırma sitesi yönlendirmeleri (günde bir)"""
    listings = [l for l in st["listings"].values()
                if l["status"] == "approved" and l["product"] in products and is_home(l, cfg)
                and l.get("source") != "akakce"]
    priced = {l["product"] for l in listings if l.get("confirmed_price") and not l.get("mismatch")}

    def task(l, **extra):
        return {"id": l["id"], "url": l["url"], "urun": l["product"], "magaza": l["store"], **extra}

    recheck, cheap, fresh, rotate = [], [], [], []
    by_product: dict = {}
    for l in listings:
        by_product.setdefault(l["product"], []).append(l)
    for code, ls in by_product.items():
        picked = set()
        # 0) doğrulama bekleyen düşüşler
        bekleyen = sorted((l for l in ls if needs_recheck(l) and not l.get("mismatch")),
                          key=lambda x: x.get("cand_price") or 1e18)
        for l in bekleyen[:URUN_EN_UCUZ]:
            recheck.append(task(l, tekrar=True)); picked.add(l["id"])
        # 2) en ucuz mağazalar: her mağazanın en ucuz geçerli ilanı, fiyata göre
        best: dict = {}
        for l in ls:
            if l.get("mismatch") or l.get("in_stock") is False or not l.get("confirmed_price"):
                continue
            b = best.get(l["store"])
            if b is None or l["confirmed_price"] < b["confirmed_price"]:
                best[l["store"]] = l
        for l in sorted(best.values(), key=lambda x: x["confirmed_price"])[:URUN_EN_UCUZ]:
            if l["id"] not in picked:
                cheap.append(task(l)); picked.add(l["id"])
        # 3) hiç okunmamış sayfalar (eklenme sırasıyla)
        new = [l for l in ls if l["id"] not in picked and not l.get("offers") and not l.get("home_ts")]
        new.sort(key=lambda x: x.get("added") or "")
        for l in new[:URUN_YENI]:
            fresh.append(task(l)); picked.add(l["id"])
        # 4) kalanlar sırayla; eşleşmeyenler günde bir
        rest = [l for l in ls if l["id"] not in picked and (l.get("offers") or l.get("home_ts"))
                and _hours_since(l.get("home_ts")) >= (24 if l.get("mismatch") else HOME_REREAD_H)]
        rest.sort(key=lambda x: x.get("home_ts") or "")
        rotate += [task(l) for l in rest[:URUN_DONGU]]

    searches = (search_tasks(st, products) + source_tasks(st, products)) if ev_enabled(cfg) else []
    done = st.get("kaynak_islenen") or {}
    tried = st.get("yon_deneme") or {}
    new_prod = [t for t in searches if t["urun"] not in priced and not t["id"].startswith("yon|")]
    yon = [t for t in searches if t["id"].startswith("yon|")
           and min(_hours_since(done.get(t["id"])), _hours_since(tried.get(t["id"]))) >= YON_EVERY_H]
    other = [t for t in searches if t["urun"] in priced and not t["id"].startswith("yon|")]
    tasks = recheck + new_prod + cheap + fresh + rotate + other + yon
    if not st.get("erisim_testi_bitti"):
        tasks += [{"id": k, "url": u, "urun": "", "magaza": k.removeprefix("test_")} for k, u in ERISIM_TESTI.items()]
    return tasks


def write_home_tasks(st, products, cfg):
    """Telefon uygulamasının okuyacağı sayfaların listesi (data/ev_gorevler.json), önem sırasıyla."""
    import json
    import os
    from .store import DATA_DIR
    tasks = order_home_tasks(st, products, cfg)
    os.makedirs(DATA_DIR, exist_ok=True)
    path = os.path.join(DATA_DIR, "ev_gorevler.json")
    new = json.dumps({"gorevler": tasks}, ensure_ascii=False, indent=1)
    old = open(path, encoding="utf-8").read() if os.path.exists(path) else ""
    if new != old:
        with open(path, "w", encoding="utf-8") as f:
            f.write(new)


def check_home_agent(st, home: dict, has_home_listings: bool):
    """Evdeki ajan veri göndermeyi keserse bir kez haber verir, geri gelince yine haber verir."""
    ts = (home.get("ajan") or {}).get("ts")
    st["ev_ajan_son"] = ts
    if not has_home_listings:
        return
    age = (now_tr() - datetime.fromisoformat(ts)).total_seconds() / 60 if ts else None
    stale = age is None or age > HOME_STALE_MIN
    if stale and not st.get("ev_uyarildi"):
        st["ev_uyarildi"] = True
        when = f"{int(age)} dakikadır" if age is not None else "hiç"
        print(f"Telefon uygulaması {when} veri göndermiyor (Telegram bildirimi kapalı).")
    elif not stale and st.get("ev_uyarildi"):
        st["ev_uyarildi"] = False
        print("Telefon yeniden veri gönderiyor.")


def akakce_listing_id(code, magaza, satici):
    return "ak" + listing_id(f"{code}|{magaza}|{satici}")[:10]


def run_akakce(st, products, cfg, history, events):
    """Her ürünün akakçe sayfasını okur; her mağaza+satıcı ayrı bir ilan olarak izlenir."""
    import requests as _rq
    sess = _rq.Session()
    pages_cache = st.setdefault("akakce_sayfalar", {})
    now = now_tr()
    read = 0
    for code, p in products.items():
        with korumali(f"akakçe {code}"):
            pages = p.get("akakce")
            if isinstance(pages, str):
                pages = [pages]
            if not pages:
                c = pages_cache.get(code) or {}
                fresh = c.get("pages") and c.get("ts") and \
                    (now - datetime.fromisoformat(c["ts"])).total_seconds() < AKAKCE_FIND_EVERY_H * 3600
                if not fresh:
                    try:
                        c = {"ts": now.isoformat(timespec="minutes"),
                             "pages": akakce.find_pages(code, sess, name=str(p.get("ad") or ""))}
                    except Exception as e:
                        print(f"akakçe arama hatası {code}: {e}")
                        c = {"ts": now.isoformat(timespec="minutes"), "pages": c.get("pages") or []}
                    pages_cache[code] = c
                pages = c.get("pages") or []
            seen = set()
            for url in pages:
                with korumali(f"akakçe sayfası {url}"):
                    try:
                        status, page = akakce.fetch(url, sess)
                    except Exception as e:
                        print(f"akakçe okunamadı {url}: {e}")
                        continue
                    if status != 200:
                        print(f"akakçe HTTP {status}: {url}")
                        continue
                    parsed = akakce.parse_product(page)
                    offers = akakce.usable_offers(parsed["offers"], code, p.get("haric_kodlar"),
                                                  require_code=not akakce.page_is_exact(url, code))
                    print(f"akakçe {code}: {len(parsed['offers'])} ilan, {len(offers)} uygun ({url[-60:]})")
                    read += 1
                    for o in offers:
                        with korumali(f"akakçe ilanı {code}"):
                            lid = akakce_listing_id(code, o["magaza"], o["satici"])
                            if lid in seen:  # aynı satıcının ikinci ilanı: ucuz olanı kalsın
                                continue
                            same = [x for x in offers if x["magaza"] == o["magaza"] and x["satici"] == o["satici"]]
                            o = min(same, key=lambda x: (not x["stokta"], x["fiyat"]))
                            seen.add(lid)
                            l = st["listings"].get(lid)
                            if not l:
                                l = st["listings"][lid] = {
                                    "id": lid, "product": code, "store": o["magaza"], "status": "approved",
                                    "source": "akakce", "added": now.isoformat(timespec="minutes"),
                                }
                            l["url"] = o["link"]
                            l["akakce_sayfa"] = url
                            l["kaynak_guncelleme"] = o["guncelleme"]
                            if is_excluded(p, o["link"]) or l["status"] == "excluded":
                                continue
                            ps = {"ok": True, "error": "", "title": o["baslik"][:150],
                                  "offers": [{"satici": o["satici"], "fiyat": o["fiyat"], "stokta": o["stokta"]}],
                                  "match_ok": True, "match_why": "akakçe ilanı, başlıkta tam model kodu", "currency_ok": True}
                            apply_pass(st, products, cfg, l, ps, history, events, notify_fail=False)
            # Bu okumada görünmeyen akakçe ilanları artık satışta sayılmaz
            for l in st["listings"].values():
                if l.get("source") == "akakce" and l["product"] == code and l["id"] not in seen and pages:
                    l["in_stock"] = False
                    l["cand_price"], l["cand_count"] = None, 0
                    if l.get("offers"):
                        l["offers"] = [dict(o, stokta=False) for o in l["offers"]]
    return read


def run_checks(st, products, cfg):
    listings = [l for l in st["listings"].values()
                if l["status"] == "approved" and l["product"] in products and l.get("source") != "akakce"]
    web = [l for l in listings if not is_home(l, cfg)]
    homes = [l for l in listings if is_home(l, cfg)]
    history, events = [], []

    # Her aşama ayrı korunur: birinde çıkan hata diğerlerini ve uyarıları durdurmaz.
    # 0) Akakçe: Hepsiburada, Trendyol, PttAVM ve diğer mağazaların satıcı fiyatları
    ak = 0
    if cfg.get("akakce_kaynak"):
        with korumali("akakçe aşaması"):
            ak = run_akakce(st, products, cfg, history, events)

    # 1) Evdeki ajanın (telefonun) gönderdiği okumalar
    home = load_home()
    readings = home.get("okumalar") or {}
    if not isinstance(readings, dict):
        readings = {}
    if any(str(k).startswith("test_") for k in readings):
        st["erisim_testi_bitti"] = True
    with korumali("pazaryeri aramaları"):
        found = process_searches(st, products, readings)
        if found:
            print(f"Pazaryeri aramalarından {found} yeni ürün sayfası takibe alındı.")
    with korumali("karşılaştırma sitesi okumaları"):
        src = process_sources(st, products, readings)
        if src:
            print(f"Karşılaştırma sitelerinden {src} yeni mağaza sayfası takibe alındı.")
    with korumali("diğer satıcılar"):
        sellers = process_seller_links(st, products, readings)
        if sellers:
            print(f"Ürün sayfalarından {sellers} diğer satıcı takibe alındı.")
    homes = [l for l in st["listings"].values()
             if l["status"] == "approved" and l["product"] in products and is_home(l, cfg)
             and l.get("source") != "akakce"]
    used = 0
    for l in homes:
        with korumali(f"ev okuması {l.get('id')}"):
            r = readings.get(l["id"])
            if not r or r.get("ts", "") <= l.get("home_ts", ""):
                continue
            for ps in r.get("passes") or []:
                if "raw" in ps:
                    ps = raw_to_pass(ps["raw"], l, products)
                apply_pass(st, products, cfg, l, ps, history, events, notify_fail=False)
            l["home_ts"] = r["ts"]
            used += 1
    with korumali("telefon bağlantı denetimi"):
        check_home_agent(st, home, bool(homes))

    # 2) GitHub'dan doğrudan okunabilen mağazalar (fetch_pages hiçbir zaman hata fırlatmaz)
    results = fetch_pages([l["url"] for l in web])
    for l in web:
        with korumali(f"mağaza okuması {l.get('url')}"):
            f = results[l["url"]]
            if not f.ok and "403" in (f.error or ""):
                l["ev"] = True  # site bizi engelliyor: bundan sonra evdeki ajan okusun
                l["last_error"] = "veri merkezi engeli, ev cihazına devredildi"
                continue
            apply_pass(st, products, cfg, l, fetch_pass(f, l, products), history, events)

    # Onay bekleyen fiyatları 60 sn sonra yeniden oku (hızlı ama doğrulanmış uyarı)
    with korumali("doğrulama okuması"):
        recheck = [l for l in web if needs_recheck(l) and not l.get("ev")]
        for _ in range(int(cfg.get("onay_okuma_sayisi", 2)) - 1):
            if not recheck:
                break
            time.sleep(60)
            results = fetch_pages([l["url"] for l in recheck])
            for l in recheck:
                with korumali(f"yeniden okuma {l.get('url')}"):
                    apply_pass(st, products, cfg, l, fetch_pass(results[l["url"]], l, products), history, events)
            recheck = [l for l in recheck if needs_recheck(l)]

    with korumali("fiyat geçmişi"):
        append_history(history)

    # 3) Uyarılar: her biri ayrı gönderilir; gönderilemeyen kuyruğa alınır, sonraki turda yeniden denenir
    sent = 0
    for l, p, ev, med in events:
        with korumali(f"uyarı {l.get('store')}"):
            why = alert_blocked(st, l, p, ev)
            if why:
                print(f"uyarı gönderilmedi ({why}): {l['store']} {ev.kind} {ev.new}")
                continue
            if send_event(st, l, p, ev, med):
                sent += 1
    with korumali("telefon görev listesi"):
        write_home_tasks(st, products, cfg)
    with korumali("özet dosyası"):
        write_summary(st, products)
    st["last_check"] = now_tr().isoformat(timespec="minutes")
    print(f"{ak} akakçe sayfası, {len(web)} mağaza sayfası, {used} ev okuması işlendi; "
          f"{len(events)} olay, {sent} uyarı gönderildi.")


# ---------------------------------------------------------------- keşif

def run_discovery(st, products, cfg, force=False):
    from . import discover
    if not discover.BRAVE_KEY:
        return
    month = now_tr().strftime("%Y-%m")
    if st["search_usage"].get("month") != month:
        st["search_usage"] = {"month": month, "count": 0}
    cap = int(cfg.get("aylik_arama_siniri", 800))
    now = now_tr()
    for code, p in products.items():
        with korumali(f"keşif {code}"):
            last = st["last_discover"].get(code)
            if not force and last and (now - datetime.fromisoformat(last)).total_seconds() < DISCOVER_EVERY_H * 3600:
                continue
            known = {l["url"] for l in st["listings"].values()}
            urls, used = find_candidate_urls(p, known, st["search_usage"], cap)
            urls = [u for u in urls if not is_excluded(p, u)]
            st["search_usage"]["count"] += used
            st["last_discover"][code] = now.isoformat(timespec="minutes")
            if not urls:
                continue
            stamp = now.isoformat(timespec="minutes")
            added = []
            hd = home_domains(cfg)
            home_urls = [u for u in urls if any(domain_of(u) == x or domain_of(u).endswith("." + x) for x in hd)]
            for u in (home_urls if ev_enabled(cfg) else []):
                # Bu siteleri GitHub okuyamaz; ev cihazı okuyup eşleşmeyi doğrulayacak.
                lid = listing_id(u)
                st["listings"][lid] = {"id": lid, "product": code, "url": u, "store": domain_of(u),
                                       "status": "approved", "source": "arama", "added": stamp, "ev": True}
            urls = [u for u in urls if u not in home_urls]
            results = fetch_pages(urls)
            for u in urls:
                with korumali(f"keşif sayfası {u}"):
                    f = results[u]
                    if not f.ok:
                        continue
                    ps = make_pass(f.html, u, p)
                    if not ps["ok"] or not ps["currency_ok"] or not ps["match_ok"]:
                        continue
                    best = best_offer(ps["offers"])
                    lid = listing_id(u)
                    # Onay yok: doğrudan takibe girer. İlk okuma aday fiyat olarak yazılır;
                    # bir sonraki kontrolde doğrulanır, en ucuzdan ucuzsa uyarı gelir.
                    st["listings"][lid] = {
                        "id": lid, "product": code, "url": u, "store": domain_of(u), "status": "approved",
                        "source": "arama", "added": stamp, "title": ps["title"], "match": ps["match_why"],
                        "cand_price": best["fiyat"] if best["stokta"] else None,
                        "cand_count": 1 if best["stokta"] else 0,
                        "in_stock": best["stokta"], "last_seen": stamp, "offers": ps["offers"],
                    }
                    added.append((u, best))
            print(f"{code}: {len(urls)} aday, {len(added)} eşleşen yeni mağaza, {len(home_urls)} ev cihazına")


# ---------------------------------------------------------------- kaynak keşfi (akakçe vb.)

KAYNAK_EVERY_H = 24


def run_kaynak(st, products, cfg, force=False):
    """Karşılaştırma sitelerinin listelediği mağazaları bulur, mağazanın kendi ürün sayfasını
    takibe ekler. Fiyat buradan alınmaz; mağaza sayfası okunarak doğrulanır."""
    import requests as _rq
    from . import kaynak
    sess = _rq.Session()
    now = now_tr()
    info = st.setdefault("kaynak", {})
    pages_cache = st.setdefault("akakce_sayfalar", {})
    for code, p in products.items():
        with korumali(f"kaynak {code}"):
            k = info.get(code) or {}
            if not force and k.get("ts") and (now - datetime.fromisoformat(k["ts"])).total_seconds() < KAYNAK_EVERY_H * 3600:
                continue
            pages = p.get("akakce")
            if isinstance(pages, str):
                pages = [pages]
            if not pages:
                c = pages_cache.get(code) or {}
                if not c.get("pages"):
                    try:
                        c = {"ts": now.isoformat(timespec="minutes"),
                             "pages": akakce.find_pages(code, sess, name=str(p.get("ad") or ""))}
                    except Exception as e:
                        print(f"akakçe arama hatası {code}: {e}")
                        c = {}
                    pages_cache[code] = c
                pages = c.get("pages") or []
            try:
                offers = kaynak.akakce_offers(code, p, sess, pages)
            except Exception as e:
                print(f"kaynak okunamadı {code}: {e}")
                continue
            known = {l["url"] for l in st["listings"].values()}
            resolved_cache = k.get("cozulen") or {}
            added, rows = 0, []
            for o in offers:
                with korumali(f"kaynak ilanı {code}"):
                    url = resolved_cache.get(o["link"])
                    if url is None or url == "":
                        try:
                            url = kaynak.store_url(o["link"], sess) or ""
                        except Exception as e:
                            print(f"  yönlendirme hatası: {e}")
                            url = ""
                        resolved_cache[o["link"]] = url
                        time.sleep(1)
                    rows.append({**o, "url": url})
                    print(f"  {o['magaza']:<18} {o['satici'][:20]:<20} {o['fiyat']:>10.2f}  {url[:90]}")
                    if not url:
                        # Sunucudan çözülemedi: telefon bağlantıyı açıp mağazanın sayfasına varsın
                        tid = "yon|" + listing_id(o["link"])
                        st.setdefault("yon_gorevleri", {})[tid] = {"link": o["link"], "urun": code,
                                                                   "magaza": o["magaza"], "satici": o["satici"]}
                        continue
                    if is_excluded(p, url):
                        continue
                    lid = listing_id(url)
                    if lid in st["listings"] or url in known:
                        continue
                    st["listings"][lid] = {"id": lid, "product": code, "url": url, "store": domain_of(url),
                                           "status": "approved", "source": f"{o['kaynak']} kaynağı",
                                           "satici_adi": o["satici"], "added": now.isoformat(timespec="minutes")}
                    known.add(url)
                    added += 1
            info[code] = {"ts": now.isoformat(timespec="minutes"), "ilanlar": rows, "cozulen": resolved_cache}
            print(f"kaynak {code}: {len(offers)} ilan, {added} yeni mağaza sayfası takibe alındı")


# ---------------------------------------------------------------- giriş

def load_products_safely(st):
    """Ürünleri ve ayarları okur. urunler.json okunamazsa son geçerli liste kullanılır;
    böylece bozuk bir dosya bütün ürünleri takipten düşürmez."""
    import copy
    try:
        products, cfg = load_config()
        st["son_gecerli_urunler"] = {"urunler": copy.deepcopy(products), "ayarlar": cfg}
        return products, cfg
    except Exception as e:
        HATALAR.append(f"ürün listesi okunamadı: {type(e).__name__}: {str(e)[:150]}")
        print(f"[hata] ürün listesi okunamadı, son geçerli liste kullanılıyor: {e}")
        yedek = st.get("son_gecerli_urunler") or {}
        return yedek.get("urunler") or {}, yedek.get("ayarlar") or {}


def record_health(st, cmd: str, started) -> None:
    """Turun sağlık kaydı (state.json → saglik). Telegram'a mesaj gitmez; sorun incelemesi içindir."""
    now = now_tr()
    h = st.setdefault("saglik", {})
    h["son_tur"] = now.isoformat(timespec="seconds")
    h["son_komut"] = cmd
    h["sure_sn"] = round((now - started).total_seconds())
    h["son_tur_hatalari"] = HATALAR[-20:]
    if not HATALAR:
        h["son_hatasiz_tur"] = h["son_tur"]
    if HATALAR:
        h["son_hatalar"] = ([{"ts": h["son_tur"], "hata": x} for x in HATALAR] + (h.get("son_hatalar") or []))[:50]


def main():
    """Her aşama birbirinden yalıtılmıştır. Bir mağaza, ürün ya da aşama hata verirse yazılır ve
    tur devam eder; durum her koşulda kaydedilir. Program yalnızca durum dosyası hiç
    kaydedilemezse başarısız biter."""
    cmd = sys.argv[1] if len(sys.argv) > 1 else "check"
    started = now_tr()
    st = load_state()
    products, cfg = load_products_safely(st)
    try:
        with korumali("ürün eşitleme"):
            sync_products(st, products, cfg)
        with korumali("bekleyen uyarılar"):
            flush_pending(st)
        want_discover = False
        with korumali("telegram komutları"):
            want_discover = process_updates(st, products)
        if cmd == "check":
            with korumali("kaynak keşfi"):
                run_kaynak(st, products, cfg)
            with korumali("fiyat kontrolü"):
                run_checks(st, products, cfg)
            with korumali("mağaza keşfi"):
                run_discovery(st, products, cfg, force=want_discover)
        elif cmd == "discover":
            with korumali("kaynak keşfi"):
                run_kaynak(st, products, cfg, force=True)
            with korumali("mağaza keşfi"):
                run_discovery(st, products, cfg, force=True)
        elif cmd == "kaynak":
            with korumali("kaynak keşfi"):
                run_kaynak(st, products, cfg, force=True)
            with korumali("telefon görev listesi"):
                write_home_tasks(st, products, cfg)
    finally:
        with korumali("sağlık kaydı"):
            record_health(st, cmd, started)
        save_state(st)
    if HATALAR:
        print(f"Tur tamamlandı; {len(HATALAR)} yerel hata yakalandı ve atlandı:")
        for x in HATALAR:
            print("  - " + x)
    else:
        print("Tur hatasız tamamlandı.")


if __name__ == "__main__":
    main()
