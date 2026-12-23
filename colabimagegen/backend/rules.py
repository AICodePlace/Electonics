"""The content rules: built-in word lists and AI instructions, plus what the owner tunes from the app.

Built-in: every word list and instruction text lives in builtin_rules.py (next to this file). It is re-read
within a few seconds of being saved, with no server restart; if the new version has an error, the last good
one stays in use and the error is logged and shown by GET /api/rules ("builtin_error").

From the app (DATA/rules.json): the owner can add words to each list and edit or remove the words they
added, and add extra instructions for Prompt AI (per mode) and for the story writer. Built-in words are
shown locked there. Owner words are matched as whole words, case ignored; a trailing * matches any ending
("stab*" -> stab, stabs, stabbing)."""
import json
import logging
import os
import re
import threading
import time
from pathlib import Path

log = logging.getLogger("rules")
BUILTIN_FILE = Path(__file__).with_name("builtin_rules.py")
CHECK_EVERY = 2.0  # seconds between checks of builtin_rules.py

DATA = Path(os.environ.get("IMGGEN_DATA", "~/.local/share/colabimggen")).expanduser()
FILE = DATA / "rules.json"

LISTS = {
    "minors": ("Minors", "Anything about people under 21 is refused everywhere: prompts, ideas, stories, search."),
    "nonconsent": ("Non-consent", "Refused with sexual content: in Sex, BDSM and God modes, prompts and stories."),
    "violence": ("Violence and gore", "Never mixed with sexual content. In God mode an idea with these words is "
                                      "treated as gore."),
    "family": ("Relatives", "Refused in stories: characters who have sex are never related."),
    "sexual": ("Sexual words", "Refused in Gore mode, and never mixed with violence."),
    "search": ("Search filter", "Search results whose title, tags or text contain these are hidden "
                                "(real people, characters, school themes...)."),
}
TEXTS = {
    "sex": "Prompt AI · Sex mode", "bdsm": "Prompt AI · BDSM mode", "hentai": "Prompt AI · Hentai mode",
    "pixg": "Prompt AI · PixG mode", "gore": "Prompt AI · Gore mode",
    "god": "Prompt AI · God mode", "story": "Story writer",
}

_lock = threading.Lock()
_cache = {"mtime": None, "data": None, "res": {}}


MESSAGE_KEYS = ("minors", "god_sex_violence", "sex_violence", "nonconsent",
                "lora_sex_violence", "lora_nonconsent",
                "story_empty", "story_minors", "story_family", "story_nonconsent", "story_violence")
_bi_lock = threading.Lock()
_bi = {"mtime": None, "checked": 0.0, "ns": None, "version": 0, "error": None, "res": {}}


def _load_builtin(path):
    """Run builtin_rules.py and check it; raises with a readable message if anything is wrong."""
    ns = {"__file__": str(path), "__name__": "builtin_rules"}
    exec(compile(path.read_text(), str(path), "exec"), ns)
    words = ns.get("WORDS")
    if not isinstance(words, dict):
        raise ValueError("WORDS must be a dict of lists")
    for k in LISTS:
        lst = words.get(k)
        if not isinstance(lst, (list, tuple)) or not lst or not all(isinstance(w, str) and w for w in lst):
            raise ValueError(f"WORDS[{k!r}] must be a list of non-empty strings")
        for w in lst:
            try:
                re.compile(w)
            except re.error as e:
                raise ValueError(f"WORDS[{k!r}]: bad pattern {w!r}: {e}") from None
    for name in ("PROMPT_AI", "PROMPT_AI_ADULTS", "STORY_WRITER", "SEARCH_TAGS", "PROMPT_STYLE", "MESSAGES"):
        if name not in ns:
            raise ValueError(f"{name} is missing")
    for m in ("sex", "bdsm", "god"):
        if not isinstance(ns["PROMPT_AI"].get(m), str):
            raise ValueError(f"PROMPT_AI[{m!r}] must be a text")
    for k in ("video", "image", "loras"):
        if not isinstance(ns["PROMPT_STYLE"].get(k), str):
            raise ValueError(f"PROMPT_STYLE[{k!r}] must be a text")
    for k in MESSAGE_KEYS:
        if not isinstance(ns["MESSAGES"].get(k), str) or not ns["MESSAGES"][k].strip():
            raise ValueError(f"MESSAGES[{k!r}] must be a text")
    return ns


def builtin():
    """builtin_rules.py's names (WORDS, PROMPT_AI, ...), re-read when the file changes."""
    with _bi_lock:
        now = time.monotonic()
        if _bi["ns"] is not None and now - _bi["checked"] < CHECK_EVERY:
            return _bi["ns"]
        _bi["checked"] = now
        try:
            mtime = BUILTIN_FILE.stat().st_mtime
        except OSError as e:
            mtime = None
            if _bi["ns"] is None:
                raise RuntimeError(f"{BUILTIN_FILE} is missing") from e
        if mtime != _bi["mtime"]:
            _bi["mtime"] = mtime
            try:
                ns = _load_builtin(BUILTIN_FILE)
            except Exception as e:  # keep the last good rules
                if _bi["ns"] is None:
                    raise
                _bi["error"] = f"{type(e).__name__}: {e}"
                log.error("builtin_rules.py not reloaded, the last good version stays in use: %s", _bi["error"])
            else:
                _bi.update(ns=ns, error=None, res={}, version=_bi["version"] + 1)
                if _bi["version"] > 1:
                    log.warning("builtin_rules.py reloaded")
        return _bi["ns"]


def builtin_error():
    builtin()
    return _bi["error"]


