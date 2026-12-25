import os
import tempfile
import unittest
from types import SimpleNamespace
from unittest import mock

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402


class Fallback(unittest.TestCase):
    def test_chain_and_args(self):
        self.assertEqual(app.fallback_chain("G4"), ["G4", "A100-80", "A100", "L4", "T4"])
        self.assertEqual(app.fallback_chain("L4"), ["L4", "T4"])
        self.assertEqual(app.fallback_chain("G4", enabled=False), ["G4"])
        self.assertEqual(app.gpu_args("T4", True), ["--gpu", "T4", "--high-mem"])
        self.assertEqual(app.gpu_args("L4", True), ["--gpu", "L4"])
        self.assertEqual(app.gpu_args("A100-80", True), ["--gpu", "A100", "--high-mem"])
        self.assertIn("G4", app.GPUS)

    def test_g4_from_the_vm(self):
        self.assertEqual(app.gpu_from_name("NVIDIA RTX PRO 6000 Blackwell Server Edition, 2/95.6 GB used"), "G4")

    def test_start_tries_the_next(self):
        calls = []

        def colab(*args, **kw):
            calls.append(args)
            ok = "A100" in args and "--high-mem" not in args  # the G4 and the A100 80GB are refused
            return SimpleNamespace(returncode=0 if ok else 1, stdout="", stderr="" if ok else "HTTP 503 no capacity")

        b = app.B
        old = (b.settings.copy(), b.gpu, b.state)
        self.addCleanup(lambda: (b.settings.clear(), b.settings.update(old[0]), setattr(b, "gpu", old[1]), setattr(b, "state", old[2])))
        b.settings.update(fallback=True, high_mem=False)
        b.stop_requested = False
        with mock.patch.object(app.imggen, "session_listed", return_value=False), \
                mock.patch.object(app.imggen, "colab", side_effect=colab), \
                mock.patch.object(app, "retry", side_effect=RuntimeError("stop here")):
            b._bring_up("G4")
        self.assertEqual([c[c.index("--gpu") + 1] for c in calls], ["G4", "A100", "A100"])
        self.assertEqual(b.gpu, "A100")
        self.assertTrue(any("started an A100 instead" in e["text"] or "No G4 was free" in e["text"] for e in app.EVENTS))

    def test_no_fallback_on_login_errors(self):
        b = app.B
        old = (b.settings.copy(), b.gpu, b.state)
        self.addCleanup(lambda: (b.settings.clear(), b.settings.update(old[0]), setattr(b, "gpu", old[1]), setattr(b, "state", old[2])))
        b.settings.update(fallback=True)
        b.stop_requested = False
        with mock.patch.object(app.imggen, "session_listed", return_value=False), \
                mock.patch.object(app.imggen, "colab", return_value=SimpleNamespace(returncode=1, stdout="", stderr="Not logged in: run colab auth")) as c:
            b._bring_up("L4")
        self.assertEqual(c.call_count, 1)
        self.assertEqual(b.state, "error")


class Listed(unittest.TestCase):
    def test_slow_answer_is_not_yes(self):
        with mock.patch.object(app.imggen, "colab", side_effect=app.imggen.ColabTimeout("slow")):
            self.assertFalse(app.imggen.session_listed())
        out = SimpleNamespace(returncode=0, stdout="[imggen] gpu-t4-s-x | Hardware: T4", stderr="")
        with mock.patch.object(app.imggen, "colab", return_value=out):
            self.assertTrue(app.imggen.session_listed())
        with mock.patch.object(app.imggen, "colab", return_value=SimpleNamespace(returncode=0, stdout="", stderr="")):
            self.assertFalse(app.imggen.session_listed())


if __name__ == "__main__":
    unittest.main()
