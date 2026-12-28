"""Find: video LoRAs only (synthetic data)."""
import os
import sys
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import search  # noqa: E402


def item(i, base):
    return {"id": i, "name": f"lora {i}", "tags": [], "stats": {},
            "modelVersions": [{"id": i * 10, "name": "v1", "baseModel": base, "files": [], "images": []}]}


class Video(unittest.TestCase):
    def test_video_only(self):
        d = {"items": [item(1, "SDXL 1.0"), item(2, "Wan Video 2.2 I2V-A14B"), item(3, "Wan Video 2.2 TI2V-5B")]}
        with mock.patch.object(search.civitai, "_get", return_value=d) as g:
            out = search.search_civitai("civitai.com", "x", "loras", video="all")
        self.assertEqual([x["id"] for x in out["items"]], ["2", "3"])
        self.assertIn("baseModels=Wan+Video+2.2+TI2V-5B", g.call_args[0][0])

    def test_default_keeps_all(self):
        d = {"items": [item(1, "SDXL 1.0"), item(2, "Wan Video 2.2 I2V-A14B")]}
        with mock.patch.object(search.civitai, "_get", return_value=d) as g:
            out = search.search_civitai("civitai.com", "x", "loras")
        self.assertEqual(len(out["items"]), 2)
        self.assertNotIn("baseModels", g.call_args[0][0])


class Size(unittest.TestCase):
    def test_small_and_big(self):
        d = {"items": [item(2, "Wan Video 2.2 I2V-A14B"), item(3, "Wan Video 2.2 TI2V-5B")]}
        for v, want in (("5b", ["3"]), ("14b", ["2"])):
            with mock.patch.object(search.civitai, "_get", return_value=d):
                self.assertEqual([x["id"] for x in search.search_civitai("civitai.com", "", "loras", video=v)["items"]], want)


if __name__ == "__main__":
    unittest.main()
