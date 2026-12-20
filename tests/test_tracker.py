import json

from tracker.alerts import decide, needs_recheck
from tracker.prices import clean_url, match_product, parse_number, parse_tr_price, read_page

CFG = {"onay_okuma_sayisi": 2, "min_dusus_yuzde": 3, "supheli_dusus_yuzde": 30}

# Hepsiburada'nın tarayıcıda yüklenmiş sayfasındaki yapıya benzer örnek (12.12.2026'da gözlenen alanlar)
HB_LD = {
    "@context": "https://schema.org", "@type": "WebPage",
    "@graph": [{
        "@type": "Product", "name": "Bosch Serie 6 El Blenderı ErgoMaster 1600 W MSM6M974",
        "gtin13": "4242005561582", "sku": "HBCV0000CCKL36",
        "offers": {"@type": "Offer", "price": "8544.90", "priceCurrency": "TRY",
                   "availability": "https://schema.org/InStock", "seller": {"@type": "Organization", "name": "Bosch"}},
    }],
}
HB_HTML = f"""<html><head><title>Bosch Serie 6 MSM6M974 Fiyatı</title>
<script type="application/ld+json">{json.dumps(HB_LD)}</script></head><body>
<div data-test-id="default-price">8.544,90 TL</div>
<div data-test-id="merchant-name">BakserLTD</div><div data-test-id="price-current-price">8.553,09 TL</div>
<div data-test-id="merchant-name">senalpazar</div><div data-test-id="price-current-price">8.645,00 TL</div>
</body></html>"""
HB_URL = "https://www.hepsiburada.com/bosch-msm6m974-p-HBCV0000CCKL36"


def test_price_parsing():
    assert parse_tr_price("8.544,90 TL") == 8544.90
    assert parse_tr_price("7.076 TL") == 7076
    assert parse_tr_price("₺23.550") == 23550
    assert parse_number("8544.90") == 8544.90
    assert parse_number("7.076") == 7076
    assert parse_number("1.234.567,5") == 1234567.5
    assert parse_number(799) == 799.0


def test_clean_url():
    u = ("https://www.hepsiburada.com/x-p-HB1?magaza=y%C4%B1lmazev&utm_source=akakce"
         "&wt_pc=akakce&adj_t=abc&mwebtoapp=1&v=1.96.9")
    assert clean_url(u) == "https://www.hepsiburada.com/x-p-HB1"
    assert clean_url("https://shop.com/urun?id=5&utm_medium=cpc") == "https://shop.com/urun?id=5"


def test_hepsiburada_reading():
    r = read_page(HB_HTML, HB_URL)
    assert r.ok and "4242005561582" in r.gtins
    prices = sorted(o.price for o in r.offers)
    assert prices == [8544.90, 8553.09, 8645.00]
    assert r.best.price == 8544.90


def test_match_by_gtin_and_code():
    r = read_page(HB_HTML, HB_URL)
    assert match_product(HB_HTML, r, "MSM6M974", "4242005561582")[0]
    ok, why = match_product(HB_HTML, r, "MSM6M974", "4242000000000")  # farklı barkod, kod var
    assert ok and "barkod farklı" in why
    assert not match_product(HB_HTML.replace("MSM6M974", "MSM6M874"), read_page(HB_HTML.replace("MSM6M974", "MSM6M874"), HB_URL), "MSM6M974", "4242000000000")[0]
    assert match_product(HB_HTML, r, "MSM6M974", None)[0]  # barkod yoksa kod


def test_variant_trap():
    html = "<html><title>Mondaine Doppio Solar MLE.41910.LBV Siyah</title><body>23.000 TL</body></html>"
    r = read_page(html, "https://saatci.com/a")
    ok, why = match_product(html, r, "MLE.41910.LDV", None, ["MLE.41910.LBV"])
    assert not ok and "varyant" in why
    generic = "<html><title>Mondaine Doppio Solar MLE.41910 Erkek Kol Saati</title></html>"
    assert not match_product(generic, read_page(generic, "https://x.com"), "MLE.41910.LDV", None)[0]
    good = "<html><title>Mondaine MLE 41910 LDV Doppio</title></html>"
    assert match_product(good, read_page(good, "https://x.com"), "MLE.41910.LDV", None)[0]
    longer = "<html><title>Bosch MSM6M974X özel seri</title></html>"
    assert not match_product(longer, read_page(longer, "https://x.com"), "MSM6M974", None)[0]


def test_foreign_currency_ignored():
    ld = {"@type": "Product", "name": "MLE.41910.LDV",
          "offers": {"@type": "Offer", "price": "379.00", "priceCurrency": "GBP"}}
    html = f'<script type="application/ld+json">{json.dumps(ld)}</script>'
    r = read_page(html, "https://johnlewis.com/x")
    assert not r.currency_ok and not r.ok


def test_out_of_stock():
    ld = {"@type": "Product", "name": "X", "offers": {"@type": "Offer", "price": "100",
          "priceCurrency": "TRY", "availability": "https://schema.org/OutOfStock"}}
    r = read_page(f'<script type="application/ld+json">{json.dumps(ld)}</script>', "https://a.com")
    assert r.offers[0].in_stock is False


