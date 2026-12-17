# Story Library + gallery multi-delete (short design)

**Intent.** Stories become something the user keeps and returns to: a Library tab (web + Android) where kept
stories can be read, renamed, edited, exported and bookmarked. Plus: delete several gallery items at once.

**Goals.** Library tab next to Gallery; Keep from the reader; title + text editing (previous version kept on
the server); export .txt and .md; one bookmark per story (paragraph index) stored on the server so phone and
web share it; open at bookmark with a "Resume" bar; Continue available in the reader; gallery grid Select mode
with bulk delete.

**Non-goals.** No AI involvement in editing; no change to content checks; no change to `builtin_rules.py`.
**Anti-goals.** Kept stories must never be auto-deleted; the assistant never opens generated images or reads
story text while building or testing (tests use synthetic data only).

**Constraints.** Stories live in `stories.json` (last 30 kept): kept stories are exempt, only unkept count
toward 30. Single image delete already exists (`DELETE /api/images/{name}`, viewer).

**Approaches.** (1) Server-side keep/edit/bookmark, shared by both apps — chosen: one source of truth, bookmark
follows the user. (2) Per-device bookmarks/edits — rejected: devices drift apart. (3) Separate library store
file — rejected: duplicates the story record for no gain.

**API.** `PATCH /api/story/{id}` {title?, text?, kept?, bookmark?} (text edit saves the old text to
`prev_text`; not while writing). Story view gains `kept`, `bookmark` (paragraph index or null), `edited`.
`POST /api/images/delete` {names: [...]} for bulk delete.

**Builder's calls.** Library sorted newest first with a title search; bookmark = index of the paragraph at the
top of the screen; Markdown export = `# title` + text; Delete in Library asks for confirmation.
