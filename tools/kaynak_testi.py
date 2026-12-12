"""Fiyat karşılaştırma sitelerinin GitHub'dan okunabilirliğini dener; sayfaları data/test/ içine kaydeder."""
import asyncio, os, re
import requests

URLS = {
    "akakce_urun": "https://www.akakce.com/blender/en-ucuz-bosch-serie-6-ergomaster-msm6m974-1600-w-el-seti-fiyati,1320811476.html",
    "akakce_ara_saat": "https://www.akakce.com/arama/?q=MLE.41910.LDV",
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
# v3
