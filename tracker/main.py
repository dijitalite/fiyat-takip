"""Fiyat takip — ana program (GitHub Actions'ta çalışır).

Kullanım:
    python -m tracker.main check      # her 15 dakikada bir
    python -m tracker.main discover   # yeni mağaza taramasını hemen çalıştır

Dosyalar:
    products.yaml     -> ayarlar ve ürünler (masaüstü panel yazar, bu program okur)
    data/state.json   -> mağazalar, güncel fiyatlar (bu program yazar, panel okur)
    data/history.csv  -> fiyat geçmişi; yalnızca fiyat/stok değişince ya da günde bir kez yazılır
"""
from __future__ import annotations

import html
import sys
import time
from datetime import datetime

import yaml

from . import telegram as tg
from .alerts import decide, market_median, needs_recheck
from .browser import fetch_pages
from .discover import find_candidate_urls
from .prices import clean_url, domain_of, match_product, read_page
from .store import append_history, listing_id, load_state, now_tr, save_state

DISCOVER_EVERY_H = 48
FAIL_NOTIFY_AFTER = 3
HISTORY_KEEPALIVE_H = 24


# ---------------------------------------------------------------- yardımcılar

def tl(x: float | None) -> str:
    if x is None:
        return "-"
    s = f"{x:,.2f}".replace(",", "X").replace(".", ",").replace("X", ".")
    return f"{s} TL"


def esc(s: str) -> str:
    return html.escape(str(s or ""))


def load_config(path="products.yaml"):
    with open(path, encoding="utf-8") as f:
        cfg = yaml.safe_load(f) or {}
    products = {}
    for p in cfg.get("urunler") or []:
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


def sync_products(st, products):
    """products.yaml ile durumu eşitler: başlangıç bağlantıları ekler, hariç tutmaları uygular."""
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
            continue
        if is_excluded(p, l["url"]):
            l["status"] = "excluded"
        elif l["status"] in ("excluded", "rejected", "pending"):
            l["status"] = "approved"


def product_listings(st, code, status="approved"):
    return [l for l in st["listings"].values() if l["product"] == code and l["status"] == status]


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
    return f'{tl(b["confirmed_price"])} — <a href="{esc(b["url"])}">{esc(b["store"])}</a>'


# ---------------------------------------------------------------- Telegram komutları

def process_updates(st, products) -> bool:
    """Komutları işler. /tara istendiyse True döner."""
    want_discover = False
    for u in tg.get_updates(st["tg_offset"]):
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
    lines.append(f"\nBu ay yapılan arama: {st['search_usage'].get('count', 0)}")
    tg.send("\n".join(lines), silent=True)


# ---------------------------------------------------------------- fiyat kontrolü

def log_history(l, p, offers, history, stamp):
    """Geçmişe yalnızca fiyat/stok değişince ya da 24 saatte bir yazar (dosya şişmesin)."""
    last = l.setdefault("hist_last", {})
    now = now_tr()
    for o in offers:
        key = o.seller or "-"
        prev = last.get(key)
        changed = (
            prev is None
            or abs(prev["fiyat"] - o.price) > 0.009
            or prev["stokta"] != o.in_stock
            or (now - datetime.fromisoformat(prev["zaman"])).total_seconds() > HISTORY_KEEPALIVE_H * 3600
        )
        if changed:
            history.append({"zaman": stamp, "urun": p["model_kodu"], "magaza": l["store"], "satici": o.seller,
                            "fiyat": f"{o.price:.2f}", "stokta": int(o.in_stock), "url": l["url"]})
            last[key] = {"fiyat": o.price, "stokta": o.in_stock, "zaman": stamp}


