# Files: file manager for Android

A native file manager for phone storage, **Windows / Samba (SMB)** and **NFS** shares. It includes a network scanner and a built-in viewer for photos, GIFs and videos.

## Install on your phone
Download **[Files.apk](https://github.com/AICodePlace/electonics/releases/download/filemanager-latest/Files.apk)** on the phone and open it.
Every push to `filemanager/` on `main` builds a new APK at the same link. Installing it updates the app and keeps your saved servers.

On first start, tap **Allow** and turn on **All files access** for Files. A file manager needs this to see, copy and delete files anywhere on the phone.

## Features
- **Home:** internal storage and SD cards / USB drives, each with free space; quick shortcuts (Camera, Pictures, Downloads, Movies, Documents, Music); and your saved network servers.
- **Browse:** list or grid view, with thumbnails for photos and videos (including on network shares), breadcrumbs, sorting by name, date or size, and an option to show hidden files.
- **Select:** long-press to select, then tap to add more; **Select all** is in the menu.
  - **Copy** or **Move**, then open any folder (on the phone or on any server) and tap **Paste here**. Copying between the phone, SMB and NFS works in every direction.
  - **Delete** (with confirmation, including whole folders), **Rename**, **Details**, and **Share** (phone files).
- **New folder:** the **+ Folder** button.
- **Background operations:** copy, move, delete, ZIP and downloads run in a **foreground service**, so they keep going when you leave the app or turn the screen off.
  - A notification shows the current operation, files and bytes done, the %, how many are waiting, and a **Cancel** button. When everything finishes, a "finished" notification appears, including any errors.
  - The phone and Wi-Fi are kept awake during transfers, so network copies don't slow down or drop.
  - Several operations **queue up** and run one after another. A card in the app shows the same progress.
  - A cancelled copy never leaves a half-written file behind. If a name already exists, the copy is named `name (1).ext`; nothing is overwritten.
- **Search** (🔍): finds files and folders by name in the current folder and every folder inside it, on the phone or on a server. Results appear as they are found, and each one shows which sub-folder it's in.
- **ZIP:** select items → ⋮ → **Compress to ZIP**. Tap a `.zip` → **Extract here**, which extracts into a new folder named after the ZIP. This works on network shares too. Unsafe ZIPs that try to write outside the target folder ("zip slip") are refused.
- **Bookmarks:** ⋮ → **Add to Home** pins any folder, on the phone or a server, to the Home screen.
- **Details:** for folders or several selected items, it counts files and folders and adds up the total size live.
- **Share** works for network files too; they are downloaded first, with progress.
- **List/grid, sort order and hidden files** are remembered.
- **Viewer:** tap a photo, GIF or video to open it full screen and swipe through the folder. Pinch or double-tap to zoom. Videos play inside the app, streamed straight from SMB / NFS with seeking. Tap to show the controls; double-tap the left or right side to skip 10 s.
- **Other files** (PDF, documents, …) open in another app. Network files are downloaded first, with progress.

## Network shares
- **Scan:** finds every machine on your Wi-Fi that answers on SMB (ports 445/139) or NFS (port 2049), 64 addresses at a time, and shows each one's name (NetBIOS or DNS). Tap **SMB** or **NFS** on a result to save it and open it.
- **Add server:** enter an address. For SMB, add a user and password, or leave them empty for guest access. Use **Test connection** to check before saving.
- **SMB:** SMB 2 and 3 by default. SMB 1 is available as an option for very old NAS devices. Opening a server lists its shares; admin shares like `C$` are hidden.
- **NFS:** NFS v3 over TCP. Opening a server lists its exports.
  - Android apps cannot use ports below 1024. **Linux kernel NFS servers must allow this:** add `insecure` to the export in `/etc/exports`, e.g. `/srv/media 192.168.1.0/24(rw,insecure)`. NFS-Ganesha and most NAS boxes allow it by default.
  - Files are accessed with user id 0, so the export may need `no_root_squash`, or `all_squash` with an anonuid that owns the files.
- **Passwords** are stored encrypted with a key kept in the Android Keystore.

## How it's built
| Part | Where |
|---|---|
| A file-system interface used for local storage, SMB and NFS, so copy, move, delete and the viewer work the same everywhere | `core/…/Vfs.kt` |
| SMB through [jcifs-ng](https://github.com/AgNO3/jcifs-ng) | `core/…/SmbVfs.kt` |
| NFS v3: a small client written directly on ONC-RPC (portmapper, MOUNT v3, NFS v3), with no native code or root needed | `core/…/Xdr.kt`, `core/…/NfsVfs.kt` |
| Copy / move engine with progress, cancel and conflict naming | `core/…/Transfer.kt` |
| Search, folder size, ZIP compress / extract | `core/…/Tools.kt` |
| Operation queue and the foreground service (notification, wake and Wi-Fi locks) | `app/…/ops/` |
| Network scanner | `core/…/NetworkScanner.kt` |
| Android UI (Jetpack Compose), thumbnails, the viewer and the video player (Media3 ExoPlayer, streaming via `VfsDataSource`) | `app/` |

`core` is plain Kotlin/JVM, so it is tested on a normal computer against **real Samba and NFS servers**:
```
cd filemanager
TEST_SMB_HOST=… TEST_SMB_USER=… TEST_SMB_PASS=… TEST_SMB_SHARE=… TEST_NFS_HOST=… ./gradlew :core:test
```
The tests cover listing shares and exports, guest access, writes and reads (including reading from an offset), overwrite, rename, folder copy with name conflicts, move, recursive delete, cross-system copy and move (phone ↔ SMB), cancel cleanup, the scanner, search, folder size, ZIP round trips (phone → SMB), and zip-slip protection. Without those variables (as on CI), only the local tests run.

**Signing:** `app/sideload.keystore` is committed on purpose so CI builds update the installed app. It is for personal sideloading only.
