#!/usr/bin/env python3
"""
PageKeeper for the desktop (Ubuntu / Linux).

The same PageKeeper you have on your phone: save a web page and read it later,
offline, in a clean reader view. It reuses the phone app's exact web UI and the
same on-disk format, so a library exported from the phone imports here directly.

How it fits together
---------------------
* The UI is the phone app's HTML/CSS/JS (vendored under web/).
* A tiny local HTTP server (127.0.0.1) serves that UI, the saved pages, and a
  JSON API that stands in for the phone's `Native` bridge (see web/native.js).
* A native window (Qt WebEngine) shows the UI — so it looks and works like an
  installed app, fully offline.
* Saving a URL runs the same pipeline as the phone: fetch -> extract the
  article -> download images -> finish, with the same progress steps.

Pages live under  $XDG_DATA_HOME/pagekeeper/pages/<id>/  (meta.json, content.html,
images, search.txt, original.html) — identical to the phone, so Import/Export is
just a zip of that tree.
"""

import io
import os
import re
import sys
import json
import time
import html
import zipfile
import threading
import traceback
from pathlib import Path
from urllib.parse import urljoin, urlparse, urlencode, parse_qs, quote
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import requests

APP_NAME = "PageKeeper"
HERE = Path(__file__).resolve().parent
WEB_DIR = HERE / "web"

# ----------------------------------------------------------------- data store
SAVING, READY, ERROR, PAUSED = "saving", "ready", "error", "paused"

# Save steps (kept in sync with STEPS in app.js / SaveWorker.kt).
STAGE_FETCH, STAGE_EXTRACT, STAGE_IMAGES, STAGE_ORIGINAL, STAGE_FINISH = 1, 2, 3, 4, 5

MAX_IMAGES = 80
MAX_TOTAL_BYTES = 30 * 1024 * 1024
MAX_FILE_BYTES = 5 * 1024 * 1024
SAVE_TIMEOUT = 120  # seconds
UA = ("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/124.0 Safari/537.36")


def data_root() -> Path:
    base = os.environ.get("XDG_DATA_HOME") or str(Path.home() / ".local" / "share")
    p = Path(base) / "pagekeeper" / "pages"
    p.mkdir(parents=True, exist_ok=True)
    return p


def host_of(url: str) -> str:
    try:
        h = urlparse(url).hostname or url
        return h[4:] if h.startswith("www.") else h
    except Exception:
        return url


