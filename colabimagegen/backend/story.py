"""Story writer: an erotic story between consenting adults, from a description of the woman or women, the
man or men, the plot and optional extra instructions.

The chat model first plans the story as one short beat per part, then writes each part (about PART_WORDS
words) to its beat, continuing the text so far. A part cut off by the token limit is trimmed to its last
whole sentence, and if the last part did not reach an ending a short closing is written, so every story
ends properly."""
import re

import rules
from promptai import MINOR_RE, NONCONSENT_RE, VIOLENCE_RE, PromptAIError

LENGTHS = {"short": 1000, "medium": 2500, "long": 5000}
# How much a Continue adds: id -> about how many words.
MORE = {"short": 500, "medium": 1000, "long": 2000}
PART_WORDS = 1000

# Sexual content between relatives (step-family included) is never written. The words, and the writer's
# instructions, are in builtin_rules.py.
FAMILY_RE = rules.rule("family")


def system():
    """The writer's rules, plus the owner's extra instructions (which cannot lift the rules)."""
    extra = rules.text("story")
    return rules.story_text() + (f"\n\nThe owner's extra instructions (the rules above still come first): {extra}" if extra else "")


def words_for(length, words=None):
    """The target length: short, medium or long, or a number of words (older apps)."""
    if length in LENGTHS:
        return LENGTHS[length]
    try:
        return max(300, min(6000, int(words or 1000)))
    except (TypeError, ValueError):
        return 1000


def check(women, men, plot, notes=""):
    """Raises PromptAIError for anything about minors, relatives, non-consent or violence, naming the word."""
    texts = [t for t in (women, men, plot, notes) if t]
    if not any(t.strip() for t in (women, men, plot)):
        raise PromptAIError(rules.message("story_empty"))
    for t in texts:
        if m := MINOR_RE.search(t):
            raise PromptAIError(rules.message("story_minors", m.group(0)))
        if m := FAMILY_RE.search(t):
            raise PromptAIError(rules.message("story_family", m.group(0)))
        if m := NONCONSENT_RE.search(t):
            raise PromptAIError(rules.message("story_nonconsent", m.group(0)))
        if m := VIOLENCE_RE.search(t):
            raise PromptAIError(rules.message("story_violence", m.group(0)))


def brief(women, men, plot, words, notes=""):
    lines = [f"An erotic story of about {words} words."]
    if women.strip():
        lines.append("The woman or women (all adults, 21+):\n" + women.strip())
    if men.strip():
        lines.append("The man or men (all adults, 21+):\n" + men.strip())
    if plot.strip():
        lines.append("The plot:\n" + plot.strip())
    if notes.strip():
        lines.append("Extra instructions from the reader (style, point of view, details; the rules above "
                     "still apply):\n" + notes.strip())
    return "\n\n".join(lines)


def parts(words):
    return max(1, round(words / PART_WORDS))


MAX_PARTS = 12
MIN_PART_WORDS = 350
_PART_LINE = re.compile(r"^\s*(?:\*\*)?(?:part|chapter|section|step|scene)?\s*(\d{1,2})\s*(?:\*\*)?\s*[.):\-–—]\s*(.*)$", re.I)


def plot_parts(plot):
    """The reader's own plan in the plot: lines "1. ...", "2) ...", "Part 3: ..." (a part may go on over the
    next lines) -> [what happens in part 1, part 2, ...]. [] unless it numbers 2 to 12 parts from 1 in order."""
    out, cur = [], None
    for line in (plot or "").splitlines():
        m = _PART_LINE.match(line)
        if m and int(m.group(1)) == len(out) + 1:
            out.append(m.group(2).strip())
            cur = len(out) - 1
        elif cur is not None and line.strip():
            out[cur] = (out[cur] + " " + line.strip()).strip()
    out = [b.strip("* ").strip() for b in out]
    return out if 2 <= len(out) <= MAX_PARTS and all(out) else []


def words_with_parts(words, n):
    """Enough length for n parts the reader planned (each at least MIN_PART_WORDS)."""
    return max(words, n * MIN_PART_WORDS) if n else words


