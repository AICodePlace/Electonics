# ImageGen web app (`colabimagegen/web/`)

The Android app's screens in a browser: GPU, Create, Video, Prompt AI, Multi (God mode), Story, Chat, Gallery,
Events, Find models & LoRAs, Models & LoRAs, and Rules & keywords. It calls the same API with the same key.

The backend serves it at **`https://<your server>/app/`** from `dist/` (`/` redirects there).
Open it, check the server address (already right when the page comes from the server), paste the API key, and connect.

- The key stays in the browser: in local storage if *Remember the key* is on, otherwise only until the tab closes.
  *Server settings → Forget the key on this browser* removes it. Don't keep it on a shared computer.
- Pictures are fetched with the key, like every other call; the page itself needs no key.

## Build

```bash
npm ci
npm run build    # tsc --noEmit, then vite build → dist/
npm run dev      # http://localhost:5173/app/, /api goes to $IMGGEN_URL (default http://127.0.0.1:8090)
```

`dist/` is committed, so the server needs no Node: `git pull` updates the page. See
[`../docs/DEPLOY_AND_UPDATE.md`](../docs/DEPLOY_AND_UPDATE.md), section 4.

## Code

| file | what |
|---|---|
| `src/api.ts` | the API client and types (a port of the Android `core/Api.kt`) |
| `src/store.ts` | the app state and actions (a port of `AppViewModel.kt`) |
| `src/characters.ts` | the chat characters, kept in the browser |
| `src/ui/` | one file per screen; `common.tsx` has the shared parts |
| `src/styles.css` | the theme; each mode sets its own colours |
