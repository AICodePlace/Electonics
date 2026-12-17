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


def messages(women, men, plot, words, part, total, so_far, beats=None, notes=""):
    """The chat messages for part `part` (1-based) of `total`."""
    size = round(words / total)
    beats = beats or [""] * total
    plan = "\n".join(f"{i}. {b}" for i, b in enumerate(beats, 1) if b)
    msgs = [{"role": "system", "content": system()},
            {"role": "user", "content": brief(women, men, plot, words, notes)
             + (f"\n\nThe plan, one beat per part:\n{plan}" if plan else "")}]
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
    """Applies {title?, text?, kept?, bookmark?} to a story record; ValueError while it is being written.
    A text edit keeps the previous text in prev_text."""
    import time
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
