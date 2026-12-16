"""Rules the owner can tune from the app: extra words for each word rule, and extra instructions for Prompt AI
(per mode) and for the story writer.

Each word rule has built-in words (a regex in the code) that cannot be removed: they keep minors, non-consent,
relatives and sex mixed with gore out of everything the app makes. The owner can only add words to a rule,
and edit or remove the words they added. Words are matched as whole words, case ignored; a trailing * matches
any ending ("stab*" -> stab, stabs, stabbing)."""
import json
import os
import re
import threading
from pathlib import Path

DATA = Path(os.environ.get("IMGGEN_DATA", "~/.local/share/colabimggen")).expanduser()
FILE = DATA / "rules.json"

LISTS = {
    "minors": ("Minors", "Anything about people under 21 is refused everywhere: prompts, ideas, stories, search."),
    "nonconsent": ("Non-consent", "Refused with sexual content: in Sex, BDSM and God modes, prompts and stories."),
    "violence": ("Violence and gore", "Never mixed with sexual content. In God mode an idea with these words is "
                                      "treated as horror."),
    "family": ("Relatives", "Refused in stories: characters who have sex are never related."),
    "sexual": ("Sexual words", "Refused in Horror mode, and never mixed with violence."),
    "search": ("Search filter", "Search results whose title, tags or text contain these are hidden "
                                "(real people, characters, school themes...)."),
}
TEXTS = {
    "sex": "Prompt AI · Sex mode", "bdsm": "Prompt AI · BDSM mode", "horror": "Prompt AI · Horror mode",
    "god": "Prompt AI · God mode", "story": "Story writer",
}

_lock = threading.Lock()
_cache = {"mtime": None, "data": None, "res": {}}


def _empty():
    return {"lists": {k: [] for k in LISTS}, "texts": {k: "" for k in TEXTS}}


def load():
    """The saved rules (extra words and texts), cached until the file changes."""
    with _lock:
        try:
            mtime = FILE.stat().st_mtime
        except OSError:
            mtime = None
        if _cache["data"] is None or mtime != _cache["mtime"]:
            data = _empty()
            if mtime is not None:
                try:
                    raw = json.loads(FILE.read_text())
                    for k in LISTS:
                        data["lists"][k] = clean_words(raw.get("lists", {}).get(k, []))
                    for k in TEXTS:
                        data["texts"][k] = str(raw.get("texts", {}).get(k) or "")[:4000]
                except (OSError, ValueError):
                    pass
            _cache.update(mtime=mtime, data=data, res={})
        return _cache["data"]


def save(lists=None, texts=None):
    data = json.loads(json.dumps(load()))
    for k, words in (lists or {}).items():
        if k in LISTS:
            data["lists"][k] = clean_words(words)
    for k, t in (texts or {}).items():
        if k in TEXTS:
            data["texts"][k] = str(t or "").strip()[:4000]
    DATA.mkdir(parents=True, exist_ok=True)
    tmp = FILE.with_suffix(".tmp")
    tmp.write_text(json.dumps(data, indent=1))
    tmp.replace(FILE)
    with _lock:
        _cache["mtime"] = None
    return load()


def clean_words(words):
    out = []
    for w in words if isinstance(words, list) else str(words).split(","):
        w = re.sub(r"\s+", " ", str(w)).strip().lower()[:60]
        if w and w not in out:
            out.append(w)
    return out[:500]


def _extra_re(name):
    words = load()["lists"].get(name) or []
    if not words:
        return None
    res = _cache["res"]
    if name not in res:
        parts = [re.escape(w[:-1]) + r"\w*" if w.endswith("*") else re.escape(w) for w in words]
        res[name] = re.compile(r"\b(" + "|".join(parts) + r")\b", re.I)
    return res[name]


def text(key):
    """The owner's extra instructions for a mode or the story writer ('' if none)."""
    return load()["texts"].get(key, "")


def builtin_words(rx):
    """The built-in regex as readable words, for the app to show."""
    p = rx.pattern
    p = re.sub(r"^\\b\(|\)\\b$", "", p)
    out, depth, cur = [], 0, ""
    for ch in p:  # split on the top-level |
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        if ch == "|" and depth == 0:
            out.append(cur)
            cur = ""
        else:
            cur += ch
    out.append(cur)
    nice = []
    for w in out:
        w = w.replace(r"\w*", "*").replace("?", "").replace(" ", " ").replace("\\", "")
        nice.append(w)
    return nice


class Rule:
    """A built-in regex plus the owner's extra words, with re.Pattern's search()."""

    def __init__(self, name, builtin):
        self.name, self.builtin = name, builtin

    def search(self, text):
        m = self.builtin.search(text or "")
        if m:
            return m
        extra = _extra_re(self.name)
        return extra.search(text or "") if extra else None

    @property
    def pattern(self):
        return self.builtin.pattern


_RULES = {}


def rule(name, builtin):
    _RULES.setdefault(name, []).append(builtin)
    return Rule(name, builtin)


def view():
    """For GET /api/rules: every word rule with its built-in words (locked) and the owner's words, and the
    instruction texts."""
    data = load()
    return {
        "lists": [{"id": k, "title": t, "about": a,
                   "builtin": [w for rx in _RULES.get(k, []) for w in builtin_words(rx)],
                   "words": data["lists"][k]} for k, (t, a) in LISTS.items()],
        "texts": [{"id": k, "title": t, "text": data["texts"][k]} for k, t in TEXTS.items()],
    }
