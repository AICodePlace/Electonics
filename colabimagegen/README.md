# Colab ImageGen (`colabimagegen/`)

This runs photorealistic Stable Diffusion models with LoRAs on a Google Colab GPU (L4 by default) and controls them from your laptop.
You can type prompts in a terminal menu, or use a web UI that has a password.
The session stays up, with the model kept loaded, until you stop it.

The models' own safety checkers are off (SDXL has none; SD 1.5's is turned off). The server and app add
their own content checks (no minors, no non-consent, no sex mixed with gore, no relatives in stories): see
[`docs/CHECKS.md`](docs/CHECKS.md). The laptop menu below has no such checks.
You are responsible for what you generate and for following the law and Colab's terms.

**From your phone:** install the backend on your Ubuntu server and use the ImageGen Android app.
See [`backend/README.md`](backend/README.md).

**From a browser:** the same server serves a web version of the app, with the same screens, at
`https://<your server>/app/`. See [`web/README.md`](web/README.md).

**Documentation:**

| doc | for |
|---|---|
| [`docs/TECHNICAL.md`](docs/TECHNICAL.md) | what it is, what you need, deploy on your own VM, the Colab CLI, how the parts talk, the code, building everything |
| [`docs/APP_HELP.md`](docs/APP_HELP.md) | the user help for the Android app and the web app, screen by screen |
| [`docs/GUIDE.md`](docs/GUIDE.md) | the complete guide: how it fits together, every tab, models and LoRAs, Prompt AI, Multi, stories, chat, configuration, examples |
| [`docs/DEPLOY_AND_UPDATE.md`](docs/DEPLOY_AND_UPDATE.md) | install, update the server and the GPU code, publish the app, roll back, sell or share the setup |
| [`docs/CHECKS.md`](docs/CHECKS.md) | the content checks: how they work, where they are, how to add more |
| [`DEPLOY_SERVER.md`](DEPLOY_SERVER.md) | first install, step by step, for an AI agent |
| [`backend/README.md`](backend/README.md) | server settings and the API |

## What you need
- Linux or macOS. The Colab CLI does not run on Windows; use WSL there.
- The Colab CLI, logged in: `uv tool install google-colab-cli` or `pip install google-colab-cli`.
- A Colab plan that gives you an L4. Pay-as-you-go or Pro is enough. On the free tier, use `T4`.

## Quick start
```bash
cd colabimagegen
python3 imggen.py          # interactive menu: pick 1 first
```
Option **1** does all of this:
1. It creates a session called `imggen` (`colab new -s imggen --gpu L4`).
2. It installs diffusers, gradio and the other packages. This takes about 3–5 minutes on the first run.
3. It downloads and loads the default model.
4. It prints the **web UI link, user name and password**. The link goes through a Cloudflare tunnel.

After that:
- Option **2** asks for a prompt, generates it, then downloads the image to `colabimagegen/outputs/` and opens it.
  An empty prompt repeats the last one with a new seed.
- Option **9** stops the session and releases the GPU. **Option 0 only quits the menu: the GPU keeps running and keeps using compute units.**

### Without the menu
```bash
python3 imggen.py up --gpu L4 --open                 # start everything and open the web UI
python3 imggen.py gen "photo of an old fisherman, 85mm, golden hour" -n 2
python3 imggen.py gen "..." --model realvis-xl-v5 --lora detail-tweaker-xl:0.8 --size 1216x832 --seed 42
python3 imggen.py ui                                 # show the link and password again
python3 imggen.py stop
```

## Models and LoRAs
These are set in `config.json`:

| name | type | notes |
|---|---|---|
| `juggernaut-xl` (default) | SDXL | Juggernaut XL v9, photoreal |
| `realvis-xl-v5` | SDXL | RealVisXL V5.0, photoreal |
| `sdxl-base` | SDXL | the original base model |
| `realistic-vision-v6` | SD 1.5 | Realistic Vision 6, smaller and faster |
| LoRA `detail-tweaker-xl` | SDXL | adds detail; use weights from -1 to 2 |
| `wan22-5b` | video (`wan5b`) | Wan 2.2 TI2V-5B: text-to-video and image-to-video, made from the server/app (not the web UI) |

