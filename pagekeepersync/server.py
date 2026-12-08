#!/usr/bin/env python3
"""
PageKeeper Sync — a tiny self-hosted server that keeps your saved pages in sync
across devices (phone + desktop).

It stores the central copy of your library and speaks a small REST API that the
PageKeeper apps use to sync. Sync is **last-write-wins per page**: every page
carries an `updatedAt` time, deletions are remembered as tombstones, and the
newest change wins. Single-user: one shared token guards every request.

No third-party dependencies — just the Python standard library.

Configuration (environment variables)
--------------------------------------
  PAGEKEEPER_TOKEN   required. The shared secret every device must send.
  PAGEKEEPER_DATA    where to store the library (default: ./data).
  PAGEKEEPER_PORT    port to listen on (default: 8000).
  PAGEKEEPER_HOST    interface to bind (default: 0.0.0.0).

API (all requests must send the token as  Authorization: Bearer <token>
     or  X-PK-Token: <token>)
  GET    /health              -> {"ok": true}
  GET    /manifest            -> {"pages": {id: updatedAt}, "tombstones": {id: deletedAt}}
  GET    /page/<id>           -> application/zip of that page's files
  PUT    /page/<id>           body: zip of the page's files; header X-Updated-At (ms)
  DELETE /page/<id>           header X-Deleted-At (ms)
"""

import io
import os
import re
import sys
import json
import time
import shutil
import zipfile
import threading
from pathlib import Path
from urllib.parse import urlparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import utils.transport
import utils.session
ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,120}$")
_lock = threading.RLock()


def now_ms() -> int:
    return int(time.time() * 1000)


class Repo:
    """The server's copy of the library on disk, plus an index of updatedAt/tombstones."""

    def __init__(self, data: Path):
        self.data = data
        self.pages = data / "pages"
        self.pages.mkdir(parents=True, exist_ok=True)
        self.index_file = data / "index.json"

    def _index(self) -> dict:
        try:
            d = json.loads(self.index_file.read_text(encoding="utf-8"))
            d.setdefault("pages", {})
            d.setdefault("tombstones", {})
            return d
        except Exception:
            return {"pages": {}, "tombstones": {}}

    def _save_index(self, idx: dict):
        tmp = self.data / "index.json.tmp"
        tmp.write_text(json.dumps(idx, ensure_ascii=False), encoding="utf-8")
        tmp.replace(self.index_file)

    def manifest(self) -> dict:
        with _lock:
            return self._index()

    def page_zip(self, pid: str) -> bytes:
        d = self.pages / pid
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
            if d.is_dir():
                for f in sorted(d.rglob("*")):
                    if f.is_file():
                        z.write(f, str(f.relative_to(d)))
        return buf.getvalue()

    def put_page(self, pid: str, zip_bytes: bytes, updated_at: int) -> int:
        with _lock:
            d = self.pages / pid
            shutil.rmtree(d, ignore_errors=True)
            d.mkdir(parents=True, exist_ok=True)
            with zipfile.ZipFile(io.BytesIO(zip_bytes)) as z:
                for name in z.namelist():
                    if name.endswith("/"):
                        continue
                    parts = [p for p in name.replace("\\", "/").split("/")
                             if p and p != ".."]
                    if not parts:
                        continue
                    out = d / Path(*parts)
                    out.parent.mkdir(parents=True, exist_ok=True)
                    with z.open(name) as src:
                        out.write_bytes(src.read())
            idx = self._index()
            idx["pages"][pid] = int(updated_at or now_ms())
            idx["tombstones"].pop(pid, None)
            self._save_index(idx)
            return idx["pages"][pid]

    def delete_page(self, pid: str, deleted_at: int) -> int:
        with _lock:
            shutil.rmtree(self.pages / pid, ignore_errors=True)
            idx = self._index()
            idx["pages"].pop(pid, None)
            idx["tombstones"][pid] = int(deleted_at or now_ms())
            self._save_index(idx)
            return idx["tombstones"][pid]


class Handler(BaseHTTPRequestHandler):
    repo: Repo = None
    token: str = ""

    def log_message(self, fmt, *args):
        sys.stderr.write("%s - %s\n" % (self.address_string(), fmt % args))

    # ---- helpers
    def _authed(self) -> bool:
        auth = self.headers.get("Authorization", "")
        tok = auth[7:].strip() if auth.lower().startswith("bearer ") else ""
        tok = tok or self.headers.get("X-PK-Token", "")
        # constant-time-ish compare
        a, b = tok.encode(), self.token.encode()
        if len(a) != len(b):
            return False
        return sum(x ^ y for x, y in zip(a, b)) == 0

    def _send(self, body=b"", status=200, ctype="application/json"):
        if isinstance(body, str):
            body = body.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def _json(self, obj, status=200):
        self._send(json.dumps(obj, ensure_ascii=False), status)

    def _guard(self) -> bool:
        if not self._authed():
            self._json({"error": "unauthorized"}, 401)
            return False
        return True

    def _pid_from_path(self, path: str):
        pid = path[len("/page/"):]
        if not ID_RE.match(pid):
            self._json({"error": "bad id"}, 400)
            return None
        return pid

    # ---- routes
    def do_GET(self):
        p = urlparse(self.path).path
        if p == "/health":
            return self._json({"ok": True})
        if not self._guard():
            return
        if p == "/manifest":
            return self._json(self.repo.manifest())
        if p.startswith("/page/"):
            pid = self._pid_from_path(p)
            if pid is None:
                return
            return self._send(self.repo.page_zip(pid), 200, "application/zip")
        self._json({"error": "not found"}, 404)

    def do_HEAD(self):
        self.do_GET()

    def do_PUT(self):
        p = urlparse(self.path).path
        if not self._guard():
            return
        if not p.startswith("/page/"):
            return self._json({"error": "not found"}, 404)
        pid = self._pid_from_path(p)
        if pid is None:
            return
        n = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(n) if n else b""
        updated = int(self.headers.get("X-Updated-At") or now_ms())
        try:
            ts = self.repo.put_page(pid, body, updated)
        except zipfile.BadZipFile:
            return self._json({"error": "bad zip"}, 400)
        self._json({"ok": True, "id": pid, "updatedAt": ts})

    def do_DELETE(self):
        p = urlparse(self.path).path
        if not self._guard():
            return
        if not p.startswith("/page/"):
            return self._json({"error": "not found"}, 404)
        pid = self._pid_from_path(p)
        if pid is None:
            return
        deleted = int(self.headers.get("X-Deleted-At") or now_ms())
        ts = self.repo.delete_page(pid, deleted)
        self._json({"ok": True, "id": pid, "deletedAt": ts})


def main():
    token = os.environ.get("PAGEKEEPER_TOKEN", "").strip()
    if not token:
        sys.stderr.write(
            "ERROR: set PAGEKEEPER_TOKEN to a shared secret before starting.\n"
            "  e.g.  PAGEKEEPER_TOKEN=$(openssl rand -hex 24) python3 server.py\n")
        sys.exit(2)
    data = Path(os.environ.get("PAGEKEEPER_DATA", "./data")).resolve()
    host = os.environ.get("PAGEKEEPER_HOST", "0.0.0.0")
    port = int(os.environ.get("PAGEKEEPER_PORT", "8000"))

    handler = type("H", (Handler,), {"repo": Repo(data), "token": token})
    httpd = ThreadingHTTPServer((host, port), handler)
    sys.stderr.write(f"PageKeeper Sync listening on {host}:{port}, data at {data}\n")
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
