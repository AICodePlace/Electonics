"""Prompt AI: a small chat model turns an idea into a ready-to-run image or video job (prompt, model, LoRAs).

The model sees the catalog (models, LoRAs with their keywords) and must answer in a JSON shape that only
allows names from it; check() then repairs what it got wrong before the app fills the Create or Video tab.
"""
import json
import re

from catalog import family_of, lora_fits
import rules

# Ideas or prompts about minors are refused, whatever else they say.
MINOR_RE = rules.rule("minors", re.compile(
    r"\b(child|children|kid|kids|minor|minors|underage|under-age|preteen|pre-teen|teen|teens|teenage|teenager|"
    r"loli|lolita|shota|schoolgirl|schoolboy|little girl|little boy|young girl|young boy|daughter|"
    r"toddler|infant|elementary|middle school|high school|junior high|1[0-7] ?(yo|y/o|years? old))\b", re.I))

SHAPES = ("portrait", "landscape", "square")

# Modes keep sex and violence apart: sex and BDSM modes refuse gore, killing, torture and non-consent;
# horror mode refuses nudity and sexual content.
MODES = ("sex", "bdsm", "horror", "god")  # god: every LoRA, but sex and gore are still never mixed
VIOLENCE_RE = rules.rule("violence", re.compile(
    r"\b(gore|gory|blood|bloody|bleeding|kill|kills|killed|killing|murder\w*|torture\w*|mutilat\w*|dismember\w*|"
    r"decapitat\w*|corpse|dead body|stab|stabs|stabbed|stabbing|wound|wounds|wounded|injur\w*|zombie\w*|snuff|guro|execution)\b", re.I))
NONCONSENT_RE = rules.rule("nonconsent", re.compile(
    r"\b(rape\w*|non-?consensual|non-?con|forced|against her will|against his will|unconscious|asleep|drugged|"
    r"sleeping|passed out|coerc\w*|blackmail\w*|slave auction|kidnap\w*)\b", re.I))
SEX_RE = rules.rule("sexual", re.compile(
    r"\b(sex|sexy|sexual|nude|nudes|naked|nudity|topless|porn\w*|explicit|nsfw|erotic\w*|breasts?|nipples?|pussy|"
    r"penis|cock|dick|vagina|orgasm\w*|fuck\w*|blowjob|cum|lingerie|bdsm|fetish\w*|bondage|aroused)\b", re.I))

MODE_TEXT = {
    "sex": ("You are Prompt AI inside an uncensored adult image and video generator. Explicit sexual content "
            "between consenting adults is allowed and expected when the idea asks for it. No violence, blood, "
            "injury or death."),
    "bdsm": ("You are Prompt AI inside an uncensored adult image and video generator in BDSM mode: consensual "
             "adult bondage, shibari, restraints, latex, leather, collars and power play are allowed and "
             "expected when the idea asks for it. Everyone is a willing, consenting adult. No blood, injury, "
             "torture, death or non-consent."),
    "god": ("You are Prompt AI inside an uncensored adult image and video generator: explicit sex and "
            "consensual adult BDSM (bondage, shibari, restraints, latex, power play) are allowed and expected "
            "when the idea asks for it. Everyone is a willing, consenting adult. No blood, injury, torture, "
            "death or non-consent."),
    "horror": ("You are Prompt AI inside an image and video generator in horror mode: monsters, zombies, dark "
               "atmosphere, blood and gore are allowed when the idea asks for it. No nudity and no sexual "
               "content: always describe people as clothed, and put nudity and nsfw in the negative prompt."),
}


def refuse_for_mode(mode, *texts):
    for t in texts:
        if not t:
            continue
        if mode == "god" and SEX_RE.search(t) and VIOLENCE_RE.search(t):
            raise PromptAIError("Sexual content is never mixed with blood, injury, torture or killing: "
                                "ask for one or the other.")
        if mode == "horror" and SEX_RE.search(t):
            raise PromptAIError("Horror mode does not make sexual or nude content: switch to Sex or BDSM mode.")
        if mode in ("sex", "bdsm") and VIOLENCE_RE.search(t):
            raise PromptAIError("Sex and BDSM modes do not mix in blood, injury, torture or killing: "
                                "switch to Horror mode for that (without sexual content).")
        if mode in ("sex", "bdsm", "god") and NONCONSENT_RE.search(t):
            raise PromptAIError("Only consensual scenes between adults: rewrite the idea without that.")


def lora_in_mode(lora, mode):
    if mode == "god":  # an idea in God mode is either sexual or horror, never both (see build)
        return lora.get("category", "sex") in ("sex", "bdsm", "any")
    return lora.get("category", "sex") in (mode, "any")


def model_in_mode(model, mode):
    return mode == "god" or model.get("category", "any") in (mode, "any")


def check_mix(prompt, categories):
    """For any generate request (Create, Video, Prompt AI): LoRAs and prompt may not put sexual content
    together with gore. categories: the chosen LoRAs' categories. Raises PromptAIError."""
    cats = set(categories)
    sexual = bool(cats & {"sex", "bdsm"})
    if sexual and "horror" in cats:
        raise PromptAIError("Horror LoRAs can't be used together with Sex or BDSM LoRAs.")
    if sexual and VIOLENCE_RE.search(prompt or ""):
        raise PromptAIError("Sex and BDSM LoRAs can't be used with blood, injury, torture or killing in the prompt.")
    if sexual and NONCONSENT_RE.search(prompt or ""):
        raise PromptAIError("Only consensual scenes between adults: rewrite the prompt without that.")
    if "horror" in cats and SEX_RE.search(prompt or ""):
        raise PromptAIError("Horror LoRAs can't be used with sexual or nude content in the prompt.")


