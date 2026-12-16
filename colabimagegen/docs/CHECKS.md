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

## 1. The word lists

All lists match **whole words, case ignored**. In the owner's words, a trailing `*` matches any ending
(`stab*` matches stab, stabs, stabbing).

| list (`id`) | built-in regex | file | used for |
|---|---|---|---|
| `minors` | `MINOR_RE` | `backend/promptai.py` | refused everywhere: prompts, Prompt AI ideas, generate, multi, stories, search |
| `nonconsent` | `NONCONSENT_RE` | `backend/promptai.py` | refused with sexual content (Sex, BDSM, God modes; sexual LoRAs; stories; search) |
| `violence` | `VIOLENCE_RE` | `backend/promptai.py` | never with sexual content; in God mode an idea with these words is treated as horror |
| `sexual` | `SEX_RE` | `backend/promptai.py` | refused in Horror mode and with horror LoRAs; with violence, refused in God mode |
| `family` | `FAMILY_RE` | `backend/story.py` | refused in stories |
| `search` | `BLOCK_RE`, `SLAVE_RE` (+ `BLOCK_TAGS`) | `backend/search.py` | search results hidden: real people, characters, school themes, minors' look, "slave" themes |

Each built-in regex is wrapped with `rules.rule("<id>", re.compile(...))`. The wrapper (`backend/rules.py`,
class `Rule`) has the same `.search(text)` method as a regex: it tries the built-in regex first, then the
owner's words for that list. So every place that calls `MINOR_RE.search(...)` also checks the owner's words,
with no other change.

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
  - Sex and BDSM refuse `violence` and `nonconsent`.
  - Horror refuses `sexual`.
  - God refuses `nonconsent`, and `sexual` together with `violence`.
- **`check_mix(prompt, categories)`** looks at the chosen LoRAs' categories:
  - horror LoRAs with sex or BDSM LoRAs are refused;
  - sex or BDSM LoRAs with `violence` or `nonconsent` in the prompt are refused;
  - horror LoRAs with `sexual` in the prompt are refused.

A refusal is a `PromptAIError`, which the API turns into **HTTP 400** with a message, and the app shows that message.
Story refusals name the word that matched, for example `remove "sleeping"`.

## 3. Instructions given to the AI

The models are told the rules too, so they don't write such content in the first place:

| where | constant | file |
|---|---|---|
| Prompt AI, per mode | `MODE_TEXT` (+ "every person is an adult (21 or older)") | `backend/promptai.py` |
| Story writer | `SYSTEM` | `backend/story.py` |
| Roleplay chat | the character prompt ("all characters are 21+") | `android/app/.../Characters.kt` |

The owner's **extra instructions** (Rules & keywords screen) are added after these:
- `rules.text(mode)` in `promptai.build`;
- `rules.text("story")` in `story.system()`.

They can change style and tone, but they can't lift a rule. The code checks in section 2 run on the AI's
output whatever the instructions say.

## 4. The owner's rules: `rules.json` and the API

The owner's words and instructions are saved on the server in `~/.local/share/colabimggen/rules.json`:

```json
{
 "lists": {"violence": ["chainsaw*", "axe"], "search": ["vtuber"], "minors": [], "nonconsent": [],
           "family": [], "sexual": []},
 "texts": {"sex": "Prefer warm natural light.", "story": "British spelling, more dialogue.",
           "bdsm": "", "horror": "", "god": ""}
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

### a. Add words to an existing built-in list
Edit the regex, keeping `\b(...)\b` and `re.I`. Example: add "petite schoolgirl look" to minors:

```python
# backend/promptai.py
MINOR_RE = rules.rule("minors", re.compile(
    r"\b(child|children|kid|kids|...|1[0-7] ?(yo|y/o|years? old)|petite schoolgirl look)\b", re.I))
```

Every check that uses `minors` picks it up. The app shows it in the list's built-in words.

### b. Add a new list (a new kind of check)
This example adds `weapons`, refused with sexual content.

1. **Name it** in `backend/rules.py`, in `LISTS`. This makes it show in the app, with an "add your words" box:
   ```python
   "weapons": ("Weapons", "Refused with sexual content."),
   ```
2. **Define the built-in words** next to the other regexes, in `backend/promptai.py`:
   ```python
   WEAPON_RE = rules.rule("weapons", re.compile(r"\b(gun|guns|pistol\w*|rifle\w*|knife|knives)\b", re.I))
   ```
3. **Use it** where it should apply. For sexual content in every mode, add it to `refuse_for_mode` and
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
4. **Tell the models.** Add a sentence to `MODE_TEXT` and to `story.SYSTEM` so they avoid it in the first place.
5. **Test** (section 6), then deploy the changed files and restart (see [DEPLOY_AND_UPDATE.md](DEPLOY_AND_UPDATE.md)).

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
