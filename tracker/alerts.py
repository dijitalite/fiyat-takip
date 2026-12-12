"""Alarm kararı: bir okuma sonrası uyarı gönderilmeli mi?

Kurallar:
- Stokta olmayan ilan alarm üretmez.
- Yeni fiyat, art arda `onay_okuma_sayisi` okumada aynı görülmeden geçerli sayılmaz.
  (Aynı çalıştırma içinde 60 sn sonra ikinci okuma yapılır; böylece gecikme kısa kalır.)
- Küçük düşüşler (< min_dusus_yuzde) bildirilmez; hedef fiyatın altına inmek her zaman bildirilir.
- Diğer mağazaların ortancasından çok ucuzsa "şüpheli" etiketi eklenir.
"""
from __future__ import annotations

from dataclasses import dataclass
from statistics import median

SAME_TOL = 0.005  # %0,5 içindeki farklar "aynı fiyat" sayılır


@dataclass
class Event:
    kind: str          # "dusus" | "hedef" | "stok" | "yeni"
    old: float | None
    new: float
    seller: str
    suspicious: bool = False


def _same(a: float | None, b: float | None) -> bool:
    return a is not None and b is not None and abs(a - b) <= max(a, b) * SAME_TOL


def market_median(prices: list[float]) -> float | None:
    prices = [p for p in prices if p]
    return median(prices) if len(prices) >= 2 else None


def decide(lst: dict, price: float, seller: str, in_stock: bool, cfg: dict,
           target: float | None, others_median: float | None,
           others_min: float | None = None) -> Event | None:
    """others_min: diğer mağazalardaki en düşük geçerli fiyat. Yeni eklenen bir mağaza
    bundan ucuzsa "yeni" uyarısı üretilir."""
    need = int(cfg.get("onay_okuma_sayisi", 2))
    min_drop = float(cfg.get("min_dusus_yuzde", 3))
    susp = float(cfg.get("supheli_dusus_yuzde", 30))

    was_out = lst.get("in_stock") is False
    lst["in_stock"] = in_stock
    if not in_stock:
        lst["cand_price"], lst["cand_count"] = None, 0
        return None

    def suspicious(p):
        return bool(others_median and p < others_median * (1 - susp / 100))

    conf = lst.get("confirmed_price")

    # Fiyat değişmedi
    if _same(conf, price):
        lst["cand_price"], lst["cand_count"] = None, 0
        lst["confirmed_seller"] = seller
        if was_out and target and price <= target and not _same(lst.get("last_alert_price"), price):
            lst["last_alert_price"] = price
            return Event("stok", None, price, seller, suspicious(price))
        return None

    # Yeni bir fiyat: onay sayacı
    if _same(lst.get("cand_price"), price):
        lst["cand_count"] = int(lst.get("cand_count") or 0) + 1
    else:
        lst["cand_price"], lst["cand_count"] = price, 1
    if lst["cand_count"] < need:
        return None

    # Onaylandı
    lst["confirmed_price"], lst["confirmed_seller"] = price, seller
    lst["cand_price"], lst["cand_count"] = None, 0

    if _same(lst.get("last_alert_price"), price):
        return None

    if conf is None:  # ilk kayıt: hedefin altındaysa ya da en ucuzdan ucuzsa haber ver
        if target and price <= target:
            lst["last_alert_price"] = price
            return Event("hedef", None, price, seller, suspicious(price))
        if others_min and price < others_min and not _same(price, others_min):
            lst["last_alert_price"] = price
            return Event("yeni", others_min, price, seller, suspicious(price))
        return None

    if price < conf:
        drop = (conf - price) / conf * 100
        crossed = bool(target and price <= target)
        if drop >= min_drop or crossed:
            lst["last_alert_price"] = price
            return Event("hedef" if crossed else "dusus", conf, price, seller, suspicious(price))
    return None


def needs_recheck(lst: dict) -> bool:
    """Bu çalıştırmada onay bekleyen bir düşüş var mı?"""
    conf, cand = lst.get("confirmed_price"), lst.get("cand_price")
    return cand is not None and (conf is None or cand < conf)
