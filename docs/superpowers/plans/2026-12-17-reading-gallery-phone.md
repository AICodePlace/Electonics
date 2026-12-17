# Reading, covers, favourites, notifications, app lock — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans. Steps use `- [ ]`.

**Goal:** Ship the approved spec on server, web and Android.
**Architecture:** Pure logic in `backend/story.py` / new `backend/favs.py` (unit-tested); thin routes in `app.py`; clients add UI.
**Tech Stack:** FastAPI, React/zustand/Vite, Kotlin/Compose, androidx.biometric.
**Spec:** `docs/superpowers/specs/2026-12-17-reading-gallery-phone-design.md`

## Global Constraints
- Never touch `backend/builtin_rules.py`; never open generated images or read story text; tests use synthetic data.
- Notifications show only a title or a count.

## Review Focus
- Restore with no `prev_text` → 400, nothing changes (Task 1).
- Favourite for an unknown name → 404 (Task 2, live check).
- Search `q` with regex characters (`a.b(`) → literal match, no error (Task 1 favs test).
- Deleting a favourite image removes it from `favorites.json` (Task 2).
- App lock with no fingerprint/PIN set on the phone → app opens without lock, Settings explains (Task 5).

### Task 1: Story + gallery logic (TDD)
Files: `backend/story.py`, `backend/favs.py` (new), tests `backend/test_story.py`, `backend/test_favs.py`.
Produces: `story.patch(s, {"restore": True})` swaps text/prev_text (ValueError if no prev_text; bookmark clamped);
`story.prune(stories, limit=None)` keeps all when limit is None; `story.cover_idea(s) -> str`;
`favs.Favs(path)` with `.get() -> set`, `.set(name, on)`, `.discard(name)`; `favs.matches(meta: dict, q: str) -> bool`.
- [ ] tests fail → implement → `python3 -m unittest backend/test_story.py backend/test_favs.py` passes; commit.

### Task 2: Routes
`app.py`: `_save_stories` no limit; `POST /api/story/{id}/cover` (one-idea batch via `_new_batch`, watcher sets
`cover`, `cover_status`); `GET /api/images?kind=all|image|video|fav&q=`, items gain `fav`; `POST /api/images/{name}/favorite {on}`;
delete removes favourite. `py_compile`; commit.

### Task 3: Web
Reader (Files → Stories): Aa panel, progress bar, Play/pause + speed, Restore, Make cover + cover thumb in list;
Gallery: ♥ filter chip, search box, ♥ in Viewer and on thumbs. `npm run build`; mock-browser check; commit.

### Task 4: Android reading + gallery
Same features in `LibraryScreen.kt`, `GalleryScreen.kt`, `Viewer.kt`, `Api.kt` (+ ApiTest for `fav`, `cover`). Compile + core tests; commit.

### Task 5: Android notifications + app lock
`WatchService` (foreground, dataSync) + POST_NOTIFICATIONS request; `AppLock` with BiometricPrompt, 60 s timeout,
FLAG_SECURE, Settings switch; `MainActivity` → `FragmentActivity`. Compile; commit.

### Task 6: Ship
Docs, merge to main, push (APK), deploy backend + web with the usual checks.
