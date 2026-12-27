# ImageGen app help (Android app and web app)

This is the user guide for the **ImageGen** Android app (APK) and the **web app**. Both have the same screens and
work with the same server, so what you make on one shows on the other. Where they differ, it says so.

Each screen in the app also has a **?** button that opens a short help for that screen.

Contents:
1. [Install](#1-install)
2. [Connect to your server](#2-connect-to-your-server)
3. [The screen](#3-the-screen)
4. [Quick start: your first picture](#4-quick-start-your-first-picture)
5. [GPU](#5-gpu)
6. [Create: Photo, Video, Multi](#6-create-photo-video-multi)
7. [AI: Prompt AI and Agent](#7-ai-prompt-ai-and-agent)
8. [Chat: Chat, Role play, Story](#8-chat-chat-role-play-story)
9. [Workflow](#9-workflow)
10. [Files: Gallery, Stories, Cast, LoRAs](#10-files-gallery-stories-cast-loras)
11. [The viewer and the picture tools](#11-the-viewer-and-the-picture-tools)
12. [Top bar: Find, GPU activity, Events, Settings](#12-top-bar-find-gpu-activity-events-settings)
13. [Models on the GPU](#13-models-on-the-gpu)
14. [Models, LoRAs and families](#14-models-loras-and-families)
15. [Saving compute units](#15-saving-compute-units)
16. [Writing good prompts](#16-writing-good-prompts)
17. [Phone only and web only](#17-phone-only-and-web-only)
18. [Problems and answers](#18-problems-and-answers)

---

## 1. Install

### Android
1. On the phone, open the link to the latest build:
   `https://github.com/AICodePlace/electonics/releases/download/imagegen-latest/ImageGen.apk`
2. Open the downloaded **ImageGen.apk**. If Android asks, allow your browser or Files app to **install unknown apps**
   (Settings → Apps → Special access → Install unknown apps).
3. Tap **Install** (or **Update**). Your settings and connection are kept when you update.

It needs Android 10 or newer. To update later, open the same link again: it always gives the newest build. The app
version is at the bottom of Settings.

### Web
Open `https://<your server>/app/` in Chrome, Edge, Firefox or Safari, on a computer, tablet or phone. Nothing to
install. On a phone you can use the browser's **Add to Home screen** to open it like an app.

## 2. Connect to your server

The first time, the app opens **Settings → Connection**:
1. **Server address**: `https://<your server>` (on the web it is filled in for you).
2. **API key**: the key the server's installer printed (five groups of five letters and numbers).
3. Tap **Connect**. The dot at the top turns green when the server answers.

The key is kept on the device. On the web, **Remember the key on this browser** keeps it after you close the tab;
**Forget the key on this browser** removes it. Don't remember the key on a shared computer.

## 3. The screen

**Top bar** (left to right):
- the **mode** (Sex, BDSM, Hentai, PixG, PreSex, AnSex, HeSex, Gore, God): tap it to change. The mode decides which models and LoRAs are
  listed, which rules apply, what Prompt AI writes, and the colours.
- the **status dot**: green = GPU ready, yellow = starting or busy, grey = off, red = a problem.
- **magnifier**: Find models & LoRAs (opens Manage → Find).
- **chip**: GPU activity (what the GPU did).
- **bell**: Events. The number counts problems you haven't seen.
- **gear**: Settings.

**Bottom bar** (seven buttons):

| button | holds |
|---|---|
| **GPU** | Server, Manage, Train |
| **Create** | Photo, Video, Multi (Multi in God mode) |
| **AI** | Prompt AI and Agent |
| **Chat** | Chat, Role play, Story |
| **Workflow** | Workflow lists and Tasks |
| **Files** | Gallery, Stories, Cast, LoRAs |
| **Manage** | Picture models, LoRAs, Chat models, Find |

A button with several views opens the one you used last; switch between them at the top of the screen.

**Modes in short:**
- **Sex, BDSM**: photo-real adult pictures, with those modes' models and LoRAs.
- **Hentai**: adult anime art (only models and LoRAs marked hentai); the prompt gets an adult-only guard.
- **PixG**: your hi-res models and LoRAs (Sex mode's rules).
- **Civitai numbers**: the model and LoRA cards in **Manage** show Civitai's downloads, thumbs up (Civitai's likes)
  and thumbs down, for those with a Civitai page. The server fetches them once a day.
  Under the search box, **As added / Most likes / Most downloads** sorts the list.
- **PreSex, AnSex, HeSex**: your own sex modes, for your own plans. They start empty: in **Manage**, tap the mode's
  chip on the models and LoRAs you want there (only models and LoRAs marked **Every mode** show in them at first).
  They follow Sex mode's rules, and Prompt AI uses Sex mode's instructions unless your rules file has its own text
  for the mode.
- **Gore**: gore models and LoRAs; never sexual; no stories.
- **God**: everything listed, and Multi under Create.

Rules that always apply, in every mode: no minors or anything youth-like, no non-consent, no real people in sexual
content, no sex mixed with gore. A request that breaks one is refused with the reason.

## 4. Quick start: your first picture
1. **GPU** → **Server**: pick **L4** (or T4) and tap **Start**. The first start takes 5–8 minutes; the dot turns green.
2. **Create** → **Photo**: write a prompt, e.g. *photo of a lighthouse at dusk, 35mm, soft light*.
3. Pick a **model**, a **shape** (portrait, landscape, square) and **1–4** pictures. Tap **Generate**.
4. The pictures appear below and in **Files** → **Gallery**.
5. When you are done, **GPU** → **Stop** (or let auto-stop stop it).

## 5. GPU

### Server
- **Start / Stop** a Colab GPU: **T4** (cheapest, slow), **L4** (the usual choice), **A100** and **A100 80 GB** (for
  the big chat models and the 14B video model), and **G4** (NVIDIA RTX PRO 6000, 96 GB: the most room, about 10 units an hour). The price in compute units per hour shows beside each.
- **High RAM**: a machine with more memory (Colab Pro or Pro+). Not for the L4, which has one size.
- **Try a smaller GPU if it isn't free** (on by default): when Colab has none of the GPU you picked, the next one is tried, in the order G4 → A100 80GB → A100 → L4 → T4. Events says which one started. Turn it off to get only the GPU you picked.
- **Start with**: the **picture model** (pictures right away) or **Agent model only** (the agent's chat model loads, no
  picture model; the first picture loads its model then).
- **Auto-stop**: stops an idle GPU after the minutes you set (15 min to 4 h, or never). A workflow stops only a GPU it
  started itself.
- The Colab sessions on your account, the server log, and **Cancel stuck call** if a call hangs.
- **Adopt**: a GPU session you started yourself on the Colab website (useful when the app can only get a T4 but
  the website gives you an L4 or A100). Tap **Adopt**: ImageGen takes it over, installs its image server on it and
  then uses it like its own; **Stop** in the app then deletes it. Not possible while ImageGen already has a session.

### Manage
- **Loaded model**: which picture model is on the GPU. **Unload picture model** frees the GPU for the agent or a big
  chat model.
- **Manage models & LoRAs**: the catalog (see [14](#14-models-loras-and-families)). **Download tokens** for Civitai,
  civitai.red and Hugging Face are set here.
- **Rules & keywords**: your own words added to the content checks, and extra instructions for Prompt AI and the story
  writer. The built-in rules are shown locked and can't be removed.
- **Download to the VM**: tick models and LoRAs and tap **Download selected**. They wait on the GPU's disk, so the first
  picture with them starts at once. They are gone when the GPU stops.

### Train
Teach a model a look, an outfit, a pose or an original character from **5–150 of your own pictures**:
1. Give the LoRA a **name** and a made-up **trigger word** (e.g. `zxq_style`).
2. Add the pictures and a **caption** (what they show).
3. Pick the base **model** (SDXL, Pony or Illustrious) and the **strength**.
4. Start. It trains on its own GPU, or on the running one (which then stays on). When it is done the LoRA is added to
   the catalog; use the trigger word in prompts.

Real people can't be trained.

## 6. Create: Photo, Video, Multi

### Photo
- **Prompt**: what the picture shows (see [16](#16-writing-good-prompts)).
- **Model**: the coloured capsule is its family (Pony orange, Illustrious violet, SDXL blue, SD 1.5 teal).
- **LoRAs**: the mode's LoRAs for that model's family. Tick one to turn it on and set its weight; tap one of its
  **keywords** to add it to the prompt. The search box finds LoRAs by name or keyword.
- **Shape** and **how many** (1–4).
- **More options**: negative prompt (what to avoid), steps, CFG (how strictly the prompt is followed), sampler, seed
  (-1 = random; the same seed with the same settings gives the same picture).
- Every picture is saved with its settings: **Reuse** in the viewer brings them back.

### Video
Clips of **2–5 seconds** with Wan 2.2, from a prompt or from a gallery picture (**Animate** in the viewer puts it
here). Pick the video model, the shape, the length and video LoRAs. The first clip of a GPU session loads for a few
minutes; longer clips take longer. The 14B video model needs an A100.

### Multi (God mode)
Up to **150 ideas**, one per paragraph. Each goes through Prompt AI and is made on the server, also with the app
closed. **Photos**: 1–4 pictures per idea, with an optional label naming the model and LoRAs. **Videos**: one clip per
idea (Auto or 2–5 s). Follow it in the progress list; results go to the Gallery.

## 7. AI: Prompt AI and Agent

### Prompt AI
Write an idea in your own words. Prompt AI picks the model and LoRAs from your catalog, writes the prompt with the
LoRAs' keywords, and sends it to Create or Video for you to check and make.
- **Simple**: one prompt.
- **Complex**: plans up to 30 different prompts from one idea and makes them all.
- **Story**: turns your words into a story plan.

It follows the current mode's rules and needs the GPU to be on.

### Agent
A chat that does the work for you, on your own chat model on the GPU. Examples:
- *"make 20 pictures with juggernaut-xl of a woman in a red dress in Paris into a new album Paris, then stop the GPU"*
- *"how is my workflow going?"*
- *"put my 5 best rated pictures into Favourites"*

It looks up models and LoRAs, runs or schedules workflows (it reads times in your device's time zone), searches,
rates and files the gallery, and stops the GPU. Each tool it used shows above its answer; tap one to see the result.
- **+** puts a model and its LoRAs into your message with their exact names. The mode chips at the top of it (Sex, BDSM, PreSex, …) only choose which mode's models and LoRAs the lists show; the app's mode stays as it is. Tick a LoRA, then tap the keywords you
  want: those go into every prompt made with it. Tick none and Prompt AI picks them.
- **Agent model**: the prompt model runs beside the pictures; a big chat model is cleverer but needs the whole GPU.
- **Start the GPU if it is off**: the agent needs the GPU to think.
- **On a T4** the agent's runs wait **paused** on the Workflow tab: make all you want, unload the chat model
  (GPU → Manage), then press **Start** on each.
- Chats are kept on the server (folder button). The phone notifies you when an answer is ready.
- The agent puts pictures in an album only when you name one; otherwise use **Sort** in the Gallery later.

## 8. Chat: Chat, Role play, Story
Switch between the three views at the top.

### Role play
Your own characters on a chat model: name, persona, scenario, first message. Characters are kept on the server, so the
phone and the web share them. **Make story** asks for a title and turns the whole role play into a story.

### Chat
A plain chat with the same model; only your messages and its replies are sent.

### Both
- **Save** keeps the conversation on the server; from then on it saves itself after every message.
- **Saved chats** lists them: open one to go on, rename or delete it. **Import .txt** brings back a chat you saved as
  text. **New chat** starts afresh; the saved one stays.
- A big chat model may need the whole GPU: while it writes, pictures wait, and the other way round. Work waits in the
  order it was asked.

### Story
1. Describe the woman or women and the man or men (**From Cast** adds one of your characters).
2. Write the plot and any extra instructions.
3. Pick **Short**, **Medium** or **Long** and start.

The story is written on the server by the chat model (also with the app closed). Read it here; it is kept in
**Files → Stories**. Gore mode has no stories.

## 9. Workflow
A list of work the server does one after the other, with the app closed.

**Workflow tab (the list):**
- **Stories** (on/off): one idea per paragraph; Prompt AI plans each and the chat model writes it. **Make a cover** and
  **Make pictures** add pictures to each story.
- **Picture and video sets** (on/off): **Add set** asks for **Pictures** or **Video clips**, the album (one you have, a new
  name, or **No album**), the model, up to 4 LoRAs (tap a LoRA's keywords to have exactly those in every prompt), how
  many (1–50), for clips their length, the shape, and what they show. Prompt AI writes a different prompt for each.
  **Copy** and the arrows change the order.
- **Start the GPU if needed, stop it at the end** saves money.
- **Start at a set time** runs it later (within 7 days), GPU and all.
- **Run** (or **Add to the queue** while another run is going).
- **Saved workflows** keeps named lists on the server: save, load, delete.

**Tasks tab:** every run, in order: running first, then waiting (next first), scheduled, paused, then finished (newest
first). Each run has **Pause**, **Start**, **Rerun**, **Copy to new** (waits paused) and **Cancel**. Tap a set to see
its prompt, model and LoRAs; before it starts you can change it or **Delete set**. The phone notifies you when a run
ends.

## 10. Files: Gallery, Stories, Cast, LoRAs

### Gallery
- **All, Photos, Videos, Favourites**; the album list (with **Today** and **Yesterday**: everything made that day, from
  all albums); the search box; **Best rated** sorts by stars.
- Tap a picture to open the **viewer** ([11](#11-the-viewer-and-the-picture-tools)).
- **Select** (long press on the phone) several pictures to delete them or put them in an album. The download button on an album saves it as a zip.
- **Sort** (the wand) files today's and yesterday's pictures into albums by your auto-album rules; **Whole gallery** in
  its result sorts everything. Sorted pictures are taken out of catch-all albums such as Mix or Agent. Pictures from
  Create, Prompt AI and the Agent start in no album until you sort them.

### Stories
The stories you kept: read, rename, edit, bookmark your place, export as .txt or .md, or **Continue** with a new part.

### Cast
Your characters: name, age (21 or over), looks, personality, clothing style. Used by **From Cast** in Story and by the
`{character}` blank in prompt templates. Shared between the phone and the web.

### LoRAs
Every LoRA in the catalog for the current mode (or every mode), with search and a family filter. Each card shows its
family, its keywords, a button to its Civitai page and that page's sample pictures.

### Manage (bottom bar)
Everything the server knows, in one tab; the chips on top switch the view:
- **Picture models**: the checkpoints, with search (the box stays at the top while you scroll). The star sets the
  default; the bin removes it. **Add from Civitai** and **Add by hand** are on the same view.
- **LoRAs**: the same for LoRAs (search by name or trigger word), with keywords and the default weight.
- On every card: the **sample pictures** of its Civitai page, its **family** (SDXL, Pony, Illustrious, SD 1.5, or
  Every family for a LoRA; **Auto** takes it from Civitai again) and the **modes** it shows in. Tap several mode chips
  to show it in more than one mode (Sex and BDSM, say); Every mode stands alone, and Gore never goes with a sexual mode.
- **Use with the Agent** (the robot): on a LoRA, a dialog shows a drop-down list of the picture models it works with
  and its **keywords as pills**: tap the ones to use, several if you like (none picked: the agent picks). **Add** puts
  it in the bar; tap the robot on more LoRAs the same way (up to 4). On a model, it starts with that model. The bar at the bottom shows what's
  gathered; **Agent** opens the Agent with them in the message box. Write what to make and send.
- **Chat models**: the models for chat, role play, stories, the agent and Prompt AI. **Edit** changes the description
  shown with one. **Remove** leaves it out of every list and stops it if it's on the GPU; it then shows under
  **Removed**, where **Put back** brings it back. The last model of a kind can't be removed. **Models on the GPU**
  opens the screen that downloads, starts and stops them.
- **Find**: search civitai.red, Civitai and Hugging Face and add what you pick (the same as the magnifier).

## 11. The viewer and the picture tools

**Top:** close, the **stars** (rate 1–5), **♥** (favourite), **Save** (to the phone's Pictures, or a download on the
web), **Share**. Swipe (phone) or use the arrows / arrow keys (web) for the next picture.

**Bottom** (scroll sideways for more):

| button | what it does |
|---|---|
| **Animate** | makes a video clip starting from this picture (opens Create → Video) |
| **Inpaint** | redraw only a part you paint (below) |
| **Upscale** | twice the size and sharper; nothing else changes; works up to 2048 px |
| **Fix** | finds faces and hands and redraws each one in full detail |
| **Vary** | new pictures close to this one |
| **Outpaint** | makes the canvas bigger and draws the new part to match |
| **Pose** | a new picture in the same pose, from your description |
| **Reuse** | puts its settings into Create |
| **Template** | saves its prompt as a template with blanks |
| **Story** | starts a story from its prompt |
| **Info** | prompt, model, LoRAs, seed and the other settings |
| **Delete** | removes it from the server |

All tools make **new pictures** in the Gallery; the original stays. Tap a result to use the tool again on it. They need
the GPU on; the first use of a tool in a GPU session downloads its small model (a minute or two). The mode's rules
apply as in Create.

### Inpaint
1. Paint over the part to redraw, a little past its edges. **Eraser**, **Undo** and **Clear** fix the mask; **Brush size**
   changes the brush.
2. Write what that part should show (only that part, not the whole scene).
3. **Strength**: 0.65–0.8 redraws, 0.3–0.5 touches up.
4. **Only the masked area** (on): the part is drawn at full resolution and blended back, so small details come out
   sharp. **Padding** gives the model more of the surroundings to match.
5. Pick 1–4 results and tap **Inpaint**.

### Upscale
Tap **Upscale**. Good before printing or as a wallpaper. Upscale once; a picture over 2048 px is refused.

### Fix (faces & hands)
1. Choose **Faces**, **Hands** or both.
2. The prompt is the picture's own; change it if you like.
3. **Strength** 0.3–0.5 touches up, higher redraws more (and can change the face more).
4. 1 or 2 results. If nothing is found it says so.

### Vary (variations)
1. **Strength**: 0.3 stays close, 0.7 is loose.
2. Change the prompt to steer them (e.g. another hair colour), or leave it.
3. 1–4 results.

### Outpaint
1. Choose how much to add on each side: **Left, Right, Top, Bottom**, 25–100% of the picture each.
2. Keep the prompt or describe what should appear in the new part.
3. Tip: to turn a portrait into a landscape, add 50% left and 50% right. The result can be at most 3072 px.

### Pose
1. Describe the **new** picture: who, clothes, place, light.
2. **Shape**: Same, Portrait, Landscape or Square.
3. **How closely to follow the pose**: 0.8 is a good start; lower gives the model more freedom.
4. The picture's LoRAs are off by default here; turn them on if you want them.

For Fix, Vary, Outpaint and Pose the picture's own **model** and **LoRAs** are used unless you pick another model
(LoRAs only work with the picture's own model).

## 12. Top bar: Find, GPU activity, Events, Settings

### Find models & LoRAs (magnifier)
Opens Manage → Find. Searches civitai.red, Civitai and Hugging Face with your tokens. Pick a result and a version, then **add** it to the
catalog with the mode it belongs to; the type, base model and keywords are read for you.

### GPU activity (chip)
Events filtered to what the GPU did: started, stopped, picture model loaded or unloaded, LoRAs, chat models ready or
stopped, downloads.

### Events (bell)
What happened on the server, newest first: GPU starts and stops, finished and failed jobs, workflows, training and
errors. Filters: **All**, **GPU**, **Problems**. The list is kept on the server, also after it restarts.

### Settings (gear)
- **Connection**: server address and API key.
- **AI models**: which model Prompt AI uses and which chat model writes stories and chats; start or stop them.
- **Models on the GPU**: see [13](#13-models-on-the-gpu).
- **App lock** (phone): asks for your fingerprint or PIN when the app opens.
- The app version is at the bottom.

## 13. Models on the GPU
Settings → **Models on the GPU** lists every model in four groups: **Agent & Prompt AI**, **Chat (role play and
stories)**, **Video** and **Images**. Tap a group's title to fold it; the search box finds a model by name.

| state | meaning |
|---|---|
| **Running** | loaded on the GPU now |
| **Downloading** | being fetched (with progress) |
| **Downloaded** | on the GPU's disk, starts quickly |
| **Not downloaded** | will be fetched when needed |

Buttons: **Download** (to the disk, not loaded), **Start** (load it), **Stop** (free the GPU). Models also start and stop
by themselves when a job needs them. A big chat model needs the whole GPU, so starting it unloads the picture model.
The GPU must be on.

## 14. Models, LoRAs and families
- A **model** (checkpoint) makes the pictures. A **LoRA** is a small add-on that teaches a model a style, an outfit, a
  pose or a look. A LoRA works only with models of its **family** (SDXL, Pony, Illustrious, SD 1.5, video); the app
  shows only LoRAs that fit the model you picked.
- Each LoRA has a **weight** (how strong, usually 0.6–1.0) and **keywords** (trigger words to put in the prompt).
- Each model and LoRA has a **mode** (category): it is listed only in that mode, and in God.
- **Add** one: GPU → Manage → **Manage models & LoRAs** → **Add from Civitai** (paste a link; everything is read for
  you) or **Add by hand**; or with Find models & LoRAs. Tap an entry to change its mode, weight or keywords, or delete
  it.
- Most Civitai downloads need your **Civitai API key** under Download tokens.

## 15. Saving compute units
- The GPU costs units for every hour it is on, also when idle. **Stop** it when you are done, and keep **auto-stop** on.
- In workflows, tick **Start the GPU if needed, stop it at the end**.
- An L4 is the best value for pictures; a T4 is cheaper but 2–3 times slower; an A100 only for big chat models,
  the 14B video model or many things at once.
- **Download to the VM** before a long session, so no time is lost loading.
- Group work: put many sets in one workflow instead of starting the GPU several times.

## 16. Writing good prompts
- Put the most important words first: the subject, then clothes and pose, then place, light and camera
  (*"photo of a woman, 30, red coat, walking in rain, city street at night, neon light, 50mm"*).
- Prompts over about 75 words are cut by the model: keep them short.
- Use the LoRA's **keywords** (tap them in the LoRA list).
- Use the **negative prompt** for what to avoid (*blurry, extra fingers, text, watermark*).
- Same seed + same settings = the same picture: change one thing at a time to see what it does.
- Let **Prompt AI** write it when you are unsure; edit what it gives you.
- Then use **Fix**, **Vary** or **Upscale** on the best one.

## 17. Phone only and web only
| | phone (APK) | web |
|---|---|---|
| Notifications when work ends | yes, also with the app closed | no (watch Tasks or Events) |
| App lock (fingerprint / PIN) | yes | no; don't remember the key on shared computers |
| Save a picture | to the phone's Pictures | a download |
| Share | Android share sheet | the browser's share or a download |
| Next picture in the viewer | swipe | arrows or arrow keys |
| Everything else | same | same |

## 18. Problems and answers
| problem | what to do |
|---|---|
| **Can't connect** | Check the address (starts with `https://`) and the key in Settings. The server may be down: try `https://<your server>/api/health` in a browser; it should show `{"ok":true}`. |
| **GPU won't start: "HTTP 503"** | Google has no free GPU of that type right now. Try another type or later. |
| **Asked for an L4 but got a T4** | Colab sometimes gives a T4 when no L4 is free. Events says so, and the app then treats it as a T4: before a picture it unloads the bigger prompt model so the picture model fits. Pictures are slower; stop and start again later for an L4. |
| **GPU won't start: out of units** | Buy compute units in your Colab account. |
| **The first picture takes long** | The model loads first (1–3 min, longer the first time it downloads). Use Download to the VM next time. |
| **"Waiting for the chat model to finish"** | A story or chat reply is being written on a big chat model; the picture starts by itself after. |
| **A LoRA isn't listed** | It shows only with models of its family and only in its mode (or God). Check it in Manage models & LoRAs. |
| **Refused: "remove …"** | A word matched a content check. Rephrase without it. |
| **A tool says no face or hand was found** | Fix only works when they are clearly visible; try Inpaint and paint them yourself. |
| **Pose says no pose was found** | The picture needs a clearly visible person. |
| **A workflow shows an error after a server update** | It was running during the restart: press **Rerun**. |
| **A call seems stuck** | GPU → Server → **Cancel stuck call**, then try again. |
| **Pictures are in the wrong album** | Use **Sort** in the Gallery, or select them and move them. |

For the server side (install, update, the code) see [TECHNICAL.md](TECHNICAL.md).
