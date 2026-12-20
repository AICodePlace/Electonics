"""The Agent tab: a chat agent that runs on the owner's own chat model and works the app with tools.

Its rules live in builtin_agent_rules.py (next to this file), re-read within a few seconds of being saved; if a
new version has an error the last good one stays in use. The real-person LoRA rule is also kept here as a floor
(HARD_*), so it holds whatever that file says. The tools themselves run in app.py."""
import json
import logging
import re
import threading
import time
from pathlib import Path

import promptai

log = logging.getLogger("agent")
RULES_FILE = Path(__file__).with_name("builtin_agent_rules.py")
CHECK_EVERY = 2.0
MAX_STEPS = 12

# The floor of the real-person rule: always on, even if builtin_agent_rules.py is changed.
HARD_LORAS = [r"kate"]
HARD_NAMES = [r"kate"]
HARD_REFUSED = [r"nude\w*", r"naked\w*", r"nudity", r"topless", r"nipples?", r"genitals?", r"pussy", r"penis\w*",
                r"sex(?!y\b)\w*", r"porn\w*", r"nsfw", r"erotic\w*"]
HARD_NEGATIVE = "nude, naked, topless, nipples, genitals, sex, nsfw"

DEFAULTS = {
    "MESSAGES": {
        "real_person": "{lora} is a real person: only clothed, non-sexual pictures and clips with it (\"{word}\").",
        "real_person_name": "{name} is a real person: no sexual content with that name (\"{word}\").",
        "real_person_story": "Stories are never written about {name}: that is a real person.",
        "real_person_prompt": "Prompt AI's prompt broke the real-person rule (\"{word}\"): that picture was skipped.",
    },
    "AGENT_PROMPT": ("You are the ImageGen agent. Answer with one JSON object {{\"message\", \"action\", \"args\"}}. "
                     "Real people: {real_people}: only clothed, non-sexual content with them.\nTools:\n{tools}\n"
                     "Now:\n{context}\n"),
}

_lock = threading.Lock()
_st = {"mtime": None, "checked": 0.0, "ns": None, "error": None}


def _load(path):
    ns = {"__file__": str(path), "__name__": "builtin_agent_rules"}
    exec(compile(path.read_text(), str(path), "exec"), ns)
    for k in ("REAL_PERSON_LORAS", "REAL_PERSON_NAMES", "REAL_PERSON_REFUSED"):
        v = ns.get(k)
        if not isinstance(v, (list, tuple)) or not all(isinstance(w, str) and w for w in v):
            raise ValueError(f"{k} must be a list of non-empty texts")
        for w in v:
            try:
                re.compile(w)
            except re.error as e:
                raise ValueError(f"{k}: bad pattern {w!r}: {e}") from None
    if not isinstance(ns.get("REAL_PERSON_NEGATIVE"), str):
        raise ValueError("REAL_PERSON_NEGATIVE must be a text")
    if not isinstance(ns.get("AGENT_PROMPT"), str):
        raise ValueError("AGENT_PROMPT must be a text")
    try:
        ns["AGENT_PROMPT"].format(tools="", context="", real_people="")
    except (KeyError, IndexError, ValueError) as e:
        raise ValueError(f"AGENT_PROMPT: only {{tools}}, {{context}} and {{real_people}} may be in braces "
                         f"(write {{{{ and }}}} for a brace): {e}") from None
    m = ns.get("MESSAGES")
    if not isinstance(m, dict):
        raise ValueError("MESSAGES must be a dict")
    return ns


def rules():
    """The rules file's names, the last good version (re-read when it changes)."""
    with _lock:
        now = time.time()
        if _st["ns"] is None or now - _st["checked"] > CHECK_EVERY:
            _st["checked"] = now
            try:
                mt = RULES_FILE.stat().st_mtime
            except OSError:
                mt = None
            if mt != _st["mtime"]:
                _st["mtime"] = mt
                try:
                    _st["ns"], _st["error"] = _load(RULES_FILE), None
                except Exception as e:  # keep the last good one
                    _st["error"] = f"{type(e).__name__}: {e}"
                    log.error("builtin_agent_rules.py: %s", _st["error"])
        return _st["ns"] or {}