def outline_messages(women, men, plot, words, total, notes=""):
    return [{"role": "system", "content": system()},
            {"role": "user", "content": brief(women, men, plot, words, notes) + (
                f"\n\nPlan the story in exactly {total} numbered beats, one per part, one or two sentences "
                f"each: how it starts, how the tension and the sex build, and in beat {total} the climax "
                f"and the ending. Answer with the numbered list only.")}]


def parse_outline(text, total):
    """'1. ...\\n2. ...' -> [beat, ...] with exactly `total` entries (empty when missing)."""
    beats = {}
    for line in (text or "").splitlines():
        m = re.match(r"\s*(?:part\s*|beat\s*)?(\d+)[.):\-]\s*(.+)", line, re.I)
        if m and 1 <= int(m.group(1)) <= total:
            beats[int(m.group(1))] = m.group(2).strip().strip("*").strip()
    return [beats.get(i, "") for i in range(1, total + 1)]


def messages(women, men, plot, words, part, total, so_far, beats=None, notes="", own_plan=False):
    """The chat messages for part `part` (1-based) of `total`. own_plan: the beats are the reader's own parts,
    to be followed exactly, one per part."""
    size = round(words / total)
    beats = beats or [""] * total
    plan = "\n".join(f"{i}. {b}" for i, b in enumerate(beats, 1) if b)
    msgs = [{"role": "system", "content": system()},
            {"role": "user", "content": brief(women, men, plot, words, notes)
             + (f"\n\nThe {'reader' + chr(39) + 's own plan' if own_plan else 'plan'}, one beat per part:\n{plan}"
                if plan else "")}]
    if own_plan and beats[part - 1]:
        beat = (f" The reader planned every part. Part {part} must show exactly this, in this order, and nothing "
                f"from the later parts: {beats[part - 1]}")
    else:
        beat = f" This part covers beat {part}: {beats[part - 1]}" if beats[part - 1] else ""
    last = part == total
    end = (" Bring the story to its climax and a clear, satisfying ending in this part; the last paragraph "
           "must close the story." if last else " Do not end the story yet; stop at a natural pause.")
    if part == 1:
        msgs[-1]["content"] += (f"\n\nWrite {'the whole story' if total == 1 else f'part 1 of {total}'} now, "
                                f"about {size} words.{beat}{end}")
        return msgs
    msgs.append({"role": "assistant", "content": tail(so_far)})
    msgs.append({"role": "user", "content": (
        f"Continue from exactly where the text stops: part {part} of {total}, about {size} words.{beat}{end}"
        " Do not repeat or summarise what was already written.")})
    return msgs


def finish_messages(women, men, plot, words, so_far, notes=""):
    """When the last part stopped before an ending: a short closing."""
    return [{"role": "system", "content": system()},
            {"role": "user", "content": brief(women, men, plot, words, notes)},
            {"role": "assistant", "content": tail(so_far)},
            {"role": "user", "content": "The story stopped before its ending. Write only its last few "
                                        "paragraphs (under 250 words), continuing exactly where it stops, "
                                        "and close the story."}]


def continue_messages(women, men, plot, words, so_far, more, notes="", direction=""):
    """Continue: the reader asks for about `more` words after the text so far (often a story cut short)."""
    ask = (f"Continue the story from exactly where the text stops, about {more} words. Keep the same characters, "
           "names, style, tense and point of view. Do not repeat or summarise what was already written, and do "
           "not start with a heading.")
    if direction.strip():
        ask += ("\n\nWhat the reader wants next (the rules above still apply):\n" + direction.strip())
    ask += "\n\nBring it to a clear, satisfying ending; the last paragraph must close the story."
    return [{"role": "system", "content": system()},
            {"role": "user", "content": brief(women, men, plot, words, notes)},
            {"role": "assistant", "content": tail(so_far)},
            {"role": "user", "content": ask}]


def tail(text, max_words=2500):
    """The end of the story so far, to keep the context small."""
    w = text.split(" ")
    return text if len(w) <= max_words else "…" + " ".join(w[-max_words:])


def clean(text):
    """Drops headings like 'Part 2' or '**Chapter 3**' the model sometimes adds."""
    text = re.sub(r"(?im)^\s*[#*_]*\s*(part|chapter)\s+(\d+|[ivx]+|one|two|three|four|five|six)\b[^\n]{0,30}$\n?",
                  "", text or "")
    return text.strip()