def test_alert_needs_two_readings():
    l = {}
    # ilk kayıt iki okumada oturur, alarm yok
    assert decide(l, 7500, "", True, CFG, None, None) is None
    assert decide(l, 7500, "", True, CFG, None, None) is None
    assert l["confirmed_price"] == 7500
    # tek seferlik hatalı 4.000 TL okuması alarm üretmez
    assert decide(l, 4000, "", True, CFG, None, None) is None
    assert needs_recheck(l)
    assert decide(l, 7500, "", True, CFG, None, None) is None  # ikinci okumada düzeldi
    assert l["confirmed_price"] == 7500 and not needs_recheck(l)
    # gerçek düşüş: iki okuma -> alarm
    assert decide(l, 6900, "s", True, CFG, None, None) is None
    ev = decide(l, 6900, "s", True, CFG, None, None)
    assert ev and ev.kind == "dusus" and ev.old == 7500 and ev.new == 6900
    # aynı fiyat için tekrar alarm yok
    assert decide(l, 6900, "s", True, CFG, None, None) is None


def test_small_drop_ignored_and_target():
    l = {"confirmed_price": 7000.0}
    decide(l, 6950, "", True, CFG, None, None)
    assert decide(l, 6950, "", True, CFG, None, None) is None  # %0,7 düşüş
    decide(l, 6480, "", True, CFG, 6500, None)
    ev = decide(l, 6480, "", True, CFG, 6500, None)
    assert ev.kind == "hedef"


def test_out_of_stock_no_alert_and_suspicious():
    l = {"confirmed_price": 7500.0}
    assert decide(l, 4000, "", False, CFG, None, 7400) is None
    decide(l, 4000, "x", True, CFG, None, 7400)
    ev = decide(l, 4000, "x", True, CFG, None, 7400)
    assert ev and ev.suspicious


# ---------------------------------------------------------------- panel veri katmanı
from panel import model as pm


def _state():
    from tracker.store import now_tr
    fresh = now_tr().isoformat(timespec="minutes")
    return {"last_check": fresh, "listings": {
        "a": {"id": "a", "product": "MSM6M974", "url": "https://www.hepsiburada.com/x", "store": "hepsiburada.com",
              "status": "approved", "last_seen": fresh, "confirmed_price": 8544.9,
              "offers": [{"satici": "öne çıkan satıcı", "fiyat": 8544.9, "stokta": True},
                         {"satici": "BakserLTD", "fiyat": 8553.09, "stokta": True}]},
        "b": {"id": "b", "product": "MSM6M974", "url": "https://kucukdukkan.com/bosch", "store": "kucukdukkan.com",
              "status": "approved", "last_seen": fresh,
              "offers": [{"satici": "", "fiyat": 6999.0, "stokta": True}]},
        "c": {"id": "c", "product": "MSM6M974", "url": "https://stoksuz.com/b", "store": "stoksuz.com",
              "status": "approved", "last_seen": fresh, "offers": [{"satici": "", "fiyat": 5000.0, "stokta": False}]},
    }}


def test_panel_comparison_and_exclusion():
    import json as _json
    data = {"urunler": _json.load(open("urunler.json", encoding="utf-8"))["urunler"]}
    p = pm.find_product(data, "MSM6M974")
    rows = pm.comparison(_state(), p)
    assert rows[0].store == "kucukdukkan.com" and rows[0].is_best
    assert any(r.store == "stoksuz.com" and not r.is_best for r in rows)
    s = {x.code: x for x in pm.summaries(_state(), data)}["MSM6M974"]
    assert s.best == 6999.0 and s.stores == 3
    assert pm.toggle_exclusion(p, "https://kucukdukkan.com/bosch", whole_store=True)
    rows = pm.comparison(_state(), p)
    assert [r for r in rows if r.store == "kucukdukkan.com"][0].status == "hariç"
    assert [r for r in rows if r.is_best][0].price == 8544.9
    assert not pm.toggle_exclusion(p, "https://kucukdukkan.com/bosch", whole_store=True)


def test_panel_history_series():
    csv_text = ("zaman,urun,magaza,satici,fiyat,stokta,url\n"
                "2026-12-10T10:00+03:00,MSM6M974,a,,8000,1,https://a\n"
                "2026-12-10T10:00+03:00,MSM6M974,b,,7600,1,https://b\n"
                "2026-12-11T10:00+03:00,MSM6M974,b,,7600,0,https://b\n"
                "2026-12-12T10:00+03:00,MSM6M974,a,,7400,1,https://a\n")
    p = {"model_kodu": "MSM6M974"}
    s = pm.lowest_price_series(csv_text, p, {"listings": {}})
    assert [v for _, v in s] == [7600, 8000, 7400]


def test_sync_exclusion_and_discovery_flow(tmp_path, monkeypatch):
    import tracker.main as m
    st = {"listings": {}, "tg_offset": 0, "search_usage": {"month": "", "count": 0}, "last_summary": "",
          "last_discover": {}}
    products = {"MSM6M974": {"ad": "B", "model_kodu": "MSM6M974", "baglantilar": ["https://kucukdukkan.com/bosch?utm_source=x"],
                             "haric_magazalar": ["kucukdukkan.com"]}}
    m.sync_products(st, products)
    (l,) = st["listings"].values()
    assert l["url"] == "https://kucukdukkan.com/bosch" and l["status"] == "excluded"
    products["MSM6M974"]["haric_magazalar"] = []
    m.sync_products(st, products)
    assert l["status"] == "approved"


def test_new_store_cheaper_alert():
    l = {"cand_price": 6999.0, "cand_count": 1}  # keşifte ilk okuma
    ev = decide(l, 6999.0, "", True, CFG, None, 8544.9, others_min=8544.9)
    assert ev and ev.kind == "yeni" and ev.old == 8544.9
    l2 = {"cand_price": 9000.0, "cand_count": 1}
    assert decide(l2, 9000.0, "", True, CFG, None, 8544.9, others_min=8544.9) is None


