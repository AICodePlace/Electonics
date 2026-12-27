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
    ("run_workflow", "{stories?: [story idea, ...], sets?: [{album?: leave it out (the pictures go in no album and the owner sorts them) unless the owner names an album, model, loras?: [{name, weight, keywords?: [the keywords the owner picked for it, as written]}], count: 1-50, "
                     "shape?: portrait|landscape|square, prompt, kind?: image|video, seconds?: 2-5}], "
                     "story_cover?: bool, story_pictures?: bool, at?: only when the owner asks for a later start: \"YYYY-MM-DD HH:MM\" "
                     "or \"21:30\" or \"in 30 minutes\", owner's time; leave it out to start now}",
     "always makes a NEW run (it cannot change or start a run that exists: use start_now for that); starts the work on the server (GPU started if needed, stopped at the end): each story idea is planned and "
     "written, then each set makes count pictures (or clips), into its album if it has one. If a run is already going, this one "
     "waits its turn and starts by itself when it ends (status queued). So when the owner asks for sets, call run_workflow "
     "straight away: do not call workflow_status or search_gallery first and do not wait for other runs"),
    ("add_to_draft", "{stories?: [...], sets?: [...same as run_workflow...]}",
     "puts story ideas and sets on the Workflow tab for the owner to check and run later"),
    ("workflow_status", "{}", "the runs going, waiting their turn or set for later (else the latest run): id, "
     "status and each step. Only when the owner asks how runs are going, never before run_workflow"),
    ("start_now", "{id}", "starts a run that is set for later (status scheduled) right away; it then waits its "
     "turn if another run is going"),
    ("cancel_workflow", "{id?: a run's id, or \"all\"}", "stops the running workflow (or the given run, or all): a "
     "run waiting or set for later is cancelled at once"),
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
        if t.startswith("{"):  # JSON that was cut off or broken: never show it to the owner
            return "", "_bad", {}
        return (t[:2000] or "I could not work that out."), "reply", {}
    action = o.get("action") if o.get("action") in TOOL_NAMES else "reply"
    args = o.get("args") if isinstance(o.get("args"), dict) else {}
    return str(o.get("message") or "").strip()[:2000], action, args


BAD_JSON = ("Your last answer was cut off or was not valid JSON, so nothing was done. Answer again with one short, "
            "complete JSON object. If you are starting many sets, start at most 6 sets per run_workflow call and "
            "use more calls; keep each prompt short.")


def short(obj, limit=2500):
    """A tool result as compact text for the model."""
    t = obj if isinstance(obj, str) else json.dumps(obj, ensure_ascii=False, separators=(",", ":"))
    return t if len(t) <= limit else t[:limit] + "…(cut)"


NOW_WORDS = ("now", "right now", "immediately", "asap", "straight away", "start now", "today now")
SOON = 180  # a start time this close (or a little in the past) means: start now


def zone(tz):
    """The owner's time zone (an IANA name such as Europe/Athens), or None for the server's own."""
    try:
        from zoneinfo import ZoneInfo
        return ZoneInfo(str(tz)) if tz else None
    except Exception:
        return None


def owner_time(t=None, tz=None, fmt="%Y-%m-%d %H:%M"):
    """A time (seconds since 1970) as the owner's clock shows it."""
    import datetime
    d = datetime.datetime.fromtimestamp(time.time() if t is None else t, zone(tz) or None)
    return d.strftime(fmt)


def parse_at(text, tz=None, now=None):
    """When to start: None for now. Takes "now", "in 20 minutes" / "in 2 hours", "21:30" (today, or tomorrow
    once it has passed) or "YYYY-MM-DD HH:MM", in the owner's time zone (tz) or else the server's.
    A time within SOON seconds of now, or up to 15 minutes ago, also means now."""
    import datetime
    now = time.time() if now is None else now
    if text in (None, "", 0, False):
        return None
    if isinstance(text, (int, float)):
        at = float(text)
    else:
        t = str(text).strip().lower()
        if t in NOW_WORDS:
            return None
        m = re.fullmatch(r"in\s+(\d+(?:\.\d+)?)\s*(m|min|mins|minute|minutes|h|hr|hrs|hour|hours)", t)
        z = zone(tz)
        if m:
            at = now + float(m[1]) * (3600 if m[2].startswith("h") else 60)
        elif re.fullmatch(r"\d{1,2}:\d{2}", t):
            today = datetime.datetime.fromtimestamp(now, z)
            hh, mm = map(int, t.split(":"))
            d = today.replace(hour=hh, minute=mm, second=0, microsecond=0)
            if d.timestamp() < now - 900:
                d += datetime.timedelta(days=1)
            at = d.timestamp()
        else:
            for f in ("%Y-%m-%d %H:%M", "%Y-%m-%dT%H:%M", "%Y-%m-%d %H:%M:%S", "%Y-%m-%dT%H:%M:%S"):
                try:
                    at = datetime.datetime.strptime(t.upper().replace("T", " ") if "t" in t else t,
                                                    f.replace("T", " ")).replace(tzinfo=z).timestamp() \
                        if z else time.mktime(time.strptime(t.upper(), f))
                    break
                except ValueError:
                    pass
            else:
                raise ValueError('at: leave it out (or "now") to start now; for later give "2026-12-24 21:30", '
                                 '"21:30" or "in 30 minutes"')
    if at < now - 900:
        raise ValueError(f"at: {owner_time(at, tz)} has passed (it is {owner_time(now, tz)} now). "
                         "Leave at out to start now.")
    return None if at < now + SOON else at
