"""Tests for the Ubuntu side.

Planning tests are pure. The sync tests run the real phone server (the Android app's Kotlin
code, on the JVM) as a fake phone whose storage is a temporary folder. Build it first:

    cd dirsync/android && ./gradlew :core:installDist
    cd ../ubuntu && python3 -m unittest discover -s tests -v
"""

import os
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
import dirsync  # noqa: E402
from dirsync import Pair, plan  # noqa: E402

SERVER = HERE.parent.parent / "android" / "core" / "build" / "install" / "core" / "bin" / "core"
TOKEN = "0123456789abcdef0123456789abcdef"


class PlanTest(unittest.TestCase):
    def kinds(self, mode, local, phone, state, deletes=True):
        return {a.rel: a.kind for a in plan(mode, deletes, local, phone, state)}

    def test_two_way_first_sync(self):
        k = self.kinds("two-way", {"a": (1, 1000), "same": (5, 10_000)}, {"b": (2, 2000), "same": (5, 11_000)}, {})
        self.assertEqual(k, {"a": "push", "b": "pull", "same": "record"})

    def test_two_way_changes_and_deletes(self):
        state = {f: {"l": [1, 1000], "r": [1, 5000]} for f in "abcde"}
        local = {"a": (2, 3000), "b": (1, 1000), "c": (1, 1000), "e": (9, 9000)}
        phone = {"a": (1, 5000), "b": (3, 7000), "d": (1, 5000), "e": (8, 9500)}
        k = self.kinds("two-way", local, phone, state)
        self.assertEqual(k, {"a": "push", "b": "pull", "c": "del_local", "d": "del_phone", "e": "conflict"})

    def test_modified_beats_deleted(self):
        state = {"a": {"l": [1, 1000], "r": [1, 1000]}}
        self.assertEqual(self.kinds("two-way", {"a": (2, 2000)}, {}, state), {"a": "push"})

    def test_backup_never_deletes_by_default(self):
        state = {"a": {"l": [1, 1000], "r": [1, 1000]}}
        self.assertEqual(self.kinds("phone-to-pc", {"a": (1, 1000)}, {}, state, deletes=False), {"a": "forget"})
        self.assertEqual(self.kinds("phone-to-pc", {"a": (1, 1000)}, {}, state, deletes=True), {"a": "del_local"})

    def test_one_way_keeps_destination_edits(self):
        state = {"a": {"l": [1, 1000], "r": [1, 1000]}}
        self.assertEqual(self.kinds("pc-to-phone", {"a": (1, 1000)}, {"a": (5, 9000)}, state), {"a": "keep"})
        self.assertEqual(self.kinds("pc-to-phone", {"a": (2, 2000)}, {"a": (1, 1000)}, state), {"a": "push"})

    def test_excludes(self):
        pats = dirsync.DEFAULT_EXCLUDES + ["*.tmp", "node_modules"]
        for rel in [".dirsync-trash/x/a.jpg", "sub/.a.jpg.dirsync-part", ".trashed-123-a.jpg", "x.tmp", "p/node_modules/m.js"]:
            self.assertTrue(dirsync.excluded(rel, pats), rel)
        self.assertFalse(dirsync.excluded("sub/photo.jpg", pats))

    def test_conflict_name(self):
        n = dirsync.conflict_name("a/b/photo.jpg", "phone", 0)
        self.assertTrue(n.startswith("a/b/photo (conflict phone ") and n.endswith(").jpg"), n)
        self.assertTrue(dirsync.conflict_name("Makefile", "pc", 0).startswith("Makefile (conflict pc "))

    def test_clean_phone_path(self):
        self.assertEqual(dirsync.clean_phone_path("/sdcard/DCIM/Camera/"), "DCIM/Camera")
        self.assertEqual(dirsync.clean_phone_path("/storage/emulated/0/Music"), "Music")
        with self.assertRaises(dirsync.SyncError):
            dirsync.clean_phone_path("../etc")


def free_port() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