def test_home_agent_flow(tmp_path, monkeypatch):
    """403 veren site ev cihazına devredilir; ev okumaları uyarı üretir."""
    import json as _j
    import tracker.main as m
    from tracker.browser import FetchResult
    from tracker import store
    monkeypatch.setattr(m, "HOME_PATH", str(tmp_path / "ev.json"))
    monkeypatch.setattr(store, "HISTORY_PATH", str(tmp_path / "h.csv"))
    monkeypatch.setattr(store, "DATA_DIR", str(tmp_path))
    sent = []
    monkeypatch.setattr(m.tg, "send", lambda text, **k: sent.append(text))
    monkeypatch.setattr(m.time, "sleep", lambda s: None)
    products = {"MSM6M974": {"ad": "Blender", "model_kodu": "MSM6M974", "barkod": "4242005561582"}}
    st = {"listings": {
        "w": {"id": "w", "product": "MSM6M974", "url": "https://kucuk.com/b", "store": "kucuk.com", "status": "approved"},
        "h": {"id": "h", "product": "MSM6M974", "url": "https://www.hepsiburada.com/x", "store": "hepsiburada.com",
              "status": "approved", "confirmed_price": 8544.9, "in_stock": True},
    }, "search_usage": {}, "last_discover": {}}
    monkeypatch.setattr(m, "fetch_pages", lambda urls: {u: FetchResult(u, error="engellendi/hata (HTTP 403)") for u in urls})
    m.run_checks(st, products, {**CFG, "tum_sayfalar_telefondan": False})
    assert st["listings"]["w"]["ev"] is True          # 403 -> ev cihazına
    assert m.is_home({"store": "kucuk.com"}, CFG)     # varsayılan: tüm sayfalar telefondan
    assert not any("veri göndermiyor" in t for t in sent)  # telefon uyarısı artık Telegram'a gitmiyor
    ps = {"ok": True, "error": "", "title": "Bosch MSM6M974", "offers": [{"satici": "x", "fiyat": 7900.0, "stokta": True}],
          "match_ok": True, "match_why": "barkod eşleşti", "currency_ok": True}
    now = m.now_tr().isoformat(timespec="seconds")
    (tmp_path / "ev.json").write_text(_j.dumps({"ajan": {"ts": now}, "okumalar": {"h": {"url": "u", "ts": now, "passes": [ps, ps]}}}))
    sent.clear()
    m.run_checks(st, products, CFG)
    assert any("Fiyat düştü" in t and "7.900,00 TL" in t for t in sent)
    assert not any("yeniden veri gönderiyor" in t for t in sent)
    sent.clear()
    m.run_checks(st, products, CFG)                    # aynı okuma ikinci kez işlenmez
    assert not any("Fiyat düştü" in t for t in sent)


# ---------------------------------------------------------------- akakçe kaynağı
import gzip as _gz
from datetime import datetime as _dt
from tracker import akakce as _ak


def _fx(name):
    return _gz.open(f"tests/fixtures/{name}", "rt", encoding="utf-8").read()


def test_akakce_parse_and_filter():
    d = _ak.parse_product(_fx("akakce_msm6m974.html.gz"))
    assert len(d["offers"]) >= 10
    hb = [o for o in d["offers"] if o["magaza"] == "Hepsiburada" and o["satici"] == "yılmazev"]
    assert hb and hb[0]["fiyat"] == 8544.9 and hb[0]["link"].startswith("https://www.akakce.com/r/?")
    assert d["notification"]["price"] == 4290           # akakçe'nin gönderdiği hatalı uyarı
    now = _dt.fromisoformat("2026-12-12T20:30:00+03:00")
    use = _ak.usable_offers(d["offers"], "MSM6M974", now=now, require_code=False)
    prices = [o["fiyat"] for o in use if o["stokta"]]
    assert min(prices) == 7790                           # 4.290 TL satıcı listesinde yok
    assert not any("Aparat" in o["baslik"] for o in use)  # aksesuar ilanları elendi
    assert 4290 not in prices


def test_akakce_variant_page(monkeypatch):
    page = _fx("akakce_ara_mle41910ldv.html.gz")
    monkeypatch.setattr(_ak, "fetch", lambda url, s=None: (200, page))
    pages = _ak.find_pages("MLE.41910.LDV")
    assert pages and all("lbv" not in p and "lqv" not in p and "-sm-" not in p for p in pages)
    assert "mle-41910-erkek" in pages[0]


def test_akakce_variant_offers():
    offers = [
        {"magaza": "A", "satici": "x", "fiyat": 20000.0, "kargo": 0, "stok": 3, "guncelleme": "2026-12-12T20:00:00+03:00",
         "baslik": "Mondaine Doppio Solar MLE.41910.LBV Siyah", "link": "l"},
        {"magaza": "B", "satici": "y", "fiyat": 21000.0, "kargo": 0, "stok": 2, "guncelleme": "2026-12-12T20:00:00+03:00",
         "baslik": "Mondaine Doppio Solar MLE.41910.LDV Mavi", "link": "l"},
        {"magaza": "C", "satici": "z", "fiyat": 15000.0, "kargo": 0, "stok": 2, "guncelleme": "2026-12-09T20:00:00+03:00",
         "baslik": "Mondaine MLE.41910.LDV", "link": "l"},
    ]
    now = _dt.fromisoformat("2026-12-12T20:30:00+03:00")
    use = _ak.usable_offers(offers, "MLE.41910.LDV", ["MLE.41910.LBV"], now=now)
    assert [o["magaza"] for o in use] == ["B", "C"]
    assert _ak.page_is_exact("https://www.akakce.com/blender/en-ucuz-bosch-serie-6-ergomaster-msm6m974-1600,1.html", "MSM6M974")
    assert not _ak.page_is_exact("https://www.akakce.com/kol-saati/en-ucuz-mondaine-doppio-solar-mle-41910-erkek-fiyati,1.html", "MLE.41910.LDV")
    assert use[1]["stokta"] is False                     # 3 gün önce güncellenmiş: eski


