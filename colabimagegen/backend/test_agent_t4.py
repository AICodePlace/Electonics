"""On a T4 the agent's runs wait paused for the owner's Start; the GPU type is read back after a resume."""
import os
import tempfile
import unittest
from unittest import mock

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402

BODY = {"stories": [], "images": [{"album": "A", "count": 3, "kind": "image"}]}


class AgentOnT4(unittest.TestCase):
    def run_on(self, gpu):
        made = {}

        def start(body, source=None, paused=False):
            made["paused"] = paused
            return {"id": "w9", "status": "paused" if paused else "queued", "at": None, "stories": [],
                    "images": [dict(x, real_person=False) for x in body["images"]]}

        with mock.patch.object(app.B, "state", "ready"), mock.patch.object(app.B, "gpu", gpu), \
                mock.patch.object(app, "_agent_workflow_body", return_value=BODY), \
                mock.patch.object(app, "_wf_not_twice"), mock.patch.object(app, "_start_workflow", side_effect=start):
            r = app._agent_tool("run_workflow", {"sets": []}, {"mode": "sex", "gpu": gpu, "length": "short"})
        return made["paused"], r

    def test_t4_makes_paused_runs(self):
        paused, r = self.run_on("T4")
        self.assertTrue(paused)
        self.assertEqual(r["made"], "w9")
        self.assertIn("Start", r["status"])

    def test_l4_starts_them(self):
        paused, r = self.run_on("L4")
        self.assertFalse(paused)
        self.assertEqual(r["started"], "w9")

    def test_gpu_from_name(self):
        self.assertEqual(app.gpu_from_name("Tesla T4, 1.2/15.0 GB used"), "T4")
        self.assertEqual(app.gpu_from_name("NVIDIA L4, 3.0/22.5 GB used"), "L4")
        self.assertEqual(app.gpu_from_name("NVIDIA A100-SXM4-40GB, 1.0/39.6 GB used"), "A100")
        self.assertEqual(app.gpu_from_name("NVIDIA A100-SXM4-80GB, 1.0/79.2 GB used"), "A100-80")
        self.assertIsNone(app.gpu_from_name(None))

    def test_paused_copy_counts_as_same_run(self):
        saved = dict(app.WORKFLOWS)
        app.WORKFLOWS.clear()
        app.WORKFLOWS["p1"] = {"id": "p1", "status": "paused", "stories": [],
                               "images": [{"prompt": "p", "model": "m", "album": "A", "count": 2}]}
        try:
            with self.assertRaises(ValueError):
                app._wf_not_twice({"stories": [], "images": [{"prompt": "p", "model": "m", "album": "A", "count": 2}]})
        finally:
            app.WORKFLOWS.clear()
            app.WORKFLOWS.update(saved)


if __name__ == "__main__":
    unittest.main()
