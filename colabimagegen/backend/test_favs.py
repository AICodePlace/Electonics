"""Tests for favourites and prompt search (synthetic data). Run: python3 -m unittest backend/test_favs.py"""
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import favs  # noqa: E402


class FavsFile(unittest.TestCase):
    def test_set_and_persist(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "favorites.json")
            f = favs.Favs(path)
            self.assertEqual(f.get(), set())
            f.set("a.png", True)
            f.set("b.mp4", True)
            f.set("a.png", False)
            self.assertEqual(favs.Favs(path).get(), {"b.mp4"})
            f.discard("b.mp4")
            self.assertEqual(favs.Favs(path).get(), set())

    def test_broken_file_is_empty(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "favorites.json")
            open(path, "w").write("{not json")
            self.assertEqual(favs.Favs(path).get(), set())


class Matches(unittest.TestCase):
    def test_case_insensitive_words(self):
        meta = {"prompt": "A Red Car on a Beach at sunset"}
        self.assertTrue(favs.matches(meta, "red beach"))
        self.assertFalse(favs.matches(meta, "red mountain"))
        self.assertTrue(favs.matches(meta, ""))

    def test_literal_and_missing(self):
        self.assertTrue(favs.matches({"prompt": "x a.b( y"}, "a.b("))
        self.assertFalse(favs.matches({}, "car"))
        self.assertFalse(favs.matches({"prompt": None}, "car"))


if __name__ == "__main__":
    unittest.main()
