"""Prompt AI: a small chat model turns an idea into a ready-to-run image or video job (prompt, model, LoRAs).

The model sees the catalog (models, LoRAs with their keywords) and must answer in a JSON shape that only
allows names from it; check() then repairs what it got wrong before the app fills the Create or Video tab.
"""
import json
import re

from catalog import categories, family_of, lora_fits
import rules

# The word lists and instruction texts are in builtin_rules.py (re-read when it changes, no restart).
# Ideas or prompts about minors are refused, whatever else they say.
MINOR_RE = rules.rule("minors")

SHAPES = ("portrait", "landscape", "square")

# Modes keep sex and violence apart: sex and BDSM modes refuse gore, killing, torture and non-consent;
# gore mode refuses nudity and sexual content.
MODES = ("sex", "bdsm", "hentai", "pixg", "presex", "ansex", "hesex", "gore", "god")  # god: every LoRA, but sex and gore are still never mixed
SEXUAL_MODES = ("sex", "bdsm", "hentai", "pixg", "presex", "ansex", "hesex")  # hentai: adult anime art, its own models and LoRAs only;
# pixg (Pixel Gorgeous): the owner's hi-res NSFW models and LoRAs, with Sex mode's rules
# presex, ansex, hesex: the owner's own sex modes (their own models and LoRAs), with Sex mode's rules; Prompt AI uses
# the owner's text for the mode when the rules file has one, else Sex mode's (see mode_text).
OWN_SEX_MODES = ("presex", "ansex", "hesex")


MODE_NAMES = {"sex": "Sex", "bdsm": "BDSM", "hentai": "Hentai", "pixg": "PixG", "presex": "PreSex", "ansex": "AnSex",
              "hesex": "HeSex", "gore": "Gore", "god": "God", "any": "Every mode"}


def mode_name(mode):
    """The app's name for a mode ("presex" -> "PreSex")."""
    return MODE_NAMES.get(str(mode or "sex"), str(mode))


def modes_label(category):
    """The app's names for a category's modes: "sex,bdsm" -> ["Sex", "BDSM"]."""
    return [mode_name(c) for c in categories(category or "sex")] or ["Sex"]


def mode_text(mode):
    """Prompt AI's instructions for a mode: the rules file's own text for it, or Sex mode's for the owner's own modes."""
    mode = mode if mode in MODES else "sex"
    if mode in OWN_SEX_MODES:
        try:
            t = rules.prompt_ai_text(mode)
        except Exception:
            t = ""
        return t if (t or "").strip() else rules.prompt_ai_text("sex")
    return rules.prompt_ai_text(mode)
VIOLENCE_RE = rules.rule("violence")
NONCONSENT_RE = rules.rule("nonconsent")
SEX_RE = rules.rule("sexual")


def refuse_for_mode(mode, *texts):
    for t in texts:
        if not t:
            continue
        if mode == "god" and SEX_RE.search(t) and VIOLENCE_RE.search(t):
            raise PromptAIError(rules.message("god_sex_violence", VIOLENCE_RE.search(t).group(0)))
        if mode == "gore" and (m := SEX_RE.search(t)):
            raise PromptAIError(rules.message("gore_sexual", m.group(0)))
        if mode in SEXUAL_MODES and (m := VIOLENCE_RE.search(t)):
            raise PromptAIError(rules.message("sex_violence", m.group(0)))
        if mode in SEXUAL_MODES + ("god",) and (m := NONCONSENT_RE.search(t)):
            raise PromptAIError(rules.message("nonconsent", m.group(0)))


def lora_in_mode(lora, mode):
    cs = categories(lora.get("category", "sex")) or ["sex"]  # one mode or several ("sex,bdsm")
    if mode == "god":  # an idea in God mode is either sexual or gore, never both (see build)
        return any(c in SEXUAL_MODES + ("any",) for c in cs)
    if mode == "hentai":  # anime LoRAs only: the "any" ones are made for photo-real models
        return "hentai" in cs
    return mode in cs or "any" in cs