def ends_cleanly(text):
    return bool(re.search(r"[.!?…\"”')\]*]$", (text or "").rstrip()))


def whole_sentences(text):
    """Text cut off by the token limit, back to its last finished sentence (or kept as is)."""
    text = text.rstrip()
    if not text or ends_cleanly(text):
        return text
    cut = max(text.rfind(c) for c in (".", "!", "?", "…", "\"", "”"))
    return text[:cut + 1].rstrip() if cut > len(text) * 0.6 else text


def title_of(plot, women, men):
    src = (plot or women or men or "Story").strip().splitlines()[0]
    src = _PART_LINE.sub(lambda m: m.group(2), src) or src  # "1. They meet…" -> "They meet…"
    words = src.split()
    return " ".join(words[:8]) + ("…" if len(words) > 8 else "")


# ------------------------------------------------------------ the Library: keep, edit, bookmark
RUNNING = ("waiting", "starting", "writing")


def paragraphs(text):
    """The story's paragraphs (split on blank lines); a bookmark is an index into this list."""
    return [p.strip() for p in re.split(r"\n\s*\n", text or "") if p.strip()]


def _clamp_bookmark(s, value):
    n = len(paragraphs(s.get("text")))
    s["bookmark"] = None if value is None or n == 0 else max(0, min(n - 1, int(value)))


def patch(s, body):
    """Applies {title?, text?, kept?, bookmark?, rating?} to a story record; ValueError while it is being
    written (a rating alone is fine then). A text edit keeps the previous text in prev_text."""
    import time
    if "rating" in body:
        r = body["rating"]
        try:
            r = int(r or 0)
        except (TypeError, ValueError):
            raise ValueError("The rating is 1 to 5 stars.")
        if not 0 <= r <= 5:
            raise ValueError("The rating is 1 to 5 stars.")
        s["rating"] = r or None
        if set(body) == {"rating"}:
            return s
    if s.get("status") in RUNNING:
        raise ValueError("This story is still being written: wait for it or stop it first.")
    if "title" in body:
        t = " ".join(str(body["title"] or "").split())[:120]
        if t:
            s["title"] = t
    if "text" in body:
        new = str(body["text"] or "")
        if new != s.get("text"):
            s["prev_text"], s["text"], s["edited"] = s.get("text") or "", new, time.time()
        if "bookmark" not in body and s.get("bookmark") is not None:
            _clamp_bookmark(s, s["bookmark"])
    if body.get("restore"):
        if not s.get("prev_text"):
            raise ValueError("There is no previous version to restore.")
        s["text"], s["prev_text"], s["edited"] = s["prev_text"], s.get("text") or "", time.time()
        if "bookmark" not in body and s.get("bookmark") is not None:
            _clamp_bookmark(s, s["bookmark"])
    if "kept" in body:
        s["kept"] = bool(body["kept"])
    if "bookmark" in body:
        _clamp_bookmark(s, body["bookmark"])
    return s


def prune(stories, limit=None):
    """The records to keep on disk: every kept story, plus the newest `limit` of the others (None: all)."""
    if limit is None:
        return list(stories)
    kept = [s for s in stories if s.get("kept")]
    rest = sorted((s for s in stories if not s.get("kept")), key=lambda s: -s.get("created", 0))[:limit]
    return kept + rest


def cover_idea(s):
    """The Multi idea for a story's cover picture: the characters and the plot, never the story text."""
    parts = ["A cover picture for an erotic story, all adults aged 21 or older, consensual, no text or letters."]
    if (s.get("title") or "").strip():
        parts.append("Title mood: " + s["title"].strip())
    if (s.get("women") or "").strip():
        parts.append("Woman / women (adults, 21+): " + " ".join(s["women"].split()))
    if (s.get("men") or "").strip():
        parts.append("Man / men (adults, 21+): " + " ".join(s["men"].split()))
    if (s.get("plot") or "").strip():
        parts.append("Scene from the plot: " + " ".join(s["plot"].split())[:600])
    return " ".join(parts)


# ------------------------------------------------------------ cast, templates, chapters, illustrations
GENDERS = ("woman", "man")


