import json
import os
import tempfile
import time
import unittest
from pathlib import Path
from unittest import mock

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402

LISTING = {"models": [{"name": "m1", "civitai_url": "https://civitai.com/models/11?modelVersionId=5"},
                      {"name": "hf", "source": "owner/repo"}],
           "loras": [{"name": "l1", "source": "https://civitai.red/models/22"}]}


class Stats(unittest.TestCase):
    def test_ref(self):
        self.assertEqual(app._civitai_ref(LISTING["models"][0]), ("civitai.com", 11))
        self.assertEqual(app._civitai_ref(LISTING["loras"][0]), ("civitai.red", 22))
        self.assertIsNone(app._civitai_ref(LISTING["models"][1]))

    def test_by_name(self):
        f = Path(tempfile.mkdtemp()) / "s.json"
        f.write_text(json.dumps({"updated": time.time(), "by_id": {"civitai.com:11": {"downloads": 5, "up": 2, "down": 1}}}))
        with mock.patch.object(app, "STATS_FILE", f), mock.patch.object(app.CATALOG, "listing", return_value=LISTING), \
             mock.patch.object(app, "_refresh_stats") as rf:
            r = app.catalog_stats()
        self.assertEqual(r["stats"], {"m1": {"downloads": 5, "up": 2, "down": 1}})
        self.assertFalse(r["refreshing"])
        rf.assert_not_called()

    def test_refresh_saves(self):
        f = Path(tempfile.mkdtemp()) / "s.json"
        with mock.patch.object(app, "STATS_FILE", f), mock.patch.object(app.CATALOG, "listing", return_value=LISTING), \
             mock.patch.object(app.civitai, "stats", side_effect=lambda h, ids, t: {i: {"downloads": 1, "up": 1, "down": 0} for i in ids}):
            app._refresh_stats()
        self.assertEqual(set(json.loads(f.read_text())["by_id"]), {"civitai.com:11", "civitai.red:22"})


if __name__ == "__main__":
    unittest.main()
