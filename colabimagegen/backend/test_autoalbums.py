import tempfile
import unittest
from pathlib import Path

import autoalbums as aa


def meta(prompt, *loras):
    return {"prompt": prompt, "loras": [[n, 0.8] for n in loras]}


class AutoAlbumsTest(unittest.TestCase):
    def test_words_start_a_word_any_case(self):
        rules = [{"album": "Anal", "words": ["anal"], "not": []}, {"album": "Pregnant", "words": ["pregnan"], "not": []}]
        got = aa.AutoAlbums.match(rules, [("a", meta("ANAL sex")), ("b", meta("banal talk")),
                                          ("c", meta("a Pregnant woman")), ("d", meta("x", "pregnant-pony"))])
        self.assertEqual(got, {"Anal": ["a"], "Pregnant": ["c", "d"]})

    def test_not_words_keep_a_picture_out(self):
        solo = [r for r in aa.DEFAULT_RULES if r["album"] == "Solo"]
        got = aa.AutoAlbums.match(solo, [("a", meta("woman, solo, masturbating")), ("b", meta("solo woman and a man"))])
        self.assertEqual(got, {"Solo": ["a"]})

    def test_clean(self):
        d = aa.clean({"rules": [{"album": " Beach  ", "words": "Sand, SEA ,sand"}, {"album": "", "words": ""}]})
        self.assertEqual(d["rules"], [{"album": "Beach", "words": ["sand", "sea"], "not": []}])
        with self.assertRaises(ValueError):
            aa.clean({"rules": [{"album": "X", "words": ""}]})
        with self.assertRaises(ValueError):
            aa.clean({"rules": [{"album": "", "words": "a"}]})

    def test_defaults_then_saved(self):
        s = aa.AutoAlbums(Path(tempfile.mkdtemp()) / "auto.json")
        self.assertTrue(s.get()["enabled"])
        self.assertEqual(len(s.get()["rules"]), len(aa.DEFAULT_RULES))
        s.put({"enabled": False, "rules": [{"album": "A", "words": ["a"]}]})
        self.assertEqual(s.get(), {"enabled": False, "rules": [{"album": "A", "words": ["a"], "not": []}]})


if __name__ == "__main__":
    unittest.main()
