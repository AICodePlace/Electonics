import os
import tempfile
import unittest
from unittest import mock

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402

VIEW = [{"name": "big", "role": "prompt", "size_gb": 5.6, "state": "ready"},
        {"name": "small", "role": "prompt", "size_gb": 2.7, "state": "ready"},
        {"name": "rp", "role": "chat", "size_gb": 7.5, "state": "off"}]


class RealGpu(unittest.TestCase):
    def setUp(self):
        self.old = app.B.gpu
        self.addCleanup(setattr, app.B, "gpu", self.old)

    def test_t4_given_for_l4(self):
        app.B.gpu = "L4"
        app.real_gpu("Tesla T4, 14.5/15.0 GB used")
        self.assertEqual(app.B.gpu, "T4")
        self.assertIn("T4 instead of the L4", list(app.EVENTS)[-1]["text"])
        app.real_gpu("NVIDIA L4, 1/22.5 GB used")
        self.assertEqual(app.B.gpu, "L4")

    def test_room_on_a_t4(self):
        app.B.gpu = "T4"
        with mock.patch.object(app, "llm_view", return_value=VIEW), mock.patch.object(app, "_stop_llm") as stop:
            app._make_room_for_pictures()
        stop.assert_called_once_with("big", None)
        app.B.gpu = "L4"
        with mock.patch.object(app, "llm_view", return_value=VIEW), mock.patch.object(app, "_stop_llm") as stop:
            app._make_room_for_pictures()
        stop.assert_not_called()


if __name__ == "__main__":
    unittest.main()
