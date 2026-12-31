"""DarkForum: a members' forum paid in DarkCoin.

    cd darkcoin/examples/forum
    DARKCOIN_URL=https://pay.example DARKCOIN_SECRET_KEY=dc_sk_... DARKCOIN_CLIENT_ID=dc_app_... \
    DARKCOIN_WEBHOOK_SECRET=whsec_... FORUM_URL=https://forum.example \
    uvicorn --factory darkforum.app:create_app --port 8010

Register the forum on DarkCoin (Developers) with the return address FORUM_URL/callback and the webhook FORUM_URL/webhook.

- Everyone signs in with "Log in with DarkCoin" (no forum password) and pays the joining fee (1 DC) once.
- Members read, open topics, reply and attach photos. VIPs (paid, for a number of days) also send private messages
  and enter VIP-only forums. Admins run the forums and the members.
- A payment counts only once DarkCoin itself says it succeeded, for our reference, the right amount and the member's
  own account: on the return page (we ask DarkCoin) or by signed webhook. Never from the return link alone.
"""
import hashlib
import hmac
import math
import os
import re
import secrets
import sqlite3
import sys
import time
from collections import defaultdict
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urlencode, urlsplit

from fastapi import FastAPI, File, Form, Request, UploadFile
from fastapi.responses import FileResponse, HTMLResponse, JSONResponse, RedirectResponse, Response
from fastapi.staticfiles import StaticFiles
from fastapi.templating import Jinja2Templates

from . import db
from .content import PhotoError, delete_photo_files, render, save_photo
from .db import now, tx

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[2] / "sdk" / "python"))
from darkcoin import DarkCoin, DarkCoinError, SignatureError, construct_event, fmt  # noqa: E402

USERNAME = re.compile(r"[A-Za-z0-9_]{3,20}")
RESERVED = {"admin", "administrator", "moderator", "mod", "darkforum", "darkcoin", "support", "system", "staff", "root"}
POSTS_PER_PAGE, TOPICS_PER_PAGE = 20, 30
MAX_PHOTOS = 6


@dataclass
class Settings:
    db_path: str = field(default_factory=lambda: os.environ.get("FORUM_DB", "forum.db"))
    uploads: str = field(default_factory=lambda: os.environ.get("FORUM_UPLOADS", "uploads"))
    forum_url: str = field(default_factory=lambda: os.environ.get("FORUM_URL", "http://localhost:8010").rstrip("/"))
    darkcoin_url: str = field(default_factory=lambda: os.environ.get("DARKCOIN_URL", "http://127.0.0.1:8000").rstrip("/"))
    secret_key: str = field(default_factory=lambda: os.environ.get("DARKCOIN_SECRET_KEY", ""))
    client_id: str = field(default_factory=lambda: os.environ.get("DARKCOIN_CLIENT_ID", ""))
    webhook_secret: str = field(default_factory=lambda: os.environ.get("DARKCOIN_WEBHOOK_SECRET", ""))
    name: str = field(default_factory=lambda: os.environ.get("FORUM_NAME", "DarkForum"))
    join_fee: int = field(default_factory=lambda: int(os.environ.get("FORUM_JOIN_FEE", "100")))   # cents: 1 DC
    # DarkCoin user ids ("usr_12,usr_40") that become admins when they join. Empty: the first member to join does.
    admins: frozenset = field(default_factory=lambda: frozenset(x.strip() for x in os.environ.get("FORUM_ADMINS", "").split(",") if x.strip()))
    session_days: int = 30

    @property
    def secure_cookies(self) -> bool:
        return self.forum_url.startswith("https://")


def sha256(text: str) -> str:
    return hashlib.sha256(text.encode()).hexdigest()


