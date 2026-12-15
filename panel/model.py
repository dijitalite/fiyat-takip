"""Panelin veri katmanı: products.yaml düzenleme, karşılaştırma tablosu, fiyat geçmişi.
Arayüzden bağımsızdır, test edilebilir."""
from __future__ import annotations

import csv
import io
import json
from dataclasses import dataclass
from datetime import datetime

import yaml

from tracker.prices import clean_url, domain_of

HEADER = """# Fiyat Takip — ürünler ve ayarlar
# Bu dosya masaüstü panelden düzenlenir. Elle düzenlemek istersen:
#   model_kodu: TAM model kodu (varyant eki dahil), barkod: EAN/GTIN,
#   hedef_fiyat: altına inince uyarı, haric_kodlar: karışabilecek varyantlar,
#   haric_magazalar: izlenmeyecek alan adları (ör. ornekmagaza.com) ya da sayfa bağlantıları,
#   baglantilar: bildiğin mağaza sayfaları.

"""

DEFAULT_SETTINGS = {
    "min_dusus_yuzde": 3,
    "supheli_dusus_yuzde": 30,
    "onay_okuma_sayisi": 2,
    "aylik_arama_siniri": 800,
    "gunluk_ozet_saati": 9,
}


def tl(x) -> str:
    if x is None:
        return "-"
    s = f"{x:,.2f}".replace(",", "X").replace(".", ",").replace("X", ".")
    return f"{s} TL"


def parse_dt(s: str | None) -> datetime | None:
    try:
        return datetime.fromisoformat(s) if s else None
    except ValueError:
        return None


# ---------------------------------------------------------------- products.yaml

def load_products(text: str | None) -> dict:
    data = yaml.safe_load(text or "") or {}
    data.setdefault("urunler", [])
    data.setdefault("ayarlar", dict(DEFAULT_SETTINGS))
    return data


def dump_products(data: dict) -> str:
    clean = {"urunler": [], "ayarlar": data.get("ayarlar") or dict(DEFAULT_SETTINGS)}
    for p in data.get("urunler", []):
        q = {"ad": p["ad"], "model_kodu": p["model_kodu"]}
        for k in ("barkod", "hedef_fiyat", "haric_kodlar", "haric_magazalar", "baglantilar"):
            v = p.get(k)
            if v not in (None, "", []):
                q[k] = str(v) if k == "barkod" else v
        clean["urunler"].append(q)
    return HEADER + yaml.safe_dump(clean, allow_unicode=True, sort_keys=False, width=200)


def find_product(data: dict, code: str) -> dict | None:
    return next((p for p in data["urunler"] if p["model_kodu"] == code), None)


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


def toggle_exclusion(p: dict, url: str, whole_store: bool) -> bool:
    """Hariç tutmayı açar/kapatır. Döner: artık hariç mi?"""
    lst = p.setdefault("haric_magazalar", [])
    if is_excluded(p, url):
        d = domain_of(url)
        p["haric_magazalar"] = [x for x in lst if not (
            clean_url(str(x)) == url if str(x).startswith("http")
            else (d == str(x).lower().removeprefix("www.") or d.endswith("." + str(x).lower().removeprefix("www.")))
        )]
        return False
    lst.append(domain_of(url) if whole_store else url)
    return True


# ---------------------------------------------------------------- karşılaştırma

@dataclass
class Row:
    listing_id: str
    store: str
    seller: str
    price: float | None
    in_stock: bool | None
    last_seen: str
    status: str          # "izleniyor" | "hariç" | "eşleşmiyor" | "okunamıyor" | "bekliyor"
    url: str
    diff_pct: float | None = None
    is_best: bool = False


STALE_HOURS = 8


def _age_hours(ts: str | None) -> float:
    from datetime import datetime, timedelta, timezone
    if not ts:
        return 1e9
    try:
        t = datetime.fromisoformat(ts)
        if t.tzinfo is None:
            t = t.replace(tzinfo=timezone(timedelta(hours=3)))
        return (datetime.now(timezone.utc) - t).total_seconds() / 3600
    except ValueError:
        return 1e9


def listing_status(l: dict, p: dict) -> str:
    if l.get("status") == "excluded" or is_excluded(p, l["url"]):
        return "hariç"
    if l.get("mismatch"):
        return "eşleşmiyor"
    if (l.get("fail_count") or 0) >= 1:
        return "okunamıyor"        # son okuma başarısız: eski fiyat güncel sayılmaz
    if l.get("offers") and _age_hours(l.get("last_seen")) > STALE_HOURS:
        return "eski veri"         # uzun süredir doğrulanmadı: en ucuz sayılmaz
    if not l.get("offers"):
        return "ev cihazı bekleniyor" if l.get("ev") else "bekliyor"
    return "izleniyor"


