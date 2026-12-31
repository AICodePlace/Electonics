# Notes for AI agents (Antigravity, Gemini, Codex and others)

This repository holds several of the owner's projects. Claude Code reads `CLAUDE.md`; this file says the same for
every other agent, with more detail on running the ImageGen server. The detailed rules for the server are in
`.agents/rules/imagegen-server.md`, and step-by-step procedures in `.agents/workflows/` (in Antigravity, type
`/` and the workflow name, for example `/imagegen-status`).

## Hard rules (always)

1. **Never read, open, grep, copy, edit, upload or deploy these files**, in the repository or on the server:
   `colabimagegen/backend/builtin_rules.py`, `colabimagegen/backend/builtin_agent_rules.py`,
   `colabimagegen/backend/builtin_hentai_rules.py`, `colabimagegen/backend/rules.py`.
   The owner maintains them on the server. Leave them out of every search
   (`grep -r ... --exclude=builtin_rules.py --exclude=builtin_agent_rules.py --exclude=builtin_hentai_rules.py --exclude=rules.py`).
   Never call `GET /api/agent/rules` or `GET /api/rules`. If a task needs one of these files, stop and tell the owner.
2. **Don't look at the owner's work.** Never print, open or describe prompts, stories, chats, pictures, videos,
   training photos, LoRA keywords, or model and LoRA names. In output show only ids, counts, statuses, hashes and
   yes/no flags. Server error texts can quote the rules: turn them into yes/no keyword flags instead of printing them.
   Don't take screenshots of screens that show names or pictures.
3. **Secrets only from the environment.** `IMGGEN_URL`, `IMGGEN_KEY`, `SRVADMIN_URL`, `SRVADMIN_KEY` are set by the
   owner in the shell. Never write them into a file in the repository, a commit, a doc or a log. Docs use
   placeholders such as `img.example.com`, never the real host.
4. **Money:** don't start a GPU unless the owner asks. Rejoining a GPU session the backend lost is fine (it keeps
   billing otherwise). Say which GPU you started.
5. **Content:** don't write sexual content yourself; prompts come from the server's Prompt AI. Every person is an
   adult. Don't weaken or remove any content check (consent, minors, real people, the adults-only guard), and don't
   help get around them.
6. **Git:** work on a branch; push to `main` only when the owner asks. Before each commit check that no rules file
   (rule 1) is staged and that the staged diff has none of the four secret values.

## Projects

- **DarkCoin** (`darkcoin/`): a wallet currency (1 DC = 1 €) with Stripe top-ups, transfers, partner payments and OAuth.
  Work on it: `darkcoin/AGENTS.md`. Add DarkCoin payments to another site: `darkcoin/docs/INTEGRATION.md`.
  Deploy it (with the forum and shops) on a server: `darkcoin/docs/DEPLOY_EVERYTHING.md`.
- **ImageGen** (`colabimagegen/`): the owner's image and video generator. FastAPI backend on their Ubuntu server
  drives a Google Colab GPU; Android app and web app. Read `.agents/rules/imagegen-server.md` before touching it.
  First install: `colabimagegen/DEPLOY_SERVER.md`. How it all works: `colabimagegen/docs/GUIDE.md`.
- **Server Admin API** (`serveradmin/`): runs commands and moves files on the server. Install it with
  `serveradmin/install.sh` only when the owner asks. Use `serveradmin/srvctl.py` with `SRVADMIN_URL`/`SRVADMIN_KEY`.
- **Board database** (`docs/`): for a photo of an electronic board, follow `docs/AI_INSTRUCTIONS.md`: edit
  `docs/data/boards.csv`, save the photo to `docs/data/photos/<id>.jpg`, run `python3 docs/tools/validate.py`, commit.
- **Palmon bot** (`palmonbot/`): start with `palmonbot/guide/7-how-it-works.md`; after a change run
  `python3 -m unittest` in `palmonbot/` and update `palmonbot/guide/`. Never commit `palmonbot/profiles/` (API keys)
  or `palmonbot/my/`. Never weaken its spending checks or limits, and add nothing that hides it from the game's bot
  detection.
