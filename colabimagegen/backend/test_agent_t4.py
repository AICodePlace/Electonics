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


class PromptModelOnT4(unittest.TestCase):
    LLMS = [{"name": "qwen35-9b-prompt", "role": "prompt", "size_gb": 5.6, "state": "ready"},
            {"name": "qwen35-4b-prompt", "role": "prompt", "size_gb": 2.7, "state": "off"},
            {"name": "cydonia-24b", "role": "chat", "size_gb": 14.3, "state": "off"}]

    def pick(self, gpu, name):
        with mock.patch.object(app.B, "gpu", gpu), mock.patch.object(app, "llm_view", return_value=self.LLMS), \
                mock.patch.object(app, "background") as bg, mock.patch.object(app, "_llm_mark"):
            return app.prompt_model_for_gpu(name), bg.call_count

    def test_t4_uses_the_small_one_and_unloads_the_big(self):
        self.assertEqual(self.pick("T4", "qwen35-9b-prompt"), ("qwen35-4b-prompt", 1))

    def test_other_gpus_keep_the_choice(self):
        self.assertEqual(self.pick("L4", "qwen35-9b-prompt"), ("qwen35-9b-prompt", 0))

    def test_a_chat_model_stays(self):
        self.assertEqual(self.pick("T4", "cydonia-24b"), ("cydonia-24b", 0))


if __name__ == "__main__":
    unittest.main()