def model_in_mode(model, mode):
    cs = categories(model.get("category", "any")) or ["any"]
    if mode == "hentai":
        return "hentai" in cs
    return mode == "god" or mode in cs or "any" in cs


def needs_hentai_guard(mode, entries):
    """Hentai mode, or a model or LoRA made for it: the picture gets the hentai adults-only guard. One that is also
    in other modes ("sex,hentai") gets it in Hentai and God mode, and when the mode isn't known."""
    if mode == "hentai":
        return True
    for e in entries:
        cs = categories((e or {}).get("category"))
        if "hentai" in cs and (cs == ["hentai"] or mode in (None, "", "god")):
            return True
    return False


def hentai_guard(prompt, negative):
    """Every hentai picture: adults only (builtin_hentai_rules.py's POSITIVE and NEGATIVE are added)."""
    h = rules.hentai()
    p = str(prompt or "")
    if h["POSITIVE"].lower() not in p.lower():
        p = f"{p.rstrip().rstrip(',')}, {h['POSITIVE']}" if p.strip() else h["POSITIVE"]
    if h["PREFIX"].lower() not in p.lower():  # after a Pony model's score tags, which must lead
        m = re.match(r"\s*(score_\d[\w]*\s*,\s*)*", p)
        p = p[:m.end()] + h["PREFIX"] + ", " + p[m.end():]
    n = str(negative or "")
    if h["NEGATIVE"].lower() not in n.lower():
        n = f"{n.rstrip().rstrip(',')}, {h['NEGATIVE']}" if n.strip() else h["NEGATIVE"]
    return p, n


def check_mix(prompt, categories):
    """For any generate request (Create, Video, Prompt AI): LoRAs and prompt may not put sexual content
    together with gore. categories: the chosen LoRAs' categories. Raises PromptAIError."""
    cats = set(categories)
    sexual = bool(cats & set(SEXUAL_MODES))
    if sexual and "gore" in cats:
        raise PromptAIError(rules.message("lora_gore_with_sex"))
    if sexual and (m := VIOLENCE_RE.search(prompt or "")):
        raise PromptAIError(rules.message("lora_sex_violence", m.group(0)))
    if sexual and (m := NONCONSENT_RE.search(prompt or "")):
        raise PromptAIError(rules.message("lora_nonconsent", m.group(0)))
    if "gore" in cats and (m := SEX_RE.search(prompt or "")):
        raise PromptAIError(rules.message("lora_gore_sexual", m.group(0)))


class PromptAIError(ValueError):
    pass


def refuse_minors(*texts):
    for t in texts:
        if t and (m := MINOR_RE.search(t)):
            raise PromptAIError(rules.message("minors", m.group(0)))


def _lines(entries):
    out = []
    for e in entries:
        kw = ", ".join(e.get("trigger_words") or []) or "none needed"
        title = (e.get("title") or "").split(" (")[0][:70]
        out.append(f"- {e['name']} [{family_of(e)}] {title} | keywords: {kw}")
    return "\n".join(out)


