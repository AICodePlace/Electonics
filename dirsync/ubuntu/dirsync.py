#!/usr/bin/env python3
"""DirSync for Ubuntu: keep folders on an Android phone in sync with folders on this computer.

Talks to the DirSync Android app over USB (through `adb forward`) or Wi-Fi.
Standard library only, so the command line works without installing anything else;
the window (dirsync_gui.py) needs PySide6.

    dirsync add photos DCIM/Camera ~/Pictures/Phone --mode phone-to-pc
    dirsync sync            # sync every pair
    dirsync watch           # sync whenever the phone is plugged in
"""

from __future__ import annotations

import argparse
import contextlib
import fcntl
import fnmatch
import json
import os
import secrets
import shutil
import socket
import stat
import struct
import subprocess
import sys
import time
from dataclasses import dataclass, field
from pathlib import Path
from typing import Callable

APP_ID = "com.aicodeplace.dirsync"
PORT = 8765
PROTOCOL_VERSION = 1
TRASH = ".dirsync-trash"
MODES = ("two-way", "phone-to-pc", "pc-to-phone")
# Never synced: our own trash and part files, Android's trash/pending files, thumbnail caches.
DEFAULT_EXCLUDES = [TRASH, ".*.dirsync-part", ".trashed-*", ".pending-*", ".thumbnails"]
MTIME_SLACK_MS = 2000  # filesystems differ in timestamp precision
CHUNK = 1 << 20

CONFIG_DIR = Path(os.environ.get("XDG_CONFIG_HOME") or Path.home() / ".config") / "dirsync"
STATE_DIR = Path(os.environ.get("XDG_STATE_HOME") or Path.home() / ".local" / "state") / "dirsync"


class SyncError(Exception):
    """A problem the user should read (no traceback)."""


# ----------------------------------------------------------------------------- config


@dataclass
class Pair:
    name: str
    phone: str  # relative to the phone's storage root, e.g. "DCIM/Camera"
    local: str  # absolute path on this computer
    mode: str = "two-way"
    deletes: bool = True  # pass deletions on (to the trash folder)
    exclude: list[str] = field(default_factory=list)

    @property
    def local_path(self) -> Path:
        return Path(self.local).expanduser()


@dataclass
class Config:
    token: str = ""
    port: int = PORT
    serial: str | None = None  # which phone, if several are plugged in
    wifi: str | None = None  # phone address for Wi-Fi; None = USB
    pairs: list[Pair] = field(default_factory=list)

    @classmethod
    def load(cls) -> "Config":
        path = CONFIG_DIR / "config.json"
        if not path.exists():
            cfg = cls(token=secrets.token_hex(16))
            cfg.save()
            return cfg
        data = json.loads(path.read_text())
        pairs = [Pair(**p) for p in data.pop("pairs", [])]
        cfg = cls(**{k: v for k, v in data.items() if k in ("token", "port", "serial", "wifi")}, pairs=pairs)
        if not cfg.token:
            cfg.token = secrets.token_hex(16)
            cfg.save()
        return cfg

    def save(self) -> None:
        CONFIG_DIR.mkdir(parents=True, exist_ok=True)
        data = {"token": self.token, "port": self.port, "serial": self.serial, "wifi": self.wifi,
                "pairs": [p.__dict__ for p in self.pairs]}
        _atomic_write(CONFIG_DIR / "config.json", json.dumps(data, indent=2))
        os.chmod(CONFIG_DIR / "config.json", 0o600)

    def pair(self, name: str) -> Pair:
        for p in self.pairs:
            if p.name == name:
                return p
        raise SyncError(f"No folder pair called '{name}'. See: dirsync list")


def _atomic_write(path: Path, text: str) -> None:
    tmp = path.with_name(path.name + ".tmp")
    tmp.write_text(text)
    os.replace(tmp, path)


def clean_phone_path(p: str) -> str:
    p = p.strip().replace("\\", "/")
    for prefix in ("/storage/emulated/0", "/sdcard"):
        if p == prefix or p.startswith(prefix + "/"):
            p = p[len(prefix):]
    p = p.strip("/")
    if not p or ".." in p.split("/"):
        raise SyncError("Give a folder on the phone, such as DCIM/Camera or Documents.")
    return p


# ----------------------------------------------------------------------------- connection


