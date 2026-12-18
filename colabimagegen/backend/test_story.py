"""Tests for the story record logic (synthetic data only). Run: python3 -m unittest backend/test_story.py"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import story  # noqa: E402


def rec(**kw):
    s = {"id": "a", "status": "done", "title": "Old", "text": "p1\n\np2\n\np3", "kept": False, "bookmark": None}
    s.update(kw)
    return s


class Patch(unittest.TestCase):
    def test_title_stripped_and_capped(self):
        s = story.patch(rec(), {"title": "  New title  "})
        self.assertEqual(s["title"], "New title")
        self.assertEqual(len(story.patch(rec(), {"title": "x" * 300})["title"]), 120)

    def test_empty_title_keeps_old(self):
        self.assertEqual(story.patch(rec(), {"title": "   "})["title"], "Old")

    def test_text_edit_keeps_previous(self):
        s = story.patch(rec(), {"text": "new"})
        self.assertEqual(s["text"], "new")
        self.assertEqual(s["prev_text"], "p1\n\np2\n\np3")
        self.assertIsNotNone(s["edited"])

    def test_kept(self):
        self.assertIs(story.patch(rec(), {"kept": True})["kept"], True)

    def test_bookmark_clamped(self):
        self.assertEqual(story.patch(rec(), {"bookmark": 1})["bookmark"], 1)
        self.assertEqual(story.patch(rec(), {"bookmark": 99})["bookmark"], 2)
        self.assertEqual(story.patch(rec(), {"bookmark": -4})["bookmark"], 0)
        self.assertIsNone(story.patch(rec(bookmark=1), {"bookmark": None})["bookmark"])

    def test_text_edit_clamps_bookmark(self):
        self.assertEqual(story.patch(rec(bookmark=2), {"text": "only one"})["bookmark"], 0)

    def test_running_refused(self):
        for st in ("waiting", "starting", "writing"):
            with self.assertRaises(ValueError):
                story.patch(rec(status=st), {"title": "x"})


class Restore(unittest.TestCase):
    def test_restore_swaps(self):
        s = story.patch(rec(), {"text": "new"})
        story.patch(s, {"restore": True})
        self.assertEqual(s["text"], "p1\n\np2\n\np3")
        self.assertEqual(s["prev_text"], "new")
        story.patch(s, {"restore": True})
        self.assertEqual(s["text"], "new")

    def test_restore_without_previous_refused(self):
        with self.assertRaises(ValueError):
            story.patch(rec(), {"restore": True})

    def test_restore_clamps_bookmark(self):
        s = story.patch(rec(), {"text": "one"})
        story.patch(s, {"bookmark": 0})
        s["prev_text"] = "a"
        s["bookmark"] = 5
        story.patch(s, {"restore": True})
        self.assertEqual(s["bookmark"], 0)


class CoverIdea(unittest.TestCase):
    def test_uses_characters_and_plot(self):
        idea = story.cover_idea({"title": "T", "women": "Ana, 30", "men": "Leo, 33", "plot": "storm"})
        for part in ("Ana, 30", "Leo, 33", "storm", "21"):
            self.assertIn(part, idea)


class Prune(unittest.TestCase):
    def test_no_limit_keeps_all(self):
        recs = [{"id": f"u{i}", "created": i, "kept": False} for i in range(100)]
        self.assertEqual(len(story.prune(recs, None)), 100)

    def test_kept_never_pruned(self):
        recs = [{"id": f"u{i}", "created": i, "kept": False} for i in range(40)]
        recs += [{"id": f"k{i}", "created": -i, "kept": True} for i in range(3)]
        out = story.prune(recs, 30)
        ids = {r["id"] for r in out}
        self.assertEqual(len(out), 33)
        self.assertTrue({"k0", "k1", "k2"} <= ids)
        self.assertNotIn("u0", ids)
        self.assertIn("u39", ids)


class Paragraphs(unittest.TestCase):
    def test_split(self):
        self.assertEqual(story.paragraphs("a\n\n\nb\n\n  \nc"), ["a", "b", "c"])
        self.assertEqual(story.paragraphs(""), [])


class Rewrite(unittest.TestCase):
    def test_title_numbered(self):
        self.assertEqual(story.rewrite_title("Rome nights", 1), "1 Rome nights")
        self.assertEqual(story.rewrite_title("1 Rome nights", 2), "2 Rome nights")
        self.assertEqual(story.rewrite_title("", 1), "1 Story")

    def test_chunks_keep_every_paragraph(self):
        paras = [("w " * 300).strip() for _ in range(5)] + ["short end"]
        chunks = story.rewrite_chunks("\n\n".join(paras), size=700)
        self.assertEqual(len(chunks), 2)  # 900 words, then 600 + the short end joined to it
        self.assertEqual(sum(story.paragraphs(c).__len__() for c in chunks), 6)
        self.assertEqual(story.rewrite_chunks("one paragraph"), ["one paragraph"])

    def test_messages_mark_the_last_section(self):
        last = story.rewrite_messages("a woman of 30", "", "plot", 1000, "draft", 2, 2, "done so far")[-1]["content"]
        self.assertIn("last section", last)
        self.assertIn("draft", last)
        first = story.rewrite_messages("a woman of 30", "", "plot", 1000, "draft", 1, 2, "")
        self.assertNotIn("assistant", [m["role"] for m in first])


class FromChat(unittest.TestCase):
    def test_transcript_names_each_side(self):
        t = story.chat_transcript([{"role": "assistant", "content": "Hi.\n\nWelcome."}, {"role": "user", "content": " "},
                                   {"role": "user", "content": "Hello"}], "Mia", "You")
        self.assertEqual(t, "Mia: Hi.\nWelcome.\n\nYou: Hello")
        self.assertEqual(story.chat_transcript([], "Mia", "You"), "")

    def test_plot_has_character_and_scenario(self):
        p = story.chat_plot("Mia", "a 28-year-old bartender", "closing time", "You")
        self.assertIn("Mia: a 28-year-old bartender", p)
        self.assertIn("Scenario: closing time", p)


class OwnParts(unittest.TestCase):
    def test_numbered_plot_is_the_plan(self):
        plot = "A rainy night at the hotel.\n1. They meet at the bar.\n2) He walks her to her room;\nshe invites him in.\nPart 3: The morning after."
        self.assertEqual(story.plot_parts(plot), ["They meet at the bar.", "He walks her to her room; she invites him in.",
                                                  "The morning after."])

    def test_not_a_plan(self):
        self.assertEqual(story.plot_parts("They meet at 9. Then dinner."), [])
        self.assertEqual(story.plot_parts("1. Only one part"), [])
        self.assertEqual(story.plot_parts("1. A\n3. C"), [])

    def test_length_and_messages(self):
        self.assertEqual(story.words_with_parts(1000, 6), 2100)
        self.assertEqual(story.words_with_parts(5000, 3), 5000)
        beats = ["They meet.", "They kiss."]
        m = story.messages("Anna, 30", "", "1. They meet.\n2. They kiss.", 1000, 2, 2, "Earlier text.", beats, "", True)
        self.assertIn("Part 2 must show exactly this", m[-1]["content"])
        self.assertIn("They kiss.", m[-1]["content"])
        self.assertEqual(story.title_of("1. They meet at the bar\n2. x", "", ""), "They meet at the bar")


if __name__ == "__main__":
    unittest.main()