def test_run_akakce_alerts(monkeypatch, tmp_path):
    import tracker.main as m
    from tracker import store
    monkeypatch.setattr(store, "HISTORY_PATH", str(tmp_path / "h.csv"))
    monkeypatch.setattr(store, "DATA_DIR", str(tmp_path))
    sent = []
    monkeypatch.setattr(m.tg, "send", lambda text, **k: sent.append(text))
    page = _fx("akakce_msm6m974.html.gz")
    monkeypatch.setattr(_ak, "fetch", lambda url, s=None: (200, page))
    monkeypatch.setattr(_ak, "STALE_HOURS", 10 ** 6)
    products = {"MSM6M974": {"ad": "Blender", "model_kodu": "MSM6M974",
                             "akakce": "https://www.akakce.com/blender/en-ucuz-bosch-serie-6-ergomaster-msm6m974-fiyati,1.html"}}
    st = {"listings": {}, "search_usage": {}, "last_discover": {}}
    for _ in range(2):
        m.run_akakce(st, products, CFG, [], [])
    ak = [l for l in st["listings"].values() if l.get("source") == "akakce"]
    assert any(l["store"] == "Hepsiburada" and l.get("confirmed_price") == 8544.9 for l in ak)
    assert m.best_listing(st, "MSM6M974")["confirmed_price"] == 7790
    # Beymen ilanı 6.900'e düşsün: iki okumada görülünce uyarı
    page2 = page.replace("&quot;price&quot;:[0,7790]", "&quot;price&quot;:[0,6900]")
    monkeypatch.setattr(_ak, "fetch", lambda url, s=None: (200, page2))
    ev = []
    m.run_akakce(st, products, CFG, [], ev)
    assert not ev
    m.run_akakce(st, products, CFG, [], ev)
    assert len(ev) == 1 and ev[0][2].new == 6900 and ev[0][2].old == 7790


def test_raw_to_pass():
    import tracker.main as m
    raw = {"title": "Bosch Serie 6 MSM6M974 Fiyatı", "ld": [json.dumps(HB_LD)],
           "mn": ["BakserLTD"], "mp": ["8.553,09 TL"], "text": "MSM6M974 8.544,90 TL Sepete ekle"}
    l = {"url": HB_URL, "product": "MSM6M974"}
    ps = m.raw_to_pass(raw, l, {"MSM6M974": {"model_kodu": "MSM6M974", "barkod": "4242005561582"}})
    assert ps["ok"] and ps["match_ok"] and sorted(o["fiyat"] for o in ps["offers"]) == [8544.9, 8553.09]
    assert not m.raw_to_pass({"hata": "HTTP 403"}, l, {})["ok"]


def test_marketplace_search_flow():
    import tracker.main as m
    products = {"MLE.41910.LDV": {"ad": "Saat", "model_kodu": "MLE.41910.LDV"},
                "MSM6M974": {"ad": "Blender", "model_kodu": "MSM6M974"}}
    st = {"listings": {}}
    tasks = m.search_tasks(st, products)
    assert len([t for t in tasks if t["id"].startswith("ara|")]) == 2 * len(m.PAZARYERLERI)
    raw_tr = {"links": [
        ["https://www.trendyol.com/bosch/msm6m974-bosch-uzun-mikser-p-123456?boutiqueId=1", "Bosch MSM6M974 Uzun Mikser"],
        ["https://www.trendyol.com/bosch/msm6m874-blender-p-999", "Bosch MSM6M874"],
        ["https://www.trendyol.com/sr?q=MSM6M974", "ara"],
    ]}
    raw_amz = {"links": [["https://www.amazon.com.tr/Bosch-MSM6M974-ErgoMaster/dp/B0ABCDEF12/ref=sr_1", "Bosch Serie 6"]]}
    raw_hb = {"links": [
        ["https://www.hepsiburada.com/mondaine-doppio-solar-mle-41910-ldv-erkek-kol-saati-p-HBCV0000CDKYM8", "Mondaine"],
        ["https://www.hepsiburada.com/mondaine-doppio-solar-mle-41910-lbv-erkek-kol-saati-p-HBCV0000XXXXX", "Mondaine"],
    ]}
    ts = m.now_tr().isoformat(timespec="seconds")
    readings = {
        "ara|MSM6M974|trendyol": {"ts": ts, "passes": [{"raw": raw_tr}]},
        "ara|MSM6M974|amazon": {"ts": ts, "passes": [{"raw": raw_amz}]},
        "ara|MLE.41910.LDV|hepsiburada": {"ts": ts, "passes": [{"raw": raw_hb}]},
    }
    assert m.process_searches(st, products, readings) == 3
    urls = sorted(l["url"] for l in st["listings"].values())
    assert "https://www.trendyol.com/bosch/msm6m974-bosch-uzun-mikser-p-123456" in urls
    assert "https://www.amazon.com.tr/Bosch-MSM6M974-ErgoMaster/dp/B0ABCDEF12" in urls
    assert not any("lbv" in u or "msm6m874" in u for u in urls)          # yanlış varyant/model alınmaz
    assert m.process_searches(st, products, readings) == 0               # aynı okuma iki kez işlenmez
    assert [t for t in m.search_tasks(st, products) if not t["id"].startswith(("web|", "bing|"))] == []                            # 48 saat yeniden arama yok