class Store:
    """Mirrors the phone's Store: one folder per page, meta.json + content.html."""

    def __init__(self, root: Path):
        self.root = root
        self._lock = threading.RLock()

    def dir(self, pid: str) -> Path:
        return self.root / pid

    def _meta_file(self, pid: str) -> Path:
        return self.dir(pid) / "meta.json"

    def content_file(self, pid: str) -> Path:
        return self.dir(pid) / "content.html"

    def original_file(self, pid: str) -> Path:
        return self.dir(pid) / "original.html"

    def _search_file(self, pid: str) -> Path:
        return self.dir(pid) / "search.txt"

    def _source_file(self, pid: str) -> Path:
        # The raw text/markdown a note was written from, so editing round-trips exactly.
        return self.dir(pid) / "source.txt"

    def source(self, pid: str):
        f = self._source_file(pid)
        return f.read_text(encoding="utf-8") if f.exists() else None

    @staticmethod
    def new_id() -> str:
        import random
        return (format(int(time.time() * 1000), "x") + "-" +
                format(random.randint(0, 999999), "x"))

    def read_meta(self, pid: str):
        f = self._meta_file(pid)
        if not f.exists():
            return None
        try:
            return json.loads(f.read_text(encoding="utf-8"))
        except Exception:
            return None

    def _write_meta(self, pid: str, m: dict, touch: bool = True):
        # touch=True stamps updatedAt (used by sync for last-write-wins). Writes that
        # apply a remote copy keep the remote's updatedAt and pass touch=False.
        if touch:
            m["updatedAt"] = int(time.time() * 1000)
        d = self.dir(pid)
        d.mkdir(parents=True, exist_ok=True)
        tmp = d / "meta.json.tmp"
        tmp.write_text(json.dumps(m, ensure_ascii=False), encoding="utf-8")
        tmp.replace(self._meta_file(pid))

    # ---- sync bookkeeping (updatedAt above; tombstones here)
    def _tombstones_file(self) -> Path:
        return self.root.parent / "tombstones.json"

    def read_tombstones(self) -> dict:
        try:
            return json.loads(self._tombstones_file().read_text(encoding="utf-8"))
        except Exception:
            return {}

    def add_tombstone(self, pid: str, ts: int = None):
        with self._lock:
            t = self.read_tombstones()
            t[pid] = int(ts if ts is not None else time.time() * 1000)
            self._tombstones_file().write_text(json.dumps(t, ensure_ascii=False),
                                               encoding="utf-8")

    def manifest(self) -> dict:
        pages = {}
        for m in self._all_metas():
            # only sync finished pages; a save in flight syncs once it's ready
            if m.get("state") == READY:
                pages[m["id"]] = int(m.get("updatedAt", m.get("savedAt", 0)))
        return {"pages": pages, "tombstones": self.read_tombstones()}

    def write_search_text(self, pid: str, text: str):
        self.dir(pid).mkdir(parents=True, exist_ok=True)
        self._search_file(pid).write_text(text.lower(), encoding="utf-8")

    def create_pending(self, pid: str, url: str, title=None):
        with self._lock:
            self._write_meta(pid, {
                "id": pid, "url": url, "title": (title or url).strip(),
                "site": host_of(url), "savedAt": int(time.time() * 1000),
                "state": SAVING, "stage": 1,
            })

    def set_stage(self, pid: str, stage: int, note=None):
        with self._lock:
            m = self.read_meta(pid)
            if not m or m.get("state") != SAVING:
                return
            m["stage"] = stage
            if note:
                m["note"] = note
            else:
                m.pop("note", None)
            self._write_meta(pid, m)

    def finish_ready(self, pid: str, patch: dict):
        with self._lock:
            m = self.read_meta(pid) or {"id": pid}
            m.update(patch)
            m["state"] = READY
            for k in ("error", "stage", "note"):
                m.pop(k, None)
            self._write_meta(pid, m)

    def create_text(self, title: str, html: str, text: str, md: bool = False) -> str:
        """Save a manually-entered (or imported .txt/.md) note. HTML is pre-rendered by the page."""
        pid = self.new_id()
        clean = (text or "").strip()
        name = (title or "").strip()
        if not name:
            name = next((ln.strip() for ln in clean.splitlines() if ln.strip()), "")[:120] or "Untitled"
        words = len([w for w in re.split(r"\s+", clean) if w])
        with self._lock:
            self.dir(pid).mkdir(parents=True, exist_ok=True)
            self.content_file(pid).write_text(html or "", encoding="utf-8")
            self._source_file(pid).write_text(text or "", encoding="utf-8")
            self.write_search_text(pid, name + "\n" + clean)
            self._write_meta(pid, {
                "id": pid, "url": "", "title": name, "site": "note",
                "savedAt": int(time.time() * 1000), "state": READY, "md": bool(md),
                "excerpt": re.sub(r"\s+", " ", clean)[:200],
                "readingMin": max(1, round(words / 220.0)),
            })
        return pid

    def update_text(self, pid: str, title: str, html: str, text: str, md: bool) -> bool:
        """Edit a saved page's title and body text. Bumps updatedAt so the change syncs."""
        clean = (text or "").strip()
        name = (title or "").strip()
        if not name:
            name = next((ln.strip() for ln in clean.splitlines() if ln.strip()), "")[:120] or "Untitled"
        words = len([w for w in re.split(r"\s+", clean) if w])
        with self._lock:
            m = self.read_meta(pid)
            if not m:
                return False
            m["title"] = name
            m["md"] = bool(md)
            m["excerpt"] = re.sub(r"\s+", " ", clean)[:200]
            m["readingMin"] = max(1, round(words / 220.0))
            self.content_file(pid).write_text(html or "", encoding="utf-8")
            self._source_file(pid).write_text(text or "", encoding="utf-8")
            self.write_search_text(pid, name + "\n" + clean)
            self._write_meta(pid, m)
        return True

    def mark_error(self, pid: str, message: str):
        with self._lock:
            m = self.read_meta(pid) or {"id": pid}
            m["state"] = ERROR
            m["error"] = message
            self._write_meta(pid, m)

    def mark_paused(self, pid: str):
        with self._lock:
            m = self.read_meta(pid)
            if not m:
                return
            m["state"] = PAUSED
            m.pop("error", None)
            self._write_meta(pid, m)

    def mark_saving(self, pid: str):
        with self._lock:
            m = self.read_meta(pid)
            if not m:
                return
            m["state"] = SAVING
            m.pop("error", None)
            m["stage"] = 1
            m.pop("note", None)
            self._write_meta(pid, m)

    def mark_done(self, pid: str) -> bool:
        """Mark a failed/paused page as done so it reads like any saved page. Bumps updatedAt."""
        with self._lock:
            m = self.read_meta(pid)
            if not m:
                return False
            m["state"] = READY
            for k in ("error", "stage", "note"):
                m.pop(k, None)
            if not self.content_file(pid).exists():
                self.content_file(pid).write_text("", encoding="utf-8")
            self._write_meta(pid, m)
        return True

    def _patch(self, pid: str, fn):
        with self._lock:
            m = self.read_meta(pid)
            if not m:
                return
            fn(m)
            self._write_meta(pid, m)

    def set_starred(self, pid, on):
        self._patch(pid, lambda m: m.__setitem__("starred", bool(on)))

    def set_group(self, pid, group):
        def fn(m):
            if group and group.strip():
                m["group"] = group.strip()
            else:
                m.pop("group", None)
        self._patch(pid, fn)

    def set_pos(self, pid, pos):
        self._patch(pid, lambda m: m.__setitem__("pos", float(pos)))

    def set_title(self, pid, title):
        t = (title or "").strip()
        if t:
            self._patch(pid, lambda m: m.__setitem__("title", t))

    def set_tags(self, pid, tags_json):
        try:
            arr = json.loads(tags_json)
        except Exception:
            arr = []
        seen = []
        for t in arr:
            t = str(t).strip()
            if t and t not in seen:
                seen.append(t)

        def fn(m):
            if seen:
                m["tags"] = seen
            else:
                m.pop("tags", None)
        self._patch(pid, fn)

    def set_read(self, pid, read):
        def fn(m):
            if read:
                m["read"] = True
            else:
                m.pop("read", None)
        self._patch(pid, fn)

    def set_bookmark(self, pid, fraction):
        def fn(m):
            if fraction < 0:
                m.pop("bookmark", None)
            else:
                m["bookmark"] = max(0.0, min(1.0, float(fraction)))
        self._patch(pid, fn)

    def set_rating(self, pid, rating):
        def fn(m):
            if 1 <= int(rating) <= 5:
                m["rating"] = int(rating)
            else:
                m.pop("rating", None)
        self._patch(pid, fn)

    def is_saving(self, pid) -> bool:
        m = self.read_meta(pid)
        return bool(m and m.get("state") == SAVING)

    def _order_key(self, m: dict):
        return m["pos"] if "pos" in m else -float(m.get("savedAt", 0))

    def _all_metas(self):
        metas = []
        for d in self.root.iterdir() if self.root.exists() else []:
            if d.is_dir():
                m = self.read_meta(d.name)
                if m:
                    metas.append(m)
        metas.sort(key=self._order_key)
        return metas

    def list(self):
        return self._all_metas()

    def content(self, pid):
        f = self.content_file(pid)
        return f.read_text(encoding="utf-8") if f.exists() else ""

    def search(self, query):
        words = [w for w in query.lower().split() if w]
        out = []
        for m in self._all_metas():
            pid = m.get("id", "")
            if not words:
                out.append(pid)
                continue
            hay = " ".join([
                m.get("title", ""), m.get("site", ""), m.get("byline", "") or "",
                m.get("excerpt", "") or "", m.get("group", ""), m.get("url", ""),
                " ".join(m.get("tags", []) or []),
            ])
            sf = self._search_file(pid)
            if sf.exists():
                hay += " " + sf.read_text(encoding="utf-8")
            hay = hay.lower()
            if all(w in hay for w in words):
                out.append(pid)
        return out

    def delete(self, pid, tombstone: bool = True):
        if "/" in pid or ".." in pid:
            return
        import shutil
        shutil.rmtree(self.dir(pid), ignore_errors=True)
        if tombstone:
            self.add_tombstone(pid)


