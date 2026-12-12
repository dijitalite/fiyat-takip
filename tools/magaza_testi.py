"""Mağazaların kendi arama sayfalarının GitHub'dan okunabilirliğini dener (gizleme yok)."""
import asyncio, re
import requests

Q = "MSM6M974"
URLS = {
    "trendyol": f"https://www.trendyol.com/sr?q={Q}",
    "amazon": f"https://www.amazon.com.tr/s?k={Q}",
    "n11": f"https://www.n11.com/arama?q={Q}",
    "pttavm": f"https://www.pttavm.com/arama?q={Q}",
    "idefix": f"https://www.idefix.com/arama?q={Q}",
    "teknosa": f"https://www.teknosa.com/arama/?s={Q}",
    "vatan": f"https://www.vatanbilgisayar.com/arama/{Q}/",
    "beymen": f"https://www.beymen.com/tr/search?q={Q}",
    "koctas": f"https://www.koctas.com.tr/search?q={Q}",
    "bosch_tr": "https://www.bosch-home.com.tr/urun-listesi/kucuk-ev-aletleri/el-blenderlari",
}


def info(t):
    return f"uzunluk={len(t)} kod={'VAR' if Q.lower() in t.lower() else 'yok'} TL={len(re.findall(r'TL|₺', t))}"


print("== basit istek ==", flush=True)
for k, u in URLS.items():
    try:
        r = requests.get(u, timeout=30, headers={"Accept-Language": "tr-TR,tr;q=0.9"})
        print(f"{k:10} HTTP {r.status_code} {info(r.text)}", flush=True)
    except Exception as e:
        print(f"{k:10} HATA {type(e).__name__}", flush=True)


async def pw():
    from playwright.async_api import async_playwright
    async with async_playwright() as p:
        b = await p.chromium.launch()
        c = await b.new_context(locale="tr-TR")
        for k, u in URLS.items():
            pg = await c.new_page()
            try:
                r = await pg.goto(u, wait_until="domcontentloaded", timeout=45000)
                await pg.wait_for_timeout(4000)
                print(f"{k:10} HTTP {r.status if r else 0} {info(await pg.content())}", flush=True)
            except Exception as e:
                print(f"{k:10} HATA {type(e).__name__}", flush=True)
            await pg.close()
        await b.close()

print("== tarayıcı ==", flush=True)
asyncio.run(pw())
