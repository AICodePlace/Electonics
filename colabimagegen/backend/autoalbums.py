"""Auto albums: the owner's own rules that put pictures into albums by words in their prompt or LoRA names.

A rule is {album, words: [...], not: [...]}: a picture goes into `album` when any of `words` starts a word in its
prompt or LoRA names (any case), and none of `not` does. Only the albums named in rules are ever made, so the
albums do not multiply by themselves. The server applies the rules to a workflow's pictures when it ends (when
switched on), and to the whole gallery when the owner asks."""
import json
import re
import threading
from pathlib import Path

MAX_RULES = 40
MAX_WORDS = 40
MAX_WORD = 40

# The albums the owner first asked for; they can change or remove them in the app.
DEFAULT_RULES = [
    {"album": "Pregnant", "words": ["pregnan"], "not": []},
    {"album": "X-ray", "words": ["x-ray", "xray", "cross-section", "inside view"], "not": []},
    {"album": "Size difference", "words": ["size difference", "size-difference", "tinygirl", "sm0l"], "not": []},
    {"album": "BBC", "words": ["bbc", "blacked", "big black", "dark-skinned man", "dark-skinned male", "black man",
                               "interracial"], "not": []},
    {"album": "Sex machine", "words": ["sex machine", "sex-machine", "fucking machine"], "not": []},
    {"album": "Anal", "words": ["anal"], "not": []},
    {"album": "Bondage", "words": ["bondage", "bound", "tied up", "restrain", "shibari"], "not": []},
    {"album": "Threesome & group", "words": ["threesome", "gangbang", "blowbang", "two men", "2boys", "3boys",
                                             "group sex", "mmf", "ffm", "spit roast", "spitroast",
                                             "double penetration"], "not": []},
    {"album": "Lactation", "words": ["lactat", "breast milk", "milking"], "not": []},
    {"album": "Cum", "words": ["cum", "creampie", "bukkake", "cumshot", "cumtrail"], "not": []},
    {"album": "Russian", "words": ["russian"], "not": []},
    {"album": "Asian", "words": ["asian", "japanese", "chinese", "korean", "thai", "thailand", "vietnamese",
                                 "filipina", "indonesian"], "not": []},
    {"album": "Lesbian", "words": ["lesbian", "yuri", "2girls", "two women", "two girls", "girl on girl"], "not": []},
    {"album": "Solo", "words": ["solo", "masturbat", "alone"],
     "not": ["man", "men", "boy", "boys", "1boy", "2boys", "male", "penis", "cock", "dick", "husband", "boyfriend",
             "couple", "hetero", "blowjob", "fellatio", "cowgirl", "missionary", "doggy", "penetrat", "threesome",
             "gangbang", "bbc", "lesbian", "2girls", "yuri"]},
]


def _words(v):
    if isinstance(v, str):
        v = v.split(",")
    out = []
    for w in v or []:
        w = " ".join(str(w).lower().split())[:MAX_WORD]
        if w and w not in out:
            out.append(w)
    return out[:MAX_WORDS]


def clean(body):
    """Checks and tidies {enabled, rules}; raises ValueError with a reason the app can show."""
    rules = []
    for r in (body.get("rules") or [])[:MAX_RULES + 1]:
        album = " ".join(str(r.get("album") or "").split())[:80]
        words, nots = _words(r.get("words")), _words(r.get("not"))
        if not album and not words:
            continue  # an empty row
        if not album:
            raise ValueError("Each rule needs an album name.")
        if not words:
            raise ValueError(f'"{album}" needs at least one word.')
        rules.append({"album": album, "words": words, "not": nots})
    if len(rules) > MAX_RULES:
        raise ValueError(f"At most {MAX_RULES} rules.")
    return {"enabled": bool(body.get("enabled", True)), "rules": rules}


def _rx(words):
    return re.compile(r"(?<![a-z0-9])(?:" + "|".join(re.escape(w) for w in words) + ")") if words else None


def text_of(meta):
    """The words a rule looks at: the prompt and the LoRA names."""
    meta = meta or {}
    loras = meta.get("loras") or []
    if isinstance(loras, dict):
        loras = list(loras)
    names = [x[0] if isinstance(x, (list, tuple)) else x.get("name", "") if isinstance(x, dict) else str(x)
             for x in loras]
    return (str(meta.get("prompt") or "") + " " + " ".join(names)).lower()


class AutoAlbums:
    def __init__(self, path: Path):
        self.path = Path(path)
        self.lock = threading.Lock()

    def get(self):
        try:
            return clean(json.loads(self.path.read_text()))
        except FileNotFoundError:
            return {"enabled": True, "rules": [dict(r) for r in DEFAULT_RULES]}
        except Exception:
            return {"enabled": False, "rules": []}

    def put(self, body):
        data = clean(body)
        with self.lock:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            tmp = self.path.with_suffix(".tmp")
            tmp.write_text(json.dumps(data, indent=1))
            tmp.replace(self.path)
        return data

    @staticmethod
    def match(rules, items):
        """items: [(name, meta)] -> {album: [names]} for the rules that match at least one picture."""
        compiled = [(r["album"], _rx(r["words"]), _rx(r["not"])) for r in rules]
        out = {}
        for name, meta in items:
            t = text_of(meta)
            for album, yes, no in compiled:
                if yes and yes.search(t) and not (no and no.search(t)):
                    out.setdefault(album, []).append(name)
        return out
