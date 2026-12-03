# Electronics — Board Database

An Android-installable web app (PWA) for electronic boards: photo, description, usage and pinout.

- **App:** `docs/`. It is served by GitHub Pages and can be installed from Chrome on Android.
- **Data:** `docs/data/boards.csv` holds one row per board. Photos go in `docs/data/photos/<id>.jpg`.
- **AI agents** (Claude, Gemini) fill in the data by following [`docs/AI_INSTRUCTIONS.md`](docs/AI_INSTRUCTIONS.md).
- **Check the data:** `python3 docs/tools/validate.py`

## Use it on Android
1. In GitHub, go to Settings → Pages. Choose "Deploy from a branch", then `main` and `/docs`.
2. Open `https://aicodeplace.github.io/electonics/` in Chrome, then use ⋮ → **Install app**.

# Gallery — Android app (`gallery/`)
A fast native gallery for phones with large photo folders. Download
[Gallery.apk](https://github.com/AICodePlace/electonics/releases/download/gallery-latest/Gallery.apk).
GitHub Actions builds it on every push. See [`gallery/README.md`](gallery/README.md).

# Files: file manager for Android (`filemanager/`)
Phone storage plus SMB and NFS network shares, with a network scanner and a built-in photo and video viewer.
Download [Files.apk](https://github.com/AICodePlace/electonics/releases/download/filemanager-latest/Files.apk).
See [`filemanager/README.md`](filemanager/README.md).

# Boards: board database app (`boards/`)
The Android app for the board database. AI (Claude or Gemini) identifies a board from a photo and fills in the description, usage, pinout and specs.
Download [Boards.apk](https://github.com/AICodePlace/electonics/releases/download/boards-latest/Boards.apk).
See [`boards/README.md`](boards/README.md).

# Net Tools: network toolkit (`nettools/`)
A device scanner, ping, traceroute, port scan, DNS, Wake-on-LAN, speed test, and Wi-Fi info with a channel chart.
Download [NetTools.apk](https://github.com/AICodePlace/electonics/releases/download/nettools-latest/NetTools.apk).
See [`nettools/README.md`](nettools/README.md).

# PhotoWise: translate and explain from a photo (`photowise/`)
Translates every piece of text in a photo (with speech) or explains whatever is in it, with follow-up questions. Works with Claude or Gemini.
Download [PhotoWise.apk](https://github.com/AICodePlace/electonics/releases/download/photowise-latest/PhotoWise.apk).
See [`photowise/README.md`](photowise/README.md).

# AIChef: pantry list and AI recipes (`pantry/`)
Keeps your herbs and food with expiry dates (add them by photo), suggests recipes from what you have (use-soon items first), and builds a shopping list.
Download [AIChef.apk](https://github.com/AICodePlace/electonics/releases/download/aichef-latest/AIChef.apk).
See [`pantry/README.md`](pantry/README.md).

# SmartList: shopping list that learns (`smartlist/`)
Learns how often you buy each item from past lists and adds things before they run out, with a daily reminder. Keeps every past list so you can shop it again, and has backup and transfer.
Download [SmartList.apk](https://github.com/AICodePlace/electonics/releases/download/smartlist-latest/SmartList.apk).
See [`smartlist/README.md`](smartlist/README.md).

# Weather station: ESP8266 + forecast server (`weatherstation/`)
An ESP8266 with DHT11, BMP180 and BH1750 sensors forecasts the next 1–5 days on the device and uploads its readings to a FastAPI server. The server stores the history, makes a better forecast and has a web dashboard. Wiring diagrams are included.
See [`weatherstation/README.md`](weatherstation/README.md).
