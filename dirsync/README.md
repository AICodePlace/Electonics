# DirSync: sync phone folders with Ubuntu (USB or Wi-Fi)

Keep chosen folders on your Android phone in sync with folders on your Ubuntu computer.
For example, back up `DCIM/Camera` to `~/Pictures/Phone`, or keep `Documents/Work` the same on both.

- **Fast over USB.** It goes through adb's port forward, not MTP. Wi-Fi works too.
- **Both ways or one way.** Each folder pair is *both ways*, *phone → PC* (backup) or *PC → phone*.
- **Deletions are safe.** A file deleted on one side is moved to a `.dirsync-trash` folder on the other side,
  never deleted outright. DirSync refuses to run a sync that would empty a folder or delete more than half of its files
  (for example, when a drive is not mounted) unless you add `--force`.
- **Conflicts keep both copies.** If a file changed on both sides, the newer one keeps the name and the
  other is kept as `name (conflict phone 2026-12-09 153000).ext`.
- **Picks up where it stopped.** Files are written to a temporary file and renamed when complete, and
  DirSync remembers what it has already synced.
- **Automatic.** It can sync whenever you plug in the phone.

## 1. Phone

1. Install the app: download [DirSync.apk](https://github.com/AICodePlace/electonics/releases/download/dirsync-latest/DirSync.apk)
   on the phone and open it. GitHub Actions builds it on every push.
2. Open DirSync and tap **Allow all-files access**.
3. For USB, turn on **USB debugging**. Go to *Settings → About phone* and tap *Build number* 7 times.
   Then go to *Settings → System → Developer options → USB debugging*.

You don't need to open the app again. Over USB, the computer starts the app's server by itself
and pairs with it.

## 2. Ubuntu

```bash
cd dirsync/ubuntu
./install.sh            # installs adb, the `dirsync` command and a menu entry
./install.sh --watch    # also: sync in the background whenever the phone is plugged in
```

Plug in the phone and tap **Allow** on the "Allow USB debugging?" prompt (tick *Always allow*).

### The window

Open **DirSync** from the app menu, or run `./run.sh`. The first run installs PySide6 in a local
virtualenv. Add folder pairs, using **Browse…** to pick folders on the phone, then press **Sync now**.
**Preview** shows what a sync would do without changing anything. While the window is open, it
syncs every pair when the phone is plugged in, and then every 15 minutes.

### The command line

```bash
dirsync add camera DCIM/Camera ~/Pictures/Phone --mode phone-to-pc   # backup; never deletes on the PC
dirsync add work Documents/Work ~/Work                               # both ways
dirsync add music Music ~/Music --mode pc-to-phone                   # PC → phone
dirsync list
dirsync sync -n          # dry run: show what would happen
dirsync sync             # sync every pair (or name some: dirsync sync work)
dirsync ls DCIM          # browse the phone
dirsync watch            # sync whenever the phone is plugged in (what --watch installs)
dirsync remove work      # stop syncing a pair (no files are deleted)
```

The argument order is always `NAME PHONE_FOLDER PC_FOLDER`. Phone folders are relative to the phone's
storage, so `DCIM/Camera` means `/sdcard/DCIM/Camera`.

Options for `add`:

| Option | Meaning |
| --- | --- |
| `--mode two-way` | default. Changes and deletions go both ways. |
| `--mode phone-to-pc` | backup. New and changed phone files are copied to the PC. By default, deleting on the phone does **not** delete on the PC, so you can free space on the phone. |
| `--mode pc-to-phone` | the same in the other direction. |
| `--deletes` / `--no-deletes` | pass deletions on or not (default: on for two-way, off for one-way) |
| `--exclude PATTERN` | skip files or folders, e.g. `--exclude '*.tmp' --exclude cache` |

### Wi-Fi

In the app, turn on **Allow Wi-Fi connections** and **Keep the server running**. Then:

```bash
dirsync config --wifi 192.168.1.23      # the address the app shows
dirsync config --token <pairing code>   # only if you never synced over USB
dirsync config --usb                    # back to USB
```

## How it works

```
 Ubuntu: dirsync ──TCP──► localhost:8765 ──adb forward (USB)──► phone: DirSync app, 127.0.0.1:8765
                  └──────────────── or Wi-Fi: phone-ip:8765 ─────────────────┘
```

- The **phone app** (`android/`) runs a small file server (`android/core`, plain Kotlin) in a foreground
  service. It listens only on the phone's localhost unless you allow Wi-Fi, and every connection must give
  the pairing code. It refuses paths outside the phone's shared storage.
- Over USB, the Ubuntu app starts that service with `adb shell am start-foreground-service` and passes the
  pairing code. The service requires `android.permission.DUMP`, which the adb shell has and normal apps
  cannot get, so no other app on the phone can start it or change the code. It stops itself after 10 idle
  minutes unless you choose *Keep the server running*.
- The **Ubuntu app** (`ubuntu/dirsync.py`, standard library only) lists both folders. It compares each file's
  size and time with what it recorded at the last sync (`~/.local/state/dirsync/<pair>.json`), which tells
  it which side changed, and whether a missing file was deleted or is new. Settings are in
  `~/.config/dirsync/config.json`.
- Not synced: `.dirsync-trash`, partial transfers, Android's `.trashed-*` / `.pending-*` files and `.thumbnails`.
  Empty folders are not synced. Symlinks on the PC are skipped.

## Development

```bash
cd android && ./gradlew :core:test :core:installDist   # server tests, and a PC build of the phone server
cd ../ubuntu && python3 -m unittest discover -s tests -v # sync tests run against that real server
./gradlew :core:run --args="/tmp/fakephone CODE 8765"   # run a fake phone (in android/)
```
