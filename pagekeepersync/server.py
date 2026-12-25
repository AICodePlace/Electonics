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

There is also a **view-only web UI** for a browser (no app needed):
  GET    /  or  /view         -> the library (asks for the token once, then a cookie)
  GET    /view/<id>           -> read one saved page (reader view)
  GET    /pages/<id>/<file>   -> a page's stored files (images etc.), for the reader
It is read-only: it never changes or deletes anything on the server.
"""

import io
import os
import re
import sys
import json
import html
import time
import shutil
import zipfile
import mimetypes
import threading
from pathlib import Path
from urllib.parse import urlparse, parse_qs, unquote, quote
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import utils.transport
import utils.session
ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,120}$")
_lock = threading.RLock()


def now_ms() -> int:
    return int(time.time() * 1000)


def _ct_eq(a: str, b: str) -> bool:
    """Constant-time-ish string compare (avoids leaking the token by timing)."""
    ab, bb = (a or "").encode(), (b or "").encode()
    if len(ab) != len(bb):
        return False
    return sum(x ^ y for x, y in zip(ab, bb)) == 0


def _ctype_for(name: str) -> str:
    return mimetypes.guess_type(name)[0] or "application/octet-stream"


def _fmt_date(ms) -> str:
    try:
        return time.strftime("%Y-%m-%d %H:%M", time.localtime(int(ms) / 1000))
    except Exception:
        return ""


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

    # ---- read helpers for the view-only web UI --------------------------------------------
    def read_meta(self, pid: str):
        try:
            return json.loads((self.pages / pid / "meta.json").read_text(encoding="utf-8"))
        except Exception:
            return None

    def list_metas(self) -> list:
        """Metas of all stored pages, newest first (by savedAt)."""
        with _lock:
            ids = list(self._index()["pages"].keys())
        metas = []
        for pid in ids:
            m = self.read_meta(pid)
            if m:
                m.setdefault("id", pid)
                metas.append(m)
        metas.sort(key=lambda m: m.get("savedAt", 0), reverse=True)
        return metas

    def read_content(self, pid: str) -> str:
        f = self.pages / pid / "content.html"
        return f.read_text(encoding="utf-8", errors="replace") if f.is_file() else ""

    def page_file(self, pid: str, rel: str):
        """Bytes + content-type for a file inside a page folder, or (None, None).

        Guards against path traversal: the resolved path must stay inside pages/<pid>/.
        """
        if not ID_RE.match(pid):
            return None, None
        base = (self.pages / pid).resolve()
        try:
            target = (base / rel).resolve()
        except Exception:
            return None, None
        if base != target and base not in target.parents:
            return None, None
        if not target.is_file():
            return None, None
        return target.read_bytes(), _ctype_for(target.name)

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


# ----------------------------------------------------------- view-only web UI (read-only)
_VIEW_CSS = """
:root{--bg:#0f1726;--card:#16213a;--card2:#1b2746;--line:#223154;--fg:#eaf0ff;
--dim:#9fb0d0;--accent:#5b8cff;--chip:#223154}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--fg);
font:16px/1.6 -apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Helvetica,Arial,sans-serif}
a{color:inherit;text-decoration:none}
.wrap{max-width:820px;margin:0 auto;padding:20px 18px 60px}
header.top{display:flex;align-items:center;gap:12px;margin:8px 0 22px}
.logo{width:34px;height:34px;border-radius:9px;background:linear-gradient(135deg,#5b8cff,#8a5bff);
display:flex;align-items:center;justify-content:center;font-size:18px}
.title{font-size:22px;font-weight:700}
.sub{color:var(--dim);font-size:13px}
.badge{margin-left:auto;background:var(--chip);color:var(--dim);border-radius:999px;
padding:5px 12px;font-size:13px}
.card{display:block;background:var(--card);border:1px solid var(--line);border-radius:16px;
padding:16px 18px;margin:0 0 14px;transition:background .12s,border-color .12s}
.card:hover{background:var(--card2);border-color:#2d4278}
.site{color:var(--dim);font-size:12.5px;text-transform:lowercase}
.h{font-size:18px;font-weight:650;margin:3px 0 6px}
.ex{color:var(--dim);font-size:14px;max-height:3.3em;overflow:hidden}
.meta{color:var(--dim);font-size:12.5px;margin-top:9px;display:flex;gap:14px;flex-wrap:wrap}
.empty{color:var(--dim);text-align:center;padding:60px 0}
/* reader */
article{background:var(--card);border:1px solid var(--line);border-radius:16px;
padding:22px 22px 30px;margin-top:6px;overflow-wrap:break-word}
article img{max-width:100%;height:auto;border-radius:10px;margin:10px 0}
article h1,article h2,article h3{line-height:1.3}
article pre{overflow:auto;background:#0c1322;padding:12px;border-radius:10px}
article a{color:var(--accent);text-decoration:underline}
.back{color:var(--dim);font-size:14px;margin-bottom:10px;display:inline-block}
.rtitle{font-size:26px;font-weight:750;margin:6px 0 4px}
.rmeta{color:var(--dim);font-size:13px;margin-bottom:8px}
.orig{display:inline-block;margin:4px 0 2px;color:var(--accent);font-size:14px}
/* login */
.login{max-width:380px;margin:12vh auto 0;background:var(--card);border:1px solid var(--line);
border-radius:16px;padding:24px}
.login input{width:100%;padding:12px 14px;margin:12px 0;border-radius:10px;border:1px solid var(--line);
background:#0c1322;color:var(--fg);font-size:15px}
.login button{width:100%;padding:12px;border:0;border-radius:10px;background:var(--accent);
color:#fff;font-size:15px;font-weight:650;cursor:pointer}
.err{color:#ff8080;font-size:13px;margin-top:8px}
"""


def _doc(title: str, body: str) -> str:
    return (
        "<!doctype html><html lang=en><head><meta charset=utf-8>"
        "<meta name=viewport content='width=device-width,initial-scale=1'>"
        f"<title>{html.escape(title)}</title><style>{_VIEW_CSS}</style></head>"
        f"<body>{body}</body></html>"
    )


def _view_login_html(error: str = "") -> str:
    err = f"<div class=err>{html.escape(error)}</div>" if error else ""
    body = (
        "<div class=login>"
        "<div class=title>PageKeeper</div>"
        "<div class=sub>Enter your sync token to view the library.</div>"
        "<form method=post action='/view/login'>"
        "<input type=password name=token placeholder='Shared token' autofocus "
        "autocomplete='off' autocapitalize='off' spellcheck=false>"
        "<button type=submit>View library</button>"
        f"{err}</form></div>"
    )
    return _doc("PageKeeper", body)


def _view_index_html(metas: list) -> str:
    rows = []
    for m in metas:
        pid = html.escape(str(m.get("id", "")))
        title = html.escape(m.get("title") or m.get("url") or "(untitled)")
        site = html.escape(m.get("site") or "")
        ex = html.escape(m.get("excerpt") or "")
        when = html.escape(_fmt_date(m.get("savedAt")))
        extra = []
        if when:
            extra.append(when)
        if m.get("starred"):
            extra.append("★ bookmarked")
        if m.get("read"):
            extra.append("read")
        meta_line = " · ".join(extra)
        rows.append(
            f"<a class=card href='/view/{quote(pid)}'>"
            f"<div class=site>{site}</div>"
            f"<div class=h>{title}</div>"
            + (f"<div class=ex>{ex}</div>" if ex else "")
            + (f"<div class=meta>{meta_line}</div>" if meta_line else "")
            + "</a>"
        )
    count = len(metas)
    inner = "".join(rows) if rows else "<div class=empty>No pages on the server yet.</div>"
    body = (
        "<div class=wrap>"
        "<header class=top><div class=logo>📄</div>"
        "<div><div class=title>PageKeeper</div>"
        "<div class=sub>Library on this server · view only</div></div>"
        f"<div class=badge>{count} page{'s' if count != 1 else ''}</div></header>"
        f"{inner}</div>"
    )
    return _doc("PageKeeper — library", body)


def _view_reader_html(m: dict, content_html: str) -> str:
    title = html.escape(m.get("title") or m.get("url") or "(untitled)")
    site = html.escape(m.get("site") or "")
    when = html.escape(_fmt_date(m.get("savedAt")))
    url = m.get("url") or ""
    orig = ""
    if url:
        orig = (f"<a class=orig href='{html.escape(url)}' target=_blank "
                f"rel='noopener noreferrer'>Open original ↗</a>")
    meta_bits = " · ".join([b for b in (site, when) if b])
    body = (
        "<div class=wrap>"
        "<a class=back href='/view'>← Library</a>"
        f"<div class=rtitle>{title}</div>"
        f"<div class=rmeta>{meta_bits}</div>{orig}"
        f"<article>{content_html}</article></div>"
    )
    return _doc(m.get("title") or "PageKeeper", body)


class Handler(BaseHTTPRequestHandler):
    repo: Repo = None
    token: str = ""

    def log_message(self, fmt, *args):
        sys.stderr.write("%s - %s\n" % (self.address_string(), fmt % args))

    # ---- helpers
    def _authed(self) -> bool:
        """API auth: token in Authorization: Bearer or X-PK-Token header."""
        auth = self.headers.get("Authorization", "")
        tok = auth[7:].strip() if auth.lower().startswith("bearer ") else ""
        tok = tok or self.headers.get("X-PK-Token", "")
        return _ct_eq(tok, self.token)

    def _cookie_token(self) -> str:
        for part in self.headers.get("Cookie", "").split(";"):
            k, _, v = part.strip().partition("=")
            if k == "pk_token":
                return unquote(v)
        return ""

    def _view_token(self) -> str:
        """Token for the browser view: ?token= query param, else the pk_token cookie."""
        q = parse_qs(urlparse(self.path).query)
        return (q.get("token", [""])[0]) or self._cookie_token()

    def _view_authed(self) -> bool:
        return _ct_eq(self._view_token(), self.token)

    def _html(self, body: str, status: int = 200, extra=None):
        self._send(body, status, "text/html; charset=utf-8", extra_headers=extra)

    def _redirect(self, location: str, extra=None):
        self.send_response(303)
        self.send_header("Location", location)
        for k, v in (extra or []):
            self.send_header(k, v)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def _send(self, body=b"", status=200, ctype="application/json", extra_headers=None):
        if isinstance(body, str):
            body = body.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        for k, v in (extra_headers or []):
            self.send_header(k, v)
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

        # ---- view-only web UI (browser): /, /view, /view/<id>, /pages/<id>/<file>
        if p == "/" or p == "/view" or p == "/view/":
            return self._view_route(p)
        if p.startswith("/view/"):
            return self._view_route(p)
        if p.startswith("/pages/"):
            return self._pages_route(p)

        # ---- JSON sync API (apps): token in a header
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

    def do_POST(self):
        p = urlparse(self.path).path
        if p == "/view/login":
            n = int(self.headers.get("Content-Length") or 0)
            body = self.rfile.read(n) if n else b""
            tok = parse_qs(body.decode("utf-8", "replace")).get("token", [""])[0]
            if not _ct_eq(tok, self.token):
                return self._html(_view_login_html("Wrong token."), 401)
            cookie = ("pk_token=" + quote(tok) +
                      "; Path=/; HttpOnly; SameSite=Lax; Max-Age=31536000")
            return self._redirect("/view", extra=[("Set-Cookie", cookie)])
        self._json({"error": "not found"}, 404)

    # ---- view-only web UI handlers
    def _view_route(self, p: str):
        # A valid ?token= in the URL logs the browser in, then redirects to a clean URL
        # so the token doesn't linger in the address bar / history.
        q = parse_qs(urlparse(self.path).query)
        if q.get("token", [""])[0] and self._view_authed():
            cookie = ("pk_token=" + quote(self._view_token()) +
                      "; Path=/; HttpOnly; SameSite=Lax; Max-Age=31536000")
            dest = "/view" if p in ("/", "/view", "/view/") else p
            return self._redirect(dest, extra=[("Set-Cookie", cookie)])
        if not self._view_authed():
            return self._html(_view_login_html(), 200)
        if p in ("/", "/view", "/view/"):
            return self._html(_view_index_html(self.repo.list_metas()))
        pid = p[len("/view/"):].strip("/")
        if not ID_RE.match(pid):
            return self._html(_view_login_html("Page not found."), 404)
        m = self.repo.read_meta(pid)
        if not m:
            return self._html("<div class=wrap><a class=back href='/view'>← Library</a>"
                              "<p>Page not found.</p></div>", 404, )
        m.setdefault("id", pid)
        return self._html(_view_reader_html(m, self.repo.read_content(pid)))

    def _pages_route(self, p: str):
        # Serves a page's stored files (images, content) for the reader. Browser-authed.
        if not self._view_authed():
            return self._html(_view_login_html("Please sign in."), 401)
        rest = p[len("/pages/"):]
        pid, _, rel = rest.partition("/")
        data, ctype = self.repo.page_file(pid, rel or "content.html")
        if data is None:
            return self._send(b"not found", 404, "text/plain")
        return self._send(data, 200, ctype,
                          extra_headers=[("Cache-Control", "private, max-age=86400")])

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
