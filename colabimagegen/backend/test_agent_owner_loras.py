"""Agent sets: LoRAs the owner named from another sexual mode, and stories nobody asked for (synthetic data)."""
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
    "models": [{"name": "xl-a", "arch": "sdxl", "family": "sdxl", "category": "hesex,sex"}],
    "loras": [{"name": "sex-lora-xl", "arch": "sdxl", "family": "sdxl", "category": "sex", "trigger_words": []},
              {"name": "gore-lora-xl", "arch": "sdxl", "family": "sdxl", "category": "gore", "trigger_words": []}],
}


class OwnerNamed(unittest.TestCase):
    def setUp(self):
        p = mock.patch.object(app.CATALOG, "listing", return_value=LISTING)
        p.start()
        self.addCleanup(p.stop)

    def sets(self, name):
        return [{"model": "xl-a", "loras": [{"name": name, "weight": 0.8}], "count": 2, "prompt": "two people"}]

    def test_owner_named_other_sexual_mode_lora_is_used(self):
        out, _ = app._agent_fix_sets(self.sets("sex-lora-xl"), "hesex", owner="use sex-lora-xl 0.8, make 10")
        self.assertEqual([l["name"] for l in out[0]["loras"]], ["sex-lora-xl"])

    def test_not_named_by_owner_still_refused(self):
        with self.assertRaises(ValueError):
            app._agent_fix_sets(self.sets("sex-lora-xl"), "hesex", owner="make 10")

    def test_never_gore_in_a_sexual_mode(self):
        with self.assertRaises(ValueError):
            app._agent_fix_sets(self.sets("gore-lora-xl"), "hesex", owner="use gore-lora-xl")

    def test_unasked_stories_dropped_not_refused(self):
        ctx = {"owner_text": "make 10 pictures", "owner_all": ["make 10 pictures"], "gpu": "L4", "length": "medium"}
        body = app._agent_workflow_body({"stories": ["x"], "sets": self.sets("sex-lora-xl")}, "sex", ctx)
        self.assertEqual(body["stories"], [])
        self.assertEqual(len(body["images"]), 1)
        self.assertTrue(any("stories were left out" in n for n in ctx["notes"]))


if __name__ == "__main__":
    unittest.main()