# ----------------------------------------------------------------- the saver
EXT_RE = re.compile(r"\.(png|gif|webp|svg|jpe?g|css|woff2?|ttf)(\?|$)", re.I)


def _ext_of(content_type: str, src: str) -> str:
    t = (content_type or "").lower()
    for key, ext in (("png", "png"), ("gif", "gif"), ("webp", "webp"),
                     ("svg", "svg"), ("jpeg", "jpg"), ("jpg", "jpg")):
        if key in t:
            return ext
    m = EXT_RE.search(src or "")
    return (m.group(1).lower().replace("jpeg", "jpg")) if m else "jpg"


class Saver:
    """Fetches a page, extracts the article and its images, writes it for offline reading."""

    def __init__(self, store: Store, on_change):
        self.store = store
        self.on_change = on_change          # called to nudge the UI to refresh
        self._cancel = {}                   # pid -> threading.Event
        self._active = 0
        self._lock = threading.Lock()

    @property
    def active(self) -> int:
        with self._lock:
            return self._active

    def start(self, pid: str, url: str):
        ev = threading.Event()
        with self._lock:
            self._cancel[pid] = ev
            self._active += 1
        threading.Thread(target=self._run, args=(pid, url, ev), daemon=True).start()

    def cancel(self, pid: str):
        ev = self._cancel.get(pid)
        if ev:
            ev.set()

    def _done(self, pid):
        with self._lock:
            self._active = max(0, self._active - 1)
            self._cancel.pop(pid, None)

    def _stage(self, pid, stage, note=None):
        self.store.set_stage(pid, stage, note)
        self.on_change()

    def _run(self, pid, url, cancel: threading.Event):
        deadline = time.time() + SAVE_TIMEOUT
        try:
            self._stage(pid, STAGE_FETCH)
            resp = self._fetch(url, deadline)
            if cancel.is_set():
                return
            ctype = resp.headers.get("Content-Type", "")
            text = resp.text
            if "html" not in ctype.lower() and not _looks_html(text):
                self.store.mark_error(pid, "That link isn't a web page.")
                self.on_change()
                return
            final_url = resp.url

            self._stage(pid, STAGE_EXTRACT)
            parsed = self._extract(text, final_url)

            self._stage(pid, STAGE_IMAGES)
            meta = self._save_images_and_content(pid, parsed, final_url, deadline, cancel)

            self.store.write_search_text(
                pid, parsed["text"] + " " + meta.get("title", "") + " " + meta.get("site", ""))

            self._stage(pid, STAGE_ORIGINAL)
            try:
                has_original = self._save_original(pid, text, final_url, deadline, cancel)
            except Exception:
                has_original = False
            meta["hasOriginal"] = has_original
            if cancel.is_set():
                return

            self._stage(pid, STAGE_FINISH)
            self.store.finish_ready(pid, meta)
            self.on_change()
        except requests.exceptions.RequestException as e:
            if cancel.is_set():
                return
            self.store.mark_error(pid, "No connection — click to retry."
                                  if _is_conn_error(e) else "Timed out — click to retry.")
            self.on_change()
        except Exception as e:
            if cancel.is_set():
                return
            self.store.mark_error(pid, str(e) or "Couldn't load the page.")
            self.on_change()
        finally:
            self._done(pid)

    def _fetch(self, url, deadline, cap=MAX_FILE_BYTES * 4):
        timeout = max(1, min(30, deadline - time.time()))
        r = requests.get(url, headers={"User-Agent": UA, "Accept": "text/html,*/*"},
                         timeout=timeout, stream=True, allow_redirects=True)
        r.raise_for_status()
        # bounded read
        content = io.BytesIO()
        for chunk in r.iter_content(64 * 1024):
            content.write(chunk)
            if content.tell() > cap or time.time() > deadline:
                break
        r._content = content.getvalue()  # let .text decode it
        return r

    def _extract(self, html_text, url):
        from readability import Document
        from bs4 import BeautifulSoup
        doc = Document(html_text)
        title = (doc.short_title() or "").strip()
        summary_html = doc.summary(html_partial=True)
        soup = BeautifulSoup(summary_html, "lxml")
        # strip anything executable / unwanted
        for tag in soup(["script", "style", "noscript", "iframe", "form", "button", "input"]):
            tag.decompose()
        # resolve links + images to absolute, open links externally
        for a in soup.find_all("a"):
            if a.get("href"):
                a["href"] = urljoin(url, a["href"])
                a["target"] = "_blank"
                a["rel"] = "noopener"
        for img in soup.find_all("img"):
            src = img.get("src") or img.get("data-src") or ""
            if src:
                img["src"] = urljoin(url, src)
            for attr in ("srcset", "loading", "data-src", "decoding", "sizes"):
                img.attrs.pop(attr, None)

        # metadata from the full document
        full = BeautifulSoup(html_text, "lxml")
        if not title:
            h1 = full.find("h1")
            title = (h1.get_text(strip=True) if h1 else host_of(url))

        def meta_val(*names):
            for n in names:
                el = (full.find("meta", attrs={"property": n})
                      or full.find("meta", attrs={"name": n}))
                if el and el.get("content"):
                    return el["content"].strip()
            return None

        site = meta_val("og:site_name") or host_of(url)
        byline = meta_val("author", "article:author") or None
        excerpt = meta_val("og:description", "description", "twitter:description") or None
        if not excerpt:
            p = soup.find("p")
            excerpt = p.get_text(" ", strip=True)[:280] if p else None

        text = soup.get_text(" ", strip=True)
        words = len([w for w in re.split(r"\s+", text) if w])
        return {"title": title or host_of(url), "site": site, "byline": byline,
                "excerpt": excerpt, "wordCount": words, "soup": soup, "text": text}

    def _save_images_and_content(self, pid, parsed, url, deadline, cancel):
        soup = parsed["soup"]
        imgs = soup.find_all("img")
        total = len(imgs)
        self._stage(pid, STAGE_IMAGES, f"0 / {total} images" if total else None)
        d = self.store.dir(pid)
        d.mkdir(parents=True, exist_ok=True)
        n, nbytes, hero, done = 0, 0, None, 0
        last_tick = 0.0
        for img in imgs:
            if cancel.is_set() or time.time() > deadline:
                break
            src = img.get("src") or ""
            name = None
            if src.startswith("http") and n < MAX_IMAGES and nbytes < MAX_TOTAL_BYTES:
                try:
                    rr = requests.get(src, headers={"User-Agent": UA},
                                      timeout=max(1, min(15, deadline - time.time())))
                    ct = rr.headers.get("Content-Type", "")
                    if rr.ok and (not ct or ct.lower().startswith("image")) \
                            and len(rr.content) <= MAX_FILE_BYTES:
                        name = f"a_{n}.{_ext_of(ct, src)}"
                        (d / name).write_bytes(rr.content)
                        sz = len(rr.content)
                        n += 1
                        nbytes += sz
                        if hero is None and sz > 8 * 1024:
                            hero = f"/pages/{pid}/{name}"
                except Exception:
                    name = None
            done += 1
            now = time.time()
            if done == total or now - last_tick > 0.4:
                last_tick = now
                self._stage(pid, STAGE_IMAGES, f"{done} / {total} images" if total else None)
            if name:
                img["src"] = f"/pages/{pid}/{name}"
            else:
                img.decompose()

        body = soup.body or soup
        self.store.content_file(pid).write_text(body.decode_contents()
                                                if hasattr(body, "decode_contents")
                                                else str(body), encoding="utf-8")
        reading_min = max(1, round(parsed["wordCount"] / 220.0))
        return {"title": parsed["title"], "site": parsed["site"] or host_of(url),
                "url": url, "byline": parsed["byline"], "excerpt": parsed["excerpt"],
                "wordCount": parsed["wordCount"], "readingMin": reading_min,
                "image": hero, "images": n}

    def _save_original(self, pid, raw_html, url, deadline, cancel):
        from bs4 import BeautifulSoup
        soup = BeautifulSoup(raw_html, "lxml")
        for tag in soup(["script", "noscript", "template", "iframe", "frame",
                         "embed", "object"]):
            tag.decompose()
        for el in soup.find_all(True):
            for attr in list(el.attrs):
                if attr.lower().startswith("on"):
                    del el[attr]
        # download article-ish images, relink locally (bounded, best-effort)
        d = self.store.dir(pid)
        n = 0
        for img in soup.find_all("img"):
            if cancel.is_set() or time.time() > deadline or n >= 40:
                break
            src = img.get("src") or img.get("data-src") or ""
            for a in ("srcset", "loading", "data-src"):
                img.attrs.pop(a, None)
            if not src.startswith(("http", "//", "/")):
                src = urljoin(url, src) if src else ""
            else:
                src = urljoin(url, src)
            if not src.startswith("http"):
                continue
            try:
                rr = requests.get(src, headers={"User-Agent": UA},
                                  timeout=max(1, min(12, deadline - time.time())))
                if rr.ok and len(rr.content) <= MAX_FILE_BYTES:
                    name = f"o_{n}.{_ext_of(rr.headers.get('Content-Type', ''), src)}"
                    (d / name).write_bytes(rr.content)
                    img["src"] = f"/pages/{pid}/{name}"
                    n += 1
            except Exception:
                pass
        head = soup.find("head")
        if head is not None:
            base = soup.new_tag("base", href=url)
            head.insert(0, base)
        self.store.original_file(pid).write_text(str(soup), encoding="utf-8")
        return True


