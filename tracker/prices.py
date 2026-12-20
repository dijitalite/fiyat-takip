"""Sayfadan fiyat, stok ve ürün kimliği okuma.

Tarayıcıda tam yüklenmiş HTML üzerinde çalışır. Sıra:
1. schema.org JSON-LD (Product / Offer / AggregateOffer)
2. Mikroveri / meta etiketleri (itemprop=price, product:price:amount)
3. Siteye özel okuyucular (Hepsiburada "diğer satıcılar" gibi)
"""
from __future__ import annotations

import html as htmllib
import json
import re
from dataclasses import dataclass, field

TRACKING_PARAMS = re.compile(
    r"^(utm_.*|adj_.*|wt_.*|gclid|fbclid|yclid|mwebtoapp|v|magaza|merchantId|boutiqueId|ref|srsltid)$",
    re.I,
)

OUT_OF_STOCK_WORDS = [
    "tükendi", "stokta yok", "stok yok", "gelince haber ver", "satışta değil",
    "ürün satışta değildir", "temin edilemiyor", "out of stock",
]


@dataclass
class Offer:
    price: float
    seller: str = ""
    in_stock: bool = True
    urun: str = ""      # yapısal verideki ürün adı (sayfada birden çok ürün varsa ayırt etmek için)


@dataclass
class PageReading:
    ok: bool
    offers: list[Offer] = field(default_factory=list)
    title: str = ""
    gtins: set[str] = field(default_factory=set)
    mpns: set[str] = field(default_factory=set)
    currency_ok: bool = True
    error: str = ""
    out_of_stock_hint: bool = False

    @property
    def best(self) -> Offer | None:
        stocked = [o for o in self.offers if o.in_stock]
        pool = stocked or self.offers
        return min(pool, key=lambda o: o.price) if pool else None


# ---------------------------------------------------------------- yardımcılar

def clean_url(url: str) -> str:
    """İzleme parametrelerini ve #parçasını atar."""
    from urllib.parse import urlsplit, urlunsplit, parse_qsl, urlencode

    parts = urlsplit(url.strip())
    q = [(k, v) for k, v in parse_qsl(parts.query, keep_blank_values=True) if not TRACKING_PARAMS.match(k)]
    return urlunsplit((parts.scheme, parts.netloc.lower(), parts.path, urlencode(q), ""))


def domain_of(url: str) -> str:
    from urllib.parse import urlsplit

    d = urlsplit(url).netloc.lower()
    return d[4:] if d.startswith("www.") else d


def norm_code(s: str) -> str:
    """Model kodunu karşılaştırma için sadeleştirir: MLE.41910.LDV -> MLE41910LDV."""
    s = s.upper().replace("İ", "I").replace("ı", "I")
    return re.sub(r"[^A-Z0-9]", "", s)


def parse_number(v) -> float | None:
    """JSON-LD fiyatı: '8544.90', 8544.9, '8.544,90' gibi biçimleri okur."""
    if v is None:
        return None
    if isinstance(v, (int, float)):
        return float(v)
    s = str(v).strip().replace(" ", "").replace(" ", "")
    s = re.sub(r"[^\d.,]", "", s)
    if not s:
        return None
    if "," in s and "." in s:
        # hangisi sondaysa ondalık ayracıdır
        if s.rfind(",") > s.rfind("."):
            s = s.replace(".", "").replace(",", ".")
        else:
            s = s.replace(",", "")
    elif "," in s:
        s = s.replace(",", ".") if len(s.split(",")[-1]) in (1, 2) else s.replace(",", "")
    elif s.count(".") == 1 and len(s.split(".")[-1]) == 3:
        s = s.replace(".", "")  # 7.076 -> 7076
    elif s.count(".") > 1:
        s = s.replace(".", "")
    try:
        return float(s)
    except ValueError:
        return None