def evaluate(st, products, cfg, l, fetch, history, events):
    p = products.get(l["product"])
    if not p:
        return
    if not fetch.ok:
        l["fail_count"] = (l.get("fail_count") or 0) + 1
        l["last_error"] = fetch.error
        if l["fail_count"] == FAIL_NOTIFY_AFTER and l.get("source") == "elle":
            tg.send(f"⚠️ <b>{esc(p['ad'])}</b>\n{esc(l['store'])} sayfası art arda {FAIL_NOTIFY_AFTER} kez "
                    f"okunamadı ({esc(fetch.error)}).\n{esc(l['url'])}", silent=True)
        return
    reading = read_page(fetch.html, l["url"])
    if not reading.ok:
        l["fail_count"] = (l.get("fail_count") or 0) + 1
        l["last_error"] = reading.error
        return
    ok, why = match_product(fetch.html, reading, p["model_kodu"], p.get("barkod"), p.get("haric_kodlar"))
    l["match"] = why
    if not ok:
        l["mismatch"] = True
        return
    l["mismatch"] = False
    l["fail_count"] = 0
    l["last_error"] = ""
    stamp = now_tr().isoformat(timespec="minutes")
    l["last_seen"] = stamp
    l["title"] = reading.title[:150]
    l["offers"] = [{"satici": o.seller, "fiyat": o.price, "stokta": o.in_stock} for o in reading.offers]
    log_history(l, p, reading.offers, history, stamp)

    best = reading.best
    others = [x["confirmed_price"] for x in product_listings(st, l["product"])
              if x["id"] != l["id"] and x.get("in_stock") is not False and x.get("confirmed_price")]
    target = float(p["hedef_fiyat"]) if p.get("hedef_fiyat") else None
    med = market_median(others)
    ev = decide(l, best.price, best.seller, best.in_stock, cfg, target, med, min(others) if others else None)
    if ev:
        events.append((l, p, ev, med))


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
    if ev.suspicious and med:
        lines.append(f"⚠️ <b>Şüpheli:</b> diğer mağazaların ortancası {tl(med)}. "
                     "Satıcıyı, varyantı ve stok durumunu kontrol et.")
    lines.append("Tüm mağazalarda en düşük: " + best_line(st, l["product"]))
    lines.append(f'<a href="{esc(l["url"])}">Ürüne git</a>')
    tg.send("\n".join(lines))


def run_checks(st, products, cfg):
    listings = [l for l in st["listings"].values() if l["status"] == "approved" and l["product"] in products]
    history, events = [], []
    results = fetch_pages([l["url"] for l in listings])
    for l in listings:
        evaluate(st, products, cfg, l, results[l["url"]], history, events)

    # Onay bekleyen fiyatları 60 sn sonra yeniden oku (hızlı ama doğrulanmış uyarı)
    recheck = [l for l in listings if needs_recheck(l)]
    for _ in range(int(cfg.get("onay_okuma_sayisi", 2)) - 1):
        if not recheck:
            break
        time.sleep(60)
        results = fetch_pages([l["url"] for l in recheck])
        for l in recheck:
            evaluate(st, products, cfg, l, results[l["url"]], history, events)
        recheck = [l for l in recheck if needs_recheck(l)]

    append_history(history)
    for l, p, ev, med in events:
        send_event(st, l, p, ev, med)
    st["last_check"] = now_tr().isoformat(timespec="minutes")
    print(f"{len(listings)} ilan kontrol edildi, {len(events)} uyarı gönderildi.")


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
        results = fetch_pages(urls)
        added = []
        stamp = now.isoformat(timespec="minutes")
        for u in urls:
            f = results[u]
            if not f.ok:
                continue
            r = read_page(f.html, u)
            if not r.ok or not r.currency_ok:
                continue
            ok, why = match_product(f.html, r, p["model_kodu"], p.get("barkod"), p.get("haric_kodlar"))
            if not ok:
                continue
            best = r.best
            lid = listing_id(u)
            # Onay yok: doğrudan takibe girer. İlk okuma aday fiyat olarak yazılır;
            # bir sonraki kontrolde doğrulanır, en ucuzdan ucuzsa uyarı gelir.
            st["listings"][lid] = {
                "id": lid, "product": code, "url": u, "store": domain_of(u), "status": "approved",
                "source": "arama", "added": stamp, "title": r.title[:150], "match": why,
                "cand_price": best.price if best.in_stock else None,
                "cand_count": 1 if best.in_stock else 0,
                "in_stock": best.in_stock, "last_seen": stamp,
                "offers": [{"satici": o.seller, "fiyat": o.price, "stokta": o.in_stock} for o in r.offers],
            }
            added.append((u, best))
        if added:
            cheapest = min((b.price for _, b in added if b.in_stock), default=None)
            tg.send(f"🔎 <b>{esc(p['ad'])}</b>: {len(added)} yeni mağaza takibe alındı"
                    + (f" (en düşüğü {tl(cheapest)})" if cheapest else "")
                    + ". Daha ucuz olan varsa doğrulanınca ayrıca haber vereceğim.", silent=True)
        print(f"{code}: {len(urls)} aday, {len(added)} eşleşen yeni mağaza")


# ---------------------------------------------------------------- giriş

def main():
    cmd = sys.argv[1] if len(sys.argv) > 1 else "check"
    products, cfg = load_config()
    st = load_state()
    sync_products(st, products)
    try:
        want_discover = process_updates(st, products)
        if cmd == "check":
            run_checks(st, products, cfg)
            run_discovery(st, products, cfg, force=want_discover)
            today = now_tr().strftime("%Y-%m-%d")
            if now_tr().hour >= int(cfg.get("gunluk_ozet_saati", 9)) and st["last_summary"] != today:
                st["last_summary"] = today
                send_summary(st, products)
        elif cmd == "discover":
            run_discovery(st, products, cfg, force=True)
    finally:
        save_state(st)


if __name__ == "__main__":
    main()
