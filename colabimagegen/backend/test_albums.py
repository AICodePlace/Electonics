"""Tests for gallery albums (synthetic data). Run: python3 -m unittest backend/test_albums.py"""
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import albums  # noqa: E402


class AlbumsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.path = os.path.join(self.tmp.name, "albums.json")
        self.al = albums.Albums(self.path)

    def tearDown(self):
        self.tmp.cleanup()

    def test_create_add_remove_persist(self):
        a = self.al.create("  Beach   days ")
        self.assertEqual(a["name"], "Beach days")
        self.al.change(a["id"], add=["a.png", "b.mp4", "a.png"])
        self.al.change(a["id"], remove=["a.png"], add=["c.png"])
        again = albums.Albums(self.path)
        self.assertEqual(again.get(a["id"])["items"], ["b.mp4", "c.png"])
        self.assertEqual(again.listing()[0]["count"], 2)
        self.assertEqual(again.listing()[0]["cover"], "c.png")

    def test_names_unique_and_required(self):
        a = self.al.create("Kate")
        with self.assertRaises(ValueError):
            self.al.create("kate")
        with self.assertRaises(ValueError):
            self.al.create("   ")
        self.al.rename(a["id"], "KATE")  # its own name in another case is fine
        b = self.al.create("Other")
        with self.assertRaises(ValueError):
            self.al.rename(b["id"], "kate")

    def test_forget_and_membership(self):
        a = self.al.create("A")
        b = self.al.create("B")
        self.al.change(a["id"], add=["x.png", "y.png"])
        self.al.change(b["id"], add=["x.png"])
        self.assertEqual(sorted(self.al.of("x.png")), sorted([a["id"], b["id"]]))
        self.assertEqual(self.al.in_any(), {"x.png", "y.png"})
        self.al.forget("x.png")
        self.assertEqual(self.al.members(a["id"]), {"y.png"})
        self.assertEqual(self.al.members(b["id"]), set())

    def test_delete_and_unknown(self):
        a = self.al.create("A")
        self.al.delete(a["id"])
        self.assertEqual(self.al.listing(), [])
        with self.assertRaises(LookupError):
            self.al.change("nope", add=["a.png"])


if __name__ == "__main__":
    unittest.main()