def parse_tr_price(text: str) -> float | None:
    """Ekrandaki Türkçe fiyat: '8.544,90 TL', '7.076 TL', '₺23.550'."""
    m = re.search(r"(\d{1,3}(?:\.\d{3})+(?:,\d{1,2})?|\d+(?:,\d{1,2})?)", text.replace(" ", " "))
    if not m:
        return None
    s = m.group(1).replace(".", "").replace(",", ".")
    try:
        return float(s)
    except ValueError:
        return None


def _availability(v) -> bool:
    if not v:
        return True
    v = str(v).lower()
    return not any(k in v for k in ("outofstock", "soldout", "discontinued", "preorder"))


def _walk(obj):
    if isinstance(obj, dict):
        yield obj
        for v in obj.values():
            yield from _walk(v)
    elif isinstance(obj, list):
        for v in obj:
            yield from _walk(v)


def _types(node) -> set[str]:
    t = node.get("@type")
    if isinstance(t, list):
        return {str(x) for x in t}
    return {str(t)} if t else set()


# ---------------------------------------------------------------- okuyucular

def loose_json(text: str):
    """Mağaza sitelerinin bozuk yazılmış yapısal verisini de okur: metin içinde satır sonu/sekme
    (Beymen), sonda fazladan ';' ya da başka yazı (Sinerji), başta/sonda HTML yorumu."""
    t = text.strip()
    t = re.sub(r"^\s*<!--|-->\s*$", "", t).strip()
    for attempt in (t, t.rstrip(";").strip()):
        try:
            return json.loads(attempt, strict=False)
        except Exception:
            pass
    try:
        obj, _ = json.JSONDecoder(strict=False).raw_decode(t)   # ilk nesneyi al, gerisini bırak
        return obj
    except Exception:
        return None


def read_jsonld(html: str, r: PageReading) -> None:
    for block in re.findall(
        r'<script[^>]+type=["\']application/ld\+json["\'][^>]*>(.*?)</script>', html, re.S | re.I
    ):
        data = loose_json(htmllib.unescape(block.strip()))
        if data is None:
            continue
        for node in _walk(data):
            if "Product" not in _types(node):
                continue
            # İnceleme içindeki "itemReviewed" ürünleri fiyat taşımaz, atlanır
            offers = node.get("offers")
            for key in ("gtin13", "gtin", "gtin12", "gtin14", "gtin8", "ean"):
                if node.get(key):
                    r.gtins.add(re.sub(r"\D", "", str(node[key])))
            if node.get("mpn"):
                r.mpns.add(norm_code(str(node["mpn"])))
            if node.get("name") and not r.title:
                r.title = str(node["name"])
            if not offers:
                continue
            for off in offers if isinstance(offers, list) else [offers]:
                if not isinstance(off, dict):
                    continue
                cur = str(off.get("priceCurrency", "TRY")).upper()
                if cur not in ("TRY", "TL", ""):
                    r.currency_ok = False
                    continue
                if "AggregateOffer" in _types(off):
                    p = parse_number(off.get("lowPrice"))
                else:
                    p = parse_number(off.get("price"))
                    if p is None and isinstance(off.get("priceSpecification"), dict):
                        p = parse_number(off["priceSpecification"].get("price"))
                if not p and not _availability(off.get("availability")):
                    r.out_of_stock_hint = True
                if p and p > 0:
                    seller = ""
                    if isinstance(off.get("seller"), dict):
                        seller = str(off["seller"].get("name", ""))
                    r.offers.append(Offer(p, seller, _availability(off.get("availability")), str(node.get("name") or "")))


def read_meta(html: str, r: PageReading) -> None:
    if r.offers:
        return
    pats = [
        r'<meta[^>]+(?:property|name)=["\'](?:product:price:amount|og:price:amount)["\'][^>]+content=["\']([^"\']+)',
        r'<meta[^>]+content=["\']([^"\']+)["\'][^>]+(?:property|name)=["\'](?:product:price:amount|og:price:amount)',
        r'itemprop=["\']price["\'][^>]+content=["\']([^"\']+)',
        r'content=["\']([^"\']+)["\'][^>]+itemprop=["\']price["\']',
    ]
    for pat in pats:
        m = re.search(pat, html, re.I)
        if m:
            p = parse_number(m.group(1))
            if p and p > 0:
                r.offers.append(Offer(p))
                return


