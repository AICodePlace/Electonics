import os
import tempfile
import unittest

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402


class GpuEvents(unittest.TestCase):
    def texts(self, old, new):
        start = app._ev_last
        app.gpu_changes(old, new)
        return [e["text"] for e in app.EVENTS if e["id"] > start]

    def test_model_and_loras(self):
        old = {"status": "ready", "model": "a", "loaded_loras": ["x"], "llm": {"models": {"q": {"state": "off"}}}}
        new = {"status": "ready", "model": "b", "loaded_loras": ["x", "y"], "llm": {"models": {"q": {"state": "ready"}}}}
        self.assertEqual(self.texts(old, new), ["Picture model loaded: b", "LoRAs loaded: y", "Chat model q ready"])
        self.assertEqual(self.texts(new, new), [])

    def test_flag(self):
        app.event("info", "job", "Generating 2 images")
        self.assertFalse(app.EVENTS[-1]["gpu"])
        app.event("info", "chat", "Starting chat model q")
        self.assertTrue(app.EVENTS[-1]["gpu"])
        app.event("info", "state", "ready: Ready")
        self.assertTrue(app.EVENTS[-1]["gpu"])


    def test_overview_off(self):
        o = app.models_overview()
        self.assertEqual([g["id"] for g in o["groups"]], ["agent", "chat", "video", "image"])
        for g in o["groups"]:
            for m in g["models"]:
                self.assertEqual(m["state"], "off")

    def test_download_event(self):
        self.assertEqual(self.texts({"status": "ready", "llm": {"models": {"q": {"state": "downloading"}}}},
                                    {"status": "ready", "llm": {"models": {"q": {"state": "off"}}}}),
                         ["Chat model q downloaded"])


if __name__ == "__main__":
    unittest.main()
