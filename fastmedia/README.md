# FastMedia

A fast, simple media browser and viewer for Ubuntu / Linux.

Browse your folders on the left, see **large thumbnails** of every photo, video
and animated GIF on the right, and click any file to view or play it in the
built-in player — with **Previous / Next** buttons at the bottom to move through
the folder.

## Features

- **Folder tree + Places** (Home, Pictures, Videos, Downloads, …) on the left.
- **Big thumbnail grid** on the right, with an adjustable thumbnail size slider (120–360 px).
- Handles **photos** (jpg, png, webp, bmp, tiff, avif, …), **animated GIFs**, and
  **videos** (mp4, mkv, mov, avi, webm, m4v, wmv, flv, mpg, …).
- Video thumbnails show a frame from the clip with a **play overlay**.
- **Prebuilt + cached thumbnails** — thumbnails are generated in the background
  and saved to disk (`~/.cache/fastmedia`), so folders you've visited open instantly.
- **Built-in viewer / player:**
  - Photos: fit-to-window.
  - GIFs: animated playback.
  - Videos: play/pause, seek slider, time readout, audio.
  - **Previous / Next** at the bottom to step through the folder's files.
  - A **filmstrip** along the bottom showing the 5 files before and 5 after the
    current one — click any thumbnail to jump straight to it.
- Dark theme, keyboard shortcuts, and a clean single-window layout.

## Requirements

- Ubuntu / Linux with Python 3.9+
- `ffmpeg` (for video thumbnails)
- A few Qt multimedia system libraries (for video playback)

Install the system dependencies:

```bash
sudo apt update
sudo apt install -y python3 python3-venv python3-pip ffmpeg \
    libegl1 libxkbcommon0 \
    gstreamer1.0-plugins-base gstreamer1.0-plugins-good gstreamer1.0-libav
```

## Quick start (recommended)

The included launcher sets everything up in a local virtual environment on the
first run, then just starts the app:

```bash
./run.sh
```

You can also point it at a folder to open:

```bash
./run.sh ~/Pictures/holiday
```

## Manual install

If you'd rather install it yourself:

```bash
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt      # installs PySide6
python3 fastmedia.py                 # or: python3 fastmedia.py ~/Pictures
```

> Tip: `pip install PySide6` pulls in everything, including the multimedia add-ons
> needed for video playback. (The lighter `PySide6-Essentials` package does **not**
> include video support.)

## Keyboard shortcuts

| Key              | Action                          |
|------------------|---------------------------------|
| **Left / Right** | Previous / Next file (in viewer)|
| **Space**        | Play / pause (video)            |
| **Esc**          | Close the viewer                |
| **F / F11**      | Toggle fullscreen               |

## Optional: add to your applications menu

Edit `fastmedia.desktop` and replace `/PATH/TO/fastmedia` with the folder where
you unzipped FastMedia, then:

```bash
cp fastmedia.desktop ~/.local/share/applications/
```

It will then show up in your app launcher, and you can right-click a folder and
"Open With → FastMedia".

## Notes

- Thumbnails are cached under `~/.cache/fastmedia`. Deleting that folder just
  forces them to rebuild; it's safe to remove any time.
- If videos show a thumbnail but won't play, install the gstreamer packages
  listed under Requirements above.
