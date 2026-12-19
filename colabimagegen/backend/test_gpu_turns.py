"""Tests for the GPU turns (who waits for whom). Run: python3 -m unittest backend/test_gpu_turns.py"""
import os
import sys
import threading
import time
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from gpu_turns import Turns  # noqa: E402


class TurnsTest(unittest.TestCase):
    def test_pictures_wait_for_chat_then_run(self):
        t, log, notes = Turns(), [], []
        go = threading.Event()

        def story():
            with t.use("chat"):
                log.append("story start")
                go.wait(2)
                log.append("story end")

        th = threading.Thread(target=story)
        th.start()
        time.sleep(0.1)

        def picture():
            with t.use("pictures", note=notes.append):
                log.append("picture")

        tp = threading.Thread(target=picture)
        tp.start()
        time.sleep(0.2)
        self.assertEqual(log, ["story start"])
        self.assertEqual(notes, ["waiting for the chat model to finish"])
        go.set()
        th.join(5)
        tp.join(5)
        self.assertEqual(log, ["story start", "story end", "picture"])

    def test_join_same_side_and_nested(self):
        t = Turns()
        with t.use("chat"):
            with t.use("chat"):  # a story's part inside the story's turn
                self.assertEqual(t.busy("chat"), 2)
        self.assertEqual(t.busy("chat"), 0)

    def test_fair_order(self):
        """A picture asked first; a chat waiting behind it must not be overtaken by a later chat."""
        t, log = Turns(), []
        hold = threading.Event()

        def run(side, name, wait=None):
            with t.use(side):
                log.append(name)
                if wait:
                    wait.wait(2)

        a = threading.Thread(target=run, args=("chat", "chat1", hold))
        a.start()
        time.sleep(0.1)
        b = threading.Thread(target=run, args=("pictures", "pic"))
        b.start()
        time.sleep(0.1)
        c = threading.Thread(target=run, args=("chat", "chat2"))
        c.start()  # chat1 is still active: joining its side is allowed
        c.join(3)
        hold.set()
        for x in (a, b):
            x.join(5)
        self.assertEqual(log[0], "chat1")
        self.assertIn("pic", log)

    def test_cancel(self):
        t = Turns()
        with t.use("chat"):
            with self.assertRaises(RuntimeError):
                with t.use("pictures", cancelled=lambda: True):
                    pass
        with t.use("pictures"):
            pass


if __name__ == "__main__":
    unittest.main()
