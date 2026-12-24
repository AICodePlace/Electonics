import os
import tempfile
import unittest
from pathlib import Path

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402


class CatchAll(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.old = app.ALBUMS
        app.ALBUMS = type(self.old)(Path(self.tmp.name) / "albums.json")

    def tearDown(self):
        app.ALBUMS = self.old
        self.tmp.cleanup()

    def test_names(self):
        for n in ("Mix", "mixed", "Agent", " misc. ", "Unsorted"):
            self.assertTrue(app.is_catch_all(n), n)
        for n in ("Beach", "Mix tapes", "Agent Smith"):
            self.assertFalse(app.is_catch_all(n), n)

    def test_untidy(self):
        mix = app.ALBUMS.create("Mix")["id"]
        app.ALBUMS.change(mix, add=["a.png", "b.png"])
        keep = app.ALBUMS.create("Beach")["id"]
        app.ALBUMS.change(keep, add=["a.png"])
        self.assertEqual(app.untidy(["a.png"]), {"Mix": 1})
        self.assertEqual(app.ALBUMS.get(mix)["items"], ["b.png"])
        self.assertEqual(app.ALBUMS.get(keep)["items"], ["a.png"])
        self.assertEqual(app.untidy(["b.png"]), {"Mix": 1})
        self.assertFalse(any(a["id"] == mix for a in app.ALBUMS.listing()))  # emptied: gone

    def test_agent_album(self):
        self.assertEqual(app.agent_album({"album": "Beach day"}), "")  # the agent made the name up
        self.assertEqual(app.agent_album({"album": "Beach day"}, "make 10 pictures into Beach Day"), "Beach day")
        self.assertEqual(app.agent_album({"album": "Mix"}, "put them in mix"), "")
        self.assertEqual(app.agent_album({}, "anything"), "")


if __name__ == "__main__":
    unittest.main()
