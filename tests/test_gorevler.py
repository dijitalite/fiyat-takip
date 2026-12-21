"""Telefon görev listesi: ürün başına sınır, doğrulama öncelikli, yönlendirmeler günde bir."""
import tracker.main as m

CFG = {"onay_okuma_sayisi": 2}
PRODUCTS = {"K1": {"ad": "Ürün", "model_kodu": "K1"}}
OLD = "2026-01-01T10:00:00+03:00"


def _l(i, **kw):
    base = {"id": f"l{i}", "product": "K1", "url": f"https://www.hepsiburada.com/u{i}", "store": f"magaza{i}.com",
            "status": "approved", "ev": True}
    base.update(kw)
    return base


def test_urun_basina_sinir_ve_oncelik(monkeypatch):
    monkeypatch.setattr(m, "search_tasks", lambda st, p: [])
    monkeypatch.setattr(m, "source_tasks", lambda st, p: [])
    ls = {}
    for i in range(20):                       # 20 farklı mağazada fiyatlı ilan
        ls[f"l{i}"] = _l(i, confirmed_price=1000 + i, in_stock=True, offers=[1], home_ts=OLD)
    for i in range(20, 26):                   # 6 hiç okunmamış sayfa
        ls[f"l{i}"] = _l(i, added=f"2026-12-0{i - 19}")
    ls["l30"] = _l(30, confirmed_price=2000, cand_price=900, cand_count=1, in_stock=True, offers=[1], home_ts=OLD)
    st = {"listings": ls, "erisim_testi_bitti": True}
    t = m.order_home_tasks(st, PRODUCTS, CFG)
    assert t[0]["id"] == "l30" and t[0]["tekrar"] is True          # doğrulama bekleyen en başta
    price = [x for x in t if not x.get("tekrar")]
    assert len(price) == m.URUN_EN_UCUZ + m.URUN_YENI + m.URUN_DONGU   # 12 sınırı
    assert [x["id"] for x in price[:6]] == [f"l{i}" for i in range(6)]  # en ucuz 6 mağaza
    assert {x["id"] for x in price[6:9]} == {"l20", "l21", "l22"}       # en eski 3 yeni sayfa


def test_basarisiz_yonlendirme_her_turda_denenmez(monkeypatch):
    now = m.now_tr().isoformat(timespec="seconds")
    monkeypatch.setattr(m, "search_tasks", lambda st, p: [])
    monkeypatch.setattr(m, "source_tasks", lambda st, p: [
        {"id": "yon|a", "url": "u", "urun": "K1", "magaza": "x"},
        {"id": "yon|b", "url": "u", "urun": "K1", "magaza": "x"}])
    st = {"listings": {}, "erisim_testi_bitti": True, "yon_deneme": {"yon|a": now}}
    ids = [x["id"] for x in m.order_home_tasks(st, PRODUCTS, {**CFG, "tum_sayfalar_telefondan": True})]
    assert "yon|a" not in ids and "yon|b" in ids
