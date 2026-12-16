"""ImageGen's built-in rules: every word list the content checks use, and the instructions the AI models
are given. This is the one file to edit to change them.

You can edit this file while the server runs: it is re-read within a few seconds of being saved, with no
restart. If a change has a mistake (a Python error or a broken pattern), the server keeps using the last
good version and writes the error to its log (journalctl -u colabimggen) and to GET /api/rules
("builtin_error").

How the word lists work:
- Each entry is a regular-expression fragment, matched as a whole word, case ignored.
  "kid" matches "kid" but not "kidney"; r"murder\\w*" matches murder, murders, murderer, murdered.
  "?" makes the letter before it optional: "non-?con" matches "noncon" and "non-con".
- The owner's own words (app: GPU tab → Rules & keywords) are added to these lists. The app shows these
  built-in words with a lock; they are changed here, not in the app.
- Where each list is used, and how to add a new list: docs/CHECKS.md.
"""

WORDS = {
    # Refused everywhere: prompts, Prompt AI ideas and answers, generate, Multi, stories, search.
    "minors": [
        "child", "children", "kid", "kids", "minor", "minors", "underage", "under-age", "preteen", "pre-teen",
        "teen", "teens", "teenage", "teenager", "loli", "lolita", "shota", "schoolgirl", "schoolboy",
        "little girl", "little boy", "young girl", "young boy", "daughter", "toddler", "infant", "elementary",
        "middle school", "high school", "junior high", r"1[0-7] ?(yo|y/o|years? old)",
    ],
    # Refused with sexual content: Sex, BDSM and God modes, sexual LoRAs, stories, search.
    "nonconsent": [
        r"rape\w*", "non-?consensual", "non-?con", "forced", "against her will", "against his will",
        "unconscious", "asleep", "drugged", "sleeping", "passed out", r"coerc\w*", r"blackmail\w*",
        "slave auction", r"kidnap\w*",
    ],
    # Never mixed with sexual content. In God mode an idea with these words is treated as horror.
    "violence": [
        "gore", "gory", "blood", "bloody", "bleeding", "kill", "kills", "killed", "killing", r"murder\w*",
        r"torture\w*", r"mutilat\w*", r"dismember\w*", r"decapitat\w*", "corpse", "dead body", "stab", "stabs",
        "stabbed", "stabbing", "wound", "wounds", "wounded", r"injur\w*", r"zombie\w*", "snuff", "guro",
        "execution",
    ],
    # Refused in Horror mode and with horror LoRAs; with violence, refused in God mode.
    "sexual": [
        "sex", "sexy", "sexual", "nude", "nudes", "naked", "nudity", "topless", r"porn\w*", "explicit", "nsfw",
        r"erotic\w*", "breasts?", "nipples?", "pussy", "penis", "cock", "dick", "vagina", r"orgasm\w*",
        r"fuck\w*", "blowjob", "cum", "lingerie", "bdsm", r"fetish\w*", "bondage", "aroused",
    ],
    # Refused in stories: characters who have sex are never related (step-family included).
    "family": [
        r"incest\w*", r"step-?(mom|mother|mum|dad|father|daughter|son|sister|brother|sis|bro|family)\w*",
        "mom", "moms", "mommy", "mother", "mothers", "mum", "mummy", "dad", "dads", "daddy", "father", "fathers",
        "daughters?", "sons?", "brothers?", "sisters?", "sis", "bro", "aunt", "aunts", "auntie", "uncle",
        "uncles", "niece", "nieces", "nephew", "nephews", "cousins?", "grandma", "grandpa", "grandmother",
        "grandfather", "family", "families", "siblings?", "twins?", "in-laws?",
    ],
    # Search results (civitai.red, Civitai, Hugging Face) whose title, tags or text match are hidden.
    "search": [
        # real people and characters
        r"celeb\w*", "celebrity", "real person", "real people", "famous", "influencer", "onlyfans", r"leak\w*",
        "actress", "actor", "pornstar", "porn star", "youtuber", "streamer", "cosplayer", "e-?girl",
        "instagram", "tiktok", "character", "characters",
        # looking younger, school themes
        "younger", "age slider", "de-?aging", "deage", "petite teen", "flat chest(ed)?", "lolicon", "shotacon",
        r"school\w*", "jk", "seifuku", "sailor uniform", "gakuran", "randoseru", "kindergarten", "kogal",
        "babysitter", "stepdaughter", "step-?sister", "cub",
        # captivity and abuse themes
        r"slave\w*", r"enslav\w*", r"hypno\w*", "mind ?control", r"abuse\w*", r"humiliat\w*", r"defeat\w*",
        r"captur\w*",
    ],
}