def test_search_hb_pm_and_accessory():
    import tracker.main as m
    raw = {"links": [
        ["https://www.hepsiburada.com/msm6m974-bosch-uzun-mikser-pm-HBC0000CCKL35", "Teslimat bilgisi"],
        ["https://www.pttavm.com/uzun-cirpici-aparati-blender-seti-siyah-msm6m974-p-2014696910", "Uzun Çırpıcı Aparatı"],
    ]}
    assert m.links_from_search(raw, "hepsiburada", "MSM6M974") == ["https://www.hepsiburada.com/msm6m974-bosch-uzun-mikser-pm-HBC0000CCKL35"]
    assert m.links_from_search(raw, "pttavm", "MSM6M974") == []
    assert m.search_tokens("MLE.41910.LDV") == ["41910", "mle41910ldv"]


def test_comparison_one_row_per_store_and_alert_only_cheapest():
    from panel import model as pm
    from tracker import main as m
    p = {"model_kodu": "X1", "ad": "x", "hedef_fiyat": 100}
    def L(i, store, price, stok=True):
        return {"id": i, "product": "X1", "store": store, "url": f"https://{store}/{i}", "status": "approved",
                "offers": [{"satici": i, "fiyat": price, "stokta": stok}], "confirmed_price": price,
                "in_stock": stok, "last_seen": __import__("tracker.store", fromlist=["now_tr"]).now_tr().isoformat(timespec="minutes")}
    st = {"listings": {i: L(i, s, pr, sk) for i, s, pr, sk in [
        ("a", "hb.com", 120, True), ("b", "hb.com", 110, True), ("c", "hb.com", 90, False),
        ("d", "ty.com", 130, True)]}}
    rows = pm.comparison(st, p)
    assert [(r.store, r.price) for r in rows] == [("hb.com", 110), ("ty.com", 130)]
    assert len(pm.comparison(st, p, tekil=False)) == 4
    assert m.store_cheapest(st, st["listings"]["b"], 110)
    assert not m.store_cheapest(st, st["listings"]["a"], 120)


def test_kaynak_sources_via_phone():
    from tracker import main as m
    products, cfg = m.load_config()
    st = {"listings": {}}
    st["yon_gorevleri"] = {"yon|abc": {"link": "https://www.akakce.com/r/?pr=1&vd=2&pg=3", "urun": "MSM6M974",
                                       "magaza": "Beymen", "satici": ""}}
    tasks = m.source_tasks(st, products)
    ids = [t["id"] for t in tasks]
    assert "yon|abc" in ids and "kaysf|MSM6M974|cimri" in ids
    readings = {
        "yon|abc": {"ts": "2026-12-13T16:00", "passes": [{"raw": {"url": "https://www.beymen.com/tr/p_bosch-msm6m974_123?utm_source=akakce"}}]},
        "kaysf|MSM6M974|epey": {"ts": "2026-12-13T16:00", "passes": [{"raw": {"git": [
            {"m": "Siteye Git", "at": {"href": "https://www.epey.com/git/999/"}, "a": "https://www.epey.com/git/999/", "kap": "tunahangrup 7.173 TL"}]}}]},
    }
    assert m.process_sources(st, products, readings) == 1
    l = next(iter(st["listings"].values()))
    assert l["url"] == "https://www.beymen.com/tr/p_bosch-msm6m974_123" and l["store"] == "beymen.com"
    assert "yon|abc" not in st["yon_gorevleri"]
    assert any(t["link"] == "https://www.epey.com/git/999/" for t in st["yon_gorevleri"].values())
    # DuckDuckGo sonucundan kaynak sayfası bulma
    st2 = {"listings": {}}
    r = {"kara|MSM6M974|cimri": {"ts": "t", "passes": [{"raw": {"links": [
        ["https://duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.cimri.com%2Fblenderler%2Fen-ucuz-bosch-msm6m974-serie-6-ergomaster-el-blenderi-fiyatlari%2C2590353906&rut=x", "Bosch"]]}}]}}
    m.process_sources(st2, products, r)
    assert st2["kaynak_sayfa"]["MSM6M974"]["cimri"].endswith(",2590353906")


def test_accessory_and_sibling_model_rejected():
    from tracker.okuma import make_pass, sibling_in_title
    p = {"model_kodu": "55OLED810", "ad": "philips 4k 55 ince tv"}
    html = lambda t: f'<html><head><title>{t}</title><script type="application/ld+json">{{"@type":"Product","name":"{t}","offers":{{"@type":"Offer","price":"500","priceCurrency":"TRY","availability":"InStock"}}}}</script></head><body>{t}</body></html>'
    assert not make_pass(html("Philips 55OLED810/12 Tv Kumandası"), "https://x.com/a", p)["match_ok"]
    assert make_pass(html("Philips 55OLED810/12 4K OLED TV"), "https://x.com/a", p)["match_ok"]
    assert sibling_in_title("PHILIPS 77OLED810/12 77 inç", "55OLED810") == "77OLED810"
    assert sibling_in_title("Bosch MSM6M974", "MSM6M974") is None



