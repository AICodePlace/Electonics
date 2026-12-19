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