def _server_base(addr: str) -> str:
    addr = (addr or "").strip().rstrip("/")
    if not addr:
        return ""
    if not re.match(r"^https?://", addr):
        addr = "http://" + addr
    return addr


def _page_zip_bytes(store: "Store", pid: str) -> bytes:
    d = store.dir(pid)
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        for f in sorted(d.rglob("*")):
            if f.is_file():
                z.write(f, str(f.relative_to(d)))
    return buf.getvalue()


def _write_page_zip(store: "Store", pid: str, data: bytes):
    import shutil
    d = store.dir(pid)
    shutil.rmtree(d, ignore_errors=True)
    d.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        for name in z.namelist():
            if name.endswith("/"):
                continue
            parts = [p for p in name.replace("\\", "/").split("/") if p and p != ".."]
            if not parts:
                continue
            out = d / Path(*parts)
            out.parent.mkdir(parents=True, exist_ok=True)
            with z.open(name) as src:
                out.write_bytes(src.read())


def _sync_once(store: "Store", server: str, token: str) -> dict:
    """Two-way, last-write-wins sync of the local library with the server."""
    res = {"pulled": 0, "pushed": 0, "deleted_local": 0, "deleted_remote": 0, "error": ""}
    base = _server_base(server)
    if not base:
        res["error"] = "no server set"
        return res
    if not token:
        res["error"] = "no token set"
        return res
    headers = {"Authorization": "Bearer " + token}
    try:
        r = requests.get(base + "/manifest", headers=headers, timeout=20)
        if r.status_code == 401:
            res["error"] = "wrong token"
            return res
        r.raise_for_status()
        remote = r.json()
    except Exception as e:
        res["error"] = str(e)
        return res

    local = store.manifest()
    lp, lt = local["pages"], local["tombstones"]
    rp, rt = remote.get("pages", {}), remote.get("tombstones", {})
    ids = set(lp) | set(rp) | set(lt) | set(rt)

    for pid in ids:
        lu, ru = lp.get(pid), rp.get(pid)
        lts, rts = lt.get(pid), rt.get(pid)
        newest_page = max([t for t in (lu, ru) if t is not None], default=-1)
        newest_tomb = max([t for t in (lts, rts) if t is not None], default=-1)
        try:
            if newest_tomb > newest_page:
                # a deletion is the most recent fact about this page
                if lu is not None:               # still present locally -> remove
                    store.delete(pid, tombstone=False)
                    store.add_tombstone(pid, newest_tomb)
                    res["deleted_local"] += 1
                elif (lts or -1) < newest_tomb:
                    store.add_tombstone(pid, newest_tomb)
                if ru is not None or (rts or -1) < newest_tomb:
                    requests.delete(base + "/page/" + pid, headers={
                        **headers, "X-Deleted-At": str(newest_tomb)}, timeout=30)
                    if ru is not None:
                        res["deleted_remote"] += 1
            elif newest_page >= 0:
                if lu is None or (ru is not None and ru > lu):
                    # pull the server's newer/only copy
                    rr = requests.get(base + "/page/" + pid, headers=headers, timeout=60)
                    rr.raise_for_status()
                    _write_page_zip(store, pid, rr.content)
                    res["pulled"] += 1
                elif ru is None or lu > ru:
                    # push our newer/only copy
                    requests.put(base + "/page/" + pid, headers={
                        **headers, "X-Updated-At": str(lu),
                        "Content-Type": "application/zip"},
                        data=_page_zip_bytes(store, pid), timeout=120)
                    res["pushed"] += 1
        except Exception as e:
            res["error"] = str(e)
    return res


