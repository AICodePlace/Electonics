---
trigger: model_decision
description: How to run and manage the owner's ImageGen server (colabimagegen/) - GPU, models, LoRAs, workflows, long test runs, deploys, restarts, merging and the Android APK. Use for any task about the server, the GPU, the gallery, the apps or colabimagegen/.
---

# ImageGen server: what an agent may do and how

The hard rules in `AGENTS.md` come first (no rules files, don't look at the owner's work, secrets from the
environment, no GPU without an ask). This file is the how-to.

## The parts

- **Backend**: FastAPI, `colabimagegen/backend/app.py` (+ `promptai.py`, `agent.py`, `catalog.py`, `civitai.py`,
  `search.py`, `story.py`). On the server: systemd service `colabimggen`, code in `/home/sapi/electonics/colabimagegen`
  (files copied in, no `.git`, owned by `sapi:sapi`), data in `/home/sapi/.local/share/colabimggen`
  (`images/` is the gallery). Port 8090 behind Caddy.
- **GPU VM**: a Google Colab runtime running `colabimagegen/remote/server.py`. Its `SERVER_VERSION`, when raised,
  makes the backend upload the new file and restart the VM's server process once nothing is running.
  Don't run commands on the VM yourself.
- **Web app**: `colabimagegen/web/` (React + Vite), built into `web/dist/` (committed), served at `/app/`.
- **Android app**: `colabimagegen/android/`, built by GitHub Actions (`.github/workflows/imagegen-apk.yml`) on a
  push to `main` that touches `colabimagegen/android/**`. Release asset:
  `https://github.com/AICodePlace/Electonics/releases/download/imagegen-latest/ImageGen.apk`.

## Environment (set by the owner; ask them to export what is missing)

```bash
export IMGGEN_URL=https://img.example.com      IMGGEN_KEY=...     # ImageGen API (Bearer key)
export SRVADMIN_URL=https://img.example.com/srvadmin SRVADMIN_KEY=...  # Server Admin API
```

Pass them inline or from the shell only. Never echo them, write them to a file or put them in a command you save.

## Tools (Python 3 standard library, run from the repository root)

```bash
python3 colabimagegen/backend/imggenctl.py state | catalog | tokens | log
python3 colabimagegen/backend/imggenctl.py start T4|L4|A100|A100-80   # only when the owner asks
python3 colabimagegen/backend/imggenctl.py stop | autostop <minutes>
python3 colabimagegen/backend/imggenctl.py civitai <link> [--category sex|bdsm|...] [--dry-run]
python3 colabimagegen/backend/imggenctl.py rm lora|model <name> | set-lora <name> ... | set-model <name> ...
python3 serveradmin/srvctl.py exec "<command>"         # on the server, sudo works
python3 serveradmin/srvctl.py run "<long command>"     # background job; follow <id>, send <id> "text", kill <id>
python3 serveradmin/srvctl.py put <local> <remote> | get <remote> [local] | ls <dir>
```

`catalog` prints model and LoRA names: don't show its output to the owner, read it with a script and print counts.

## API cheat sheet (all with `Authorization: Bearer $IMGGEN_KEY`)

| What | Call |
|---|---|
| GPU state | `GET /api/state` → `state` (off, starting, ready, stopping, error), `gpu`, `link{ok, seconds_since_answer, updating}`, `llms[{role, state}]` |
| Start / stop GPU | `POST /api/session {"gpu":"T4"}` / `DELETE /api/session` |
| Colab sessions | `GET /api/colab/sessions` → `sessions[{hardware, ours, joinable}]`, `usage{balance, rate_per_hour}` |
| Rejoin a lost session | `POST /api/colab/sessions/imggen/join` |
| Catalog | `GET /api/catalog` (`models`, `loras` with arch, family, category, trigger_words), `GET /api/catalog/stats` |
| Delete a LoRA/model | `DELETE /api/catalog/loras/<name>` or `/models/<name>` (only when the owner asks) |
| One picture | `POST /api/generate {prompt, negative_prompt, model, loras:[{name,weight}], width, height}` → `job`; `GET /api/jobs/<id>` |
| Prompt AI | `POST /api/promptai {idea, target:"image"|"video", mode}` → `job`; `GET /api/chat/<job>` → `result{prompt, negative_prompt, shape, model, loras}` |
| Workflow (runs on the server with the app closed) | `POST /api/workflow {images:[sets], stories:[...], auto_gpu, gpu}`; `GET /api/workflow`; `POST /api/workflow/<id>/cancel` |
| Add sets to the Workflow tab | `POST /api/workflow/draft/sets {sets}` |
| Albums | `GET /api/albums`, `POST /api/albums {name}`, `POST /api/albums/<id>/items {add:[files]}` |
| Delete a gallery picture | `DELETE /api/images/<file>` (only when the owner asks) |
| Events and log | `GET /api/events`, `GET /api/log` (they can contain prompts: print counts or flags only) |

