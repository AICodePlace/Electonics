# Cast, templates, presets, chapters, illustrate — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans. Steps use `- [ ]`.

**Goal:** Ship the spec on server, web and Android. **Spec:** `docs/superpowers/specs/2026-12-17-cast-templates-design.md`
**Architecture:** `backend/jsonstore.py` (generic list store) + pure helpers in `story.py` (unit-tested); routes in `app.py`; UI in both apps.

## Global Constraints
- Never touch `builtin_rules.py`; never open images or read story text; synthetic test data only.
- Character age ≥ 21; character/preset/template text goes through the existing checks.

## Review Focus
- Character age 18 or missing → 400 (Task 1 test).
- Template slot left empty → `{slot}` removed cleanly, no double commas (Task 1 test of `fill_template`).
- Next chapter of a story with no text → 400.
- Illustrate when the model answers with no usable scenes → `illus_status` "failed: …", no crash.
- Deleting a character used in a story → story unaffected (stories hold text, not ids).

### Task 1: Logic (TDD) — `jsonstore.py`, `story.py` (`with_previous`, `chapter_title`, `scenes_messages`, `parse_scenes`, `fill_template`, `character_text`, `validate_character`); tests `test_store.py`, `test_story.py`.
### Task 2: Routes — CRUD `/api/characters|templates|presets`, `/api/story/{id}/next`, `/api/story/{id}/illustrate`, starter seeds.
### Task 3: Web — Cast view, From Cast, presets, templates (Create/Video/Multi), viewer Save as template + Story, Next chapter, Illustrate, hide kept.
### Task 4: Android — same.
### Task 5: Ship — docs, merge, push (APK), deploy.