def test_alert_only_target_or_product_low():
    from tracker import main as m
    from tracker.alerts import Event
    def L(i, store, price):
        from tracker.store import now_tr
        return {"id": i, "product": "X", "store": store, "url": f"https://{store}/{i}", "status": "approved",
                "confirmed_price": price, "in_stock": True, "last_seen": now_tr().isoformat(timespec="minutes")}
    st = {"listings": {"a": L("a", "a.com", 1000), "b": L("b", "b.com", 900)}}
    a = st["listings"]["a"]
    # Hedef yok: ürünün en düşüğünü (900) geçmeyen düşüş uyarı üretmez, geçen üretir
    p = {"ad": "x", "hedef_fiyat": None}
    assert m.alert_blocked(st, a, p, Event("dusus", 1000, 950, "", False))
    assert m.alert_blocked(st, a, p, Event("dusus", 1000, 850, "", False)) is None
    assert m.alert_blocked(st, a, p, Event("stok", None, 850, "", False))
    # Hedef var: yalnızca hedef ve altı
    p = {"ad": "x", "hedef_fiyat": 800}
    assert m.alert_blocked(st, a, p, Event("dusus", 1000, 850, "", False))
    assert m.alert_blocked(st, a, p, Event("hedef", 1000, 790, "", False)) is None


def test_accessory_words_are_whole_words():
    from tracker.akakce import accessory_hit
    assert accessory_hit("Logitech MX Master 4 Şarjlı Kablosuz Mouse") is None      # 'kablosu' ⊄ 'kablosuz'
    assert accessory_hit("Bosch blender, kapaklı hazneli set") is None              # 'kapak' ⊄ 'kapaklı'
    assert accessory_hit("PHILIPS 55OLED810 TV KUMANDASI") == "kumandası"
    assert accessory_hit("Logitech MX Master 4 Şarj Kablosu") == "şarj kablosu"
    assert accessory_hit("Casio A700W uyumlu KAYIŞI") in ("uyumlu", "kayışı")
    assert accessory_hit("TV kumandası", own_name="Philips kumanda") == "kumandası"
    assert accessory_hit("Philips kumanda", own_name="Philips kumanda") is None


def test_multi_product_page_and_not_for_sale():
    from tracker.okuma import make_pass
    p = {"model_kodu": "A700W-1ADF", "ad": "casio"}
    ld = lambda n, pr: '<script type="application/ld+json">{"@type":"Product","name":"%s","offers":{"@type":"Offer","price":"%s","priceCurrency":"TRY","availability":"InStock"}}</script>' % (n, pr)
    # Kaldırılmış ürün sayfası: başka ürünlerin önerileri var, asıl ürün yok
    html = "<html><head><title>Casio A700W-1ADF Erkek Kol Saati</title>" + ld("Casio MTP-1302", "1175") + ld("Casio F-91W", "599.90") + "</head><body>Benzer ürünler</body></html>"
    ps = make_pass(html, "https://www.hepsiburada.com/x", p)
    assert not ps["offers"] and not ps["ok"]
    # Asıl ürün önerilerle birlikteyse yalnızca o alınır
    html2 = "<html><head><title>Casio A700W-1ADF</title>" + ld("Casio A700W-1ADF Erkek Kol Saati", "2856") + ld("Casio F-91W", "599.90") + "</head><body>Casio A700W-1ADF</body></html>"
    ps2 = make_pass(html2, "https://x.com/y", p)
    assert [o["fiyat"] for o in ps2["offers"]] == [2856.0] and ps2["match_ok"]
    # Satışta değil yazısı
    html3 = "<html><head><title>Casio A700W-1ADF</title>" + ld("Casio A700W-1ADF", "1175") + "</head><body>Casio A700W-1ADF Bu ürün satışta değil</body></html>"
    ps3 = make_pass(html3, "https://x.com/y", p)
    assert ps3.get("satista_degil") and not ps3["offers"]



def test_price_must_be_visible_variants_ignored():
    """Trendyol: yapısal veride başka renk/model çeşitlerinin fiyatları var; ekranda 7.919 TL yazıyor."""
    from tracker.okuma import make_pass
    p = {"model_kodu": "910-007562", "ad": "Logitech MX Master 4"}
    ld = ('<script type="application/ld+json">{"@type":"ProductGroup","name":"MX Master 4 Koyu Gri 910-007562",'
          '"hasVariant":[{"@type":"Product","name":"MX Master 4 Açık Gri - 910-007563","offers":{"@type":"Offer","price":"5779","priceCurrency":"TRY"}},'
          '{"@type":"Product","name":"MX Master 4 Mac 910-007576","offers":{"@type":"Offer","price":"5739","priceCurrency":"TRY"}}]}</script>')
    html = ("<html><head><title>logitech MX Master 4 Koyu Gri 910-007562 - Fiyatı</title>" + ld + "</head><body>"
            "MX Master 4 Koyu Gri 910-007562 Peşin Fiyatına 6 Taksit 6x 1.319,83 TL 350 TL ve Üzeri Kargo Bedava "
            "7.919 TL Kargo Bedava Sepete Ekle</body></html>")
    ps = make_pass(html, "https://www.trendyol.com/x-p-1", p)
    assert ps["ok"] and [o["fiyat"] for o in ps["offers"]] == [7919.0]


def test_failed_or_stale_listing_not_cheapest():
    st = _state()
    st["listings"]["b"]["fail_count"] = 1           # son okuma başarısız -> 6999 artık geçerli değil
    import json as _json
    p = pm.find_product({"urunler": _json.load(open("urunler.json", encoding="utf-8"))["urunler"]}, "MSM6M974")
    rows = pm.comparison(st, p)
    best = [r for r in rows if r.is_best][0]
    assert best.store == "hepsiburada.com"
    st["listings"]["b"]["fail_count"] = 0
    st["listings"]["b"]["last_seen"] = "2026-12-01T10:00+03:00"   # çok eski
    best = [r for r in pm.comparison(st, p) if r.is_best][0]
    assert best.store == "hepsiburada.com"