def read_hepsiburada(html: str, r: PageReading) -> None:
    """'Diğer satıcılar' kutusundaki her satıcının adı ve fiyatı."""
    # JSON-LD'deki satıcı adı markayı gösteriyor; öne çıkan satıcı olarak etiketle
    for o in r.offers:
        o.seller = "öne çıkan satıcı"
    names =re.findall(r'data-test-id="merchant-name"[^>]*>(.*?)<', html, re.S)
    prices = re.findall(r'data-test-id="price-current-price"[^>]*>(.*?)</', html, re.S)
    for name, ptxt in zip(names, prices):
        p = parse_tr_price(re.sub(r"<[^>]+>", "", ptxt))
        if p:
            r.offers.append(Offer(p, htmllib.unescape(name.strip())))


def read_amazon(html: str, r: PageReading) -> None:
    """Amazon: fiyat sayfa metninde. 'karşılaştır (3): 23.550,00TL' en düşük yeni fiyatı verir;
    satıcı listesi sayfasında (offer-listing) her satıcının fiyatı ayrı okunur."""
    txt = visible_text(html)
    if r.offers:
        return
    m = re.search(r"karşılaştır\s*\((\d+)\)\s*:\s*([\d.]+,\d{2})\s*TL", txt)
    if m:
        p = parse_tr_price(m.group(2))
        if p:
            r.offers.append(Offer(p, f"en düşük ({m.group(1)} satıcı)"))
    if not r.offers:
        # Amazon ana fiyatı iki kez yazar: "6.368,50 TL 6.368 , 50TL" (biri ekran okuyucu için).
        # Öneri bölümlerinden önceki ilk böyle fiyat satış fiyatıdır.
        cut = len(txt)
        for stop in ("Müşteriler bu ürünleri", "Bu ürünü alan müşteriler", "Sponsorlu ürünler",
                     "Benzer ürünler", "Bu ürünle ilgili ürünler"):
            i = txt.find(stop)
            if i > 0:
                cut = min(cut, i)
        m2 = re.search(r"(\d{1,3}(?:\.\d{3})*),(\d{2})\s*TL\s*\1\s*,\s*\2\s*TL", txt[:cut])
        if m2:
            p = parse_tr_price(f"{m2.group(1)},{m2.group(2)}")
            if p:
                r.offers.append(Offer(p))
    # Başka yerden fiyat ALINMAZ: Amazon sayfasında öneri ürünlerinin fiyatları da yazar
    # (Casio A700W stokta yokken "Casio B650 2.206 TL" bu yüzden yanlışlıkla okunmuştu).
    # Satış fiyatı varsa genel "Sepete Ekle yanındaki fiyat" kuralı onu bulur.


SITE_READERS = {
    "hepsiburada.com": read_hepsiburada,
    "amazon.com.tr": read_amazon,
}


def visible_text(html: str) -> str:
    html = re.sub(r"<(script|style|noscript)[^>]*>.*?</\1>", " ", html, flags=re.S | re.I)
    return htmllib.unescape(re.sub(r"\s+", " ", re.sub(r"<[^>]+>", " ", html)))


def read_page(html: str, url: str) -> PageReading:
    r = PageReading(ok=True)
    read_jsonld(html, r)
    read_meta(html, r)
    reader = SITE_READERS.get(domain_of(url))
    if reader:
        reader(html, r)
    if not r.title:
        m = re.search(r"<title[^>]*>(.*?)</title>", html, re.S | re.I)
        r.title = htmllib.unescape(m.group(1).strip()) if m else ""
    # Yapısal veride stok bilgisi yoksa sayfa metnine bak
    if r.offers and all(o.in_stock for o in r.offers) and len(r.offers) == 1:
        txt = visible_text(html).lower()
        if any(w in txt for w in OUT_OF_STOCK_WORDS) and "sepete ekle" not in txt:
            r.offers[0].in_stock = False
    if not r.offers:
        read_text_price(html, r)
    if not r.offers:
        r.ok = False
        r.error = "stokta yok (fiyat gösterilmiyor)" if r.out_of_stock_hint else "fiyat bulunamadı"
    return r