def create_app(settings: Settings | None = None, dc: DarkCoin | None = None) -> FastAPI:
    s = settings or Settings()
    db.init(s.db_path)
    uploads = Path(s.uploads)
    uploads.mkdir(parents=True, exist_ok=True)
    dc = dc or DarkCoin(secret_key=s.secret_key, client_id=s.client_id, base_url=s.darkcoin_url)
    app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None)
    app.mount("/static", StaticFiles(directory=HERE / "static"), name="static")
    templates = Jinja2Templates(directory=HERE / "templates")
    env = templates.env
    env.globals.update(s=s, fmt=fmt)
    env.filters["render"] = render
    env.filters["plural"] = lambda n, word: f"{word}" if n == 1 else f"{word}s"
    env.filters["hue"] = lambda name: sum(map(ord, name or "?")) % 8
    rate: dict[tuple, list[float]] = defaultdict(list)

    # ------------------------------------------------------------------ plumbing
    def ago(ts: int | None) -> str:
        if not ts:
            return ""
        d = now() - ts
        if d < 60:
            return "just now"
        for size, unit in ((86400 * 365, "year"), (86400 * 30, "month"), (86400 * 7, "week"), (86400, "day"), (3600, "hour"), (60, "minute")):
            if d >= size:
                n = d // size
                return f"{n} {unit}{'s' if n != 1 else ''} ago"
        return ""

    env.filters["ago"] = ago
    env.filters["date"] = lambda ts: datetime.fromtimestamp(ts, timezone.utc).strftime("%d %b %Y") if ts else ""

    @app.middleware("http")
    async def per_request(request: Request, call_next):
        try:
            response = await call_next(request)
        finally:
            c = getattr(request.state, "conn", None)
            if c is not None:
                c.close()
        dc_origin = "{0.scheme}://{0.netloc}".format(urlsplit(s.darkcoin_url))
        response.headers.update({
            "X-Frame-Options": "DENY", "X-Content-Type-Options": "nosniff", "Referrer-Policy": "same-origin",
            # Pay forms post here and are then sent on to DarkCoin, so DarkCoin is allowed as a form target.
            "Content-Security-Policy": f"default-src 'self'; img-src 'self' data:; style-src 'self'; script-src 'self'; "
                                       f"frame-ancestors 'none'; base-uri 'none'; object-src 'none'; form-action 'self' {dc_origin}",
        })
        return response

    def conn(request: Request) -> sqlite3.Connection:
        if not hasattr(request.state, "conn"):
            request.state.conn = db.connect(s.db_path)
        return request.state.conn

    def setting(c, key: str, default: int) -> int:
        r = c.execute("SELECT value FROM settings WHERE key = ?", (key,)).fetchone()
        return int(r["value"]) if r else default

    def vip_price(c) -> int:
        return setting(c, "vip_price", 500)

    def vip_days(c) -> int:
        return setting(c, "vip_days", 30)

    def user_of(request: Request):
        if hasattr(request.state, "user"):
            return request.state.user
        user = None
        tok = request.cookies.get("fs_session")
        if tok:
            c = conn(request)
            user = c.execute("""SELECT u.*, s.csrf FROM sessions s JOIN users u ON u.id = s.user_id
                                WHERE s.token_hash = ? AND s.expires_at > ?""", (sha256(tok), now())).fetchone()
            if user and user["last_seen"] < now() - 120:
                c.execute("UPDATE users SET last_seen = ? WHERE id = ?", (now(), user["id"]))
        request.state.user = user
        return user

    def is_member(u) -> bool:
        return bool(u) and u["role"] in ("member", "admin")

    def is_admin(u) -> bool:
        return bool(u) and u["role"] == "admin"

    def is_vip(u) -> bool:
        return is_admin(u) or (is_member(u) and u["vip_until"] > now())

    def can_post(u) -> bool:
        return is_member(u) and not u["banned"]

    def can_see(u, forum) -> bool:
        return not forum["vip_only"] or is_vip(u)

    env.globals.update(is_member=is_member, is_admin=is_admin, is_vip=is_vip, can_post=can_post,
                       vip_badge=lambda m: m["role"] == "admin" or m["vip_until"] > now())

    def unread(request: Request, u) -> int:
        if not is_member(u):
            return 0
        return conn(request).execute(
            """SELECT COUNT(*) FROM messages m JOIN conversations c ON c.id = m.conversation_id
               LEFT JOIN reads r ON r.conversation_id = c.id AND r.user_id = ?
               WHERE (c.a = ? OR c.b = ?) AND m.user_id != ? AND m.id > COALESCE(r.last_read, 0)""",
            (u["id"], u["id"], u["id"], u["id"])).fetchone()[0]

    NOTICES = {
        "joined": ("ok", "Welcome! Your membership is paid and active."),
        "vip": ("ok", "Thank you! VIP is active."),
        "cancelled": ("warn", "The payment was cancelled. Nothing was charged."),
        "pending": ("warn", "DarkCoin has not confirmed the payment yet. Refresh in a moment."),
        "saved": ("ok", "Saved."),
        "deleted": ("ok", "Deleted."),
        "signedout": ("ok", "You are signed out."),
        "banned": ("bad", "Your account is suspended: you can read but not post."),
    }

    def page(request: Request, template: str, status: int = 200, **ctx) -> HTMLResponse:
        u = user_of(request)
        n = NOTICES.get(request.query_params.get("n", ""))
        return templates.TemplateResponse(request, template, {
            "user": u, "csrf": u["csrf"] if u else "", "unread": unread(request, u), "notice": n, "now": now(), **ctx},
            status_code=status)

    def message(request: Request, title: str, text: str, status: int = 400, action: tuple | None = None) -> HTMLResponse:
        return page(request, "message.html", status=status, title=title, text=text, action=action)

    def back(url: str, n: str | None = None) -> RedirectResponse:
        if n:
            url += ("&" if "?" in url else "?") + "n=" + n
        return RedirectResponse(url, status_code=303)

    def to_login(request: Request) -> RedirectResponse:
        return back("/login?" + urlencode({"next": request.url.path}))

    def check_csrf(request: Request, token: str) -> bool:
        u = user_of(request)
        return bool(u) and hmac.compare_digest(u["csrf"], token or "")

    def limited(key: tuple, count: int, window: int) -> bool:
        """True when this action happened `count` times in the last `window` seconds (then it is refused)."""
        recent = [t for t in rate[key] if t > time.time() - window]
        rate[key] = recent
        if len(recent) >= count:
            return True
        recent.append(time.time())
        return False

    def need(request: Request, csrf: str, *, member=True, post=False, admin=False, vip=False):
        """The usual checks for a form: signed in, CSRF token, and the role the action needs. Returns (user, error)."""
        u = user_of(request)
        if not u:
            return None, to_login(request)
        if not check_csrf(request, csrf):
            return None, message(request, "Form expired", "Go back, reload the page and try again.")
        if member and not is_member(u):
            return None, back("/join")
        if post and u["banned"]:
            return None, message(request, "Suspended", "Your account is suspended: you can read but not post.", 403)
        if admin and not is_admin(u):
            return None, message(request, "Admins only", "Only an admin can do this.", 403)
        if vip and not is_vip(u):
            return None, back("/vip")
        return u, None

    async def take_photos(request: Request, u, files: list[UploadFile]) -> tuple[list[tuple], str | None]:
        files = [f for f in files if f and f.filename]
        if len(files) > MAX_PHOTOS:
            return [], f"Attach at most {MAX_PHOTOS} photos."
        if files and limited(("photo", u["id"]), 60, 3600):
            return [], "You have uploaded a lot of photos in the last hour. Try again later."
        saved = []
        for f in files:
            try:
                saved.append(save_photo(await f.read(), uploads))
            except PhotoError as e:
                for pid, *_ in saved:
                    delete_photo_files(uploads, pid)
                return [], f"{f.filename}: {e}"
        return saved, None

    def attach(c, u, saved: list[tuple], post_id: int | None = None, message_id: int | None = None) -> None:
        for pid, w, h in saved:
            c.execute("INSERT INTO photos (id, user_id, post_id, message_id, width, height, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                      (pid, u["id"], post_id, message_id, w, h, now()))

    def photos_for(c, column: str, ids: list[int]) -> dict[int, list]:
        out: dict[int, list] = defaultdict(list)
        if ids:
            q = ",".join("?" * len(ids))
            for r in c.execute(f"SELECT * FROM photos WHERE {column} IN ({q}) ORDER BY rowid", ids):
                out[r[column]].append(r)
        return out

    def remove_photos(c, rows) -> None:
        for r in rows:
            delete_photo_files(uploads, r["id"])
            c.execute("DELETE FROM photos WHERE id = ?", (r["id"],))

    # ------------------------------------------------------------------ signing in with DarkCoin
    def safe_next(nxt: str) -> str:
        return nxt if nxt.startswith("/") and not nxt.startswith("//") and "\\" not in nxt else "/"

    @app.get("/login")
    def login(request: Request, next: str = "/"):
        state = secrets.token_urlsafe(24)
        r = RedirectResponse(dc.authorize_url(f"{s.forum_url}/callback", state=state, scope="profile"), status_code=303)
        r.set_cookie("fs_oauth", f"{state}|{safe_next(next)}", max_age=600, httponly=True, samesite="lax", secure=s.secure_cookies)
        return r

    @app.get("/callback")
    def callback(request: Request, code: str = "", state: str = "", error: str = ""):
        saved_state, _, nxt = request.cookies.get("fs_oauth", "").partition("|")
        if error or not code or not saved_state or not hmac.compare_digest(saved_state, state):
            return message(request, "Not signed in", "Signing in with DarkCoin was cancelled or took too long.", action=("/login", "Try again"))
        try:
            tok = dc.exchange_code(code, f"{s.forum_url}/callback")
            me = dc.me(tok["access_token"])
        except DarkCoinError:
            return message(request, "Not signed in", "DarkCoin did not confirm the sign-in. Please try again.", action=("/login", "Try again"))
        c = conn(request)
        with tx(c):
            row = c.execute("SELECT * FROM users WHERE dc_user = ?", (me["id"],)).fetchone()
            if row:
                c.execute("UPDATE users SET dc_name = ? WHERE id = ?", (me.get("name", ""), row["id"]))
                uid = row["id"]
            else:
                uid = c.execute("INSERT INTO users (dc_user, dc_name, created_at) VALUES (?, ?, ?)",
                                (me["id"], me.get("name", ""), now())).lastrowid
            role = c.execute("SELECT role FROM users WHERE id = ?", (uid,)).fetchone()["role"]
            sess = secrets.token_urlsafe(32)
            c.execute("INSERT INTO sessions (token_hash, user_id, csrf, expires_at) VALUES (?, ?, ?, ?)",
                      (sha256(sess), uid, secrets.token_urlsafe(16), now() + s.session_days * 86400))
        r = back("/join" if role == "pending" else safe_next(nxt))
        r.set_cookie("fs_session", sess, max_age=s.session_days * 86400, httponly=True, samesite="lax", secure=s.secure_cookies)
        r.delete_cookie("fs_oauth")
        return r

    @app.post("/logout")
    def logout(request: Request, csrf: str = Form("")):
        if check_csrf(request, csrf):
            conn(request).execute("DELETE FROM sessions WHERE token_hash = ?", (sha256(request.cookies.get("fs_session", "")),))
        r = back("/", "signedout")
        r.delete_cookie("fs_session")
        return r

    # ------------------------------------------------------------------ payments (joining fee, VIP)
    def start_payment(request: Request, u, kind: str, amount: int, days: int = 0) -> Response:
        c = conn(request)
        ref = "fp_" + secrets.token_hex(8)
        c.execute("INSERT INTO payments (id, user_id, kind, amount, days, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                  (ref, u["id"], kind, amount, days, now()))
        what = f"{s.name} membership" if kind == "join" else f"{s.name} VIP, {days} days"
        try:
            p = dc.create_payment(amount=amount, description=what, order_ref=ref, idempotency_key=ref, customer=u["dc_user"],
                                  return_url=f"{s.forum_url}/paid?ref={ref}",
                                  cancel_url=f"{s.forum_url}/{'join' if kind == 'join' else 'vip'}?n=cancelled",
                                  metadata={"forum_user": str(u["id"]), "kind": kind})
        except DarkCoinError as e:
            return message(request, "Payment not started", f"DarkCoin answered: {e}. Please try again later.", 502)
        c.execute("UPDATE payments SET dc_payment = ? WHERE id = ?", (p["id"], ref))
        return RedirectResponse(p["pay_url"], status_code=303)

    def confirm(c, ref: str, dc_payment: dict) -> bool:
        """Applies a payment once, only if DarkCoin's own record matches ours. Returns True if it is paid (now or before)."""
        row = c.execute("SELECT p.*, u.dc_user FROM payments p JOIN users u ON u.id = p.user_id WHERE p.id = ?", (ref,)).fetchone()
        if not row:
            return False
        if row["status"] == "paid":
            return True
        ok = (dc_payment.get("status") in ("succeeded", "refunded") and dc_payment.get("order_ref") == ref
              and dc_payment.get("amount") == row["amount"] and dc_payment.get("payer") == row["dc_user"]
              and (row["dc_payment"] is None or dc_payment.get("id") == row["dc_payment"]))
        if not ok:
            return False
        with tx(c):
            if c.execute("UPDATE payments SET status = 'paid', paid_at = ? WHERE id = ? AND status = 'pending'", (now(), ref)).rowcount == 0:
                return True    # the webhook and the return page arrived together: applied once
            u = c.execute("SELECT * FROM users WHERE id = ?", (row["user_id"],)).fetchone()
            if row["kind"] == "join" and u["role"] == "pending":
                first = not c.execute("SELECT 1 FROM users WHERE role = 'admin'").fetchone()
                admin = u["dc_user"] in s.admins if s.admins else first
                c.execute("UPDATE users SET role = ?, joined_at = ? WHERE id = ?", ("admin" if admin else "member", now(), u["id"]))
            elif row["kind"] == "vip":
                c.execute("UPDATE users SET vip_until = ? WHERE id = ?", (max(now(), u["vip_until"]) + row["days"] * 86400, u["id"]))
        return True

    @app.get("/paid")
    def paid(request: Request, ref: str = ""):
        u = user_of(request)
        c = conn(request)
        row = c.execute("SELECT * FROM payments WHERE id = ?", (ref,)).fetchone()
        if not u or not row or row["user_id"] != u["id"]:
            return message(request, "Unknown payment", "Sign in with the account that paid.", 404)
        if row["status"] != "paid" and row["dc_payment"]:
            try:   # never trust the return link alone: ask DarkCoin
                confirm(c, ref, dc.get_payment(row["dc_payment"]))
            except DarkCoinError:
                pass
        done = c.execute("SELECT status FROM payments WHERE id = ?", (ref,)).fetchone()["status"] == "paid"
        if row["kind"] == "join":
            return back("/", "joined") if done else back("/join", "pending")
        return back("/vip", "vip") if done else back("/vip", "pending")

    @app.post("/webhook")
    async def webhook(request: Request):
        try:
            event = construct_event(await request.body(), request.headers.get("DarkCoin-Signature", ""), s.webhook_secret)
        except SignatureError:
            return JSONResponse({"error": "bad signature"}, status_code=400)
        p = event.get("data", {})
        if event.get("type") == "payment.succeeded" and str(p.get("order_ref", "")).startswith("fp_"):
            c = db.connect(s.db_path)
            try:
                confirm(c, p["order_ref"], p)
            finally:
                c.close()
        return {"ok": True}

    # ------------------------------------------------------------------ joining
    @app.get("/join", response_class=HTMLResponse)
    def join_page(request: Request):
        u = user_of(request)
        if is_member(u):
            return back("/")
        return page(request, "join.html", fee=s.join_fee, vip_price=vip_price(conn(request)), vip_days=vip_days(conn(request)))

    @app.post("/join")
    def join(request: Request, username: str = Form(""), csrf: str = Form(""), agree: str = Form("")):
        u, err = need(request, csrf, member=False)
        if err:
            return err
        if is_member(u):
            return back("/")
        c = conn(request)
        username = username.strip()
        error = None
        if not USERNAME.fullmatch(username):
            error = "Pick a username of 3 to 20 letters, digits or _."
        elif username.lower() in RESERVED:
            error = "That username is reserved. Pick another."
        elif c.execute("SELECT 1 FROM users WHERE username = ? AND id != ?", (username, u["id"])).fetchone():
            error = "That username is taken. Pick another."
        elif not agree:
            error = "Please accept the forum rules."
        if error:
            return page(request, "join.html", status=400, error=error, username=username, fee=s.join_fee,
                        vip_price=vip_price(c), vip_days=vip_days(c))
        c.execute("UPDATE users SET username = ? WHERE id = ?", (username, u["id"]))
        return start_payment(request, u, "join", s.join_fee)

    # ------------------------------------------------------------------ VIP
    @app.get("/vip", response_class=HTMLResponse)
    def vip_page(request: Request):
        c = conn(request)
        return page(request, "vip.html", price=vip_price(c), days=vip_days(c),
                    vip_forums=c.execute("SELECT COUNT(*) FROM forums WHERE vip_only = 1").fetchone()[0])

    @app.post("/vip")
    def vip_buy(request: Request, csrf: str = Form("")):
        u, err = need(request, csrf)
        if err:
            return err
        c = conn(request)
        return start_payment(request, u, "vip", vip_price(c), vip_days(c))

    # ------------------------------------------------------------------ forums, topics, posts
    def forum_rows(c, u):
        rows = c.execute("""SELECT f.*, (SELECT COUNT(*) FROM topics t WHERE t.forum_id = f.id) AS topics,
                                   (SELECT COUNT(*) FROM posts p JOIN topics t ON t.id = p.topic_id WHERE t.forum_id = f.id) AS posts,
                                   lt.id AS last_topic, lt.title AS last_title, lt.last_post_at AS last_at, lu.username AS last_user
                            FROM forums f
                            LEFT JOIN topics lt ON lt.id = (SELECT id FROM topics WHERE forum_id = f.id ORDER BY last_post_at DESC LIMIT 1)
                            LEFT JOIN users lu ON lu.id = lt.last_user_id
                            ORDER BY f.position, f.id""").fetchall()
        return [dict(r) | {"locked_for_me": not can_see(u, r)} for r in rows]

    @app.get("/", response_class=HTMLResponse)
    def index(request: Request):
        u = user_of(request)
        c = conn(request)
        stats = {"members": c.execute("SELECT COUNT(*) FROM users WHERE role != 'pending'").fetchone()[0],
                 "topics": c.execute("SELECT COUNT(*) FROM topics").fetchone()[0],
                 "posts": c.execute("SELECT COUNT(*) FROM posts").fetchone()[0],
                 "online": c.execute("SELECT username FROM users WHERE last_seen > ? AND role != 'pending' ORDER BY last_seen DESC LIMIT 20",
                                     (now() - 600,)).fetchall()}
        return page(request, "index.html", forums=forum_rows(c, u), stats=stats)

    def load_forum(request: Request, fid: int):
        return conn(request).execute("SELECT * FROM forums WHERE id = ?", (fid,)).fetchone()

    @app.get("/f/{fid}", response_class=HTMLResponse)
    def forum(request: Request, fid: int, page_: int = 1):
        u = user_of(request)
        f = load_forum(request, fid)
        if not f:
            return message(request, "Not found", "There is no such forum.", 404)
        if not can_see(u, f):
            return page(request, "vip_gate.html", status=403, forum=f, price=vip_price(conn(request)), days=vip_days(conn(request)))
        c = conn(request)
        total = c.execute("SELECT COUNT(*) FROM topics WHERE forum_id = ?", (fid,)).fetchone()[0]
        pages = max(1, math.ceil(total / TOPICS_PER_PAGE))
        page_ = min(max(1, int(request.query_params.get("page", page_) or 1)), pages)
        topics = c.execute("""SELECT t.*, u.username AS author, lu.username AS last_user,
                                     (SELECT COUNT(*) FROM posts p WHERE p.topic_id = t.id) - 1 AS replies,
                                     (SELECT COUNT(*) FROM photos ph JOIN posts p ON p.id = ph.post_id WHERE p.topic_id = t.id) AS photos
                              FROM topics t JOIN users u ON u.id = t.user_id LEFT JOIN users lu ON lu.id = t.last_user_id
                              WHERE t.forum_id = ? ORDER BY t.pinned DESC, t.last_post_at DESC LIMIT ? OFFSET ?""",
                           (fid, TOPICS_PER_PAGE, (page_ - 1) * TOPICS_PER_PAGE)).fetchall()
        return page(request, "forum.html", forum=f, topics=topics, page_no=page_, pages=pages)

    @app.get("/f/{fid}/new", response_class=HTMLResponse)
    def new_topic_page(request: Request, fid: int):
        u = user_of(request)
        f = load_forum(request, fid)
        if not f:
            return message(request, "Not found", "There is no such forum.", 404)
        if not u:
            return to_login(request)
        if not is_member(u):
            return back("/join")
        if not can_see(u, f):
            return back(f"/f/{fid}")
        return page(request, "new_topic.html", forum=f)

    @app.post("/f/{fid}/new")
    async def new_topic(request: Request, fid: int):
        form = await request.form()
        u, err = need(request, str(form.get("csrf", "")), post=True)
        if err:
            return err
        f = load_forum(request, fid)
        if not f or not can_see(u, f):
            return back("/")
        title, body = str(form.get("title", "")).strip(), str(form.get("body", "")).strip()
        error = None
        if not 3 <= len(title) <= 120:
            error = "Give the topic a title of 3 to 120 characters."
        elif not 1 <= len(body) <= 20000:
            error = "Write something (up to 20,000 characters)."
        elif limited(("topic", u["id"]), 5, 600):
            error = "You have opened several topics in the last minutes. Please wait a little."
        saved = []
        if not error:
            saved, error = await take_photos(request, u, form.getlist("photos"))
        if error:
            return page(request, "new_topic.html", status=400, forum=f, error=error, title=title, body=body)
        c = conn(request)
        with tx(c):
            tid = c.execute("INSERT INTO topics (forum_id, user_id, title, created_at, last_post_at, last_user_id) VALUES (?, ?, ?, ?, ?, ?)",
                            (fid, u["id"], title, now(), now(), u["id"])).lastrowid
            pid = c.execute("INSERT INTO posts (topic_id, user_id, body, created_at) VALUES (?, ?, ?, ?)", (tid, u["id"], body, now())).lastrowid
            attach(c, u, saved, post_id=pid)
        return back(f"/t/{tid}")

    def load_topic(request: Request, tid: int):
        return conn(request).execute("""SELECT t.*, f.name AS forum_name, f.vip_only FROM topics t JOIN forums f ON f.id = t.forum_id
                                        WHERE t.id = ?""", (tid,)).fetchone()

    @app.get("/t/{tid}", response_class=HTMLResponse)
    def topic(request: Request, tid: int):
        u = user_of(request)
        t = load_topic(request, tid)
        if not t:
            return message(request, "Not found", "This topic does not exist (or was deleted).", 404)
        if not can_see(u, t):
            return page(request, "vip_gate.html", status=403, forum={"name": t["forum_name"]}, price=vip_price(conn(request)),
                        days=vip_days(conn(request)))
        c = conn(request)
        if not is_member(u):   # guests and unpaid accounts see the title and the start of the first post only
            first = c.execute("SELECT p.*, u.username FROM posts p JOIN users u ON u.id = p.user_id WHERE topic_id = ? ORDER BY p.id LIMIT 1",
                              (tid,)).fetchone()
            count = c.execute("SELECT COUNT(*) FROM posts WHERE topic_id = ?", (tid,)).fetchone()[0]
            return page(request, "topic_gate.html", topic=t, first=first, count=count, fee=s.join_fee)
        total = c.execute("SELECT COUNT(*) FROM posts WHERE topic_id = ?", (tid,)).fetchone()[0]
        pages = max(1, math.ceil(total / POSTS_PER_PAGE))
        p = request.query_params.get("page", "1")
        page_no = pages if p == "last" else min(max(1, int(p) if p.isdigit() else 1), pages)
        posts = c.execute("""SELECT p.*, u.username, u.role, u.vip_until, u.banned, u.joined_at,
                                    (SELECT COUNT(*) FROM posts x WHERE x.user_id = u.id) AS user_posts
                             FROM posts p JOIN users u ON u.id = p.user_id WHERE p.topic_id = ? ORDER BY p.id LIMIT ? OFFSET ?""",
                          (tid, POSTS_PER_PAGE, (page_no - 1) * POSTS_PER_PAGE)).fetchall()
        first_id = c.execute("SELECT MIN(id) FROM posts WHERE topic_id = ?", (tid,)).fetchone()[0]
        return page(request, "topic.html", topic=t, posts=posts, photos=photos_for(c, "post_id", [x["id"] for x in posts]),
                    page_no=page_no, pages=pages, first_id=first_id)

    @app.post("/t/{tid}/reply")
    async def reply(request: Request, tid: int):
        form = await request.form()
        u, err = need(request, str(form.get("csrf", "")), post=True)
        if err:
            return err
        t = load_topic(request, tid)
        if not t or not can_see(u, t):
            return back("/")
        if t["locked"] and not is_admin(u):
            return message(request, "Topic locked", "This topic is locked: no new replies.", 403)
        body = str(form.get("body", "")).strip()
        if not 1 <= len(body) <= 20000:
            return message(request, "Empty reply", "Write something (up to 20,000 characters).", action=(f"/t/{tid}?page=last", "Back"))
        if limited(("post", u["id"]), 30, 600):
            return message(request, "Slow down", "You have posted a lot in the last minutes. Please wait a little.", 429)
        saved, error = await take_photos(request, u, form.getlist("photos"))
        if error:
            return message(request, "Photo not added", error, action=(f"/t/{tid}?page=last", "Back"))
        c = conn(request)
        with tx(c):
            pid = c.execute("INSERT INTO posts (topic_id, user_id, body, created_at) VALUES (?, ?, ?, ?)", (tid, u["id"], body, now())).lastrowid
            attach(c, u, saved, post_id=pid)
            c.execute("UPDATE topics SET last_post_at = ?, last_user_id = ? WHERE id = ?", (now(), u["id"], tid))
        return back(f"/t/{tid}?page=last#p{pid}")

    def load_post(request: Request, pid: int):
        return conn(request).execute("""SELECT p.*, t.forum_id, t.title, t.locked, f.vip_only,
                                               (SELECT MIN(id) FROM posts x WHERE x.topic_id = p.topic_id) AS first_id
                                        FROM posts p JOIN topics t ON t.id = p.topic_id JOIN forums f ON f.id = t.forum_id
                                        WHERE p.id = ?""", (pid,)).fetchone()

    @app.get("/p/{pid}/edit", response_class=HTMLResponse)
    def edit_page(request: Request, pid: int):
        u = user_of(request)
        p = load_post(request, pid)
        if not u:
            return to_login(request)
        if not p or not (is_admin(u) or (p["user_id"] == u["id"] and can_post(u))):
            return message(request, "Not yours", "You can edit only your own posts.", 403)
        return page(request, "edit_post.html", post=p, photos=photos_for(conn(request), "post_id", [pid])[pid])

    @app.post("/p/{pid}/edit")
    async def edit_post(request: Request, pid: int):
        form = await request.form()
        u, err = need(request, str(form.get("csrf", "")))
        if err:
            return err
        p = load_post(request, pid)
        if not p or not (is_admin(u) or (p["user_id"] == u["id"] and can_post(u))):
            return message(request, "Not yours", "You can edit only your own posts.", 403)
        c = conn(request)
        body = str(form.get("body", "")).strip()
        title = str(form.get("title", "")).strip()
        current = photos_for(c, "post_id", [pid])[pid]
        drop = {str(x) for x in form.getlist("remove")}
        keep = [r for r in current if r["id"] not in drop]
        error = None
        if not 1 <= len(body) <= 20000:
            error = "Write something (up to 20,000 characters)."
        elif p["id"] == p["first_id"] and not 3 <= len(title) <= 120:
            error = "Give the topic a title of 3 to 120 characters."
        new_files = [f for f in form.getlist("photos") if getattr(f, "filename", "")]
        if not error and len(keep) + len(new_files) > MAX_PHOTOS:
            error = f"A post can have at most {MAX_PHOTOS} photos."
        saved = []
        if not error:
            saved, error = await take_photos(request, u, new_files)
        if error:
            return page(request, "edit_post.html", status=400, post=p, photos=current, error=error, body=body)
        with tx(c):
            c.execute("UPDATE posts SET body = ?, edited_at = ? WHERE id = ?", (body, now(), pid))
            if p["id"] == p["first_id"]:
                c.execute("UPDATE topics SET title = ? WHERE id = ?", (title, p["topic_id"]))
            remove_photos(c, [r for r in current if r["id"] in drop])
            attach(c, u, saved, post_id=pid)
        return back(f"/t/{p['topic_id']}?page=last#p{pid}" if p["id"] != p["first_id"] else f"/t/{p['topic_id']}")

    def delete_topic(c, tid: int) -> None:
        remove_photos(c, c.execute("SELECT ph.* FROM photos ph JOIN posts p ON p.id = ph.post_id WHERE p.topic_id = ?", (tid,)).fetchall())
        c.execute("DELETE FROM topics WHERE id = ?", (tid,))

    @app.post("/p/{pid}/delete")
    def delete_post(request: Request, pid: int, csrf: str = Form("")):
        u, err = need(request, csrf)
        if err:
            return err
        p = load_post(request, pid)
        if not p or not (is_admin(u) or p["user_id"] == u["id"]):
            return message(request, "Not yours", "You can delete only your own posts.", 403)
        c = conn(request)
        if p["id"] == p["first_id"]:
            others = c.execute("SELECT COUNT(*) FROM posts WHERE topic_id = ? AND user_id != ?", (p["topic_id"], u["id"])).fetchone()[0]
            if others and not is_admin(u):
                return message(request, "Topic has replies", "Others have replied, so the topic stays. You can edit your post, "
                               "or ask an admin to remove the topic.", 403, action=(f"/p/{pid}/edit", "Edit post"))
            with tx(c):
                delete_topic(c, p["topic_id"])
            return back(f"/f/{p['forum_id']}", "deleted")
        with tx(c):
            remove_photos(c, photos_for(c, "post_id", [pid])[pid])
            c.execute("DELETE FROM posts WHERE id = ?", (pid,))
            last = c.execute("SELECT created_at, user_id FROM posts WHERE topic_id = ? ORDER BY id DESC LIMIT 1", (p["topic_id"],)).fetchone()
            c.execute("UPDATE topics SET last_post_at = ?, last_user_id = ? WHERE id = ?", (last["created_at"], last["user_id"], p["topic_id"]))
        return back(f"/t/{p['topic_id']}", "deleted")

    @app.post("/t/{tid}/mod")
    def moderate(request: Request, tid: int, action: str = Form(""), csrf: str = Form(""), forum_id: int = Form(0)):
        u, err = need(request, csrf, admin=True)
        if err:
            return err
        t = load_topic(request, tid)
        if not t:
            return back("/")
        c = conn(request)
        if action in ("pin", "unpin"):
            c.execute("UPDATE topics SET pinned = ? WHERE id = ?", (action == "pin", tid))
        elif action in ("lock", "unlock"):
            c.execute("UPDATE topics SET locked = ? WHERE id = ?", (action == "lock", tid))
        elif action == "move" and c.execute("SELECT 1 FROM forums WHERE id = ?", (forum_id,)).fetchone():
            c.execute("UPDATE topics SET forum_id = ? WHERE id = ?", (forum_id, tid))
        elif action == "delete":
            with tx(c):
                delete_topic(c, tid)
            return back(f"/f/{t['forum_id']}", "deleted")
        return back(f"/t/{tid}")

    # ------------------------------------------------------------------ photos
    @app.get("/photo/{name}")
    def photo(request: Request, name: str):
        m = re.fullmatch(r"([0-9a-f]{24})(_t)?\.jpg", name)
        if not m:
            return Response(status_code=404)
        u = user_of(request)
        c = conn(request)
        ph = c.execute("""SELECT ph.*, f.vip_only, cv.a, cv.b FROM photos ph
                          LEFT JOIN posts p ON p.id = ph.post_id LEFT JOIN topics t ON t.id = p.topic_id LEFT JOIN forums f ON f.id = t.forum_id
                          LEFT JOIN messages ms ON ms.id = ph.message_id LEFT JOIN conversations cv ON cv.id = ms.conversation_id
                          WHERE ph.id = ?""", (m.group(1),)).fetchone()
        allowed = bool(ph) and is_member(u) and (
            (ph["post_id"] is not None and (not ph["vip_only"] or is_vip(u)))
            or (ph["message_id"] is not None and u["id"] in (ph["a"], ph["b"])))
        if not allowed:
            return Response(status_code=404)
        return FileResponse(uploads / name, media_type="image/jpeg", headers={"Cache-Control": "private, max-age=86400"})

    # ------------------------------------------------------------------ members
    @app.get("/u/{username}", response_class=HTMLResponse)
    def profile(request: Request, username: str):
        c = conn(request)
        m = c.execute("SELECT * FROM users WHERE username = ? AND role != 'pending'", (username,)).fetchone()
        if not m:
            return message(request, "Not found", "There is no member with that name.", 404)
        u = user_of(request)
        recent = []
        if is_member(u):
            recent = [r for r in c.execute("""SELECT t.id, t.title, t.created_at, f.vip_only FROM topics t JOIN forums f ON f.id = t.forum_id
                                             WHERE t.user_id = ? ORDER BY t.created_at DESC LIMIT 20""", (m["id"],)) if not r["vip_only"] or is_vip(u)][:10]
        posts = c.execute("SELECT COUNT(*) FROM posts WHERE user_id = ?", (m["id"],)).fetchone()[0]
        return page(request, "profile.html", member=m, recent=recent, posts=posts)

    @app.post("/me")
    def save_me(request: Request, bio: str = Form(""), csrf: str = Form("")):
        u, err = need(request, csrf, post=True)
        if err:
            return err
        conn(request).execute("UPDATE users SET bio = ? WHERE id = ?", (bio.strip()[:500], u["id"]))
        return back(f"/u/{u['username']}", "saved")

    @app.get("/members", response_class=HTMLResponse)
    def members(request: Request, q: str = ""):
        u = user_of(request)
        if not is_member(u):
            return back("/join")
        rows = conn(request).execute("""SELECT u.*, (SELECT COUNT(*) FROM posts p WHERE p.user_id = u.id) AS posts FROM users u
                                        WHERE role != 'pending' AND username LIKE ? ORDER BY joined_at LIMIT 200""",
                                     (f"%{q.strip()}%",)).fetchall()
        return page(request, "members.html", members=rows, q=q)

    # ------------------------------------------------------------------ private messages (VIP)
    def conversation_for(c, cid: int, u):
        return c.execute("""SELECT cv.*, o.username AS other_name, o.id AS other_id, o.role AS other_role, o.vip_until AS other_vip
                            FROM conversations cv JOIN users o ON o.id = CASE WHEN cv.a = ? THEN cv.b ELSE cv.a END
                            WHERE cv.id = ? AND (cv.a = ? OR cv.b = ?)""", (u["id"], cid, u["id"], u["id"])).fetchone()

    def can_write(u, cv) -> bool:
        """A VIP can write to anyone. Members can answer a conversation as long as the other person is a VIP."""
        other_vip = cv["other_role"] == "admin" or cv["other_vip"] > now()
        return can_post(u) and (is_vip(u) or other_vip)

    @app.get("/messages", response_class=HTMLResponse)
    def inbox(request: Request):
        u = user_of(request)
        if not u:
            return to_login(request)
        if not is_member(u):
            return back("/join")
        c = conn(request)
        rows = c.execute("""SELECT cv.*, o.username AS other_name,
                                   (SELECT body FROM messages m WHERE m.conversation_id = cv.id ORDER BY m.id DESC LIMIT 1) AS last_body,
                                   (SELECT COUNT(*) FROM messages m WHERE m.conversation_id = cv.id AND m.user_id != ?
                                      AND m.id > COALESCE((SELECT last_read FROM reads r WHERE r.conversation_id = cv.id AND r.user_id = ?), 0)) AS new
                            FROM conversations cv JOIN users o ON o.id = CASE WHEN cv.a = ? THEN cv.b ELSE cv.a END
                            WHERE cv.a = ? OR cv.b = ? ORDER BY cv.last_at DESC""", (u["id"],) * 5).fetchall()
        return page(request, "inbox.html", conversations=rows)

    @app.get("/messages/new", response_class=HTMLResponse)
    def new_message_page(request: Request, to: str = ""):
        u = user_of(request)
        if not u:
            return to_login(request)
        if not is_vip(u):
            return back("/vip")
        return page(request, "new_message.html", to=to)

    @app.post("/messages/new")
    async def new_message(request: Request):
        form = await request.form()
        u, err = need(request, str(form.get("csrf", "")), post=True, vip=True)
        if err:
            return err
        c = conn(request)
        to, body = str(form.get("to", "")).strip().lstrip("@"), str(form.get("body", "")).strip()
        other = c.execute("SELECT * FROM users WHERE username = ? AND role != 'pending'", (to,)).fetchone()
        error = None
        if not other:
            error = "There is no member with that name."
        elif other["id"] == u["id"]:
            error = "You can't send a message to yourself."
        elif not 1 <= len(body) <= 5000:
            error = "Write a message (up to 5,000 characters)."
        elif limited(("dm", u["id"]), 30, 600):
            error = "You have sent a lot of messages in the last minutes. Please wait a little."
        saved = []
        if not error:
            saved, error = await take_photos(request, u, form.getlist("photos"))
        if error:
            return page(request, "new_message.html", status=400, to=to, body=body, error=error)
        a, b = sorted((u["id"], other["id"]))
        with tx(c):
            c.execute("INSERT OR IGNORE INTO conversations (a, b, started_by, created_at, last_at) VALUES (?, ?, ?, ?, ?)",
                      (a, b, u["id"], now(), now()))
            cid = c.execute("SELECT id FROM conversations WHERE a = ? AND b = ?", (a, b)).fetchone()["id"]
            mid = c.execute("INSERT INTO messages (conversation_id, user_id, body, created_at) VALUES (?, ?, ?, ?)",
                            (cid, u["id"], body, now())).lastrowid
            attach(c, u, saved, message_id=mid)
            c.execute("UPDATE conversations SET last_at = ? WHERE id = ?", (now(), cid))
        return back(f"/messages/{cid}#m{mid}")

    @app.get("/messages/{cid}", response_class=HTMLResponse)
    def conversation(request: Request, cid: int):
        u = user_of(request)
        if not u:
            return to_login(request)
        c = conn(request)
        cv = conversation_for(c, cid, u) if is_member(u) else None
        if not cv:
            return message(request, "Not found", "There is no such conversation.", 404)
        msgs = c.execute("SELECT m.*, x.username FROM messages m JOIN users x ON x.id = m.user_id WHERE conversation_id = ? ORDER BY m.id",
                         (cid,)).fetchall()
        if msgs:
            c.execute("INSERT INTO reads (conversation_id, user_id, last_read) VALUES (?, ?, ?) "
                      "ON CONFLICT (conversation_id, user_id) DO UPDATE SET last_read = excluded.last_read", (cid, u["id"], msgs[-1]["id"]))
        return page(request, "conversation.html", cv=cv, messages=msgs, photos=photos_for(c, "message_id", [m["id"] for m in msgs]),
                    can_write=can_write(u, cv))

    @app.post("/messages/{cid}")
    async def send_message(request: Request, cid: int):
        form = await request.form()
        u, err = need(request, str(form.get("csrf", "")), post=True)
        if err:
            return err
        c = conn(request)
        cv = conversation_for(c, cid, u)
        if not cv:
            return back("/messages")
        if not can_write(u, cv):
            return back("/vip")
        body = str(form.get("body", "")).strip()
        if not 1 <= len(body) <= 5000:
            return back(f"/messages/{cid}")
        if limited(("dm", u["id"]), 30, 600):
            return message(request, "Slow down", "You have sent a lot of messages in the last minutes. Please wait a little.", 429)
        saved, error = await take_photos(request, u, form.getlist("photos"))
        if error:
            return message(request, "Photo not added", error, action=(f"/messages/{cid}", "Back"))
        with tx(c):
            mid = c.execute("INSERT INTO messages (conversation_id, user_id, body, created_at) VALUES (?, ?, ?, ?)",
                            (cid, u["id"], body, now())).lastrowid
            attach(c, u, saved, message_id=mid)
            c.execute("UPDATE conversations SET last_at = ? WHERE id = ?", (now(), cid))
        return back(f"/messages/{cid}#m{mid}")

    # ------------------------------------------------------------------ admin
    @app.get("/admin", response_class=HTMLResponse)
    def admin(request: Request, q: str = ""):
        u = user_of(request)
        if not u:
            return to_login(request)
        if not is_admin(u):
            return message(request, "Admins only", "Only an admin can open this page.", 403)
        c = conn(request)
        income = {k: c.execute("SELECT COALESCE(SUM(amount), 0), COUNT(*) FROM payments WHERE status = 'paid' AND kind = ?", (k,)).fetchone()
                  for k in ("join", "vip")}
        members_ = c.execute("""SELECT u.*, (SELECT COUNT(*) FROM posts p WHERE p.user_id = u.id) AS posts FROM users u
                                WHERE (username LIKE ? OR dc_name LIKE ? OR dc_user = ?) ORDER BY u.id DESC LIMIT 100""",
                             (f"%{q}%", f"%{q}%", q)).fetchall()
        payments = c.execute("""SELECT p.*, u.username, u.dc_name FROM payments p JOIN users u ON u.id = p.user_id
                                ORDER BY p.created_at DESC LIMIT 50""").fetchall()
        return page(request, "admin.html", forums=forum_rows(c, u), members=members_, payments=payments, q=q, income=income,
                    vip_price=vip_price(c), vip_days=vip_days(c),
                    counts={"members": c.execute("SELECT COUNT(*) FROM users WHERE role != 'pending'").fetchone()[0],
                            "vips": c.execute("SELECT COUNT(*) FROM users WHERE vip_until > ? AND role != 'pending'", (now(),)).fetchone()[0],
                            "pending": c.execute("SELECT COUNT(*) FROM users WHERE role = 'pending'").fetchone()[0]})

    def forum_form(name: str, description: str) -> str | None:
        if not 2 <= len(name.strip()) <= 60:
            return "A forum name has 2 to 60 characters."
        if len(description) > 300:
            return "Keep the description under 300 characters."
        return None

    @app.post("/admin/forums")
    def admin_forum_new(request: Request, name: str = Form(""), description: str = Form(""), vip_only: str = Form(""), csrf: str = Form("")):
        u, err = need(request, csrf, admin=True)
        if err:
            return err
        if error := forum_form(name, description):
            return message(request, "Forum not created", error, action=("/admin#forums", "Back"))
        c = conn(request)
        pos = c.execute("SELECT COALESCE(MAX(position), 0) + 1 FROM forums").fetchone()[0]
        c.execute("INSERT INTO forums (name, description, position, vip_only, created_at) VALUES (?, ?, ?, ?, ?)",
                  (name.strip(), description.strip(), pos, bool(vip_only), now()))
        return back("/admin#forums", "saved")

    @app.post("/admin/forums/{fid}")
    def admin_forum_edit(request: Request, fid: int, action: str = Form("save"), name: str = Form(""), description: str = Form(""),
                         vip_only: str = Form(""), csrf: str = Form("")):
        u, err = need(request, csrf, admin=True)
        if err:
            return err
        c = conn(request)
        f = c.execute("SELECT * FROM forums WHERE id = ?", (fid,)).fetchone()
        if not f:
            return back("/admin#forums")
        if action == "delete":
            with tx(c):
                for t in c.execute("SELECT id FROM topics WHERE forum_id = ?", (fid,)).fetchall():
                    delete_topic(c, t["id"])
                c.execute("DELETE FROM forums WHERE id = ?", (fid,))
            return back("/admin#forums", "deleted")
        if action in ("up", "down"):
            rows = [r["id"] for r in c.execute("SELECT id FROM forums ORDER BY position, id")]
            i = rows.index(fid)
            j = i - 1 if action == "up" else i + 1
            if 0 <= j < len(rows):
                rows[i], rows[j] = rows[j], rows[i]
                with tx(c):
                    for pos, x in enumerate(rows):
                        c.execute("UPDATE forums SET position = ? WHERE id = ?", (pos, x))
            return back("/admin#forums")
        if error := forum_form(name, description):
            return message(request, "Forum not saved", error, action=("/admin#forums", "Back"))
        c.execute("UPDATE forums SET name = ?, description = ?, vip_only = ? WHERE id = ?", (name.strip(), description.strip(), bool(vip_only), fid))
        return back("/admin#forums", "saved")

    @app.post("/admin/members/{uid}")
    def admin_member(request: Request, uid: int, action: str = Form(""), days: int = Form(30), csrf: str = Form(""), q: str = Form("")):
        u, err = need(request, csrf, admin=True)
        if err:
            return err
        c = conn(request)
        m = c.execute("SELECT * FROM users WHERE id = ?", (uid,)).fetchone()
        if not m or m["role"] == "pending":
            return back("/admin#members")
        admins = c.execute("SELECT COUNT(*) FROM users WHERE role = 'admin'").fetchone()[0]
        if action == "make_admin":
            c.execute("UPDATE users SET role = 'admin', banned = 0 WHERE id = ?", (uid,))
        elif action == "make_member":
            if m["role"] == "admin" and admins <= 1:
                return message(request, "Last admin", "The forum needs at least one admin. Make someone else admin first.",
                               action=("/admin#members", "Back"))
            c.execute("UPDATE users SET role = 'member' WHERE id = ?", (uid,))
        elif action in ("ban", "unban"):
            if m["role"] == "admin":
                return message(request, "Admins can't be suspended", "Make them a member first.", action=("/admin#members", "Back"))
            c.execute("UPDATE users SET banned = ? WHERE id = ?", (action == "ban", uid))
            if action == "ban":
                c.execute("DELETE FROM sessions WHERE user_id = ?", (uid,))
        elif action == "give_vip" and 1 <= days <= 3650:
            c.execute("UPDATE users SET vip_until = ? WHERE id = ?", (max(now(), m["vip_until"]) + days * 86400, uid))
        elif action == "end_vip":
            c.execute("UPDATE users SET vip_until = 0 WHERE id = ?", (uid,))
        return back("/admin?" + urlencode({"q": q}) + "#members", "saved")

    @app.post("/admin/settings")
    def admin_settings(request: Request, vip_price: str = Form(""), vip_days: int = Form(30), csrf: str = Form("")):
        u, err = need(request, csrf, admin=True)
        if err:
            return err
        m = re.fullmatch(r"(\d{1,4})(?:[.,](\d{1,2}))?", vip_price.strip())
        cents = int(m.group(1)) * 100 + int((m.group(2) or "0").ljust(2, "0")) if m else 0
        if not 50 <= cents <= 100000 or not 1 <= vip_days <= 365:
            return message(request, "Not saved", "VIP price: 0.50 to 1,000 DC. Length: 1 to 365 days.", action=("/admin#settings", "Back"))
        c = conn(request)
        with tx(c):
            c.execute("INSERT INTO settings (key, value) VALUES ('vip_price', ?) ON CONFLICT (key) DO UPDATE SET value = excluded.value", (str(cents),))
            c.execute("INSERT INTO settings (key, value) VALUES ('vip_days', ?) ON CONFLICT (key) DO UPDATE SET value = excluded.value", (str(vip_days),))
        return back("/admin#settings", "saved")

    return app
