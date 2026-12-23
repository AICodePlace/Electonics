"""Gore mode: its own models and LoRAs (plus the "any" ones), never mixed with sexual content."""
import os
import tempfile
import unittest

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import catalog  # noqa: E402
import promptai  # noqa: E402


class Gore(unittest.TestCase):
    def test_mode_and_category(self):
        self.assertIn("gore", promptai.MODES)
        self.assertIn("gore", catalog.CATEGORIES)

    def test_loras_and_models(self):
        g, s, a = {"category": "gore"}, {"category": "sex"}, {"category": "any"}
        self.assertTrue(promptai.lora_in_mode(g, "gore"))
        self.assertTrue(promptai.lora_in_mode(a, "gore"))
        self.assertFalse(promptai.lora_in_mode(s, "gore"))
        self.assertFalse(promptai.lora_in_mode(g, "sex"))
        self.assertFalse(promptai.lora_in_mode(g, "god"))   # God's sexual side
        self.assertTrue(promptai.model_in_mode(g, "gore"))
        self.assertFalse(promptai.model_in_mode(s, "gore"))

    def test_pixg(self):
        p = {"category": "pixg"}
        self.assertIn("pixg", promptai.SEXUAL_MODES)
        self.assertTrue(promptai.lora_in_mode(p, "pixg"))
        self.assertTrue(promptai.lora_in_mode(p, "god"))
        self.assertFalse(promptai.lora_in_mode(p, "sex"))
        with self.assertRaises(promptai.PromptAIError):
            promptai.check_mix("a scene", ["gore", "pixg"])

    def test_never_with_sex(self):
        with self.assertRaises(promptai.PromptAIError):
            promptai.check_mix("a scene", ["gore", "sex"])


if __name__ == "__main__":
    unittest.main()
