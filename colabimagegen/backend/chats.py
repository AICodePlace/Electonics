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


def parse_txt(text, model_names=(), title=None):
    """A chat saved as .txt by ImageGen ("Chat with <them>", a date line, an optional "Scenario: …", then
    "<speaker>:" lines each followed by the message) -> the body for clean(). A chat with a model name (or
    "Model") is a plain chat; any other name is a role play with that character. A role play's first message,
    when the character speaks before you do, becomes the character's first message. ValueError if unreadable."""
    lines = str(text or "").replace("\r\n", "\n").replace("\r", "\n").split("\n")
    while lines and not lines[0].strip():
        lines.pop(0)
    if not lines or not lines[0].startswith("Chat with "):
        raise ValueError('This is not a chat saved from ImageGen (it should start with "Chat with …").')
    them = lines[0][len("Chat with "):].strip()
    model = None
    if len(lines) > 1 and " · " in lines[1]:
        model = lines[1].split(" · ", 1)[1].strip() or None
    body = lines[2:]
    scenario = ""
    i = 0
    while i < len(body) and not body[i].strip():
        i += 1
    if i < len(body) and body[i].startswith("Scenario: "):
        scenario = body[i][len("Scenario: "):].strip()
        i += 1
        while i < len(body) and body[i].strip() and not body[i].rstrip().endswith(":"):
            scenario += "\n" + body[i]
            i += 1
    # Speakers: lines that are only "<name>:"; them is known, the other one is you.
    labels = [ln[:-1].strip() for ln in body[i:] if ln.rstrip().endswith(":") and 0 < len(ln.rstrip()) <= 41
              and ":" not in ln.rstrip()[:-1]]
    others = [n for n in labels if n != them]
    me = others[0] if others else "You"
    msgs, role, buf = [], None, []

    def flush():
        if role:
            content = "\n".join(buf).strip()
            if content:
                msgs.append({"role": role, "content": content})

    for ln in body[i:]:
        s = ln.rstrip()
        if s in (them + ":", me + ":"):
            flush()
            role, buf = ("assistant" if s == them + ":" else "user"), []
        elif role:
            buf.append(ln)
    flush()
    if not msgs:
        raise ValueError("No messages found in this file.")
    plain = them == "Model" or them in set(model_names)
    out = {"mode": "plain" if plain else "roleplay", "model": model or (them if plain and them != "Model" else None),
           "messages": msgs, "title": title or None}
    if not plain:
        greeting = ""
        if msgs[0]["role"] == "assistant":
            greeting = msgs.pop(0)["content"]
            if not msgs:
                raise ValueError("No messages found in this file.")
        out["character"] = {"name": them, "persona": "", "scenario": scenario, "greeting": greeting,
                            "userName": me if me != "You" else "You"}
    return out
