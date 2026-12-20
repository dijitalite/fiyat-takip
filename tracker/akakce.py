"""Akakçe'yi veri kaynağı olarak kullanır — ama akakçe'nin hatalarını tekrarlamadan.

Akakçe ürün sayfası her satıcının fiyatını, mağazasını, satıcı adını, stokunu ve son güncelleme
zamanını sayfanın içinde düzenli veri olarak taşır. Hepsiburada ve Trendyol gibi bizim doğrudan
okuyamadığımız pazaryerlerinin fiyatları da buradadır.

Akakçe'den farkımız:
- "Piyasa fiyatı" gibi tıklanamayan, satıcısı belli olmayan fiyatları kullanmayız.
- Her ilanın başlığında TAM model kodu (varyant eki dahil) aranır; MLE.41910.LBV, LDV yerine geçmez.
- Aksesuar/yedek parça ilanları elenir.
- 24 saatten eski güncellemeler ve stokta olmayan ilanlar uyarı üretmez.
- Düşüş iki ardışık okumada görülmeden geçerli sayılmaz; diğer satıcıların ortancasından
  çok ucuzsa "şüpheli" etiketi eklenir (bunlar tracker.alerts'te).
"""
from __future__ import annotations

import html as htmllib
import json
import re
from datetime import datetime, timedelta, timezone
from urllib.parse import quote, unquote

import requests

from .prices import code_regex

BASE = "https://www.akakce.com"
TR = timezone(timedelta(hours=3))
HEADERS = {"Accept-Language": "tr-TR,tr;q=0.9"}
# Aksesuar ilanı belirten sözcükler. TAM KELİME olarak aranır: "kablosu" sözcüğü "kablosuz"
# içinde, "kapak" sözcüğü "kapaklı" içinde eşleşmez (bu hata gerçek ilanları elemişti).
ACCESSORY_WORDS = ("aparat", "aparatı", "yedek", "uyumlu", "kordon kayış", "kayışı", "kılıf", "kılıfı",
                   "koruyucu", "koruyucusu", "şarj kablosu", "yedek parça", "parçası", "kapak", "kapağı",
                   "hazne", "haznesi", "kumanda", "kumandası", "askı aparatı", "duvar askısı",
                   "ekran koruyucu", "adaptör", "adaptörü", "batarya", "bataryası")


def _fold(t: str) -> str:
    """Büyük/küçük harf ve ı/i farkını yok sayan karşılaştırma biçimi."""
    return (t.replace("İ", "i").replace("I", "i").lower().replace("ı", "i").replace("i\u0307", "i")
            .replace("-", " "))


_ACC_RX = [(w, re.compile(r"(?<![0-9a-zçğöşüâî])" + re.escape(_fold(w)) + r"(?![0-9a-zçğöşüâî])"))
           for w in ACCESSORY_WORDS]


def accessory_hit(title: str, own_name: str = "") -> str | None:
    """Başlıkta aksesuar sözcüğü (tam kelime) varsa onu döndürür. Ürünün kendi adında geçen sözcük sayılmaz."""
    t, own = _fold(title or ""), _fold(own_name or "")
    for w, rx in _ACC_RX:
        if rx.search(t) and not rx.search(own):
            return w
    return None
STALE_HOURS = 24


def fetch(url: str, session: requests.Session | None = None) -> tuple[int, str]:
    s = session or requests
    r = s.get(url, headers=HEADERS, timeout=40)
    r.encoding = "utf-8"
    return r.status_code, r.text


# ------------------------------------------------------------------ ürün sayfası

def _decode(x):
    """Akakçe (Astro) sayfa verisi [tip, değer] çiftleriyle kodlanır; düz Python yapısına çevirir."""
    if isinstance(x, list) and len(x) == 2 and isinstance(x[0], int):
        t, v = x
        if t == 1:
            return [_decode(i) for i in v]
        return _decode(v)
    if isinstance(x, dict):
        return {k: _decode(v) for k, v in x.items()}
    return x


def parse_product(page: str) -> dict:
    """Döner: {"name", "offers": [...], "notification": {...}} — offers boşsa sayfa okunamadı."""
    m = re.search(r'props="(\{&quot;initialPgList.*?)"', page)
    if not m:
        return {"name": "", "offers": [], "notification": None}
    data = _decode(json.loads(htmllib.unescape(m.group(1))))
    meta = data.get("metadata") or {}
    offers = []
    for o in data.get("initialPgList") or []:
        f = ((o.get("params") or {}).get("f")) or ""
        link = BASE + unquote(f) if f else BASE + (meta.get("prUrl") or "")
        offers.append({
            "magaza": o.get("vdName") or "",
            "satici": o.get("pgNick") or "",
            "fiyat": float(o.get("price") or 0),
            "kargo": float(o.get("shipPrice") or 0),
            "stok": o.get("stock"),
            "guncelleme": o.get("lastUpdateTime") or "",
            "baslik": o.get("pgName") or "",
            "link": link,
        })
    return {"name": meta.get("name") or "", "offers": offers, "notification": meta.get("notification")}


