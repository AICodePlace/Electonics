import unittest

import agent
import promptai


class AgentRules(unittest.TestCase):
    def test_real_person_lora_only_clothed(self):
        self.assertTrue(agent.check_set("red dress in a restaurant", ["deskate2"]))
        self.assertTrue(agent.check_set("lingerie on the bed", ["deskate2"]))
        for bad in ("topless on the beach", "nude in the shower", "sex on the sofa"):
            with self.assertRaises(promptai.PromptAIError):
                agent.check_set(bad, ["deskate2"])

    def test_other_loras_untouched(self):
        self.assertFalse(agent.check_set("topless on the beach", ["detail-tweaker-xl"]))

    def test_hard_floor(self):
        self.assertEqual(agent.real_person_loras(["Kate-v2", "x"]), ["Kate-v2"])

    def test_no_stories_about_real_people(self):
        with self.assertRaises(promptai.PromptAIError):
            agent.check_story("Kate on holiday")
        agent.check_story("Katerina on holiday")  # another name

    def test_guard_result(self):
        with self.assertRaises(promptai.PromptAIError):
            agent.guard_result({"prompt": "woman, naked, beach"})
        r = agent.guard_result({"prompt": "woman, jeans", "negative_prompt": "blurry"})
        self.assertIn("nude", r["negative_prompt"])
        self.assertTrue(r["negative_prompt"].endswith("blurry"))

    def test_parse(self):
        self.assertEqual(agent.parse('```json\n{"message": "m", "action": "rate", "args": {"stars": 3}}\n```'),
                         ("m", "rate", {"stars": 3}))
        self.assertEqual(agent.parse("plain words")[1], "reply")
        self.assertEqual(agent.parse('{"message": "m", "action": "run_workflow", "args": {"images": [{"al')[1], "_bad")
        self.assertEqual(agent.parse('{"message": "m", "action": "rm_rf", "args": {}}')[1], "reply")

    def test_rules_file_loads(self):
        self.assertIsNone(agent.rules_error())
        self.assertIn("run_workflow", agent.system_prompt("now"))


if __name__ == "__main__":
    unittest.main()
