"""Hentai mode: only hentai models and LoRAs, sexual-mode refusals, and the adults-only guard on every picture."""
import os
import tempfile
import unittest

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
import promptai  # noqa: E402
import rules  # noqa: E402


class Hentai(unittest.TestCase):
    def test_only_hentai_models_and_loras(self):
        self.assertTrue(promptai.model_in_mode({"category": "hentai"}, "hentai"))
        self.assertFalse(promptai.model_in_mode({"category": "any"}, "hentai"))
        self.assertFalse(promptai.lora_in_mode({"category": "any"}, "hentai"))
        self.assertFalse(promptai.lora_in_mode({"category": "hentai"}, "sex"))
        self.assertTrue(promptai.lora_in_mode({"category": "hentai"}, "god"))

    def test_guard_adds_adult_tags_once(self):
        h = rules.hentai()
        p, n = promptai.hentai_guard("score_9, 1girl", "")
        self.assertTrue(p.startswith("score_9, " + h["PREFIX"]))
        self.assertIn(h["POSITIVE"], p)
        self.assertIn("loli", n)
        self.assertEqual(promptai.hentai_guard(p, n), (p, n))

    def test_mix_counts_as_sexual(self):
        with self.assertRaises(promptai.PromptAIError):
            promptai.check_mix("x", ["hentai", "horror"])


if __name__ == "__main__":
    unittest.main()
