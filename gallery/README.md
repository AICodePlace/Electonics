# Gallery (Android)

A fast native Android gallery for phones with very large photo folders.

## Install on your phone
Download **[Gallery.apk](https://github.com/AICodePlace/electonics/releases/download/gallery-latest/Gallery.apk)**
on the phone and open it. Android will ask you to allow installing from your browser or file manager the first time.
Every push to `gallery/` on `main` builds a new APK at the same link. Installing it updates the app and keeps your settings.

## What it does
- **Photos** tab: everything on the phone, newest first. **Albums** tab: one entry per folder, with its item count.
- Tap a photo for full-screen view: swipe between photos, pinch or double-tap to zoom, tap to hide the bars, and use the info and share buttons.
- **Everything plays inside the app.** Videos start when you swipe to them, with play/pause and a seek bar; tap to show or hide the controls, and double-tap the left or right side to skip 10 s. Videos pause when the app goes to the background or headphones are unplugged. GIFs and animated WebP play automatically. If a video's format can't be played, an **Open with…** button sends it to another app.
- Drag the bar on the right edge to jump through thousands of items. A month label shows where you are.
- The **IMG**, **GIF** and **VID** buttons next to the **cols** button switch photos, GIFs and videos on or off. They work on the Photos tab and inside every folder, and the choice is remembered. A filled button means that type is shown.
- The **cols** button cycles the grid between 2 and 6 columns.
- GIFs have a GIF badge in the grid and play animated in the full-screen view (Android 9 and later).
- New photos appear automatically while the app is open.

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