class Remote:
    """A connection to the DirSync app on the phone."""

    def __init__(self, host: str, port: int, token: str, timeout: float = 60):
        self.sock = socket.create_connection((host, port), timeout=timeout)
        self.sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        self.rf = self.sock.makefile("rb", buffering=CHUNK)
        self.wf = self.sock.makefile("wb", buffering=CHUNK)
        self.info = self._call({"op": "hello", "token": token, "v": PROTOCOL_VERSION}, check=False)
        if not self.info.get("ok"):
            self.close()
            raise PermissionError(self.info.get("error", "refused"))

    def close(self) -> None:
        for f in (self.rf, self.wf, self.sock):
            try:
                f.close()
            except OSError:
                pass

    # --- framing
    def _send(self, obj: dict, flush: bool = True) -> None:
        b = json.dumps(obj).encode()
        self.wf.write(struct.pack(">I", len(b)) + b)
        if flush:
            self.wf.flush()

    def _recv(self, check: bool = True) -> dict:
        head = self.rf.read(4)
        if len(head) < 4:
            raise ConnectionError("The phone closed the connection.")
        (n,) = struct.unpack(">I", head)
        body = self.rf.read(n)
        if len(body) < n:
            raise ConnectionError("The phone closed the connection.")
        reply = json.loads(body)
        if check and not reply.get("ok"):
            raise OSError(reply.get("error", "failed"))
        return reply

    def _call(self, obj: dict, check: bool = True) -> dict:
        self._send(obj)
        return self._recv(check)

    # --- operations
    def list(self, path: str) -> tuple[bool, dict[str, tuple[int, int]]]:
        r = self._call({"op": "list", "path": path})
        return r["exists"], {f[0]: (int(f[1]), int(f[2])) for f in r["files"]}

    def dirs(self, path: str) -> tuple[bool, list[tuple[str, bool, int, int]]]:
        r = self._call({"op": "dirs", "path": path})
        return r["exists"], [tuple(e) for e in r["entries"]]

    def get(self, path: str, dest: Path, on_bytes: Callable[[int], None] = lambda n: None) -> tuple[int, int]:
        """Downloads a file to `dest` (atomically, with its mtime). Returns (size, mtime ms)."""
        self._send({"op": "get", "path": path})
        head = self._recv()
        size, mtime = int(head["size"]), int(head["mtime"])
        dest.parent.mkdir(parents=True, exist_ok=True)
        tmp = dest.with_name(f".{dest.name}.dirsync-part")
        try:
            with open(tmp, "wb") as out:
                left = size
                while left:
                    chunk = self.rf.read(min(CHUNK, left))
                    if not chunk:
                        raise ConnectionError("The phone closed the connection mid-file.")
                    out.write(chunk)
                    left -= len(chunk)
                    on_bytes(len(chunk))
            os.utime(tmp, ns=(time.time_ns(), mtime * 1_000_000))
            os.replace(tmp, dest)
        except BaseException:
            tmp.unlink(missing_ok=True)
            raise
        return size, mtime

    def put(self, path: str, src: Path, on_bytes: Callable[[int], None] = lambda n: None) -> tuple[int, int, int]:
        """Uploads a file. Returns (size, local mtime ms sent, mtime ms the phone kept)."""
        with open(src, "rb") as f:
            st = os.fstat(f.fileno())
            size, mtime = st.st_size, st.st_mtime_ns // 1_000_000
            self._send({"op": "put", "path": path, "size": size, "mtime": mtime}, flush=False)
            left = size
            while left:
                chunk = f.read(min(CHUNK, left)) or bytes(min(CHUNK, left))  # file shrank: pad
                self.wf.write(chunk)
                left -= len(chunk)
                on_bytes(len(chunk))
            self.wf.flush()
        return size, mtime, int(self._recv()["mtime"])

    def move(self, src: str, dst: str) -> None:
        self._call({"op": "move", "from": src, "to": dst})

    def rmdir(self, path: str) -> bool:
        return bool(self._call({"op": "rmdir", "path": path})["removed"])


def _adb(adb: str, serial: str | None, *args: str, timeout: float = 20) -> subprocess.CompletedProcess:
    cmd = [adb] + (["-s", serial] if serial else []) + list(args)
    return subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)