def validate_character(c):
    """A Cast character, cleaned: {name, gender, age (21+), looks, personality, style}; ValueError if not valid."""
    name = " ".join(str(c.get("name") or "").split())[:60]
    if not name:
        raise ValueError("Give the character a name.")
    gender = str(c.get("gender") or "").lower()
    if gender not in GENDERS:
        raise ValueError("Pick woman or man.")
    try:
        age = int(c.get("age"))
    except (TypeError, ValueError):
        raise ValueError("Give the character's age (21 or older).")
    if age < 21 or age > 99:
        raise ValueError("Characters are 21 or older.")
    out = {"name": name, "gender": gender, "age": age}
    for k in ("looks", "personality", "style"):
        out[k] = " ".join(str(c.get(k) or "").split())[:400]
    if c.get("id"):
        out["id"] = str(c["id"])
    return out


def character_text(c):
    """'Elena, 32, woman: tall, green eyes; confident; wears …' for a story field or a prompt."""
    rest = "; ".join(x for x in (c.get("looks"), c.get("personality"),
                                 ("wears " + c["style"]) if c.get("style") else "") if x)
    return f"{c['name']}, {c['age']}, {c['gender']}" + (f": {rest}" if rest else "")


def slots_of(prompt):
    """The {slot} names in a template, in order, once each."""
    out = []
    for m in re.finditer(r"\{(\w+)\}", prompt or ""):
        if m.group(1) not in out:
            out.append(m.group(1))
    return out


def fill_template(prompt, values):
    """Puts the values into the {slots}; an empty slot disappears with its comma."""
    text = re.sub(r"\{(\w+)\}", lambda m: str(values.get(m.group(1)) or "").strip(), prompt or "")
    text = re.sub(r"\s*,(\s*,)+", ",", text)          # ", ," -> ","
    text = re.sub(r"\s+(in|at|with|on|wearing)\s*(,|$)", r"\2", text)  # a preposition left without its slot
    text = re.sub(r"\s+,", ",", text)
    text = re.sub(r"^\s*,\s*|\s*,\s*$", "", text)
    return re.sub(r"\s{2,}", " ", text).strip()


def chapter_title(title, n):
    base = re.sub(r"\s+—\s+Part\s+\d+$", "", (title or "Story").strip())
    return f"{base} — Part {n}"


def rewrite_title(title, n):
    """'Rome nights' -> '1 Rome nights'; a rewrite of a rewrite gets the next number ('2 Rome nights')."""
    base = re.sub(r"^\d+\s+", "", (title or "Story").strip()) or "Story"
    return f"{n} {base}"


def rewrite_chunks(text, size=700):
    """The story cut into sections of about `size` words, at paragraph breaks."""
    out, cur, n = [], [], 0
    for p in paragraphs(text):
        cur.append(p)
        n += len(p.split())
        if n >= size:
            out.append("\n\n".join(cur))
            cur, n = [], 0
    if cur:
        if out and n < size // 3:  # a short last bit goes with the section before
            out[-1] += "\n\n" + "\n\n".join(cur)
        else:
            out.append("\n\n".join(cur))
    return out


def rewrite_messages(women, men, plot, words, section, i, total, done, notes="", direction=""):
    """Rewrite: section i (1-based) of `total` of the original story, written again as better prose."""
    ask = (f"Below is section {i} of {total} of a draft of this story. Rewrite it into a better version: richer, "
           "more vivid and sensual prose, natural dialogue, smooth flow and pacing, no repetition, clichés or errors. "
           "Keep the same events in the same order, the same characters and names, the same point of view and tense. "
           "Make it about as long as the draft section or a little longer. Answer with the rewritten section only, "
           "no heading, title or comment.")
    if done.strip():
        ask += " Continue seamlessly from the rewritten text before it; do not repeat it."
    if i == total:
        ask += " This is the last section: the last paragraph must close the story."
    if direction.strip():
        ask += "\n\nWhat the reader wants improved (the rules above still apply):\n" + direction.strip()
    ask += "\n\nDraft section:\n" + section
    msgs = [{"role": "system", "content": system()},
            {"role": "user", "content": brief(women, men, plot, words, notes)}]
    if done.strip():
        msgs += [{"role": "assistant", "content": tail(done, 1200)}]
    msgs.append({"role": "user", "content": ask})
    return msgs


