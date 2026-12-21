"""Sayfaları gerçek bir tarayıcıda (Chromium) açıp tam yüklenmiş HTML'i döndürür."""
from __future__ import annotations

import asyncio
import random
import time

UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
)
BLOCK_TYPES = {"image", "media", "font"}
BLOCKED_HINTS = ("captcha", "access denied", "erişim engellendi", "robot olmadığınızı", "just a moment")


class FetchResult:
    def __init__(self, url, html="", status=0, error=""):
        self.url, self.html, self.status, self.error = url, html, status, error

    @property
    def ok(self):
        return bool(self.html) and not self.error


async def _fetch_one(context, url, sem, wait_ms):
    async with sem:
        page = await context.new_page()
        try:
            await page.route(
                "**/*",
                lambda route: route.abort()
                if route.request.resource_type in BLOCK_TYPES
                else route.continue_(),
            )
            resp = await page.goto(url, wait_until="domcontentloaded", timeout=45000)
            status = resp.status if resp else 0
            try:
                await page.wait_for_load_state("networkidle", timeout=15000)
            except Exception:
                pass
            await page.wait_for_timeout(wait_ms)
            html = await page.content()
            low = html[:20000].lower()
            if status >= 400 or any(h in low for h in BLOCKED_HINTS) and len(html) < 60000:
                return FetchResult(url, html, status, f"engellendi/hata (HTTP {status})")
            return FetchResult(url, html, status)
        except Exception as e:  # zaman aşımı, ağ hatası
            return FetchResult(url, error=f"{type(e).__name__}: {str(e)[:120]}")
        finally:
            await page.close()
            await asyncio.sleep(random.uniform(0.5, 1.5))


async def _fetch_all(urls, concurrency, wait_ms):
    from playwright.async_api import async_playwright

    async with async_playwright() as p:
        browser = await p.chromium.launch(headless=True)
        context = await browser.new_context(
            user_agent=UA,
            locale="tr-TR",
            timezone_id="Europe/Istanbul",
            viewport={"width": 1366, "height": 900},
            extra_http_headers={"Accept-Language": "tr-TR,tr;q=0.9,en;q=0.6"},
        )
        sem = asyncio.Semaphore(concurrency)
        try:
            results = await asyncio.gather(*[_fetch_one(context, u, sem, wait_ms) for u in urls],
                                           return_exceptions=True)
        finally:
            try:
                await browser.close()
            except Exception:
                pass
        out = {}
        for u, r in zip(urls, results):
            out[u] = r if isinstance(r, FetchResult) else FetchResult(u, error=f"{type(r).__name__}: {str(r)[:120]}")
        return out


def _fetch_plain(urls: list[str]) -> dict[str, FetchResult]:
    """Tarayıcı açılamazsa yedek yol: sayfaları düz HTTP isteğiyle okur (JavaScript çalışmaz,
    ama fiyatı HTML'de hazır veren mağazaların çoğu yine okunur)."""
    import requests
    sess = requests.Session()
    sess.headers.update({"User-Agent": UA, "Accept-Language": "tr-TR,tr;q=0.9,en;q=0.6",
                         "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"})
    out = {}
    for u in urls:
        try:
            r = sess.get(u, timeout=30)
            html = r.text
            low = html[:20000].lower()
            if r.status_code >= 400 or any(h in low for h in BLOCKED_HINTS) and len(html) < 60000:
                out[u] = FetchResult(u, html, r.status_code, f"engellendi/hata (HTTP {r.status_code})")
            else:
                out[u] = FetchResult(u, html, r.status_code)
        except Exception as e:
            out[u] = FetchResult(u, error=f"{type(e).__name__}: {str(e)[:120]}")
        time.sleep(random.uniform(0.5, 1.5))
    return out


def fetch_pages(urls: list[str], concurrency: int = 4, wait_ms: int = 2500) -> dict[str, FetchResult]:
    """Her adres için mutlaka bir sonuç döndürür; hiçbir durumda hata fırlatmaz.
    Önce gerçek tarayıcı denenir; tarayıcı kurulamamış ya da açılamıyorsa düz HTTP'ye geçilir."""
    urls = list(dict.fromkeys(u for u in urls if u))
    if not urls:
        return {}
    try:
        out = asyncio.run(_fetch_all(urls, concurrency, wait_ms))
    except Exception as e:
        print(f"[uyarı] tarayıcı açılamadı ({type(e).__name__}: {str(e)[:150]}); düz HTTP ile okunuyor")
        try:
            out = _fetch_plain(urls)
        except Exception as e2:
            out = {}
            print(f"[uyarı] düz HTTP okuması da başarısız: {e2}")
    for u in urls:
        if u not in out:
            out[u] = FetchResult(u, error="okunamadı")
    return out