def candidates(idea, target, catalog, mode="sex"):
    """The models and LoRAs an idea may use in this mode: {models, loras, mode, forced} (forced: LoRAs it names).
    Raises PromptAIError for an idea the rules refuse."""
    mode = mode if mode in MODES else "sex"
    refuse_minors(idea)
    refuse_for_mode(mode, idea)
    if mode == "god" and VIOLENCE_RE.search(idea):
        mode = "gore"  # a gore idea in God mode: gore's LoRAs and rules
    video = target == "video"
    # SD 1.5 models are left out unless the idea names one, or names an SD 1.5 LoRA (below).
    pool = [m for m in catalog["models"] if (m.get("arch") in ("wan5b", "wan14b")) == video and model_in_mode(m, mode)]
    models = [m for m in pool if m.get("arch") != "sd15"]
    if not pool:
        raise PromptAIError("There is no video model on the server." if video else "There is no image model.")
    # An idea that names a model ("With lustify-v9: ...") gets that model: the small prompt models
    # otherwise drift to the user's usual one.
    named = [m for m in pool if re.search(r"(?<![\w-])" + re.escape(m["name"]) + r"(?![\w-])", idea, re.I)]
    if len(named) == 1:
        models = named
    # LoRAs named in the idea are always used (a sample of each LoRA); the model must fit all of them.
    named_l = [l for l in catalog["loras"] if lora_in_mode(l, mode) and
               re.search(r"(?<![\w-])" + re.escape(l["name"]) + r"(?![\w-])", idea, re.I)]
    if named_l:
        fits = [m for m in models if all(lora_fits(l, m) for l in named_l)]
        if not fits and len(named) != 1:  # SD 1.5 LoRAs: the SD 1.5 models fit them
            fits = [m for m in pool if all(lora_fits(l, m) for l in named_l)]
        if not fits:
            raise PromptAIError("No model fits all the LoRAs named in the idea: " +
                                ", ".join(l["name"] for l in named_l) + ".")
        models = fits
    if not models:
        raise PromptAIError("There is no video model on the server." if video else "There is no image model.")
    loras = [l for l in catalog["loras"] if lora_in_mode(l, mode) and any(lora_fits(l, m) for m in models)]
    return {"models": models, "loras": loras, "mode": mode, "forced": [l["name"] for l in named_l]}


def build(idea, target, catalog, default_model=None, mode="sex", expert=False):
    """(messages, json_schema, candidates) for an idea. target: "image" or "video"; mode: sex, bdsm, hentai, pixg, gore, god.
    expert: the Complex tab's longer guidance (how to pick the model and LoRAs and build a strong prompt)."""
    cands = candidates(idea, target, catalog, mode)
    models, loras, mode = cands["models"], cands["loras"], cands["mode"]
    video = target == "video"
    named_l = [l for l in loras if l["name"] in cands["forced"]]
    model_lines = "\n".join(f"- {m['name']} [{family_of(m)}] {(m.get('title') or '').split(' (')[0][:70]}"
                            for m in models)
    style = rules.style("video" if video else "image")
    system = (
        f"{mode_text(mode)}\n\n"
        + (f"{EXPERT_VIDEO if video else EXPERT_IMAGE}\n\n" if expert else "")
        + f"{style}\n\nChoose the model that suits the idea best from:\n{model_lines}\n\n"
        f"{rules.style('loras')}\n"
        f"LoRAs:\n{_lines(loras)}\n\n"
        + (f"The idea names these LoRAs, so they MUST be in your answer: {', '.join(l['name'] for l in named_l)}.\n\n"
           if named_l else "")
        + "Answer with JSON only. notes: one short sentence telling the user what you chose and why.")
    names_m = [m["name"] for m in models]
    names_l = [l["name"] for l in loras] or ["none"]
    props = {
        "model": {"type": "string", "enum": names_m},
        "loras": {"type": "array", "items": {"type": "object", "properties": {
            "name": {"type": "string", "enum": names_l}, "weight": {"type": "number"}},
            "required": ["name", "weight"]}},
        "prompt": {"type": "string"},
        "negative_prompt": {"type": "string"},
        "shape": {"type": "string", "enum": list(SHAPES)},
        "notes": {"type": "string"},
    }
    required = ["model", "loras", "prompt", "shape", "notes"]
    if video:
        props["seconds"] = {"type": "integer", "minimum": 2, "maximum": 5}
        required.append("seconds")
    else:
        required.append("negative_prompt")
    schema = {"type": "object", "properties": props, "required": required}
    hint = f" (the user's usual model is {default_model})" if default_model in names_m else ""
    messages = [{"role": "system", "content": system},
                {"role": "user", "content": f"Make a {target}{hint}: {idea.strip()}"}]
    return messages, schema, cands


def check(text, target, candidates):
    """Parse the model's JSON answer and repair it: known names only, LoRAs that fit the model, their
    keywords present in the prompt, sane weights. Raises PromptAIError when nothing usable came back."""
    return check_obj(parse_json(text), target, candidates)


_BOORU_PEOPLE = {"1girl": "a woman", "1woman": "a woman", "1boy": "a man", "1man": "a man"}


