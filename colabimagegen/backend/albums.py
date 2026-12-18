"""Gallery albums (kept in albums.json): named groups of picture/video names. An item can be in several
albums; deleting an album leaves its pictures in the gallery."""
import json
import os
import threading
import time
import uuid

MAX_NAME = 60


class Albums:
    def __init__(self, path):
        self.path = str(path)
        self.lock = threading.Lock()
        try:
            with open(self.path) as f:
                self.albums = {a["id"]: a for a in json.load(f)}
        except Exception:
            self.albums = {}

    def _clean_name(self, name, own_id=None):
        name = " ".join(str(name or "").split())[:MAX_NAME]
        if not name:
            raise ValueError("Give the album a name.")
        if any(a["name"].lower() == name.lower() and a["id"] != own_id for a in self.albums.values()):
            raise ValueError(f"There is already an album called '{name}'.")
        return name

    def get(self, aid):
        a = self.albums.get(aid)
        if a is None:
            raise LookupError("No such album.")
        return a

    def listing(self):
        """Albums by name, each {id, name, created, count, cover}; cover is the newest-added item."""
        with self.lock:
            out = [{"id": a["id"], "name": a["name"], "created": a["created"], "count": len(a["items"]),
                    "cover": a["items"][-1] if a["items"] else None} for a in self.albums.values()]
        return sorted(out, key=lambda a: a["name"].lower())

    def create(self, name):
        with self.lock:
            a = {"id": uuid.uuid4().hex[:10], "name": self._clean_name(name), "created": time.time(), "items": []}
            self.albums[a["id"]] = a
            self._save()
            return a

    def rename(self, aid, name):
        with self.lock:
            a = self.get(aid)
            a["name"] = self._clean_name(name, aid)
            self._save()
            return a

    def delete(self, aid):
        with self.lock:
            self.get(aid)
            del self.albums[aid]
            self._save()

    def change(self, aid, add=(), remove=()):
        """Adds and removes item names (already-there and missing ones are skipped); returns the album."""
        with self.lock:
            a = self.get(aid)
            gone = set(remove)
            items = [n for n in a["items"] if n not in gone]
            have = set(items)
            for n in add:
                if n not in have and n not in gone:
                    items.append(n)
                    have.add(n)
            a["items"] = items
            self._save()
            return a

    def members(self, aid):
        with self.lock:
            return set(self.get(aid)["items"])

    def in_any(self):
        with self.lock:
            return {n for a in self.albums.values() for n in a["items"]}

    def of(self, name):
        """The ids of the albums an item is in."""
        with self.lock:
            return [a["id"] for a in self.albums.values() if name in a["items"]]

    def forget(self, name):
        """A deleted gallery item leaves every album."""
        with self.lock:
            changed = False
            for a in self.albums.values():
                if name in a["items"]:
                    a["items"].remove(name)
                    changed = True
            if changed:
                self._save()

    def _save(self):
        os.makedirs(os.path.dirname(self.path) or ".", exist_ok=True)
        tmp = self.path + ".tmp"
        with open(tmp, "w") as f:
            json.dump(list(self.albums.values()), f)
        os.replace(tmp, self.path)
