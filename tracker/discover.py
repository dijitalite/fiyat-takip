"""Yeni mağaza bulma: model kodu ve barkodla web araması (Brave Search API, Türkiye)."""
from __future__ import annotations

import os
import time

import requests

from .prices import clean_url, domain_of

BRAVE_KEY = os.environ.get("BRAVE_API_KEY", "")

# Fiyat kaynağı olarak kullanılmayan alan adları (karşılaştırma siteleri, sosyal medya, forumlar)
IGNORE_DOMAINS = {
    "akakce.com", "cimri.com", "epey.com", "google.com", "google.com.tr", "youtube.com",
    "facebook.com", "instagram.com", "twitter.com", "x.com", "tiktok.com", "pinterest.com",
    "sahibinden.com", "eksisozluk.com", "donanimhaber.com", "sikayetvar.com", "wikipedia.org",
    "reddit.com", "amazon.com", "ebay.com", "ebay.de", "aliexpress.com", "yandex.com",
    "bosch-home.com.tr", "mondaine.com",  # üretici tanıtım sayfaları (satış yoksa elenecek zaten)
}


def _ignored(url: str) -> bool:
    d = domain_of(url)
    return any(d == x or d.endswith("." + x) for x in IGNORE_DOMAINS)


def brave_search(query: str, count: int = 20) -> list[str]:
    if not BRAVE_KEY:
        print("[arama kapalı] BRAVE_API_KEY tanımlı değil")
        return []
    r = requests.get(
        "https://api.search.brave.com/res/v1/web/search",
        params={"q": query, "country": "TR", "search_lang": "tr", "count": count},
        headers={"X-Subscription-Token": BRAVE_KEY, "Accept": "application/json"},
        timeout=30,
    )
    if r.status_code != 200:
        print(f"[arama hata] {r.status_code} {r.text[:200]}")
        return []
    return [res["url"] for res in r.json().get("web", {}).get("results", []) if res.get("url")]


def queries_for(product: dict) -> list[str]:
    code = product["model_kodu"]
    qs = [f'"{code}"', f'{code} fiyat']
    if product.get("barkod"):
        qs.append(f'"{product["barkod"]}"')
    return qs


def find_candidate_urls(product: dict, known_urls: set[str], usage: dict, monthly_cap: int) -> tuple[list[str], int]:
    """Döner: (yeni aday bağlantılar, yapılan arama sayısı)."""
    found, used = [], 0
    for q in queries_for(product):
        if usage["count"] + used >= monthly_cap:
            print("[arama] aylık sınıra ulaşıldı")
            break
        try:
            urls = brave_search(q)
        except Exception as e:  # tek aramanın ağ hatası diğer aramaları durdurmasın
            print(f"[arama hata] {q}: {e}")
            urls = []
        used += 1
        for u in urls:
            cu = clean_url(u)
            if cu in known_urls or _ignored(cu) or cu in found:
                continue
            found.append(cu)
        time.sleep(1.2)  # hız sınırına takılmamak için
    return found, used