def tidy(prompt, loras, family):
    """Small fixes the prompt models often need: a LoRA's file name is not a word the model knows (its keywords
    are), the picture's shape is not part of the prompt, and booru people tags don't suit realistic models."""
    keep = {w.lower() for l in loras for w in l.get("trigger_words") or []}
    parts = [p.strip() for p in prompt.split(",")]
    out = []
    for p in parts:
        low = p.lower()
        if not p or low in SHAPES or low in ("portrait orientation", "landscape orientation"):
            continue
        for l in loras:
            n = l["name"].lower()
            if n not in keep and re.search(r"(?<![\w-])" + re.escape(n) + r"(?![\w-])", low):
                name = re.escape(l["name"])
                tail = r"(?![\w-])(\s+(model|figure|lora|woman))?"
                p = re.sub(r"(?i)\b(a|an|the)\s+((?:[a-z]+\s+){0,2})" + name + tail, r"\1 \2woman", p)
                p = re.sub(r"(?i)^" + name + tail + r"(?=\s+\w)", "a woman", p)  # "deskate2 sits..." -> "a woman sits..."
                p = re.sub(r"(?i)(?<![\w-])" + name + tail, "", p)
                p = re.sub(r"\s{2,}", " ", p).strip()
                low = p.lower()
        if family in ("sdxl", "sd15") and low in _BOORU_PEOPLE:
            p = _BOORU_PEOPLE[low]
        if p and p.lower() not in (x.lower() for x in out):
            out.append(p)
    out = [p for p in out if p.lower() in keep] + [p for p in out if p.lower() not in keep]  # keywords first
    return ", ".join(out) or prompt


def parse_json(text):
    try:
        return json.loads(text[text.index("{"): text.rindex("}") + 1])
    except ValueError:
        raise PromptAIError("The AI did not answer in the expected form: try again.")


def check_obj(r, target, candidates):
    """check() for an answer already parsed (also used on prompts the app sends back to run them)."""
    if not isinstance(r, dict):
        raise PromptAIError("The AI did not answer in the expected form: try again.")
    models = {m["name"]: m for m in candidates["models"]}
    model = r.get("model") if r.get("model") in models else next(iter(models))
    m = models[model]
    prompt = str(r.get("prompt") or "").strip()
    if not prompt:
        raise PromptAIError("The AI returned an empty prompt: try again.")
    refuse_minors(prompt)
    mode = candidates.get("mode", "sex")
    refuse_for_mode(mode, prompt)
    loras, seen = [], set()
    by_name = {l["name"]: l for l in candidates["loras"]}
    forced = [n for n in candidates.get("forced") or [] if n in by_name]
    picked = [x for x in r.get("loras") or [] if isinstance(x, dict)]
    picked = ([next((x for x in picked if x.get("name") == n), {"name": n}) for n in forced]
              + [x for x in picked if x.get("name") not in forced])
    for x in picked:
        l = by_name.get((x or {}).get("name"))
        if not l or l["name"] in seen or not lora_fits(l, m):
            continue
        seen.add(l["name"])
        try:
            w = float(x.get("weight", l.get("default_weight", 0.8)))
        except (TypeError, ValueError):
            w = l.get("default_weight", 0.8)
        loras.append({"name": l["name"], "weight": round(max(0.2, min(1.2, w)), 2)})
        words = l.get("trigger_words") or []
        if words and not any(w_.lower() in prompt.lower() for w_ in words):
            prompt = f"{words[0]}, {prompt.lstrip().lstrip(',')}"  # keywords lead the prompt
        if len(loras) == 4:
            break
    prompt = tidy(prompt, candidates["loras"], family_of(m))
    if family_of(m) == "pony" and "score_9" not in prompt:
        prompt = "score_9, score_8_up, score_7_up, " + prompt
    shape = r.get("shape") if r.get("shape") in SHAPES else "portrait"
    neg = str(r.get("negative_prompt") or "").strip()
    if mode == "gore" and target == "image" and "nsfw" not in neg.lower():
        neg = (neg + ", " if neg else "") + rules.style("gore_negative")
    if needs_hentai_guard(mode, [m] + [l for l in candidates["loras"] if l["name"] in {x["name"] for x in loras}]):
        prompt, neg = hentai_guard(prompt, neg)
    out = {"target": target, "model": model, "loras": loras, "prompt": prompt,
           "negative_prompt": neg or None,
           "shape": shape, "notes": str(r.get("notes") or "").strip()}
    if target == "video":
        try:
            out["seconds"] = max(2, min(5, int(r.get("seconds") or 3)))
        except (TypeError, ValueError):
            out["seconds"] = 3
    return out


