import os
import tempfile
import unittest
from unittest import mock

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402

LISTING = {"models": [{"name": "m-il", "arch": "sdxl", "family": "illustrious", "category": "sex,presex"}],
           "loras": [{"name": "only-sex-il", "arch": "sdxl", "family": "illustrious", "category": "sex", "default_weight": 0.8}]}


class LoraInOtherMode(unittest.TestCase):
    def test_says_which_mode(self):
        with mock.patch.object(app.CATALOG, "listing", return_value=LISTING):
            with self.assertRaises(Exception) as e:
                app._agent_fix_sets([{"album": "a", "model": "m-il", "loras": [{"name": "only-sex-il"}], "count": 1,
                                      "prompt": "a woman on a beach"}], "presex")
        msg = str(e.exception)
        self.assertIn("is a Sex LoRA, not one for PreSex mode", msg)
        self.assertNotIn("no LoRA named", msg)

    def test_found_in_its_mode(self):
        with mock.patch.object(app.CATALOG, "listing", return_value=LISTING):
            fixed, _ = app._agent_fix_sets([{"album": "a", "model": "m-il", "loras": [{"name": "only-sex-il"}], "count": 1,
                                             "prompt": "a woman on a beach"}], "sex")
        self.assertEqual([l["name"] for l in fixed[0]["loras"]], ["only-sex-il"])


if __name__ == "__main__":
    unittest.main()
