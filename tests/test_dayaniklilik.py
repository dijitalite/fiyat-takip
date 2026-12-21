"""Dayanıklılık testleri: tek bir mağazada, üründe ya da serviste çıkan hata turun geri kalanını,
özellikle fiyat uyarılarını durdurmamalı."""
import json

import pytest

import tracker.main as m
from tracker import browser, store
from tracker import telegram as tgmod
from tracker.browser import FetchResult
from tracker.guvenlik import HATALAR

CFG = {"onay_okuma_sayisi": 2, "min_dusus_yuzde": 3, "supheli_dusus_yuzde": 30}
PRODUCTS = {"MSM6M974": {"ad": "Blender", "model_kodu": "MSM6M974", "barkod": "4242005561582"}}
GOOD = {"ok": True, "error": "", "title": "Bosch MSM6M974", "offers": [{"satici": "x", "fiyat": 7900.0, "stokta": True}],
        "match_ok": True, "match_why": "barkod eşleşti", "currency_ok": True}


@pytest.fixture
def env(tmp_path, monkeypatch):
    monkeypatch.setattr(m, "HOME_PATH", str(tmp_path / "ev.json"))
    monkeypatch.setattr(store, "HISTORY_PATH", str(tmp_path / "h.csv"))
    monkeypatch.setattr(store, "STATE_PATH", str(tmp_path / "state.json"))
    monkeypatch.setattr(store, "DATA_DIR", str(tmp_path))
    monkeypatch.setattr(m.time, "sleep", lambda s: None)
    monkeypatch.setattr(m, "fetch_pages", lambda urls: {})
    HATALAR.clear()
    sent = []
    monkeypatch.setattr(m.tg, "send", lambda text, **k: sent.append(text) or 1)
    return tmp_path, sent


def _two_home_listings():
    return {"listings": {
        "bozuk": {"id": "bozuk", "product": "MSM6M974", "url": "https://www.hepsiburada.com/a",
                  "store": "hepsiburada.com", "status": "approved", "confirmed_price": 8544.9, "in_stock": True},
        "saglam": {"id": "saglam", "product": "MSM6M974", "url": "https://www.trendyol.com/b",
                   "store": "trendyol.com", "status": "approved", "confirmed_price": 8544.9, "in_stock": True},
    }, "search_usage": {}, "last_discover": {}}


def test_bozuk_okuma_diger_magazayi_ve_uyariyi_durdurmaz(env):
    tmp, sent = env
    st = _two_home_listings()
    now = m.now_tr().isoformat(timespec="seconds")
    readings = {
        "bozuk": {"ts": now, "passes": [{"beklenmeyen": "yapı"}]},          # KeyError üretir
        "saglam": {"ts": now, "passes": [GOOD, GOOD]},
        "ara|MSM6M974|bilinmeyen": {"ts": now, "passes": "liste değil"},   # arama okuması da bozuk
    }
    (tmp / "ev.json").write_text(json.dumps({"ajan": {"ts": now}, "okumalar": readings}))
    m.run_checks(st, PRODUCTS, CFG)
    assert any("Fiyat düştü" in t and "7.900,00 TL" in t for t in sent)
    assert any("ev okuması bozuk" in h for h in HATALAR)
    assert st.get("last_check")                     # tur sonuna kadar gitti


def test_tarayici_acilamazsa_duz_http(monkeypatch):
    async def patla(*a, **k):
        raise RuntimeError("Executable doesn't exist")
    monkeypatch.setattr(browser, "_fetch_all", patla)
    monkeypatch.setattr(browser, "_fetch_plain", lambda urls: {u: FetchResult(u, "<html>ok</html>", 200) for u in urls})
    out = browser.fetch_pages(["https://a.com/1", "https://b.com/2"])
    assert all(r.ok for r in out.values()) and len(out) == 2


def test_tarayici_ve_http_ikisi_de_cokerse_yine_sonuc_doner(monkeypatch):
    async def patla(*a, **k):
        raise RuntimeError("x")
    def patla2(urls):
        raise OSError("ağ yok")
    monkeypatch.setattr(browser, "_fetch_all", patla)
    monkeypatch.setattr(browser, "_fetch_plain", patla2)
    out = browser.fetch_pages(["https://a.com/1"])
    assert not out["https://a.com/1"].ok             # hata fırlatmaz, her adres için sonuç verir


def test_telegram_ulasilamazsa_uyari_kuyruga_alinir_ve_sonra_gider(env, monkeypatch):
    tmp, sent = env
    monkeypatch.setattr(m.tg, "enabled", lambda: True)
    monkeypatch.setattr(m.tg, "send", lambda text, **k: None)      # Telegram çökmüş
    st = {"listings": {}}
    assert m.deliver(st, "🔻 Fiyat düştü X") is False
    assert len(st["bekleyen_uyarilar"]) == 1
    got = []
    monkeypatch.setattr(m.tg, "send", lambda text, **k: got.append(text) or 1)
    m.flush_pending(st)
    assert got and "Fiyat düştü X" in got[0] and "Gecikmeli" in got[0]
    assert st["bekleyen_uyarilar"] == []


def test_eski_bekleyen_uyari_atilir(env, monkeypatch):
    st = {"bekleyen_uyarilar": [{"ts": "2020-01-01T10:00", "metin": "eski"}]}
    got = []
    monkeypatch.setattr(m.tg, "send", lambda text, **k: got.append(text) or 1)
    m.flush_pending(st)
    assert not got and st["bekleyen_uyarilar"] == []


def test_telegram_bicim_hatasinda_duz_metin_gonderir(monkeypatch):
    calls = []

    def fake(method, **p):
        calls.append(p)
        if p.get("parse_mode"):
            return {"_hata": {"error_code": 400, "description": "can't parse entities"}}
        return {"message_id": 5}
    monkeypatch.setattr(tgmod, "_call", fake)
    assert tgmod.send("<b>Fiyat</b> < 5 TL") == 5
    assert "parse_mode" not in calls[-1] and "<b>" not in calls[-1]["text"]


def test_bozuk_urun_dosyasinda_son_gecerli_liste(env, monkeypatch):
    st = {"son_gecerli_urunler": {"urunler": PRODUCTS, "ayarlar": CFG}}
    monkeypatch.setattr(m, "load_config", lambda: (_ for _ in ()).throw(ValueError("yarım JSON")))
    products, cfg = m.load_products_safely(st)
    assert "MSM6M974" in products and cfg == CFG


def test_bozuk_state_dosyasi_programi_durdurmaz(env):
    tmp, _ = env
    (tmp / "state.json").write_text("{bozuk")
    st = store.load_state()
    assert st["listings"] == {}


def test_main_her_asama_coksede_durum_kaydedilir(env, monkeypatch):
    tmp, _ = env
    def patla(*a, **k):
        raise RuntimeError("beklenmedik")
    monkeypatch.setattr(m, "load_config", lambda: (PRODUCTS, CFG))
    for name in ("process_updates", "run_kaynak", "run_checks", "run_discovery"):
        monkeypatch.setattr(m, name, patla)
    monkeypatch.setattr(m.sys, "argv", ["x", "check"])
    m.main()                                         # hata fırlatmadan biter
    saved = json.loads((tmp / "state.json").read_text())
    assert len(saved["saglik"]["son_tur_hatalari"]) == 4
