"""Kaynak keşfi: fiyat karşılaştırma sitelerinin (akakçe, cimri, epey) hangi mağazaları
listelediğine bakıp o mağazaların ürün sayfalarını bulur.

Fiyat bu sitelerden alınmaz. Buradan yalnızca mağazanın ürün sayfasının adresi öğrenilir;
fiyat her zaman mağazanın kendi sayfasından okunur."""
from __future__ import annotations

import html as htmllib
import re
from urllib.parse import urljoin, urlsplit

import requests

from . import akakce
from .prices import clean_url, domain_of

AGGREGATORS = ("akakce.com", "cimri.com", "epey.com")
HEADERS = akakce.HEADERS


def _is_aggregator(url: str) -> bool:
    d = domain_of(url)
    return any(d == a or d.endswith("." + a) for a in AGGREGATORS)


def resolve(url: str, sess: requests.Session | None = None, hops: int = 6) -> tuple[str | None, list[str]]:
    """Karşılaştırma sitesinin yönlendirme bağlantısını izler; mağazanın adresine varınca durur
    (mağaza sayfası burada açılmaz). Döner: (mağaza adresi ya da None, izlenen yol)."""
    s = sess or requests.Session()
    trace = [url]
    cur = url
    for _ in range(hops):
        if not _is_aggregator(cur):
            return cur, trace
        r = s.get(cur, headers=HEADERS, timeout=30, allow_redirects=False)
        if r.is_redirect or r.status_code in (301, 302, 303, 307, 308):
            nxt = urljoin(cur, r.headers.get("Location", ""))
        else:
            body = r.text or ""
            m = (re.search(r'http-equiv=["\']?refresh["\']?[^>]*url=([^"\'>]+)', body, re.I)
                 or re.search(r'(?:window\.)?location(?:\.href)?\s*=\s*["\']([^"\']+)["\']', body)
                 or re.search(r'location\.replace\(\s*["\']([^"\']+)["\']', body))
            if not m:
                trace.append(f"HTTP {r.status_code}, yönlendirme bulunamadı")
                return None, trace
            nxt = urljoin(cur, htmllib.unescape(m.group(1)))
        trace.append(nxt)
        cur = nxt
    return (None if _is_aggregator(cur) else cur), trace


def akakce_offers(code: str, product: dict, sess: requests.Session, pages: list[str]) -> list[dict]:
    """akakçe ürün sayfalarındaki bu ürüne ait (aksesuar/varyant/bayat olmayan) ilanlar."""
    out = []
    for url in pages:
        status, page = akakce.fetch(url, sess)
        if status != 200:
            print(f"kaynak akakçe HTTP {status}: {url}")
            continue
        parsed = akakce.parse_product(page)
        offers = akakce.usable_offers(parsed["offers"], code, product.get("haric_kodlar"),
                                      require_code=not akakce.page_is_exact(url, code),
                                      own_name=str(product.get("ad") or ""))
        print(f"kaynak akakçe {code}: {len(parsed['offers'])} ilan, {len(offers)} uygun ({url})")
        for o in parsed["offers"]:
            print(f"   ham: {o.get('magaza','')[:18]:<18} {o.get('satici','')[:16]:<16} {o.get('fiyat')} "
                  f"stok={o.get('stok')} {o.get('guncelleme','')} | {o.get('baslik','')[:70]}")
        for o in offers:
            out.append({"kaynak": "akakçe", "magaza": o["magaza"], "satici": o["satici"],
                        "fiyat": o["fiyat"], "link": o["link"], "baslik": o["baslik"]})
    return out


def store_url(link: str, sess: requests.Session) -> str | None:
    final, trace = resolve(link, sess)
    if not final:
        print("  çözülemedi: " + " -> ".join(trace)[:300])
        return None
    return clean_url(final)
