"""A small list of records (characters, prompt templates, story presets) kept in a JSON file."""
import json
import os
import threading
import uuid


class JsonList:
    """Records with an `id`; the file is written on every change. `seed` fills a new file once."""

    def __init__(self, path, seed=None):
        self.path = str(path)
        self.lock = threading.Lock()
        try:
            with open(self.path) as f:
                self.items = [i for i in json.load(f) if isinstance(i, dict) and i.get("id")]
        except FileNotFoundError:
            self.items = [dict(i, id=uuid.uuid4().hex[:10]) for i in (seed or [])]
            if self.items:
                self._save()
        except Exception:
            self.items = []

    def list(self):
        return [dict(i) for i in self.items]

    def get(self, iid):
        return next((dict(i) for i in self.items if i["id"] == iid), None)

    def upsert(self, item, keep_id=False):
        """Adds the record (new id, or its own with keep_id) or replaces the one with the same id; returns it."""
        with self.lock:
            item = dict(item)
            if item.get("id") and any(i["id"] == item["id"] for i in self.items):
                self.items = [item if i["id"] == item["id"] else i for i in self.items]
            else:
                if not (keep_id and item.get("id")):
                    item["id"] = uuid.uuid4().hex[:10]
                self.items.append(item)
            self._save()
            return dict(item)

    def delete(self, iid):
        with self.lock:
            n = len(self.items)
            self.items = [i for i in self.items if i["id"] != iid]
            if len(self.items) == n:
                return False
            self._save()
            return True

    def _save(self):
        os.makedirs(os.path.dirname(self.path) or ".", exist_ok=True)
        tmp = self.path + ".tmp"
        with open(tmp, "w") as f:
            json.dump(self.items, f)
        os.replace(tmp, self.path)
