"""Tests for the Complex tab's planning and prompt repair (synthetic data). Run: python3 -m unittest backend/test_promptai_plan.py"""
import json
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import promptai  # noqa: E402

CATALOG = {
    "models": [{"name": "juggernaut-xl", "arch": "sdxl", "family": "sdxl", "category": "any"},
               {"name": "pony-x", "arch": "sdxl", "family": "pony", "category": "any"},
               {"name": "wan22-5b", "arch": "wan5b", "family": "wan5b", "category": "any"}],
    "loras": [{"name": "deskate2", "arch": "sdxl", "family": "sdxl", "category": "any", "trigger_words": ["d3sk8te"]},
              {"name": "pony-style", "arch": "sdxl", "family": "pony", "category": "any", "trigger_words": ["pstyle"]}],
}


class Plan(unittest.TestCase):
    def test_messages_ask_for_count(self):
        msgs, schema = promptai.plan_messages("deskate2 in a dress, beach and city", 5, "image", "sex")
        self.assertEqual(schema["properties"]["variations"]["minItems"], 5)
        self.assertIn("5 variations", msgs[0]["content"])

    def test_check_plan_dedupes_and_fills(self):
        text = json.dumps({"variations": ["a red dress on a beach", "a red dress on a beach", "  blue  dress, city  "]})
        out = promptai.check_plan(text, 4, "sex", "the idea")
        self.assertEqual(out, ["a red dress on a beach", "blue dress, city", "the idea", "the idea"])

    def test_expert_build_has_guidance_and_named_lora(self):
        msgs, schema, cands = promptai.build("deskate2 on a sofa", "image", CATALOG, "juggernaut-xl", "sex", expert=True)
        self.assertIn("excellent image prompt", msgs[0]["content"])
        self.assertEqual(cands["forced"], ["deskate2"])
        self.assertEqual([m["name"] for m in cands["models"]], ["juggernaut-xl"])
        plain, _, _ = promptai.build("deskate2 on a sofa", "image", CATALOG, "juggernaut-xl", "sex")
        self.assertNotIn("excellent image prompt", plain[0]["content"])

    def test_check_obj_repairs_a_sent_back_prompt(self):
        cands = promptai.candidates("a woman on a sofa", "image", CATALOG, "sex")
        r = promptai.check_obj({"model": "nope", "prompt": "a woman on a sofa",
                                "loras": [{"name": "deskate2", "weight": 3}, {"name": "pony-style", "weight": 0.5}],
                                "shape": "odd"}, "image", cands)
        self.assertEqual(r["model"], "juggernaut-xl")
        self.assertEqual(r["loras"], [{"name": "deskate2", "weight": 1.2}])  # pony LoRA doesn't fit; weight capped
        self.assertTrue(r["prompt"].startswith("d3sk8te, "))
        self.assertEqual(r["shape"], "portrait")

    def test_tidy(self):
        loras = CATALOG["loras"]
        self.assertEqual(promptai.tidy("deskate2, 1woman, red dress, beach, square", loras, "sdxl"),
                         "a woman, red dress, beach")
        self.assertEqual(promptai.tidy("d3sk8te, a deskate2 model in a red dress, portrait", loras, "sdxl"),
                         "d3sk8te, a woman in a red dress")
        self.assertEqual(promptai.tidy("1girl, red dress", loras, "illustrious"), "1girl, red dress")

    def test_refusals_still_apply(self):
        with self.assertRaises(promptai.PromptAIError):
            promptai.check_obj("not a dict", "image", promptai.candidates("x", "image", CATALOG, "sex"))


if __name__ == "__main__":
    unittest.main()
