"""Fiyat karşılaştırma sitelerinin GitHub'dan okunabilirliğini dener; sayfaları data/test/ içine kaydeder."""
import asyncio, os, re
import requests

URLS = {
    "cimri": "https://www.cimri.com/blenderler/en-ucuz-bosch-msm6m974-serie-6-ergomaster-el-blenderi-fiyatlari,2590353906",
    "epey_urun": "https://www.epey.com/blender/bosch-serie-6-msm6m974.html",
    "epey_ara": "https://www.epey.com/ara/MSM6M974",
    "akakce_ara": "https://www.akakce.com/arama/?q=MSM6M974",
    "cimri_ara": "https://www.cimri.com/arama?q=MSM6M974",
    "mediamarkt": "https://www.mediamarkt.com.tr/tr/product/_bosch-msm6m974-serie-6-ergomaster-1600-w-el-blender-seti-siyah-173897523.html",
}
os.makedirs("data/test", exist_ok=True)


def info(html):
    tl = re.findall(r"\d{1,3}(?:\.\d{3})+(?:,\d{2})?\s*TL", html)
    return f"uzunluk={len(html)} TL_sayisi={len(tl)} ornek={tl[:4]}"


print("== requests ==")
for k, u in URLS.items():
    try:
        r = requests.get(u, timeout=30, headers={"Accept-Language": "tr-TR,tr;q=0.9"})
        print(f"{k:12} HTTP {r.status_code} {info(r.text)}")
    except Exception as e:
        print(f"{k:12} HATA {e}")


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
                html = await pg.content()
                open(f"data/test/{k}.html", "w", encoding="utf-8").write(html)
                print(f"{k:12} HTTP {r.status if r else 0} {info(html)} url={pg.url[:90]}")
            except Exception as e:
                print(f"{k:12} HATA {e}")
            await pg.close()
        await b.close()

print("== tarayıcı ==")
asyncio.run(pw())
# v2
