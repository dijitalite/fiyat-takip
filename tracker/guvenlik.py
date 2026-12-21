"""Hata yalıtımı: bir mağazada, üründe ya da aşamada çıkan hata turun geri kalanını durdurmaz.

Kullanım:
    with korumali(f"mağaza okuması {url}"):
        ...   # burada çıkan hata yazılır, program bir sonraki işle devam eder
"""
from __future__ import annotations

import traceback

# Bu çalıştırmada yakalanan hatalar (state.json'daki "saglik" bölümüne yazılır)
HATALAR: list[str] = []


class korumali:
    def __init__(self, ne: str):
        self.ne = ne

    def __enter__(self):
        return self

    def __exit__(self, tip, hata, iz):
        if tip is None:
            return False
        if issubclass(tip, (KeyboardInterrupt, SystemExit)):
            return False
        mesaj = f"{self.ne}: {tip.__name__}: {str(hata)[:200]}"
        print(f"[hata yakalandı, devam ediliyor] {mesaj}")
        traceback.print_exception(tip, hata, iz, limit=4)
        HATALAR.append(mesaj[:300])
        return True  # hatayı yut: döngü bir sonraki öğeyle sürer
