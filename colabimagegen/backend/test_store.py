"""Tests for the JSON list store and the cast/template/chapter/scene helpers (synthetic data only).
Run: python3 -m unittest backend/test_store.py"""
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import jsonstore  # noqa: E402
import story  # noqa: E402


class Store(unittest.TestCase):
    def test_crud_and_seed(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "x.json")
            st = jsonstore.JsonList(path, seed=[{"name": "A"}])
            items = st.list()
            self.assertEqual([i["name"] for i in items], ["A"])
            self.assertTrue(items[0]["id"])
            b = st.upsert({"name": "B"})
            st.upsert({"id": b["id"], "name": "B2"})
            self.assertEqual(sorted(i["name"] for i in jsonstore.JsonList(path).list()), ["A", "B2"])
            self.assertTrue(st.delete(b["id"]))
            self.assertFalse(st.delete("nope"))
            self.assertEqual(len(jsonstore.JsonList(path, seed=[{"name": "Z"}]).list()), 1)  # seed only once


class Character(unittest.TestCase):
    def test_valid(self):
        c = story.validate_character({"name": " Elena ", "gender": "woman", "age": "32", "looks": "tall"})
        self.assertEqual((c["name"], c["age"], c["gender"]), ("Elena", 32, "woman"))

    def test_age_and_gender(self):
        for bad in ({"name": "A", "gender": "woman", "age": 18}, {"name": "A", "gender": "woman"},
                    {"name": "A", "gender": "cat", "age": 30}, {"name": "", "gender": "man", "age": 30}):
            with self.assertRaises(ValueError):
                story.validate_character(bad)

    def test_text(self):
        t = story.character_text({"name": "Elena", "gender": "woman", "age": 32, "looks": "tall, green eyes",
                                  "personality": "confident", "style": ""})
        self.assertEqual(t, "Elena, 32, woman: tall, green eyes; confident")


class Template(unittest.TestCase):
    def test_fill(self):
        self.assertEqual(story.fill_template("{character} in {place}, {light}", {"character": "Elena, 32", "place": "a bar"}),
                         "Elena, 32 in a bar")
        self.assertEqual(story.fill_template("photo, {a}, {b}, sharp", {}), "photo, sharp")
        self.assertEqual(story.slots_of("x {a} y {b} {a}"), ["a", "b"])


class Chapter(unittest.TestCase):
    def test_title(self):
        self.assertEqual(story.chapter_title("Storm night", 2), "Storm night — Part 2")
        self.assertEqual(story.chapter_title("Storm night — Part 2", 3), "Storm night — Part 3")

    def test_with_previous(self):
        self.assertEqual(story.with_previous("notes", ""), "notes")
        t = story.with_previous("", "they kissed.")
        self.assertIn("they kissed.", t)
        self.assertIn("new", t.lower())


class Scenes(unittest.TestCase):
    def test_parse(self):
        txt = 'Here: [{"p": 2, "scene": "On the balcony at night"}, {"p": 99, "scene": "x"}, {"p": 5, "scene": ""}]'
        self.assertEqual(story.parse_scenes(txt, 10, 4), [{"p": 2, "scene": "On the balcony at night"}])
        self.assertEqual(story.parse_scenes("3. A rainy street\n7: The hotel bar", 10, 4),
                         [{"p": 3, "scene": "A rainy street"}, {"p": 7, "scene": "The hotel bar"}])
        self.assertEqual(story.parse_scenes("nothing useful", 10, 4), [])

    def test_messages_shorten(self):
        paras = [("word " * 200).strip() for _ in range(100)]
        m = story.scenes_messages("Elena", "Marco", "\n\n".join(paras), 6)
        body = m[-1]["content"]
        self.assertIn("6", body)
        self.assertLess(len(body.split()), 4000)


if __name__ == "__main__":
    unittest.main()