# ---------------------------------------------------------------- Complex tab
# The Complex tab writes one prompt or many: first the chat model plans distinct variations of the idea, then
# each variation is written like Prompt AI does, with longer guidance on prompt craft. Every variation and every
# prompt still goes through the same refusals and check() as everywhere else.
MAX_PLAN = 30

EXPERT_IMAGE = """How to write an excellent image prompt:
- Order: LoRA keywords first, then the subject (an adult; keep any person the idea describes exactly the same:
  age, hair, eyes, body), then the outfit with a precise colour and material, the pose or action, the place with
  two or three things seen in it (e.g. "seashells, a driftwood log"), the light, the framing and lens, and last the quality words.
- Never write a LoRA's name in the prompt: write its keywords. Don't write the shape (portrait, square) in it.
- Be concrete and visual: "black lace balconette bra, high-waisted panties" beats "sexy underwear".
  No story, no feelings that can't be seen, no negations in the prompt. 40 to 80 words.
- Style by model family: realistic SDXL models want natural phrases plus photo words ("35mm photo, natural skin
  texture, sharp focus, photorealistic") and "a woman", never tags like 1girl; Pony models start with "score_9, score_8_up, score_7_up" and, for photos,
  "source_real, photo"; Illustrious models want booru-style tags and "masterpiece, best quality, absurdres".
- Model: pick the one whose description fits the idea best; for a realistic photo use a realistic model. If the
  idea names a LoRA, the model must suit that LoRA (same family).
- LoRAs: only ones that clearly serve the idea, usually 0 to 3. A person or face LoRA 0.8-0.95, a pose or concept
  LoRA 0.6-0.8, a style LoRA 0.4-0.7; weights together at most about 2.2. Put each LoRA's keywords in the prompt.
- Negative prompt for the family: realistic SDXL "blurry, lowres, deformed, bad anatomy, bad hands, extra fingers,
  watermark, text, cartoon, 3d render, plastic skin"; Pony "score_4, score_5, score_6, blurry, deformed, bad hands";
  Illustrious "worst quality, low quality, bad anatomy, bad hands, watermark".
- Shape: portrait for one person (full body or half body), landscape for wide scenes or two people, square for
  close-ups."""

EXPERT_VIDEO = """How to write an excellent video prompt:
- One short continuous shot: the subject (an adult; keep any person the idea describes the same), what they
  wear, ONE clear motion described as it happens, the place, the light, and the camera move (slow push-in,
  orbit, handheld follow, static tripod). 30 to 60 words, present tense.
- Motion words matter most: "slowly turns her head and smiles", "walks toward the camera", "hair moving in the wind".
- LoRAs: only video LoRAs that clearly serve the idea, at 0.6-0.9, with their keywords in the prompt.
- Seconds: 3 for a simple motion, up to 5 for a longer one. Shape: portrait for one person, landscape for scenes."""


def plan_messages(idea, count, target, mode):
    """Messages and schema asking for count distinct one-line variations of the idea."""
    refuse_minors(idea)
    refuse_for_mode(mode if mode in MODES else "sex", idea)
    system = (
        f"{mode_text(mode)}\n\n"
        f"You plan a set of {count} different {target}s from one idea. Write {count} variations, one line each "
        "(15 to 35 words), describing what is seen, not how it feels. Keep what the idea fixes the same in every line: the same person and their looks, any "
        "LoRA, model or keyword it names (copy those words exactly). Vary what the idea asks to vary, and otherwise "
        "vary outfit and colour, place, pose or action, light and framing, so no two lines are alike. Spread them "
        "over every option the idea lists (if it says bed, living room and kitchen, use all three about equally). "
        "Each line must be a complete idea on its own. Answer with JSON only.")
    schema = {"type": "object", "properties": {"variations": {
        "type": "array", "items": {"type": "string"}, "minItems": count, "maxItems": count}},
        "required": ["variations"]}
    return [{"role": "system", "content": system},
            {"role": "user", "content": f"The idea: {idea.strip()}"}], schema