def test_out_of_stock_pages_give_no_price():
    """Amazon: 'Şu anda mevcut değil' + öneri listesinde başka saatin fiyatı -> fiyat YOK.
    PttAVM: başlığın hemen yanında 'Stok Tükendi' -> fiyat YOK.
    Trendyol ayakkabı: 'tükendi' yalnızca uzakta (beden listesinde) -> ürün satışta sayılır."""
    import tracker.main as m
    p = {"A700W-1ADF": {"model_kodu": "A700W-1ADF", "ad": "Casio"}}
    l = {"url": "https://www.amazon.com.tr/dp/B07T2VXZPJ", "product": "A700W-1ADF", "store": "amazon.com.tr"}
    amz = {"title": "Casio A700W-1ADF Kol Saati : Amazon.com.tr: Moda", "ld": [],
           "text": "Casio A700W-1ADF Kol Saati 4,6 (222) Şu anda mevcut değil. Bu ürünün tekrar stoklara girip "
                   "girmeyeceğini bilmiyoruz. Müşteriler bu ürünleri de görüntüledi Casio B650 Kol Saati 2.206,00TL"}
    ps = m.raw_to_pass(amz, l, p)
    assert ps.get("satista_degil") and not ps["offers"]
    ptt = {"title": "Casio A700W-1ADF Erkek Kol Saati - PttAVM", "ld": [],
           "text": "Casio A700W-1ADF Erkek Kol Saati Stok Tükendi Casio Ürünleri gör 3.527,10 TL"}
    ps = m.raw_to_pass(ptt, {**l, "url": "https://www.pttavm.com/x-p-1", "store": "pttavm.com"}, p)
    assert ps.get("satista_degil")
    ok = {"title": "Casio A700W-1ADF Kol Saati", "ld": [],
          "text": "Casio A700W-1ADF Kol Saati 2.856,00 TL Sepete Ekle " + "x" * 1500 + " Beden 44 tükendi"}
    ps = m.raw_to_pass(ok, {**l, "url": "https://www.idefix.com/x-p-1", "store": "idefix.com"}, p)
    assert not ps.get("satista_degil") and [o["fiyat"] for o in ps["offers"]] == [2856.0]


def test_broken_jsonld_and_price_formats():
    """Beymen: yapısal veride metin içinde satır sonu; Sinerji: sonda ';' ve '₺ 6.945,12' + taksit
    '769,75 TL * 12 aya'; Ucuzbudur: '5,950 TL'; Amazon: '6.368,50 TL 6.368 , 50TL'."""
    from tracker.prices import loose_json, visible_prices, read_page
    assert loose_json('{"@type":"Product","name":"a\nb","offers":{"price":"7499.00"}}')["offers"]["price"] == "7499.00"
    assert loose_json('{"@type":"Product","offers":{"price":"6945.12"}}\n    };')["offers"]["price"] == "6945.12"
    vp = [p for p, _, _ in visible_prices("SKU : 910-007562 ₺ 6.945,12 769,75 TL * 12 aya varan 6x 1.319,83 TL 5,950 TL")]
    assert vp == [6945.12, 5950.0]
    amz = ("<html><head><title>Logitech MX Master 4</title></head><body>Logitech MX Master 4 "
           "6.368,50 TL 6.368 , 50TL 6 aya varan taksit Müşteriler bu ürünleri de görüntüledi 2.206,00TL 2.206,00TL</body></html>")
    r = read_page(amz, "https://www.amazon.com.tr/dp/B0FHHS787D")
    assert [o.price for o in r.offers] == [6368.5]


def test_split_codes_and_name_search():
    """Tissot kodu T1514221135100 mağazalarda T151.422.11.351.00 yazılır; ad ile de aranır."""
    import tracker.main as m
    from tracker.prices import code_regex
    rx = code_regex("T1514221135100")
    assert rx.search("TISSOT PRC 100 SOLAR T151.422.11.351.00 39MM")
    assert not rx.search("T151.422.11.351.001")
    p = {"T1514221135100": {"ad": "tissot prc 100 solar 39mm", "model_kodu": "T1514221135100"}}
    tasks = m.search_tasks({"listings": {}}, p)
    assert any(t["id"].startswith("aran|") and "tissot" in t["url"] for t in tasks)
    raw = {"links": [["https://www.trendyol.com/tissot/prc-100-solar-39-mm-erkek-kol-saati-p-555", "Tissot PRC 100 Solar 39mm"],
                     ["https://www.trendyol.com/tissot/seastar-p-777", "Tissot Seastar 1000"]]}
    ts = m.now_tr().isoformat(timespec="seconds")
    st = {"listings": {}}
    assert m.process_searches(st, p, {"aran|T1514221135100|trendyol": {"ts": ts, "passes": [{"raw": raw}]}}) == 1
    assert next(iter(st["listings"].values()))["source"] == "ad ile arama"


def test_name_search_rejects_other_colors():
    import tracker.main as m
    p = {"T151.422.11.351.00": {"ad": "tissot prc 100 solar", "model_kodu": "T151.422.11.351.00"}}
    raw = {"links": [
        ["https://www.n11.com/urun/tissot-prc-100-solar-erkek-kol-saati-t1514221109100-gri-151135112", "Tissot Prc 100 Solar T151.422.11.091.00"],
        ["https://www.n11.com/urun/tissot-prc100-solar-bayan-kol-saati-t1518221135100-gri-151135017", "Tissot Prc100 Solar Bayan T151.822.11.351.00"],
        ["https://www.n11.com/urun/tissot-prc-100-solar-t1514221135100-151135999", "Tissot PRC 100 Solar T151.422.11.351.00"],
    ]}
    assert m.links_by_name(raw, "n11", p["T151.422.11.351.00"]) == ["https://www.n11.com/urun/tissot-prc-100-solar-t1514221135100-151135999"]
    tasks = m.search_tasks({"listings": {}}, p)
    assert any(t["id"].startswith("arak|") and "T1514221135100" in t["url"] for t in tasks)


