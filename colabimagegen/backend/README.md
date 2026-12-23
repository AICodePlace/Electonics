# Colab ImageGen: server and phone app

You control the Colab GPU from your phone through your own Ubuntu server:

```
ImageGen app (phone)  ──HTTPS + key──►  your server (https://img.example.com)
                                           │  runs the Colab CLI, keeps every image
                                           ▼
                                        Colab GPU (L4) running the image model
```

- **Phone app:** start a GPU, generate images, browse the gallery, save and share, then stop and delete the session.
- **Server:** the backend in this folder. It runs the `colab` commands and stores a copy of every image,
  so the images stay after the Colab session is deleted.
- **Auto-stop:** the server stops the GPU by itself after 30 minutes without an image being made.
  You can change this in the app. A forgotten session can't use up your compute units.

## 1. Install on the Ubuntu server
You need:
- a domain (or subdomain) whose DNS **A record points to the server**;
- ports **80 and 443** open to the internet. Caddy uses them to get the free HTTPS certificate.

Run this from your normal user account, not root:
```bash
git clone https://github.com/AICodePlace/electonics.git
cd electonics/colabimagegen/backend
sudo ./install.sh img.example.com
```
The installer does the following:
- installs Python packages into `backend/.venv`;
- installs the Colab CLI for your user (with `uv`);
- creates `/etc/colabimggen.env` with a random **key**;
- adds the `colabimggen` systemd service;
- sets up **Caddy** with HTTPS for your domain.

When it finishes, it prints the address and key to type into the app.

If something else already serves ports 80 and 443 (nginx, or your own Caddy),
run `sudo ./install.sh img.example.com --no-caddy` and proxy the domain to `http://127.0.0.1:8090` yourself.

## 2. Log the Colab CLI in (once)
Run this as the same user:
```bash
colab sessions
```
Open the link it prints, on any device, and sign in with the Google account that has your Colab plan.

If the CLI can't log in on a server without a browser, use Google's application-default login instead:
```bash
gcloud auth application-default login --no-browser \
  --scopes=openid,https://www.googleapis.com/auth/cloud-platform,https://www.googleapis.com/auth/userinfo.email,https://www.googleapis.com/auth/colaboratory
```
Then add `IMGGEN_COLAB_ARGS=--auth adc` to `/etc/colabimggen.env` and run `sudo systemctl restart colabimggen`.

