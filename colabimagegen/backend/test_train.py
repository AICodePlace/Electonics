"""Tests for LoRA training jobs (synthetic pictures only). Run: python3 -m unittest backend/test_train.py"""
import io
import os
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from PIL import Image  # noqa: E402
import train  # noqa: E402


def png(w=600, h=400):
    b = io.BytesIO()
    Image.new("RGB", (w, h), (120, 30, 30)).save(b, "PNG")
    return b.getvalue()


class StoreTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.s = train.Store(Path(self.tmp.name))
        self.j = self.s.create({"name": "red-latex", "trigger": "r3dl4tex", "caption": "a woman of 30 in red latex",
                                "model": "lustify-v9"}, set())

    def tearDown(self):
        self.tmp.cleanup()

    def test_defaults_and_validation(self):
        self.assertEqual((self.j["strength"], self.j["rank"], self.j["resolution"], self.j["category"]),
                         ("normal", 16, 1024, "sex"))
        for bad in ({"name": "bad name!"}, {"trigger": "two words"}, {"rank": 64}, {"strength": "max"}):
            with self.assertRaises(ValueError):
                self.s.update(dict(self.j), bad, set())
        with self.assertRaises(ValueError):
            self.s.create({"name": "taken", "trigger": "abc", "model": "m"}, {"taken"})

    def test_images_and_captions(self):
        a = self.s.add_image(self.j, png())
        b = self.s.add_image(self.j, png(900, 1400))
        self.assertEqual([a, b], ["img_001.jpg", "img_002.jpg"])
        with self.assertRaises(ValueError):
            self.s.add_image(self.j, b"not a picture")
        with self.assertRaises(ValueError):
            self.s.add_image(self.j, png(100, 100))
        self.s.update(self.j, {"captions": {b: "r3dl4tex, close-up of the latex", "nope.jpg": "x"}}, set())
        self.assertEqual(train.caption_for(self.j, a), "r3dl4tex, a woman of 30 in red latex")
        self.assertEqual(train.caption_for(self.j, b), "r3dl4tex, close-up of the latex")
        z = zipfile.ZipFile(self.s.zip(self.j))
        self.assertEqual(sorted(z.namelist()), ["img_001.jpg", "img_001.txt", "img_002.jpg", "img_002.txt"])
        self.assertEqual(z.read("img_002.txt").decode(), "r3dl4tex, close-up of the latex")
        self.s.remove_image(self.j, b)
        self.assertEqual(self.j["images"], [a])
        self.assertNotIn(b, self.j["captions"])

    def test_steps_and_signature(self):
        self.assertEqual(train.steps_for("normal", 5), 1500)
        self.assertEqual(train.steps_for("normal", 25), 2500)
        self.assertEqual(train.steps_for("quick", 100), 1500)
        sig = train.sign("k" * 20, "red-latex")
        self.assertTrue(train.check_sig("k" * 20, "red-latex", sig))
        self.assertFalse(train.check_sig("k" * 20, "other", sig))
        self.assertFalse(train.check_sig("x" * 20, "red-latex", sig))


if __name__ == "__main__":
    unittest.main()