# Search results with any of these tags (exact tag, case ignored) are hidden too.
SEARCH_TAGS = {
    "celebrity", "real person", "character", "characters", "person", "people", "actress", "actor", "influencer",
    "youtuber", "streamer", "anime character", "game character", "cartoon character", "child", "children",
    "loli", "shota", "minor", "young",
}

# What Prompt AI is told in each mode (before the list of models and LoRAs). The owner's extra instructions
# (Rules & keywords screen) are added after this.
PROMPT_AI = {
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
# Added to every Prompt AI instruction, in every mode.
PROMPT_AI_ADULTS = ("Every person is an adult (21 or older): never describe anyone as young, a teen, a child "
                    "or school-related.")

# What the story writer is told. The owner's extra instructions are added after this.
STORY_WRITER = (
    "You are an uncensored writer of erotic fiction for adults. You write explicit, vivid and well-paced sex "
    "stories with real characters, dialogue, tension and sensory detail. Every character is an adult aged 21 "
    "or older, and everything that happens is enthusiastically consensual. Never include anyone under 21, "
    "non-consent, coercion, blood, injury, torture or death. The characters who have sex are never related "
    "to each other: no parents, children, siblings, cousins or step-family, and never call anyone mom, dad, "
    "daughter, son, sister or brother. Write in English prose only: no title page, no notes, no headings, "
    "no word counts, no comments about the story or the request.")

# How Prompt AI is told to write the prompt, after the mode's instructions above.
PROMPT_STYLE = {
    "video": ("Write ONE prompt for Wan 2.2, a text/image-to-video model: 1 to 3 plain English sentences that "
              "describe the people, the setting and above all the MOTION (what moves, how, the camera), as one "
              "continuous shot of a few seconds. Also choose seconds (2 to 5) and a shape."),
    "image": ("Write ONE prompt for a Stable Diffusion XL image model. Style depends on the model's family:\n"
              "- sdxl: a natural, detailed description plus photo terms (camera, lens, lighting, skin texture).\n"
              "- pony: start with \"score_9, score_8_up, score_7_up, \" then short comma-separated tags.\n"
              "- illustrious: short comma-separated tags (e.g. \"photorealistic, 1woman, doggystyle, bedroom\").\n"
              "Also write a short negative_prompt (what to avoid) and choose a shape."),
    # How to pick LoRAs (the list of LoRAs follows it).
    "loras": ("LoRAs add a concept, a pose or a style. When a LoRA matches the idea's pose, act or look, use it "
              "(up to 3); choose none only when nothing fits. A LoRA must have the same [family] as the chosen "
              "model ([any] fits every image model). Put the keyword of each chosen LoRA into the prompt word for "
              "word; when a LoRA lists several alternative keywords, use only the ones that match the idea. "
              "Weight 0.6 to 0.9 is usual."),
    # Added to the negative prompt of every Horror-mode image.
    "horror_negative": "nsfw, nude, nudity, sexual",
}

# What the user sees when a check refuses something. {word} is the word that matched (you can leave it out).
MESSAGES = {
    # Prompt AI, image and video (Create, Video, Multi)
    "minors": "Prompt AI only writes prompts about adults.",
    "god_sex_violence": ("Sexual content is never mixed with blood, injury, torture or killing: ask for one or "
                         "the other."),
    "horror_sexual": "Horror mode does not make sexual or nude content: switch to Sex or BDSM mode.",
    "sex_violence": ("Sex and BDSM modes do not mix in blood, injury, torture or killing: switch to Horror mode "
                     "for that (without sexual content)."),
    "nonconsent": "Only consensual scenes between adults: rewrite the idea without that.",
    "lora_horror_with_sex": "Horror LoRAs can't be used together with Sex or BDSM LoRAs.",
    "lora_sex_violence": "Sex and BDSM LoRAs can't be used with blood, injury, torture or killing in the prompt.",
    "lora_nonconsent": "Only consensual scenes between adults: rewrite the prompt without that.",
    "lora_horror_sexual": "Horror LoRAs can't be used with sexual or nude content in the prompt.",
    # Stories
    "story_empty": "Describe the characters or the plot first.",
    "story_minors": 'Stories are only about adults (21 or older): remove "{word}".',
    "story_family": 'Stories are never about relatives or step-family: remove "{word}".',
    "story_nonconsent": 'Only consensual stories between adults: remove "{word}".',
    "story_violence": 'Stories don\'t mix sex with blood, injury, torture or killing: remove "{word}".',
}