def _flat(t: str) -> str:
    return re.sub(r"[^a-z0-9]", "", t.lower())


def page_is_exact(url: str, model_code: str) -> bool:
    """Sayfa adresi tam model kodunu (varyant eki dahil) içeriyor mu? Ayraçlar yok sayılır:
    'tissot-t151-422-11-351-00' adresi 'T1514221135100' kodunu içerir."""
    return _flat(model_code) in _flat(url.split(",")[0])


def usable_offers(offers: list[dict], model_code: str, exclude_codes: list[str] | None = None,
                  now: datetime | None = None, require_code: bool = True, own_name: str = "") -> list[dict]:
    """Bu ürüne (bu varyanta) ait, güncel ve gerçek satıcı ilanlarını döndürür.

    require_code=False: sayfa zaten tam kodun sayfası; başlığında kod yazmayan ilanlar da kabul edilir
    (ama başka bir varyantın kodu yazıyorsa elenir)."""
    now = now or datetime.now(TR)
    rx = code_regex(model_code)
    ex = [code_regex(c) for c in exclude_codes or []]
    out = []
    for o in offers:
        title = o["baslik"].upper().replace("İ", "I").replace("ı", "I")
        if not o["fiyat"] or (require_code and not rx.search(title)):
            continue
        if any(e.search(title) for e in ex):
            continue
        if accessory_hit(o["baslik"], own_name):
            continue
        try:
            age_h = (now - datetime.fromisoformat(o["guncelleme"])).total_seconds() / 3600
        except ValueError:
            age_h = None
        o = dict(o)
        o["eski"] = age_h is not None and age_h > STALE_HOURS
        o["stokta"] = not (o["stok"] == 0) and not o["eski"]
        out.append(o)
    return out


# ------------------------------------------------------------------ ürün sayfasını bulma

def _slug_tokens(code: str) -> list[str]:
    return [p.lower() for p in re.findall(r"[A-Za-z0-9]+", code)]


def find_pages(model_code: str, session: requests.Session | None = None, name: str = "") -> list[str]:
    """Model koduna ait akakçe ürün sayfalarını bulur.

    Önce tam kodla arar; tam kodlu sayfa yoksa (ör. renk varyantının ayrı sayfası yoksa)
    ana kodun genel sayfasını döndürür — ilanlar zaten başlıktaki tam koda göre süzülür.
    """
    toks = _slug_tokens(model_code)
    found: list[str] = []
    for q in (model_code, " ".join(toks[:-1]) if len(toks) > 1 else None, name or None):
        if not q:
            continue
        status, page = fetch(f"{BASE}/arama/?q={quote(q)}", session)
        if status != 200:
            continue
        # Sonuç bağlantıları normal <a> içinde ya da sayfanın gömülü verisinde (kaçışlı: &quot; ve \/) durabilir
        flat_page = htmllib.unescape(page).replace("\\/", "/")
        raw = re.findall(r'(?:https://www\.akakce\.com)?(/[a-z0-9\-]+/en-ucuz-[^"\'\s<>\\]*?fiyati,\d+\.html)', flat_page)
        if not any(page_is_exact(BASE + l, model_code) for l in raw):
            i = flat_page.find(model_code)
            print(f"   akakçe arama: tam kodlu bağlantı yok; kod çevresi: {flat_page[max(0, i - 700):i + 300]!r}" if i >= 0
                  else f"   akakçe arama: tam kodlu bağlantı yok; örnek: {raw[:3]}")
        links = list(dict.fromkeys(BASE + l for l in raw))
        print(f"akakçe arama '{q}': HTTP {status}, {len(links)} ürün bağlantısı")
        exact = [l for l in links if page_is_exact(l, model_code)]
        if exact:
            return exact[:2]
        if len(toks) > 1 and q != name:
            base = "-".join(toks[:-1])
            # Genel sayfa: ana kodu içeren ama ardından kısa bir varyant eki (lbv, sm...) gelmeyen.
            generic = [l for l in links if base in l.lower()
                       and not re.search(re.escape(base) + r"-[a-z0-9]{1,3}-", l.lower())]
            found.extend(generic[:2])
        if found:
            break
    return list(dict.fromkeys(found))