TEXT_PRICE = re.compile(r"(?:₺\s?([\d.]+(?:,\d{1,2})?))|(?:([\d.]+,\d{2})\s?(?:TL|₺))")


def read_text_price(html: str, r: PageReading) -> None:
    """Yapısal veri olmayan küçük mağaza siteleri için son çare: ürün başlığından hemen sonra
    gelen ilk fiyat (ör. '₺8.660,00'). Başlığın yakınında değilse (öneri ürünleri vb.) alınmaz."""
    txt = visible_text(html)
    title = re.split(r"\s[|\-–]\s", r.title or "")[0].strip()
    start = txt.find(title[:40]) if title else -1
    if start < 0:
        return
    m = TEXT_PRICE.search(txt, start, start + len(title) + 1500)
    if not m:
        return
    p = parse_tr_price(m.group(1) or m.group(2))
    if p and p > 1:
        r.offers.append(Offer(p, "sayfa metni"))


# ---------------------------------------------------------------- eşleştirme

def match_product(html: str, reading: PageReading, model_code: str, gtin: str | None,
                  exclude_codes: list[str] | None = None) -> tuple[bool, str]:
    """Sayfanın gerçekten bu ürüne (bu varyanta) ait olup olmadığını denetler.

    Döner: (eşleşti_mi, gerekçe)
    """
    if gtin and reading.gtins and gtin in reading.gtins:
        return True, "barkod eşleşti"
    barkod_farkli = bool(gtin and reading.gtins)

    if is_codeless(model_code):
        # Kodsuz üründe sözcükler sayfanın gövdesinde (öneri listelerinde) değil, BAŞLIKTA aranır
        text = reading.title + " " + (re.search(r"<title[^>]*>(.*?)</title>", html, re.S | re.I) or [None, ""])[1]
    else:
        text = (reading.title + " " + " ".join(reading.mpns) + " " + visible_text(html)[:30000])
    text = text.upper().replace("İ", "I").replace("ı", "I")
    found = code_regex(model_code).search(text)
    for ex in exclude_codes or []:
        if code_regex(ex).search(text) and not found:
            return False, f"farklı varyant ({ex})"
    if found and is_codeless(model_code):
        return True, "ürün adı sözcükleri başlıkta eşleşti"
    if found:
        return True, "model kodu eşleşti (barkod farklı)" if barkod_farkli else "model kodu eşleşti"
    if barkod_farkli:
        return False, f"barkod farklı ({', '.join(sorted(reading.gtins))}), model kodu yok"
    return False, "model kodu sayfada yok"


def is_codeless(model_code: str) -> bool:
    """Kodu olmayan ürün: anahtarı '~' ile başlar, ardından ürünü tanımlayan sözcükler gelir
    (ör. '~LEAF TWO'). Bu sözcüklerin hepsi ilan BAŞLIĞINDA geçmelidir."""
    return model_code.startswith("~")


CODELESS_STOP = {"THE", "A", "AN", "AND", "WITH", "FOR", "KIT", "SET", "SETI", "SETİ", "RAZOR", "JILET",
                 "TIRAS", "TIRAŞ", "MAKINESI", "MAKİNESİ", "DOUBLE", "BLADE", "PIVOTING", "CHROME", "KROM",
                 "BLACK", "SIYAH", "SİYAH", "WHITE", "BEYAZ", "SILVER", "GUMUS", "GÜMÜŞ", "GOLD", "ALTIN",
                 "ERKEK", "KADIN", "UNISEX", "YENI", "YENİ", "ORIJINAL", "ORİJİNAL", "VE", "ILE", "İLE"}


