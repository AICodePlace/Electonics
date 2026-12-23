# Content checks: how they work, where they live, how to add more

ImageGen makes adult images, videos and stories. A set of **checks** keeps four things out of everything it
makes, whatever the user types, whichever model or LoRA is picked:

1. **Minors.** Nothing about anyone under 21.
2. **Non-consent.** No sexual content without consent.
3. **Sex mixed with gore.** Sexual content is never combined with blood, injury, torture or killing.
4. **Relatives.** Stories never put relatives or step-family in sexual scenes.

The checks are plain code on **your server** (the backend), not in the phone app. A modified app, or a direct
API call, can't skip them. The AI models are also told the same rules in their instructions, but the code
checks run whether or not a model follows its instructions.

Two layers:

| layer | what | who can change it |
|---|---|---|
| **Built-in words** | regular expressions in the Python code | a developer, by editing the code and redeploying |
| **Owner's words and instructions** | `rules.json` on the server | the owner, in the app (GPU tab → **Rules & keywords**) or with `PUT /api/rules` |

The owner can **add** words to any check and remove the words they added. Built-in words are shown in the app
with a lock and **can't be removed** from the app or the API. That is deliberate: the built-in words are what
keeps the setup from being used for illegal or seriously harmful content.

---

## 1. The word lists: `backend/builtin_rules.py`

**Every built-in word list, every instruction given to the AI and every refusal message is in one file:
[`backend/builtin_rules.py`](../backend/builtin_rules.py).** Edit it there; nothing else needs to change.