def chat_transcript(messages, name, user):
    """[{role, content}] -> 'Name: text' paragraphs (user: the reader's side, assistant: the character)."""
    out = []
    for m in messages or []:
        text = re.sub(r"\n\s*\n", "\n", str((m or {}).get("content") or "")).strip()
        if text:
            out.append(f"{user if (m or {}).get('role') == 'user' else name}: {text}")
    return "\n\n".join(out)


def chat_plot(name, persona, scenario, user):
    """The story's plot line for a roleplay turned into a story (shown with the story, used for checks)."""
    t = f"A story made from a roleplay between {name} and {user}.\n{name}: {persona.strip()}"
    if scenario.strip():
        t += f"\nScenario: {scenario.strip()}"
    return t


def chat_story_messages(women, men, plot, words, section, i, total, done, notes="", direction="", user="You"):
    """Turns section i of `total` of a roleplay transcript into story prose."""
    ask = (f"Below is part {i} of {total} of a roleplay chat. Turn it into a story in flowing prose: third person, "
           "past tense, with setting, actions, feelings and sensual detail. Keep every event in the same order and "
           "keep the best lines as quoted dialogue. Never mention a chat, a roleplay, messages or turns. "
           f"\"{user}\" is the other main character: if that is not a real name, give them a fitting name and keep it. "
           "Answer with the story text only, no heading, title or comment.")
    if done.strip():
        ask += " Continue seamlessly from the story text before it; do not repeat it."
    if i == total:
        ask += " This is the last part: the last paragraph must close the story."
    if direction.strip():
        ask += "\n\nWhat the reader wants (the rules above still apply):\n" + direction.strip()
    ask += "\n\nChat part:\n" + section
    msgs = [{"role": "system", "content": system()},
            {"role": "user", "content": brief(women, men, plot, words, notes)}]
    if done.strip():
        msgs.append({"role": "assistant", "content": tail(done, 1200)})
    msgs.append({"role": "user", "content": ask})
    return msgs


def with_previous(notes, previous_end):
    """The writer's extra instructions for a next chapter: the end of the previous part as context."""
    if not (previous_end or "").strip():
        return notes or ""
    ctx = ("This is the next part of a series: a new episode with the same characters and world, not a retelling. "
           "How the previous part ended:\n" + previous_end.strip())
    return (notes.strip() + "\n\n" + ctx) if (notes or "").strip() else ctx


def scenes_messages(women, men, text, count, max_paras=60, words_each=40):
    """Asks the model for `count` scenes to illustrate, from the story's paragraphs (shortened to fit)."""
    paras = paragraphs(text)
    step = max(1, -(-len(paras) // max_paras))
    lines = []
    for i in range(0, len(paras), step):
        w = paras[i].split()
        lines.append(f"{i}. " + " ".join(w[:words_each]) + ("…" if len(w) > words_each else ""))
    cast = "\n".join(x for x in (f"Women: {women.strip()}" if women.strip() else "",
                                 f"Men: {men.strip()}" if men.strip() else "") if x)
    return [{"role": "system", "content": "You choose moments of a story to illustrate. All characters are adults "
                                          "(21+). Answer with JSON only."},
            {"role": "user", "content": (cast + "\n\nThe story's paragraphs (number. start of the paragraph):\n"
                                         + "\n".join(lines)
                                         + f"\n\nPick {count} moments spread over the story. For each give the "
                                           "paragraph number and one sentence describing the picture (place, who, "
                                           "what they do, light). Answer as a JSON list: "
                                           '[{"p": 3, "scene": "..."}]')}]


def parse_scenes(text, n_paras, count):
    """[{p, scene}] from the model's answer (JSON, or 'number. scene' lines), valid paragraphs only."""
    out = []
    m = re.search(r"\[.*\]", text or "", re.S)
    items = []
    if m:
        try:
            import json
            items = [(int(x.get("p")), str(x.get("scene") or "")) for x in json.loads(m.group(0)) if isinstance(x, dict)]
        except Exception:
            items = []
    if not items:
        items = [(int(a), b) for a, b in re.findall(r"(?m)^\s*(\d+)\s*[.:)\-]\s*(.+)$", text or "")]
    for p, scene in items:
        scene = " ".join(scene.split())
        if 0 <= p < n_paras and scene and len(out) < count:
            out.append({"p": p, "scene": scene[:300]})
    return out
