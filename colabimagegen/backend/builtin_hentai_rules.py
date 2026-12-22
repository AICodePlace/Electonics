"""Hentai mode rules: Prompt AI's instructions for the mode and the adults-only guard on every hentai picture.
The owner may edit this file on the server: it is re-read within a few seconds of being saved, with no restart
(if the new version has an error, the last good one stays in use). The minors word list and the adults rule of
builtin_rules.py apply in this mode too; this file only adds to them."""

# Prompt AI's instructions in Hentai mode (the owner's extra text from the Rules screen and the adults rule follow).
PROMPT_AI = (
    "Hentai mode: explicit adult anime and manga art (consenting adults only). Write the prompt in the anime "
    "tag style the model expects (Danbooru-like tags, comma separated): the characters, their bodies, the act, "
    "the pose, the setting, the lighting, the art style. Every character is a grown woman or man with an adult "
    "body and adult proportions: write 'adult', 'mature' and adult body tags for each one. Never describe anyone "
    "as small, young-looking, childlike or in a school setting. No violence, gore or non-consent."
)

# The final prompt of every picture made in Hentai mode or with a hentai model or LoRA is:
#   PREFIX, <the prompt Prompt AI or you wrote>, POSITIVE
# (Pony models also get their score_9... tags first.) Each part is added once.
PREFIX = "masterpiece, best quality, amazing quality, very aesthetic, absurdres, explicit"
POSITIVE = "adult, mature female, mature male, adult proportions"

# The final negative prompt of every such picture: <the negative prompt written for it>, NEGATIVE.
NEGATIVE = ("loli, shota, child, children, kid, young, teen, teenager, underage, petite child, flat chest child, "
            "school uniform, randoseru, toddler, baby face, "
            "lowres, worst quality, low quality, bad anatomy, bad hands, extra fingers, missing fingers, "
            "deformed, blurry, jpeg artifacts, watermark, signature, text, censored, mosaic censoring")
