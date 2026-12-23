# Cast, prompt templates, story presets, next chapter, illustrate, story from a picture, hide kept stories

Approved by the user 2026-12-17 ("build all of them").

- **Cast** (`characters.json`): {id, name, gender woman|man, age ≥ 21, looks, personality, style}. Checked like
  story inputs (minors, relatives, non-consent, violence). Files gets a third view: Gallery | Stories | Cast.
  Story tab: "From Cast" on Woman / Man fills in descriptions. Create/Video templates: `{character}` slot picks one.
- **Prompt templates** (`templates.json`): {id, name, kind image|video, mode sex|bdsm|hentai|pixg|gore|any, prompt with
  `{slot}`s, slots {name: [options]}, negative?, model?, loras?, size?}. Starter set per mode. "Templates" on
  Create, Video and Multi (Multi adds the filled prompt as an idea). Viewer: "Save as template".
  Prompts are checked for minors on save, and again by the normal checks when used.
- **Story presets** (`presets.json`): {id, name, text}; chips under Extra instructions; "Save as preset".
- **Next chapter**: `POST /api/story/{id}/next {length, notes}` → a new story with the same characters; the end
  of the previous part is given to the writer as context; title "… — Part N"; `series`, `part_no`; kept if the
  previous part was kept.
- **Illustrate**: `POST /api/story/{id}/illustrate {count 4-8}` → the prompt model picks scenes from the story
  (paragraph index + one sentence), then a Multi run makes one picture each; `illustrations` [{p, image}] shown
  after their paragraph in the reader.
- **Story from a picture**: viewer → Story tab with the plot pre-filled from the picture's prompt (client only).
- **Story tab hides kept stories.**
- Never open generated images or read story text; never touch `builtin_rules.py`.

Approaches: one generic JSON store for cast/templates/presets (chosen) vs three bespoke stores (rejected,
duplication). Scenes picked by the prompt model from shortened numbered paragraphs (chosen: fits small context)
vs whole text (rejected: context overflow on long stories).
