"""Fiyat Takip — ev ajanı (Android telefonda Termux içinde çalışır).

Asıl görevi ZAMANLAYICI olmak: GitHub'ın kendi zamanlayıcısı saatlerce gecikebildiği için
ajan belirli aralıklarla GitHub'daki fiyat kontrolünü başlatır.

İsteğe bağlı (products.yaml -> ayarlar -> ev_ajani: true) ek görev:
- GitHub'dan izlenen ürünleri ve mağazaları alır.
- Veri merkezlerini engelleyen sitelerin (Hepsiburada, Trendyol, Amazon, n11...) sayfalarını
  senin ev internetinden, normal bir tarayıcı gibi ve seyrek aralıklarla açar.
- Okuduğu fiyatları GitHub'daki data/ev_okumalar.json dosyasına yazar.
- Bir fiyat değiştiyse 60 sn sonra sayfayı yeniden okur (doğrulama) ve GitHub'daki kontrolü
  hemen başlatır; Telegram uyarısını GitHub gönderir.

Kullanım (Termux'ta, depo klasöründe):
    python ajan/ev_ajani.py kurulum   # bir kez: kullanıcı adı, depo, erişim anahtarı
    python ajan/ev_ajani.py test      # bağlantıyı ve bir sayfayı dener
    python ajan/ev_ajani.py calis     # sürekli çalışır
    python ajan/ev_ajani.py aralik 10 # kontrol aralığını değiştirir (dakika)
"""
from __future__ import annotations

import json
import os
import platform
import random
import sys
import time
from datetime import datetime, timedelta, timezone

import requests
import yaml

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from panel.github_api import GitHub  # noqa: E402
from tracker.alerts import SAME_TOL  # noqa: E402
from tracker.main import HOME_PATH, is_home  # noqa: E402
from tracker.okuma import best_offer, error_pass, make_pass  # noqa: E402

CONF = os.path.expanduser("~/.fiyat_ajan.json")
TR = timezone(timedelta(hours=3))
HEADERS = {
    "User-Agent": ("Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 "
                   "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"),
    "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
    "Accept-Language": "tr-TR,tr;q=0.9,en;q=0.6",
}


def now() -> str:
    return datetime.now(TR).isoformat(timespec="seconds")


def log(msg: str) -> None:
    print(f"[{datetime.now(TR):%d.%m %H:%M:%S}] {msg}", flush=True)


def load_conf() -> dict:
    if not os.path.exists(CONF):
        print("Önce kurulum yap:  python ajan/ev_ajani.py kurulum")
        sys.exit(1)
    with open(CONF, encoding="utf-8") as f:
        return json.load(f)


def setup() -> None:
    print("Fiyat Takip ev ajanı kurulumu\n")
    owner = input("GitHub kullanıcı adı [dijitalite]: ").strip() or "dijitalite"
    repo = input("Depo adı [fiyat-takip]: ").strip() or "fiyat-takip"
    token = input("Erişim anahtarı (token): ").strip()
    aralik = input("Kaç dakikada bir kontrol etsin? [10]: ").strip() or "10"
    with open(CONF, "w", encoding="utf-8") as f:
        json.dump({"owner": owner, "repo": repo, "token": token, "aralik_dk": int(aralik)}, f)
    os.chmod(CONF, 0o600)
    print(f"\nKaydedildi: {CONF}\nŞimdi dene:  python ajan/ev_ajani.py test")


# ------------------------------------------------------------------ okuma

def fetch(session: requests.Session, url: str) -> tuple[int, str, str]:
    try:
        r = session.get(url, headers=HEADERS, timeout=40)
        r.encoding = r.encoding or "utf-8"
        if r.status_code >= 400:
            return r.status_code, "", f"HTTP {r.status_code}"
        return r.status_code, r.text, ""
    except requests.RequestException as e:
        return 0, "", f"{type(e).__name__}"


def read_once(session, l, product) -> dict:
    status, html, err = fetch(session, l["url"])
    if err:
        return error_pass(err)
    return make_pass(html, l["url"], product)


def changed(l: dict, ps: dict) -> bool:
    """Fiyat, bilinen geçerli fiyattan farklı mı? (Doğrulama okuması gerekir mi?)"""
    if not ps["ok"] or not ps["match_ok"]:
        return False
    b = best_offer(ps["offers"])
    if not b or not b["stokta"]:
        return False
    conf = l.get("confirmed_price")
    return conf is None or abs(conf - b["fiyat"]) > max(conf, b["fiyat"]) * SAME_TOL


