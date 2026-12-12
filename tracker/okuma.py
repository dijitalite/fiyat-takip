"""Bir sayfa okumasını ortak biçime çevirir.

GitHub'daki takip motoru da evdeki ajan da aynı fonksiyonu kullanır, böylece
iki tarafta fiyat okuma ve ürün eşleştirme kuralları birebir aynı kalır.

Bir okuma ("geçiş") şu alanlardan oluşur:
    ok          sayfa okunup fiyat bulundu mu
    error       okunamadıysa nedeni
    title       sayfadaki ürün adı
    offers      [{"satici", "fiyat", "stokta"}]
    match_ok    sayfa bu ürüne (bu varyanta) mı ait
    match_why   eşleşme gerekçesi
    currency_ok fiyat TL mi
"""
from __future__ import annotations

from .prices import match_product, read_page


def make_pass(html: str, url: str, product: dict) -> dict:
    r = read_page(html, url)
    if not r.ok:
        return {"ok": False, "error": r.error, "title": r.title[:150], "offers": [],
                "match_ok": False, "match_why": "", "currency_ok": r.currency_ok}
    ok, why = match_product(html, r, product["model_kodu"], product.get("barkod"), product.get("haric_kodlar"))
    return {
        "ok": True, "error": "", "title": r.title[:150],
        "offers": [{"satici": o.seller, "fiyat": o.price, "stokta": o.in_stock} for o in r.offers],
        "match_ok": ok, "match_why": why, "currency_ok": r.currency_ok,
    }


def error_pass(error: str) -> dict:
    return {"ok": False, "error": error, "title": "", "offers": [], "match_ok": False,
            "match_why": "", "currency_ok": True}


def best_offer(offers: list[dict]) -> dict | None:
    stocked = [o for o in offers if o.get("stokta")]
    pool = stocked or offers
    return min(pool, key=lambda o: o["fiyat"]) if pool else None
