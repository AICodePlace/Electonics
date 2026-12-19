"""Favourite gallery items (kept in favorites.json) and searching the gallery by prompt."""
import json
import os
import threading


class Favs:
    """A set of image/video names, saved to a JSON file on every change."""

    def __init__(self, path):
        self.path = str(path)
        self.lock = threading.Lock()
        try:
            with open(self.path) as f:
                self.names = set(json.load(f))
        except Exception:
            self.names = set()

    def get(self):
        return set(self.names)

    def set(self, name, on):
        with self.lock:
            (self.names.add if on else self.names.discard)(name)
            self._save()

    def discard(self, name):
        if name in self.names:
            self.set(name, False)

    def _save(self):
        os.makedirs(os.path.dirname(self.path) or ".", exist_ok=True)
        tmp = self.path + ".tmp"
        with open(tmp, "w") as f:
            json.dump(sorted(self.names), f)
        os.replace(tmp, self.path)


class Ratings:
    """1-5 stars per image/video name, saved to a JSON file on every change."""

    def __init__(self, path):
        self.path = str(path)
        self.lock = threading.Lock()
        try:
            with open(self.path) as f:
                self.stars = {str(k): int(v) for k, v in json.load(f).items() if 1 <= int(v) <= 5}
        except Exception:
            self.stars = {}

    def get(self):
        return dict(self.stars)

    def set(self, name, rating):
        """0 or None clears it."""
        with self.lock:
            if rating:
                self.stars[name] = max(1, min(5, int(rating)))
            else:
                self.stars.pop(name, None)
            os.makedirs(os.path.dirname(self.path) or ".", exist_ok=True)
            tmp = self.path + ".tmp"
            with open(tmp, "w") as f:
                json.dump(self.stars, f)
            os.replace(tmp, self.path)

    def discard(self, name):
        if name in self.stars:
            self.set(name, 0)


def matches(meta, q):
    """Every word of q appears in the item's prompt (case ignored, taken literally); an empty q matches all."""
    words = (q or "").lower().split()
    if not words:
        return True
    prompt = str((meta or {}).get("prompt") or "").lower()
    return bool(prompt) and all(w in prompt for w in words)
