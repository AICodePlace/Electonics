import json
import tempfile
import unittest
from pathlib import Path

import catalog


class Wan14Test(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        seed = self.dir / "config.json"
        seed.write_text(json.dumps({"default_model": "a", "models": {"a": {"source": "x/a", "arch": "sdxl"}},
                                    "loras": {}, "defaults": {}}))
        self.c = catalog.Catalog(self.dir, seed)
        self.c.add("models", "wan14", "Wan-AI/Wan2.2-T2V-A14B-Diffusers", "wan14b",
                   high="hf:o/r/high.safetensors", low="hf:o/r/low.safetensors")
        self.c.add("loras", "w14", "https://x/y.safetensors", "wan14b", low_source="https://x/z.safetensors")

    def test_hidden_without_a100(self):
        self.c.big_ok = lambda: False
        self.assertNotIn("wan14", self.c.state_view()["models"])
        self.assertNotIn("w14", self.c.state_view()["loras"])
        self.assertNotIn("wan14", [m["name"] for m in self.c.listing()["models"]])
        self.assertIn("wan14", [m["name"] for m in self.c.listing(everything=True)["models"]])

    def test_shown_on_a100(self):
        self.c.big_ok = lambda: True
        self.assertEqual(self.c.state_view()["models"]["wan14"], "wan14b")
        self.assertIn("w14", self.c.state_view()["loras"])

    def test_vm_config_keeps_expert_files(self):
        cfg = self.c.vm_config()
        self.assertEqual(cfg["models"]["wan14"]["high"], "hf:o/r/high.safetensors")
        self.assertEqual(cfg["loras"]["w14"]["low_source"], "https://x/z.safetensors")

    def test_lora_fits_only_wan14(self):
        m = {"arch": "wan14b"}
        self.assertTrue(catalog.lora_fits({"arch": "wan14b"}, m))
        self.assertFalse(catalog.lora_fits({"arch": "wan5b"}, m))


if __name__ == "__main__":
    unittest.main()