def check_plan(text, count, mode, idea):
    """The variations, cleaned: refused ones dropped; the idea itself fills in if too few came back."""
    r = parse_json(text)
    out = []
    for v in r.get("variations") or []:
        v = " ".join(str(v).split())
        if not v or v in out:
            continue
        try:
            refuse_minors(v)
            refuse_for_mode(mode if mode in MODES else "sex", v)
        except PromptAIError:
            continue
        out.append(v[:400])
        if len(out) == count:
            break
    while len(out) < count:
        out.append(idea.strip())
    return out


# ---------------------------------------------------------------- Story tab
# The reader writes freely what they want (characters, what happens); the prompt model turns it into the Story
# creator's fields, with the plot as numbered parts so the story follows them. story.check() applies to the text
# and to the answer, like when a story is started.
STORY_LENGTHS = ("short", "medium", "long")


def story_messages(text, parts=0):
    """Messages and schema to turn the reader's text into {title, women, men, plot_parts, notes, length}."""
    n = max(0, min(12, int(parts or 0)))
    count = f"exactly {n}" if n else "3 to 8 (more for a longer story)"
    system = (
        "You help a reader set up an erotic story about consenting adults (all 21+). They wrote what they want in "
        "their own words. Turn it into the story writer's form, keeping everything they asked for and inventing "
        "only what they left open, in the same spirit:\n"
        "- women: each woman, one line each: name, age (21+), looks, personality, what she wants. Empty if none.\n"
        "- men: each man, the same way. Empty if none.\n"
        f"- plot_parts: {count} parts in order, one line each (20 to 50 words): where it happens and exactly what "
        "happens in that part, so the story moves forward step by step to the ending the reader wants.\n"
        "- notes: the tone, point of view, pace and style the reader asked for (or that suits it), one or two lines.\n"
        "- length: short, medium or long, from what the reader asked (medium if they did not say).\n"
        "- title: a short title, 2 to 6 words.\n"
        "Write in the reader's language. Answer with JSON only.")
    plot_items = {"type": "array", "items": {"type": "string"}}
    if n:
        plot_items.update(minItems=n, maxItems=n)
    schema = {"type": "object", "properties": {
        "title": {"type": "string"}, "women": {"type": "string"}, "men": {"type": "string"},
        "plot_parts": plot_items, "notes": {"type": "string"},
        "length": {"type": "string", "enum": list(STORY_LENGTHS)}},
        "required": ["title", "women", "men", "plot_parts", "notes", "length"]}
    return [{"role": "system", "content": system}, {"role": "user", "content": text.strip()}], schema


def check_story(text, check):
    """The answer as the Story tab's fields: {title, women, men, plot (numbered lines), notes, length}.
    check: story.check, which raises for what stories may not contain."""
    r = parse_json(text)
    clean = lambda v: "\n".join(" ".join(x.split()) for x in str(v or "").splitlines() if x.strip())
    parts = [" ".join(str(p).split()) for p in r.get("plot_parts") or [] if str(p).strip()][:12]
    parts = [re.sub(r"^(part\s*)?\d+[.):]\s*", "", p, flags=re.I) for p in parts]
    if not parts:
        raise PromptAIError("The AI returned no plot: try again.")
    out = {"title": " ".join(str(r.get("title") or "").split())[:80], "women": clean(r.get("women")),
           "men": clean(r.get("men")), "plot": "\n".join(f"{i}. {p}" for i, p in enumerate(parts, 1)),
           "notes": clean(r.get("notes")), "length": r.get("length") if r.get("length") in STORY_LENGTHS else "medium"}
    check(out["women"], out["men"], out["plot"], out["notes"])
    return out
