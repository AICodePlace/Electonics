# Notes for AI agents

Other agents (Antigravity, Gemini, Codex): see `AGENTS.md`, `.agents/rules/` and `.agents/workflows/`.

## Board Database (`docs/`)
When the user sends a photo of an electronic board or asks to add/update a board,
follow `docs/AI_INSTRUCTIONS.md`: edit `docs/data/boards.csv`, save the photo to
`docs/data/photos/<id>.jpg`, run `python3 docs/tools/validate.py`, then commit.

## ImageGen server (`colabimagegen/`)
To install, deploy or update the ImageGen backend on the user's Ubuntu server, follow
`colabimagegen/DEPLOY_SERVER.md` step by step. Manage models, LoRAs and tokens through the API with
`colabimagegen/backend/imggenctl.py`. Never commit the API key or tokens.
For day-to-day management, deploys and prompt lists, use the `imagegen` skill (`.claude/skills/imagegen/SKILL.md`).
Never edit or deploy `colabimagegen/backend/builtin_rules.py`: the user maintains it on the server.
`colabimagegen/backend/builtin_agent_rules.py` (the Agent tab's rules) may have the user's own changes on the server:
deploy it only when the user asks, and never weaken its real-person rule.

## Server Admin API (`serveradmin/`)
Install it with `serveradmin/install.sh` only when the user asks (step 3b of `colabimagegen/DEPLOY_SERVER.md`).
Once it is installed and the user gives you `SRVADMIN_URL` and `SRVADMIN_KEY`, manage the server with
`serveradmin/srvctl.py` (exec, run/follow/send for long or prompting jobs, get/put files). Pass the key
through the environment only: never commit it or write it into a file in the repository.

## Palmon bot (`palmonbot/`)
Start with `palmonbot/guide/7-how-it-works.md`. After a change, run `python3 -m unittest` in `palmonbot/` and update the
matching file in `palmonbot/guide/`. Never commit `palmonbot/profiles/` (it holds the user's API keys) or `palmonbot/my/`.
Never weaken its spending checks or its limits, and add nothing that hides it from the game's bot detection.

## DarkCoin (`darkcoin/`)
Read `darkcoin/AGENTS.md` first (money rules). To integrate it into another site, follow `darkcoin/docs/INTEGRATION.md`.
To deploy DarkCoin, DarkForum or the shops on a server, follow `darkcoin/docs/DEPLOY_EVERYTHING.md` step by step.
Never commit Stripe keys, `dc_sk_` keys or webhook secrets. Run the tests listed in `darkcoin/AGENTS.md` after a change.
