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

# AIDessert: dessert recipes from what you have (`desserts/`)
Keeps a sweet cupboard (flour, sugar, chocolate, eggs…) and suggests desserts from it: cakes, cookies, tarts, no-bake, frozen and more. It uses the AI key you already set in AIChef, and AIChef's "At home" list too.
Download [AIDessert.apk](https://github.com/AICodePlace/electonics/releases/download/desserts-latest/AIDessert.apk).
See [`desserts/README.md`](desserts/README.md).

# SmartList: shopping list that learns (`smartlist/`)
Learns how often you buy each item from past lists and adds things before they run out, with a daily reminder. Keeps every past list so you can shop it again, and has backup and transfer.
Download [SmartList.apk](https://github.com/AICodePlace/electonics/releases/download/smartlist-latest/SmartList.apk).
See [`smartlist/README.md`](smartlist/README.md).

# PageKeeper: save web pages for offline reading (`pagekeeper/`)
An Android app that saves pages for offline reading with a clean reader view. Share a link from Chrome and it stores the article and images on the phone; adjustable text size and Light/Sepia/Dark themes.
Download [PageKeeper.apk](https://github.com/AICodePlace/Electonics/releases/download/pagekeeper-latest/PageKeeper.apk). See [`pagekeeper/README.md`](pagekeeper/README.md).

# Router Monitor: MikroTik router stats (`routermon/`)
Live download and upload speed, ping, CPU, memory and temperature graphs, plus interfaces, connected devices (with Wi-Fi signal), where each device's traffic goes (live connections by device and by site, incoming connections) and the router log, for a MikroTik RouterBOARD over the RouterOS API. Enter the IP, username and password in Settings.
Download [RouterMonitor.apk](https://github.com/AICodePlace/electonics/releases/download/routermon-latest/RouterMonitor.apk). See [`routermon/README.md`](routermon/README.md).

# PostGrab: download a Reddit user's or community's media (`postgrab/`)
Enter a username or a community (subreddit), or share a profile, community or post to it from the Reddit app, and it downloads everything posted there (pictures, galleries, GIFs, videos with sound) to `Download/PostGrab/`. You sign in on Reddit's own page, so it sees what your account sees, NSFW included. A Gallery tab shows each user and community with a sample picture, and opens all their photos and videos.
Download [PostGrab.apk](https://github.com/AICodePlace/Electonics/releases/download/postgrab-latest/PostGrab.apk). See [`postgrab/README.md`](postgrab/README.md).

# DirSync: phone ⇄ Ubuntu folder sync (`dirsync/`)
Keeps chosen phone folders in sync with folders on Ubuntu, over USB (fast, via adb) or Wi-Fi. A folder pair can sync both ways, phone → PC (backup) or PC → phone. Deleted files go to a trash folder, and conflicts keep both copies. It can sync by itself when you plug the phone in.
Phone app: download [DirSync.apk](https://github.com/AICodePlace/electonics/releases/download/dirsync-latest/DirSync.apk). Ubuntu app: `dirsync/ubuntu/install.sh`. See [`dirsync/README.md`](dirsync/README.md).

# Weather station: ESP8266 + forecast server (`weatherstation/`)
An ESP8266 with DHT11, BMP180 and BH1750 sensors forecasts the next 1–5 days on the device and uploads its readings to a FastAPI server. The server stores the history, makes a better forecast and has a web dashboard. Wiring diagrams are included.
See [`weatherstation/README.md`](weatherstation/README.md). To set up your laptop to build and flash it, see [`weatherstation/LAPTOP_SETUP.md`](weatherstation/LAPTOP_SETUP.md).
Phone app: download [WeatherStation.apk](https://github.com/AICodePlace/electonics/releases/download/weatherstation-latest/WeatherStation.apk). See [`weatherstation/android/README.md`](weatherstation/android/README.md).

# Palmon bot: plays Palmon: Survival for you (`palmonbot/`)
Watches the game in an Android emulator or on a phone over ADB, and taps for you. It plays by rules you write, or lets Claude, Gemini, OpenAI or a compatible model play ready-made scenarios. It has a web page on your own computer with mouse control, a schedule, charts, run history and backup. The game's terms may forbid bots, so use an account you can afford to lose.
On Ubuntu: `palmonbot/setup-ubuntu.sh` once, then `palmonbot/start-ubuntu.sh`. See [`palmonbot/README.md`](palmonbot/README.md).

# Signing keys and building the apps yourself
All the keys needed to build the Android apps are in this repo, so a build here (GitHub Actions), in a Claude session or on your laptop is signed with the **same key**. That means a new APK always installs as an update over the old one and your app data stays.

Each app has its own keystore at `<folder>/app/sideload.keystore`. Its passwords are written in `<folder>/app/build.gradle.kts` under `signingConfigs`, so nothing has to be set up.

| App | Folder | Package | Key alias | Store and key password | SHA-256 fingerprint |
|---|---|---|---|---|---|
| Boards | `boards/` | `com.aicodeplace.boards` | `boards` | `boards-sideload` | `35:9B:06:0E:03:2B:0E:44:CE:1A:DA:AA:87:67:75:B5:5D:12:04:CB:AE:22:47:4D:FE:E9:3C:B7:EF:4F:84:39` |
| Files | `filemanager/` | `com.aicodeplace.files` | `files` | `files-sideload` | `4C:AF:67:32:48:EC:99:11:1B:DF:26:B4:1E:5E:C5:72:CC:3F:3E:F7:9B:71:D4:10:0D:A7:9E:3B:AA:76:CE:DB` |
| Gallery | `gallery/` | `com.aicodeplace.gallery` | `gallery` | `gallery-sideload` | `01:D9:87:E3:73:4E:3E:11:F0:11:76:A0:86:22:83:A8:A4:E8:3E:0E:17:12:6D:DF:7D:42:18:04:ED:FB:2C:47` |
| Net Tools | `nettools/` | `com.aicodeplace.nettools` | `nettools` | `nettools-sideload` | `AB:F1:DA:D9:6F:F9:D3:30:1E:AA:0A:DC:1F:6C:73:0D:D2:E2:72:BF:B3:9C:39:DD:2D:1A:F9:DD:DB:F3:6D:D2` |
| AIChef | `pantry/` | `com.aicodeplace.aichef` | `pantry` | `pantry-sideload` | `E1:B4:8D:7F:59:9F:C4:7A:33:F7:01:4B:7B:73:0D:9E:82:AF:CB:75:FF:DD:7F:1C:C5:9F:79:BE:67:4D:E4:E0` |
| AIDessert | `desserts/` | `com.aicodeplace.desserts` | `pantry` (same key as AIChef) | `pantry-sideload` | `E1:B4:8D:7F:59:9F:C4:7A:33:F7:01:4B:7B:73:0D:9E:82:AF:CB:75:FF:DD:7F:1C:C5:9F:79:BE:67:4D:E4:E0` |
| PhotoWise | `photowise/` | `com.aicodeplace.photowise` | `photowise` | `photowise-sideload` | `99:13:10:94:3D:34:29:86:75:A8:62:F4:01:6B:FF:E9:17:0C:66:D2:42:F5:62:11:7B:BA:6A:7C:05:50:32:63` |
| SmartList | `smartlist/` | `com.aicodeplace.smartlist` | `smartlist` | `smartlist-sideload` | `08:3C:F8:24:60:66:9C:A8:CA:5F:C9:5A:D1:BF:BA:50:F9:B1:ED:05:C1:65:E0:87:5C:42:FA:FF:80:AA:09:5C` |
| Router Monitor | `routermon/` | `com.aicodeplace.routermon` | `routermon` | `routermon-sideload` | `2C:F9:F1:17:6B:89:93:38:FF:3E:86:F9:F7:12:EB:AC:A1:EA:88:8D:6E:98:F8:58:DD:69:16:FF:8B:1B:D8:B9` |

To check a keystore: `keytool -list -v -keystore smartlist/app/sideload.keystore -storepass smartlist-sideload`.
To check which key signed an APK: `apksigner verify --print-certs SmartList.apk`.

**AIDessert uses the same key as AIChef on purpose.** `desserts/app/sideload.keystore` is a copy of `pantry/app/sideload.keystore`. AIChef shares its AI key only with apps signed by its own key, so if the two keys ever differ, the link between them stops working.

**Important:** don't change or regenerate these keystores. An APK signed with a different key won't install over the existing app. Android then makes you uninstall it first, which deletes the app's data. Export a backup first if the app has one.

These are sideload keys made for personal use, and anyone who can read this repo can sign an APK as these apps. If you ever publish to Google Play, make a new private key for it and keep it out of the repo.

**AI keys (Claude, Gemini) are not in the repo and never will be.** You type them into each app's Settings, where they're stored encrypted on the phone (Android Keystore). They aren't included in the apps' backup files either.

## Build on your laptop
You need:
- **JDK 17**, for example Temurin 17.
- **The Android SDK**, Platform 35 and Build-Tools 35. Android Studio installs both.

Then, for each app:
1. Go into the app's folder, for example `cd smartlist`.
2. Tell Gradle where the SDK is, in either of two ways:
   - create `local.properties` containing `sdk.dir=/path/to/Android/Sdk` (on Windows, `sdk.dir=C\:\\Users\\<you>\\AppData\\Local\\Android\\Sdk`);
   - or set `ANDROID_HOME`.

   `local.properties` is git-ignored, so don't commit it.
3. Run the tests: `./gradlew :core:test` (`gradlew.bat` on Windows).
4. Build: `./gradlew :app:assembleRelease`.

The signed APK is at `app/build/outputs/apk/release/app-release.apk`. Install it with `adb install -r app/build/outputs/apk/release/app-release.apk`, or copy it to the phone.

You can also open an app's folder (for example `smartlist/`, not the repo root) in Android Studio and use **Build → Generate APKs**.

Each app's workflow in `.github/workflows/` builds and publishes its APK automatically when you push changes to its folder.

# Laptop: Lenovo LOQ 15AHP10 on Ubuntu (`laptop/`)
Specs, drivers and control tools (fans, thermal modes, GPU, battery, RGB, NPU) for the Lenovo LOQ 15AHP10 with the Ryzen 7 250.
See [`laptop/LOQ-15AHP10-UBUNTU.md`](laptop/LOQ-15AHP10-UBUNTU.md).

# FastMedia: fast media browser and viewer for Ubuntu (`fastmedia/`)
A desktop media browser for Ubuntu/Linux: folder tree on the left, large cached thumbnails for photos, animated GIFs and videos on the right, and a built-in viewer/player with Previous/Next. Python + PySide6.
Run it with `cd fastmedia && ./run.sh`. See [`fastmedia/README.md`](fastmedia/README.md).

# PageKeeper for the desktop (`pagekeeperdesktop/`)
The PageKeeper read-it-later app for Ubuntu/Linux, reusing the phone app's exact UI and on-disk format. Save pages for offline reading, read them in a clean reader, and move your library between phone and desktop with `.zip` import/export or the self-hosted sync service. Python; opens in a Chromium app-mode window.
Run it with `cd pagekeeperdesktop && ./run.sh`. See [`pagekeeperdesktop/README.md`](pagekeeperdesktop/README.md).

# PageKeeper Sync (`pagekeepersync/`)
A tiny, dependency-free self-hosted server that keeps your PageKeeper library in sync between phone and desktop (last-write-wins per page, one shared token). Run it with Docker (`docker compose up -d --build`), then set the server address and token in each app's **Settings → Backup & sync**. See [`pagekeepersync/README.md`](pagekeepersync/README.md).

# Threat Map: live cyber-attack map (`threatmap/`)
A world map of cyber attacks as they are reported: arcs from attacker to target, coloured by type (brute force, scanning, web attacks, botnets, malware, phishing, spam…), with a live list, statistics and feed status. A small Python server collects 33 public threat feeds and streams them to the app.
Download [ThreatMap.apk](https://github.com/AICodePlace/electonics/releases/download/threatmap-latest/ThreatMap.apk) and run the server.
See [`threatmap/README.md`](threatmap/README.md).

# EarthView: Earth from space and weather satellites (`earthview/`)
Whole-Earth pictures from NASA EPIC, a world map with 10 m Sentinel-2 and daily NASA photos, live weather-satellite layers (Meteosat, GOES, Himawari, rain), and for any place (search, GPS or map tap) the forecast, a 2-hour satellite animation and recent Sentinel-2 photos. All sources are free and no key is needed; see [`earthview/KEYS.md`](earthview/KEYS.md) for the optional free accounts.
Download [EarthView.apk](https://github.com/AICodePlace/electonics/releases/download/earthview-latest/EarthView.apk). See [`earthview/README.md`](earthview/README.md).

# ImageGen: photo AI images on a Colab GPU (`colabimagegen/`)
Starts a Colab L4 GPU with SDXL photo models and LoRAs, then generates images until you stop it.
You can drive it from your laptop (terminal menu or web UI), or from your phone through your own Ubuntu server, with auto-stop.
Download [ImageGen.apk](https://github.com/AICodePlace/electonics/releases/download/imagegen-latest/ImageGen.apk).
See [`colabimagegen/README.md`](colabimagegen/README.md) and [`colabimagegen/backend/README.md`](colabimagegen/backend/README.md).

# Server Admin API (`serveradmin/`)
A key-protected HTTPS API that runs commands, long jobs and file transfers on your Ubuntu server, like an SSH login.
It can share the ImageGen domain (`https://<domain>/srvadmin`). Use it with `serveradmin/srvctl.py`.
See [`serveradmin/README.md`](serveradmin/README.md), including its security notes.