def _looks_html(text: str) -> bool:
    head = (text or "")[:1000].lower()
    return "<html" in head or "<!doctype html" in head


def _is_conn_error(e) -> bool:
    return isinstance(e, (requests.exceptions.ConnectionError,))


# ---------------------------------------------------------- the local backend
class App:
    """Glue: store + saver + the signal the UI uses to refresh."""

    def __init__(self):
        self.store = Store(data_root())
        self.saver = Saver(self.store, self._changed)
        self._dirty = threading.Event()
        self._config_file = data_root().parent / "config.json"

    def _config(self) -> dict:
        try:
            return json.loads(self._config_file.read_text(encoding="utf-8"))
        except Exception:
            return {}

    def get_server(self) -> str:
        return self._config().get("server", "")

    def set_server(self, addr: str):
        cfg = self._config()
        cfg["server"] = (addr or "").strip()
        self._config_file.write_text(json.dumps(cfg, ensure_ascii=False), encoding="utf-8")

    def get_token(self) -> str:
        return self._config().get("token", "")

    def set_token(self, token: str):
        cfg = self._config()
        cfg["token"] = (token or "").strip()
        self._config_file.write_text(json.dumps(cfg, ensure_ascii=False), encoding="utf-8")

    # ---- sync client (last-write-wins against the sync server) --------------
    def sync_status(self) -> str:
        return getattr(self, "_sync_status", "Not synced yet")

    def sync_async(self):
        if getattr(self, "_syncing", False):
            return
        threading.Thread(target=self.sync, daemon=True).start()

    def start_auto_sync(self, interval=300):
        def loop():
            while True:
                if self.get_server() and self.get_token():
                    try:
                        self.sync()
                    except Exception:
                        pass
                time.sleep(interval)
        threading.Thread(target=loop, daemon=True).start()

    def sync(self) -> dict:
        self._syncing = True
        try:
            res = _sync_once(self.store, self.get_server(), self.get_token())
            if res.get("error"):
                self._sync_status = "Sync failed: " + res["error"]
            else:
                removed = res["deleted_local"] + res["deleted_remote"]
                if res["pulled"] == 0 and res["pushed"] == 0 and removed == 0:
                    self._sync_status = "Up to date — nothing to sync"
                else:
                    parts = [f"{res['pulled']} received", f"{res['pushed']} sent"]
                    if removed:
                        parts.append(f"{removed} removed")
                    self._sync_status = "Synced · " + " · ".join(parts)
            self._changed()
            return res
        finally:
            self._syncing = False

    def _changed(self):
        self._dirty.set()

    def take_dirty(self) -> bool:
        if self._dirty.is_set():
            self._dirty.clear()
            return True
        return False

    def saving_active(self) -> bool:
        return self.saver.active > 0 or any(
            m.get("state") == SAVING for m in self.store.list())

    # ---- actions used by both the API and the menus
    def save_url(self, url):
        url = (url or "").strip()
        if not url:
            return
        if not re.match(r"^https?://", url):
            url = "https://" + url
        pid = Store.new_id()
        self.store.create_pending(pid, url)
        self._changed()
        self.saver.start(pid, url)

    def restart(self, pid):
        m = self.store.read_meta(pid)
        if not m:
            return
        self.saver.cancel(pid)
        self.store.mark_saving(pid)
        self._changed()
        self.saver.start(pid, m.get("url", ""))

    def pause(self, pid):
        self.saver.cancel(pid)
        self.store.mark_paused(pid)
        self._changed()

    def read(self, pid):
        m = self.store.read_meta(pid) or {}
        return {"meta": m, "html": self.store.content(pid)}

    # ---- import / export (a zip of the pages/ tree)
    def export_zip(self, dest) -> int:
        root = self.store.root
        count = 0
        with zipfile.ZipFile(dest, "w", zipfile.ZIP_DEFLATED) as z:
            for d in sorted(root.iterdir()):
                if not d.is_dir():
                    continue
                count += 1
                for f in d.rglob("*"):
                    if f.is_file():
                        z.write(f, str(Path("pages") / f.relative_to(root)))
        return count

    def export_bytes(self) -> bytes:
        buf = io.BytesIO()
        self.export_zip(buf)
        return buf.getvalue()

    def import_bytes(self, data: bytes) -> int:
        return self.import_zip(io.BytesIO(data))

    def import_zip(self, src: Path) -> int:
        root = self.store.root
        added = 0
        with zipfile.ZipFile(src) as z:
            names = z.namelist()
            # tolerate zips that are either  pages/<id>/...  or  <id>/...
            prefix = "pages/" if any(n.startswith("pages/") for n in names) else ""
            ids = set()
            for n in names:
                rel = n[len(prefix):] if prefix else n
                parts = rel.split("/")
                if len(parts) >= 2 and parts[0]:
                    ids.add(parts[0])
            for n in names:
                if n.endswith("/"):
                    continue
                rel = n[len(prefix):] if prefix else n
                parts = rel.split("/")
                if len(parts) < 2 or ".." in parts:
                    continue
                target = root / Path(*parts)
                target.parent.mkdir(parents=True, exist_ok=True)
                with z.open(n) as fsrc:
                    target.write_bytes(fsrc.read())
            added = len(ids)
        self._changed()
        return added


