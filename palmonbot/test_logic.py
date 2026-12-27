"""Run with: python -m unittest"""
import unittest

from logic import parse_reading, parse_rules


class Readings(unittest.TestCase):
    def test_numbers(self):
        for text, want in {
            "0": (0, None), "O": (0, None), "0/500": (0, 500), "3 / 50": (3, 50),
            "12,345": (12345, None), "12.345": (12345, None), "1,234,567": (1234567, None),
            "1.2M": (1200000, None), "1,2M": (1200000, None), "1.234M": (1234000, None),
            "873k": (873000, None), "01:30": (90, None), "1:00:05": (3605, None),
            "": (None, None), "Lv12": (None, None), "/50": (None, None), "1/2/3": (None, None),
        }.items():
            with self.subTest(text):
                self.assertEqual(parse_reading(text), want)


class Rules(unittest.TestCase):
    def parse(self, text):
        return parse_rules(text, {"army", "money"}, {"empty"}, {"train", "speedup"})

    def test_rule(self):
        r, = self.parse("# note\nwhen army < 100 and money >= 5K do train, speedup every 10m")
        self.assertEqual((r.actions, r.every, r.line), (["train", "speedup"], 600, 2))
        see = lambda name: False
        self.assertTrue(r.holds({"army": 0, "money": 5000}, see))
        self.assertFalse(r.holds({"army": 100, "money": 5000}, see))
        self.assertFalse(r.holds({"army": None, "money": 5000}, see))

    def test_max_and_see(self):
        r, = self.parse("when army < army_max and not see empty do train")
        self.assertTrue(r.holds({"army": 1, "army_max": 2}, lambda n: False))
        self.assertFalse(r.holds({"army": 1, "army_max": 2}, lambda n: True))
        self.assertFalse(r.holds({"army": 1, "army_max": None}, lambda n: False))

    def test_mistakes(self):
        for bad in ("army < 1 do train", "when gold < 1 do train", "when army < 1 do fly",
                    "when see nope do train", "when army is low do train",
                    "when army < 1 do train every day"):
            with self.subTest(bad), self.assertRaisesRegex(ValueError, "line 1"):
                self.parse(bad)


if __name__ == "__main__":
    unittest.main()
