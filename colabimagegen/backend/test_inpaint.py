"""Inpaint: the mask is checked and saved, the job takes the picture's model and size, Create's checks apply."""
import base64
import io
import os
import tempfile
import unittest
from pathlib import Path
from unittest import mock

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402
from fastapi import HTTPException  # noqa: E402
from PIL import Image, ImageDraw  # noqa: E402

LISTING = {"default_model": "juggernaut-xl", "models": [{"name": "juggernaut-xl", "category": "any"},
                                                        {"name": "g", "category": "gore"}],
           "loras": [{"name": "s", "category": "sex"}]}


def png(img):
    b = io.BytesIO()
    img.save(b, "PNG")
    return base64.b64encode(b.getvalue()).decode()


class Inpaint(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.pic = "20261224-100000_1.png"
        Image.new("RGB", (832, 1216), "blue").save(self.dir / self.pic)
        m = Image.new("L", (832, 1216), 0)
        ImageDraw.Draw(m).rectangle((300, 500, 500, 700), fill=255)
        self.mask = png(m)
        for p in (mock.patch.object(app, "IMAGES", self.dir), mock.patch.object(app, "MASKS", self.dir / "masks"),
                  mock.patch.object(app.CATALOG, "listing", return_value=LISTING),
                  mock.patch.object(app.CATALOG, "is_video_model", return_value=False)):
            p.start()
            self.addCleanup(p.stop)

    def test_params(self):
        p = app.inpaint_params({"image": self.pic, "mask": "data:image/png;base64," + self.mask, "prompt": "a scar",
                                "strength": 0.75})
        self.assertEqual((p["width"], p["height"], p["model"], p["strength"]), (832, 1216, "juggernaut-xl", 0.75))
        self.assertTrue(p["only_masked"])
        self.assertTrue(Path(p["mask_file"]).is_file())

    def test_empty_mask_and_prompt(self):
        with self.assertRaises(HTTPException):
            app.inpaint_params({"image": self.pic, "mask": png(Image.new("L", (10, 10))), "prompt": "x"})
        with self.assertRaises(HTTPException):
            app.inpaint_params({"image": self.pic, "mask": self.mask, "prompt": " "})
        with self.assertRaises(HTTPException):
            app.inpaint_params({"image": self.pic, "mask": "not a png", "prompt": "x"})

    def test_create_checks(self):
        with self.assertRaises(app.promptai.PromptAIError):  # a gore model with a sexual LoRA
            app.inpaint_params({"image": self.pic, "mask": self.mask, "prompt": "x", "model": "g",
                                "loras": [{"name": "s", "weight": 0.8}]})


if __name__ == "__main__":
    unittest.main()
