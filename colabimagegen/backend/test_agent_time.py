import datetime
import unittest
from zoneinfo import ZoneInfo

import agent

ATH = "Europe/Athens"
NOW = datetime.datetime(2026, 12, 20, 18, 0, tzinfo=ZoneInfo(ATH)).timestamp()


class ParseAtTest(unittest.TestCase):
    def test_now_words_start_now(self):
        for t in (None, "", "now", "Now", "immediately", "asap"):
            self.assertIsNone(agent.parse_at(t, ATH, NOW))

    def test_a_few_minutes_ahead_or_just_gone_is_now(self):
        self.assertIsNone(agent.parse_at("2026-12-20 18:02", ATH, NOW))
        self.assertIsNone(agent.parse_at("2026-12-20 17:50", ATH, NOW))

    def test_later_in_owner_zone(self):
        at = agent.parse_at("2026-12-20 21:30", ATH, NOW)
        self.assertEqual(at - NOW, 3.5 * 3600)
        self.assertEqual(agent.owner_time(at, ATH), "2026-12-20 21:30")

    def test_relative_and_clock(self):
        self.assertEqual(agent.parse_at("in 30 minutes", ATH, NOW) - NOW, 1800)
        self.assertEqual(agent.parse_at("in 2 hours", ATH, NOW) - NOW, 7200)
        self.assertEqual(agent.parse_at("21:00", ATH, NOW) - NOW, 3 * 3600)
        self.assertEqual(agent.parse_at("09:00", ATH, NOW) - NOW, 15 * 3600)  # tomorrow

    def test_long_past_is_refused(self):
        with self.assertRaises(ValueError):
            agent.parse_at("2026-12-20 12:00", ATH, NOW)

    def test_bad_text(self):
        with self.assertRaises(ValueError):
            agent.parse_at("whenever", ATH, NOW)

    def test_unknown_zone_falls_back(self):
        self.assertIsNone(agent.zone("Mars/Base"))
        self.assertIsNone(agent.parse_at("now", "Mars/Base", NOW))


if __name__ == "__main__":
    unittest.main()