A picture set is `{kind:"image"|"video", album, model, loras:[{name, weight}], count, shape, prompt}`; Prompt AI
writes a different prompt for each picture. Never call `GET /api/rules` or `GET /api/agent/rules`.

## Is anything running? (check before any restart or deploy)

- `GET /api/workflow` → a run `running`, `queued` or `scheduled`
- `GET /api/agent` → a chat `thinking`
- `GET /api/jobs` → a job not `done`, `error` or `cancelled`
- `GET /api/batch` → `running`; `GET /api/story` → `waiting`, `starting`, `writing`

If something runs, tell the owner and wait, unless they say go ahead.

## Known problems and what to do

- **Start fails with "No answer from the VM"** but `GET /api/colab/sessions` shows a session with `ours: true`:
  the Colab runtime is up (and billing). Join it (`POST /api/colab/sessions/imggen/join`) and wait for `ready`.
- **After a backend restart or a server reboot** `state` may be `off` while a session is still listed: join it.
  Jobs that were running are lost (their job id answers 404). The gallery can then hold a 0-byte picture: tell the
  owner and delete it with `DELETE /api/images/<file>` only if they say yes.
  Check for a reboot with `srvctl.py exec "uptime -s"`.
- **"The GPU has not answered for 90 s (Colab is slow)"**: jobs wait and carry on. If it lasts, the owner restarts
  the Colab runtime and adopts it; then join.
- **Auto-stop**: the backend stops the GPU after 30 minutes with no pictures (`autostop` changes it). A long test
  run that ends leaves the GPU to stop by itself.
- **T4**: only the smallest prompt model fits beside a picture model, Prompt AI is slower (allow up to 15 minutes a
  prompt), and the agent's runs wait paused until Start.
- **A LoRA that doesn't fit its model** fails with "size mismatch": tell the owner (as a flag, not the name) and
  delete it only if they say so.

## Long runs (test every LoRA, many pictures)

Prefer a **workflow** (`POST /api/workflow`): it runs on the server and needs nothing running on your side.
For a sample of every LoRA use `colabimagegen/tools/lora_photo_test.py` (see `/imagegen-lora-test`). It resumes from
its state file, so if your terminal or the server stops it, run the same command again. Report done and failed counts.

## Deploy

- Backend file: `/imagegen-deploy-backend`. Never one of the rules files.
- Web app: `/imagegen-deploy-web`.
- GPU server code (`remote/server.py`): raise `SERVER_VERSION`, deploy `remote/server.py` like a backend file
  (path `/home/sapi/electonics/colabimagegen/remote/server.py`), restart the backend; it updates the VM when idle.
- Help text: edit `colabimagegen/help/help.json`, run `python3 colabimagegen/help/gen_help.py`, rebuild the web app.

## Tests

```bash
cd colabimagegen && python3 -m unittest discover -s backend -p 'test_*.py'      # needs the backend's requirements
cd colabimagegen/web && npx tsc --noEmit -p . && npm run build
```

Android is checked by the CI build. If it fails, read the errors with
`gh api repos/AICodePlace/Electonics/actions/jobs/<job id>/logs | grep "e: "`.

## Merge and APK

When a deploy is done and the owner wants it merged, follow `/imagegen-merge-apk` and give them the APK link.