class ApiHandler(BaseHTTPRequestHandler):
    app: App = None  # set on the server instance's handler class

    def log_message(self, *a):
        pass  # keep the console quiet

    # ---- helpers
    def _send(self, body=b"", status=200, ctype="application/json; charset=utf-8"):
        if isinstance(body, str):
            body = body.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def _json(self, obj, status=200):
        self._send(json.dumps(obj, ensure_ascii=False), status)

    def _body_json(self):
        n = int(self.headers.get("Content-Length") or 0)
        if not n:
            return {}
        try:
            return json.loads(self.rfile.read(n).decode("utf-8"))
        except Exception:
            return {}

    # ---- routing
    def do_GET(self):
        u = urlparse(self.path)
        path = u.path
        try:
            if path.startswith("/api/"):
                return self._api_get(path[5:], parse_qs(u.query))
            if path.startswith("/pages/"):
                return self._serve_page_file(path[len("/pages/"):])
            return self._serve_web(path)
        except BrokenPipeError:
            pass
        except Exception:
            self._json({"error": traceback.format_exc()}, 500)

    def do_HEAD(self):
        self.do_GET()

    def do_POST(self):
        u = urlparse(self.path)
        if not u.path.startswith("/api/"):
            return self._send(b"", 404)
        try:
            if u.path == "/api/import":
                n = int(self.headers.get("Content-Length") or 0)
                data = self.rfile.read(n) if n else b""
                added = self.app.import_bytes(data)
                return self._json({"ok": True, "added": added})
            return self._api_post(u.path[5:], self._body_json())
        except Exception:
            self._json({"error": traceback.format_exc()}, 500)

    # ---- static web assets
    def _serve_web(self, path):
        if path == "/manage":
            return self._send(MANAGE_HTML, 200, "text/html; charset=utf-8")
        rel = "index.html" if path in ("", "/") else path.lstrip("/")
        f = (WEB_DIR / rel).resolve()
        if WEB_DIR.resolve() not in f.parents and f != (WEB_DIR / "index.html").resolve():
            return self._send(b"not found", 404, "text/plain")
        if not f.exists() or not f.is_file():
            return self._send(b"not found", 404, "text/plain")
        self._send(f.read_bytes(), 200, _mime(f))

    def _serve_page_file(self, rel):
        parts = [p for p in rel.split("/") if p and p != ".."]
        f = (self.app.store.root / Path(*parts)).resolve()
        if self.app.store.root.resolve() not in f.parents or not f.is_file():
            return self._send(b"not found", 404, "text/plain")
        self._send(f.read_bytes(), 200, _mime(f))

    # ---- the Native API
    def _api_get(self, name, q):
        s = self.app.store
        if name == "list":
            return self._json(s.list())
        if name == "search":
            ids = s.search((q.get("q") or [""])[0])
            return self._json(ids)
        if name == "read":
            return self._json(self.app.read((q.get("id") or [""])[0]))
        if name == "readSource":
            src = s.source((q.get("id") or [""])[0])
            if src is None:
                return self._json({})
            m = s.read_meta((q.get("id") or [""])[0]) or {}
            return self._json({"text": src, "md": bool(m.get("md"))})
        if name == "version":
            return self._send(VERSION, 200, "text/plain; charset=utf-8")
        if name == "getServer":
            return self._send(self.app.get_server(), 200, "text/plain; charset=utf-8")
        if name == "getToken":
            return self._send(self.app.get_token(), 200, "text/plain; charset=utf-8")
        if name == "getSyncStatus":
            return self._send(self.app.sync_status(), 200, "text/plain; charset=utf-8")
        if name == "export":
            data = self.app.export_bytes()
            self.send_response(200)
            self.send_header("Content-Type", "application/zip")
            self.send_header("Content-Disposition",
                             "attachment; filename=pagekeeper-backup.zip")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(data)
            return
        return self._send(b"not found", 404, "text/plain")

    def _api_post(self, name, b):
        s = self.app.store
        pid = b.get("id", "")
        if name == "saveUrl":
            self.app.save_url(b.get("url", ""))
        elif name == "addText":
            s.create_text(b.get("title", ""), b.get("html", ""), b.get("text", ""), bool(b.get("md")))
            self.app._changed()
        elif name == "updateText":
            s.update_text(pid, b.get("title", ""), b.get("html", ""), b.get("text", ""), bool(b.get("md")))
            self.app._changed()
        elif name == "remove":
            s.delete(pid)
            self.app._changed()
        elif name in ("retry", "resume"):
            self.app.restart(pid)
        elif name == "pause":
            self.app.pause(pid)
        elif name == "markDone":
            s.mark_done(pid)
            self.app._changed()
        elif name == "star":
            s.set_starred(pid, b.get("on"))
        elif name == "setGroup":
            s.set_group(pid, b.get("group", ""))
        elif name == "setTitle":
            s.set_title(pid, b.get("title", ""))
        elif name == "setPos":
            s.set_pos(pid, b.get("pos", 0))
        elif name == "setTags":
            s.set_tags(pid, b.get("tags", "[]"))
        elif name == "setRead":
            s.set_read(pid, b.get("read"))
        elif name == "setBookmark":
            s.set_bookmark(pid, b.get("fraction", -1))
        elif name == "setRating":
            s.set_rating(pid, b.get("rating", 0))
        elif name == "openExternal":
            _open_external(b.get("url", ""))
        elif name == "share":
            _open_external(b.get("url", ""))
        elif name == "setServer":
            self.app.set_server(b.get("addr", ""))
        elif name == "setToken":
            self.app.set_token(b.get("token", ""))
        elif name == "syncNow":
            self.app.sync_async()
        elif name == "openServerView":
            base = _server_base(self.app.get_server())
            if base:
                tok = quote(self.app.get_token() or "", safe="")
                _open_external(base.rstrip("/") + "/view?token=" + tok)
        else:
            return self._send(b"not found", 404, "text/plain")
        return self._json({"ok": True})