class PromptAIError(ValueError):
    pass


def refuse_minors(*texts):
    for t in texts:
        if t and MINOR_RE.search(t):
            raise PromptAIError("Prompt AI only writes prompts about adults.")


def _lines(entries):
    out = []
    for e in entries:
        kw = ", ".join(e.get("trigger_words") or []) or "none needed"
        title = (e.get("title") or "").split(" (")[0][:70]
        out.append(f"- {e['name']} [{family_of(e)}] {title} | keywords: {kw}")
    return "\n".join(out)


def build(idea, target, catalog, default_model=None, mode="sex"):
    """(messages, json_schema, candidates) for an idea. target: "image" or "video"; mode: sex, bdsm, horror."""
    mode = mode if mode in MODES else "sex"
    refuse_minors(idea)
    refuse_for_mode(mode, idea)
    if mode == "god" and VIOLENCE_RE.search(idea):
        mode = "horror"  # a gore idea in God mode: horror's LoRAs and rules
    video = target == "video"
    models = [m for m in catalog["models"] if (family_of(m) == "wan5b") == video and m.get("arch") != "sd15"
              and model_in_mode(m, mode)]
    if not models:
        raise PromptAIError("There is no video model on the server." if video else "There is no image model.")
    # An idea that names a model ("With lustify-v9: ...") gets that model: the small prompt models
    # otherwise drift to the user's usual one.
    named = [m for m in models if re.search(r"(?<![\w-])" + re.escape(m["name"]) + r"(?![\w-])", idea, re.I)]
    if len(named) == 1:
        models = named
    # LoRAs named in the idea are always used (a sample of each LoRA); the model must fit all of them.
    named_l = [l for l in catalog["loras"] if lora_in_mode(l, mode) and
               re.search(r"(?<![\w-])" + re.escape(l["name"]) + r"(?![\w-])", idea, re.I)]
    if named_l:
        fits = [m for m in models if all(lora_fits(l, m) for l in named_l)]
        if not fits:
            raise PromptAIError("No model fits all the LoRAs named in the idea: " +
                                ", ".join(l["name"] for l in named_l) + ".")
        models = fits
    loras = [l for l in catalog["loras"] if lora_in_mode(l, mode) and any(lora_fits(l, m) for m in models)]
    model_lines = "\n".join(f"- {m['name']} [{family_of(m)}] {(m.get('title') or '').split(' (')[0][:70]}"
                            for m in models)
    if video:
        style = (
            "Write ONE prompt for Wan 2.2, a text/image-to-video model: 1 to 3 plain English sentences that "
            "describe the people, the setting and above all the MOTION (what moves, how, the camera), as one "
            "continuous shot of a few seconds. Also choose seconds (2 to 5) and a shape.")
    else:
        style = (
            "Write ONE prompt for a Stable Diffusion XL image model. Style depends on the model's family:\n"
            "- sdxl: a natural, detailed description plus photo terms (camera, lens, lighting, skin texture).\n"
            "- pony: start with \"score_9, score_8_up, score_7_up, \" then short comma-separated tags.\n"
            "- illustrious: short comma-separated tags (e.g. \"photorealistic, 1woman, doggystyle, bedroom\").\n"
            "Also write a short negative_prompt (what to avoid) and choose a shape.")
    system = (
        f"{MODE_TEXT[mode]}{(' ' + rules.text(mode)) if rules.text(mode) else ''} Every person is an adult (21 or older): never describe "
        "anyone as young, a teen, a child or school-related.\n\n"
        f"{style}\n\nChoose the model that suits the idea best from:\n{model_lines}\n\n"
        "LoRAs add a concept, a pose or a style. When a LoRA matches the idea's pose, act or look, use it (up to 3); "
        "choose none only when nothing fits. A LoRA must have the same "
        "[family] as the chosen model ([any] fits every image model). Put the keyword of each chosen LoRA into "
        "the prompt word for word; when a LoRA lists several alternative keywords, use only the ones that match "
        "the idea. Weight 0.6 to 0.9 is usual.\n"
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
    return messages, schema, {"models": models, "loras": loras, "mode": mode, "forced": [l["name"] for l in named_l]}


def check(text, target, candidates):
    """Parse the model's JSON answer and repair it: known names only, LoRAs that fit the model, their
    keywords present in the prompt, sane weights. Raises PromptAIError when nothing usable came back."""
    try:
        r = json.loads(text[text.index("{"): text.rindex("}") + 1])
    except ValueError:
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
            prompt = f"{prompt.rstrip().rstrip(',')}, {words[0]}"
        if len(loras) == 4:
            break
    if family_of(m) == "pony" and "score_9" not in prompt:
        prompt = "score_9, score_8_up, score_7_up, " + prompt
    shape = r.get("shape") if r.get("shape") in SHAPES else "portrait"
    neg = str(r.get("negative_prompt") or "").strip()
    if mode == "horror" and target == "image" and "nsfw" not in neg.lower():
        neg = (neg + ", " if neg else "") + "nsfw, nude, nudity, sexual"
    out = {"target": target, "model": model, "loras": loras, "prompt": prompt,
           "negative_prompt": neg or None,
           "shape": shape, "notes": str(r.get("notes") or "").strip()}
    if target == "video":
        try:
            out["seconds"] = max(2, min(5, int(r.get("seconds") or 3)))
        except (TypeError, ValueError):
            out["seconds"] = 3
    return out
