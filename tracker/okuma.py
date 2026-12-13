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


def sibling_in_title(title: str, code: str) -> str | None:
    """Başlıkta aynı ailenin başka bir modeli geçiyor ve bizim kod geçmiyorsa onu döndürür.
    Ör. kod 55OLED810, başlık '77OLED810/12 77 inç' -> '77OLED810'."""
    import re
    from .prices import code_regex
    up = title.upper()
    if code_regex(code).search(up):
        return None
    parts = re.findall(r"[A-Z]+|\d+", code.upper())
    if len(parts) < 2 or not any(p.isdigit() for p in parts) or not any(p.isalpha() for p in parts):
        return None
    pat = r"[\s.\-_/]*".join(r"\d+" if p.isdigit() else re.escape(p) for p in parts)
    m = re.search(r"(?<![A-Z0-9])" + pat + r"(?![A-Z0-9])", up)
    return m.group(0) if m else None


def make_pass(html: str, url: str, product: dict) -> dict:
    r = read_page(html, url)
    if not r.ok:
        return {"ok": False, "error": r.error, "title": r.title[:150], "offers": [],
                "match_ok": False, "match_why": "", "currency_ok": r.currency_ok}
    ok, why = match_product(html, r, product["model_kodu"], product.get("barkod"), product.get("haric_kodlar"))
    if ok:
        # Başlığında aksesuar sözcüğü geçen ilan (ör. "55OLED810 TV kumandası") ürünün kendisi değildir.
        # Ürünün kendi adında geçen sözcük sayılmaz (kumanda takip ediliyorsa "kumanda" serbest).
        from .akakce import ACCESSORY_WORDS
        low = (r.title or "").lower()
        own = str(product.get("ad") or "").lower()
        hit = next((w for w in ACCESSORY_WORDS if w in low and w not in own), None)
        if hit:
            ok, why = False, f"aksesuar ilanı (başlıkta '{hit}')"
    if ok:
        other = sibling_in_title(r.title or "", product["model_kodu"])
        if other:
            ok, why = False, f"başlıkta başka model var ({other})"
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
