import unittest

import civitai


class Triggers(unittest.TestCase):
    def test_plain(self):
        self.assertEqual(civitai._triggers(["a, b", "b, c"]), ["a", "b", "c"])

    def test_lora_tag_with_choices(self):
        self.assertEqual(civitai._triggers(["<lora:x:{0.6|0.7}> tok, red hat"]), ["tok", "red hat"])

    def test_groups_with_commas_keep_whole(self):
        self.assertEqual(civitai._triggers(["tok, {red, big|blue} hat, {x|{y|z}} w"]), ["tok", "red", "big hat", "x w"])
        for w in civitai._triggers(["{a, b|c} {d|e, f}, g"]):
            self.assertNotRegex(w, r"[{}|]")


if __name__ == "__main__":
    unittest.main()
