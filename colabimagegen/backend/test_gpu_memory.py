"""Which chat models need the whole GPU: depends on the GPU's memory and what is loaded."""
import os
import tempfile
import unittest

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "test-key-0123456789")
import app  # noqa: E402


class GpuMemory(unittest.TestCase):
    def setUp(self):
        self.saved = dict(app.B.remote)

    def tearDown(self):
        app.B.remote.clear()
        app.B.remote.update(self.saved)

    def on(self, vram, *loaded):
        app.B.remote["llm"] = {"vram_gb": vram, "models": {n: {"state": "ready"} for n in loaded}}

    def test_l4_big_model_takes_the_gpu(self):
        self.on(22.5)
        self.assertTrue(app._needs_whole_gpu("safeword-24b"))
        self.assertFalse(app._needs_whole_gpu("qwen35-9b-prompt"))  # not exclusive: always beside pictures

    def test_a100_keeps_agent_and_roleplay_beside_pictures(self):
        self.on(39.5, "qwen35-9b-prompt")
        self.assertFalse(app._needs_whole_gpu("safeword-24b"))
        self.on(39.5, "qwen35-9b-prompt", "safeword-24b")
        self.assertFalse(app._needs_whole_gpu("safeword-24b"))
        self.assertIsNone(app._big_loaded())  # nothing to unload for pictures

    def test_a100_two_big_models_do_not_fit(self):
        self.on(39.5, "qwen35-9b-prompt", "safeword-24b")
        self.assertTrue(app._needs_whole_gpu("cydonia-24b"))

    def test_video_needs_more_room(self):
        self.on(39.5, "qwen35-9b-prompt", "safeword-24b")
        self.assertTrue(app._needs_whole_gpu("safeword-24b", reserve="video_gb"))
        self.on(79, "qwen35-9b-prompt", "safeword-24b")
        self.assertFalse(app._needs_whole_gpu("safeword-24b", reserve="video_gb"))


if __name__ == "__main__":
    unittest.main()
