# ImageGen: complete guide

ImageGen turns a Google Colab GPU into a private image, video, story and chat studio that you control from
an Android phone through your own server.

Related docs:
- [DEPLOY_AND_UPDATE.md](DEPLOY_AND_UPDATE.md): install, update, publish, roll back, sell.
- [CHECKS.md](CHECKS.md): the content checks, where they live, how to add more.
- [../DEPLOY_SERVER.md](../DEPLOY_SERVER.md): the first install, step by step, written for an AI agent.
- [../backend/README.md](../backend/README.md): settings and the full API table.

Addresses and keys in the examples are placeholders: `https://img.example.com` and `xxxxx-xxxxx-…`.

---

## 1. How it fits together

```
ImageGen app (phone)  ──HTTPS + API key──►  your server: backend (FastAPI, systemd "colabimggen")
                                              │  runs the `colab` CLI, keeps the gallery, catalog,
                                              │  stories, rules, tokens; checks every request
                                              ▼
                                          Colab VM (T4 / L4 / A100): remote/server.py
                                              ├─ diffusers: SDXL, Pony, Illustrious, SD 1.5 images
                                              ├─ Wan 2.2 TI2V-5B: videos
                                              └─ Ollama: chat models (roleplay, stories, Prompt AI)
```

| folder | what |
|---|---|
| `backend/app.py` | the API, the session manager, Multi runs, stories, the link to the VM |
| `backend/catalog.py` | models and LoRAs (`catalog.json`), families, categories |
| `backend/builtin_rules.py` | **every built-in word list and AI instruction, in one file; edits apply without a restart** |
| `backend/promptai.py` | Prompt AI and most content checks |
| `backend/story.py` | the story writer |
| `backend/rules.py` | the owner's extra words and instructions |
| `backend/search.py`, `civitai.py` | search on civitai.red, Civitai and Hugging Face; Civitai imports |
| `backend/imggenctl.py` | command-line client for the API |
| `remote/server.py` | the server on the Colab VM: images, videos, chat models, downloads |
| `imggen.py` | the Colab driver (start, exec, stop) shared by the backend |
| `config.json` | the starting catalog and the chat models (`llms`) |
| `android/` | the app: `core/` (API client, models, tests) and `app/` (Compose UI) |
| `web/` | the web app (React): the same screens, served by the backend at `/app/` |

The server talks to the VM only through `colab exec` calls. The VM never needs a public address.

## 2. The app, tab by tab

Everything here is the same in the Android app and the web app (`https://<your server>/app/`).

The **mode switch** at the top (Sex · BDSM · Hentai · PixG · PreSex · AnSex · HeSex · Gore · God) decides several things:
- which models and LoRAs are listed: each has a `category`;
- what Prompt AI writes;
- the colours: purple, black, dark red, black and gold.

God mode lists everything, and adds Multi to Create's switch.

**Hentai** mode is adult anime art. It lists only models and LoRAs of category `hentai` (not the `any` ones, which are
made for photo-real models), and it has the same refusals as Sex mode plus the minors list and the adults rule. Its
rules are in `backend/builtin_hentai_rules.py` (the owner may edit it on the server; it is re-read when saved):
Prompt AI's instructions for the mode, and the `PREFIX`, `POSITIVE` and `NEGATIVE` texts that every picture made in
Hentai mode, or with a hentai model or LoRA, gets: the final prompt is PREFIX, the prompt, POSITIVE (adult tags), and
the final negative prompt is the negative prompt, NEGATIVE (youth terms and quality faults).