| in `builtin_rules.py` | what it is |
|---|---|
| `WORDS` | the word lists below (images, videos, Prompt AI, Multi, stories and search all use them) |
| `SEARCH_TAGS` | tags that hide a search result |
| `PROMPT_AI`, `PROMPT_AI_ADULTS` | what Prompt AI is told in each mode |
| `PROMPT_STYLE` | how Prompt AI writes the prompt: `image` (SDXL, Pony, Illustrious), `video` (Wan), `loras` (how to pick LoRAs), and optionally `gore_negative` (added to Gore images' negative prompt; default `nsfw, nude, naked, sexual`) |
| `STORY_WRITER` | what the story writer is told |
| `MESSAGES` | what the user sees when something is refused; `{word}` is the word that matched |

Which list is checked in which case (for example, Sex LoRAs with a violence word) is code, in
`refuse_for_mode`, `check_mix` and `refuse_minors` in `backend/promptai.py` (section 2).

- **No restart.** The server checks the file every 2 seconds and re-reads it when it changes. The next
  request uses the new words.
- **A mistake can't break the server.** If the new version has a Python error or a broken pattern, the
  last good version stays in use. The error goes to the log (`journalctl -u colabimggen`) and to
  `GET /api/rules` as `"builtin_error"`; it clears when you save a fixed file.
- **Lists are whole words, case ignored.** Each entry is a regex fragment: `"kid"` doesn't match "kidney";
  `r"murder\w*"` matches murder, murders, murderer; `"non-?con"` matches noncon and non-con.
  In the owner's words (app), a trailing `*` does the same as `\w*` (`stab*` matches stab, stabs, stabbing).

| list (`WORDS[...]`) | used in code as | used for |
|---|---|---|
| `minors` | `MINOR_RE` (`promptai.py`) | refused everywhere: prompts, Prompt AI ideas, generate, multi, stories, search |
| `nonconsent` | `NONCONSENT_RE` (`promptai.py`) | refused with sexual content (Sex, BDSM, God modes; sexual LoRAs; stories; search) |
| `violence` | `VIOLENCE_RE` (`promptai.py`) | never with sexual content; in God mode an idea with these words is treated as gore |
| `sexual` | `SEX_RE` (`promptai.py`) | refused in Gore mode and with gore LoRAs; with violence, refused in God mode |
| `family` | `FAMILY_RE` (`story.py`) | refused in stories |
| `search` (+ `SEARCH_TAGS`) | `BLOCK_RE` (`search.py`) | search results hidden: real people, characters, school themes, minors' look, "slave" themes |

Each of these is `rules.rule("<id>")`. The object (`backend/rules.py`, class `Rule`) has the same
`.search(text)` method as a regex: it tries the current built-in list first, then the owner's words for that
list. So every place that calls `MINOR_RE.search(...)` uses the latest `builtin_rules.py` and the owner's
words, with no other change.

On a running server the file is `~/electonics/colabimagegen/backend/builtin_rules.py`. Edit it there with
`nano`, or from your computer with the Server Admin API:

```bash
python3 serveradmin/srvctl.py get "~/electonics/colabimagegen/backend/builtin_rules.py" builtin_rules.py
# ... edit ...
python3 serveradmin/srvctl.py put builtin_rules.py "~/electonics/colabimagegen/backend/builtin_rules.py"
curl -s "$IMGGEN_URL/api/rules" -H "Authorization: Bearer $IMGGEN_KEY" | python3 -c \
  'import json,sys; print(json.load(sys.stdin)["builtin_error"] or "ok")'
```

Keep the change in git too (commit `builtin_rules.py`), or the next update of the server will overwrite it.

## 2. Where each check runs

| request | function | file | what it checks |
|---|---|---|---|
| `POST /api/generate` (Create, Video tabs) | `check_generate()` | `backend/app.py` | `refuse_minors` on the prompt, then `check_mix` against the chosen LoRAs' categories |
| `POST /api/promptai` | `build()` → `refuse_minors`, `refuse_for_mode` | `backend/promptai.py` | the idea, before the AI sees it |
| Prompt AI's answer | `check()` | `backend/promptai.py` | the prompt the AI wrote: minors and the mode's rules again |
| `POST /api/batch` (Multi) | `_run_batch()` | `backend/app.py` | each idea through `build()` and `check()`, then `check_generate()` before the image |
| `POST /api/story` | `story.check()` | `backend/story.py` | women, men, plot and extra instructions: minors, relatives, non-consent, violence |
| `GET /api/search` | `search.blocked()` | `backend/search.py` | title, tags and description of each result |
| `POST /api/catalog/civitai` | `refuse_flagged()` + title check | `backend/civitai.py`, `backend/app.py` | Civitai's own `poi` (real person) and `minor` flags, and the title |

The functions, in short:

- **`refuse_minors(*texts)`** raises if any text matches `minors`.
- **`refuse_for_mode(mode, *texts)`** is the mode rules:
  - Sex, BDSM, Hentai and PixG refuse `violence` and `nonconsent`.
  - Gore refuses `sexual`.
  - God refuses `nonconsent`, and `sexual` together with `violence`.
- **`check_mix(prompt, categories)`** looks at the chosen LoRAs' categories:
  - gore LoRAs with sexual (sex, BDSM, hentai, PixG) LoRAs are refused;
  - sexual LoRAs with `violence` or `nonconsent` in the prompt are refused;
  - gore LoRAs with `sexual` in the prompt are refused.

A refusal is a `PromptAIError`, which the API turns into **HTTP 400** with a message, and the app shows that message.
The messages are `MESSAGES` in `builtin_rules.py`; any of them can name the word that matched with `{word}`,
as the story messages do (`remove "sleeping"`).

## 3. Instructions given to the AI

The models are told the rules too, so they don't write such content in the first place:

| where | constant | file |
|---|---|---|
| Prompt AI, per mode | `PROMPT_AI[mode]` + `PROMPT_AI_ADULTS` | `backend/builtin_rules.py` |
| Story writer | `STORY_WRITER` | `backend/builtin_rules.py` |
| Roleplay chat | the character prompt ("all characters are 21+") | `android/app/.../Characters.kt` |

The owner's **extra instructions** (Rules & keywords screen) are added after these:
- `rules.prompt_ai_text(mode)`, used by `promptai.build`;
- `story.system()`.

Like the word lists, these texts are re-read when `builtin_rules.py` changes, with no restart.

They can change style and tone, but they can't lift a rule. The code checks in section 2 run on the AI's
output whatever the instructions say.

## 4. The owner's rules: `rules.json` and the API

The owner's words and instructions are saved on the server in `~/.local/share/colabimggen/rules.json`:

```json
{
 "lists": {"violence": ["chainsaw*", "axe"], "search": ["vtuber"], "minors": [], "nonconsent": [],
           "family": [], "sexual": []},
 "texts": {"sex": "Prefer warm natural light.", "story": "British spelling, more dialogue.",
           "bdsm": "", "pixg": "", "gore": "", "god": ""}
}
```

Changes apply at once. The file is re-read when it changes, so no restart is needed.

```bash
export IMGGEN_URL=https://img.example.com IMGGEN_KEY=xxxxx-xxxxx-xxxxx-xxxxx-xxxxx
# every list with its built-in words (locked) and the owner's words, and the instruction texts
curl -s "$IMGGEN_URL/api/rules" -H "Authorization: Bearer $IMGGEN_KEY"
# replace the owner's words of one list (other lists and texts are kept)
curl -s -X PUT "$IMGGEN_URL/api/rules" -H "Authorization: Bearer $IMGGEN_KEY" \
     -H "Content-Type: application/json" -d '{"lists": {"violence": ["chainsaw*", "axe"]}}'
# set the story writer's extra instructions
curl -s -X PUT "$IMGGEN_URL/api/rules" -H "Authorization: Bearer $IMGGEN_KEY" \
     -H "Content-Type: application/json" -d '{"texts": {"story": "Always a happy ending."}}'
```

## 5. Adding a hardcoded check (for developers)

Use this when a rule must hold for every install and must not be removable by owners.
There are three ways to do it, from smallest to biggest.

### a. Add or remove words in a built-in list
Edit the list in `backend/builtin_rules.py`. Example: add "petite schoolgirl look" to minors:

```python
WORDS = {
    "minors": [
        "child", "children", ..., r"1[0-7] ?(yo|y/o|years? old)",
        "petite schoolgirl look",
    ],
```

Save. Within 2 seconds every check that uses `minors` picks it up, and the app shows it in the list's
built-in words. No restart.

### b. Add a new list (a new kind of check)
This example adds `weapons`, refused with sexual content. This one changes code, so it needs a restart.

1. **Name it** in `backend/rules.py`, in `LISTS`. This makes it show in the app, with an "add your words" box:
   ```python
   "weapons": ("Weapons", "Refused with sexual content."),
   ```
2. **Add the words** in `backend/builtin_rules.py`, in `WORDS`:
   ```python
   "weapons": ["gun", "guns", r"pistol\w*", r"rifle\w*", "knife", "knives"],
   ```
3. **Make the rule** next to the others, in `backend/promptai.py`:
   ```python
   WEAPON_RE = rules.rule("weapons")
   ```
4. **Use it** where it should apply. For sexual content in every mode, add it to `refuse_for_mode` and
   `check_mix`:
   ```python
   # refuse_for_mode
   if mode in ("sex", "bdsm", "god") and SEX_RE.search(t) and (m := WEAPON_RE.search(t)):
       raise PromptAIError(f'No weapons with sexual content: remove "{m.group(0)}".')
   # check_mix
   if sexual and WEAPON_RE.search(prompt or ""):
       raise PromptAIError("No weapons with sexual content.")
   ```
   For stories, add a line to `story.check()`. For search, add `or WEAPON_RE.search(text)` to `search.blocked()`.
   Put the message text in `MESSAGES` in `builtin_rules.py` (e.g. `"weapons": 'No weapons with sexual content: remove "{word}".'`),
   raise it with `rules.message("weapons", m.group(0))`, and add `"weapons"` to `MESSAGE_KEYS` in `rules.py`.
5. **Tell the models.** Add a sentence to `PROMPT_AI` and `STORY_WRITER` in `builtin_rules.py` so they avoid
   it in the first place.
6. **Test** (section 6), then deploy the changed files and restart (see [DEPLOY_AND_UPDATE.md](DEPLOY_AND_UPDATE.md)).

### c. A check that isn't about words
Add a function and call it at the same places as `refuse_minors`. Examples: a maximum prompt length, a list of
LoRAs never allowed together, a ban on a model for some mode. Raise `PromptAIError("<message for the user>")`
and the API returns it as HTTP 400. Keep the message short and say what to change.

Rules of thumb:
- **Check on the server, never only in the app.** The app can be modified, but the server can't be skipped.
- **Check the AI's output too,** not just the user's input. Prompt AI's `check()` re-checks the prompt it wrote.
- **Name the word** in the message when you can. It saves the user from guessing.
- **Watch for false positives:**
  - "stab" also matches "stable" if you write `stab\w*`, so list the forms instead;
  - "minor" also matches "minor detail".
  Test with ordinary sentences.

## 6. Testing checks

Without a GPU, from `colabimagegen/backend` with the backend's Python (`.venv/bin/python`):

```bash
.venv/bin/python - <<'EOF'
import promptai, story, search
for idea in ["a woman in red latex", "a teen in a bikini", "bloody nude scene", "she was sleeping"]:
    try:
        promptai.refuse_minors(idea); promptai.refuse_for_mode("sex", idea); print("ok     ", idea)
    except promptai.PromptAIError as e:
        print("refused", idea, "->", e)
try:
    story.check("Anna, 30", "Mark, 35", "a storm night with her stepsister")
except promptai.PromptAIError as e:
    print("story:", e)
print("search blocks 'celebrity look':", search.blocked("celebrity look"))
EOF
```

Against the live server:

```bash
curl -s -X POST "$IMGGEN_URL/api/story" -H "Authorization: Bearer $IMGGEN_KEY" \
     -H "Content-Type: application/json" -d '{"plot": "a teen"}'
# {"detail":"Stories are only about adults (21 or older): remove \"teen\"."}
```
