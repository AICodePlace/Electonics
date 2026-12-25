import os
import tempfile
import unittest
from pathlib import Path
from unittest import mock

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402
from fastapi import HTTPException  # noqa: E402


class LlmManage(unittest.TestCase):
    def setUp(self):
        p = mock.patch.object(app, "LLM_EDITS_FILE", Path(tempfile.mkdtemp()) / "llms.json")
        p.start()
        self.addCleanup(p.stop)
        self.names = list(app._llm_cfg()["llms"])
        self.roles = {n: m.get("role", "chat") for n, m in app._llm_cfg()["llms"].items()}

    def test_remove_rename_restore(self):
        n = next(x for x in self.names if sum(r == self.roles[x] for r in self.roles.values()) > 1)
        app.llm_manage_edit(n, {"removed": True, "title": "Mine"})
        self.assertNotIn(n, app._llm_cfg()["llms"])
        self.assertNotIn(n, [m["name"] for m in app.llm_view({})])
        row = next(m for m in app.llm_manage_list()["models"] if m["name"] == n)
        self.assertEqual((row["removed"], row["title"]), (True, "Mine"))
        app.llm_manage_edit(n, {"removed": False, "title": ""})
        self.assertIn(n, app._llm_cfg()["llms"])
        self.assertNotEqual(app._llm_cfg()["llms"][n]["title"], "Mine")

    def test_last_of_a_role_stays(self):
        role = self.roles[self.names[0]]
        same = [n for n in self.names if self.roles[n] == role]
        for n in same[:-1]:
            app.llm_manage_edit(n, {"removed": True})
        with self.assertRaises(HTTPException):
            app.llm_manage_edit(same[-1], {"removed": True})
        with self.assertRaises(HTTPException):
            app.llm_manage_edit("no-such-model", {"title": "x"})


if __name__ == "__main__":
    unittest.main()