def find_phone(adb: str, wanted: str | None) -> str:
    out = _adb(adb, None, "devices").stdout
    devices = [line.split("\t") for line in out.splitlines()[1:] if "\t" in line]
    ready = [s for s, state in devices if state == "device"]
    if wanted:
        if wanted in ready:
            return wanted
        raise SyncError(f"Phone {wanted} is not connected. Connected: {', '.join(ready) or 'none'}")
    if not ready:
        if any(state == "unauthorized" for _, state in devices):
            raise SyncError("Unlock the phone and allow USB debugging for this computer, then try again.")
        raise SyncError("No phone found. Plug it in with USB debugging turned on "
                        "(Settings → Developer options → USB debugging).")
    if len(ready) > 1:
        raise SyncError(f"Several phones are connected ({', '.join(ready)}). Choose one: dirsync config --serial SERIAL")
    return ready[0]


def phone_connected(cfg: Config) -> bool:
    """True if a phone is ready over USB (or, in Wi-Fi mode, the server answers)."""
    if cfg.wifi:
        try:
            socket.create_connection((cfg.wifi, cfg.port), timeout=3).close()
            return True
        except OSError:
            return False
    adb = shutil.which("adb")
    if not adb:
        return False
    try:
        find_phone(adb, cfg.serial)
        return True
    except (SyncError, subprocess.SubprocessError, OSError):
        return False


def connect(cfg: Config, log: Callable[[str], None] = print) -> Remote:
    """Connects to the phone, starting the app's server over USB if needed."""
    if cfg.wifi:
        try:
            return _check_storage(Remote(cfg.wifi, cfg.port, cfg.token), None, None, cfg, log)
        except PermissionError:
            raise SyncError("The phone refused the pairing code. Copy the code shown in the app and run: "
                            "dirsync config --token CODE")
        except OSError as e:
            raise SyncError(f"Cannot reach the phone at {cfg.wifi}:{cfg.port} ({e}). In the app, turn on "
                            "'Allow Wi-Fi connections' and 'Keep the server running'.")

    adb = shutil.which("adb")
    if not adb:
        raise SyncError("adb is not installed. Install it with: sudo apt install adb")
    serial = find_phone(adb, cfg.serial)
    fwd = _adb(adb, serial, "forward", f"tcp:{cfg.port}", f"tcp:{PORT}")
    if fwd.returncode != 0:
        raise SyncError(f"adb forward failed: {fwd.stderr.strip()}")

    def attempt() -> Remote | None:
        try:
            return Remote("127.0.0.1", cfg.port, cfg.token, timeout=60)
        except (OSError, PermissionError):
            return None

    remote = attempt()
    if remote is None:
        # Start the server and hand it our pairing code. The app lets only the adb shell do this.
        log("Starting DirSync on the phone…")
        component = f"{APP_ID}/.SyncService"
        _adb(adb, serial, "shell", "am", "start-foreground-service", "-n", component,
             "--es", "token", cfg.token, "--ez", "auto", "true")
        remote = _retry(attempt, 4)
        if remote is None:
            # Android may refuse to start a service from the background; an activity may.
            _adb(adb, serial, "shell", "am", "start", "-n", f"{APP_ID}/.StartActivity", "--es", "token", cfg.token)
            remote = _retry(attempt, 8)
        if remote is None:
            if APP_ID not in _adb(adb, serial, "shell", "pm", "path", APP_ID).stdout:
                raise SyncError("The DirSync app is not installed on the phone. Install DirSync.apk first.")
            raise SyncError("Could not start DirSync on the phone. Unlock the phone, open DirSync once, and try again.")
    return _check_storage(remote, adb, serial, cfg, log)


def _retry(fn, seconds: float):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        r = fn()
        if r is not None:
            return r
        time.sleep(0.4)
    return None


def _check_storage(remote: Remote, adb: str | None, serial: str | None, cfg: Config, log) -> Remote:
    if remote.info.get("storage", True):
        return remote
    if adb:
        # Grant "All files access" over adb, the same switch as in Settings.
        _adb(adb, serial, "shell", "appops", "set", "--uid", APP_ID, "MANAGE_EXTERNAL_STORAGE", "allow")
        remote.close()
        remote = Remote("127.0.0.1", cfg.port, cfg.token)
        if remote.info.get("storage", True):
            log("Gave DirSync all-files access on the phone.")
            return remote
    remote.close()
    raise SyncError("DirSync on the phone has no file access. Open the app and tap 'Allow all-files access'.")


# ----------------------------------------------------------------------------- sync planning

Stat = tuple[int, int]  # (size, mtime ms)


def excluded(rel: str, patterns: list[str]) -> bool:
    parts = rel.split("/")
    for pat in patterns:
        if fnmatch.fnmatchcase(rel, pat) or any(fnmatch.fnmatchcase(p, pat) for p in parts):
            return True
    return False


