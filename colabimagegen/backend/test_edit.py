import os
import tempfile
import unittest
from pathlib import Path
from unittest import mock

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402
from fastapi import HTTPException  # noqa: E402
from PIL import Image  # noqa: E402
from PIL.PngImagePlugin import PngInfo  # noqa: E402

LISTING = {"default_model": "juggernaut-xl", "models": [{"name": "juggernaut-xl", "category": "any", "arch": "sdxl"},
                                                        {"name": "old", "category": "any", "arch": "sd15"},
                                                        {"name": "g", "category": "gore"}],
           "loras": [{"name": "s", "category": "sex"}]}


class Edit(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.pic = "20261225-100000_1.png"
        info = PngInfo()
        info.add_text("parameters", app.json.dumps({"prompt": "a lighthouse at dusk", "model": "juggernaut-xl",
                                                    "loras": [["s", 0.7]], "negative_prompt": "blurry"}))
        Image.new("RGB", (832, 1216), "blue").save(self.dir / self.pic, pnginfo=info)
        for p in (mock.patch.object(app, "IMAGES", self.dir),
                  mock.patch.object(app.CATALOG, "listing", return_value=LISTING),
                  mock.patch.object(app.CATALOG, "is_video_model", return_value=False)):
            p.start()
            self.addCleanup(p.stop)

    def test_upscale(self):
        p = app.edit_params({"op": "upscale", "image": self.pic})
        self.assertEqual((p["op"], p["edit_source"]), ("upscale", self.pic))
        self.assertNotIn("model", p)

    def test_vary_uses_the_picture(self):
        p = app.edit_params({"op": "vary", "image": self.pic, "strength": 2})
        self.assertEqual((p["prompt"], p["model"], p["strength"], p["count"]), ("a lighthouse at dusk", "juggernaut-xl", 0.9, 2))
        self.assertEqual(p["loras"], [{"name": "s", "weight": 0.7}])
        self.assertEqual(p["negative_prompt"], "blurry")

    def test_fix_and_outpaint(self):
        p = app.edit_params({"op": "fix", "image": self.pic, "parts": ["face"]})
        self.assertEqual((p["parts"], p["strength"]), (["face"], 0.4))
        p = app.edit_params({"op": "outpaint", "image": self.pic, "left": 0.5, "right": 0.5})
        self.assertEqual((p["left"], p["right"], p["top"]), (0.5, 0.5, 0))
        with self.assertRaises(HTTPException):
            app.edit_params({"op": "outpaint", "image": self.pic})
        with self.assertRaises(HTTPException):  # 1216 * 3 is over 3072
            app.edit_params({"op": "outpaint", "image": self.pic, "top": 1, "bottom": 1})

    def test_pose_size(self):
        p = app.edit_params({"op": "pose", "image": self.pic, "prompt": "a knight in a forest", "shape": "landscape"})
        self.assertEqual((p["width"], p["height"]), (1216, 832))
        p = app.edit_params({"op": "pose", "image": self.pic, "prompt": "a knight", "model": "old"})
        self.assertLessEqual(max(p["width"], p["height"]), 768)

    def test_checks(self):
        with self.assertRaises(HTTPException):
            app.edit_params({"op": "nope", "image": self.pic})
        with self.assertRaises(app.promptai.PromptAIError):  # a gore model with the picture's sexual LoRA
            app.edit_params({"op": "vary", "image": self.pic, "model": "g"})


class Events(unittest.TestCase):
    def test_kept_in_a_file(self):
        app.event("info", "job", "persist me")
        last = app.EVENTS_FILE.read_text().splitlines()[-1]
        self.assertIn("persist me", last)


if __name__ == "__main__":
    unittest.main()
