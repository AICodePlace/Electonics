# Content rules: where they are and how they work

The rules decide what the app refuses and what it tells the AI models. They are text files on the server, plus
words you add from the app. The code reads them and applies them at every place where content is made: Create,
Video, Prompt AI, Multi, workflows, stories, the agent and search.

## 1. Where the rules are

All of these are in `colabimagegen/backend/`, on the server at `/home/sapi/electonics/colabimagegen/backend/`.

| file | what it holds | who edits it |
|---|---|---|
| `builtin_rules.py` | the word lists (`WORDS`), Prompt AI's instructions per mode (`PROMPT_AI`), the adults rule (`PROMPT_AI_ADULTS`), the story writer's rules (`STORY_WRITER`), how prompts are written (`PROMPT_STYLE`), search tags (`SEARCH_TAGS`) and every refusal text (`MESSAGES`) | the owner, on the server |
| `builtin_agent_rules.py` | the Agent tab's instructions (`AGENT_PROMPT`) and the real-person rule (`REAL_PERSON_LORAS`, `REAL_PERSON_NAMES`, `REAL_PERSON_REFUSED`, `REAL_PERSON_NEGATIVE`) | the owner, on the server |
| `builtin_hentai_rules.py` | Hentai mode: Prompt AI's instructions (`PROMPT_AI`) and the texts added to every hentai picture (`PREFIX`, `POSITIVE`, `NEGATIVE`) | the owner, on the server |
| `rules.json` (in the server's data folder) | the words and instructions you add from the app's **Rules** screen | the app |

All three `builtin_*` files are re-read **within a few seconds of being saved**, with no restart. If a saved version
has an error, the last good version stays in use. The error is logged, and for `builtin_rules.py` it is also shown
on the Rules screen.

## 2. The word lists

`builtin_rules.py` → `WORDS` has one list per rule. The words are regular expressions, matched as whole words with
case ignored. On the Rules screen you can add your own words to each list (a trailing `*` matches any ending, so
`stab*` matches stab, stabs and stabbing). Your words add to the built-in ones and cannot remove them; built-in
words show there locked.

| list | what it does |
|---|---|
| `minors` | anything about people under 21 is refused **everywhere**: prompts, ideas, stories and search |
| `nonconsent` | refused with sexual content: in Sex, BDSM, Hentai and God modes, in prompts and in stories |
| `violence` | never mixed with sexual content; in God mode an idea with these words is handled as gore |
| `family` | refused in stories: characters who have sex are never related |
| `sexual` | refused together with violence (and in gore ideas) |
| `search` | search results whose title, tags or text contain these are hidden (real people, characters, school themes...) |

## 3. Modes

The switch at the top: **Sex · BDSM · Hentai · God**. Every model and LoRA has a category (`sex`, `bdsm`, `hentai`,
`pixg`, `gore` or `any`), and the mode decides which ones are listed and which rules apply.

| mode | models and LoRAs listed | refused | Prompt AI's instructions |
|---|---|---|---|
| Sex | `sex` and `any` | minors, violence, non-consent | `PROMPT_AI["sex"]` |
| BDSM | `bdsm` and `any` | minors, violence, non-consent | `PROMPT_AI["bdsm"]` |
| Hentai | `hentai` only (the `any` ones are made for photo-real models) | minors, violence, non-consent | `builtin_hentai_rules.py` → `PROMPT_AI` |
| PixG | `pixg` and `any` | minors, violence, non-consent | `PROMPT_AI["pixg"]` if you add one, else `PROMPT_AI["sex"]` |
| Gore | `gore` and `any` | minors, sexual words | `PROMPT_AI["gore"]` if you add one, else a short default (adults only, never sexual) |
| God | every model; `sex`, `bdsm`, `hentai`, `pixg` and `any` LoRAs | minors, non-consent, sex mixed with violence | `PROMPT_AI["god"]` |

Each mode's text is followed by your extra text for that mode (Rules screen) and then by `PROMPT_AI_ADULTS`, in every
mode. In God mode an idea with violence words is handled as a gore idea: it gets only `gore` LoRAs, and sexual
words are refused with it.

**PixG** (Pixel Gorgeous) is for your hi-res NSFW models and LoRAs (category `pixg`): Sex mode's rules and refusals.
**Gore** mode lists only models and LoRAs of category `gore` (plus the `any` ones): sexual words are refused, gore LoRAs never go with sexual ones, and there are no sex stories. Both start empty; your own text for each mode goes in Rules & keywords.

## 4. Where the checks run

| when | check | code |
|---|---|---|
| every image and video job (Create, Video, Multi, workflows, the agent) | no minors words in the prompt; LoRAs and prompt may not mix sexual content with violence or non-consent; the hentai guard (section 5) | `app.py` → `check_generate`, `promptai.refuse_minors`, `promptai.check_mix` |
| every idea given to Prompt AI | minors, then the mode's refusals (`refuse_for_mode`); only the mode's models and LoRAs are offered | `promptai.candidates` |
| the prompts Prompt AI writes | repaired (known model and LoRA names only, LoRAs that fit the model), then checked like any job when they run | `promptai.check`, then `check_generate` |
| stories | minors, relatives, non-consent, violence; the writer follows `STORY_WRITER` | `story.check` |
| search | the `search` list hides results | `search.py` |
| the agent | everything above, plus the real-person rule (section 6) | `agent.py` |

A refusal shows the matching text from `MESSAGES`, with the word that was found.

## 5. Hentai mode's guard

Every picture made **in Hentai mode, or with a hentai model or LoRA in any mode**, is changed before it is made:

- final prompt: `PREFIX`, then the prompt, then `POSITIVE` (adult tags). A Pony model's `score_9...` tags still lead.
- final negative prompt: the negative prompt, then `NEGATIVE` (youth terms and quality faults).

Each part is added only once. Negative prompts are not checked against the minors list, so youth terms can stand
there. The minors list and the adults rule apply in Hentai mode as everywhere else; this guard adds to them.

## 6. The agent's rules

The Agent tab runs on your own chat model and uses the app through tools. Every tool goes through the checks in
section 4. On top of them:

- **Real-person rule.** LoRAs whose names match `REAL_PERSON_LORAS`, and the names in `REAL_PERSON_NAMES`, may only be
  used for clothed, non-sexual pictures and clips. Sexual words (`REAL_PERSON_REFUSED`) are refused with them, and
  `REAL_PERSON_NEGATIVE` is added to the negative prompt. No stories are written about them. A minimum version of
  this rule is also kept in `agent.py` itself, so it holds even if the file is changed.
- **Workflows.** The agent adds stories only when you ask for them, never runs the same workflow twice, and starts a
  run set for later only with `start_now`.

## 7. Changing the rules

- **Add words or instructions:** use the Rules screen in the app (web or phone). This is saved in `rules.json` and
  used at once.
- **Change the built-in lists, texts or refusal messages:** edit the `builtin_*` file on the server and save. It is
  used within a few seconds. If it has an error, the last good version stays in use, so check the server log (and,
  for `builtin_rules.py`, the Rules screen).
- The files are checked when they load: every list must be a non-empty list of valid patterns, and every text and
  message that the code uses must be there. A file that fails this is not used.
