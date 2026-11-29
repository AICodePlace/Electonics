# Gallery (Android)

A fast native Android gallery for phones with very large photo folders.

## Install on your phone
Download **[Gallery.apk](https://github.com/AICodePlace/electonics/releases/download/gallery-latest/Gallery.apk)**
on the phone and open it. Android will ask you to allow installing from your browser or file manager the first time.
Every push to `gallery/` on `main` builds a new APK at the same link. Installing it updates the app and keeps your settings.

## What it does
- **Photos** tab: everything on the phone, newest first, grouped under month headers (e.g. "November 2026 · 214"). **Albums** tab: one card per folder, with its cover photo, name and item count.
- **Filter row** under the title: **Photos**, **GIFs** and **Videos** chips switch each type on or off, and the **cols** button cycles the grid between 2 and 6 columns. The filter choices are remembered and apply on the Photos tab and in every folder.
- **Long-press any thumbnail** to open a menu with **Open, Info, Share, Rename and Delete**. Info shows the name, type, date, size, resolution, length, folder and path.
- **Find duplicates** (⋮ menu): searches this folder or everything. Copies with identical content are grouped, and the oldest copy in each group is marked **KEEP**. For each extra copy you can delete it or rename it to `dupli-<name>` (further copies get `dupli2-`, `dupli3-`, …), one at a time, per group, or all at once. A banner shows how much space you can free.
- **Full-screen viewer:** swipe between items, pinch or double-tap to zoom, tap to hide the bars, and use the info and share buttons.
- **Everything plays inside the app.** Videos start when you swipe to them, with play/pause and a seek bar; tap to show or hide the controls, and double-tap the left or right side to skip 10 s. Videos pause when the app goes to the background or headphones are unplugged. GIFs and animated WebP play automatically. If a video's format can't be played, an **Open with…** button sends it to another app.
- **Rebuild thumbnails** (⋮ menu): reloads the thumbnail of every item in the current view, letting Android recreate any that are missing or broken. A card at the bottom shows live progress (count and %) with a Cancel button, then a summary when it finishes.
- Drag the bar on the right edge to jump through thousands of items. A month label shows where you are.
- New, deleted and renamed photos update automatically.

**Delete and rename** always ask for confirmation. On Android 11 and later, Android shows its own dialog, and you confirm a whole batch at once. On Android 10 you confirm each file. On Android 9 and earlier, the app asks you itself.

## Why it is fast
| Technique | Where |
|---|---|
| One MediaStore query for all media. The first 300 rows show immediately and the rest stream in. | `data/MediaRepository.kt` |
| Albums are computed in memory from that same list, with no query per folder. | `data/MediaRepository.kt` |
| Thumbnails come from Android's own thumbnail cache (`loadThumbnail`), not by decoding full photos. | `thumbs/Thumbs.kt` |
| A memory cache of decoded thumbnails takes ¼ of the heap, which is enlarged with `largeHeap`. | `thumbs/Thumbs.kt` |
| 6 parallel loaders serve the visible cells. Cells that scroll away before their turn are skipped. | `thumbs/Thumbs.kt` |
| A separate 2-thread prefetch loads the next 3 screens in the scroll direction, and is cancelled when you change direction. | `ui/MediaGrid.kt` |
| The full-screen view decodes at screen size, never at full resolution, and shows the cached thumbnail instantly while it loads. | `ui/ViewerScreen.kt` |
| The viewer sits on top of the grid, so going back keeps your scroll position and thumbnails. | `MainActivity.kt` |
| Only the video on screen gets a player, and it is released as soon as you swipe away. | `ui/VideoPlayer.kt` |
| Duplicate search compares sizes first, so only files with an identical byte size are read. They are hashed in full up to 16 MB; for bigger files, three 1 MB samples plus the size are hashed. Up to 4 files are read at a time. | `data/DuplicateFinder.kt` |
| Month headers are built in a single pass, consulting the calendar only when the month changes. | `ui/MediaGrid.kt` |
| Release build with R8 minification and resource shrinking. The APK is about 2 MB. | `app/build.gradle.kts` |

## Build it yourself
Requirements: JDK 17 or newer and the Android SDK (platform 35).
```
cd gallery
./gradlew assembleRelease      # → app/build/outputs/apk/release/app-release.apk
```
Requires Android 8.0 (API 26) or later. On Android 14 and later, if you grant access only to selected photos, the app shows just those, with a button to allow all.

**Signing:** `app/sideload.keystore` is committed on purpose so every CI build can update the installed app.
It is only for personal sideloading. Before publishing to the Play Store, use a private key stored in repository secrets.
