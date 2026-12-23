"""Start with: Agent: the VM gets "preload": False and the agent's chat model is loaded; the picture model unloads."""
import os
import tempfile
import unittest
from unittest import mock

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402
from fastapi import HTTPException  # noqa: E402


class StartWith(unittest.TestCase):
    def setUp(self):
        self.saved = dict(app.B.settings)
        p = mock.patch.object(app, "SETTINGS_FILE", mock.MagicMock())
        p.start()
        self.addCleanup(p.stop)

    def tearDown(self):
        app.B.settings.clear()
        app.B.settings.update(self.saved)

    def test_setting_and_vm_config(self):
        self.assertTrue(app.imggen.CONFIG_PROVIDER()["preload"])
        self.assertEqual(app.put_settings({"start_with": "agent"})["start_with"], "agent")
        self.assertFalse(app.imggen.CONFIG_PROVIDER()["preload"])
        with self.assertRaises(HTTPException):
            app.put_settings({"start_with": "video"})
        app.put_settings({"start_with": "pictures"})
        self.assertTrue(app.imggen.CONFIG_PROVIDER()["preload"])

    def test_agent_model_started(self):
        with mock.patch.object(app.AGENT_CHATS, "list", return_value=[{"model": "qwen35-9b-prompt", "updated": 5}]), \
                mock.patch.object(app, "_agent_model", side_effect=lambda w: w), \
                mock.patch.object(app, "_start_llm") as start:
            app.start_agent_model()
        start.assert_called_once_with("qwen35-9b-prompt")


if __name__ == "__main__":
    unittest.main()