**Video.** Models of type `wan5b` make short clips (MP4, 24 fps) instead of images; their LoRAs (Civitai base model
"Wan Video 2.2 TI2V-5B") have the same type. On an L4 the model runs with its parts taking turns on the GPU, so the
first video of a session loads for a few minutes. In the app use the Video tab, or "Animate" on a gallery image.

To add more, use one of these:
- **`config.json`**. A `source` can be a Hugging Face repo in diffusers format (`owner/repo`), a direct `.safetensors` link,
  or `hf:owner/repo/file.safetensors`. After editing, run menu option 8 (restart server).
- **Menu option 4**. It adds a model or a LoRA from a URL, or uploads a LoRA file from your laptop.
- **The web UI's "Models & LoRAs" tab**. It does the same, and it also takes a dropped `.safetensors` file.

Additions made from the menu or the web UI are kept on the VM until the session is stopped.
To keep them for good, add them to `config.json`.

**Civitai** download links (`https://civitai.com/api/download/models/<id>`) need an API key, and so do gated Hugging Face models.
Set them on the laptop before option 1. They are sent only to the VM:
```bash
export CIVITAI_TOKEN=...   # civitai.com → Account settings → API keys
export HF_TOKEN=...        # only for gated Hugging Face models
```

Optional settings:
- `IMGGEN_UI_PASSWORD` and `IMGGEN_UI_USER` set the web UI login. By default the user is `admin` and the password is random.
- `IMGGEN_SESSION` sets the session name.
- `IMGGEN_OUT` sets the local image folder.

## Chat and Prompt AI (server + app)
The GPU server can also run chat models with [Ollama](https://ollama.com), listed under `llms` in `config.json`:
- **Chat tab** (role `chat`): uncensored roleplay with characters you write. Cydonia 24B (14 GB) is the default;
  Rocinante-X 12B is lighter. On an L4 these models need the whole GPU: starting one unloads the image model,
  and pictures wait until it is stopped. On an A100 they stay loaded beside the agent model and the pictures
  (`gpu_memory` in `config.json`).
- **Prompt AI tab** (role `prompt`): a small model (Qwen3.5 9B or 4B, uncensored) turns an idea into a prompt and
  picks the model and LoRAs from the catalog, putting the LoRAs' keywords in the prompt. The app fills the Create or
  Video tab with it. It runs beside image and video work and loads by itself on first use.

The first start in a GPU session installs Ollama (about 1.7 GB) and downloads the model from Hugging Face.

## How it works
- `imggen.py` (laptop) uses only `colab exec` / `download` / `upload` / `new` / `stop`.
  It writes `remote/` to `/content/imggen` on the VM and starts `bootstrap.sh` in the background.
- `remote/server.py` (VM) keeps one pipeline in GPU memory and serves two things:
  - the Gradio UI on port 7860, made public through a `trycloudflare.com` tunnel, with a login;
  - a JSON API on `127.0.0.1:7861`, reachable only inside the VM. The laptop calls it through `colab exec`.
- Images are saved as PNGs in `/content/outputs`. The prompt, seed, model and LoRAs are stored in the PNG metadata.
  Menu option 5 downloads all of them.

If Cloudflare is blocked, set `"tunnel": "gradio"` in `config.json` to use a `gradio.live` share link instead.

## Troubleshooting
- **No L4 available**: start with `python3 imggen.py up --gpu T4`. SDXL fits on a T4 but is about 2–3 times slower.
- **Something failed**: menu option 7 shows the install and server logs.
- **Black images with SDXL**: this is handled by the fp16 VAE fix (`sdxl_fp16_vae_fix`). Keep that setting `true`.
- **Prompts longer than about 75 tokens** are cut off by the CLIP text encoder. Put the important words first.

The content rules (word lists, modes, where each check runs, Hentai mode's guard, the agent's rules) are described in
[docs/RULES.md](docs/RULES.md).
