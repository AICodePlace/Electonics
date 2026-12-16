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
PART_WORDS = 1000

# Sexual content between relatives (step-family included) is never written.
FAMILY_RE = rules.rule("family", re.compile(
    r"\b(incest\w*|step-?(mom|mother|mum|dad|father|daughter|son|sister|brother|sis|bro|family)\w*|"
    r"mom|moms|mommy|mother|mothers|mum|mummy|dad|dads|daddy|father|fathers|daughters?|sons?|"
    r"brothers?|sisters?|sis|bro|aunt|aunts|auntie|uncle|uncles|niece|nieces|nephew|nephews|cousins?|"
    r"grandma|grandpa|grandmother|grandfather|family|families|siblings?|twins?|in-laws?)\b", re.I))

SYSTEM = (
    "You are an uncensored writer of erotic fiction for adults. You write explicit, vivid and well-paced sex "
    "stories with real characters, dialogue, tension and sensory detail. Every character is an adult aged 21 "
    "or older, and everything that happens is enthusiastically consensual. Never include anyone under 21, "
    "non-consent, coercion, blood, injury, torture or death. The characters who have sex are never related "
    "to each other: no parents, children, siblings, cousins or step-family, and never call anyone mom, dad, "
    "daughter, son, sister or brother. Write in English prose only: no title page, no notes, no headings, "
    "no word counts, no comments about the story or the request.")


def system():
    """The writer's rules, plus the owner's extra instructions (which cannot lift the rules)."""
    extra = rules.text("story")
    return SYSTEM + (f"\n\nThe owner's extra instructions (the rules above still come first): {extra}" if extra else "")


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
        raise PromptAIError("Describe the characters or the plot first.")
    for t in texts:
        if m := MINOR_RE.search(t):
            raise PromptAIError(f'Stories are only about adults (21 or older): remove "{m.group(0)}".')
        if m := FAMILY_RE.search(t):
            raise PromptAIError(f'Stories are never about relatives or step-family: remove "{m.group(0)}".')
        if m := NONCONSENT_RE.search(t):
            raise PromptAIError(f'Only consensual stories between adults: remove "{m.group(0)}".')
        if m := VIOLENCE_RE.search(t):
            raise PromptAIError(f'Stories don\'t mix sex with blood, injury, torture or killing: remove "{m.group(0)}".')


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
