---
name: imagegen
description: Manage the user's ImageGen server (colabimagegen/) and write prompts for it. Use when the user asks about the GPU, models, LoRAs, tokens, the gallery, Multi runs, stories, deploying or updating the backend or web app, restarting the server, or wants prompt or idea lists for Create, Multi, Video or Story.
---

# ImageGen: manage the server and write prompts

ImageGen is the user's own image and video generator: a FastAPI backend on their Ubuntu server
(`colabimagegen/backend/`, systemd service `colabimggen`, port 8090 behind Caddy) that drives a Google Colab GPU.
They use it from the Android app (`colabimagegen/android/`) and the web app (`colabimagegen/web/`, served by the
backend at `https://<server>/app/`). Both apps use the same API, so the server's state is shared between them.
Chat characters and chat history stay on each device.

Read first, as needed: `colabimagegen/docs/GUIDE.md` (how it all fits, every tab),
`colabimagegen/docs/DEPLOY_AND_UPDATE.md` (deploy, update, roll back), `colabimagegen/docs/CHECKS.md` (content rules).

## Hard rules

1. **Never edit, upload, overwrite or deploy `colabimagegen/backend/builtin_rules.py`.** The user maintains
   it themselves on the server. You may read its checksum to confirm it is unchanged; do not "sync" it from the repo.
   The server's copy may differ from the repo's: that is expected.
2. **Secrets come from the environment only.** Never write them into a file in the repository, a commit, a doc or
   a memory note. The user sets these in their shell:
   `IMGGEN_URL`, `IMGGEN_KEY` (ImageGen API), `SRVADMIN_URL`, `SRVADMIN_KEY` (Server Admin API).
   If one is missing, ask the user to export it; don't ask them to paste it into a file.
   Civitai/Hugging Face tokens go to the server only, with `imggenctl.py token ...`.
3. Docs use placeholders (`img.example.com`), never the real host.
4. Don't make the content checks removable or add a switch to turn them off.

## Tools (Python 3 standard library only)

```bash
python3 colabimagegen/backend/imggenctl.py state | catalog | tokens | log
python3 colabimagegen/backend/imggenctl.py start L4 | stop | autostop 60
python3 colabimagegen/backend/imggenctl.py civitai <link> [--name N] [--category sex|bdsm|hentai|pixg|gore|any] [--dry-run]
python3 colabimagegen/backend/imggenctl.py set-lora <name> [--weight W] [--trigger "a, b"] [--category C]
python3 colabimagegen/backend/imggenctl.py gen "<prompt>" -n 2 --model M --lora name:0.8
python3 serveradmin/srvctl.py exec "<command>"      # run on the server (sudo works)
python3 serveradmin/srvctl.py put <local> <remote>  # upload; get <remote> [local] to download
```

Run either with `--help` for the full list. The repo on the server is at `/home/sapi/electonics` (no `.git`:
files are copied in), owned by `sapi:sapi`.

## Is anything running?

Before a restart, check all three through the API (`Authorization: Bearer $IMGGEN_KEY`):
- `GET /api/batch` → `batches[].status == "running"` (Multi runs)
- `GET /api/story` → `stories[].status` in `waiting`, `starting`, `writing`
- `GET /api/jobs` → any job `queued` or `running`

If something is running, tell the user and wait, unless they say to go ahead.

## Deploy a backend file (never builtin_rules.py)

1. Check nothing is running (above).
2. `srvctl.py put colabimagegen/backend/<file> /home/sapi/electonics/colabimagegen/backend/<file>`
3. Compare: `sha256sum` locally and `srvctl.py exec "sha256sum <remote path>"`; they must match.
4. `srvctl.py exec "chown sapi:sapi <remote path>; sudo systemctl restart colabimggen && sleep 8 && systemctl is-active colabimggen"`
5. After a restart, check `GET /api/state`. If it says `off` but `GET /api/colab/sessions` lists a session
   with `ours: true`, the backend lost the running GPU (it keeps billing): reconnect it with
   `POST /api/colab/sessions/<name>/join` (or GPU tab → Colab sessions → Join), then wait for `ready`.

## Deploy the web app

Build: `cd colabimagegen/web && npm ci && npm run build` (writes `dist/`, which is committed).
Upload `dist/index.html` and every file in `dist/assets/` to `/home/sapi/electonics/colabimagegen/web/dist/...`
with `srvctl.py put`, then `chown -R sapi:sapi` the folder. No restart is needed for web-only changes.
Check `https://<server>/app/` returns 200.

## Git

Commit to a branch; push to `main` only when the user asks. The Android APK is rebuilt by GitHub Actions when a
commit on `main` touches `colabimagegen/android/`. Before each commit, check the staged diff has no secret
(grep it for the values of the four variables above).

## Writing prompts and idea lists

The user often asks for lists of ideas to paste into the **Multi** tab (God mode) or prompts for Create.
- **Multi format:** one idea per paragraph, **a blank line between ideas**, up to 150. Each idea is a short
  scene description; Prompt AI on the server turns it into the final prompt and picks the model and LoRAs.
  Numbered lists are fine for reading, but give a copy-paste version with no numbers when asked.
- To show what different models can do, vary the setting, lighting, camera and style across the list, and
  name a model per idea when the user asks (list them with `imggenctl.py catalog`).
- **Content limits (always, whatever is asked):**
  - every person is an adult, with the age stated (21 or older); never words that suggest youth ("young",
    "girl", "teen", "petite schoolgirl", school uniforms or settings);
  - sexual and BDSM scenes are clearly consensual; no non-consent, coercion, sleep or intoxication;
  - no relatives together in sexual content (no "daughter", "stepdad" and the like, at any age);
  - no real or named people, no characters from existing works;
  - no animals in sexual or fetish scenes;
  - never mix sex with gore, torture or killing; gore stays non-sexual.
  The server refuses ideas that break these, so a list that respects them also wastes no GPU time.