def rules_error():
    rules()
    return _st["error"]


def message(key, **kw):
    t = (rules().get("MESSAGES") or {}).get(key) or DEFAULTS["MESSAGES"][key]
    try:
        return t.format(**kw)
    except (KeyError, IndexError, ValueError):
        return DEFAULTS["MESSAGES"][key].format(**kw)


def _pats(key, hard):
    return list(dict.fromkeys(list(hard) + list(rules().get(key) or [])))


def _word_re(pats):
    return re.compile(r"(?<![\w-])(?:" + "|".join(f"(?:{p})" for p in pats) + r")(?![\w-])", re.I)


def real_person_loras(names):
    """The LoRA names, of those given, that are real people."""
    pats = [re.compile(p, re.I) for p in _pats("REAL_PERSON_LORAS", HARD_LORAS)]
    return [n for n in names if any(p.search(n) for p in pats)]


def real_person_name(text):
    """The first real person's name in the text, or None."""
    m = _word_re(_pats("REAL_PERSON_NAMES", HARD_NAMES)).search(text or "")
    return m.group(0) if m else None


def refused_word(text):
    m = _word_re(_pats("REAL_PERSON_REFUSED", HARD_REFUSED)).search(text or "")
    return m.group(0) if m else None


def negative():
    extra = rules().get("REAL_PERSON_NEGATIVE") or ""
    return ", ".join(x for x in (HARD_NEGATIVE, extra) if x)


def check_set(prompt, lora_names):
    """A picture or clip set's description: refused (PromptAIError) if it breaks the real-person rule.
    Returns True when the set uses a real person (its prompts are then checked again as they are written)."""
    real = real_person_loras(lora_names)
    name = real_person_name(prompt)
    if not real and not name:
        return False
    if w := refused_word(prompt):
        raise promptai.PromptAIError(message("real_person", lora=real[0], word=w) if real
                                     else message("real_person_name", name=name, word=w))
    return True


def check_story(idea):
    if name := real_person_name(idea):
        raise promptai.PromptAIError(message("real_person_story", name=name))


def guard_result(res):
    """Prompt AI's finished prompt for a real-person set: refused if it slipped, else the negative is added."""
    if w := refused_word(res.get("prompt") or ""):
        raise promptai.PromptAIError(message("real_person_prompt", word=w))
    neg = res.get("negative_prompt") or ""
    return dict(res, negative_prompt=f"{negative()}, {neg}" if neg else negative())


# ------------------------------------------------------------ the model's side
TOOLS = [
    ("list_models", "{kind?: image|video}", "the image or video models that fit the current mode, with their family"),
    ("list_loras", "{model, search?: words like \"doggy blonde\"}", "the LoRAs that work with that model in the "
     "current mode (only those matching the words, if given): name, usual weight, trigger words. Use the names exactly"),
    ("list_albums", "{}", "albums with how many items each"),
    ("run_workflow", "{stories?: [story idea, ...], sets?: [{album, model, loras?: [{name, weight}], count: 1-50, "
                     "shape?: portrait|landscape|square, prompt, kind?: image|video, seconds?: 2-5}], "
                     "story_cover?: bool, story_pictures?: bool, at?: \"YYYY-MM-DD HH:MM\" to start later}",
     "starts the work on the server (GPU started if needed, stopped at the end): each story idea is planned and "
     "written, then each set makes count pictures (or clips) into its album"),
    ("add_to_draft", "{stories?: [...], sets?: [...same as run_workflow...]}",
     "puts story ideas and sets on the Workflow tab for the owner to check and run later"),
    ("workflow_status", "{}", "the latest workflow run: status and each step"),
    ("cancel_workflow", "{}", "stops the running workflow, or cancels one set for later"),
    ("list_saved_workflows", "{}", "the owner's saved workflow lists"),
    ("run_saved_workflow", "{name, at?}", "runs a saved workflow list"),
    ("search_gallery", "{q?: words in the prompt, kind?: all|image|video|fav, album?: album name, "
                       "sort?: new|best, limit?: 1-30}", "pictures and clips: name, prompt start, stars"),
    ("add_to_album", "{album, names: [...]}", "puts gallery items in an album (made if new)"),
    ("rate", "{names: [...], stars: 0-5}", "star ratings (0 clears)"),
    ("list_stories", "{limit?}", "the latest stories: title and status"),
    ("gpu_status", "{}", "whether the GPU is on, and what is running"),
    ("stop_gpu", "{}", "stops the GPU once you have replied (only if nothing else is running)"),
]
TOOL_NAMES = [t[0] for t in TOOLS] + ["reply"]
SCHEMA = {"type": "object", "properties": {
    "message": {"type": "string"},
    "action": {"type": "string", "enum": TOOL_NAMES},
    "args": {"type": "object"}}, "required": ["message", "action", "args"]}


