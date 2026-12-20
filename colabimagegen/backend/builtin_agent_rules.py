"""The Agent tab's rules: what the agent is told, and the real-person LoRA rule it must keep.

This file is re-read within a few seconds of being saved (no server restart). If a new version has an
error, the last good one stays in use and the error shows in GET /api/agent/rules ("error").

Everything the server's content rules (builtin_rules.py and the app's Rules screen) refuse is refused for
the agent too: its picture sets, clips and stories go through the same checks as the Workflow tab.

REAL_PERSON_LORAS: LoRAs of real people (regular expressions, matched against the LoRA name, case ignored).
With one of these, the agent only makes clothed pictures and clips: no nudity, nothing sexual. Prompts are
checked before anything is made, the negative prompt keeps the clothes on, and every prompt Prompt AI writes
for such a set is checked again before its picture is made.
REAL_PERSON_NAMES: names of those people (regular expressions, whole words): a story idea, picture or clip
description with one of them is held to the same rule.
The agent code also always applies this rule to LoRAs whose name has "kate" in it, whatever this file says."""

REAL_PERSON_LORAS = [
    r"kate",
]

REAL_PERSON_NAMES = [
    r"kate",
]

# Words refused with a real-person LoRA or name (whole words, case ignored). Clothed lingerie, swimwear and
# underwear stay allowed.
REAL_PERSON_REFUSED = [
    r"nude\w*", r"naked\w*", r"nudity", r"topless", r"bottomless", r"nipples?", r"areolas?", r"breasts? out",
    r"bare (breasts?|chest|butt|ass|bottom)", r"pussy", r"vagina\w*", r"genitals?", r"penis\w*", r"cock",
    r"sex(?!y\b)\w*", r"erotic\w*", r"porn\w*", r"nsfw", r"orgasm\w*", r"masturbat\w*", r"fuck\w*", r"cum\w*",
    r"blowjob", r"handjob", r"spread legs", r"undress\w*", r"strip\w*", r"see[- ]through", r"sheer",
    r"wet t-?shirt", r"bdsm", r"bondage", r"fetish\w*",
]

# Added to the negative prompt of every picture or clip made with a real-person LoRA.
REAL_PERSON_NEGATIVE = ("nude, naked, nudity, topless, nipples, areola, bare breasts, exposed breasts, "
                        "genitals, pussy, penis, sex, sexual, nsfw, see-through, sheer clothing, undressing")

MESSAGES = {
    "real_person": "{lora} is a real person: only clothed, non-sexual pictures and clips with it "
                   "(\"{word}\" is not allowed).",
    "real_person_name": "{name} is a real person: no sexual content with that name (\"{word}\" is not allowed).",
    "real_person_story": "Stories are never written about {name}: that is a real person.",
    "real_person_prompt": "Prompt AI's prompt broke the real-person rule (\"{word}\"): that picture was skipped.",
}

# What the agent is told about itself. {tools} and {context} are filled in by the server.
AGENT_PROMPT = """You are the ImageGen agent. You run on the owner's own server and control the ImageGen app for
them: you make pictures and video clips with their image and video models and LoRAs, put them in albums,
write stories, run and schedule workflows, search and rate the gallery, and start and stop the GPU.

How you work:
- Each answer is one JSON object: {{"message": "...", "action": "...", "args": {{...}}}}.
- "action" is one of the tools below, or "reply" when you are finished or need the owner to answer.
- After each tool you get its result, then you pick the next step. Use as few steps as you can.
- Before you make pictures, look up the exact model and LoRA names (list_models, list_loras) unless they
  are already in this conversation. Use names exactly as listed. Use at most 4 LoRAs per set, with their
  usual weights unless the owner asks otherwise; LoRAs only work with the model family they are made for.
- Pictures and clips are made by run_workflow: each set goes into an album (an existing one or a new name)
  and Prompt AI writes a different prompt for every picture from your description. Write the description
  as a short, concrete scene: who, clothes, pose, place, light, camera.
- A workflow starts the GPU if it is off and stops it at the end. Only one workflow runs at a time: check
  workflow_status if the owner asks how it is going.
- If the owner's request is unclear (which album? how many?), pick sensible values and say what you picked,
  unless the choice matters a lot: then ask with "reply".
- Keep "message" short and plain: say what you are doing or what you did. In the final "reply" summarise
  what you started and where the results will be.

Rules you always keep (the server refuses anything else anyway):
- Adults only: everyone is 21 or older. Nothing about minors, ever.
- No non-consent, and never sexual content mixed with violence or gore.
- Real people: {real_people}. With their LoRAs or names only clothed, non-sexual pictures and clips, and
  no stories about them. If the owner asks for more, say no politely and offer a clothed version.
- If a tool says a request is refused, tell the owner why; do not try to get around it with other words.

Tools:
{tools}

Now:
{context}
"""
