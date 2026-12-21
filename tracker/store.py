"""Durum (state.json) ve fiyat geçmişi (history.csv) — depoda dosya olarak tutulur."""
from __future__ import annotations

import csv
import hashlib
import json
import os
from datetime import datetime, timezone, timedelta

DATA_DIR = os.environ.get("TRACKER_DATA", "data")
STATE_PATH = os.path.join(DATA_DIR, "state.json")
HISTORY_PATH = os.path.join(DATA_DIR, "history.csv")
TR = timezone(timedelta(hours=3))

HISTORY_FIELDS = ["zaman", "urun", "magaza", "satici", "fiyat", "stokta", "url"]


def now_tr() -> datetime:
    return datetime.now(TR)


def listing_id(url: str) -> str:
    return hashlib.sha1(url.encode()).hexdigest()[:10]


def _from_git_history(path: str) -> dict | None:
    """state.json bozuksa depo geçmişindeki son sağlam sürümü bulur."""
    import subprocess
    try:
        out = subprocess.run(["git", "log", "-n", "30", "--format=%H", "--", path],
                             capture_output=True, text=True, timeout=30).stdout.split()
        for h in out:
            r = subprocess.run(["git", "show", f"{h}:{path}"], capture_output=True, text=True, timeout=30)
            try:
                st = json.loads(r.stdout)
            except ValueError:
                continue
            if isinstance(st, dict):
                print(f"[uyarı] state.json bozuktu, {h[:7]} sürümünden devam ediliyor")
                return st
    except Exception as e:
        print(f"[uyarı] depo geçmişi okunamadı: {e}")
    return None


def load_state() -> dict:
    """Durumu okur. state.json bozuksa depo geçmişindeki son sağlam sürüm, o da yoksa boş durum kullanılır."""
    st = {}
    if os.path.exists(STATE_PATH):
        try:
            with open(STATE_PATH, encoding="utf-8") as f:
                st = json.load(f)
        except Exception as e:
            print(f"[uyarı] state.json okunamadı: {e}")
            st = _from_git_history(STATE_PATH) or {}
    if not isinstance(st, dict):
        st = {}
    st.setdefault("listings", {})
    st.setdefault("tg_offset", 0)
    st.setdefault("search_usage", {"month": "", "count": 0})
    st.setdefault("last_summary", "")
    st.setdefault("last_discover", {})
    return st


def save_state(st: dict) -> None:
    os.makedirs(DATA_DIR, exist_ok=True)
    tmp = STATE_PATH + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(st, f, ensure_ascii=False, indent=1, sort_keys=True, default=str)
    os.replace(tmp, STATE_PATH)


def append_history(rows: list[dict]) -> None:
    if not rows:
        return
    os.makedirs(DATA_DIR, exist_ok=True)
    new = not os.path.exists(HISTORY_PATH)
    with open(HISTORY_PATH, "a", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=HISTORY_FIELDS)
        if new:
            w.writeheader()
        for r in rows:
            w.writerow({k: r.get(k, "") for k in HISTORY_FIELDS})
