"""An idea that names an SD 1.5 LoRA gets an SD 1.5 model (synthetic data)."""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import promptai  # noqa: E402

CATALOG = {
    "models": [{"name": "xl-a", "arch": "sdxl", "family": "sdxl", "category": "hesex"},
               {"name": "mix-sd15", "arch": "sd15", "family": "sd15", "category": "hesex"}],
    "loras": [{"name": "lora-sd15", "arch": "sd15", "family": "sd15", "category": "hesex", "trigger_words": []},
              {"name": "lora-xl", "arch": "sdxl", "family": "sdxl", "category": "hesex", "trigger_words": []}],
}


class Sd15(unittest.TestCase):
    def test_sd15_left_out_by_default(self):
        c = promptai.candidates("two men on a sofa", "image", CATALOG, "hesex")
        self.assertEqual([m["name"] for m in c["models"]], ["xl-a"])

    def test_named_sd15_lora_gets_sd15_model(self):
        c = promptai.candidates("with lora-sd15, two men on a sofa", "image", CATALOG, "hesex")
        self.assertEqual([m["name"] for m in c["models"]], ["mix-sd15"])
        self.assertEqual(c["forced"], ["lora-sd15"])

    def test_named_sd15_model(self):
        c = promptai.candidates("With mix-sd15: two men", "image", CATALOG, "hesex")
        self.assertEqual([m["name"] for m in c["models"]], ["mix-sd15"])

    def test_mixed_families_still_refused(self):
        with self.assertRaises(promptai.PromptAIError):
            promptai.candidates("lora-sd15 and lora-xl", "image", CATALOG, "hesex")


if __name__ == "__main__":
    unittest.main()
