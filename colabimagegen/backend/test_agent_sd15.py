import os
import tempfile
import unittest
from unittest import mock

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402

LISTING = {"models": [{"name": "a-sd15", "arch": "sd15", "category": "sex"}, {"name": "b-xl", "arch": "sdxl", "category": "sex"}],
           "loras": []}


class Sd15(unittest.TestCase):
    def test_sizes(self):
        with mock.patch.object(app.CATALOG, "listing", return_value=LISTING):
            self.assertEqual(app.picture_sizes("a-sd15")["portrait"], (512, 768))
            self.assertEqual(app.picture_sizes("b-xl")["portrait"], (832, 1216))
            self.assertEqual(app.picture_sizes("missing")["square"], (1024, 1024))

    def test_agent_sees_sd15(self):
        with mock.patch.object(app.CATALOG, "listing", return_value=LISTING):
            self.assertIn("a-sd15", [m["name"] for m in app._agent_models("sex", False)])

    def test_claims(self):
        self.assertTrue(app.CLAIMS_RUN.search("This new set will automatically queue up and run next."))
        self.assertTrue(app.CLAIMS_RUN.search("Keep an eye on the Workflow tab for the progress!"))
        self.assertFalse(app.CLAIMS_RUN.search("Which album do you want them in?"))


if __name__ == "__main__":
    unittest.main()