@unittest.skipUnless(SERVER.exists(), "build the fake phone first: ./gradlew :core:installDist")
class SyncTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = Path(tempfile.mkdtemp())
        cls.storage = cls.tmp / "phone"
        cls.storage.mkdir()
        cls.port = free_port()
        cls.proc = subprocess.Popen([str(SERVER), str(cls.storage), TOKEN, str(cls.port)],
                                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        end = time.time() + 30
        while time.time() < end:
            try:
                socket.create_connection(("127.0.0.1", cls.port), timeout=1).close()
                break
            except OSError:
                time.sleep(0.2)
        dirsync.STATE_DIR = cls.tmp / "state"

    @classmethod
    def tearDownClass(cls):
        cls.proc.terminate()
        cls.proc.wait()
        shutil.rmtree(cls.tmp)

    def setUp(self):
        self.remote = dirsync.Remote("127.0.0.1", self.port, TOKEN)
        self.name = self.id().rsplit(".", 1)[-1]
        self.phone = self.storage / "Sync" / self.name
        self.local = self.tmp / "pc" / self.name
        self.phone.mkdir(parents=True)
        self.local.mkdir(parents=True)
        self.log = []

    def tearDown(self):
        self.remote.close()

    def pair(self, mode="two-way", deletes=True):
        return Pair(self.name, f"Sync/{self.name}", str(self.local), mode, deletes)

    def sync(self, pair=None, **kw):
        return dirsync.sync_pair(self.remote, pair or self.pair(), log=self.log.append, **kw)

    @staticmethod
    def write(p: Path, text: str, mtime: float | None = None):
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(text)
        if mtime:
            os.utime(p, (mtime, mtime))

    @staticmethod
    def tree(root: Path) -> dict:
        return {str(p.relative_to(root)): p.read_text() for p in sorted(root.rglob("*"))
                if p.is_file() and dirsync.TRASH not in p.parts}

    def test_wrong_token_refused(self):
        with self.assertRaises(PermissionError):
            dirsync.Remote("127.0.0.1", self.port, "wrong")

    def test_two_way_round_trip(self):
        self.write(self.local / "pc.txt", "from pc")
        self.write(self.local / "deep/ä folder/note.md", "unicode path")
        self.write(self.phone / "phone.txt", "from phone")
        r = self.sync()
        self.assertEqual((r.pushed, r.pulled, r.errors), (2, 1, 0))
        self.assertEqual(self.tree(self.local), self.tree(self.phone))
        self.assertEqual(self.sync().summary(), "Already in sync.")

        # Edits on each side travel; deletions go to the trash on the other side.
        t = time.time() + 10
        self.write(self.phone / "pc.txt", "edited on phone", t)
        self.write(self.local / "phone.txt", "edited on pc!", t)
        r = self.sync()
        self.assertEqual((r.pushed, r.pulled), (1, 1))
        self.assertEqual((self.local / "pc.txt").read_text(), "edited on phone")
        self.assertEqual((self.phone / "phone.txt").read_text(), "edited on pc!")

        (self.local / "deep/ä folder/note.md").unlink()
        r = self.sync()
        self.assertEqual(r.deleted_phone, 1)
        self.assertFalse((self.phone / "deep").exists(), "emptied folders are removed")
        trashed = list((self.phone / dirsync.TRASH).rglob("note.md"))
        self.assertEqual(len(trashed), 1)
        self.assertTrue((self.phone / dirsync.TRASH / ".nomedia").exists())

        (self.phone / "pc.txt").unlink()
        self.assertEqual(self.sync().deleted_pc, 1)
        self.assertFalse((self.local / "pc.txt").exists())
        self.assertEqual(len(list((self.local / dirsync.TRASH).rglob("pc.txt"))), 1)
        self.assertEqual(self.tree(self.local), self.tree(self.phone))

    def test_conflict_keeps_both(self):
        self.write(self.local / "doc.txt", "base")
        self.sync()
        self.write(self.local / "doc.txt", "pc version", time.time() + 20)
        self.write(self.phone / "doc.txt", "phone version (older)", time.time() + 10)
        r = self.sync()
        self.assertEqual(r.conflicts, 1)
        self.assertEqual((self.local / "doc.txt").read_text(), "pc version")
        self.assertEqual((self.phone / "doc.txt").read_text(), "pc version")
        copies = [p for p in self.tree(self.local) if "conflict phone" in p]
        self.assertEqual(len(copies), 1)
        self.assertEqual(self.tree(self.local), self.tree(self.phone))
        self.assertEqual(self.sync().summary(), "Already in sync.")

    def test_backup_then_free_phone_space(self):
        self.write(self.phone / "IMG_1.jpg", "photo 1")
        self.write(self.phone / "IMG_2.jpg", "photo 2")
        p = self.pair("phone-to-pc", deletes=False)
        self.assertEqual(self.sync(p).pulled, 2)
        for f in self.phone.iterdir():
            f.unlink()
        r = self.sync(p)  # an emptied source is fine when deletions are not passed on
        self.assertEqual((r.deleted_pc, r.errors), (0, 0))
        self.assertEqual(sorted(self.tree(self.local)), ["IMG_1.jpg", "IMG_2.jpg"])
        self.write(self.phone / "IMG_3.jpg", "photo 3")
        self.assertEqual(self.sync(p).pulled, 1)

    def test_refuses_to_delete_everything(self):
        for i in range(5):
            self.write(self.local / f"f{i}.txt", str(i))
        self.sync()
        shutil.rmtree(self.local)  # e.g. a drive that is not mounted
        with self.assertRaises(dirsync.SyncError):
            self.sync()
        self.assertEqual(len(self.tree(self.phone)), 5, "nothing was deleted on the phone")
        self.assertEqual(self.sync(force=True).deleted_phone, 5)

    def test_big_file_and_mtime(self):
        data = os.urandom(20 * 1024 * 1024)
        (self.local / "big.bin").write_bytes(data)
        os.utime(self.local / "big.bin", (1_600_000_000, 1_600_000_000))
        r = self.sync()
        self.assertEqual((self.phone / "big.bin").read_bytes(), data)
        self.assertEqual(int((self.phone / "big.bin").stat().st_mtime), 1_600_000_000)
        print(f"\n  20 MB over loopback: {r.summary()}")

    def test_dry_run_changes_nothing(self):
        self.write(self.local / "a.txt", "a")
        self.sync(dry_run=True)
        self.assertEqual(self.tree(self.phone), {})
        self.assertTrue(any("a.txt" in line for line in self.log))
        self.assertFalse(dirsync.state_path(self.pair()).exists())


@unittest.skipUnless(SERVER.exists(), "build the fake phone first: ./gradlew :core:installDist")
class UsbConnectTest(unittest.TestCase):
    """connect() over 'USB', with a fake adb that starts the fake phone when asked to start the app."""

    def test_starts_app_and_hands_over_token(self):
        tmp = Path(tempfile.mkdtemp())
        port = free_port()
        storage = tmp / "phone"
        storage.mkdir()
        calls = tmp / "calls.log"
        fake = tmp / "bin" / "adb"
        fake.parent.mkdir()
        fake.write_text(f"""#!/bin/sh
echo "$@" >> {calls}
[ "$1" = "-s" ] && shift 2
case "$1 $3" in
  "devices "*) printf 'List of devices attached\\nFAKE123\\tdevice\\n' ;;
  "shell start-foreground-service")
    # The token follows --es token
    tok=$(echo "$@" | sed 's/.*--es token \\([0-9a-f]*\\).*/\\1/')
    nohup {SERVER} {storage} "$tok" {port} >/dev/null 2>&1 &
    echo $! > {tmp}/pid ;;
esac
exit 0
""")
        fake.chmod(0o755)
        old_path = os.environ["PATH"]
        os.environ["PATH"] = f"{fake.parent}:{old_path}"
        try:
            cfg = dirsync.Config(token=TOKEN, port=port)
            remote = dirsync.connect(cfg, log=lambda m: None)
            self.assertEqual(remote.info["device"], "dev-server")
            remote.close()
            log = calls.read_text()
            self.assertIn(f"-s FAKE123 forward tcp:{port} tcp:{dirsync.PORT}", log)
            self.assertIn(f"--es token {TOKEN} --ez auto true", log)
        finally:
            os.environ["PATH"] = old_path
            if (tmp / "pid").exists():
                subprocess.run(["kill", (tmp / "pid").read_text().strip()])
            shutil.rmtree(tmp, ignore_errors=True)

    def test_no_phone(self):
        tmp = Path(tempfile.mkdtemp())
        fake = tmp / "adb"
        fake.write_text("#!/bin/sh\nprintf 'List of devices attached\\nX\\tunauthorized\\n'\n")
        fake.chmod(0o755)
        old_path = os.environ["PATH"]
        os.environ["PATH"] = f"{tmp}:{old_path}"
        try:
            with self.assertRaisesRegex(dirsync.SyncError, "allow USB debugging"):
                dirsync.connect(dirsync.Config(token=TOKEN), log=lambda m: None)
        finally:
            os.environ["PATH"] = old_path
            shutil.rmtree(tmp)


if __name__ == "__main__":
    unittest.main()
