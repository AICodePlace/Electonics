"""Run with: python -m unittest. Uses a local fake AI service; nothing is sent to the internet."""
import json
import os
import pathlib
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer

import cv2
import numpy as np

import ai

GOOD = json.dumps({"see": "s", "why": "w", "move": "tap", "x": 10, "y": 20, "x2": 0, "y2": 0, "ms": 0,
                   "action": "", "note": "n"})


class Fake(BaseHTTPRequestHandler):
    seen, answers = [], []

    def log_message(self, *a):
        pass

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        Fake.seen.append((self.path, {k.lower(): v for k, v in self.headers.items()}, body))
        code, answer = Fake.answers.pop(0)
        data = json.dumps(answer).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Retry-After", "1")
        self.send_header("Location", "/elsewhere")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


class Providers(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = HTTPServer(("127.0.0.1", 0), Fake)
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()
        cls.url = f"http://127.0.0.1:{cls.server.server_address[1]}"
        ai.GOOGLE = ai.OPENAI = os.environ["ANTHROPIC_BASE_URL"] = cls.url

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()

    def ask(self, name, *answers, **cfg):
        Fake.seen, Fake.answers = [], list(answers)
        cfg = {"model": "m", "key": "secret", "effort": "low", "base_url": self.url, **cfg}
        return ai.ASK[name](cfg, "SYS", "TEXT", "SU1H")

    def test_claude(self):
        reply = {"id": "1", "type": "message", "role": "assistant", "model": "m", "stop_reason": "end_turn",
                 "stop_sequence": None, "content": [{"type": "text", "text": GOOD}],
                 "usage": {"input_tokens": 5, "output_tokens": 6}}
        self.assertEqual(self.ask("anthropic", (200, reply), model="new"), (GOOD, 5, 6))
        path, head, body = Fake.seen[0]
        self.assertTrue(path.startswith("/v1/messages"))
        self.assertIn("secret", head.get("authorization", "") + head.get("x-api-key", ""))
        self.assertEqual((body["fallbacks"], body["output_config"]["effort"]), ("default", "low"))
        self.assertEqual(body["messages"][0]["content"][0]["source"]["data"], "SU1H")
        no = {"type": "error", "error": {"type": "invalid_request_error", "message": "fallbacks: not supported"}}
        self.assertEqual(self.ask("anthropic", (400, no), (200, reply), model="old", effort="")[0], GOOD)
        self.assertNotIn("fallbacks", Fake.seen[1][2])
        self.assertNotIn("effort", Fake.seen[1][2]["output_config"])
        self.ask("anthropic", (200, reply), model="old")   # remembered, so asked once
        self.assertEqual(len(Fake.seen), 1)
        with self.assertRaisesRegex(SystemExit, "declined"):
            self.ask("anthropic", (200, reply | {"stop_reason": "refusal"}))

    def test_google(self):
        reply = {"candidates": [{"content": {"parts": [{"text": "hm", "thought": True}, {"text": GOOD}]}}],
                 "usageMetadata": {"promptTokenCount": 5, "candidatesTokenCount": 4, "thoughtsTokenCount": 2}}
        self.assertEqual(self.ask("google", (200, reply)), (GOOD, 5, 6))
        path, head, body = Fake.seen[0]
        self.assertEqual((path, head["x-goog-api-key"]), ("/models/m:generateContent", "secret"))
        self.assertEqual(body["contents"][0]["parts"][0]["inlineData"]["data"], "SU1H")
        with self.assertRaisesRegex(SystemExit, "SAFETY"):
            self.ask("google", (200, {"promptFeedback": {"blockReason": "SAFETY"}}))

    def test_openai_and_compatible(self):
        reply = {"choices": [{"message": {"content": GOOD}}], "usage": {"prompt_tokens": 5, "completion_tokens": 6}}
        for name, limit in (("openai", "max_completion_tokens"), ("compatible", "max_tokens")):
            self.assertEqual(self.ask(name, (200, reply)), (GOOD, 5, 6))
            path, head, body = Fake.seen[0]
            self.assertEqual((path, head["authorization"]), ("/chat/completions", "Bearer secret"))
            self.assertIn(limit, body)
            self.assertTrue(body["messages"][1]["content"][1]["image_url"]["url"].endswith("SU1H"))
        self.ask("compatible", (200, reply), key="")
        self.assertNotIn("authorization", Fake.seen[0][1])

    def test_text_only(self):
        Fake.seen, Fake.answers = [], [(200, {"choices": [{"message": {"content": "notes"}}]})]
        self.assertEqual(ai.ask_openai({"model": "m", "key": "k"}, "S", "T")[0], "notes")
        self.assertNotIn("response_format", Fake.seen[0][2])
        self.assertEqual(len(Fake.seen[0][2]["messages"][1]["content"]), 1)

    def test_errors(self):
        reply = {"choices": [{"message": {"content": GOOD}}]}
        self.assertEqual(self.ask("openai", (429, {}), (200, reply))[0], GOOD)
        with self.assertRaisesRegex(SystemExit, "401: no such key"):
            self.ask("openai", (401, {"error": {"message": "no such key"}}))
        with self.assertRaisesRegex(SystemExit, "307"):   # never followed: it would pass on the key
            self.ask("openai", (307, {}))
        self.assertEqual(len(Fake.seen), 1)


class Moves(unittest.TestCase):
    def parse(self, text):
        return ai.parse_move(text, 100, 200, {"train": {}})

    def test_answers(self):
        self.assertEqual(self.parse(GOOD)["from"], [0.1, 0.1])
        self.assertEqual(self.parse(f"<think>{{\"move\": \"stop\"}}</think>Sure:\n```json\n{GOOD}\n```")["move"], "tap")
        self.assertEqual(self.parse('{"move": "wait", "ms": 9999999}')["ms"], 30000)
        self.assertEqual(self.parse('{"move": "action", "action": "train"}')["action"], "train")

    def test_refused(self):
        for bad in ("", "tap it", "{}", '{"move": "type"}', '{"move": "tap", "x": 101, "y": 5}',
                    '{"move": "tap", "x": "5", "y": 5}', '{"move": "tap", "x": NaN, "y": 5}',
                    '{"move": "action", "action": "fly"}', '{"move": "swipe", "x": 1, "y": 1}'):
            with self.subTest(bad), self.assertRaises(ValueError):
                self.parse(bad)

    def test_fit(self):
        for h, w in ((1280, 720), (2400, 1080), (1080, 2400), (3200, 1440)):
            a = ai.fit(np.zeros((h, w, 3), np.uint8))
            self.assertLessEqual(-(-a.shape[0] // 28) * -(-a.shape[1] // 28), 1568)
            self.assertAlmostEqual(a.shape[0] / a.shape[1], h / w, delta=0.01)

    def test_money(self):
        for text, bad in (("$4.99", True), ("4,99 EUR", True), ("Buy now", True), ("Recharge", True),
                          ("Train", False), ("Claim", False), ("500/800", False), ("Collect 1.2M", False)):
            img = np.full((400, 700, 3), (120, 80, 40), np.uint8)
            cv2.putText(img, text, (250, 210), 0, 1.1, (255, 255, 255), 2)
            with self.subTest(text):
                self.assertEqual(bool(ai.money_near(img, 340, 200)), bad)

    def test_premium(self):
        def screen(question, button):
            img = np.full((1280, 720, 3), (120, 80, 40), np.uint8)
            cv2.putText(img, question, (120, 500), 0, 1, (255, 255, 255), 2)
            cv2.putText(img, button, (280, 760), 0, 1.1, (255, 255, 255), 2)
            return bool(ai.money_near(img, 340, 750))
        self.assertTrue(screen("Spend 50 Rubies?", "Confirm"))
        self.assertTrue(screen("Finish now: 20 Pallite", "OK"))
        self.assertFalse(screen("Spend 50 Rubies?", "Cancel"))
        self.assertFalse(screen("Rubies 1,250", "Train"))

    def test_addresses(self):
        for good in ("https://openrouter.ai/api/v1/", "http://localhost:11434/v1", "http://192.168.1.5:1234/v1"):
            ai.check_url(good)
        for bad in ("http://example.com/v1", "ftp://x", "", "https://me:pw@x.com", "file:///etc/passwd"):
            with self.subTest(bad), self.assertRaises(SystemExit):
                ai.check_url(bad)


class Library(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.old, ai.MY = ai.MY, pathlib.Path(self.tmp.name) / "my"

    def tearDown(self):
        ai.MY = self.old
        self.tmp.cleanup()

    def test_shipped(self):
        topics = {n["topic"] for n in ai.load_notes()} - {""}
        for s in ai.load_scenarios().values():
            self.assertTrue(set(s["topics"]) <= topics and 0 < s["moves"] <= 500, s["id"])
            self.assertIn("never spend them", ai.knowledge_for(s))
        self.assertNotIn("https://", ai.knowledge_for({}))

    def test_scenarios(self):
        sid = ai.save_scenario("", "Évening run!", "Do it", 5)
        ai.save_scenario("army", "Mine", "Other goal", 5)
        have = ai.load_scenarios()
        self.assertEqual((have[sid]["goal"], have["army"]["goal"], have["army"]["topics"]), ("Do it", "Other goal", ["army"]))
        with self.assertRaises(SystemExit):
            ai.save_scenario("", "x", "", 5)

    def test_notes(self):
        file = ai.save_note("My: note\n# x", "Barracks are left.", "https://a.b/c")
        self.assertEqual(ai.save_note("My: note\n# x", "Two")[-5:], "-2.md")
        note = next(n for n in ai.load_notes() if n["file"] == file)
        self.assertEqual((note["text"], note["sources"]), ("Barracks are left.", ["https://a.b/c"]))
        self.assertIn("Barracks are left.", ai.knowledge_for({"topics": ["camp"]}))
        with self.assertRaisesRegex(SystemExit, "shorten"):
            ai.save_note("big", "x" * ai.MAX_NOTES)
        with self.assertRaises(SystemExit):
            ai.save_note("t", "x", file="../../web.py")

    def test_learned(self):
        for i in range(ai.MAX_LEARNED + 5):
            ai.learn(f"fact\n{i}")
        ai.learn("FACT 10")
        self.assertEqual((len(ai.learned()), ai.learned()[-1]), (ai.MAX_LEARNED, f"fact {ai.MAX_LEARNED + 4}"))

    def test_page(self):
        p = ai.PageText()
        p.feed("<head><title>T</title><style>no</style></head><nav><a>menu</nav><p>Keep <b>this</b></p><script>no</script>")
        self.assertEqual((p.title, "".join(p.parts).strip()), ("T", "Keep this"))


if __name__ == "__main__":
    unittest.main()