def _mime(f: Path) -> str:
    return {
        ".html": "text/html; charset=utf-8", ".css": "text/css; charset=utf-8",
        ".js": "application/javascript; charset=utf-8", ".json": "application/json",
        ".png": "image/png", ".jpg": "image/jpeg", ".jpeg": "image/jpeg",
        ".gif": "image/gif", ".webp": "image/webp", ".svg": "image/svg+xml",
        ".woff": "font/woff", ".woff2": "font/woff2", ".ttf": "font/ttf",
    }.get(f.suffix.lower(), "application/octet-stream")


def _open_external(url):
    if not url:
        return
    try:
        import webbrowser
        webbrowser.open(url)
    except Exception:
        pass


def start_server(app: App):
    handler = type("Handler", (ApiHandler,), {"app": app})
    httpd = ThreadingHTTPServer(("127.0.0.1", 0), handler)
    port = httpd.server_address[1]
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    return httpd, port


VERSION = "1.0.0"

MANAGE_HTML = """<!doctype html>
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>PageKeeper — Sync &amp; backup</title>
<style>
  :root { color-scheme: dark; }
  body { margin:0; font-family:"Inter","Ubuntu","Segoe UI",sans-serif;
         background:#0f1726; color:#e8eef7; }
  .wrap { max-width:640px; margin:0 auto; padding:28px 22px 48px; }
  a.back { color:#7aa2ff; text-decoration:none; font-weight:600; }
  h1 { font-size:22px; margin:18px 0 6px; }
  p.sub { color:#93a0b7; margin:0 0 24px; }
  .card { background:#17203259; border:1px solid #243049; border-radius:16px;
          padding:20px 20px 22px; margin:14px 0; }
  .card h2 { font-size:16px; margin:0 0 6px; }
  .card p { color:#93a0b7; margin:0 0 16px; font-size:14px; line-height:1.5; }
  .btn { display:inline-block; background:linear-gradient(#3f6bd6,#3159c0);
         color:#fff; border:1px solid #4f7ae6; border-radius:11px;
         padding:11px 20px; font-weight:600; text-decoration:none; cursor:pointer;
         font-size:14px; }
  .btn.ghost { background:#1e293c; border-color:#2a3851; }
  #imp { display:none; }
  #msg { margin-top:14px; font-size:14px; color:#9fe0b0; min-height:20px; }
  code { background:#0b1120; padding:2px 6px; border-radius:6px; color:#aec3ea; }
</style></head>
<body><div class="wrap">
  <a class="back" href="/">&larr; Back to library</a>
  <h1>Sync &amp; backup</h1>
  <p class="sub">Move your library between this desktop and your phone.</p>

  <div class="card">
    <h2>Import from a backup</h2>
    <p>Pick a <code>.zip</code> exported from PageKeeper on your phone (or another
       computer). Existing pages with the same id are updated; the rest are added.</p>
    <button class="btn" onclick="document.getElementById('imp').click()">Choose backup file…</button>
    <input type="file" id="imp" accept=".zip">
  </div>

  <div class="card">
    <h2>Export your library</h2>
    <p>Download every saved page as one <code>.zip</code> you can keep as a backup
       or import on another device.</p>
    <a class="btn ghost" href="/api/export">Download backup (.zip)</a>
  </div>

  <div id="msg"></div>
</div>
<script>
  var imp = document.getElementById('imp'), msg = document.getElementById('msg');
  imp.addEventListener('change', function () {
    var f = imp.files[0]; if (!f) return;
    msg.textContent = 'Importing ' + f.name + '…';
    fetch('/api/import', { method:'POST', body:f })
      .then(function (r) { return r.json(); })
      .then(function (d) {
        msg.textContent = d.ok ? ('Imported ' + d.added + ' page(s). Open the library to see them.')
                               : ('Import failed: ' + (d.error || 'unknown error'));
      })
      .catch(function (e) { msg.textContent = 'Import failed: ' + e; });
    imp.value = '';
  });
</script>
</body></html>
"""


