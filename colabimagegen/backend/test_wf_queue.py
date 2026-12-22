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
            x["status"] = "making"  # as _wf_images does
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


    def test_pause_then_start_goes_on_with_the_rest(self):
        a = app._start_workflow({"albums": ["A", "B"], "auto_gpu": False})
        self.wait(lambda: self.order == ["A"])
        app.pause_workflow(a["id"])
        self.gate.set()
        self.wait(lambda: app.WORKFLOWS[a["id"]]["status"] == "paused")
        self.assertEqual([x["status"] for x in app.WORKFLOWS[a["id"]]["images"]], ["done", "waiting"])
        self.assertEqual(self.stops, [])  # a pause leaves the GPU on
        app.resume_workflow(a["id"])
        self.wait(lambda: app.WORKFLOWS[a["id"]]["status"] == "done")
        self.assertEqual(self.order, ["A", "B"])

    def test_paused_waiting_run_keeps_its_place_and_sets_can_change(self):
        a = app._start_workflow({"albums": ["A"], "auto_gpu": False})
        b = app._start_workflow({"albums": ["B"], "auto_gpu": False})
        app.pause_workflow(b["id"])
        self.assertEqual(app.WORKFLOWS[b["id"]]["status"], "paused")
        app._wf_clean = lambda body: ([], [dict(album=x["albums"][0], kind="image", count=1, prompt="p", loras=[], model="m")
                                           for x in body["images"]])
        app.edit_workflow_set(b["id"], 0, {"albums": ["B2"]})
        self.assertEqual(app.WORKFLOWS[b["id"]]["images"][0]["album"], "B2")
        with self.assertRaises(app.HTTPException):  # A has started: it can't change
            app.edit_workflow_set(a["id"], 0, {"albums": ["X"]})
        app.resume_workflow(b["id"])
        self.gate.set()
        self.wait(lambda: app.WORKFLOWS[b["id"]]["status"] == "done")
        self.assertEqual(self.order, ["A", "B2"])

    def test_rerun_makes_a_new_run(self):
        self.gate.set()
        a = app._start_workflow({"albums": ["A"], "auto_gpu": False})
        self.wait(lambda: app.WORKFLOWS[a["id"]]["status"] == "done")
        app._wf_clean = lambda body: ([], [dict(x, status=None) for x in body["images"]])
        r = app.rerun_workflow(a["id"])
        self.assertNotEqual(r["id"], a["id"])
        self.wait(lambda: app.WORKFLOWS[r["id"]]["status"] == "done")
        self.assertEqual(self.order, ["A", "A"])


    def test_copy_waits_for_start_and_sets_can_be_deleted(self):
        self.gate.set()
        a = app._start_workflow({"albums": ["A", "B"], "auto_gpu": False})
        self.wait(lambda: app.WORKFLOWS[a["id"]]["status"] == "done")
        app._wf_clean = lambda body: ([], [dict(x, status=None) for x in body["images"]])
        c = app.copy_workflow(a["id"])
        time.sleep(0.3)
        self.assertEqual(app.WORKFLOWS[c["id"]]["status"], "paused")  # never starts by itself
        self.assertEqual(self.order, ["A", "B"])
        app.delete_workflow_set(c["id"], 0)
        self.assertEqual([x["album"] for x in app.WORKFLOWS[c["id"]]["images"]], ["B"])
        with self.assertRaises(app.HTTPException):  # A is done: its sets stay
            app.delete_workflow_set(a["id"], 0)
        app.resume_workflow(c["id"])
        self.wait(lambda: app.WORKFLOWS[c["id"]]["status"] == "done")
        self.assertEqual(self.order, ["A", "B", "B"])


    def test_a_gpu_the_owner_started_stays_on(self):
        self.gate.set()
        a = app._start_workflow({"albums": ["A"], "auto_gpu": True})  # GPU already on: the run did not start it
        self.wait(lambda: app.WORKFLOWS[a["id"]]["status"] == "done")
        c = app._start_workflow({"albums": ["C"], "auto_gpu": True})
        app.cancel_workflow(c["id"])
        time.sleep(0.3)
        self.assertEqual(self.stops, [])


if __name__ == "__main__":
    unittest.main()
