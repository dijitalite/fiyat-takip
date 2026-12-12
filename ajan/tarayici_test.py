"""Termux'taki Chromium ile Hepsiburada sayfasının açılıp açılmadığını dener.
Kullanım:  python ajan/tarayici_test.py"""
import re
import shutil
import subprocess

URL = "https://www.hepsiburada.com/bosch-serie-6-el-blenderi-ergomaster-1600-w-paslanmaz-celik-msm6m974-p-HBCV0000CCKL36"

exe = next((shutil.which(n) for n in ("chromium-browser", "chromium") if shutil.which(n)), None)
if not exe:
    print("Chromium bulunamadı. Önce:  pkg install -y x11-repo  ve  pkg install -y chromium")
    raise SystemExit(1)
print(f"Tarayıcı: {exe}\nSayfa açılıyor (30-60 sn sürebilir)...")
try:
    out = subprocess.run([exe, "--headless", "--no-sandbox", "--disable-gpu", "--virtual-time-budget=15000",
                          "--dump-dom", URL], capture_output=True, text=True, timeout=120).stdout
except subprocess.TimeoutExpired:
    print("SONUÇ: zaman aşımı")
    raise SystemExit(1)
price = re.search(r'"price"\s*:\s*"?([\d.]+)', out)
if price:
    print(f"SONUÇ: BAŞARILI. Fiyat okundu: {price.group(1)} TL")
elif "Access Denied" in out or "403" in out[:3000]:
    print("SONUÇ: Hepsiburada tarayıcıyı da engelledi.")
else:
    print(f"SONUÇ: fiyat bulunamadı (sayfa uzunluğu {len(out)}).")
    print(re.sub(r"\s+", " ", re.sub(r"<[^>]+>", " ", out))[:300])