def scan_local(root: Path, patterns: list[str]) -> dict[str, Stat]:
    files: dict[str, Stat] = {}
    for dirpath, dirnames, filenames in os.walk(root):
        reldir = os.path.relpath(dirpath, root).replace(os.sep, "/")
        reldir = "" if reldir == "." else reldir + "/"
        dirnames[:] = [d for d in dirnames if not excluded(reldir + d, patterns)]
        for name in filenames:
            rel = reldir + name
            if excluded(rel, patterns):
                continue
            try:
                st = os.lstat(os.path.join(dirpath, name))
            except OSError:
                continue
            if stat.S_ISREG(st.st_mode):  # skips symlinks, sockets, etc.
                files[rel] = (st.st_size, st.st_mtime_ns // 1_000_000)
    return files


def same(a: Stat | None, b: Stat | None) -> bool:
    return a is not None and b is not None and a[0] == b[0] and abs(a[1] - b[1]) <= MTIME_SLACK_MS


@dataclass
class Action:
    kind: str  # push | pull | del_local | del_phone | conflict | record | forget | keep
    rel: str
    winner: str = ""  # for conflict: "pc" or "phone"
    note: str = ""


def plan(mode: str, deletes: bool, local: dict[str, Stat], phone: dict[str, Stat],
         state: dict[str, dict]) -> list[Action]:
    """Decides what to do with every file. `state` holds both sides' stats from the last sync."""
    actions: list[Action] = []
    for rel in sorted(set(local) | set(phone) | set(state)):
        l, r = local.get(rel), phone.get(rel)
        s = state.get(rel)
        sl = tuple(s["l"]) if s and s.get("l") else None
        sr = tuple(s["r"]) if s and s.get("r") else None
        l_changed, r_changed = l != sl, r != sr

        if mode == "two-way":
            if l and r:
                if s is None or (l_changed and r_changed):
                    actions.append(Action("record", rel) if same(l, r) else
                                   Action("conflict", rel, winner="pc" if l[1] >= r[1] else "phone"))
                elif l_changed:
                    actions.append(Action("push", rel))
                elif r_changed:
                    actions.append(Action("pull", rel))
            elif l:
                if s and sr and not l_changed and deletes:
                    actions.append(Action("del_local", rel))
                else:
                    actions.append(Action("push", rel))
            elif r:
                if s and sl and not r_changed and deletes:
                    actions.append(Action("del_phone", rel))
                else:
                    actions.append(Action("pull", rel))
            elif s:
                actions.append(Action("forget", rel))
            continue

        # One-way: the source wins; the destination only loses files that the source deleted.
        to_pc = mode == "phone-to-pc"
        src, dst = (r, l) if to_pc else (l, r)
        s_src, s_dst = (sr, sl) if to_pc else (sl, sr)
        src_changed, dst_changed = (r_changed, l_changed) if to_pc else (l_changed, r_changed)
        copy = "pull" if to_pc else "push"
        if src:
            if dst is None:
                actions.append(Action(copy, rel))
            elif s is None:
                actions.append(Action("record", rel) if same(src, dst) else
                               Action("conflict", rel, winner="phone" if to_pc else "pc"))
            elif src_changed:
                actions.append(Action(copy, rel) if not dst_changed or same(src, dst) else
                               Action("conflict", rel, winner="phone" if to_pc else "pc"))
            elif dst_changed:
                actions.append(Action("keep", rel, note="changed on the destination; not overwritten"))
        elif dst and s and s_src:
            if deletes and not dst_changed:
                actions.append(Action("del_local" if to_pc else "del_phone", rel))
            else:
                actions.append(Action("forget", rel))
        elif s:
            actions.append(Action("forget", rel))
    return actions


def conflict_name(rel: str, side: str, when: float) -> str:
    head, _, name = rel.rpartition("/")
    stem, dot, ext = name.rpartition(".")
    if not stem:  # no extension, or a dotfile
        stem, dot, ext = name, "", ""
    tag = time.strftime("%Y-%m-%d %H%M%S", time.localtime(when))
    new = f"{stem} (conflict {side} {tag}){dot}{ext}"
    return f"{head}/{new}" if head else new


# ----------------------------------------------------------------------------- sync execution


@dataclass
class Result:
    pushed: int = 0
    pulled: int = 0
    deleted_pc: int = 0
    deleted_phone: int = 0
    conflicts: int = 0
    errors: int = 0
    bytes: int = 0
    seconds: float = 0.0
    dry_run: bool = False

    def summary(self) -> str:
        parts = []
        if self.pulled: parts.append(f"{self.pulled} to PC")
        if self.pushed: parts.append(f"{self.pushed} to phone")
        if self.deleted_pc: parts.append(f"{self.deleted_pc} trashed on PC")
        if self.deleted_phone: parts.append(f"{self.deleted_phone} trashed on phone")
        if self.conflicts: parts.append(f"{self.conflicts} conflicts (both copies kept)")
        if self.errors: parts.append(f"{self.errors} errors")
        if not parts:
            return "Already in sync."
        if self.dry_run:
            return "Would do: " + ", ".join(parts) + ". Nothing was changed (dry run)."
        speed = f", {human(self.bytes / self.seconds)}/s" if self.bytes and self.seconds > 0.2 else ""
        return ", ".join(parts) + f" — {human(self.bytes)} in {self.seconds:.1f}s{speed}"


def human(n: float) -> str:
    for unit in ("B", "KB", "MB", "GB"):
        if n < 1024 or unit == "GB":
            return f"{n:.0f} {unit}" if unit == "B" else f"{n:.1f} {unit}"
        n /= 1024
    return str(n)


def state_path(pair: Pair) -> Path:
    return STATE_DIR / f"{pair.name}.json"


def load_state(pair: Pair) -> dict[str, dict]:
    p = state_path(pair)
    if not p.exists():
        return {}
    data = json.loads(p.read_text())
    # State from a pair that pointed somewhere else is meaningless.
    if data.get("phone") != pair.phone or data.get("local") != str(pair.local_path):
        return {}
    return data.get("files", {})


def save_state(pair: Pair, files: dict[str, dict]) -> None:
    STATE_DIR.mkdir(parents=True, exist_ok=True)
    _atomic_write(state_path(pair), json.dumps({"phone": pair.phone, "local": str(pair.local_path), "files": files}))


def sync_pair(remote: Remote, pair: Pair, dry_run: bool = False, force: bool = False,
              log: Callable[[str], None] = print, on_bytes: Callable[[int], None] = lambda n: None,
              on_plan: Callable[[int, int], None] = lambda files, size: None) -> Result:
    """Syncs one folder pair. Raises SyncError before changing anything if it looks unsafe."""
    started = time.monotonic()
    res = Result(dry_run=dry_run)
    root = pair.local_path
    patterns = DEFAULT_EXCLUDES + list(pair.exclude)
    state = load_state(pair)

    _, phone = remote.list(pair.phone)
    phone = {k: v for k, v in phone.items() if not excluded(k, patterns)}
    local = scan_local(root, patterns) if root.is_dir() else {}

    actions = plan(pair.mode, pair.deletes, local, phone, state)
    deletions = sum(a.kind in ("del_local", "del_phone") for a in actions)

    # Safety: a missing or emptied side usually means an unmounted card, not "delete everything".
    if deletions and not force:
        if not phone:
            raise SyncError(f"[{pair.name}] The phone folder '{pair.phone}' is missing or empty, but it held "
                            f"files at the last sync. Nothing was changed. If this is intended, sync with --force.")
        if not local:
            raise SyncError(f"[{pair.name}] The folder '{root}' is missing or empty, but it held files at the "
                            f"last sync. Nothing was changed. If this is intended, sync with --force.")
    if deletions > 20 and deletions > len(state) // 2 and not force:
        raise SyncError(f"[{pair.name}] This sync would delete {deletions} of {len(state)} files. Nothing was "
                        f"changed. Check the folders; if this is intended, sync with --force.")

    work = [a for a in actions if a.kind not in ("record", "forget")]
    size = sum((phone.get(a.rel) or (0, 0))[0] if a.kind == "pull" or (a.kind == "conflict" and a.winner == "phone")
               else (local.get(a.rel) or (0, 0))[0] if a.kind in ("push", "conflict") else 0 for a in work)
    on_plan(len(work), size)

    stamp = time.strftime("%Y-%m-%d_%H%M%S")
    ppath = lambda rel: f"{pair.phone}/{rel}"
    lpath = lambda rel: root / rel
    counted = lambda n: (setattr(res, "bytes", res.bytes + n), on_bytes(n))

    def lstat(rel: str) -> Stat:
        st = os.stat(lpath(rel))
        return st.st_size, st.st_mtime_ns // 1_000_000

    def push(rel: str) -> None:
        size, mt, phone_mt = remote.put(ppath(rel), lpath(rel), counted)
        state[rel] = {"l": [size, mt], "r": [size, phone_mt]}
        res.pushed += 1

    def pull(rel: str) -> None:
        size, mt = remote.get(ppath(rel), lpath(rel), counted)
        state[rel] = {"l": list(lstat(rel)), "r": [size, mt]}
        res.pulled += 1

    def trash_local(rel: str) -> None:
        dst = root / TRASH / stamp / rel
        dst.parent.mkdir(parents=True, exist_ok=True)
        os.replace(lpath(rel), dst)
        d = lpath(rel).parent
        while d != root:
            try:
                d.rmdir()
            except OSError:
                break
            d = d.parent

    trash_marked = False

    def trash_phone(rel: str) -> None:
        nonlocal trash_marked
        if not trash_marked:  # keep the gallery from showing the trash
            remote._send({"op": "put", "path": f"{pair.phone}/{TRASH}/.nomedia", "size": 0})
            remote._recv(check=False)
            trash_marked = True
        remote.move(ppath(rel), f"{pair.phone}/{TRASH}/{stamp}/{rel}")
        parts = rel.split("/")[:-1]
        while parts and remote.rmdir(ppath("/".join(parts))):
            parts.pop()

    arrow = {"push": "→ phone", "pull": "→ PC   ", "del_local": "✗ PC   ", "del_phone": "✗ phone",
             "conflict": "⚠ both ", "keep": "· kept "}
    done = 0
    try:
        for a in actions:
            if a.kind == "record":
                if not dry_run:
                    state[a.rel] = {"l": list(local[a.rel]), "r": list(phone[a.rel])}
                continue
            if a.kind == "forget":
                if not dry_run:
                    state.pop(a.rel, None)
                continue
            detail = f"  ({a.note})" if a.note else ""
            if a.kind == "conflict":
                detail = f"  (kept both; the {a.winner} copy wins the name)"
            log(f"{arrow[a.kind]}  {a.rel}{detail}")
            if dry_run:
                counter = {"push": "pushed", "pull": "pulled", "del_local": "deleted_pc",
                           "del_phone": "deleted_phone", "conflict": "conflicts"}.get(a.kind)
                if counter:
                    setattr(res, counter, getattr(res, counter) + 1)
                continue
            if a.kind == "keep":
                continue
            try:
                if a.kind == "push":
                    push(a.rel)
                elif a.kind == "pull":
                    pull(a.rel)
                elif a.kind == "del_local":
                    trash_local(a.rel)
                    state.pop(a.rel, None)
                    res.deleted_pc += 1
                elif a.kind == "del_phone":
                    trash_phone(a.rel)
                    state.pop(a.rel, None)
                    res.deleted_phone += 1
                elif a.kind == "conflict":
                    loser = "phone" if a.winner == "pc" else "pc"
                    loser_name = conflict_name(a.rel, loser, time.time())
                    if loser == "pc":
                        os.replace(lpath(a.rel), lpath(loser_name))
                        pull(a.rel)
                        if pair.mode == "two-way":
                            push(loser_name)
                    else:
                        remote.move(ppath(a.rel), ppath(loser_name))
                        push(a.rel)
                        if pair.mode == "two-way":
                            pull(loser_name)
                    res.conflicts += 1
                done += 1
                if done % 50 == 0:
                    save_state(pair, state)
            except (ConnectionError, socket.timeout, BrokenPipeError):
                raise
            except OSError as e:
                res.errors += 1
                log(f"  ! {a.rel}: {e.strerror or e}")
    finally:
        if not dry_run:
            save_state(pair, state)
        res.seconds = time.monotonic() - started
    return res


# ----------------------------------------------------------------------------- command line


def cmd_add(cfg: Config, a) -> None:
    if any(p.name == a.name for p in cfg.pairs):
        raise SyncError(f"A pair called '{a.name}' already exists.")
    local = Path(a.local).expanduser().resolve()
    deletes = a.deletes if a.deletes is not None else a.mode == "two-way"
    pair = Pair(a.name, clean_phone_path(a.phone), str(local), a.mode, deletes, a.exclude or [])
    for other in cfg.pairs:
        o = other.local_path.resolve()
        if o == local or o in local.parents or local in o.parents:
            print(f"Note: this folder overlaps pair '{other.name}' ({o}); its files will be synced by both.")
    cfg.pairs.append(pair)
    cfg.save()
    print(f"Added '{pair.name}': phone:{pair.phone}  {arrow_for(pair.mode)}  {pair.local}"
          f"  (deletions {'passed on' if deletes else 'not passed on'})")


def arrow_for(mode: str) -> str:
    return {"two-way": "⇄", "phone-to-pc": "→", "pc-to-phone": "←"}[mode]


def cmd_list(cfg: Config, a) -> None:
    if not cfg.pairs:
        print("No folder pairs yet. Add one: dirsync add NAME PHONE_FOLDER LOCAL_FOLDER")
    for p in cfg.pairs:
        extra = "" if p.deletes else "  [deletions not passed on]"
        if p.exclude:
            extra += f"  [exclude: {', '.join(p.exclude)}]"
        print(f"{p.name:15} phone:{p.phone}  {arrow_for(p.mode)}  {p.local}{extra}")
    print(f"\nConnection: {'Wi-Fi ' + cfg.wifi if cfg.wifi else 'USB'}, port {cfg.port}")


def cmd_remove(cfg: Config, a) -> None:
    pair = cfg.pair(a.name)
    cfg.pairs.remove(pair)
    cfg.save()
    state_path(pair).unlink(missing_ok=True)
    print(f"Removed '{a.name}'. No files were deleted.")


@contextlib.contextmanager
def sync_lock():
    """Only one sync at a time (the window and `dirsync watch` may both be running)."""
    STATE_DIR.mkdir(parents=True, exist_ok=True)
    f = open(STATE_DIR / "sync.lock", "w")
    try:
        fcntl.flock(f, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        f.close()
        raise SyncError("Another DirSync sync is already running.")
    try:
        yield
    finally:
        f.close()


def run_sync(cfg: Config, names: list[str], dry_run: bool, force: bool, log=print) -> bool:
    with sync_lock():
        return _run_sync(cfg, names, dry_run, force, log)


def _run_sync(cfg: Config, names: list[str], dry_run: bool, force: bool, log=print) -> bool:
    pairs = [cfg.pair(n) for n in names] if names else cfg.pairs
    if not pairs:
        raise SyncError("No folder pairs yet. Add one: dirsync add NAME PHONE_FOLDER LOCAL_FOLDER")
    remote = connect(cfg, log)
    ok = True
    try:
        log(f"Connected to {remote.info.get('device', 'phone')}.")
        for p in pairs:
            log(f"\n[{p.name}] phone:{p.phone} {arrow_for(p.mode)} {p.local}" + ("  (dry run)" if dry_run else ""))
            try:
                res = sync_pair(remote, p, dry_run=dry_run, force=force, log=log)
                log(res.summary())
                ok &= res.errors == 0
            except SyncError as e:
                log(str(e))
                ok = False
    finally:
        remote.close()
    return ok


def cmd_sync(cfg: Config, a) -> None:
    if not run_sync(cfg, a.names, a.dry_run, a.force):
        sys.exit(1)


def cmd_ls(cfg: Config, a) -> None:
    remote = connect(cfg)
    try:
        path = clean_phone_path(a.path) if a.path else ""
        exists, entries = remote.dirs(path)
        if not exists:
            raise SyncError(f"No folder '{path}' on the phone.")
        for name, is_dir, size, _ in entries:
            print(f"{name}/" if is_dir else f"{name}  ({human(size)})")
    finally:
        remote.close()


def cmd_config(cfg: Config, a) -> None:
    if a.token:
        cfg.token = a.token.strip()
    if a.wifi:
        cfg.wifi = a.wifi
    if a.usb:
        cfg.wifi = None
    if a.serial is not None:
        cfg.serial = a.serial or None
    if a.port:
        cfg.port = a.port
    cfg.save()
    print(f"Connection: {'Wi-Fi ' + cfg.wifi if cfg.wifi else 'USB'}")
    print(f"Port:       {cfg.port}")
    print(f"Phone:      {cfg.serial or '(the one plugged in)'}")
    print(f"Pairing code: {cfg.token}")
    print(f"Config: {CONFIG_DIR / 'config.json'}")


def cmd_status(cfg: Config, a) -> None:
    remote = connect(cfg)
    print(f"Connected to {remote.info.get('device')} (protocol {remote.info.get('v')}).")
    remote.close()


def cmd_watch(cfg: Config, a) -> None:
    """Syncs when the phone appears, then every --interval minutes while it stays connected."""
    print(f"Watching for the phone ({'Wi-Fi' if cfg.wifi else 'USB'}). Ctrl+C to stop.")
    was_connected, last = False, 0.0
    while True:
        cfg = Config.load()  # pick up pairs added meanwhile
        now_connected = phone_connected(cfg)
        due = now_connected and (not was_connected or time.monotonic() - last >= a.interval * 60)
        if due and cfg.pairs:
            print(time.strftime("\n%H:%M:%S ") + "Syncing…", flush=True)
            try:
                run_sync(cfg, [], dry_run=False, force=False)
            except SyncError as e:
                print(e)
            except OSError as e:
                print(f"Connection lost: {e}")
            last = time.monotonic()
            sys.stdout.flush()
        was_connected = now_connected
        time.sleep(3)


def cmd_gui(cfg: Config, a) -> None:
    here = Path(__file__).resolve().parent
    sys.path.insert(0, str(here))
    try:
        import dirsync_gui
    except ImportError as e:
        raise SyncError(f"The window needs PySide6 ({e}). Start it with {here / 'run.sh'}")
    dirsync_gui.main()


def main(argv: list[str] | None = None) -> None:
    ap = argparse.ArgumentParser(prog="dirsync", description="Keep phone folders in sync with this computer.")
    sub = ap.add_subparsers(dest="cmd", required=True)

    p = sub.add_parser("add", help="add a folder pair")
    p.add_argument("name", help="a short name, e.g. photos")
    p.add_argument("phone", help="folder on the phone, e.g. DCIM/Camera")
    p.add_argument("local", help="folder on this computer")
    p.add_argument("--mode", choices=MODES, default="two-way",
                   help="two-way (default), phone-to-pc (backup), or pc-to-phone")
    p.add_argument("--deletes", dest="deletes", action="store_true", default=None,
                   help="pass deletions on (default for two-way)")
    p.add_argument("--no-deletes", dest="deletes", action="store_false",
                   help="never delete on the other side (default for one-way)")
    p.add_argument("--exclude", action="append", metavar="PATTERN", help="skip matching files/folders (repeatable)")
    p.set_defaults(fn=cmd_add)

    p = sub.add_parser("remove", help="remove a folder pair (files are kept)")
    p.add_argument("name")
    p.set_defaults(fn=cmd_remove)

    sub.add_parser("list", help="show folder pairs").set_defaults(fn=cmd_list)

    p = sub.add_parser("sync", help="sync now")
    p.add_argument("names", nargs="*", help="pairs to sync (default: all)")
    p.add_argument("-n", "--dry-run", action="store_true", help="only show what would happen")
    p.add_argument("--force", action="store_true", help="go ahead even if many files would be deleted")
    p.set_defaults(fn=cmd_sync)

    p = sub.add_parser("ls", help="list a folder on the phone")
    p.add_argument("path", nargs="?", default="")
    p.set_defaults(fn=cmd_ls)

    p = sub.add_parser("watch", help="sync whenever the phone is connected")
    p.add_argument("--interval", type=float, default=15, help="minutes between syncs while connected (default 15)")
    p.set_defaults(fn=cmd_watch)

    p = sub.add_parser("config", help="show or change connection settings")
    p.add_argument("--wifi", metavar="PHONE_IP", help="connect over Wi-Fi to this address")
    p.add_argument("--usb", action="store_true", help="connect over USB (default)")
    p.add_argument("--token", help="the pairing code shown in the app (needed for Wi-Fi only)")
    p.add_argument("--serial", help="which phone to use if several are plugged in ('' to clear)")
    p.add_argument("--port", type=int, help=f"local port (default {PORT})")
    p.set_defaults(fn=cmd_config)

    sub.add_parser("status", help="check the connection to the phone").set_defaults(fn=cmd_status)
    sub.add_parser("gui", help="open the window").set_defaults(fn=cmd_gui)

    a = ap.parse_args(argv)
    try:
        a.fn(Config.load(), a)
    except SyncError as e:
        print(e, file=sys.stderr)
        sys.exit(1)
    except KeyboardInterrupt:
        print("\nStopped. The next sync carries on where this one stopped.", file=sys.stderr)
        sys.exit(130)
    except (ConnectionError, socket.timeout, BrokenPipeError) as e:
        print(f"Lost the connection to the phone: {e}", file=sys.stderr)
        sys.exit(1)


if __name__ == "__main__":
    main()