def comparison(state: dict, p: dict, tekil: bool = True) -> list[Row]:
    """Mağaza karşılaştırması. tekil=True: her mağazadan (pazaryerinden) yalnızca
    en ucuz geçerli satıcı gösterilir; geçerli fiyatı olmayan mağaza tek satırla görünür."""
    rows: list[Row] = []
    for l in state.get("listings", {}).values():
        if l.get("product") != p["model_kodu"] or l.get("status") == "pasif":
            continue
        status = listing_status(l, p)
        seen = l.get("last_seen", "")
        offers = l.get("offers") or []
        if not offers:
            rows.append(Row(l["id"], l["store"], "", None, None, seen, status, l["url"]))
        for o in offers:
            rows.append(Row(l["id"], l["store"], o.get("satici", ""), o.get("fiyat"), o.get("stokta"),
                            seen, status, l["url"]))
    valid = sorted(r.price for r in rows if r.price and r.in_stock and r.status == "izleniyor")
    if len(valid) >= 3:
        # Diğerlerinin ortancasının %40'ının altındaki fiyat büyük olasılıkla aksesuar ya da hatalı ilan:
        # gösterilir ama "en ucuz" sayılmaz.
        med = valid[len(valid) // 2]
        for r in rows:
            if r.status == "izleniyor" and r.price and r.price < med * 0.4:
                r.status = "çok ucuz (aksesuar olabilir)"
        valid = [v for v in valid if v >= med * 0.4]
    best = min(valid) if valid else None
    for r in rows:
        if best and r.price:
            r.diff_pct = (r.price - best) / best * 100
            r.is_best = r.status == "izleniyor" and bool(r.in_stock) and abs(r.price - best) < 0.01
    order = {"izleniyor": 0, "çok ucuz (aksesuar olabilir)": 1, "eski veri": 2, "bekliyor": 1, "ev cihazı bekleniyor": 1, "okunamıyor": 2, "eşleşmiyor": 3, "hariç": 4}
    rows.sort(key=lambda r: (order.get(r.status, 9), not r.in_stock, r.price if r.price else 1e18))
    if tekil:
        # Sıralama zaten "geçerli + stokta + en ucuz" önce olacak biçimde; her mağazanın ilkini tut.
        # Hariç tutulan ilanlar panelde geri açılabilsin diye ayrıca kalır.
        seen, kept = set(), []
        for r in rows:
            key = (r.store, r.status == "hariç")
            if key in seen:
                continue
            seen.add(key)
            kept.append(r)
        rows = kept
    return rows


@dataclass
class Summary:
    code: str
    name: str
    best: float | None
    best_store: str
    target: float | None
    stores: int

    @property
    def at_target(self) -> bool:
        return bool(self.best and self.target and self.best <= self.target)


def summaries(state: dict, data: dict) -> list[Summary]:
    out = []
    for p in data["urunler"]:
        rows = [r for r in comparison(state, p)]
        good = [r for r in rows if r.is_best]
        stores = len({r.listing_id for r in rows if r.status == "izleniyor"})
        tgt = float(p["hedef_fiyat"]) if p.get("hedef_fiyat") else None
        out.append(Summary(p["model_kodu"], p["ad"], good[0].price if good else None,
                           good[0].store if good else "", tgt, stores))
    return out


def load_state(text: str | None) -> dict:
    try:
        st = json.loads(text) if text else {}
    except json.JSONDecodeError:
        st = {}
    st.setdefault("listings", {})
    return st


# ---------------------------------------------------------------- geçmiş

def lowest_price_series(csv_text: str | None, p: dict, state: dict) -> list[tuple[datetime, float]]:
    """Zaman içinde, izlenen mağazalardaki en düşük stoklu fiyat (basamak çizgisi için)."""
    if not csv_text:
        return []
    excluded_urls = {l["url"] for l in state.get("listings", {}).values()
                     if l.get("product") == p["model_kodu"] and listing_status(l, p) in ("hariç", "eşleşmiyor")}
    rows = [r for r in csv.DictReader(io.StringIO(csv_text))
            if r.get("urun") == p["model_kodu"] and r.get("url") not in excluded_urls]
    rows.sort(key=lambda r: r["zaman"])
    current: dict[tuple, tuple[float, bool]] = {}
    series: list[tuple[datetime, float]] = []
    for r in rows:
        try:
            current[(r["url"], r.get("satici", ""))] = (float(r["fiyat"]), r.get("stokta") in ("1", "True", "true"))
        except (ValueError, KeyError):
            continue
        stocked = [v[0] for v in current.values() if v[1]]
        if not stocked:
            continue
        t = parse_dt(r["zaman"])
        m = min(stocked)
        if t is None:
            continue
        if series and series[-1][0] == t:
            series[-1] = (t, m)
        elif not series or abs(series[-1][1] - m) > 0.009:
            series.append((t, m))
    return series


def price_history(csv_text: str | None, valid: list["Row"]) -> dict:
    """Ürünün fiyat geçmişi, yalnızca şu an geçerli sayılan ilanlardan (aksesuar, başka model,
    hariç tutulan ilanlar sayılmaz):
      seri   : zaman içinde en düşük stoklu fiyat [(zaman, fiyat)]
      onceki : her ilanın (url, satıcı) bir önceki farklı fiyatı -> (fiyat, zaman)
    """
    out = {"seri": [], "onceki": {}}
    if not csv_text or not valid:
        return out
    urls = {r.url for r in valid}
    prices = sorted(r.price for r in valid if r.price)
    floor = prices[len(prices) // 2] * 0.4 if prices else 0
    rows = [r for r in csv.DictReader(io.StringIO(csv_text)) if r.get("url") in urls]
    rows.sort(key=lambda r: r["zaman"])
    current: dict[tuple, tuple[float, bool]] = {}
    last: dict[tuple, tuple[float, str]] = {}
    prev: dict[tuple, tuple[float, str]] = {}
    series: list[tuple[str, float]] = []
    for r in rows:
        try:
            price = float(r["fiyat"])
        except (ValueError, KeyError):
            continue
        if price < floor:
            continue
        key = (r["url"], r.get("satici", ""))
        if key in last and abs(last[key][0] - price) > 0.009:
            prev[key] = last[key]
        last[key] = (price, r["zaman"])
        current[key] = (price, r.get("stokta") in ("1", "True", "true"))
        stocked = [v[0] for v in current.values() if v[1]]
        if not stocked:
            continue
        m = min(stocked)
        t = r["zaman"][:16]
        if series and series[-1][0] == t:
            series[-1] = (t, m)
        elif not series or abs(series[-1][1] - m) > 0.009:
            series.append((t, m))
    out["seri"] = series
    out["onceki"] = prev
    return out