**PixG** (Pixel Gorgeous) holds your hi-res NSFW models and LoRAs (category `pixg`, Sex mode's rules).
**PreSex**, **AnSex** and **HeSex** (categories `presex`, `ansex`, `hesex`) are the owner's own sex modes: empty until
models and LoRAs are set to them, with Sex mode's rules; Prompt AI uses the rules file's `PROMPT_AI` text for the mode
when there is one, else Sex mode's. **Gore** holds
your gore models and LoRAs (category `gore`): never sexual, and no stories. Both start empty.

| tab | what it does |
|---|---|
| **GPU** | three parts at the top. **Server**: start or stop a Colab GPU (T4, L4, A100, A100 80 GB, with compute units per hour), **Start with**: the picture model (default) or **Agent model only** (a new GPU downloads and loads the agent's chat model and no picture model; the first picture loads its model then), auto-stop, the Colab sessions on the account, the server log. **Manage**: the loaded model (**Unload picture model** frees the GPU for the agent or a chat model), **Manage models & LoRAs**, **Rules & keywords**, download models and LoRAs to the VM ahead of time. **Train**: your own LoRAs from your pictures (see [Training your own LoRA](#training-your-own-lora)) |
| **Create** | **Photo / Video / Multi** switch at the top (one bottom-bar icon for all; it reopens the last one; Multi shows in God mode only). Photo: prompt, model, shape, 1–4 images, the mode's LoRAs for that model's family (tick one to see its keywords; tap a keyword to add it), more options (negative, steps, CFG, sampler, seed) |
| Create → **Video** | Wan 2.2 clips of 2–5 s, from the prompt or from a gallery image (Animate) |
| **AI** → **Prompt AI** | (the AI icon holds Prompt AI and the Agent, one switch apart; it opens the last one you used) write an idea, and it picks the model and LoRAs and writes the prompt, then sends it to Create or Video. **Simple** / **Complex** / **Story** tabs: Complex plans up to 30 different prompts from one idea and makes them all; Story turns your own words into a story plan |
| **Multi** (God, under Create) | up to 150 ideas, one per paragraph; each goes through Prompt AI, then is made on the server with the app closed; **Photos / Videos** switch: pictures (1–4 per idea, optional label with the model and LoRAs) or one Wan 2.2 clip per idea (Auto or 2–5 s) |
| **Files** | two views: **Gallery** (photos and videos: All / Photos / Videos, select and delete) and **Stories** (the ones you kept: read, rename, edit, export .txt or .md, bookmark, Continue); Gore mode shows only Gallery |
| **Story** (under the Chat icon) | woman or women, man or men, plot, extra instructions, Short / Medium / Long; written on the server, read in the app, saved as .txt |
| **Chat** | one icon, three views at the top: **Chat**, **Role play** and **Story** (the icon opens the one used last). **Role play**: your own characters on a chat model (kept on the server, so the web and the phone share them; the first time, each device uploads the ones it had); save the chat as .txt; **Make story** asks for a title and turns the whole roleplay into a story (Story tab). **Chat**: a plain chat with the same model, only your messages and its replies are sent (no character, names, first message or instructions); its history is kept apart from the roleplays. **Save** keeps the conversation on the server; from then on it saves itself after every message. **Saved chats** lists them (here and on the phone): open one to go on where you left off, rename or delete it. **New chat** starts afresh; the saved one stays. **Import .txt** (in Saved chats) turns a chat you saved with **Save .txt** into a saved chat and opens it; a role play gets its character back (name, scenario, first message; add the persona with Edit if it is a new character) |
| **Auto albums** | rules kept on the server (`GET/PUT /api/auto-albums`): each names one album and its words (plus words that keep a picture out). When a workflow ends, its new pictures go into the albums whose words start a word in their prompt or LoRA names, any case; The Gallery's **Sort** button (`POST /api/auto-albums/run` with `{days: 2}`) sorts today's and yesterday's pictures; **Whole gallery** in its result sorts everything. Sorted pictures are taken out of catch-all albums such as Mix or Agent. Agent sets, Create and Prompt AI pictures start in no album (a workflow set can also have **No album**); the agent fills an album only when you name it. Only albums named in a rule are made. Ask the assistant to change the rules |
| **LoRA search** | every LoRA list (Generate, Video, Workflow sets, the Agent's **+**, Manage and the GPU download list) has a search box: type words and only LoRAs with each word in their name or keywords stay, upper or lower case alike. LoRAs you turned on always stay in the list |
| **Workflow** | a list of work that runs on the server one after the other, with the app closed. **Stories** (switch it on or off): one story idea per paragraph; Prompt AI plans each one and the chat model writes it into your Stories; **Make a cover** and **Make pictures** add a cover and scene pictures to each story. **Picture and video sets** (on or off): **Add set** asks for **Pictures** or **Video clips**, the album (one you have, or a new name), the model, up to 4 LoRAs with their weights (and, if you tap them, the keywords each one must put in every prompt; none: Prompt AI picks), how many (1–50), for clips their length (2–5 s), the shape, and what they show; Prompt AI writes a different prompt for each with exactly that model and those LoRAs, and they go into the album as they come. Each set has **Copy** (opens a copy to change, then adds it as a new set under the original) and arrows (on the phone in its ⋮ menu) to move it up or down. **Start the GPU if needed, stop it at the end** saves money. **Start at a set time** (within 7 days) lets the server start it later, GPU and all, with the app closed. The screen has two tabs: **Workflow** (the lists above) and **Tasks** (every run, newest first, with how far it is; the tab shows how many are running or set for later). Runs go one at a time: **Run** while another run is going (the button then says **Add to the queue**), or a run the agent starts then, waits its turn in Tasks (*Waiting its turn*) and starts by itself when the run before it ends; the GPU stays on between them. A run stops the GPU at the end only if it started the GPU itself: a GPU you started stays on (only the idle auto-stop applies). **Run** switches to Tasks, which shows each story and set as it goes (Cancel stops it after the step it is on, or cancels a run set for later); the phone shows a notification when a run ends. Each run in Tasks has **Pause** (a running run stops after the set it is on; a waiting run keeps its place), **Start** (goes on with what is not done yet, or starts a run set for later now), **Rerun** (the same run again, waiting its turn) and **Copy to new** (a copy that waits, paused, until you press Start). Tap a set to see its prompt, model and LoRAs; while it has not started you can change it (model list, LoRA picker) or **Delete set**. **Saved workflows** keeps named lists on the server: save what is on the screen, load one back later, delete. The lists are kept on the server, so the web app and the phone show the same; all the usual content rules apply |
| **AI** → **Agent** | a chat that does the work for you. Write what you want, or press **+** to put a model and its LoRAs into the message with their exact names (tap a LoRA's keywords there to have exactly those in every prompt made with it; tick none and Prompt AI picks them, as before) (*"make 20 pictures with juggernaut-xl in a red dress in Paris into a new album Paris, then stop the GPU"*, *"how is my workflow going?"*, *"put my 5 best rated pictures into Favourites"*) and the agent, running on your own chat model on the GPU, looks up models and LoRAs, runs workflows (now, unless you ask for a later time, which it reads in your phone's time zone) or schedules them (stories, picture and clip sets), puts sets on the Workflow tab for you to check, searches, rates and files the gallery, and stops the GPU. Each tool it used shows above its answer (tap one to see the result). **Agent model**: the prompt model (default) runs beside the pictures; a big chat model is cleverer but needs the whole GPU. **Start the GPU if it is off**: the agent needs the GPU to think. **On a T4** Prompt AI (Multi, workflows, Prompt AI, stories) always uses the smallest prompt model (qwen35-4b-prompt), which fits beside a picture model, and the bigger prompt model is unloaded for it. The agent keeps the model you chose for it, and its chat model and the picture models don't fit together, so every run the agent makes waits **paused** on the Workflow tab: make all the runs you want, unload the chat model, then press **Start** on each. Chats are kept on the server (folder button); the phone notifies you when an answer is ready. The agent keeps its rules in `backend/builtin_agent_rules.py` (below) and every server content rule |
| **Gallery** | every image and video, kept on your server; save, share, reuse settings, animate, **inpaint**, **upscale, fix faces & hands, variations, outpaint, pose**, delete |

Top bar:
- the magnifier opens **Find models & LoRAs** (civitai.red, Civitai, Hugging Face);
- the chip icon opens **GPU activity** (Events filtered to what the GPU did: starts, stops, models and LoRAs loaded or unloaded);
- the bell opens **Events**;
- the gear opens the server **Settings**; its **Models on the GPU** screen lists every model in four groups (Agent & Prompt AI, Chat / role play / stories, Video, Images) with its state (Running, Downloading, Downloaded, Not downloaded) and **Download**, **Start** and **Stop** buttons (`GET /api/models/overview`, `POST /api/models/action`). The app version (5.0.1) is at the bottom of Settings.

### Inpaint (redraw part of a picture)

In the Gallery viewer, tap **Inpaint** on a picture. Paint over the part to redraw (a little past its edges),
use the eraser or Undo to fix the mask, and write what that part should show (only that part, not the whole
scene). **Strength** is how much changes: 0.65-0.8 redraws, 0.3-0.5 touches up. **Only the masked area** (on by
default) cuts the painted part plus **Padding** pixels round it out of the picture, draws it at full resolution
(1024 px on SDXL, 768 on SD 1.5) and blends it back with a soft edge, so small details come out sharp. The
picture's own model and LoRAs are used unless you pick another model. 1-4 results are saved as new pictures
(the original stays); tap one to inpaint it again. Same checks as Create (the mode's rules, minors, gore with
sexual LoRAs). API: `POST /api/inpaint` (see backend/app.py).

### Picture tools (Upscale, Fix, Vary, Outpaint, Pose)

Also in the viewer, under a picture. Each makes new pictures; the original stays.

- **Upscale**: twice the size and sharper (Real-ESRGAN), nothing else changes; up to 2048 px.
- **Fix**: finds faces and hands (YOLO detectors) and redraws each at full resolution with the picture's prompt.
- **Vary**: image-to-image variations; strength 0.3 stays close, 0.7 is loose.
- **Outpaint**: extends the canvas by 25-100% on any side and draws the new strips to match.
- **Pose**: OpenPose reads the pose and ControlNet makes a new picture in it from your prompt.

The first use on a GPU session downloads the tool's model. Same checks as Create. API: `POST /api/edit` with
`op` = upscale | fix | vary | outpaint | pose (see backend/app.py). The Events list is now kept across server
restarts (`events.jsonl` in the data folder, last 1000).

## 3. Models, LoRAs and families

**Family capsules.** Every model field (Create, Video, Workflow sets, the Agent's set editor, Server → Loaded model,
Train) shows the model's family as a coloured capsule, in the list and on the field: Pony orange, Illustrious violet,
SDXL blue, SD 1.5 teal, video pink. A LoRA works with models of the same family.

**LoRA explorer.** Files → LoRAs lists every LoRA in the catalog for the current mode (or every mode), with a search
box and family filter. Each card shows the LoRA's family capsule, its keywords, a button that opens its Civitai page,
and the pictures from that page, small, with previous and next. The pictures come straight from Civitai's public
API as you scroll, so the server is not involved.

Each catalog entry has:
- a **source**: a Hugging Face repo, a link, `civitai:<version id>` or a civitai.red link;
- an **arch**: `sdxl`, `sd15` or `wan5b`;
- a **family**: `sdxl`, `pony`, `illustrious`, `sd15`, `wan5b` or `any`;
- a **category**: `sex`, `bdsm`, `hentai`, `pixg`, `gore` or `any`;
- for LoRAs, a **weight** and **keywords** (trigger words).

The app only offers a LoRA with a model of the same family. Family `any` fits every image model.

Ways to add:
- **In the app:**
  - GPU → Manage → **Manage models & LoRAs** → **Add from Civitai**, which reads the type, base model and keywords;
  - **Add by hand**, for a link or repo with its kind, family, group and keywords;
  - the **search** screen.
- **From a terminal:**
  ```bash
  export IMGGEN_URL=https://img.example.com IMGGEN_KEY=xxxxx-xxxxx-xxxxx-xxxxx-xxxxx
  python3 backend/imggenctl.py civitai https://civitai.com/models/12345 --category sex --dry-run
  python3 backend/imggenctl.py civitai https://civitai.com/models/12345 --category sex
  python3 backend/imggenctl.py add-lora shibari-xl hf:someone/shibari-xl --arch sdxl --weight 0.8 --trigger "shibari, rope"
  python3 backend/imggenctl.py set-lora shibari-xl --category bdsm --trigger "shibari, karada, rope"
  python3 backend/imggenctl.py default lustify-v9
  ```

**Downloads ahead of time.** GPU → Manage, **Download to the VM**:
1. choose a group and tick the models and LoRAs;
2. tap **Download selected**.

They are stored on the VM's disk without being loaded, so the first image with them starts at once.
They are lost when the session is deleted.

### Training your own LoRA

GPU → **Train** teaches an SDXL, Pony or Illustrious model a look, an outfit, a pose or an original
character from your pictures. Video (Wan) LoRAs can't be trained here.

1. **New LoRA**: a name (as it shows in the catalog), a made-up trigger word (`r3dl4tex`), a caption that
   says what every picture shows, the model to train on, how hard to train (Quick, Normal, Strong) and the
   mode it shows in. More options: rank 8/16/32 and 768 or 1024 px.
2. **Add pictures**: 5 to 150; 20–50 sharp, varied ones work best. Tap a picture to give it its own
   caption (what is different in it). Captions go through the same checks as prompts.
3. Choose where it trains, then **Train**. The button shows the time and compute units it should take.
   - **Own L4 / T4 / A100** (default L4): a second Colab session just for the training. It starts by itself,
     installs the trainer (a few minutes), trains and is stopped when the training ends, also after an error
     or Stop. The main GPU keeps making pictures, videos and stories meanwhile, and doesn't need to run.
     It shows as `imggen-train` under Colab sessions. Colab plans often allow one GPU at a time, so stop the
     main GPU first. A training session left with nothing to train (a crash, a failed stop) is deleted by itself
     within 10 minutes.
   - **Main GPU**: the running session. Its image model is unloaded meanwhile; images, videos and chat wait.
4. You can close the app. When it is done the LoRA is in the catalog with its trigger word and a weight
   of 0.8; put the trigger word in the prompt. **Stop** saves what it has learned so far.

The pictures stay on your server until you delete the training. Only use pictures you have the right to
use, of adults, and no real, identifiable person without their consent.

## 4. Prompt AI and the Multi tab

Prompt AI is a small uncensored chat model (Qwen 3.5 9B or 4B) running next to the image model. Given an idea:
1. it gets only the models and LoRAs of the current mode;
2. if the idea names a model ("With lustify-v9: …"), that model is used;
3. if it names LoRAs ("use creampie-xl"), they are always used, and the model is chosen to fit them;
4. its JSON answer is checked and repaired: real names only, LoRAs that fit, keywords present, weights 0.2–1.2.

The Prompt tab has two tabs. **Simple** is the above: one idea, one prompt. **Complex** writes better prompts and
many at once: switch on **Multiple prompts** and pick how many (2–30). The prompt model first plans that many
different variations of the idea (keeping the person, LoRA and model it names; spreading over the places, colours
and poses it lists), then writes each one with longer guidance on prompt craft (order, concrete details, the model
family's style words, LoRA weights, a negative prompt for the family). The prompts appear one by one; each can go
to Create, be copied or removed. **Make all** runs them through Multi on the server (1–4 pictures each, or one
clip each for videos), so the app can be closed. The same refusals and checks apply to every variation and prompt.
The bigger prompt model (9B) writes noticeably better prompts than the 4B one.

**Story** (the third tab, not in Gore mode) sets up a story for you: write in your own words who the characters
are and what should happen, pick how many parts (or Auto), and tap **Plan the story**. The prompt model fills in
the Story creator's form: a title, the women and the men, the plot as numbered parts (the story then follows them
part by part), the style and the length. Edit anything, then **Write the story** starts it with that title, or
**Open it in the Story tab** to check it there first. The story rules apply to what you write and to the plan.

**Multi** runs up to 150 ideas in turn on the server, Prompt AI first, then the picture. The app can be closed.
Switch it to **Videos** to make one clip per idea instead: Prompt AI picks the video model, its LoRAs (the
`wan5b` ones) and the shape, and the length too unless you pick 2–5 s. A clip takes minutes, so a long list
runs for hours; the clips land in the Gallery.
Example ideas:

```text
With cyberrealistic-pony, use lingerie-pony: a 30-year-old woman in sexy lingerie at a hotel window

With juggernaut-xl, no LoRAs: a nude 30-year-old brunette on white sheets, soft window light

a redhead, 32, in red latex on a leather sofa, low light, photo
```

The **label** switch prints the model and LoRAs with weights in a black band under each picture, for
example `lustify-v9 · creampie-xl 0.8 · detail-tweaker-xl 0.5`.

API example:
```bash
H="Authorization: Bearer $IMGGEN_KEY"
curl -s -X POST "$IMGGEN_URL/api/batch" -H "$H" -H "Content-Type: application/json" \
     -d '{"ideas": ["a woman in red latex, 30", "With lustify-v9: a nude woman, 28, on a beach"], "mode": "god", "count": 1, "label": true}'
curl -s "$IMGGEN_URL/api/batch" -H "$H"                     # progress of each idea
curl -s -X POST "$IMGGEN_URL/api/batch/<id>/cancel" -H "$H"  # stop after the current idea
```

## 5. Stories

**Your own parts.** A story is written in parts (about 1000 words each), and normally the chat model first
plans what happens in each one. To decide that yourself, number the lines of the plot:

```
A storm closes the hotel for the night.
1. They meet in the empty bar and share a bottle of wine.
2. She invites him up to her room.
3. Breakfast the next morning.
```

Then the story has exactly those parts (2 to 12), in that order, and each part writes only its own line.
A short story gets longer if needed, so each part has at least 350 words. Text before "1." is kept as the
setting.

The story writer uses the chat model picked in **Settings → AI models**:
- **Rocinante 12B** fits a T4;
- **Cydonia 24B** needs an L4 or bigger.

How a story is made:
1. **Plan:** one beat per part of about 1,000 words. The last beat is the climax and the ending.
2. **Write:** each part follows its beat and continues the text so far.
3. **Trim:** a part cut off by the length limit goes back to its last whole sentence.
4. **Close:** if the last part stopped early, a short ending is added.

Lengths are Short (~1,000 words), Medium (~2,500) and Long (~5,000). On a T4 a Long story takes 20–40 minutes.
Stories are kept on the server (last 30), can be read while being written, saved as .txt and deleted.

**Ratings.** Give a story 1 to 5 stars in its reader (tap the same star again to clear it); the stars show in the lists, and Files → Stories can sort **Best rated first**.

**Files → Stories.** In a story's reader tap **Keep**: the story is saved in **Files → Stories** and is never removed
by the server (only stories not kept count toward the last 30). There you can rename it and edit its
text (**Edit**; the server keeps the previous text), export it as .txt or .md, and tap **Bookmark here** to save
the paragraph you are at: next time the story opens there, on the phone and on the web alike (**Resume** jumps
back to it). **Delete** removes the story, or only takes it out of Files → Stories.

**Reading.** In Files → Stories the story fills the screen; **Options** (next to Delete) shows or hides the extras (status, Continue, Restore, cover, bookmark, play speed, **Aa**), and the round ▶ button starts or pauses Play. **Aa** sets the text size, the page (Dark / Sepia / Light) and line spacing
(kept on each device). **Play** scrolls the story by itself (5 speeds; tap the text to pause); at the end it
bookmarks the last paragraph. The bar shows how much you have read. After an edit, **Restore previous version**
swaps the text back (and again, to undo). **Make cover** makes a cover picture from the characters and plot
(a one-idea Multi run with every check; needs the GPU); it also lands in the Gallery.
Every story now stays until you delete it (no limit); **Keep** puts it in Files → Stories.

**Cast.** Files → Cast keeps your characters (name, age 21+, looks, personality, clothing style). On the Story
tab, **From Cast** under Woman / Man adds a character's description; in a prompt template, the {character} blank
offers them as chips. Phone and web share the Cast.

**Prompt templates.** **Templates** on Create, Video and Multi: pick one, tap a choice for each blank (or type
your own), **Use**. Save your own from the viewer (**Template**; on the phone: Info → Save as template) or with
"Save this prompt". Write a blank in braces, e.g. {place}. A starter set comes with the server.

**Story presets.** Chips under Extra instructions add saved instructions; **Save as preset** keeps what you typed.

**Next chapter and Illustrate.** In Files → Stories, Options: **Next chapter** writes a new story with the same
characters that knows how this part ended (titled "… — Part 2"). **Illustrate** lets Prompt AI pick 4–8
moments and makes a picture of each (a Multi run, every check); they show between the paragraphs.
**Rewrite** has the chat model read the story and write it again, part by part, as better prose (same
characters and events, about the same length; optionally say what to improve). It is a new story titled
"1 <title>" (a rewrite of that one: "2 <title>"); the original stays as it is.
**Story** in the viewer (phone: Info → Write a story) starts a story whose plot begins from that picture's prompt.
The Story tab lists only stories you have not kept; kept ones are in Files → Stories.

**Gallery: favourites and search.** Tap ♥ in the viewer; the **♥** filter shows only favourites. The search
box finds pictures whose prompt has all the words you type.

**Gallery: albums.** The **Album** box under the filters shows everything, one album, **Today** or **Yesterday** (pictures and videos made that day, from all albums), or **Not in an album**
(handy for tidying up). To file pictures: tap Select (on the phone, long-press a picture), pick them, tap the album
button and choose an album or type a new name. A picture can be in several albums. In an album, Select → **Remove**
takes pictures out of it (they stay in the gallery). The pencil renames the album; deleting an album keeps its pictures.
The download button saves the whole album as one zip file (on the phone: Downloads/ImageGen).

**Agent rules: `backend/builtin_agent_rules.py`.** Everything the agent is told, and the real-person rule, is
in this file next to `builtin_rules.py`; it is re-read a few seconds after you save it (no restart), and if it has
an error the last good version stays in use (`GET /api/agent/rules` shows the error). `REAL_PERSON_LORAS` and
`REAL_PERSON_NAMES` list real people: with their LoRAs or names the agent only makes clothed, non-sexual pictures
and clips (the words in `REAL_PERSON_REFUSED` are refused, `REAL_PERSON_NEGATIVE` goes on every negative prompt,
and each prompt Prompt AI writes for such a set is checked again before its picture is made), and never writes
stories about them. `AGENT_PROMPT` is what the agent is told about itself and its tools. The server also always
applies this rule to LoRAs whose name has "kate" in it, whatever the file says.

**Gallery: stars.** Tap 1–5 stars at the top of the viewer (tap the same star again to clear them). The
order box (on the phone the **★ Best** chip) shows the best rated first, then the rest newest first.

**Phone.** Work started from the phone (story, Continue, Multi, video, cover) shows a small "Working…"
notification and then a "done" one (title or count only). **App lock** (Settings → Privacy, off until you turn it on): fingerprint or
the phone's PIN on opening and after a minute away; while it is on, recent apps hide the app and screenshots
are blocked.

**Gallery: delete several.** Tap the select icon above the grid (on the phone, or long-press a picture), tick
the pictures and videos, then **Delete**.

**Continue.** When a story stopped too early (or you want more), open it and tap **Continue**: pick how much
more (A little ~500, Some ~1,000, A lot ~2,000 words) and, optionally, what should happen next. The writer goes
on from exactly where the text stops (mid-sentence too) and closes the story; the new text is added to the
same story. The same content checks apply to "what should happen next".

```bash
curl -s -X POST "$IMGGEN_URL/api/story" -H "$H" -H "Content-Type: application/json" -d '{
  "women": "Elena, 32, tall brunette, confident hotel manager",
  "men": "Marco, 35, the hotel chef, quiet",
  "plot": "A storm closes the hotel; they share wine in the empty bar.",
  "notes": "Told by her, first person, slow build, happy ending.",
  "length": "medium", "model": "rocinante-12b"}'
curl -s "$IMGGEN_URL/api/story/<id>" -H "$H"        # status, part of parts, text so far
curl -s -X PATCH "$IMGGEN_URL/api/story/<id>" -H "$H" -H "Content-Type: application/json" \
  -d '{"title": "New title", "kept": true, "bookmark": 12}'   # also text; POST works too
curl -s -X POST "$IMGGEN_URL/api/images/delete" -H "$H" -H "Content-Type: application/json" \
  -d '{"names": ["a.png", "b.mp4"]}'                            # -> {deleted, failed}
curl -s "$IMGGEN_URL/api/images?kind=fav&q=beach" -H "$H"      # favourites whose prompt has "beach"
curl -s "$IMGGEN_URL/api/albums" -H "$H"                       # [{id, name, count, cover}]
curl -s -X POST "$IMGGEN_URL/api/albums" -H "$H" -H "Content-Type: application/json" -d '{"name": "Beach", "items": ["a.png"]}'
curl -s -X POST "$IMGGEN_URL/api/albums/<id>/items" -H "$H" -H "Content-Type: application/json" -d '{"add": ["b.png"], "remove": []}'
curl -s "$IMGGEN_URL/api/images?album=<id>" -H "$H"            # album=none: pictures in no album
curl -s "$IMGGEN_URL/api/images?sort=best" -H "$H"              # most stars first
curl -s -X POST "$IMGGEN_URL/api/images/a.png/rating" -H "$H" -H "Content-Type: application/json" -d '{"rating": 4}'
curl -s "$IMGGEN_URL/api/albums/<id>/zip" -H "$H" -o album.zip  # the whole album
curl -s -X POST "$IMGGEN_URL/api/images/<name>/favorite" -H "$H" -H "Content-Type: application/json" -d '{"on": true}'
curl -s -X POST "$IMGGEN_URL/api/story/<id>/cover" -H "$H"      # cover picture (needs the GPU)
curl -s "$IMGGEN_URL/api/characters" -H "$H"                   # also /api/templates, /api/presets (POST adds or, with id, replaces; DELETE /<id>)
curl -s -X POST "$IMGGEN_URL/api/story/<id>/next" -H "$H" -H "Content-Type: application/json" -d '{"length": "medium"}'
curl -s -X POST "$IMGGEN_URL/api/story/<id>/illustrate" -H "$H" -H "Content-Type: application/json" -d '{"count": 6}'
curl -s -X POST "$IMGGEN_URL/api/story/<id>/continue" -H "$H" -H "Content-Type: application/json" \
  -d '{"length": "medium", "notes": "optional: what happens next"}'   # goes on from where it stops
curl -s -X DELETE "$IMGGEN_URL/api/story/<id>" -H "$H"
```

### Notifications (Android)

The app tells you when work started from the phone ends, also with the app closed: pictures and videos,
Multi runs, stories (new, Continue, next chapter, Rewrite, Make story from a chat), covers, story
illustrations, LoRA trainings, the GPU getting ready, chat models loaded and downloads to the VM.

## 6. Chat models and the GPU

Chat models are listed in `config.json` → `llms`:
- `role`: `chat` or `prompt`;
- `exclusive`: a big model, which may need the whole GPU (see below);
- `ctx`, `size_gb` and optionally `extra_gb` (memory besides the file, default `gpu_memory.chat_extra_gb`).

Whether a big model really needs the whole GPU depends on the GPU (`config.json` → `gpu_memory`): it stays loaded
beside the pictures when its size + extra + `image_gb` (14), plus the other chat models loaded, fit in the GPU's memory.
On an L4 (22.5 GB) a 12B or 24B model does not fit, so it takes the whole GPU as below. On an A100 (40 GB) the agent
model (Qwen 9B), one 24B roleplay model and the pictures all stay loaded together; two 24B models, or the 27B agent with
a 24B model, need an A100 80GB. A video needs `video_gb` (30): big chat models that do not fit beside it are stopped.
The agent's model menu says, for the GPU now running, which models run beside pictures and which take the whole GPU.

An exclusive model (Cydonia, Forgotten-Safeword, Rocinante) unloads the image model, and images and videos wait until it is
stopped (Settings → AI models → **Stop and unload**, or by itself when pictures need the GPU). Prompt models run next to the image model.

> Models start and stop by themselves (Settings → AI models shows them, and can still start or stop one). A big chat model
> needs the whole GPU: pictures, videos and Prompt AI asked while a story or a chat reply is being written wait for it,
> then it is unloaded; a chat or story asked while pictures are being made waits for them, then the chat model is loaded.
> Work waits in the order it was asked.

## 7. Rules & keywords

GPU tab → **Rules & keywords**:
- add your own words to every content check;
- see the built-in words, locked;
- write extra instructions for each Prompt AI mode and for the story writer.

How it works and how to add built-in checks: [CHECKS.md](CHECKS.md).

## 8. Configuration

| where | what |
|---|---|
| `/etc/colabimggen.env` | `IMGGEN_API_KEY`, `IMGGEN_AUTO_STOP_MINUTES`, `IMGGEN_DATA`, `IMGGEN_COLAB_ARGS`, timeouts (see `backend/README.md`) |
| `~/.local/share/colabimggen/` | gallery, `catalog.json`, `secrets.json`, `settings.json`, `stories.json`, `rules.json` |
| `config.json` | the first catalog (copied once into `catalog.json`) and the chat models |
| app → Settings | server address and API key |
| app → GPU tab | auto-stop (15 min to 4 h, or never), default GPU |

Tokens (Civitai, civitai.red, Hugging Face) are set:
- in the app (Manage models & LoRAs → Download tokens);
- or with `imggenctl.py token civitai <value>`.

They are stored only in `secrets.json` on the server, and the API never sends them back.

## 9. Everyday commands

```bash
export IMGGEN_URL=https://img.example.com IMGGEN_KEY=xxxxx-xxxxx-xxxxx-xxxxx-xxxxx
python3 backend/imggenctl.py state                    # GPU state, model, auto-stop
python3 backend/imggenctl.py start L4                 # start a GPU (T4, L4, A100, A100-80)
python3 backend/imggenctl.py gen "a woman in red latex, 30, photo" -n 2 --model lustify-v9 --lora latex-xl:0.8
python3 backend/imggenctl.py autostop 240             # minutes, 0 = never
python3 backend/imggenctl.py stop                     # copy the images, stop and delete the VM
curl -s "$IMGGEN_URL/api/events" -H "Authorization: Bearer $IMGGEN_KEY"   # what happened
```

On the server:
```bash
journalctl -u colabimggen -f                          # live log
sudo systemctl restart colabimggen                    # restart (see DEPLOY_AND_UPDATE.md first)
colab usage                                           # compute-unit balance
colab sessions                                        # Colab VMs on the account
```

## 10. Troubleshooting

| symptom | cause and fix |
|---|---|
| "Colab refused the session … HTTP 503" | Google has no free GPU of that type. Try T4, or try again later. Out of compute units shows a different message (check with `colab usage`). |
| A picture says "waiting for the chat model to finish" | A story or chat reply is being written on the big chat model; the picture starts by itself when it is done. |
| Story refused: `remove "…"` | A word matched a content check. Rephrase without it (see [CHECKS.md](CHECKS.md)). |
| Cydonia very slow or fails on a T4 | It needs about 15 GB plus room for the text. Use Rocinante on a T4, or an L4. |
| Stuck Colab call | GPU tab → **Cancel stuck call**. The next call usually works. |
| The app can't connect | Check `curl https://img.example.com/api/health`, the key in Settings, and the HTTPS certificate (`journalctl -u caddy`). |
| A LoRA doesn't show in Create | It shows only with models of its family, and only in its mode (or God). Check its family and category in Manage models & LoRAs. |
