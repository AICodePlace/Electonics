package com.aicodeplace.imagegen.core

// Made by help/gen_help.py from help/help.json: change that file, then run the script.

data class HelpTopic(val title: String, val text: List<String>)

val HELP: Map<String, HelpTopic> = mapOf(
    "SESSION" to HelpTopic("GPU", listOf(
        "Server: start or stop a Colab GPU (T4, L4, A100, A100 80 GB, G4). The price in compute units per hour shows beside each.",
        "Start with: the picture model (pictures right away) or Agent model only (the agent's chat model loads, no picture model; the first picture loads its model then).",
        "High RAM asks for a machine with more memory (Colab Pro or Pro+; not for L4). Try a smaller GPU if it isn't free: when Colab has none of the GPU you picked, the next one is tried (G4, A100 80GB, A100, L4, T4) and Events says which one started.",
        "Auto-stop stops an idle GPU after the minutes you set. A workflow only stops a GPU it started itself.",
        "Colab sessions (under Server) lists every session on your account. A GPU you started yourself on the Colab website (for example when it gives you an L4 or A100 and the app only gets a T4) shows an Adopt button: ImageGen takes it over, installs its image server on it and then uses it as its own, so Stop in the app deletes it.",
        "Manage: the loaded model. Unload picture model frees the GPU for the agent or a chat model. Also Manage models & LoRAs, Rules & keywords, and Download to the VM (models and LoRAs ahead of time, so the first picture starts at once).",
        "Train: your own LoRA from 5-150 of your pictures. Pick a name, a made-up trigger word, a caption, the model and the strength. It trains on its own GPU, or on the running one (it stays on).",
        "On a T4: Prompt AI uses the small 4B prompt model, and the agent's runs wait paused until you press Start.",
    )),
    "CREATE" to HelpTopic("Create: photo", listOf(
        "The switch at the top picks Photo, Video or Multi (Multi in God mode only).",
        "Write a prompt, pick the model, the shape and 1-4 pictures. The LoRAs listed are the mode's LoRAs for that model's family (the coloured capsule). Tick one to see its keywords; tap a keyword to add it to the prompt.",
        "More options: negative prompt, steps, CFG, sampler and seed (-1 = random).",
        "The mode switch at the top (Sex, BDSM, Hentai, PixG, PreSex, AnSex, HeSex, Gore, God) decides which models and LoRAs show and which rules apply. PreSex, AnSex and HeSex are your own sex modes: they start empty, so set models and LoRAs to them in Manage (they follow Sex mode's rules). Gore never allows sexual content.",
        "Every picture is saved in the Gallery with its settings, so Reuse in the viewer brings them back.",
    )),
    "VIDEO" to HelpTopic("Create: video", listOf(
        "Wan 2.2 clips of 2-5 seconds, from a prompt or from a gallery picture (Animate in the viewer puts it here).",
        "Pick the video model, the shape, the length and video LoRAs. Longer clips and the 14B model take much longer; the 14B model needs an A100.",
    )),
    "MULTI" to HelpTopic("Multi", listOf(
        "Up to 150 ideas, one per paragraph. Each goes through Prompt AI, then is made on the server, also with the app closed.",
        "Photos: 1-4 pictures per idea, with an optional label showing the model and LoRAs. Videos: one Wan 2.2 clip per idea (Auto or 2-5 s).",
        "Follow it in the progress list; the results go to the Gallery.",
    )),
    "PROMPT_AI" to HelpTopic("Prompt AI", listOf(
        "Write an idea in your own words: Prompt AI picks the model and LoRAs and writes the prompt, then sends it to Create or Video.",
        "Simple: one prompt. Complex: plans up to 30 different prompts from one idea and makes them all. Story: turns your words into a story plan.",
        "Complex, LoRAs auto or manual: auto lets the AI pick the model and LoRAs that fit your idea; manual uses the model and LoRAs you pick with + (and the keywords you tick) in every prompt.",
        "Add to Workflow (on a prompt, or Add all): each prompt becomes its own Workflow set, made as it is. Write more ideas, or pick other models and LoRAs, add those too, then run them all from the Workflow tab.",
        "It follows the current mode's rules (GPU, Manage, Rules & keywords). It needs the GPU to be on.",
    )),
    "AGENT" to HelpTopic("Agent", listOf(
        "A chat that does the work for you, on your own chat model on the GPU. Ask for pictures, clips or stories (\"make 20 pictures with juggernaut-xl in a red dress into a new album Paris, then stop the GPU\"), or ask how a workflow is going.",
        "+ puts a model and its LoRAs into the message with their exact names. Tick a LoRA, then tap the keywords you want for it: those go into every prompt made with it. Tick none and Prompt AI picks the keywords, as before. The mode chips at its top (Sex, BDSM, PreSex, ...) only pick which mode's models and LoRAs the lists show; the app's mode does not change.",
        "It looks up models and LoRAs, runs or schedules workflows, rates and files the gallery and stops the GPU. Each tool it used shows above its answer; tap one to see the result.",
        "Agent model: the prompt model runs beside the pictures; a big chat model is cleverer but needs the whole GPU.",
        "On a T4 its runs wait paused on the Workflow tab: make all you want, unload the chat model (GPU, Manage), then press Start on each.",
        "Chats are kept on the server (folder button); the phone notifies you when an answer is ready.",
    )),
    "STORY" to HelpTopic("Story", listOf(
        "Describe the woman or women and the man or men (From Cast adds one of your characters), the plot and any extra instructions, then pick Short, Medium or Long.",
        "It is written on the server by the chat model; read it here and keep it in Files, Stories.",
        "Story is the third switch under the Chat icon (Chat, Role play, Story). Gore mode has no stories.",
    )),
    "CHAT" to HelpTopic("Chat", listOf(
        "The Chat icon holds three views, switched at the top: Chat, Role play and Story (the icon opens the one you used last).",
        "Role play: your own characters on a chat model, kept on the server so the web and the phone share them. Make story turns the whole role play into a story.",
        "Chat: a plain chat with the same model; only your messages and its replies are sent.",
        "Save keeps the conversation on the server, and from then on it saves itself after every message. Saved chats lists them; Import .txt brings back a chat you saved as text. New chat starts afresh.",
    )),
    "WORKFLOW" to HelpTopic("Workflow", listOf(
        "A list of work the server does one after the other, with the app closed.",
        "Stories: one idea per paragraph; Prompt AI plans each and the chat model writes it. Make a cover and Make pictures add pictures to each story.",
        "Picture and video sets: Add set picks pictures or clips, the album, the model, up to 4 LoRAs (tap a LoRA's keywords to have exactly those in every prompt; none ticked: Prompt AI picks), how many (1-50) and what they show. Prompt AI writes a different prompt for each. Copy and the arrows change the order.",
        "Start the GPU if needed, stop it at the end saves money. Start at a set time runs it later (within 7 days).",
        "Tasks lists every run. Runs go one at a time and wait their turn. Each has Pause, Start, Rerun and Copy to new (waits paused). Tap a set to see or change it before it starts.",
        "Saved workflows keeps named lists on the server.",
    )),
    "GALLERY" to HelpTopic("Gallery", listOf(
        "Every picture and video, kept on your server. All, Photos, Videos and Favourites; albums, Today, Yesterday (made that day, from all albums) and the search box narrow the list; Best rated sorts by stars.",
        "Tap one to open the viewer. At the top: stars, heart, Save and Share. At the bottom: Animate (make a clip from it), Inpaint (redraw a part), Reuse (its settings in Create), Template, Story, Info and Delete.",
        "Select several to delete them or put them in an album. Agent, Create and Prompt AI pictures start in no album. The Sort button (wand) files today’s and yesterday’s pictures into albums by your auto-album rules; Whole gallery in its result sorts everything.",
    )),
    "LIBRARY" to HelpTopic("Stories", listOf(
        "The stories you kept: read, rename, edit, bookmark your place, export as .txt or .md, or Continue one with a new part.",
    )),
    "CAST" to HelpTopic("Cast", listOf(
        "Your characters: name, age (21 or over), looks, personality and clothing style.",
        "On the Story tab, From Cast adds a character's description; in a prompt template the {character} blank offers them. The phone and the web share the Cast.",
    )),
    "LORAS" to HelpTopic("LoRA explorer", listOf(
        "Every LoRA in the catalog for the current mode (or every mode), with a search box and a family filter.",
        "Each card shows its family capsule, its keywords, a button that opens its Civitai page and that page's sample pictures (previous and next). A LoRA only works with models of the same family.",
    )),
    "EVENTS" to HelpTopic("Events", listOf(
        "What happened on the server: GPU starts and stops, finished and failed jobs, workflows, training and errors, newest first.",
        "The number on the bell counts problems you haven't seen yet.",
        "GPU (the chip icon next to the bell) shows only what the GPU did: started, stopped, picture and chat models and LoRAs loaded or unloaded.",
    )),
    "MANAGE" to HelpTopic("Manage", listOf(
        "Everything the server knows, in one tab (the last button of the bottom bar). The chips on top switch the view; the search box stays at the top while you scroll.",
        "Picture models and LoRAs: each card shows the sample pictures of its Civitai page (arrows for more), its family and the modes it shows in. Tap several mode chips to show it in more than one mode (Sex and BDSM, say); Every mode stands alone, and Gore never goes with a sexual mode.",
        "Family: which models and LoRAs go together (SDXL, Pony, Illustrious, SD 1.5; Every family for a LoRA that suits all of its kind). Auto takes it from Civitai's base model again.",
        "Use with the Agent (the robot): on a LoRA, a dialog opens with a drop-down list of the picture models it works with (the one picked already comes first) and its keywords as pills: tap the ones to use, several if you like (none: the agent picks). Add puts it in the bar at the bottom; tap the robot on more LoRAs (up to 4) the same way. On a model, the robot starts with that model. Agent, in the bar, opens the Agent with them in the message box: write what to make and send.",
        "Chat models: Edit changes the description shown with one. Remove leaves it out of every list (and stops it if it's on the GPU); it then shows under Removed, where Put back brings it back. The last model of a kind can't be removed.",
        "Find: search civitai.red, Civitai or Hugging Face for LoRAs and checkpoints and add them, the same as the magnifier at the top.",
        "Each model and LoRA card shows Civitai's downloads, thumbs up (likes) and thumbs down, when it has a Civitai page. The server fetches them once a day. Under the search box, As added, Most likes and Most downloads sort the list.",
    )),
    "SEARCH" to HelpTopic("Find models & LoRAs", listOf(
        "Searches civitai.red, Civitai and Hugging Face with your tokens, so every NSFW level shows.",
        "Video LoRAs shows only video (Wan 2.2) LoRAs; then pick All video, Small (5B: runs on any GPU) or Big (14B: needs an A100).",
        "Pick a result and a version, then add it to the catalog with the mode (category) it belongs to. The type, base model and keywords are read for you.",
    )),
    "RULES" to HelpTopic("Rules & keywords", listOf(
        "The texts Prompt AI follows for each mode, and the keywords and styles added to prompts. Changes are kept on the server and apply at once.",
        "The built-in rules (minors, consent, real people) always apply and can't be turned off here.",
    )),
    "CATALOG" to HelpTopic("Models & LoRAs", listOf(
        "Every model and LoRA the server knows: its source, family, mode (category), weight and keywords.",
        "Add from Civitai reads everything from a link; Add by hand takes a link or Hugging Face repo. Tap an entry to change or delete it.",
    )),
    "SETTINGS" to HelpTopic("Settings", listOf(
        "Connection: the server address and the API key.",
        "AI models: which model Prompt AI uses, and which chat model writes stories and chats.",
        "On the phone: App lock asks for your fingerprint or PIN when the app opens.",
    )),
    "INPAINT" to HelpTopic("Inpaint", listOf(
        "Redraws only the part of the picture you paint; the rest stays as it is.",
        "1. Paint over the part to redraw, a little past its edges. Eraser, Undo and Clear fix the mask; Brush size changes the brush.",
        "2. Write what that part should show: only that part, not the whole scene.",
        "3. Strength is how much changes: 0.65-0.8 redraws, 0.3-0.5 touches up.",
        "4. Only the masked area (on): the painted part and Padding pixels round it are cut out, drawn at full resolution (1024 px on SDXL) and blended back with a soft edge, so small details come out sharp. More padding gives the model more of the surroundings to match.",
        "5. The picture's own model and LoRAs are used unless you pick another model. Make 1-4 results.",
        "The results are saved as new pictures; the original stays. Tap a result to inpaint it again. The mode's rules apply as in Create.",
    )),
    "MODELS" to HelpTopic("Models", listOf(
        "Every model, in four groups: Agent & Prompt AI, Chat (role play and stories), Video and Images. Tap a group's title to fold it; the search box finds a model by name.",
        "Download puts a model on the GPU's disk without loading it, so it starts quickly later. Start loads it, Stop frees the GPU. Running, Downloaded and Not downloaded show where each one is.",
        "Models also start and stop by themselves when a job needs them. A big chat model needs the whole GPU, so starting it unloads the picture model. The GPU must be on (GPU tab).",
    )),
    "TOOLS" to HelpTopic("Picture tools", listOf(
        "In the viewer, under a picture: Upscale, Fix, Vary, Outpaint and Pose. Each makes new pictures on the GPU; the original stays. Tap a result to use the tool again on it.",
        "Upscale: twice the size and sharper (Real-ESRGAN). Nothing in the picture changes. Works up to 2048 px.",
        "Fix (faces & hands): finds the faces and hands and redraws each one at full resolution with the picture's prompt. Strength 0.3-0.5 touches up; higher redraws more.",
        "Vary (variations): new pictures close to this one. Strength 0.3 stays close, 0.7 is loose. Change the prompt to steer them.",
        "Outpaint: a bigger canvas. Choose how much to add on each side (25-100% of the picture); the new strips are drawn to match.",
        "Pose: a new picture in the same pose. Describe who, clothes, place and light; Shape and How closely set the rest.",
        "Fix, Vary, Outpaint and Pose use the picture's own model and LoRAs unless you pick another model. The first use of a tool on a GPU session downloads its small model (a minute or two). The mode's rules apply as in Create.",
    )),
)
