"""Tests for saved chats and story ratings (synthetic data only). Run: python3 -m unittest backend/test_chats.py"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import chats  # noqa: E402
import story  # noqa: E402

MSGS = [{"role": "user", "content": "Hello there, how was your day at the gallery today?"},
        {"role": "assistant", "content": "Long, but good."}, {"role": "system", "content": "dropped"}]


class SavedChats(unittest.TestCase):
    def test_plain(self):
        r = chats.clean({"mode": "plain", "messages": MSGS, "character": {"name": "X"}})
        self.assertEqual(r["mode"], "plain")
        self.assertIsNone(r["character"])
        self.assertEqual(len(r["messages"]), 2)
        self.assertTrue(r["title"].startswith("Hello there"))

    def test_roleplay_needs_character(self):
        with self.assertRaises(ValueError):
            chats.clean({"mode": "roleplay", "messages": MSGS})
        r = chats.clean({"mode": "roleplay", "messages": MSGS, "character": {"name": "Ana", "persona": "p"}, "title": " My  night "})
        self.assertEqual(r["title"], "My night")
        self.assertEqual(r["character"]["name"], "Ana")
        self.assertEqual(chats.summary(dict(r, id="a"))["character"], "Ana")

    def test_empty_and_update(self):
        with self.assertRaises(ValueError):
            chats.clean({"mode": "plain", "messages": [{"role": "system", "content": "x"}]})
        old = {"id": "abc", "created": 5}
        r = chats.clean({"mode": "plain", "messages": MSGS}, old)
        self.assertEqual((r["id"], r["created"]), ("abc", 5))
        self.assertGreater(r["updated"], 5)


class ImportTxt(unittest.TestCase):
    RP = ("Chat with Mia\n2026-12-19 17:00 · cydonia-24b\n\nScenario: A bar at closing time.\n\nMia:\n*She smiles.* Staying?\n\n"
          "Tom:\nSure.\n\nTwo lines\n\nMia:\nGood.\n")

    def test_roleplay(self):
        b = chats.parse_txt(self.RP, ["cydonia-24b"])
        self.assertEqual(b["mode"], "roleplay")
        self.assertEqual(b["model"], "cydonia-24b")
        c = b["character"]
        self.assertEqual((c["name"], c["scenario"], c["greeting"], c["userName"]), ("Mia", "A bar at closing time.", "*She smiles.* Staying?", "Tom"))
        self.assertEqual(b["messages"], [{"role": "user", "content": "Sure.\n\nTwo lines"}, {"role": "assistant", "content": "Good."}])
        self.assertTrue(chats.clean(b)["title"].startswith("Mia: Sure."))

    def test_plain(self):
        t = "Chat with cydonia-24b\r\n2026-12-19 17:00 · cydonia-24b\r\n\r\nYou:\r\nHi\r\n\r\ncydonia-24b:\r\nHello!\r\n"
        b = chats.parse_txt(t, ["cydonia-24b"])
        self.assertEqual(b["mode"], "plain")
        self.assertEqual([m["role"] for m in b["messages"]], ["user", "assistant"])

    def test_not_a_chat(self):
        for t in ("hello", "", "Chat with Mia\n2026\n\n"):
            with self.assertRaises(ValueError):
                chats.parse_txt(t)


class Rating(unittest.TestCase):
    def test_rating(self):
        s = {"status": "done", "text": "a"}
        story.patch(s, {"rating": 4})
        self.assertEqual(s["rating"], 4)
        story.patch(s, {"rating": 0})
        self.assertIsNone(s["rating"])
        for bad in (6, -1, "x"):
            with self.assertRaises(ValueError):
                story.patch(s, {"rating": bad})

    def test_rating_while_writing(self):
        s = {"status": next(iter(story.RUNNING)), "text": "a"}
        story.patch(s, {"rating": 5})
        self.assertEqual(s["rating"], 5)
        with self.assertRaises(ValueError):
            story.patch(s, {"rating": 3, "title": "t"})


if __name__ == "__main__":
    unittest.main()
