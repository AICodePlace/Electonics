# Story Library + gallery multi-delete Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A Library tab (web + Android) for kept stories with edit, export, bookmark and Continue; bulk delete in the gallery grid.
**Architecture:** Pure story-record logic (patch, prune) in `backend/story.py`, tested with stdlib unittest; thin FastAPI routes in `backend/app.py`; each client gets API calls, state and a Library screen mirroring the Gallery tab.
**Tech Stack:** FastAPI (Python 3), React + zustand + Vite (web), Kotlin + Compose (Android).
**Spec:** `docs/superpowers/specs/2026-12-17-story-library-design.md`

## Global Constraints
- Never read, edit, upload or deploy `colabimagegen/backend/builtin_rules.py`.
- Never open generated images or read stored story text; tests use synthetic data only.
- Kept stories are never auto-deleted; only unkept stories count toward the 30 kept on disk.
- Editing never calls the AI; content checks are unchanged.

## Review Focus
- PATCH while a story is writing → 409, nothing changed (test in Task 1).
- Bookmark beyond the last paragraph after a text edit → clamped to the last paragraph (Task 1).
- Empty title on save → falls back to the previous title (Task 1).
- Bulk delete with an unknown or path-like name → that name reported as failed, others still deleted (Task 2).
- Deleting a kept story from the Library while the Story tab shows it → both lists refresh (Tasks 3–4).

---

### Task 1: Story record logic
**Files:** Modify `backend/story.py`; Test `backend/test_story.py`
**Interfaces — Produces:** `story.patch(s: dict, body: dict) -> dict` (mutates and returns `s`; raises `ValueError` with a user message); `story.prune(stories: list[dict], limit=30) -> list[dict]` (records to keep: all kept + newest `limit` unkept); `story.paragraphs(text) -> list[str]` (split on blank lines).
- [ ] Test: `patch` sets `title` (stripped, ≤120 chars, empty → unchanged), `text` (old text → `prev_text`, `edited` = time), `kept` bool, `bookmark` int clamped to `0..len(paragraphs)-1` or `None`; after a text edit an out-of-range bookmark is clamped; running status → `ValueError`.
- [ ] Test: `prune` keeps 3 kept + 30 newest unkept of 40 unkept.
- [ ] Run `python3 -m unittest backend/test_story.py` → FAIL, implement, → PASS. Commit.

### Task 2: API routes
**Files:** Modify `backend/app.py`
**Interfaces — Consumes:** Task 1. **Produces:** `PATCH /api/story/{id}` body `{title?, text?, kept?, bookmark?}` → story view (409 while writing, 400 on ValueError); `_save_stories` uses `story.prune`; `POST /api/images/delete` `{names: [str]}` → `{deleted: [str], failed: [str]}` reusing the single-delete logic per name.
- [ ] `python3 -m py_compile backend/app.py`; commit.

### Task 3: Web Library tab + gallery select
**Files:** Modify `web/src/api.ts` (Story gains `kept: boolean`, `bookmark: number|null`, `edited: number|null`; `patchStory(id, body)`, `deleteImages(names)`), `web/src/store.ts` (tab `LIBRARY`, `openLibrary`, `patchStory`, `deleteImages`, `exportStory(st, "txt"|"md")`), `web/src/ui/App.tsx` (nav entry after Gallery, `Library` icon), Create `web/src/ui/LibraryScreen.tsx` (list + search, reader with paragraphs, Bookmark here/Resume bar, Edit mode, Export .txt/.md, Continue, Delete), Modify `web/src/ui/StoryScreen.tsx` (Keep / In Library toggle in reader), `web/src/ui/GalleryScreen.tsx` (Select mode, tick cells, "Delete N" with confirm).
- [ ] `npm run build` (tsc + vite) passes; commit with rebuilt `dist/`.

### Task 4: Android Library tab + gallery select
**Files:** Modify `android/core/.../Api.kt` (Story fields, `patchStory`, `deleteImages`), Test `android/core/src/test/.../ApiTest.kt` (Story.parse reads `kept`, `bookmark`, `edited`; defaults false/null/null), Modify `AppViewModel.kt` (Tab.LIBRARY, same actions as web), `ui/App.kt` (nav), Create `ui/LibraryScreen.kt`, Modify `ui/StoryScreen.kt` (Keep toggle), `ui/GalleryScreen.kt` (Select mode + bulk delete). Bookmark = first visible paragraph of a LazyColumn.
- [ ] `./gradlew :core:test :app:compileDebugKotlin` passes; commit.

### Task 5: Ship
- [ ] Docs: GUIDE.md Library + gallery select. Merge to main, push (APK builds), deploy backend files + web dist per the imagegen skill (nothing running, backup, checksum, restart, GPU rejoin check).
