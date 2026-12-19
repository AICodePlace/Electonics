"""Whose turn it is on the GPU. A big chat model (the "exclusive" ones: roleplay, stories) needs the whole GPU;
pictures (images, videos) and Prompt AI share it. Work on one side waits while the other side is busy, in the
order it asked, and the side whose turn it is gets the right models loaded (app.py does the loading).

    with TURNS.use("pictures", note=lambda t: job.update(progress=t)):
        ...  # make the picture

Joining a side that is already working never waits (a story's parts, or a conversation, keep their turn), but a
newcomer waits behind work on the other side that asked earlier, so neither side can starve the other."""
import itertools
import threading
from contextlib import contextmanager

SIDES = ("chat", "pictures")
WAIT_TEXT = {"chat": "waiting for the pictures to finish", "pictures": "waiting for the chat model to finish"}


class Turns:
    def __init__(self):
        self.cv = threading.Condition()
        self.active = {s: 0 for s in SIDES}
        self.waiting = []          # [(ticket, side)] in the order they asked
        self.tickets = itertools.count()

    def _may_enter(self, side, ticket):
        other = "pictures" if side == "chat" else "chat"
        if self.active[other]:
            return False
        if self.active[side]:
            return True  # join the side that is already working
        return not any(t < ticket and s == other for t, s in self.waiting)

    @contextmanager
    def use(self, side, note=None, cancelled=None, timeout=None):
        """Waits for this side's turn (note(text) tells why; cancelled() stops waiting: RuntimeError)."""
        if side not in SIDES:
            raise ValueError(side)
        with self.cv:
            ticket = next(self.tickets)
            self.waiting.append((ticket, side))
            told = False
            waited = 0.0
            try:
                while not self._may_enter(side, ticket):
                    if note and not told:
                        note(WAIT_TEXT[side])
                        told = True
                    if cancelled and cancelled():
                        raise RuntimeError("Cancelled.")
                    if timeout is not None and waited >= timeout:
                        raise RuntimeError("Waited too long for the GPU.")
                    self.cv.wait(2)
                    waited += 2
            finally:
                self.waiting.remove((ticket, side))
                self.cv.notify_all()
            self.active[side] += 1
        try:
            yield
        finally:
            with self.cv:
                self.active[side] -= 1
                self.cv.notify_all()

    def busy(self, side):
        with self.cv:
            return self.active[side]
