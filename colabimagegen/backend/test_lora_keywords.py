"""Keywords the owner picks for a LoRA (the Agent's + picker) reach the prompt; without picks nothing changes."""
import os
import tempfile
import unittest
from unittest import mock

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402

LORA = {"name": "pose-xl", "trigger_words": ["Pose A", "pose b", "pose c"], "default_weight": 0.8}


class Keywords(unittest.TestCase):
    def test_only_own_keywords(self):
        self.assertEqual(app.lora_keywords(LORA, ["pose b", "made up", "POSE A", "pose b"]), ["pose b", "Pose A"])
        self.assertEqual(app.lora_keywords(LORA, "pose c, x"), ["pose c"])
        self.assertEqual(app.lora_keywords(LORA, None), [])

    def test_picker_text(self):
        t = "make 10 (model: m; LoRAs: pose-xl 0.8 [keywords: pose b, pose c], other-xl 0.7)"
        self.assertEqual(app.picked_keywords(["x", t]), {"pose-xl": ["pose b", "pose c"]})

    def test_forced_uses_picks(self):
        with mock.patch.object(app.CATALOG, "listing", return_value={"loras": [LORA]}):
            res = {"prompt": "a woman", "model": "m", "loras": []}
            picked = app._forced(res, {"model": "m", "loras": [{"name": "pose-xl", "weight": 0.8, "keywords": ["pose b", "pose c"]}]})
            plain = app._forced(res, {"model": "m", "loras": [{"name": "pose-xl", "weight": 0.8}]})
        self.assertEqual(picked["prompt"], "pose b, pose c, a woman")
        self.assertEqual(plain["prompt"], "Pose A, a woman")
        self.assertNotIn("keywords", picked["loras"][0])

    def test_ideas_name_the_picks(self):
        it = {"model": "m", "loras": [{"name": "pose-xl", "weight": 0.8, "keywords": ["pose b"]}], "count": 1, "prompt": "p"}
        self.assertIn("keywords in the prompt exactly: pose b", app._wf_ideas(it)[0])
        it["loras"][0].pop("keywords")
        self.assertNotIn("keywords", app._wf_ideas(it)[0])

    def test_misspelled_set_keys(self):
        x = app._agent_set_keys({"loaras": [{"name": "pose-xl"}], "Album": "A", "modle": "m", "prompt": "p"})
        self.assertEqual(x["loras"], [{"name": "pose-xl"}])
        self.assertEqual((x["album"], x["model"]), ("A", "m"))
        self.assertEqual(app._agent_set_keys({"lora": "pose-xl"})["loras"], ["pose-xl"])
        self.assertEqual(app._agent_set_keys({"loras": [], "loaras": ["x"]})["loras"], [])  # the right key wins


if __name__ == "__main__":
    unittest.main()
