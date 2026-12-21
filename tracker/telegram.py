"""Telegram bot: mesaj, onay butonları ve gelen yanıtlar."""
from __future__ import annotations

import os
import re
import time

import requests

TOKEN = os.environ.get("TELEGRAM_TOKEN", "")
CHAT_ID = os.environ.get("TELEGRAM_CHAT_ID", "")
API = f"https://api.telegram.org/bot{TOKEN}"


def enabled() -> bool:
    return bool(TOKEN and CHAT_ID)


def _call(method: str, **payload):
    """Telegram API çağrısı. Geçici hatalarda (ağ, zaman aşımı, 429, 5xx) birkaç kez yeniden dener."""
    if not enabled():
        print(f"[telegram kapalı] {method}: {payload.get('text', '')[:200]}")
        return None
    for deneme in range(4):
        try:
            r = requests.post(f"{API}/{method}", json=payload, timeout=20)
            try:
                data = r.json()
            except ValueError:
                data = {"ok": False, "error_code": r.status_code, "description": r.text[:200]}
            if data.get("ok"):
                return data.get("result")
            code = data.get("error_code") or r.status_code
            if code == 429 or (isinstance(code, int) and code >= 500):
                bekle = (data.get("parameters") or {}).get("retry_after") or 3 * (deneme + 1)
                print(f"[telegram geçici hata {code}] {method}: {bekle} sn sonra yeniden denenecek")
                time.sleep(min(float(bekle), 30))
                continue
            print(f"[telegram hata] {method}: {data}")
            return {"_hata": data}  # kalıcı hata (ör. biçim): yeniden denemek işe yaramaz
        except Exception as e:
            print(f"[telegram bağlantı hatası] {method}: {e}")
            time.sleep(3 * (deneme + 1))
    return None


def send(text: str, buttons: list[list[tuple[str, str]]] | None = None, silent: bool = False):
    payload = {
        "chat_id": CHAT_ID,
        "text": text[:4000],
        "parse_mode": "HTML",
        "disable_web_page_preview": True,
        "disable_notification": silent,
    }
    if buttons:
        payload["reply_markup"] = {
            "inline_keyboard": [[{"text": t, "callback_data": d} for t, d in row] for row in buttons]
        }
    res = _call("sendMessage", **payload)
    if isinstance(res, dict) and "_hata" in res:
        # HTML biçimi reddedildiyse uyarı kaybolmasın: etiketsiz düz metin olarak gönder
        payload.pop("parse_mode", None)
        payload["text"] = re.sub(r"<[^>]+>", "", text)[:4000]
        res = _call("sendMessage", **payload)
    if not res or (isinstance(res, dict) and "_hata" in res):
        return None
    return res.get("message_id") or True


def edit(message_id: int, text: str):
    _call("editMessageText", chat_id=CHAT_ID, message_id=message_id, text=text[:4000],
          parse_mode="HTML", disable_web_page_preview=True)


def answer_callback(callback_id: str, text: str = ""):
    _call("answerCallbackQuery", callback_query_id=callback_id, text=text)


def get_updates(offset: int) -> list[dict]:
    res = _call("getUpdates", offset=offset, timeout=0, allowed_updates=["message", "callback_query"])
    return res if isinstance(res, list) else []


def is_owner(update: dict) -> bool:
    """Yalnızca senin sohbetinden gelen komutlar dikkate alınır."""
    if "callback_query" in update:
        chat = update["callback_query"].get("message", {}).get("chat", {})
    else:
        chat = update.get("message", {}).get("chat", {})
    return str(chat.get("id")) == str(CHAT_ID)
