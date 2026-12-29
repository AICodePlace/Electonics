"""Prompt AI → Complex: the owner's model and LoRAs (manual), and results added to the Workflow as exact sets
(synthetic data)."""
import os
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402

LISTING = {
    "default_model": "xl-a",
    "models": [{"name": "xl-a", "arch": "sdxl", "family": "sdxl", "category": "sex"},
               {"name": "vid-a", "arch": "wan5b", "family": "wan5b", "category": "any"}],
    "loras": [{"name": "lora-one-xl", "arch": "sdxl", "family": "sdxl", "category": "sex",
               "trigger_words": ["kw1", "kw2"], "default_weight": 0.8}],
}


class ComplexToWorkflow(unittest.TestCase):
    def setUp(self):
        for target, kw in ((app.CATALOG, {"listing": mock.DEFAULT, "is_video_model": mock.DEFAULT}),):
            p = mock.patch.multiple(target, **kw)
            m = p.start()
            self.addCleanup(p.stop)
        m["listing"].return_value = LISTING
        m["is_video_model"].side_effect = lambda n: n == "vid-a"
        self.draft = tempfile.NamedTemporaryFile(suffix=".json", delete=False).name
        os.unlink(self.draft)
        p = mock.patch.object(app, "WORKFLOW_DRAFT", app.Path(self.draft))
        p.start()
        self.addCleanup(p.stop)

    def test_exact_set_keeps_its_prompt_and_negative(self):
        _, sets = app._wf_clean({"images": [{"prompt": "finished prompt", "negative": "blurry", "exact": True,
                                             "model": "xl-a", "loras": [{"name": "lora-one-xl", "weight": 0.7}]}]})
        self.assertTrue(sets[0]["exact"])
        self.assertEqual(sets[0]["negative"], "blurry")
        _, plain = app._wf_clean({"images": [{"prompt": "an idea", "model": "xl-a"}]})
        self.assertNotIn("exact", plain[0])

    def test_add_sets_appends_to_the_draft(self):
        app.save_workflow_draft({"images": [{"prompt": "old", "model": "xl-a"}]})
        r = app.add_workflow_sets({"sets": [{"prompt": "p1", "exact": True, "model": "xl-a"},
                                            {"prompt": "p2", "exact": True, "model": "xl-a", "count": 3}]})
        self.assertEqual(r["added"], 2)
        self.assertEqual([x["prompt"] for x in app.workflow_draft()["images"]], ["old", "p1", "p2"])

    def test_add_sets_refuses_an_unknown_model(self):
        with self.assertRaises(app.HTTPException):
            app.add_workflow_sets({"sets": [{"prompt": "p", "exact": True, "model": "nope"}]})

    def test_pick_names_model_and_loras_in_the_idea(self):
        pick = app._plan_pick({"model": "xl-a", "loras": [{"name": "lora-one-xl", "weight": 0.9}]}, "image")
        self.assertEqual(pick["loras"][0]["weight"], 0.9)
        idea = app._pick_idea("two people in a kitchen", pick)
        self.assertIn("xl-a", idea)
        self.assertIn("lora-one-xl", idea)
        self.assertIn("two people in a kitchen", idea)
        self.assertIsNone(app._plan_pick(None, "image"))
        self.assertEqual(app._pick_idea("x", None), "x")

    def test_pick_refuses_a_picture_model_for_video(self):
        with self.assertRaises(app.HTTPException):
            app._plan_pick({"model": "xl-a"}, "video")

    def test_exact_set_is_made_from_ready_plans(self):
        x = {"prompt": "finished prompt", "negative": "blurry", "exact": True, "model": "xl-a", "count": 2,
             "loras": [{"name": "lora-one-xl", "weight": 0.7}], "shape": "square", "album": "", "kind": "image"}
        seen = {}

        def fake_batch(ideas, mode, count, label, model, **kw):
            seen.update(ideas=ideas, **kw)
            return {"id": "b1", "status": "done", "items": [{"status": "done", "images": ["a.png"]}]}
        with mock.patch.object(app, "_new_batch", side_effect=fake_batch):
            app._wf_images({"cancel": False, "mode": "sex", "prompt_model": None}, x)
        self.assertEqual(len(seen["plans"]), 2)
        self.assertEqual(seen["plans"][0]["prompt"], "finished prompt")
        self.assertEqual(seen["plans"][0]["negative_prompt"], "blurry")
        self.assertEqual(seen["plans"][0]["shape"], "square")
        self.assertEqual(seen["ideas"], ["finished prompt"] * 2)


if __name__ == "__main__":
    unittest.main()