def cycle(gh: GitHub, session: requests.Session) -> None:
    products_raw = gh.read("products.yaml")
    state_raw = gh.read("data/state.json")
    cfgfile = yaml.safe_load(products_raw or "") or {}
    products = {p["model_kodu"]: p for p in cfgfile.get("urunler") or [] if p.get("model_kodu")}
    cfg = cfgfile.get("ayarlar") or {}
    state = json.loads(state_raw) if state_raw else {"listings": {}}

    targets = [l for l in state.get("listings", {}).values()
               if l.get("status") == "approved" and l.get("product") in products and is_home(l, cfg)]
    if not cfg.get("ev_ajani_termux"):
        targets = []  # sayfaları telefon uygulaması okuyor; Termux yalnızca zamanlayıcı

    readings, wake = {}, False
    for i, l in enumerate(targets):
        if i:
            time.sleep(random.uniform(4, 9))  # siteyi yormamak için aralıklı
        p = products[l["product"]]
        ps = read_once(session, l, p)
        passes = [ps]
        if changed(l, ps):
            log(f"{l['store']}: fiyat değişmiş görünüyor, 60 sn sonra doğrulanacak")
            time.sleep(60)
            passes.append(read_once(session, l, p))
            wake = True
        b = best_offer(ps["offers"]) if ps["ok"] else None
        log(f"{p['ad'][:30]:30} {l['store']:20} "
            + (f"{b['fiyat']:>10,.2f} TL {'stokta' if b['stokta'] else 'STOK YOK'}" if b else ps["error"] or ps["match_why"]))
        readings[l["id"]] = {"url": l["url"], "ts": now(), "passes": passes}

    if readings:
        doc = {"ajan": {"ts": now(), "cihaz": platform.platform()[:60], "okunan": len(readings)},
               "okumalar": readings}
        gh.write(HOME_PATH, json.dumps(doc, ensure_ascii=False, indent=1), f"ev ajanı: {len(readings)} okuma")
    # Zamanlayıcı görevi: GitHub'daki fiyat kontrolünü başlat (önceki hâlâ sürüyorsa sıraya girer)
    try:
        run = gh.latest_run()
        if run and run.get("status") in ("queued", "in_progress") and not wake:
            log("GitHub'da kontrol zaten sürüyor, bu tur atlandı")
        else:
            gh.dispatch("check")
            log("GitHub'da fiyat kontrolü başlatıldı")
    except Exception as e:
        log(f"Kontrol başlatılamadı: {e}")


# ------------------------------------------------------------------ komutlar

def test() -> None:
    c = load_conf()
    gh = GitHub(c["owner"], c["repo"], c["token"])
    print("1) GitHub bağlantısı...", end=" ")
    try:
        gh.read("products.yaml")
        gh.latest_run()
        print("tamam")
    except Exception as e:
        print(f"HATA: {e}")
        return
    print("2) Kontrol başlatma izni...", end=" ")
    try:
        gh.dispatch("check")
        print("tamam (GitHub'da bir kontrol başlatıldı)")
    except Exception as e:
        print(f"HATA: {e}")
        return
    print("\nHer şey tamamsa sürekli çalıştır:  python ajan/ev_ajani.py calis")
    return
    print("2) Hepsiburada erişimi...", end=" ")
    s = requests.Session()
    status, html, err = fetch(s, "https://www.hepsiburada.com/")
    print("tamam (HTTP 200)" if not err else f"SORUN: {err}")
    state = json.loads(gh.read("data/state.json") or "{}")
    prods = {p["model_kodu"]: p for p in (yaml.safe_load(gh.read("products.yaml") or "") or {}).get("urunler", [])}
    for l in (state.get("listings") or {}).values():
        if "hepsiburada" in l.get("store", "") and l.get("product") in prods:
            ps = read_once(s, l, prods[l["product"]])
            b = best_offer(ps["offers"]) if ps["ok"] else None
            print(f"3) Örnek ürün sayfası: {prods[l['product']]['ad']}")
            print(f"   fiyat: {b['fiyat']:,.2f} TL, {'stokta' if b['stokta'] else 'stok yok'}, {ps['match_why']}"
                  if b else f"   okunamadı: {ps['error'] or ps['match_why']}")
            break
    print("\nHer şey tamamsa sürekli çalıştır:  python ajan/ev_ajani.py calis")


def run_forever() -> None:
    c = load_conf()
    gh = GitHub(c["owner"], c["repo"], c["token"])
    s = requests.Session()
    interval = max(5, int(c.get("aralik_dk", 10)))
    log(f"Ev ajanı başladı. {interval} dakikada bir kontrol edecek. Durdurmak için Ctrl+C.")
    while True:
        try:
            cycle(gh, s)
        except Exception as e:
            log(f"Hata (bir sonraki turda yeniden denenecek): {e}")
        time.sleep(interval * 60 + random.uniform(-30, 30))


def set_interval() -> None:
    c = load_conf()
    c["aralik_dk"] = max(5, int(sys.argv[2])) if len(sys.argv) > 2 else 10
    with open(CONF, "w", encoding="utf-8") as f:
        json.dump(c, f)
    print(f"Kontrol aralığı: {c['aralik_dk']} dakika")


if __name__ == "__main__":
    cmd = sys.argv[1] if len(sys.argv) > 1 else "calis"
    if cmd == "aralik":
        set_interval()
        sys.exit(0)
    {"kurulum": setup, "test": test, "calis": run_forever,
     "tek": lambda: cycle(GitHub(**{k: load_conf()[k] for k in ("owner", "repo", "token")}), requests.Session())
     }.get(cmd, run_forever)()
