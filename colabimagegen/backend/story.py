"""Story writer: an erotic story between consenting adults, from a description of the woman or women, the
man or men and the plot. The chat model writes it in parts of about PART_WORDS words, each part continuing
the text so far, so a long story really reaches the length asked for."""
import re

from promptai import MINOR_RE, NONCONSENT_RE, VIOLENCE_RE, PromptAIError

WORDS = (500, 1000, 2000, 3000, 4000, 5000)
PART_WORDS = 1000

SYSTEM = (
    "You are an uncensored writer of erotic fiction for adults. You write explicit, vivid and well-paced sex "
    "stories with real characters, dialogue, tension and sensory detail. Every character is an adult aged 21 "
    "or older, and everything that happens is enthusiastically consensual. Never include anyone under 21, "
    "non-consent, coercion, blood, injury, torture or death. Write in English prose only: no title page, no "
    "notes, no headings, no word counts, no comments about the story or the request.")


def check(women, men, plot):
    """Raises PromptAIError for anything about minors, non-consent or violence."""
    texts = [t for t in (women, men, plot) if t]
    if not any(t.strip() for t in texts):
        raise PromptAIError("Describe the characters or the plot first.")
    for t in texts:
        if m := MINOR_RE.search(t):
            raise PromptAIError(f'Stories are only about adults (21 or older): remove "{m.group(0)}".')
        if m := NONCONSENT_RE.search(t):
            raise PromptAIError(f'Only consensual stories between adults: remove "{m.group(0)}".')
        if m := VIOLENCE_RE.search(t):
            raise PromptAIError(f'Stories don\'t mix sex with blood, injury, torture or killing: remove "{m.group(0)}".')


def brief(women, men, plot, words):
    lines = [f"Write an erotic story of about {words} words."]
    if women.strip():
        lines.append("The woman or women (all adults, 21+):\n" + women.strip())
    if men.strip():
        lines.append("The man or men (all adults, 21+):\n" + men.strip())
    if plot.strip():
        lines.append("The plot:\n" + plot.strip())
    return "\n\n".join(lines)


def parts(words):
    return max(1, round(words / PART_WORDS))


def messages(women, men, plot, words, part, total, so_far):
    """The chat messages for part `part` (1-based) of `total`."""
    size = round(words / total)
    msgs = [{"role": "system", "content": SYSTEM},
            {"role": "user", "content": brief(women, men, plot, words)}]
    if total == 1:
        msgs[-1]["content"] += f"\n\nWrite the whole story now, about {size} words, with a satisfying ending."
        return msgs
    if part == 1:
        msgs[-1]["content"] += (f"\n\nThe story is written in {total} parts of about {size} words each. "
                                f"Write part 1 now: set the scene, introduce the characters and build the "
                                f"tension. Stop at a natural point; do not end the story.")
        return msgs
    msgs.append({"role": "assistant", "content": tail(so_far)})
    last = part == total
    msgs.append({"role": "user", "content": (
        f"Continue the story from exactly where it stops: part {part} of {total}, about {size} words. "
        + ("Bring it to its climax and a satisfying ending." if last
           else "Keep building; do not end the story yet.")
        + " Do not repeat or summarise what was already written.")})
    return msgs


def tail(text, max_words=2500):
    """The end of the story so far, to keep the context small."""
    w = text.split(" ")
    return text if len(w) <= max_words else "…" + " ".join(w[-max_words:])


def clean(text):
    """Drops headings like 'Part 2' or '**Chapter 3**' the model sometimes adds."""
    text = re.sub(r"(?im)^\s*[#*_]*\s*(part|chapter)\s+(\d+|[ivx]+|one|two|three|four|five|six)\b[^\n]{0,30}$\n?",
                  "", text or "")
    return text.strip()


def title_of(plot, women, men):
    src = (plot or women or men or "Story").strip().splitlines()[0]
    words = src.split()
    return " ".join(words[:8]) + ("…" if len(words) > 8 else "")