## 3. Install the app
Download [ImageGen.apk](https://github.com/AICodePlace/electonics/releases/download/imagegen-latest/ImageGen.apk)
on your phone and open it. GitHub Actions builds it from `colabimagegen/android/`.
Then enter the server address and key.

## Settings (`/etc/colabimggen.env`)
After any change, run `sudo systemctl restart colabimggen`.

| setting | meaning |
|---|---|
| `IMGGEN_API_KEY` | the key the app sends; change it to lock out old phones |
| `IMGGEN_AUTO_STOP_MINUTES` | default idle time before the GPU stops (`0` = never); the app can change it |
| `CIVITAI_TOKEN` / `HF_TOKEN` | for Civitai download links and gated Hugging Face models |
| `IMGGEN_UI_PASSWORD` | fixed password for the Colab web UI (otherwise random each session) |
| `IMGGEN_DATA` | where images are kept (default `~/.local/share/colabimggen/images`) |
| `IMGGEN_QUICK_TIMEOUT` / `IMGGEN_STUCK_SECONDS` | when a Colab call is stopped and retried (60) / reported as stuck (30) |
| `PYTHON_KEYRING_BACKEND` | `keyrings.alt.file.PlaintextKeyring` on a server without a desktop keyring, so the Colab login is kept (install the CLI with `--with keyrings.alt`) |

**Models and LoRAs** live in the server's catalog (`catalog.json` in the data folder). It is seeded once from
`../config.json` and then managed from the app (GPU → Manage models & LoRAs), the API or `imggenctl.py`.
It works while the GPU is off. You can add from a Civitai link: the type, base model and trigger words are read from Civitai.
**Download tokens** (Civitai, Hugging Face) can be set the same ways. They are stored only on the server and never sent back.

`imggenctl.py` manages the server from any terminal: `IMGGEN_URL=… IMGGEN_KEY=… ./imggenctl.py --help`.
For a step-by-step install that an agent can follow, see [`../DEPLOY_SERVER.md`](../DEPLOY_SERVER.md).

## Useful commands
```bash
journalctl -u colabimggen -f              # live log
sudo systemctl restart colabimggen
curl https://img.example.com/api/health   # should print {"ok":true}
cd electonics && git pull && sudo systemctl restart colabimggen   # update
```

## API
Every call except `/api/health` needs the header `Authorization: Bearer <key>`.

| method | path | what it does |
|---|---|---|
| GET | `/api/state` | session state, model, LoRAs, auto-stop countdown, web UI login |
| POST | `/api/session` `{"gpu":"L4"}` | start a session: T4, L4, A100 or A100-80 (A100 with high RAM); `/api/state` lists them with `cu_per_hour` in `gpu_options` |
| DELETE | `/api/session` | copy images, then stop and delete the session |
| POST | `/api/generate` `{prompt, model, loras:[{name,weight}], width, height, steps, cfg, scheduler, seed, count}` | start a job, returns `{job}` |
| POST | `/api/generate` with a video model `{prompt, model, loras, width, height, frames, fps, steps, cfg, seed, image?}` | make one video clip (`.mp4`); `image` is a gallery image to animate (image-to-video). `frames` is 4k+1 (73 = 3 s at 24 fps) |
| GET | `/api/jobs/{id}` | `status`, `progress`, `images` |
| GET | `/api/images` / `/api/images/{name}` / `/api/images/{name}/thumb` | the gallery: images (`.png`) and videos (`.mp4`, `meta.type` is `video`; the thumb is the first frame), newest first, with the settings used |
| DELETE | `/api/images/{name}` | delete an image or video |
| POST | `/api/images/{name}/rating` | `{rating: 0-5}` stars (0 clears; `ratings.json`); each gallery item has `rating`, and `GET /api/images?sort=best` lists the most stars first |
| GET | `/api/albums/{id}/zip` | the album's pictures and clips as one zip file |
| GET / POST | `/api/albums` | gallery albums `[{id, name, count, cover}]`; POST `{name, items?}` makes one (`albums.json`) |
| PATCH / DELETE | `/api/albums/{id}` | rename (`{name}`) / delete an album (its pictures stay) |
| POST | `/api/albums/{id}/items` | `{add?: [...], remove?: [...]}`; `GET /api/images?album=<id>` lists one album, `album=none` the pictures in none |
| GET / POST / DELETE | `/api/roleplay`, `/api/roleplay/{id}` | the Chat tab's role-play characters `{id, name, persona, scenario, greeting, userName}`, shared by the web app and the phone; POST adds or replaces one and keeps the app's id (`roleplay.json`) |
| GET / PUT | `/api/workflow/draft` | the Workflow tab's lists `{stories, images, stories_on, images_on, auto_gpu, story_cover, story_pictures}`, shared by the apps (Android POSTs) |
| GET / POST | `/api/agent`, `/api/agent/{id}` | the Agent tab: POST `{id?, message, model?, mode?, auto_gpu?, length?}` starts an answer (status `thinking`; one at a time); the chat model (on the GPU) answers with JSON actions and the server runs its tools (models, LoRAs, albums, workflows, gallery search, ratings, stories, GPU) until it replies. GET `/api/agent/{id}` shows the messages, each answer's `steps` [{action, message, ok, result}], `progress` and `error`; GET `/api/agent` lists chats (`agent_chats.json`) |
| POST / DELETE | `/api/agent/{id}/cancel`, `/api/agent/{id}` | stop an answer / delete a chat |
| GET | `/api/agent/rules` | `{error, tools}`: `builtin_agent_rules.py` (the agent's prompt and real-person rule, re-read when saved) |
| GET / POST / DELETE | `/api/workflow/saved`, `/api/workflow/saved/{id}` | named lists `{id, name, updated, draft}` (`workflows_saved.json`); POST `{name, draft}` (a name already used replaces that one) |
| POST / GET | `/api/workflow`, `/api/workflow/{id}/cancel` | runs `{stories: [idea], images: [{album, model, loras: [{name, weight}], count 1-50, shape, prompt, kind: image|video, seconds 2-5}], auto_gpu, story_cover, story_pictures, at?, mode, length, story_model, prompt_model}`: each story idea is planned by Prompt AI and written, then each picture set becomes a Multi run with that model and those LoRAs, its pictures added to the album (made if new); `auto_gpu` starts the GPU if it is off and stops it at the end. `at` (seconds since 1970, within 7 days, needs `auto_gpu`) sets it for later (status `scheduled`; cancel works). Runs are kept in `workflows.json`; a run cut off by a restart is marked failed and a scheduled one still starts. GET lists the last 10 runs with each step's status |
| GET / POST | `/api/chats` | saved Chat-tab conversations, newest first; POST `{id?, title?, mode, character?, model?, messages}` saves one (with its id: updates it) (`chats.json`) |
| POST | `/api/chats/import` `{text, title?}` | a chat saved as .txt by the app (Save .txt) becomes a saved chat; a role play keeps its character's name, scenario and first message |
| GET / PATCH / DELETE | `/api/chats/{id}` | the whole saved chat / rename (`{title}`, POST works too) / delete |
| POST | `/api/load` `{model}` | switch the loaded model (GPU must be ready) |
| POST | `/api/downloads` `{items: [{kind: models\|loras, name}]}` | put models and LoRAs on the GPU VM's disk now, without loading them; follow `downloads`, `on_disk` and `disk` in `/api/state` |
| POST | `/api/batch` `{ideas: [..] (up to 150), mode?, model?, count?, label?, target?: image\|video, seconds?: 2-5}` | multi generator (`label`: print the model and LoRAs under each picture): each idea goes to Prompt AI, then its image is made, one after another on the server (the app can be closed); `target: video` makes one clip per idea, `seconds` fixes its length (else Prompt AI picks it) |
| POST | `/api/batch` `{prompts: [Prompt AI results], target, mode, count, label}` | runs finished prompts (the Complex tab's **Make all**) like Multi, each checked again first |
| GET | `/api/batch` | the last multi generations with each idea's state, prompt, model and images |
| POST | `/api/batch/{id}/cancel` | stop after the idea that is running |
| POST | `/api/downloads/cancel` | drop the queued downloads (the running one finishes) |
| GET | `/api/search?q=&source=civitai_red\|civitai\|hf&kind=loras\|models&cursor=` | find LoRAs or checkpoints the server can run; real people, characters, minors and non-consent themes are left out |
| POST | `/api/catalog/hf` `{repo, kind, name?, weight?, category?, trigger_words?, dry_run?}` | add a Hugging Face repo (diffusers checkpoint, or a repo's .safetensors file) |
| GET | `/api/catalog` | all models and LoRAs: source, type, trigger words, Civitai link, size |
| POST | `/api/catalog/civitai` `{url, name?, weight?, category?, trigger_words?, dry_run?}` | add a checkpoint or LoRA from a Civitai link (type and base model are detected) |
| POST | `/api/catalog/models` `{name, source, arch, vae?}` · `/api/catalog/loras` `{name, source, arch, weight, trigger_words?}` | add by link or Hugging Face repo. `arch`: `sdxl`, `sd15`, or `wan5b` (video: a Wan 2.2 TI2V-5B diffusers repo, and its LoRAs) |
| PATCH or POST | `/api/catalog/loras/{name}` `{default_weight?, trigger_words?, family?, category?}` | edit a LoRA. `category` is the app mode it shows in: `sex`, `bdsm`, `hentai`, `pixg`, `gore` or `any` (every mode; God mode shows everything). Models take `category` too (default `any`) |
| DELETE | `/api/catalog/{models\|loras}/{name}` | remove an entry |
| PUT | `/api/catalog/default` `{model}` | the model a new session loads |
| GET / PUT | `/api/secrets` `{civitai_token?, hf_token?}` | which tokens are set / set them (empty string removes); values are never returned |
| PUT | `/api/settings` `{auto_stop_minutes}` | change auto-stop |
| GET | `/api/log` | the GPU server's install and run log |
| GET | `/api/events?since=<id>` | what happened (state changes, stuck Colab calls, jobs), oldest first; `/api/state` has `last_event_id`, `stuck` and `colab_calls` |
| GET | `/api/colab/sessions` | every Colab session on the account (also ones started elsewhere) and the compute-unit balance |
| DELETE | `/api/colab/sessions/{endpoint}` | stop and delete that session; works while a call is stuck |
| POST | `/api/colab/sessions/{endpoint}/join` | use a running GPU session started by this server (by name) instead of a new one |
| POST | `/api/colab/cancel` `{older_than?}` | stop Colab calls that get no answer |
| GET | `/api/llm` | chat models (`llms` in `config.json`): `role` (`chat` = roleplay, `prompt` = Prompt AI), `exclusive` (needs the whole GPU), `state` (`off`, `starting`, `downloading`, `loading`, `ready`, `error`), `progress` |
| POST | `/api/llm/start` · `/api/llm/stop` `{model}` | download (first time in a session) and load a chat model / unload it. Starting an exclusive model unloads the image model and the other chat models; images and videos are refused until it stops |
| POST | `/api/chat` `{model, messages:[{role,content}], temperature?, max_tokens?}` | start a reply, returns `{job}` |
| GET | `/api/chat/{job}` | `status`, the `text` so far, `error`, and for Prompt AI the `result` |
| POST | `/api/story` `{women, men, plot, notes?, length: short\|medium\|long, model?}` | write a story on the server (planned, then in parts); refused words are named in the error |
| GET | `/api/story` · `/api/story/{id}` | the last 30 stories (list: text cut short) / one story with all its text, `status`, `part` of `parts` |
| POST | `/api/story/from-chat` `{title, character: {name, persona, scenario?}, user_name?, messages: [{role, content}], notes?, model?}` | the app's roleplay chat (kept on the device) turned into a story in prose, part by part; every story check applies; up to 20000 words of chat |
| POST | `/api/story/{id}/rewrite` `{notes?, model?}` | a better version as a new story titled "1 <title>" (next number for a rewrite of a rewrite), written section by section; the original is not changed |
| POST · DELETE | `/api/story/{id}/cancel` · `/api/story/{id}` | stop a story / delete it |
| PATCH | `/api/story/{id}` `{title?, text?, kept?, bookmark?, restore?, rating?}` | rename, edit, keep, bookmark; `rating` 1-5 stars (0 clears; allowed while it is being written) |
| GET · POST | `/api/train` `{name, trigger, caption?, model, strength?: quick\|normal\|strong, rank?: 8\|16\|32, resolution?: 768\|1024, category?}` | LoRA trainings (newest first) / a new draft. The caption and name go through the content checks; the model must be SDXL, Pony or Illustrious |
| PATCH · DELETE | `/api/train/{id}` `{… , captions?: {file: text}}` | change a draft (also per-picture captions) / delete it and its pictures (a trained LoRA stays in the catalog) |
| POST | `/api/train/{id}/images` (the picture's bytes as the body) · `/api/train/{id}/gallery` `{names}` | add a picture (≤ 30 MB, ≥ 256 px; 150 at most) / pictures from the gallery |
| GET · DELETE | `/api/train/{id}/images/{file}?size=` | a picture (JPEG, `size` px for a preview) / remove it |
| POST | `/api/train/{id}/start` `{gpu?: main\|T4\|L4\|A100\|A100-80}` · `/api/train/{id}/cancel` | train (5+ pictures): on a Colab session of its own (`imggen-train`, the default L4), stopped when the training ends, or on the main GPU (`main`: its image model is unloaded until it ends) / stop and keep what it learned. When done, the LoRA is added to the catalog |
| GET | `/api/trained/{name}.safetensors?sig=` | a trained LoRA, for the GPU to download (signed link, no API key) |
| GET · PUT | `/api/rules` `{lists?: {id: [words]}, texts?: {id: text}}` | the content checks' built-in words (read only) and the owner's words and extra instructions; see [`../docs/CHECKS.md`](../docs/CHECKS.md) |
| POST | `/api/promptai` `{idea, target: image\|video, model?, mode?: sex\|bdsm\|hentai\|pixg\|gore\|god}` | Prompt AI: a prompt model writes the prompt and picks the model and LoRAs from the catalog. `result`: `{target, model, loras:[{name,weight}], prompt, negative_prompt, shape, seconds?, notes}`. Ideas about minors are refused; it uses only LoRAs of the mode (and `any`), sex and BDSM modes refuse blood, torture, killing and non-consent, and gore mode refuses sexual content |
| POST | `/api/promptai/plan` `{idea, target, count: 1-30, model?, mode?}` | Complex tab: plans `count` variations of the idea, then writes each prompt with longer guidance. `GET /api/promptai/plan/{id}`: `{status: planning\|writing\|done\|error\|cancelled, progress, variations, items: [Prompt AI results + idea], errors, error}`; `POST …/{id}/cancel` |
| POST | `/api/promptai/story` `{text, parts?: 0 (auto) or 2-12, model?}` | Story tab: the reader's own words become the Story creator's fields; the chat job's `result`: `{title, women, men, plot (numbered parts), notes, length}`. `POST /api/story` takes an optional `title` |

### Stuck Colab calls
The Colab CLI sometimes sends code to the VM and never gets an answer; the next call usually works.
The backend stops a quick call (status, job poll, catalog change) after `IMGGEN_QUICK_TIMEOUT` seconds
(default 60) and tries again; it reports a call as stuck after `IMGGEN_STUCK_SECONDS` (default 30).
A start only fails after 5 missed status checks in a row. Each of these shows up as an event in the app
(Events tab), and the GPU tab offers *Cancel stuck call*.
