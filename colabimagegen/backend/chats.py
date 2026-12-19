"""Saved chats: Chat-tab conversations kept on the server, so they can be listed, reopened and continued later
from the web app or the phone (like sessions). Kept in chats.json through jsonstore.JsonList."""
import time

MAX_MESSAGES = 2000
MAX_CHARS = 20000          # per message
MAX_TOTAL = 2_000_000      # per chat
CHAR_FIELDS = ("id", "name", "persona", "scenario", "greeting", "userName")


def clean(body, old=None):
    """The record to store from a POST/PUT body {title?, mode, character?, model?, messages}; ValueError if wrong.
    `old` (the saved record when updating) keeps its id and created time."""
    mode = "plain" if body.get("mode") == "plain" else "roleplay"
    msgs = []
    for m in body.get("messages") or []:
        if not isinstance(m, dict) or m.get("role") not in ("user", "assistant"):
            continue
        msgs.append({"role": m["role"], "content": str(m.get("content") or "")[:MAX_CHARS]})
    if not msgs:
        raise ValueError("The chat is empty: say something first.")
    if len(msgs) > MAX_MESSAGES:
        raise ValueError(f"A saved chat can hold up to {MAX_MESSAGES} messages.")
    if sum(len(m["content"]) for m in msgs) > MAX_TOTAL:
        raise ValueError("This chat is too long to save.")
    char = None
    if mode == "roleplay":
        c = body.get("character") if isinstance(body.get("character"), dict) else {}
        char = {k: str(c.get(k) or "")[:4000] for k in CHAR_FIELDS}
        if not char["name"].strip():
            raise ValueError("A role-play chat needs its character.")
    title = " ".join(str(body.get("title") or "").split())[:80] or default_title(mode, char, msgs)
    now = time.time()
    rec = {"title": title, "mode": mode, "character": char, "model": str(body.get("model") or "")[:80] or None,
           "messages": msgs, "created": (old or {}).get("created") or now, "updated": now}
    if old:
        rec["id"] = old["id"]
    return rec


def default_title(mode, char, msgs):
    first = next((m["content"] for m in msgs if m["role"] == "user" and m["content"].strip()), "")
    words = " ".join(first.split())
    short = words[:48].rsplit(" ", 1)[0] + "…" if len(words) > 48 else words
    if mode == "roleplay" and char:
        return f"{char['name']}: {short}" if short else char["name"]
    return short or "Chat"


def summary(rec):
    """The list view of a saved chat (no messages)."""
    return {"id": rec["id"], "title": rec["title"], "mode": rec["mode"],
            "character": (rec.get("character") or {}).get("name"), "model": rec.get("model"),
            "count": len(rec.get("messages") or []), "created": rec.get("created"), "updated": rec.get("updated")}
