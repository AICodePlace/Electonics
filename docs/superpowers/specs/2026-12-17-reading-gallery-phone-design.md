# Reading comfort, auto-scroll, restore, covers, no story limit, favourites, prompt search, phone notifications, app lock

Approved by the user 2026-12-17 (all defaults accepted).

- **Reading (web + Android):** Aa panel: text size (5 steps), page Dark / Sepia / Light, line spacing; per device.
  Progress bar "% read". **Play** auto-scroll, 5 speeds, remembered; tap text pauses; starts at bookmark; screen
  stays on (Android); at the end stops and bookmarks the last paragraph.
- **Restore:** `restore: true` swaps `text` and `prev_text` (pressing again undoes it). One previous version.
- **Cover:** `POST /api/story/{id}/cover` runs a one-idea Multi batch (Prompt AI + all checks, mode sex, 1 image,
  no label) from title/characters/plot; when done `cover` = the image name. Needs the GPU; Multi rules apply.
- **No story limit:** every story stays until deleted; Keep = shown in Files → Stories.
- **Favourites:** server-side `favorites.json`; `POST /api/images/{name}/favorite {on}`; listing gains `fav`;
  filter `kind=fav`. **Search:** `q=` matches the stored prompt, case-insensitive; combines with kind.
- **Android notifications:** work started from the phone (story, Continue, Multi, video, cover) is watched by a
  foreground service polling the API; a "done" notification names the title or a count only; tap opens the app.
- **Android app lock:** biometric or device PIN on open and after 1 minute in the background; FLAG_SECURE
  (hides recents preview, blocks screenshots); on by default, switch in Settings.
- **Never:** open generated images, read story text, or touch `builtin_rules.py`.

Approaches: covers via the existing Multi pipeline (chosen: reuses Prompt AI + checks) vs a new generation path
(rejected: duplicates checks). Notifications via foreground polling service (chosen: no Google setup) vs FCM push
(rejected for now: needs Firebase, bigger). Lock via androidx.biometric (chosen; standard).
