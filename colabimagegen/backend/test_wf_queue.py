"""Workflows queue: a run started while another goes on waits its turn, then runs; the GPU is stopped once."""
import os
import tempfile
import threading
import time
import unittest

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402


class QueueTest(unittest.TestCase):
    def setUp(self):
        app.WORKFLOWS.clear()
        self.stops = []
        self.gate = threading.Event()
        self.order = []
        self._saved = (app._wf_images, app._wf_gpu, app.B.stop, app.B.state, app._wf_clean, app._wf_ideas, app.promptai.candidates)
        app.B.state = "ready"
        app._wf_gpu = lambda w: None
        app.B.stop = lambda msg="": self.stops.append(msg)

        def images(w, x):
            self.order.append(x["album"])
            self.gate.wait(5)
            x["done"] = x["count"]
        app._wf_images = images
        app._wf_clean = lambda body: ([], [dict(album=a, kind="image", count=1, prompt="p", loras=[], model="m")
                                           for a in body["albums"]])
        app._wf_ideas = lambda it: (["p"], None)
        app.promptai.candidates = lambda *a, **k: None

    def tearDown(self):
        self.gate.set()
        (app._wf_images, app._wf_gpu, app.B.stop, app.B.state, app._wf_clean, app._wf_ideas, app.promptai.candidates) = self._saved

    def wait(self, cond, t=5):
        end = time.time() + t
        while time.time() < end and not cond():
            time.sleep(0.05)
        self.assertTrue(cond())

    def test_second_run_waits_then_runs_and_gpu_stops_once(self):
        a = app._start_workflow({"albums": ["A"], "auto_gpu": True}, source="agent")
        app.WORKFLOWS[a["id"]]["started_gpu"] = True
        self.assertEqual(a["status"], "running")
        b = app._start_workflow({"albums": ["B"], "auto_gpu": True}, source="agent")
        self.assertEqual(b["status"], "queued")
        c = app._start_workflow({"albums": ["C"], "auto_gpu": True}, source="agent")
        app.cancel_workflow(c["id"])
        self.assertEqual(app.WORKFLOWS[c["id"]]["status"], "cancelled")
        self.gate.set()
        self.wait(lambda: app.WORKFLOWS[b["id"]]["status"] == "done")
        self.assertEqual(app.WORKFLOWS[a["id"]]["status"], "done")
        self.assertEqual(self.order, ["A", "B"])
        self.assertEqual(len(self.stops), 1)  # only the last run stops the GPU, as the first started it


if __name__ == "__main__":
    unittest.main()