def codeless_words(model_code: str) -> list[str]:
    """Kodsuz ürünün ayırt edici sözcükleri: marka ve model (renk, 'kit', 'razor' gibi genel sözcükler
    atılır, en fazla 3 sözcük). 'THE LEAF TWO DOUBLE BLADE PİVOTİNG RAZOR KİT - CHROME' -> LEAF, TWO."""
    raw = model_code.lstrip("~").replace("İ", "I").replace("ı", "I").upper()
    words = [w for w in re.findall(r"[A-Z0-9ÇĞÖŞÜ]+", raw) if len(w) >= 2 or w.isdigit()]
    keep = [w for w in words if w not in CODELESS_STOP]
    return (keep or words)[:3]


def code_regex(model_code: str) -> re.Pattern:
    """MLE.41910.LDV -> 'MLE41910LDV', 'MLE.41910.LDV', 'MLE 41910 LDV' biçimlerini yakalar,
    ama daha uzun bir kodun parçasını (MSM6M974X) yakalamaz."""
    if is_codeless(model_code):
        words = codeless_words(model_code)
        return re.compile(r"\A" + "".join(rf"(?=[\s\S]*(?<![A-Z0-9]){re.escape(w)}(?![A-Z0-9]))" for w in words))
    parts = re.findall(r"[A-Z0-9]+", model_code.upper())
    sep = r"[\s.\-_/]*"
    # Uzun parçalar mağazalarda bölünerek yazılabilir: T1514221135100 = T151.422.11.351.00
    body = sep.join((r"[\s.\-_/]?".join(re.escape(ch) for ch in p) if len(p) >= 6 else re.escape(p))
                    for p in parts)
    return re.compile(r"(?<![A-Z0-9])" + body + r"(?![A-Z0-9])")


# ---------------------------------------------------------------- görünür fiyat denetimi

_PRICE_RX = re.compile(r"(?<![\d.,])(\d{1,3}(?:\.\d{3})+|\d{1,3}(?:,\d{3})+(?!,?\d)|\d+)(?:,(\d{2}))?\s*(?:TL|₺)(?!\s*\d{1,3}(?:\.\d{3})*,\d{2})"
                       r"|₺\s*(\d{1,3}(?:\.\d{3})+|\d+)(?:,(\d{2}))?")
_CART_RX = re.compile(r"sepete ekle|hemen al|satın al|add to cart|buy now|sepete at", re.I)


def visible_prices(text: str) -> list[tuple[float, int, int]]:
    """Metinde yazılı TL fiyatları: (fiyat, başlangıç, bitiş). Taksit tutarları ('6x 1.319,83 TL') hariç."""
    out = []
    for m in _PRICE_RX.finditer(text):
        whole = m.group(1) or m.group(3)
        dec = m.group(2) or m.group(4) or "00"
        if "," in whole:                       # "5,950" -> binlik ayırıcı virgül
            whole = whole.replace(",", "")
        before = text[max(0, m.start() - 8):m.start()].lower()
        after = text[m.end():m.end() + 14].lower()
        if re.search(r"\d\s*x\s*$", before) or "taksit" in after or re.match(r"\s*[*x×]\s*\d", after):
            continue
        try:
            out.append((float(whole.replace(".", "") + "." + dec), m.start(), m.end()))
        except ValueError:
            pass
    return out


def price_is_visible(price: float, prices: list[tuple[float, int, int]]) -> bool:
    return any(abs(p - price) < 0.011 or abs(p - round(price)) < 0.011 and abs(price - round(price)) < 0.011
               for p, _, _ in prices)


def cart_price(text: str, prices: list[tuple[float, int, int]]) -> float | None:
    """'Sepete Ekle' düğmesinin hemen önündeki fiyat (çoğu mağazada satış fiyatı orada yazar)."""
    best = None
    for m in _CART_RX.finditer(text):
        cands = [(m.start() - e, p) for p, s_, e in prices if 0 <= m.start() - e <= 160 and p > 20]
        if cands:
            d, p = min(cands)
            if best is None or d < best[0]:
                best = (d, p)
    return best[1] if best else None
