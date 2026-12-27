import os
import tempfile
import unittest
from unittest import mock

os.environ.setdefault("IMGGEN_DATA", tempfile.mkdtemp())
os.environ.setdefault("IMGGEN_API_KEY", "testkey-1234567890abc")
import app  # noqa: E402
from fastapi import HTTPException  # noqa: E402

WEB = "[?] gpu-l4-s-abc | Hardware: L4 | Shape: Standard | Variant: GPU"
OURS = "[imggen] gpu-t4-s-def | Hardware: T4 | Shape: Standard | Variant: GPU"


class Adopt(unittest.TestCase):
    def test_parse(self):
        web, ours = app.parse_sessions(WEB + "\n" + OURS)
        self.assertTrue(web["adoptable"])
        self.assertFalse(web["joinable"])
        self.assertFalse(ours["adoptable"])
        cpu = app.parse_sessions("[?] cpu-x | Hardware: CPU | Shape: Standard | Variant: DEFAULT")[0]
        self.assertFalse(cpu["adoptable"])

    def test_adopt_starts_on_it(self):
        with mock.patch.object(app, "list_sessions", return_value=app.parse_sessions(WEB)), \
             mock.patch.object(app.imggen, "adopt_session") as ad, mock.patch.object(app, "use_session"), \
             mock.patch.object(app.B, "start") as st, mock.patch.object(app.B, "state", "off"):
            app.colab_session_join("gpu-l4-s-abc")
        ad.assert_called_once_with("gpu-l4-s-abc", app.DEFAULT_SESSION, "L4")
        st.assert_called_once_with("L4")

    def test_refused_when_imggen_has_one(self):
        with mock.patch.object(app, "list_sessions", return_value=app.parse_sessions(WEB + "\n" + OURS)), \
             mock.patch.object(app.imggen, "adopt_session") as ad, mock.patch.object(app.B, "state", "off"):
            with self.assertRaises(HTTPException) as e:
                app.colab_session_join("gpu-l4-s-abc")
        self.assertEqual(e.exception.status_code, 409)
        ad.assert_not_called()


if __name__ == "__main__":
    unittest.main()