# ------------------------------------------------------------- desktop window
#
# The UI refreshes itself while a save runs by polling window.Native (the save's
# stage updates the store, which the next list() reflects) — so unlike the phone,
# the desktop doesn't need the shell to push reloads. To make progress lively we
# ask the page to reload on a short timer *only while a save is active*; app.js
# already re-polls on its own after a saveUrl, so even a plain-browser shell works.

APP_MODE_BROWSERS = [
    "google-chrome", "google-chrome-stable", "chromium", "chromium-browser",
    "brave-browser", "microsoft-edge", "microsoft-edge-stable", "vivaldi-stable",
]


def _find_app_browser():
    import shutil
    for name in APP_MODE_BROWSERS:
        p = shutil.which(name)
        if p:
            return p
    return None


def run_window(app: App, port: int) -> bool:
    """Open the UI as a standalone, chromeless app window via a Chromium-family
    browser. Returns True if a window was launched (and has since closed)."""
    import subprocess
    browser = _find_app_browser()
    if not browser:
        return False
    url = f"http://127.0.0.1:{port}/"
    profile = Path(data_root()).parent / "appwindow"
    profile.mkdir(parents=True, exist_ok=True)
    args = [
        browser, f"--app={url}", f"--user-data-dir={profile}",
        "--class=PageKeeper", "--window-size=1180,820", "--no-first-run",
        "--no-default-browser-check",
    ]
    try:
        proc = subprocess.Popen(args, stdout=subprocess.DEVNULL,
                                stderr=subprocess.DEVNULL)
    except Exception:
        return False
    proc.wait()  # block until the app window is closed
    return True


def run_pywebview(app: App, port: int) -> bool:
    """Fallback native window using the system WebView (if pywebview is installed)."""
    try:
        import webview
    except Exception:
        return False
    webview.create_window(APP_NAME, f"http://127.0.0.1:{port}/",
                          width=1180, height=820)
    webview.start()
    return True


def main():
    app = App()
    httpd, port = start_server(app)
    app.start_auto_sync()

    if os.environ.get("PAGEKEEPER_NO_GUI"):
        print(f"PageKeeper backend on http://127.0.0.1:{port}/ (no GUI)")
        try:
            while True:
                time.sleep(1)
        except KeyboardInterrupt:
            pass
        return

    # Prefer a real app window; fall back through options so it always runs.
    if run_window(app, port):
        return
    if run_pywebview(app, port):
        return
    # Last resort: open in the default browser and keep the server alive.
    print(f"PageKeeper is running at http://127.0.0.1:{port}/")
    print("(No app-mode browser found — opening in your default browser. "
          "Close this terminal to quit.)")
    try:
        import webbrowser
        webbrowser.open(f"http://127.0.0.1:{port}/")
    except Exception:
        pass
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
