"""The agent's LoRA names: one made for another kind of model is explained, then left out on the next try."""
import os
import tempfile
import unittest
from unittest import mock

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402

LISTING = {"default_model": "ultra-pony", "models": [], "loras": [
    {"name": "pov-reverse-cowgirl-pony", "arch": "sdxl", "family": "pony"},
    {"name": "anal-reverse-cowgirl-xl", "arch": "sdxl", "family": "sdxl"}]}
MODELS = [{"name": "ultra-pony", "arch": "sdxl", "family": "pony"},
          {"name": "sdxl-base", "arch": "sdxl", "family": "sdxl"}]
SET = [{"album": "A", "model": "ultra-pony", "loras": [{"name": "anal-reverse-cowgirl-xl", "weight": 0.8}],
        "count": 2, "prompt": "p"}]


class AgentLoras(unittest.TestCase):
    def setUp(self):
        p = [mock.patch.object(app.CATALOG, "listing", return_value=LISTING),
             mock.patch.object(app, "_agent_models", return_value=MODELS),
             mock.patch.object(app.promptai, "lora_in_mode", return_value=True)]
        for x in p:
            x.start()
            self.addCleanup(x.stop)

    def test_other_family_explained_then_left_out(self):
        ctx = {"gpu": "L4", "length": "short"}
        with self.assertRaises(ValueError) as e:
            app._agent_workflow_body({"sets": SET}, "sex", ctx)
        self.assertIn("is a sdxl LoRA and does not work with ultra-pony", str(e.exception))
        body = app._agent_workflow_body({"sets": SET}, "sex", ctx)
        self.assertEqual(body["images"][0]["loras"], [])
        self.assertTrue(any("left out" in n for n in ctx["notes"]))

    def test_stories_only_when_asked(self):
        ctx = {"gpu": "L4", "length": "short", "owner_text": "make 9 photo sets of the beach"}
        with self.assertRaises(ValueError) as e:
            app._agent_workflow_body({"stories": ["a day at the beach"]}, "sex", ctx)
        self.assertIn("did not ask for stories", str(e.exception))
        ctx["owner_text"] = "write 2 stories about the beach"
        self.assertEqual(len(app._agent_workflow_body({"stories": ["a"]}, "sex", ctx)["stories"]), 1)
        ctx["owner_text"] = "run my saved list"
        self.assertEqual(len(app._agent_workflow_body({"stories": ["a"]}, "sex", ctx, saved=True)["stories"]), 1)


class AgentRunsOnce(unittest.TestCase):
    def setUp(self):
        self.saved = dict(app.WORKFLOWS)
        app.WORKFLOWS.clear()
        app.WORKFLOWS["w1"] = {"id": "w1", "status": "scheduled", "at": 9e12, "stories": [{"text": "two friends"}],
                               "images": [{"prompt": "p", "model": "m", "album": "A", "count": 2}]}
        p = mock.patch.object(app, "_save_workflows")
        p.start()
        self.addCleanup(p.stop)

    def tearDown(self):
        app.WORKFLOWS.clear()
        app.WORKFLOWS.update(self.saved)

    def test_same_run_refused(self):
        with self.assertRaises(ValueError) as e:
            app._wf_not_twice({"stories": ["two friends"], "images": [{"prompt": "p", "model": "m", "album": "A", "count": 2}]})
        self.assertIn("w1", str(e.exception))
        app._wf_not_twice({"stories": ["two friends"], "images": []})  # different: fine

    def test_id_refused_and_start_now(self):
        ctx = {"gpu": "L4", "length": "short", "mode": "sex"}
        with self.assertRaises(ValueError) as e:
            app._agent_tool("run_workflow", {"id": "w1", "sets": []}, ctx)
        self.assertIn("start_now", str(e.exception))
        r = app._agent_tool("start_now", {"id": "w1"}, ctx)
        self.assertIn("starting now", r["status"])
        self.assertLess(app.WORKFLOWS["w1"]["at"], 9e12)


if __name__ == "__main__":
    unittest.main()