def tools_text():
    return "\n".join(f"- {n} {a}: {d}" for n, a, d in TOOLS) + \
        "\n- reply {}: you are finished, or need the owner to answer; \"message\" is what they read"


def system_prompt(context):
    ns = rules()
    t = ns.get("AGENT_PROMPT") or DEFAULTS["AGENT_PROMPT"]
    people = ("LoRAs whose name has " + ", ".join(_pats("REAL_PERSON_LORAS", HARD_LORAS)) + " in it, and the names " +
              ", ".join(_pats("REAL_PERSON_NAMES", HARD_NAMES)) + ". This rule is only about those: it does not apply to "
              "anyone else, so do not bring it up when the owner has not used one of them")
    return t.format(tools=tools_text(), context=context, real_people=people) + PICKED_NOTE


PICKED_NOTE = ("\n\nThe owner may put picks into the message like \"(model: NAME; LoRAs: a 0.8, b 0.9)\" or "
               "\"(video model: NAME; LoRAs: ...)\". These are exact server names: use that model and those LoRAs with "
               "those weights for the set the text around them describes, without asking or listing them first. "
               "Each such pick is a separate set.")


def parse(text):
    """The model's answer -> (message, action, args). Bad JSON becomes a reply with the raw text."""
    t = (text or "").strip()
    t = re.sub(r"^```(?:json)?\s*|\s*```$", "", t)
    try:
        o = json.loads(t)
    except ValueError:
        m = re.search(r"\{.*\}", t, re.S)
        try:
            o = json.loads(m.group(0)) if m else None
        except ValueError:
            o = None
    if not isinstance(o, dict):
        return (t[:2000] or "I could not work that out."), "reply", {}
    action = o.get("action") if o.get("action") in TOOL_NAMES else "reply"
    args = o.get("args") if isinstance(o.get("args"), dict) else {}
    return str(o.get("message") or "").strip()[:2000], action, args


def short(obj, limit=2500):
    """A tool result as compact text for the model."""
    t = obj if isinstance(obj, str) else json.dumps(obj, ensure_ascii=False, separators=(",", ":"))
    return t if len(t) <= limit else t[:limit] + "…(cut)"


def parse_at(text):
    """"YYYY-MM-DD HH:MM" (server time) -> seconds since 1970, or None for none."""
    if text in (None, "", 0):
        return None
    if isinstance(text, (int, float)):
        return float(text)
    for f in ("%Y-%m-%d %H:%M", "%Y-%m-%dT%H:%M", "%Y-%m-%d %H:%M:%S", "%Y-%m-%dT%H:%M:%S"):
        try:
            return time.mktime(time.strptime(str(text).strip(), f))
        except ValueError:
            pass
    raise ValueError("at must look like 2026-12-24 21:30")