def test_web_search_finds_own_site_shops():
    import tracker.main as m
    p = {"T151.422.11.351.00": {"ad": "tissot prc 100 solar", "model_kodu": "T151.422.11.351.00"}}
    raw = {"links": [
        ["https://duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.gunduzsaat.com.tr%2Ftissot-t151-422-11-351-00&rut=x", "Tissot T151.422.11.351.00 - Gündüz Saat"],
        ["https://duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.akakce.com%2Farama%2F%3Fq%3DT1514221135100", "T1514221135100 Fiyatları"],
        ["https://duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.saatci.com%2Ftissot-t151-422-11-091-00", "Tissot T151.422.11.091.00"],
    ]}
    assert m.links_from_web(raw, p["T151.422.11.351.00"]) == ["https://www.gunduzsaat.com.tr/tissot-t151-422-11-351-00"]
    ts = m.now_tr().isoformat(timespec="seconds"); st = {"listings": {}}
    assert m.process_searches(st, p, {"web|T151.422.11.351.00": {"ts": ts, "passes": [{"raw": raw}]}}) == 1


def test_bing_results_decoded():
    import base64, tracker.main as m
    target = "https://www.tissotwatches.com/tr-tr/t1514221135100.html"
    enc = base64.urlsafe_b64encode(target.encode()).decode().rstrip("=")
    raw = {"links": [[f"https://www.bing.com/ck/a?!&&p=abc&u=a1{enc}&ntb=1", "PRC 100 Solar T151.422.11.351.00 | Tissot"],
                     ["https://www.bing.com/search?q=x", "Görseller"]]}
    p = {"T151.422.11.351.00": {"ad": "tissot solar", "model_kodu": "T151.422.11.351.00"}}
    assert m.links_from_web(raw, p["T151.422.11.351.00"]) == [target]
    ts = m.now_tr().isoformat(timespec="seconds"); st = {"listings": {}}
    assert m.process_searches(st, p, {"bing|T151.422.11.351.00": {"ts": ts, "passes": [{"raw": raw}]}}) == 1
    tasks = m.search_tasks({"listings": {}}, p)
    assert {"web|T151.422.11.351.00", "bing|T151.422.11.351.00"} <= {t["id"] for t in tasks}


def test_codeless_product_by_title_words():
    """Kodu olmayan ürün (Leaf Two tıraş makinesi): ad sözcüklerinin hepsi ilan başlığında olmalı."""
    import tracker.main as m
    from tracker.okuma import make_pass
    from tracker.prices import code_regex
    code = "~LEAF TWO"
    rx = code_regex(code)
    assert rx.search("THE LEAF TWO DOUBLE BLADE RAZOR") and rx.search("TWO BLADE LEAF RAZOR")
    assert not rx.search("THE LEAF THORN RAZOR")
    p = {"model_kodu": code, "ad": "Leaf Two"}
    ld = '<script type="application/ld+json">{"@type":"Product","name":"%s","offers":{"@type":"Offer","price":"4250","priceCurrency":"TRY","availability":"InStock"}}</script>'
    ok = f"<html><head><title>The Leaf Two Tıraş Makinesi Krom</title>{ld % 'The Leaf Two'}</head><body>The Leaf Two 4.250 TL Sepete Ekle</body></html>"
    assert make_pass(ok, "https://x.com/leaf-two", p)["match_ok"]
    bad = f"<html><head><title>Leaf Thorn Tıraş Makinesi</title>{ld % 'Leaf Thorn'}</head><body>Leaf Thorn 4.250 TL Sepete Ekle. Benzer: Leaf Two</body></html>"
    assert not make_pass(bad, "https://x.com/leaf-thorn", p)["match_ok"]
    tasks = m.search_tasks({"listings": {}}, {code: p})
    ids = {t["id"].split("|")[0] for t in tasks}
    assert "ara" in ids and "arak" not in ids and "aran" not in ids
    assert any("leaf%20two" in t["url"] for t in tasks if t["id"].startswith("ara|"))


def test_availability_and_image():
    import tracker.main as m
    p = {"model_kodu": "X1", "ad": "x"}
    st = {"listings": {}, "ev_arama": {}, "ev_arama_islenen": {}}
    assert m.availability(st, p, None)[0] == "araniyor"
    st["ev_arama"]["X1"] = "t"; st["ev_arama_islenen"].update({"web|X1": "t", "bing|X1": "t"})
    assert m.availability(st, p, None) == ("turkiyede_yok", "Türkiye'de satışı bulunmuyor")
    st["listings"]["a"] = {"product": "X1", "status": "approved", "home_ts": "t", "match": "ürün satışta değil ('tükendi')",
                           "url": "u1", "image": "https://img/x1.jpg"}
    assert m.availability(st, p, None)[0] == "stokta_yok"
    # Birden çok ürüne çıkan görsel (site logosu) kullanılmaz
    st["listings"]["b"] = {"product": "Y", "status": "approved", "url": "u2", "image": "https://img/logo.png"}
    st["listings"]["c"] = {"product": "X1", "status": "approved", "url": "u3", "image": "https://img/logo.png"}
    assert m.product_image(st, p, None) == "https://img/x1.jpg"
    assert m.image_of({"ld": ['{"@type":"Product","image":["https://a/b.jpg"]}']}) == "https://a/b.jpg"
