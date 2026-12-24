import unittest

from app import day_span


class DaySpan(unittest.TestCase):
    def test_athens(self):
        # 2026-12-25 01:30 in Athens (UTC+2) is 2026-12-24 23:30 UTC
        now = 1798155000  # 2026-12-24T23:30:00Z
        lo, hi = day_span("today", -120, now)
        self.assertEqual(lo, 1798149600)  # 2026-12-24T22:00:00Z = Athens midnight 25 Dec
        self.assertEqual(hi - lo, 86400)
        ylo, yhi = day_span("yesterday", -120, now)
        self.assertEqual((ylo, yhi), (lo - 86400, lo))

    def test_utc(self):
        lo, hi = day_span("today", 0, 1798155000)
        self.assertEqual(lo, 1798070400)  # 2026-12-24T00:00:00Z


if __name__ == "__main__":
    unittest.main()
