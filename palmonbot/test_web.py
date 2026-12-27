"""Checks for the schedule, backup, history and limits: python -m unittest"""
import io
import json
import pathlib
import tempfile
import time
import unittest
import zipfile

import ai
import bot
import web


class Web(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        here = pathlib.Path(self.tmp.name)
        self.old = bot.HERE, bot.PROFILES, bot.READINGS, bot.RULES, ai.MY, ai.USAGE, web.RUNS, web.SCHEDULE, web.JOB
        bot.PROFILES, ai.MY = here / "profiles", here / "my"
        bot.READINGS, bot.RULES = bot.PROFILES / "main/readings.json", bot.PROFILES / "main/rules.txt"
        ai.USAGE, web.RUNS, web.SCHEDULE = ai.MY / "usage.json", ai.MY / "runs", ai.MY / "schedule.json"
        web.JOB = web.Job()
        self.starts = []
        web.JOB.start = lambda *a, **k: self.starts.append((a, k))
        web.STATE.learning = None

    def tearDown(self):
        (bot.HERE, bot.PROFILES, bot.READINGS, bot.RULES, ai.MY, ai.USAGE, web.RUNS, web.SCHEDULE, web.JOB) = self.old
        self.tmp.cleanup()

    def plan(self, **changes):
        web.api_schedule_save({"kind": "ai", "time": "08:00", "days": [0, 1, 2, 3, 4, 5, 6], "scenarios": ["collect"],
                               "moves": 10, "minutes": 5, **changes})

    def test_schedule(self):
        now = time.strftime("%H:%M")
        self.plan(time=now)
        self.plan(time=now, days=[(time.localtime().tm_wday + 1) % 7])
        web.run_due()
        web.run_due()   # the same minute again must not start it twice
        self.assertEqual(len(self.starts), 1)
        self.assertEqual(self.starts[0][1]["by"], "schedule")
        self.assertGreater(web.next_run()["at"], time.time())
        for wrong in ({"time": "25:00"}, {"days": []}, {"scenarios": ["nope"]}, {"moves": 0}, {"kind": "x"}):
            with self.assertRaises(SystemExit):
                self.plan(**wrong)

    def test_schedule_off(self):
        self.plan(time=time.strftime("%H:%M"))
        web.api_schedule_save({"toggle": web.load_schedule()[0]["id"]})
        web.run_due()
        self.assertEqual((self.starts, web.next_run()), ([], None))

    def test_backup(self):
        bot.HERE = bot.PROFILES.parent
        (bot.PROFILES / "main/templates").mkdir(parents=True)
        (bot.PROFILES / "main/templates/home.png").write_bytes(b"x")
        (bot.PROFILES / "ai.json").write_text('{"key": "secret-key"}')
        ai.MY.mkdir()
        web.write_schedule([{"id": "1", "on": True}])
        data = web.make_backup()
        names = zipfile.ZipFile(io.BytesIO(data)).namelist()
        self.assertEqual(sorted(names), ["my/schedule.json", "profiles/main/templates/home.png"])
        (bot.PROFILES / "main/templates/home.png").unlink()
        web.restore_backup(data)
        self.assertTrue((bot.PROFILES / "main/templates/home.png").exists())
        self.assertFalse(web.load_schedule()[0]["on"])

    def test_bad_backup(self):
        bot.HERE = bot.PROFILES.parent
        for name in ("../evil.py", "web.py", "profiles/ai.json", "my/knowledge/../../x.md", "/etc/x"):
            out = io.BytesIO()
            with zipfile.ZipFile(out, "w") as z:
                z.writestr("my/learned.txt", "ok")
                z.writestr(name, "bad")
            with self.assertRaisesRegex(SystemExit, "not a backup"):
                web.restore_backup(out.getvalue())
            self.assertFalse((ai.MY / "learned.txt").exists())
        with self.assertRaisesRegex(SystemExit, "damaged"):
            web.restore_backup(b"nonsense")

    def test_usage_and_cost(self):
        ai.count_use(1_000_000, 500_000)
        ai.count_use(0, 0)
        web.api_my_settings({"price_in": 2, "price_out": 10, "daily_moves": 2})
        self.assertEqual((ai.used_today()["moves"], web.cost(ai.used_today())), (2, 7))
        with self.assertRaises(SystemExit):
            web.api_my_settings({"daily_moves": 0})

    def test_reading_history(self):
        bot.READINGS.parent.mkdir(parents=True)
        bot.record({"gold": 5, "army": None, "army_max": 9})
        bot.record({"gold": 6})   # too soon after the last one
        lines = bot.READINGS.with_name("history.jsonl").read_text().splitlines()
        self.assertEqual([{k: v for k, v in json.loads(l).items() if k != "t"} for l in lines], [{"gold": 5}])


if __name__ == "__main__":
    unittest.main()
