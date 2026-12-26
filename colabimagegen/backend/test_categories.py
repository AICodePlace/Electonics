import os
import tempfile
import unittest

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import catalog  # noqa: E402
import promptai  # noqa: E402


class Categories(unittest.TestCase):
    def test_clean(self):
        self.assertEqual(catalog.clean_category("sex, bdsm"), "sex,bdsm")
        self.assertEqual(catalog.clean_category(["bdsm", "sex", "bdsm"]), "bdsm,sex")
        for bad in ("any,sex", "gore,sex", "hentai,gore", "nope", ""):
            with self.assertRaises(ValueError):
                catalog.clean_category(bad)

    def test_in_mode(self):
        l = {"category": "sex,bdsm"}
        self.assertTrue(promptai.lora_in_mode(l, "sex"))
        self.assertTrue(promptai.lora_in_mode(l, "bdsm"))
        self.assertFalse(promptai.lora_in_mode(l, "gore"))
        self.assertFalse(promptai.lora_in_mode(l, "hentai"))
        self.assertTrue(promptai.lora_in_mode(l, "god"))
        self.assertTrue(promptai.lora_in_mode({"category": "sex,hentai"}, "hentai"))
        self.assertTrue(promptai.model_in_mode({"category": "pixg,sex"}, "pixg"))
        self.assertFalse(promptai.model_in_mode({"category": "pixg,sex"}, "hentai"))
        self.assertTrue(promptai.lora_in_mode({"category": "sex"}, "sex"))  # one mode, as before

    def test_hentai_guard(self):
        both = {"category": "sex,hentai"}
        self.assertTrue(promptai.needs_hentai_guard("hentai", [{}]))
        self.assertTrue(promptai.needs_hentai_guard(None, [both]))  # mode unknown: the safe side
        self.assertTrue(promptai.needs_hentai_guard("god", [both]))
        self.assertFalse(promptai.needs_hentai_guard("sex", [both]))
        self.assertTrue(promptai.needs_hentai_guard("sex", [{"category": "hentai"}]))
        self.assertFalse(promptai.needs_hentai_guard("sex", [{"category": "sex,bdsm"}]))

    def test_catalog_update(self):
        d = tempfile.mkdtemp()
        cfg = os.path.join(os.path.dirname(__file__), "..", "config.json")
        c = catalog.Catalog(__import__("pathlib").Path(d), __import__("pathlib").Path(cfg))
        name = c.listing()["loras"][0]["name"]
        c.update("loras", name, category="sex, bdsm")
        self.assertEqual(next(l for l in c.listing()["loras"] if l["name"] == name)["category"], "sex,bdsm")
        with self.assertRaises(ValueError):
            c.update("loras", name, category="gore,sex")


class OwnModes(unittest.TestCase):
    def test_new_modes(self):
        for m in ("presex", "ansex", "hesex"):
            self.assertIn(m, promptai.MODES)
            self.assertIn(m, promptai.SEXUAL_MODES)
            self.assertEqual(catalog.clean_category(f"sex,{m}"), f"sex,{m}")
            with self.assertRaises(ValueError):
                catalog.clean_category(f"gore,{m}")
            self.assertTrue(promptai.lora_in_mode({"category": m}, m))
            self.assertFalse(promptai.lora_in_mode({"category": "sex"}, m))
            self.assertTrue(promptai.lora_in_mode({"category": "any"}, m))
            self.assertTrue(promptai.mode_text(m).strip())  # Sex mode's text when the rules have none for it
            with self.assertRaises(promptai.PromptAIError):  # Sex mode's rules hold: violence is refused
                promptai.refuse_for_mode(m, "covered in blood")


if __name__ == "__main__":
    unittest.main()
