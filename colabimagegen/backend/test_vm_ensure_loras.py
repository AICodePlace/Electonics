"""A job's LoRAs are sent to the GPU before the job (synthetic data)."""
import os
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402

LISTING = {"models": [], "loras": [
    {"name": "v14", "source": "https://x/a.safetensors", "arch": "wan14b", "default_weight": 0.9, "low_source": "https://x/b"},
    {"name": "xl", "source": "https://x/c.safetensors", "arch": "sdxl", "default_weight": 0.8}]}


class Ensure(unittest.TestCase):
    def test_sends_known_loras_only(self):
        with mock.patch.object(app.CATALOG, "listing", return_value=LISTING), \
                mock.patch.object(app, "send_to_vm") as send:
            app._vm_ensure_loras({"loras": [{"name": "v14", "weight": 1}, {"name": "gone"}]})
        self.assertEqual(send.call_count, 1)
        body = send.call_args[0][2]
        self.assertEqual((body["name"], body["arch"], body["low_source"]), ("v14", "wan14b", "https://x/b"))

    def test_no_loras(self):
        with mock.patch.object(app, "send_to_vm") as send:
            app._vm_ensure_loras({"prompt": "x"})
        send.assert_not_called()


if __name__ == "__main__":
    unittest.main()