def _builtin_re(name):
    words = builtin()["WORDS"][name]
    res = _bi["res"]
    if name not in res:
        res[name] = re.compile(r"\b(" + "|".join(words) + r")\b", re.I)
    return res[name]


def prompt_ai_text(mode):
    """Prompt AI's built-in instructions for a mode, then the owner's extra ones, then the adults rule."""
    ns = builtin()
    extra = text(mode)
    # PixG and Gore need no text in builtin_rules.py: PixG starts from Sex mode's, Gore from a short default;
    # the owner's own text for the mode (Rules & keywords) follows
    if mode == "hentai":
        base = hentai()["PROMPT_AI"]
    else:
        base = ns["PROMPT_AI"].get(mode) or (ns["PROMPT_AI"]["sex"] if mode == "pixg" else DEFAULTS["PROMPT_AI_GORE"])
    return base + (" " + extra if extra else "") + " " + ns["PROMPT_AI_ADULTS"]


# ---- Hentai mode: builtin_hentai_rules.py (next to this file), re-read when it changes like builtin_rules.py
HENTAI_FILE = Path(__file__).with_name("builtin_hentai_rules.py")
HENTAI_DEFAULT = {
    "PROMPT_AI": "Hentai mode: explicit adult anime art, consenting adults only, every character an adult with an "
                 "adult body. No violence, gore or non-consent.",
    "PREFIX": "masterpiece, best quality",
    "POSITIVE": "adult, mature female, mature male, adult proportions",
    "NEGATIVE": "loli, shota, child, young, teen, underage, school uniform",
}
_hen = {"mtime": None, "checked": 0.0, "ns": None, "error": None}


def hentai():
    """{PROMPT_AI, PREFIX, POSITIVE, NEGATIVE} for Hentai mode; the last good version stays if the file has an error."""
    with _bi_lock:
        now = time.monotonic()
        if _hen["ns"] is not None and now - _hen["checked"] < CHECK_EVERY:
            return _hen["ns"]
        _hen["checked"] = now
        try:
            mtime = HENTAI_FILE.stat().st_mtime
        except OSError:
            mtime = None
        if mtime != _hen["mtime"] or _hen["ns"] is None:
            _hen["mtime"] = mtime
            try:
                ns = {"__name__": "builtin_hentai_rules"}
                if mtime is not None:
                    exec(compile(HENTAI_FILE.read_text(), str(HENTAI_FILE), "exec"), ns)
                out = {k: ns.get(k, v) for k, v in HENTAI_DEFAULT.items()}
                if not all(isinstance(v, str) and v.strip() for v in out.values()):
                    raise ValueError("PROMPT_AI, PREFIX, POSITIVE and NEGATIVE must be texts")
                _hen.update(ns=out, error=None)
            except Exception as e:
                _hen["error"] = f"{type(e).__name__}: {e}"
                log.error("builtin_hentai_rules.py not loaded: %s", _hen["error"])
                if _hen["ns"] is None:
                    _hen["ns"] = dict(HENTAI_DEFAULT)
        return _hen["ns"]


def story_text():
    return builtin()["STORY_WRITER"]


# Used when builtin_rules.py has none of its own (the owner may add them there with the same names).
DEFAULTS = {
    "PROMPT_AI_GORE": "Gore mode: dark, violent, fictional scenes with adults only. Never nudity or sexual content.",
    "gore_negative": "nsfw, nude, naked, sexual",
    "gore_sexual": "Gore mode keeps sexual content out (\"{word}\"): use a sexual mode for that.",
    "lora_gore_with_sex": "Gore LoRAs never go with sexual LoRAs: pick one kind.",
    "lora_gore_sexual": "Gore LoRAs never go with sexual content (\"{word}\").",
}


def style(key):
    """How Prompt AI writes prompts: PROMPT_STYLE['video'|'image'|'loras'|'gore_negative']."""
    return builtin()["PROMPT_STYLE"].get(key) or DEFAULTS[key]


def message(key, word=""):
    """A refusal message from MESSAGES, with {word} filled in."""
    t = builtin()["MESSAGES"].get(key) or DEFAULTS[key]
    try:
        return t.format(word=word)
    except (KeyError, IndexError, ValueError):
        return t


def search_tags():
    return {str(t).lower() for t in builtin()["SEARCH_TAGS"]}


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


def builtin_words(name):
    """The built-in list as readable words, for the app to show."""
    nice = []
    for w in builtin()["WORDS"][name]:
        w = w.replace(r"\w*", "*").replace("?", "").replace("\\", "")
        nice.append(w)
    return nice


class Rule:
    """A built-in word list (from builtin_rules.py) plus the owner's extra words, with re.Pattern's search()."""

    def __init__(self, name):
        if name not in LISTS:
            raise KeyError(name)
        self.name = name

    def search(self, text):
        m = _builtin_re(self.name).search(text or "")
        if m:
            return m
        extra = _extra_re(self.name)
        return extra.search(text or "") if extra else None

    @property
    def pattern(self):
        return _builtin_re(self.name).pattern


def rule(name):
    return Rule(name)


def view():
    """For GET /api/rules: every word rule with its built-in words (locked) and the owner's words, and the
    instruction texts."""
    data = load()
    return {
        "lists": [{"id": k, "title": t, "about": a, "builtin": builtin_words(k),
                   "words": data["lists"][k]} for k, (t, a) in LISTS.items()],
        "texts": [{"id": k, "title": t, "text": data["texts"][k]} for k, t in TEXTS.items()],
        "builtin_file": BUILTIN_FILE.name,
        "builtin_error": builtin_error(),
    }
