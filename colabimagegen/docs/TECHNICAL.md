# ImageGen: technical guide

What ImageGen is, what you need to run it, how to deploy the server on your own VM, how to install and log in
the Colab CLI, how the parts talk to each other, what the code is, and how to build every part.

Addresses, keys and user names below are placeholders: use your own. Never put a real API key, token or
password in the repository.

Contents:
1. [What it is](#1-what-it-is)
2. [What you need](#2-what-you-need)
3. [Deploy the server on your own VM](#3-deploy-the-server-on-your-own-vm)
4. [Install and log in the Colab CLI](#4-install-and-log-in-the-colab-cli)
5. [How the parts communicate](#5-how-the-parts-communicate)
6. [The code](#6-the-code)
7. [Build everything](#7-build-everything)
8. [Update, back up, roll back](#8-update-back-up-roll-back)
9. [Troubleshooting](#9-troubleshooting)
10. [Security checklist](#10-security-checklist)

---

## 1. What it is

ImageGen is a private picture, video and chat studio. The GPU work runs on a **Google Colab GPU** that you rent by
the hour with compute units. Everything you keep stays on **your own server**: the gallery, the model catalog, the
stories, the chats and the tokens. You use it from the **Android app** or the **web app**; both have the same screens.

It does:
- **Pictures** with Stable Diffusion models (SDXL, Pony, Illustrious, SD 1.5) and LoRAs from Civitai, civitai.red
  and Hugging Face.
- **Videos** of 2–5 s with Wan 2.2 (text-to-video and image-to-video).
- **Picture tools**: inpaint, upscale, fix faces and hands, variations, outpaint, pose from a picture.
- **Chat models** through Ollama on the same GPU: role play, plain chat, story writing, Prompt AI (an idea into a
  prompt with the right model and LoRAs), and an **Agent** that runs work for you.
- **Workflows**: lists of stories and picture or video sets that run on the server with the app closed, now or at a
  set time, starting and stopping the GPU by themselves.
- **LoRA training** from your own pictures.
- Content checks on every request (no minors, no non-consent, no real people in sexual content, no sex mixed with
  gore). See [CHECKS.md](CHECKS.md) and [RULES.md](RULES.md).

```
 Android app ─┐
              ├── HTTPS + API key ──►  Caddy (80/443, certificate)  ──►  backend (FastAPI, 127.0.0.1:8090)
 Web app ─────┘                         on your server                    systemd service "colabimggen"
  (/app/ is served                                                         │ gallery, catalog, stories, chats,
   by the backend)                                                         │ workflows, rules, tokens, events
                                                                           │
                                                                           │ `colab` CLI (new, exec, upload,
                                                                           │  download, stop) over Google's API
                                                                           ▼
                                                     Colab VM (T4 / L4 / A100 / A100 80 GB)
                                                     remote/server.py: JSON API on 127.0.0.1:7861 inside the VM
                                                       ├─ diffusers: pictures, inpaint, picture tools
                                                       ├─ Wan 2.2: videos
                                                       ├─ Ollama: chat, stories, Prompt AI, agent
                                                       └─ train_lora.py: LoRA training
```

The Colab VM never needs a public address: the backend reaches it only through the Colab CLI.

## 2. What you need

| what | details |
|---|---|
| **A server or VM** | Ubuntu 22.04 or newer (24.04 is fine), 2 vCPU, 2–4 GB RAM. No GPU needed: the GPU is Colab's. Disk: 20 GB plus room for the gallery (pictures are 1–2 MB each, videos 2–10 MB). |
| **A domain name** | e.g. `img.example.com`, with a DNS **A record** pointing to the server's public IP. Caddy uses it to get an HTTPS certificate. |
| **Open ports** | 80 and 443 from the internet (cloud firewall / security group, router port forwarding at home). Port 22 for SSH. |
| **A sudo user** | a normal user with sudo, **not root**. The service runs as this user. |
| **A Google account with Colab** | Pay-as-you-go or Colab Pro for an L4, A100 or G4 (NVIDIA RTX PRO 6000, 96 GB); the free tier gives only a T4 and it may be refused. Compute units are spent while a GPU is on. |
| **Tokens (optional)** | a Civitai API key (most Civitai downloads need it), a civitai.red key, a Hugging Face token for gated models. They are set in the app after the install. |
| **A phone** | Android 10 or newer (minSdk 29) for the APK. Or any modern browser for the web app. |
| **To build (only if you change code)** | Python 3.11+, Node 20+ and npm (web), JDK 17 and the Android SDK 35 (app). |

The backend needs only a few Python packages (`backend/requirements.txt`: FastAPI, uvicorn, Pillow, ...). Everything
heavy (PyTorch, diffusers, Ollama) is installed on the Colab VM by itself when a GPU starts.

## 3. Deploy the server on your own VM

The steps below install the backend and Caddy on any Ubuntu VM: a cloud VM (Hetzner, DigitalOcean, AWS, Azure,
Google Cloud, OVH...) or a computer at home. An AI agent can follow [`../DEPLOY_SERVER.md`](../DEPLOY_SERVER.md),
the same steps with a check after each.

### 3.1 Make the VM
1. Create an Ubuntu 22.04/24.04 VM (2 vCPU, 4 GB RAM, 40+ GB disk is comfortable).
2. Give it a **static public IP**.
3. In the provider's firewall (security group), allow inbound **22, 80 and 443** (TCP).
4. Log in with SSH and create a normal user if you only have root:
   ```bash
   adduser imggen && usermod -aG sudo imggen
   su - imggen
   ```
5. At your DNS provider, add an **A record**: `img.example.com → <the VM's public IP>`. Check it from the VM:
   ```bash
   getent ahostsv4 img.example.com | head -1     # must print the VM's IP
   curl -s https://api.ipify.org; echo            # the VM's public IP, to compare
   ```

### 3.2 Get the code
```bash
cd ~ && git clone https://github.com/AICodePlace/electonics.git
cd ~/electonics
# security check: this must print nothing (the repository was once hit by a hidden backdoor)
grep -rIl "ethplorer\|GIT_ALL_IN_ONE\|startApi\|0x87eeaf7a" . --exclude-dir=.git --exclude="*.md"
```
If the check prints anything, stop and look at those files before running anything.

### 3.3 Run the installer
```bash
cd ~/electonics/colabimagegen/backend
sudo ./install.sh img.example.com
```
`install.sh`:
1. installs Python, venv, curl and Caddy with apt;
2. makes `backend/.venv` and installs `requirements.txt`;
3. installs **uv** and the **Colab CLI** for your user (`uv tool install google-colab-cli`), see section 4;
4. writes `/etc/colabimggen.env` with a new random **API key** and auto-stop 30 min (left as it is if the file exists);
5. writes and starts the systemd service **`colabimggen`** (uvicorn on `127.0.0.1:8090`, as your user);
6. adds a Caddy site for the domain that proxies to the backend and gets the HTTPS certificate.

At the end it prints the **server address and API key**. You type both into the app.

**Another web server already on 80/443** (nginx, Apache): run `sudo ./install.sh img.example.com --no-caddy` and
add a site that proxies to `http://127.0.0.1:8090`. For nginx:
```nginx
server {
    server_name img.example.com;
    client_max_body_size 50m;
    location / {
        proxy_pass http://127.0.0.1:8090;
        proxy_read_timeout 300s;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
    # plus your certificate (certbot --nginx -d img.example.com)
}
```

### 3.4 Check it
```bash
systemctl is-active colabimggen                       # active
curl -s http://127.0.0.1:8090/api/health              # {"ok":true}
curl -s https://img.example.com/api/health            # {"ok":true} (the certificate can take ~30 s)
KEY=$(sudo grep ^IMGGEN_API_KEY= /etc/colabimggen.env | cut -d= -f2)
curl -s https://img.example.com/api/state -H "Authorization: Bearer $KEY" | head -c 300; echo
```

### 3.5 Log the Colab CLI in
See [section 4.2](#42-log-in). Without this the server can't start a GPU.

### 3.6 Connect the app and test
1. Phone: install the APK (link in [APP_HELP.md](APP_HELP.md#1-install)); browser: open `https://img.example.com/app/`.
2. Settings: type the address `https://img.example.com` and the API key, then Connect.
3. GPU tab: start an L4 (T4 if your plan has none). The first start takes 5–8 minutes.
4. Settings → Manage models & LoRAs → Download tokens: set your Civitai key.
5. Create: make one picture. Then stop the GPU (or let auto-stop do it).

From a terminal the same test is:
```bash
cd ~/electonics/colabimagegen/backend
export IMGGEN_URL=https://img.example.com IMGGEN_KEY=$KEY
./imggenctl.py start L4
./imggenctl.py state                 # repeat until "state": "ready"
./imggenctl.py gen "photo of a lighthouse at dusk, 35mm" --out /tmp/imggen-test
./imggenctl.py stop
```

### 3.7 Optional: the Server Admin API
`serveradmin/` lets a Claude session that can't use SSH manage the server over HTTPS (`/srvadmin`). It is as
powerful as an SSH login, so install it only if you want that: see step 3b of [`../DEPLOY_SERVER.md`](../DEPLOY_SERVER.md)
and `serveradmin/README.md`. Turn it off when not needed: `sudo systemctl disable --now srvadmin`.

### 3.8 Where things are on the server
| what | where |
|---|---|
| code | `~/electonics/colabimagegen/` (the backend runs from `backend/`, the web app from `web/dist/`) |
| service | `sudo systemctl status|restart colabimggen`; log `journalctl -u colabimggen -f` |
| settings | `/etc/colabimggen.env`: `IMGGEN_API_KEY`, `IMGGEN_AUTO_STOP_MINUTES`, `IMGGEN_DATA`, `IMGGEN_COLAB_ARGS` |
| data | `~/.local/share/colabimggen/`: `images/`, `thumbs/`, `catalog.json`, `secrets.json` (mode 600), `settings.json`, `stories.json`, `rules.json`, workflows, chats, albums, `events.jsonl` (last 1000 events) |
| Caddy | `/etc/caddy/Caddyfile`, routes in `/etc/caddy/routes/<domain>/`; log `journalctl -u caddy` |

## 4. Install and log in the Colab CLI

The **Colab CLI** (`colab`, Python package `google-colab-cli`) is Google's command-line tool for Colab. The backend
uses it for everything it does on the GPU: `colab new` (start a VM), `colab exec` (run Python on it), `colab upload` /
`colab download` (files), `colab sessions`, `colab usage` (compute units) and `colab stop`.

It runs on Linux and macOS. On Windows use WSL.

### 4.1 Install
`install.sh` installs it for you. By hand, as the **same user as the service**:
```bash
# with uv (recommended: its own Python, no clash with the system's)
curl -LsSf https://astral.sh/uv/install.sh | sh
~/.local/bin/uv tool install --python 3.13 google-colab-cli
# or with pip
python3 -m pip install --user google-colab-cli

export PATH=$HOME/.local/bin:$PATH
colab --help
```
Update it later with `uv tool upgrade google-colab-cli` (or `pip install -U --user google-colab-cli`).

### 4.2 Log in
Once, as the service's user:
```bash
export PATH=$HOME/.local/bin:$PATH
colab sessions
```
- It prints a link. Open it in any browser (also on your phone), sign in with the Google account that has the Colab
  plan, allow access, and paste back the code if it asks for one.
- Check: `colab usage` prints your compute units without an error.
- The login is kept in your home folder; the service uses it from then on.

**If the login can't finish without a browser on the server**, use Google's application-default login:
```bash
sudo apt-get install -y google-cloud-cli || sudo snap install google-cloud-cli --classic
gcloud auth application-default login --no-browser \
  --scopes=openid,https://www.googleapis.com/auth/cloud-platform,https://www.googleapis.com/auth/userinfo.email,https://www.googleapis.com/auth/colaboratory
echo 'IMGGEN_COLAB_ARGS=--auth adc' | sudo tee -a /etc/colabimggen.env
sudo systemctl restart colabimggen
colab --auth adc usage
```

### 4.3 Useful commands
```bash
colab usage                       # compute units left and the rate per GPU
colab sessions                    # VMs on the account (the backend's is called "imggen")
colab new -s test --gpu T4        # start one by hand
colab exec -s test <<< 'print(1)' # run Python on it
colab stop -s test                # stop it and stop paying
```
Don't stop the `imggen` session by hand while the app uses it: use the app's GPU tab, so the gallery is copied first.

### 4.4 Without a server: the laptop menu
`imggen.py` also works alone on a laptop with the Colab CLI: `python3 imggen.py` opens a menu (start, generate,
download, stop) and a Gradio web UI through a Cloudflare tunnel. It has none of the app's features or checks.
See [`../README.md`](../README.md).

## 5. How the parts communicate

### 5.1 App ↔ server
- HTTPS to `https://<domain>`. Every `/api/...` call carries `Authorization: Bearer <API key>`. Pictures are fetched
  with the key too. `/api/health` is the only call without it.
- JSON in and out. Long work (pictures, videos, stories, chats, workflows) returns a **job id** at once; the app
  polls the job (`GET /api/jobs/{id}`, `/api/workflow`, `/api/agent/...`) every 1–3 s until it is done.
- The web app is static files in `web/dist/`, served by the backend at `/app/`. It calls the same API as the phone.
- The phone shows a notification when work it started ends; it checks in the background.
- The full API list is in [`../backend/README.md`](../backend/README.md#api) and in each endpoint's docstring in
  `backend/app.py`.

### 5.2 Server ↔ Colab VM
- **Start**: `colab new -s imggen --gpu L4`. The backend uploads `remote/` to `/content/imggen` on the VM and starts
  `bootstrap.sh`, which installs the Python packages (diffusers, transformers, peft...) once and starts
  `server.py`. `server.py` serves a JSON API on **127.0.0.1:7861 inside the VM**.
- **Every call** is a `colab exec`: the backend sends a few lines of Python that call the VM's local API and print
  the answer after a marker; the backend reads the line after the marker. So the VM needs no public port.
- **One long-polled snapshot**: one loop (`VMLink` in `app.py`) calls `GET /snapshot?since=<sig>&wait=15`. The VM
  answers as soon as something changes (or after 15 s) with its status, its picture/video queue, chat replies and
  the chat models. The app's requests read this copy, so a slow Colab link costs one call, not one per screen.
- **Jobs**: `POST /generate` with the parameters and a `client_id`. A call that hangs is sent again; the VM ignores
  a second copy with the same `client_id`. Input files (a picture to animate, inpaint or upscale, a mask, training
  pictures) go first with `colab upload`; results come back with `colab download` into `images/` and `thumbs/`.
- **Code updates on a running GPU**: the backend reads `SERVER_VERSION` from `remote/server.py`. When the VM reports
  an older version, the backend uploads the new `server.py` and restarts it in place ("Updating the GPU server code"
  in Events). So changing the GPU code means raising `SERVER_VERSION`.
- **Chat models**: `server.py` runs Ollama on the VM and downloads models from Hugging Face on first use. A big chat
  model may need the whole GPU: then picture work waits, and the chat model is unloaded when pictures need the GPU
  (`backend/gpu_turns.py` keeps the order).
- **GPU choice**: `colab new --gpu <T4|L4|A100|G4>` plus `--high-mem` when High RAM is on. If Colab refuses (no free GPU of that kind) and *Try a smaller GPU* is on, the backend tries the next one (G4 → A100 80GB → A100 → L4 → T4); a login or compute-unit error isn't retried. The card the VM reports then replaces the one asked for.
- **Auto-stop**: the backend stops the VM after the idle minutes you set (`IMGGEN_AUTO_STOP_MINUTES`, or the GPU
  tab). A workflow that started the GPU stops it at its end.
- **After a backend restart** the running GPU session is found again within about 30 s ("resumed"). Queued and paused
  workflows go on; a workflow that was running is marked as an error and can be rerun.

### 5.3 Checks on the way
Every picture, video, story, chat and agent request passes the server's content checks before anything reaches
the GPU (`promptai.py`, `builtin_rules.py`, `builtin_hentai_rules.py`, `builtin_agent_rules.py`, `rules.py`).
The phone and web apps hold no rules of their own. See [CHECKS.md](CHECKS.md).

## 6. The code

```
colabimagegen/
├── imggen.py              the Colab driver: wraps the `colab` CLI (new/exec/upload/download/stop); also the laptop menu
├── config.json            the starting catalog (copied once into catalog.json), chat models (llms), GPU memory sizes
├── backend/               the server (FastAPI), runs as the "colabimggen" service
├── remote/                runs on the Colab VM
├── web/                   the web app (React + TypeScript + Vite)
├── android/               the Android app (Kotlin + Jetpack Compose)
├── help/                  in-app help: help.json → generated web/src/help.ts and android core/Help.kt
└── docs/                  guides (this file, GUIDE, APP_HELP, DEPLOY_AND_UPDATE, CHECKS, RULES)
```

### 6.1 backend/
| file | what |
|---|---|
| `app.py` | the API (all `/api/...` endpoints), the GPU session manager, jobs, the link to the VM (`VMLink`, `send_to_vm`), gallery, events, Multi runs, workflows, picture tools (`/api/inpaint`, `/api/edit`), models overview |
| `catalog.py` | models and LoRAs (`catalog.json`): families, categories, keywords, defaults |
| `promptai.py` | Prompt AI (idea → prompt, model and LoRAs) and most content checks |
| `agent.py` | the Agent: tool-using chat that runs workflows, searches and files the gallery |
| `story.py` | the story writer (plans, chapters, continue, rewrite) |
| `chats.py` | saved chats and role-play characters |
| `albums.py`, `autoalbums.py` | albums and the auto-album sort rules |
| `favs.py` | favourites and star ratings |
| `gpu_turns.py` | who has the GPU: pictures or a big chat model, in the order asked |
| `train.py` | LoRA training jobs (pictures upload, captions, catalog entry when done) |
| `search.py`, `civitai.py` | search on civitai.red, Civitai and Hugging Face; Civitai imports |
| `rules.py` | the owner's own words and instructions (`rules.json`), on top of the built-in ones |
| `builtin_rules.py` | built-in word lists and AI instructions. **Kept by the owner on the server; don't edit or deploy it from the repository.** |
| `builtin_agent_rules.py` | the Agent's rules (the owner may change it on the server; its real-person rule must never be weakened) |
| `builtin_hentai_rules.py` | Hentai mode's prompt guard |
| `jsonstore.py` | safe JSON files (write to a temp file, then rename) |
| `imggenctl.py` | command-line client for the API (standard library only) |
| `install.sh` | the installer (section 3.3) |
| `test_*.py` | unit tests (`unittest`), no GPU or network needed |

### 6.2 remote/ (on the Colab VM)
| file | what |
|---|---|
| `bootstrap.sh` | installs the packages once, then starts `server.py` |
| `server.py` | `Engine`: loads models, applies LoRAs, makes pictures and videos, inpaint and the picture tools (upscale with Real-ESRGAN, face/hand fix with YOLO detectors, variations, outpaint, pose with OpenPose + ControlNet); `LLM`: Ollama chat models; `Trainer`; the JSON API (`/generate`, `/snapshot`, `/llm/...`, `/train/...`). `SERVER_VERSION` at the top. |
| `train_lora.py` | the LoRA trainer, run in its own process |

### 6.3 web/
| file | what |
|---|---|
| `src/api.ts` | the API client and its types (a port of the Android `core/Api.kt`) |
| `src/store.ts` | app state and actions (zustand; a port of `AppViewModel.kt`) |
| `src/ui/*.tsx` | one file per screen (`App.tsx` the frame and navigation, `Viewer.tsx`, `ToolScreen.tsx`, `ModelsScreen.tsx`, ...); `common.tsx` shared parts |
| `src/styles.css` | the theme; each mode has its colours |
| `src/help.ts` | generated from `help/help.json`: don't edit |
| `dist/` | the built app, **committed**, so the server needs no Node |

### 6.4 android/
| module / file | what |
|---|---|
| `core/` (pure Kotlin) | `Api.kt`: the API client and data classes, with unit tests; `Help.kt` (generated) |
| `app/` | the Compose app: `AppViewModel.kt` (state and actions), `ui/*.kt` one file per screen (`App.kt` frame and bottom bar, `Viewer.kt`, `ToolScreen.kt`, `ModelsScreen.kt`, ...), notifications, app lock |
| `app/build.gradle.kts` | `applicationId com.aicodeplace.imagegen`, `versionName`, minSdk 29, target/compile SDK 35, signing with `sideload.keystore` |

## 7. Build everything

### 7.1 Backend (Python)
```bash
cd colabimagegen/backend
python3 -m venv .venv && .venv/bin/pip install -r requirements.txt
.venv/bin/python -m unittest discover -s . -p 'test_*.py'     # all tests, a few seconds
# run it locally (no GPU needed to try the API; starting a GPU needs the Colab CLI logged in)
IMGGEN_API_KEY=dev-key-1234567890 IMGGEN_DATA=/tmp/imggen-data .venv/bin/uvicorn app:app --host 127.0.0.1 --port 8090
```
Nothing is compiled: deploying is copying the `.py` files and restarting the service.

### 7.2 GPU server (remote/)
Nothing to build. Change `remote/server.py`, **raise `SERVER_VERSION`**, deploy it to the server like a backend file
and restart the backend: a running GPU updates itself; a new GPU gets it at start. Check the syntax first:
```bash
python3 -c "import ast; ast.parse(open('remote/server.py').read())"
```

### 7.3 Help texts
Edit `help/help.json`, then:
```bash
python3 help/gen_help.py        # writes web/src/help.ts and android/core/.../Help.kt
```

### 7.4 Web app
```bash
cd colabimagegen/web
npm ci
npm run dev                     # http://localhost:5173/app/, API calls go to $IMGGEN_URL (default http://127.0.0.1:8090)
npx tsc --noEmit -p .           # type check
npm run build                   # → dist/
```
Commit `dist/`. To deploy without git on the server: pack `dist/`, copy it to `web/dist/` on the server; no restart is
needed for the web app alone. The version shown in Settings comes from `package.json`.

### 7.5 Android app
**With GitHub Actions (the normal way):** push to `main` with a change under `colabimagegen/android/`. The workflow
`.github/workflows/imagegen-apk.yml` runs the unit tests, builds the release APK and replaces the release
`imagegen-latest`. The link never changes:
`https://github.com/AICodePlace/electonics/releases/download/imagegen-latest/ImageGen.apk`

**On your computer:** install JDK 17 and the Android SDK (Android Studio installs both), then:
```bash
cd colabimagegen/android
./gradlew :core:test                    # unit tests
./gradlew :app:assembleDebug            # app/build/outputs/apk/debug/
./gradlew :app:assembleRelease          # app/build/outputs/apk/release/app-release.apk
adb install -r app/build/outputs/apk/release/app-release.apk     # phone with USB debugging on
```
Builds are signed with `app/sideload.keystore`, so a new APK installs over the old one and keeps the app's data.
`versionCode` is the GitHub Actions run number (1 on your computer), so a local build won't install over a CI
build: uninstall first, or set `GITHUB_RUN_NUMBER` to a higher number when building. `versionName` is in
`app/build.gradle.kts`.

### 7.6 Version numbers
| part | where |
|---|---|
| Android | `android/app/build.gradle.kts` → `versionName`; `versionCode` = the CI run number |
| Web | `web/package.json` → `version` |
| GPU server | `remote/server.py` → `SERVER_VERSION` (raise on every change) |

## 8. Update, back up, roll back

**Update with git on the server:**
```bash
cd ~/electonics && git pull --ff-only
# security check from 3.2, then:
cd colabimagegen/backend && .venv/bin/pip install -q -r requirements.txt
sudo systemctl restart colabimggen
```
**Before a restart**, check that nothing is running (a restart marks a running workflow as an error):
```bash
H="Authorization: Bearer $IMGGEN_KEY"
curl -s "$IMGGEN_URL/api/workflow" -H "$H" | grep -oE '"status":"(running|queued)"'
curl -s "$IMGGEN_URL/api/jobs"     -H "$H" | grep -oE '"status":"(queued|running)"'
```
A running GPU session is not lost: the backend finds it again.

**Back up**: copy the data folder and the settings file (the API key is in it):
```bash
sudo systemctl stop colabimggen
tar czf imggen-backup-$(date +%F).tgz -C ~/.local/share colabimggen && sudo cp /etc/colabimggen.env ~/colabimggen.env.bak
sudo systemctl start colabimggen
```
Keep the backup private: `secrets.json` holds your tokens.

**Move to a new VM**: install there (section 3), stop the service, unpack the backup into `~/.local/share/`, copy
`/etc/colabimggen.env`, start the service, point the DNS to the new IP.

**Roll back the code**: `git checkout <older commit> -- colabimagegen/backend` (or copy the older files) and restart.
An older APK can't be fetched from the `imagegen-latest` link; rebuild it from an older commit.

More: [DEPLOY_AND_UPDATE.md](DEPLOY_AND_UPDATE.md).

## 9. Troubleshooting
| symptom | look at / fix |
|---|---|
| `https://<domain>/api/health` fails | `journalctl -u caddy -n 50`: DNS not pointing to the VM, or ports 80/443 closed. `journalctl -u colabimggen -n 50` for the backend. |
| The app says the key is wrong | Settings: the key must match `IMGGEN_API_KEY` in `/etc/colabimggen.env`. |
| GPU won't start: "HTTP 503" | Google has no free GPU of that type now. Try later or another type. Out of units shows another message: `colab usage`. |
| GPU won't start: login error | Log the Colab CLI in again as the service's user (section 4.2). |
| A call hangs | GPU tab → Cancel stuck call. The next call usually works. |
| GPU errors | Events, or `./imggenctl.py log` for the VM's install and server log. |
| Restarted and a workflow shows an error | It was running at the restart: press Rerun. |
| Disk full on the server | the gallery is in `~/.local/share/colabimggen/images/`; delete pictures in the app, or grow the disk. |

## 10. Security checklist
- The API key is the only lock: keep it private, and make a new one if it leaks: put a new random value after
  `IMGGEN_API_KEY=` in `/etc/colabimggen.env` (e.g. from `python3 -c "import secrets; print(secrets.token_urlsafe(24))"`),
  run `sudo systemctl restart colabimggen`, and type the new key into the apps.
- Only Caddy is open to the internet; the backend listens on 127.0.0.1.
- Tokens live only in `secrets.json` (mode 600); the API only says whether each is set.
- Never commit keys, tokens or `/etc/colabimggen.env`.
- Run the repository security check (section 3.2) after every `git pull`.
- The Server Admin API, if installed, is as strong as SSH: keep it off when not needed.
