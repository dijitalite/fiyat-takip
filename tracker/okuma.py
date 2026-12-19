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


# Sayfanın HER yerinde aranır (bunlar yalnızca ürünün kendisi için yazılır):
NOT_FOR_SALE = ("ürün satışta değil", "bu ürün satışta değil", "satışta değildir", "satılmamaktadır",
                "ürün bulunamadı", "aradığınız ürün bulunamadı", "sayfa bulunamadı", "ürün yayından kaldırılmış",
                "bu ürün artık satılmıyor", "ürün artık mevcut değil", "şu anda mevcut değil",
                "tekrar stoklara girip girmeyeceğini bilmiyoruz", "öne çıkan teklif yok",
                "currently unavailable", "geçici olarak temin edilemiyor")
# Yalnızca ürün başlığının yakınında aranır (sayfanın başka yerinde, ör. beden seçeneklerinde,
# öneri listelerinde ya da filtrelerde de geçebilir):
OUT_OF_STOCK_NEAR_TITLE = ("stokta yok", "tükendi", "stokta bulunmamaktadır", "stoklarımızda bulunmamaktadır",
                           "gelince haber ver", "stoğa girince haber ver", "stoklara girince haber ver",
                           "stok gelince haber ver", "temin edilemiyor", "satışa kapalı")


def out_of_stock(text: str, title: str, code: str) -> str | None:
    """Sayfa ürünün satılmadığını/stokta olmadığını söylüyor mu? Döner: bulunan ifade ya da None."""
    low = text.lower()
    hit = next((ph for ph in NOT_FOR_SALE if ph in low), None)
    if hit:
        return hit
    # Başlığın (ya da model kodunun) sayfa metnindeki ilk geçtiği yerden sonraki 1.200 karakter
    anchors = [low.find(a) for a in (title[:30].lower().strip(), code.lower()) if a]
    anchors = [a for a in anchors if a >= 0]
    if not anchors:
        return None
    start = min(anchors)
    window = low[start:start + 1200]
    return next((ph for ph in OUT_OF_STOCK_NEAR_TITLE if ph in window), None)


def _tokens(t: str) -> set[str]:
    import re
    return {w for w in re.findall(r"[0-9a-zçğıöşü]+", (t or "").lower()) if len(w) > 1}


def _page_title(html: str) -> str:
    import html as h, re
    m = re.search(r"<title[^>]*>(.*?)</title>", html, re.S | re.I)
    return h.unescape(m.group(1).strip()) if m else ""


def main_product_offers(html: str, r, code: str) -> tuple[list, str]:
    """Sayfanın yapısal verisinde birden çok ürün varsa (öneri listesi, 'benzer ürünler', kaldırılmış ürün
    sayfası) yalnızca asıl ürünün tekliflerini bırakır: adında model kodu geçen ya da sayfa başlığıyla
    örtüşen ürün. Bulunamazsa hiçbirini almaz. Döner: (teklifler, açıklama)."""
    from .prices import code_regex
    names = {o.urun for o in r.offers if o.urun}
    if len(names) <= 1:
        return r.offers, ""
    rx = code_regex(code)
    keep = [o for o in r.offers if rx.search(o.urun.upper().replace("İ", "I"))]
    if keep:
        return keep, ""
    tt = _tokens(_page_title(html))
    if tt:
        keep = [o for o in r.offers if o.urun and len(_tokens(o.urun) & tt) >= 0.7 * max(1, len(_tokens(o.urun)))]
        if keep and len({o.urun for o in keep}) == 1:
            return keep, ""
    return [], f"sayfada {len(names)} farklı ürün var, asıl ürünün fiyatı ayırt edilemedi"


def make_pass(html: str, url: str, product: dict) -> dict:
    from .prices import visible_text
    r = read_page(html, url)
    gone = out_of_stock(visible_text(html)[:40000], _page_title(html) or r.title or "", product["model_kodu"])
    if gone:
        return {"ok": True, "error": "", "title": _page_title(html)[:150] or r.title[:150],
                "offers": [], "match_ok": True, "match_why": f"ürün satışta değil ('{gone}')",
                "currency_ok": True, "satista_degil": True}
    if not r.ok and r.out_of_stock_hint:
        return {"ok": True, "error": "", "title": _page_title(html)[:150] or r.title[:150],
                "offers": [], "match_ok": True, "match_why": "ürün satışta değil (fiyat gösterilmiyor)",
                "currency_ok": True, "satista_degil": True}
    if r.ok:
        offers, why_multi = main_product_offers(html, r, product["model_kodu"])
        r.offers = offers
        # Yapısal verideki fiyat sayfada müşteriye gösterilen fiyatla aynı olmalı. Trendyol gibi
        # sayfalarda yapısal veri başka renk/model çeşitlerinin fiyatlarını da taşıyor; görünmeyen
        # fiyat alınmaz. Hiçbiri görünmüyorsa "Sepete Ekle" yanındaki fiyat kullanılır.
        from .prices import visible_prices, price_is_visible, cart_price, Offer
        vt = visible_text(html)
        vp = visible_prices(vt)
        seen = [o for o in r.offers if price_is_visible(o.price, vp)] if vp else r.offers
        if vp and (why_multi or not seen):
            cp = cart_price(vt, vp)
            seen = [Offer(cp, r.offers[0].seller if r.offers else "", True)] if cp else []
        if not seen:
            return {"ok": False, "error": why_multi or "yapısal verideki fiyat sayfada görünmüyor",
                    "title": _page_title(html)[:150], "offers": [], "match_ok": False,
                    "match_why": "", "currency_ok": r.currency_ok}
        r.offers = seen
    if not r.ok:
        return {"ok": False, "error": r.error, "title": r.title[:150], "offers": [],
                "match_ok": False, "match_why": "", "currency_ok": r.currency_ok}
    ok, why = match_product(html, r, product["model_kodu"], product.get("barkod"), product.get("haric_kodlar"))
    if ok:
        # Başlığında aksesuar sözcüğü geçen ilan (ör. "55OLED810 TV kumandası") ürünün kendisi değildir.
        # Ürünün kendi adında geçen sözcük sayılmaz (kumanda takip ediliyorsa "kumanda" serbest).
        from .akakce import accessory_hit
        hit = accessory_hit((r.title or "") + " " + _page_title(html), str(product.get("ad") or ""))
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
