"""Telegram bot: mesaj, onay butonları ve gelen yanıtlar."""
from __future__ import annotations

import os

import requests

TOKEN = os.environ.get("TELEGRAM_TOKEN", "")
CHAT_ID = os.environ.get("TELEGRAM_CHAT_ID", "")
API = f"https://api.telegram.org/bot{TOKEN}"


def enabled() -> bool:
    return bool(TOKEN and CHAT_ID)


def _call(method: str, **payload):
    if not enabled():
        print(f"[telegram kapalı] {method}: {payload.get('text', '')[:200]}")
        return None
    try:
        r = requests.post(f"{API}/{method}", json=payload, timeout=20)
        data = r.json()
        if not data.get("ok"):
            print(f"[telegram hata] {method}: {data}")
            return None
        return data.get("result")
    except Exception as e:
        print(f"[telegram hata] {method}: {e}")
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
    return res.get("message_id") if res else None


def edit(message_id: int, text: str):
    _call("editMessageText", chat_id=CHAT_ID, message_id=message_id, text=text[:4000],
          parse_mode="HTML", disable_web_page_preview=True)


def answer_callback(callback_id: str, text: str = ""):
    _call("answerCallbackQuery", callback_query_id=callback_id, text=text)


def get_updates(offset: int) -> list[dict]:
    res = _call("getUpdates", offset=offset, timeout=0, allowed_updates=["message", "callback_query"])
    return res or []


def is_owner(update: dict) -> bool:
    """Yalnızca senin sohbetinden gelen komutlar dikkate alınır."""
    if "callback_query" in update:
        chat = update["callback_query"].get("message", {}).get("chat", {})
    else:
        chat = update.get("message", {}).get("chat", {})
    return str(chat.get("id")) == str(CHAT_ID)
