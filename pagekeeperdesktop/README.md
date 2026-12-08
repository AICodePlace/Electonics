# PageKeeper for the desktop (Ubuntu / Linux)

The same **PageKeeper** you have on your phone, for the desktop: save a web page
and read it later, offline, in a clean reader view. It reuses the phone app's
exact UI and the **same on-disk format**, so a library exported from the phone
imports here directly.

![PageKeeper desktop](../pagekeeper/docs/library.png)

## What it does

- **Save any link** for offline reading (click **+** and paste a URL). The same
  pipeline as the phone runs locally: fetch → extract the article → download its
  images → finish, with the same progress steps.
- **Read offline** in a distraction-free reader, with the original page archived
  too (**Reader / Original** toggle), auto-scroll, adjustable text size,
  bookmarks, tags, ratings, groups and full-text search — the whole phone UI.
- **Sync & backup** (phased):
  - **Now:** export your library to a `.zip` and import one from your phone (or
    another computer). Click **⇅ Sync** (bottom-left).
  - **Next:** an optional self-hosted sync service (see *Roadmap*).

Your library lives at `~/.local/share/pagekeeper/pages/<id>/` — one folder per
page (`meta.json`, `content.html`, images, `search.txt`, `original.html`),
**identical to the phone**, so import/export is just a zip of that tree.

## Requirements

- Ubuntu / Linux with Python 3.9+
- A Chromium-family browser for the app window (Chromium, Google Chrome, Brave,
  Edge or Vivaldi — most desktops already have one). Without it, PageKeeper opens
  in your default browser instead.

```bash
sudo apt update
sudo apt install -y python3 python3-venv python3-pip
# one of these, if you don't already have a Chromium-based browser:
sudo apt install -y chromium-browser    # or: chromium
```

## Run

```bash
./run.sh
```

The launcher creates a local virtualenv and installs the Python dependencies on
first run, then opens PageKeeper in its own app window.

### Add it to your applications menu (optional)

Edit `pagekeeper-desktop.desktop` and replace `/PATH/TO/pagekeeperdesktop` with
where you unzipped this, then:

```bash
cp pagekeeper-desktop.desktop ~/.local/share/applications/
```

## Moving your phone library across

1. On the phone, export your library (PageKeeper → backup) to a `.zip`.
   *(The phone-side Export button ships in the next PageKeeper app update — see
   Roadmap. The desktop can already import any PageKeeper `pages/` zip.)*
2. Copy the `.zip` to this computer.
3. In the desktop app, click **⇅ Sync** → **Choose backup file…** and pick it.

Export works the same way in reverse: **⇅ Sync → Download backup (.zip)**.

## How it's built

- The UI is the phone app's HTML/CSS/JS, vendored under `web/` (kept in step with
  `pagekeeper/app/src/main/assets/web/`). `web/native.js` is the one desktop-only
  addition: it implements the phone's `Native` bridge against a local JSON API.
- A tiny local HTTP server (127.0.0.1, a random port) serves the UI, the saved
  pages, and that API. Nothing is exposed off the machine.
- The app window is a Chromium browser in `--app` mode (chromeless), so there's
  no heavy embedded-browser dependency. `pywebview` is used if present; otherwise
  it falls back to your default browser.

## Roadmap

- **Phase 1 (done):** desktop app + export/import `.zip`.
- **Phase 1b:** an Export/Import button in the Android app, so a phone backup is a
  one-tap `.zip`.
- **Phase 2:** an optional self-hosted **sync service** — deploy a small server
  and have the phone and desktop sync automatically through it.
