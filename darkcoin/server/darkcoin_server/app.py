"""The DarkCoin site: accounts and wallets, Stripe top-ups, the API partner sites use to get paid, the page where
customers confirm a payment, and "Log in with DarkCoin" (OAuth 2.0 authorization code, with PKCE)."""
from __future__ import annotations

import base64
import csv
import io
import json
import re
import sqlite3
import time
from collections import defaultdict
from pathlib import Path
from urllib.parse import parse_qsl, urlencode, urlsplit, urlunsplit

from fastapi import FastAPI, Form, Request
from fastapi.responses import HTMLResponse, JSONResponse, RedirectResponse, Response
from fastapi.staticfiles import StaticFiles
from fastapi.templating import Jinja2Templates

from . import db, ledger, security, webhooks
from .config import Settings
from .db import now, tx
from .ledger import InsufficientFunds, LedgerError, fmt, new_id, parse_amount

HERE = Path(__file__).parent
SCOPES = {"profile": "your name and DarkCoin ID", "email": "your email address", "balance": "your balance"}


class ApiError(Exception):
    def __init__(self, status: int, code: str, message: str):
        self.status, self.code, self.message = status, code, message


def create_app(settings: Settings | None = None) -> FastAPI:
    s = settings or Settings()
    db.init(s.db_path)
    app = FastAPI(title=f"{s.name} API", docs_url=None, redoc_url=None, openapi_url=None)
    app.mount("/static", StaticFiles(directory=HERE / "static"), name="static")
    templates = Jinja2Templates(directory=HERE / "templates")
    templates.env.globals.update(s=s, fmt=fmt)
    templates.env.filters["date"] = lambda t: time.strftime("%d %b %Y, %H:%M", time.localtime(t))
    templates.env.filters["day"] = lambda t: time.strftime("%d %b %Y", time.localtime(t))
    templates.env.filters["clock"] = lambda t: time.strftime("%H:%M", time.localtime(t))
    templates.env.filters["acct"] = ledger.format_number
    login_failures: dict[str, list[float]] = defaultdict(list)
    app.state.settings = s

    if s.webhook_worker:
        @app.on_event("startup")
        def _worker():
            webhooks.start_worker(s.db_path, allow_private=s.dev)

    # ---------------------------------------------------------------- plumbing

    def conn_for(request: Request) -> sqlite3.Connection:
        if not hasattr(request.state, "conn"):
            request.state.conn = db.connect(s.db_path)
        return request.state.conn

    # Pages on other sites may call these two directly ("Log in with DarkCoin" without a server, PKCE): they take
    # no cookies, only a code + verifier or a bearer token, so allowing any origin is safe.
    cors_paths = {"/oauth/token", "/api/v1/me"}

    @app.middleware("http")
    async def headers_and_cleanup(request: Request, call_next):
        cors = request.url.path in cors_paths
        if cors and request.method == "OPTIONS":
            return Response(status_code=204, headers={"Access-Control-Allow-Origin": "*", "Access-Control-Allow-Methods": "GET, POST",
                                                      "Access-Control-Allow-Headers": "Authorization, Content-Type", "Access-Control-Max-Age": "600"})
        try:
            response = await call_next(request)
        finally:
            if hasattr(request.state, "conn"):
                request.state.conn.close()
        # No other site may show these pages in a frame: a hidden frame could trick a click on "Pay".
        response.headers["X-Frame-Options"] = "DENY"
        response.headers["Content-Security-Policy"] = "frame-ancestors 'none'"
        response.headers["X-Content-Type-Options"] = "nosniff"
        response.headers["Referrer-Policy"] = "same-origin"
        if cors:
            response.headers["Access-Control-Allow-Origin"] = "*"
        return response

    @app.exception_handler(ApiError)
    async def api_error(request: Request, e: ApiError):
        return JSONResponse({"error": {"code": e.code, "message": e.message}}, status_code=e.status)

    def page(request: Request, template: str, status: int = 200, **ctx) -> HTMLResponse:
        user, csrf = current(request)
        return templates.TemplateResponse(request, template, {"user": user, "csrf": csrf or pre_csrf(request), **ctx}, status_code=status)

    def message(request: Request, title: str, text: str, status: int = 400) -> HTMLResponse:
        return page(request, "message.html", status=status, title=title, text=text)

    def current(request: Request) -> tuple[sqlite3.Row | None, str | None]:
        if hasattr(request.state, "user"):
            return request.state.user, request.state.csrf
        user = csrf = None
        tok = request.cookies.get("dc_session")
        if tok:
            conn = conn_for(request)
            h = security.sha256(tok)
            row = conn.execute("""SELECT u.*, s.csrf, s.last_used_at AS session_used FROM sessions s JOIN users u ON u.id = s.user_id
                                  WHERE s.token_hash = ? AND s.expires_at > ?""", (h, now())).fetchone()
            if row:
                user, csrf = row, row["csrf"]
                request.state.session_hash = h
                if row["session_used"] < now() - 60:
                    conn.execute("UPDATE sessions SET last_used_at = ? WHERE token_hash = ?", (now(), h))
        request.state.user, request.state.csrf = user, csrf
        return user, csrf

    def pre_csrf(request: Request) -> str:
        """Signed-out forms (sign in, sign up) use a cookie that must match the form's field."""
        if not hasattr(request.state, "pre_csrf"):
            request.state.pre_csrf = request.cookies.get("dc_pre") or security.token(nbytes=16)
        return request.state.pre_csrf

    def with_pre_cookie(request: Request, response: Response) -> Response:
        if hasattr(request.state, "pre_csrf") and request.cookies.get("dc_pre") != request.state.pre_csrf:
            response.set_cookie("dc_pre", request.state.pre_csrf, httponly=True, samesite="lax", secure=s.secure_cookies)
        return response

    def check_csrf(request: Request, form_value: str) -> bool:
        user, csrf = current(request)
        expected = csrf if user else request.cookies.get("dc_pre")
        return bool(expected) and security.hmac.compare_digest(expected, form_value or "")

    def safe_next(nxt: str | None) -> str:
        """Only paths on this site, never "//evil.example" or full URLs."""
        return nxt if nxt and nxt.startswith("/") and not nxt.startswith("//") and "\\" not in nxt else "/wallet"

    def login_redirect(request: Request) -> RedirectResponse:
        target = request.url.path + (("?" + request.url.query) if request.url.query else "")
        return RedirectResponse("/login?" + urlencode({"next": target}), status_code=303)

    def start_session(user_id: int, response: Response, request: Request | None = None) -> None:
        tok = security.token()
        device = browser_name(request.headers.get("user-agent", "")) if request else ""
        conn = db.connect(s.db_path)
        conn.execute("INSERT INTO sessions (token_hash, user_id, csrf, expires_at, device, created_at, last_used_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                     (security.sha256(tok), user_id, security.token(nbytes=16), now() + s.session_days * 86400, device, now(), now()))
        conn.close()
        response.set_cookie("dc_session", tok, httponly=True, samesite="lax", secure=s.secure_cookies,
                            max_age=s.session_days * 86400)

    # ---- account security: signed-in devices, signing out remotely, changing the password
    def browser_name(ua: str) -> str:
        """A short label for a browser, from its User-Agent: "Firefox on Windows". Only shown to the account's owner."""
        app_ = next((n for k, n in (("Edg/", "Edge"), ("OPR/", "Opera"), ("SamsungBrowser", "Samsung Internet"), ("Firefox/", "Firefox"),
                                    ("Chrome/", "Chrome"), ("Safari/", "Safari")) if k in ua), "A browser")
        os_ = next((n for k, n in (("iPhone", "iPhone"), ("iPad", "iPad"), ("Android", "Android"), ("Windows", "Windows"),
                                   ("Mac OS X", "Mac"), ("CrOS", "ChromeOS"), ("Linux", "Linux")) if k in ua), "")
        return f"{app_} on {os_}" if os_ else app_

    def device_list(conn, user_id: int, this_web: str | None = None, this_app: str | None = None) -> list[dict]:
        """Every place the account is signed in: browsers (sessions) and phones (app tokens), most recently used first."""
        out = []
        for r in conn.execute("SELECT * FROM sessions WHERE user_id = ? AND expires_at > ?", (user_id, now())):
            out.append({"id": "web_" + r["token_hash"][:16], "kind": "web", "name": r["device"] or "A browser",
                        "created_at": r["created_at"], "last_used_at": r["last_used_at"] or r["created_at"],
                        "current": r["token_hash"] == this_web})
        for r in conn.execute("SELECT * FROM app_tokens WHERE user_id = ? AND expires_at > ?", (user_id, now())):
            out.append({"id": "app_" + r["token_hash"][:16], "kind": "app", "name": r["device"] or "Android phone",
                        "created_at": r["created_at"], "last_used_at": r["last_used_at"], "current": r["token_hash"] == this_app})
        return sorted(out, key=lambda d: (not d["current"], -d["last_used_at"]))

    def sign_out_device(conn, user_id: int, device_id: str) -> bool:
        """Signs one browser or phone out, by the id from device_list. Only the account's own devices."""
        kind, _, prefix = device_id.partition("_")
        if kind not in ("web", "app") or not re.fullmatch(r"[0-9a-f]{16}", prefix):
            return False
        table = "sessions" if kind == "web" else "app_tokens"
        return conn.execute(f"DELETE FROM {table} WHERE user_id = ? AND substr(token_hash, 1, 16) = ?", (user_id, prefix)).rowcount > 0

    def sign_out_others(conn, user_id: int, this_web: str | None = None, this_app: str | None = None) -> int:
        """Signs out every browser and phone except the one asking, and ends partner sites' sign-in tokens.
        Returns how many browsers and phones were signed out."""
        with tx(conn):
            n = conn.execute("DELETE FROM sessions WHERE user_id = ? AND token_hash != ?", (user_id, this_web or "")).rowcount
            n += conn.execute("DELETE FROM app_tokens WHERE user_id = ? AND token_hash != ?", (user_id, this_app or "")).rowcount
            conn.execute("DELETE FROM oauth_tokens WHERE user_id = ?", (user_id,))
        return n

    def change_password(conn, user, current_pw: str, new_pw: str, repeat: str,
                        this_web: str | None = None, this_app: str | None = None) -> tuple[str | None, str, int]:
        """Returns (error, field, devices signed out). Wrong current passwords count like failed sign-ins."""
        key = user["email"].lower()
        recent = [t for t in login_failures[key] if t > time.time() - 900]
        login_failures[key] = recent
        if len(recent) >= 10:
            return "Too many tries. Wait 15 minutes and try again.", "current", 0
        if not security.check_password(current_pw, user["password_hash"]):
            recent.append(time.time())
            return "Your current password is not right.", "current", 0
        if len(new_pw) < 10:
            return "Use a new password of at least 10 characters.", "new", 0
        if new_pw == current_pw:
            return "Choose a password different from the current one.", "new", 0
        if new_pw != repeat:
            return "The two new passwords are not the same.", "repeat", 0
        conn.execute("UPDATE users SET password_hash = ?, password_changed_at = ? WHERE id = ?",
                     (security.hash_password(new_pw), now(), user["id"]))
        login_failures.pop(key, None)
        return None, "", sign_out_others(conn, user["id"], this_web, this_app)

    def add_query(url: str, **params) -> str:
        p = urlsplit(url)
        q = parse_qsl(p.query, keep_blank_values=True) + list(params.items())
        return urlunsplit((p.scheme, p.netloc, p.path, urlencode(q), p.fragment))

    # ---------------------------------------------------------------- accounts

    @app.get("/", response_class=HTMLResponse)
    def home(request: Request):
        return page(request, "home.html")

    @app.get("/signup", response_class=HTMLResponse)
    def signup_form(request: Request, next: str = ""):
        return with_pre_cookie(request, page(request, "signup.html", next=next))

    @app.post("/signup")
    def signup(request: Request, email: str = Form(...), name: str = Form(...), password: str = Form(...),
               csrf: str = Form(""), next: str = Form("")):
        email, name = email.strip(), name.strip()
        error = None
        if not check_csrf(request, csrf):
            error = "The form expired. Please try again."
        elif not re.fullmatch(r"[^@\s]+@[^@\s]+\.[^@\s]+", email):
            error = "Enter a valid email address."
        elif not 1 <= len(name) <= 60:
            error = "Enter your name (up to 60 characters)."
        elif len(password) < 10:
            error = "Use a password of at least 10 characters."
        if error:
            return with_pre_cookie(request, page(request, "signup.html", status=400, error=error, email=email, name=name, next=next))
        conn = conn_for(request)
        try:
            with tx(conn):
                cur = conn.execute("INSERT INTO users (email, name, password_hash, created_at) VALUES (?, ?, ?, ?)",
                                   (email, name, security.hash_password(password), now()))
                acct = conn.execute("INSERT INTO accounts (user_id, kind) VALUES (?, 'user')", (cur.lastrowid,)).lastrowid
                ledger.assign_number(conn, acct)
        except sqlite3.IntegrityError:
            return with_pre_cookie(request, page(request, "signup.html", status=400, error="That email already has an account: sign in.",
                                                 email=email, name=name, next=next))
        response = RedirectResponse(safe_next(next), status_code=303)
        start_session(cur.lastrowid, response, request)
        return response

    @app.get("/login", response_class=HTMLResponse)
    def login_form(request: Request, next: str = ""):
        return with_pre_cookie(request, page(request, "login.html", next=next))

    @app.post("/login")
    def login(request: Request, email: str = Form(...), password: str = Form(...), csrf: str = Form(""), next: str = Form("")):
        key = email.strip().lower()
        recent = [t for t in login_failures[key] if t > time.time() - 900]
        login_failures[key] = recent
        if len(recent) >= 10:
            return with_pre_cookie(request, page(request, "login.html", status=429, next=next, email=email,
                                                 error="Too many tries. Wait 15 minutes and try again."))
        row = conn_for(request).execute("SELECT * FROM users WHERE email = ?", (email.strip(),)).fetchone()
        if not check_csrf(request, csrf) or not row or not security.check_password(password, row["password_hash"]):
            recent.append(time.time())
            return with_pre_cookie(request, page(request, "login.html", status=400, next=next, email=email,
                                                 error="Wrong email or password."))
        login_failures.pop(key, None)
        response = RedirectResponse(safe_next(next), status_code=303)
        start_session(row["id"], response, request)
        return response

    @app.post("/logout")
    def logout(request: Request, csrf: str = Form("")):
        if check_csrf(request, csrf):
            conn_for(request).execute("DELETE FROM sessions WHERE token_hash = ?", (security.sha256(request.cookies.get("dc_session", "")),))
        response = RedirectResponse("/", status_code=303)
        response.delete_cookie("dc_session")
        return response

    # ---------------------------------------------------------------- wallet

    lookups: dict[int, list[float]] = defaultdict(list)
    LOOKUP_LIMIT, LOOKUP_WINDOW = 30, 600

    def lookup_allowed(user_id: int) -> bool:
        """Payee checks per person are limited, so nobody can walk through account numbers to collect names."""
        recent = [t for t in lookups[user_id] if t > time.time() - LOOKUP_WINDOW]
        lookups[user_id] = recent
        if len(recent) >= LOOKUP_LIMIT:
            return False
        recent.append(time.time())
        return True

    def month_start(t: float | None = None) -> int:
        lt = time.localtime(t or time.time())
        return int(time.mktime((lt.tm_year, lt.tm_mon, 1, 0, 0, 0, 0, 0, -1)))

    def need_user(request: Request):
        user, _ = current(request)
        return user

    @app.get("/wallet", response_class=HTMLResponse)
    def wallet(request: Request, next: str = "", notice: str = ""):
        user = need_user(request)
        if not user:
            return login_redirect(request)
        conn = conn_for(request)
        month = ledger.statement(conn, user["id"], start=month_start())
        return page(request, "wallet.html", balance=ledger.balance(conn, user["id"]), history=ledger.history(conn, user["id"], limit=8),
                    number=ledger.number_of(conn, user["id"]), month=month, payees=recent_payees(conn, user["id"], 4),
                    next=next if next.startswith("/pay/") else "", notice=notice, active="overview")

    # ---- Security page: password, signed-in devices
    @app.get("/security", response_class=HTMLResponse)
    def security_page(request: Request, done: str = "", n: int = 0):
        user = need_user(request)
        if not user:
            return login_redirect(request)
        conn = conn_for(request)
        notice = {"password": "Your password is changed.", "others": "", "one": "That device is signed out."}.get(done)
        if done in ("password", "others"):
            notice = (notice + " " if notice else "") + (
                f"{n} other device{'s' if n != 1 else ''} {'were' if n != 1 else 'was'} signed out." if n else "No other device was signed in.")
        return page(request, "security.html", active="security", notice=notice,
                    devices=device_list(conn, user["id"], this_web=getattr(request.state, "session_hash", None)),
                    changed=user["password_changed_at"])

    @app.post("/security/password", response_class=HTMLResponse)
    def security_password(request: Request, current_password: str = Form(""), new_password: str = Form(""),
                          repeat_password: str = Form(""), csrf: str = Form("")):
        user, _ = current(request)
        if not user:
            return login_redirect(request)
        if not check_csrf(request, csrf):
            return message(request, "Form expired", "Go back, reload the page and try again.")
        conn = conn_for(request)
        error, field, n = change_password(conn, user, current_password, new_password, repeat_password,
                                          this_web=request.state.session_hash)
        if error:
            return page(request, "security.html", status=400, active="security", error=error, field=field,
                        devices=device_list(conn, user["id"], this_web=request.state.session_hash), changed=user["password_changed_at"])
        return RedirectResponse(f"/security?done=password&n={n}", status_code=303)

    @app.post("/security/signout")
    def security_signout(request: Request, device: str = Form(""), csrf: str = Form("")):
        user, _ = current(request)
        if not user:
            return login_redirect(request)
        if not check_csrf(request, csrf):
            return message(request, "Form expired", "Go back, reload the page and try again.")
        mine = device == "web_" + request.state.session_hash[:16]
        sign_out_device(conn_for(request), user["id"], device)
        if mine:   # signed this browser out: like the Sign out button
            response = RedirectResponse("/", status_code=303)
            response.delete_cookie("dc_session")
            return response
        return RedirectResponse("/security?done=one", status_code=303)

    @app.post("/security/signout-others")
    def security_signout_others(request: Request, csrf: str = Form("")):
        user, _ = current(request)
        if not user:
            return login_redirect(request)
        if not check_csrf(request, csrf):
            return message(request, "Form expired", "Go back, reload the page and try again.")
        n = sign_out_others(conn_for(request), user["id"], this_web=request.state.session_hash)
        return RedirectResponse(f"/security?done=others&n={n}", status_code=303)

    @app.get("/topup", response_class=HTMLResponse)
    def topup_page(request: Request, next: str = ""):
        user = need_user(request)
        if not user:
            return login_redirect(request)
        conn = conn_for(request)
        return page(request, "topup.html", balance=ledger.balance(conn, user["id"]), next=next if next.startswith("/pay/") else "",
                    active="topup")

    # ---------------------------------------------------------------- transfers by account number

    def recent_payees(conn, user_id: int, limit: int = 6) -> list[dict]:
        rows = conn.execute("""SELECT u.name, a.number, COUNT(*) AS times, MAX(t.created_at) AS last
                               FROM transfers t JOIN users u ON u.id = t.to_user JOIN accounts a ON a.user_id = u.id
                               WHERE t.from_user = ? AND t.status = 'sent' GROUP BY t.to_user ORDER BY last DESC LIMIT ?""",
                            (user_id, limit)).fetchall()
        return [{**dict(r), "number_display": ledger.format_number(r["number"])} for r in rows]

    def payee_info(conn, user, number_text: str, name: str) -> dict:
        """Checks an account number and the name the sender expects. Returns {"ok": False, "error"} or the payee's details."""
        compact = ledger.normalize_number(number_text)
        if not compact:
            return {"ok": False, "field": "number", "error": "Enter the account number."}
        if not ledger.number_valid(compact):
            return {"ok": False, "field": "number", "error": "This is not a valid account number. Check it: it looks like DC00 0000 0000."}
        if not lookup_allowed(user["id"]):
            return {"ok": False, "field": "number", "error": "Too many account checks. Wait 10 minutes and try again."}
        acct = ledger.account_by_number(conn, compact)
        if not acct:
            return {"ok": False, "field": "number", "error": "No account has this number."}
        if acct["user_id"] == user["id"]:
            return {"ok": False, "field": "number", "error": "This is your own account."}
        if not name.strip():
            return {"ok": False, "field": "name", "error": "Enter the account holder's name.", "number": ledger.format_number(compact)}
        check = ledger.name_check(name, acct["name"])
        prior = conn.execute("""SELECT COUNT(*) AS n, MAX(created_at) AS last FROM transfers
                                WHERE from_user = ? AND to_user = ? AND status = 'sent'""", (user["id"], acct["user_id"])).fetchone()
        return {"ok": True, "user_id": acct["user_id"], "number": ledger.format_number(compact), "check": check,
                # The real name is shown only when the sender already knows it (or nearly): a guessed number reveals nothing.
                "holder": acct["name"] if check in ("match", "close") else ledger.masked_name(acct["name"]),
                "member_since": time.strftime("%B %Y", time.localtime(acct["created_at"])),
                "times_paid": prior["n"], "last_paid": time.strftime("%d %b %Y", time.localtime(prior["last"])) if prior["last"] else ""}

    @app.get("/transfer", response_class=HTMLResponse)
    def transfer_form(request: Request, to: str = "", name: str = "", notice: str = ""):
        user = need_user(request)
        if not user:
            return login_redirect(request)
        conn = conn_for(request)
        return page(request, "transfer.html", balance=ledger.balance(conn, user["id"]), payees=recent_payees(conn, user["id"]),
                    form={"number": to, "name": name, "amount": "", "reference": ""}, notice=notice, active="transfer")

    @app.post("/transfer/check")
    async def transfer_check(request: Request):
        """Live check while the sender types (the form also works without it)."""
        user = need_user(request)
        if not user or not check_csrf(request, request.headers.get("x-csrf-token", "")):
            return JSONResponse({"ok": False, "error": "Sign in again."}, status_code=401)
        body = await body_json(request)
        info = payee_info(conn_for(request), user, str(body.get("number", "")), str(body.get("name", "")))
        info.pop("user_id", None)
        return info

    @app.post("/transfer")
    def transfer_review(request: Request, number: str = Form(""), name: str = Form(""), amount: str = Form(""),
                        reference: str = Form(""), csrf: str = Form("")):
        user = need_user(request)
        if not user:
            return login_redirect(request)
        conn = conn_for(request)
        form = {"number": number, "name": name, "amount": amount, "reference": reference}

        def again(error: str, field: str = ""):
            return page(request, "transfer.html", status=400, balance=ledger.balance(conn, user["id"]), error=error, field=field,
                        payees=recent_payees(conn, user["id"]), form=form, active="transfer")

        if not check_csrf(request, csrf):
            return again("The form expired. Please check the details and try again.")
        tid, error, field = make_review(conn, user, number, name, amount, reference)
        if not tid:
            return again(error, field)
        return RedirectResponse(f"/transfer/{tid}", status_code=303)

    def make_review(conn, user, number: str, name: str, amount: str, reference: str) -> tuple[str | None, str, str]:
        """Checks a transfer and stores it for review. Returns (transfer id, "", "") or (None, error, field)."""
        if len(reference) > 140:
            return None, "Keep the reference under 140 characters.", "reference"
        info = payee_info(conn, user, number, name)
        if not info["ok"]:
            return None, info["error"], info["field"]
        try:
            cents = parse_amount(amount)
        except ValueError as e:
            return None, str(e), "amount"
        if cents > s.payment_max_cents:
            return None, f"The most you can send at once is {fmt(s.payment_max_cents)} {s.symbol}.", "amount"
        if cents > ledger.balance(conn, user["id"]):
            return None, f"You have {fmt(ledger.balance(conn, user['id']))} {s.symbol}: not enough for this transfer.", "amount"
        tid = new_id("trf")
        conn.execute("""INSERT INTO transfers (id, from_user, to_user, amount, reference, name_entered, name_check, status, created_at, expires_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 'review', ?, ?)""",
                     (tid, user["id"], info["user_id"], cents, reference.strip(), name.strip(), info["check"], now(), now() + 600))
        return tid, "", ""

    def confirm_transfer(conn, user, t, accept_mismatch: bool) -> str | None:
        """Sends a reviewed transfer once. Returns an error text, or None when it is sent (or was already)."""
        if t["name_check"] == "none" and not accept_mismatch:
            return "The name does not match. Tick the box to confirm you still want to send."
        try:
            with tx(conn):
                cur = conn.execute("SELECT status, expires_at FROM transfers WHERE id = ?", (t["id"],)).fetchone()
                if cur["status"] == "sent":   # a second click, or another tab: send only once
                    return None
                if cur["status"] != "review":
                    raise LedgerError("This transfer was cancelled.")
                if cur["expires_at"] < now():
                    raise LedgerError("This review expired after 10 minutes. Start the transfer again.")
                txn = ledger.transfer(conn, ledger.account_of(conn, user["id"]), ledger.account_of(conn, t["to_user"]), t["amount"],
                                      "transfer", ref=t["id"], memo=t["reference"])
                conn.execute("UPDATE transfers SET status = 'sent', txn_id = ? WHERE id = ?", (txn, t["id"]))
        except LedgerError as e:
            return "You no longer have enough balance for this transfer." if isinstance(e, ledger.InsufficientFunds) else str(e)
        return None

    def load_transfer(conn, tid: str, user_id: int):
        return conn.execute("""SELECT t.*, u.name AS to_name, u.created_at AS to_since, a.number AS to_number
                               FROM transfers t JOIN users u ON u.id = t.to_user JOIN accounts a ON a.user_id = u.id
                               WHERE t.id = ? AND t.from_user = ?""", (tid, user_id)).fetchone()

    def transfer_page(request: Request, user, t, status: int = 200, error: str = ""):
        conn = conn_for(request)
        expired = t["status"] == "review" and t["expires_at"] < now()
        prior = conn.execute("SELECT COUNT(*) AS n FROM transfers WHERE from_user = ? AND to_user = ? AND status = 'sent' AND id != ?",
                             (user["id"], t["to_user"], t["id"])).fetchone()["n"]
        bal = ledger.balance(conn, user["id"])
        return page(request, "transfer_review.html", status=status, t=t, error=error, expired=expired, new_payee=prior == 0,
                    holder=t["to_name"] if t["name_check"] in ("match", "close") or t["status"] == "sent" else ledger.masked_name(t["to_name"]),
                    to_number=ledger.format_number(t["to_number"]), since=time.strftime("%B %Y", time.localtime(t["to_since"])),
                    balance=bal, after=bal - t["amount"], active="transfer")

    @app.get("/transfer/{tid}", response_class=HTMLResponse)
    def transfer_show(request: Request, tid: str):
        user = need_user(request)
        if not user:
            return login_redirect(request)
        t = load_transfer(conn_for(request), tid, user["id"])
        if not t:
            return message(request, "Not found", "There is no such transfer.", status=404)
        return transfer_page(request, user, t)

    @app.post("/transfer/{tid}")
    def transfer_decide(request: Request, tid: str, action: str = Form(...), csrf: str = Form(""), accept_mismatch: str = Form("")):
        user = need_user(request)
        if not user:
            return login_redirect(request)
        conn = conn_for(request)
        t = load_transfer(conn, tid, user["id"])
        if not t:
            return message(request, "Not found", "There is no such transfer.", status=404)
        if not check_csrf(request, csrf):
            return transfer_page(request, user, t, 400, "The form expired. Please try again.")
        if action == "cancel":
            conn.execute("UPDATE transfers SET status = 'canceled' WHERE id = ? AND status = 'review'", (tid,))
            return RedirectResponse("/transfer?" + urlencode({"notice": "Transfer cancelled."}), status_code=303)
        if t["status"] == "canceled":
            return RedirectResponse(f"/transfer/{tid}", status_code=303)
        error = confirm_transfer(conn, user, t, bool(accept_mismatch))
        if error:
            return transfer_page(request, user, load_transfer(conn, tid, user["id"]), 400, error)
        return RedirectResponse(f"/transfer/{tid}", status_code=303)

    # ---------------------------------------------------------------- statement

    PERIODS = {"month": "This month", "last_month": "Last month", "3m": "Last 3 months", "year": "This year", "all": "All time"}

    def period_range(period: str, start: str, end: str) -> tuple[int | None, int | None, str]:
        def day(text: str) -> int | None:
            try:
                return int(time.mktime(time.strptime(text, "%Y-%m-%d")))
            except (ValueError, OverflowError):
                return None
        if start or end:
            a, b = day(start), day(end)
            return a, (b + 86400 if b is not None else None), "custom"
        lt = time.localtime()
        if period == "month":
            return month_start(), None, period
        if period == "last_month":
            this = month_start()
            return month_start(this - 86400), this, period
        if period == "3m":
            y, m = lt.tm_year, lt.tm_mon - 2
            if m < 1:
                y, m = y - 1, m + 12
            return int(time.mktime((y, m, 1, 0, 0, 0, 0, 0, -1))), None, period
        if period == "year":
            return int(time.mktime((lt.tm_year, 1, 1, 0, 0, 0, 0, 0, -1))), None, period
        return None, None, "all"

    def statement_for(request: Request, user, period: str, start: str, end: str, kind: str, direction: str, q: str):
        a, b, period = period_range(period, start, end)
        st = ledger.statement(conn_for(request), user["id"], start=a, end=b, kind=kind if kind in ledger.KIND_LABELS else "",
                              direction=direction, query=q.strip()[:80])
        label = PERIODS.get(period) or f"{start or 'start'} to {end or 'today'}"
        return st, a, b, label, period

    @app.get("/statement", response_class=HTMLResponse)
    def statement_page(request: Request, period: str = "month", start: str = "", end: str = "", kind: str = "", direction: str = "", q: str = ""):
        user = need_user(request)
        if not user:
            return login_redirect(request)
        st, a, b, label, period = statement_for(request, user, period, start, end, kind, direction, q)
        conn = conn_for(request)
        return page(request, "statement.html", st=st, label=label, period=period, periods=PERIODS, kinds=ledger.KIND_LABELS,
                    f={"start": start, "end": end, "kind": kind, "direction": direction, "q": q},
                    number=ledger.number_of(conn, user["id"]), generated=now(),
                    query=urlencode({k: v for k, v in (("period", period), ("start", start), ("end", end), ("kind", kind),
                                                       ("direction", direction), ("q", q)) if v}), active="statement")

    @app.get("/statement.csv")
    def statement_csv(request: Request, period: str = "month", start: str = "", end: str = "", kind: str = "", direction: str = "", q: str = ""):
        user = need_user(request)
        if not user:
            return login_redirect(request)
        st, *_ = statement_for(request, user, period, start, end, kind, direction, q)

        def cell(v) -> str:
            v = str(v)
            return "'" + v if v[:1] in ("=", "+", "-", "@", "\t", "\r") else v   # stops formulas running in spreadsheets

        out = io.StringIO()
        w = csv.writer(out)
        w.writerow(["Date", "Time", "Type", "Counterparty", "Counterparty account", "Details", "Transaction ID",
                    "Money in", "Money out", "Balance", "Currency"])
        for r in reversed(st["lines"]):
            w.writerow([time.strftime("%Y-%m-%d", time.localtime(r["created_at"])), time.strftime("%H:%M:%S", time.localtime(r["created_at"])),
                        r["kind_label"], cell(r["counterparty"]), r["other_number_display"], cell(r["details"]), r["id"],
                        f"{r['amount'] / 100:.2f}" if r["amount"] > 0 else "", f"{-r['amount'] / 100:.2f}" if r["amount"] < 0 else "",
                        f"{r['balance_after'] / 100:.2f}", s.symbol])
        name = f"{s.name.lower()}-statement-{time.strftime('%Y%m%d')}.csv"
        return Response(out.getvalue(), media_type="text/csv; charset=utf-8",
                        headers={"Content-Disposition": f'attachment; filename="{name}"'})

    @app.get("/statement/{txn_id}", response_class=HTMLResponse)
    def transaction_page(request: Request, txn_id: str):
        user = need_user(request)
        if not user:
            return login_redirect(request)
        conn = conn_for(request)
        line = ledger.statement_line(conn, user["id"], txn_id)
        if not line:
            return message(request, "Not found", "There is no such transaction on your account.", status=404)
        return page(request, "transaction.html", r=line, number=ledger.number_of(conn, user["id"]), active="statement")

    # ---------------------------------------------------------------- top-ups

    def credit_topup(conn: sqlite3.Connection, topup_id: str, paid_cents: int, currency: str) -> bool:
        """Credits a paid top-up once, however many times Stripe tells us (webhook and return page both may)."""
        with tx(conn):
            t = conn.execute("SELECT * FROM topups WHERE id = ?", (topup_id,)).fetchone()
            if not t or t["status"] == "paid":
                return False
            if currency.lower() != "eur" or paid_cents != t["amount"]:
                raise LedgerError(f"Top-up {topup_id}: paid {paid_cents} {currency}, expected {t['amount']} eur")
            ledger.transfer(conn, ledger.issuance_account(conn), ledger.account_of(conn, t["user_id"]), t["amount"], "topup",
                            ref=topup_id, memo="Card top-up")
            conn.execute("UPDATE topups SET status = 'paid' WHERE id = ?", (topup_id,))
        return True

    @app.post("/topup")
    def topup(request: Request, amount: str = Form(...), csrf: str = Form(""), next: str = Form("")):
        user, _ = current(request)
        if not user:
            return login_redirect(request)
        if not check_csrf(request, csrf):
            return message(request, "Form expired", "Go back, reload the page and try again.")
        try:
            cents = parse_amount(amount)
        except ValueError as e:
            return message(request, "Top-up", str(e))
        if not s.topup_min_cents <= cents <= s.topup_max_cents:
            return message(request, "Top-up", f"Top up between {fmt(s.topup_min_cents)} and {fmt(s.topup_max_cents)} €.")
        nxt = next if next.startswith("/pay/") else ""
        if not s.stripe_enabled and not s.dev:
            return message(request, "Top-up unavailable", "Card payments are not set up on this server yet.", status=503)
        url = start_topup(conn_for(request), user, cents, nxt)
        if url is None:
            return RedirectResponse(nxt or "/wallet?" + urlencode({"notice": f"Test top-up: {fmt(cents)} {s.symbol} added."}), status_code=303)
        return RedirectResponse(url, status_code=303)

    def start_topup(conn, user, cents: int, nxt: str = "", app_return: bool = False) -> str | None:
        """Starts a top-up. Returns the Stripe Checkout address to open, or None if it was credited at once (DC_DEV)."""
        tid = new_id("top")
        if not s.stripe_enabled:
            # Development only: no card, the coins are simply created.
            conn.execute("INSERT INTO topups (id, user_id, amount, status, created_at) VALUES (?, ?, ?, 'pending', ?)",
                         (tid, user["id"], cents, now()))
            credit_topup(conn, tid, cents, "eur")
            return None
        import stripe
        q = {"top": tid, "next": nxt, **({"app": "1"} if app_return else {})}
        done = f"{s.base_url}/topup/done?" + urlencode(q) + "&session_id={CHECKOUT_SESSION_ID}"
        session = stripe.checkout.Session.create(
            api_key=s.stripe_secret_key, mode="payment", client_reference_id=str(user["id"]),
            customer_email=user["email"], success_url=done, cancel_url=f"{s.base_url}/topup/cancelled" if app_return else f"{s.base_url}/wallet",
            line_items=[{"quantity": 1, "price_data": {"currency": "eur", "unit_amount": cents,
                                                        "product_data": {"name": f"{fmt(cents)} {s.name} ({s.symbol})"}}}],
            metadata={"topup_id": tid, "user_id": str(user["id"])},
            payment_intent_data={"metadata": {"topup_id": tid}})
        conn.execute("INSERT INTO topups (id, user_id, amount, stripe_session_id, status, created_at) VALUES (?, ?, ?, ?, 'pending', ?)",
                     (tid, user["id"], cents, session.id, now()))
        return session.url

    @app.get("/topup/done")
    def topup_done(request: Request, top: str, session_id: str, next: str = "", app: str = ""):
        """Stripe sends the customer back here; the webhook may not have arrived yet, so ask Stripe directly."""
        import stripe
        conn = conn_for(request)
        t = conn.execute("SELECT * FROM topups WHERE id = ? AND stripe_session_id = ?", (top, session_id)).fetchone()
        if t and t["status"] != "paid":
            cs = stripe.checkout.Session.retrieve(session_id, api_key=s.stripe_secret_key)
            if cs.payment_status == "paid":
                credit_topup(conn, top, cs.amount_total, cs.currency)
        if app:   # started in the phone app: the browser tab hands back to it
            return page(request, "app_return.html", title="Top-up received", text="Your balance is updated.")
        return RedirectResponse(next if next.startswith("/pay/") else "/wallet?" + urlencode({"notice": "Top-up received."}), status_code=303)

    @app.get("/topup/cancelled", response_class=HTMLResponse)
    def topup_cancelled(request: Request):
        return page(request, "app_return.html", title="Top-up cancelled", text="Nothing was charged.")

    @app.post("/stripe/webhook")
    async def stripe_webhook(request: Request):
        import stripe
        payload = await request.body()
        try:
            event = stripe.Webhook.construct_event(payload, request.headers.get("stripe-signature", ""), s.stripe_webhook_secret)
        except Exception:
            return JSONResponse({"error": "bad signature"}, status_code=400)
        event = json.loads(payload)  # the signature is checked: read the plain JSON (Stripe objects are not dicts)
        if event["type"] in ("checkout.session.completed", "checkout.session.async_payment_succeeded"):
            cs = event["data"]["object"]
            if cs.get("payment_status") == "paid" and (cs.get("metadata") or {}).get("topup_id"):
                credit_topup(conn_for(request), cs["metadata"]["topup_id"], cs["amount_total"], cs["currency"])
        return {"received": True}

    # ---------------------------------------------------------------- developers (partner sites)

    def app_row(conn, app_id: int, owner: int):
        return conn.execute("SELECT * FROM apps WHERE id = ? AND owner_id = ?", (app_id, owner)).fetchone()

    def parse_uris(text: str) -> list[str]:
        uris = [u.strip() for u in re.split(r"[\s,]+", text) if u.strip()]
        for u in uris:
            if not security.valid_http_url(u, allow_http=s.dev or urlsplit(u).hostname in ("localhost", "127.0.0.1")):
                raise ValueError(f"Not a valid https address: {u}")
        return uris

    @app.get("/developers", response_class=HTMLResponse)
    def developers(request: Request):
        user, _ = current(request)
        if not user:
            return login_redirect(request)
        apps = conn_for(request).execute("SELECT * FROM apps WHERE owner_id = ? ORDER BY id", (user["id"],)).fetchall()
        return page(request, "developers.html", active="developers", apps=apps)

    @app.post("/developers/apps")
    def create_app_(request: Request, name: str = Form(...), redirect_uris: str = Form(""), webhook_url: str = Form(""),
                    csrf: str = Form("")):
        user, _ = current(request)
        if not user:
            return login_redirect(request)
        if not check_csrf(request, csrf):
            return message(request, "Form expired", "Go back, reload the page and try again.")
        try:
            uris = parse_uris(redirect_uris)
            if webhook_url.strip():
                parse_uris(webhook_url)
        except ValueError as e:
            return message(request, "Not created", str(e))
        secret = security.token("dc_sk_")
        client_id = security.token("dc_app_", 12)
        conn = conn_for(request)
        cur = conn.execute("""INSERT INTO apps (owner_id, name, client_id, secret_hash, secret_hint, webhook_url, webhook_secret,
                              redirect_uris, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                           (user["id"], name.strip()[:60] or "My site", client_id, security.sha256(secret), secret[-4:],
                            webhook_url.strip(), security.token("whsec_"), json.dumps(uris), now()))
        return page(request, "app.html", active="developers", a=app_row(conn, cur.lastrowid, user["id"]), new_secret=secret,
                    uris=uris, events=[])

    @app.get("/developers/apps/{app_id}", response_class=HTMLResponse)
    def show_app(request: Request, app_id: int):
        user, _ = current(request)
        if not user:
            return login_redirect(request)
        conn = conn_for(request)
        a = app_row(conn, app_id, user["id"])
        if not a:
            return message(request, "Not found", "No such site.", status=404)
        events = conn.execute("SELECT * FROM webhook_events WHERE app_id = ? ORDER BY created_at DESC LIMIT 20", (app_id,)).fetchall()
        return page(request, "app.html", active="developers", a=a, uris=json.loads(a["redirect_uris"]), events=events)

    @app.post("/developers/apps/{app_id}")
    def update_app(request: Request, app_id: int, action: str = Form(...), name: str = Form(""), redirect_uris: str = Form(""),
                   webhook_url: str = Form(""), csrf: str = Form("")):
        user, _ = current(request)
        if not user:
            return login_redirect(request)
        conn = conn_for(request)
        a = app_row(conn, app_id, user["id"])
        if not a or not check_csrf(request, csrf):
            return message(request, "Not saved", "Go back, reload the page and try again.")
        new_secret = None
        if action == "save":
            try:
                uris = parse_uris(redirect_uris)
                if webhook_url.strip():
                    parse_uris(webhook_url)
            except ValueError as e:
                return message(request, "Not saved", str(e))
            conn.execute("UPDATE apps SET name = ?, redirect_uris = ?, webhook_url = ? WHERE id = ?",
                         (name.strip()[:60] or a["name"], json.dumps(uris), webhook_url.strip(), app_id))
        elif action == "new_secret":
            new_secret = security.token("dc_sk_")
            conn.execute("UPDATE apps SET secret_hash = ?, secret_hint = ? WHERE id = ?", (security.sha256(new_secret), new_secret[-4:], app_id))
        elif action == "new_webhook_secret":
            conn.execute("UPDATE apps SET webhook_secret = ? WHERE id = ?", (security.token("whsec_"), app_id))
        elif action == "retry_webhooks":
            conn.execute("UPDATE webhook_events SET next_attempt_at = ?, attempts = 0 WHERE app_id = ? AND delivered_at IS NULL", (now(), app_id))
        a = app_row(conn, app_id, user["id"])
        events = conn.execute("SELECT * FROM webhook_events WHERE app_id = ? ORDER BY created_at DESC LIMIT 20", (app_id,)).fetchall()
        return page(request, "app.html", active="developers", a=a, uris=json.loads(a["redirect_uris"]), events=events, new_secret=new_secret,
                    notice="Saved." if action == "save" else None)

    # ---------------------------------------------------------------- API for partner sites

    def api_app(request: Request) -> sqlite3.Row:
        """The partner site making the call, from its secret key: "Authorization: Bearer dc_sk_..."."""
        auth = request.headers.get("authorization", "")
        key = auth[7:].strip() if auth.lower().startswith("bearer ") else ""
        if not key.startswith("dc_sk_"):
            raise ApiError(401, "unauthorized", "Send your secret key: Authorization: Bearer dc_sk_...")
        a = conn_for(request).execute("SELECT * FROM apps WHERE secret_hash = ?", (security.sha256(key),)).fetchone()
        if not a:
            raise ApiError(401, "unauthorized", "Unknown or replaced secret key")
        return a

    def public_user_id(uid: int | None) -> str | None:
        return f"usr_{uid}" if uid else None

    def payment_json(p: sqlite3.Row) -> dict:
        return {
            "id": p["id"], "object": "payment", "status": p["status"],
            "amount": p["amount"], "currency": s.symbol, "amount_display": f"{fmt(p['amount'])} {s.symbol}",
            "description": p["description"], "order_ref": p["order_ref"], "metadata": json.loads(p["metadata"]),
            "customer": public_user_id(p["customer_id"]), "payer": public_user_id(p["payer_id"]),
            "amount_refunded": p["refunded"], "pay_url": f"{s.base_url}/pay/{p['id']}",
            "return_url": p["return_url"], "cancel_url": p["cancel_url"],
            "created": p["created_at"], "expires_at": p["expires_at"], "paid_at": p["paid_at"],
        }

    def load_payment(conn, pid: str, app_id: int | None = None) -> sqlite3.Row | None:
        p = conn.execute("SELECT * FROM payments WHERE id = ?", (pid,)).fetchone()
        if p and app_id is not None and p["app_id"] != app_id:
            return None
        if p and p["status"] == "pending" and p["expires_at"] < now():
            conn.execute("UPDATE payments SET status = 'expired' WHERE id = ? AND status = 'pending'", (pid,))
            p = conn.execute("SELECT * FROM payments WHERE id = ?", (pid,)).fetchone()
        return p

    def allowed_return(a: sqlite3.Row, url: str) -> bool:
        """Return and cancel URLs must be on one of the site's registered addresses (no open redirects)."""
        origins = {security.origin(u) for u in json.loads(a["redirect_uris"])}
        return security.valid_http_url(url, allow_http=True) and security.origin(url) in origins

    async def body_json(request: Request) -> dict:
        try:
            data = await request.json()
        except Exception:
            raise ApiError(400, "invalid_json", "Send a JSON body") from None
        if not isinstance(data, dict):
            raise ApiError(400, "invalid_json", "Send a JSON object")
        return data

    @app.post("/api/v1/payments")
    async def api_create_payment(request: Request):
        a = api_app(request)
        data = await body_json(request)
        amount = data.get("amount")
        if not isinstance(amount, int) or isinstance(amount, bool) or not 1 <= amount <= s.payment_max_cents:
            raise ApiError(400, "invalid_amount", f"amount: whole cents of {s.symbol}, 1 to {s.payment_max_cents} (1250 = 12.50 {s.symbol})")
        description = str(data.get("description") or "").strip()
        if not 1 <= len(description) <= 200:
            raise ApiError(400, "invalid_description", "description: 1 to 200 characters, shown to the customer")
        return_url, cancel_url = str(data.get("return_url") or ""), str(data.get("cancel_url") or data.get("return_url") or "")
        if not allowed_return(a, return_url) or not allowed_return(a, cancel_url):
            raise ApiError(400, "invalid_return_url", "return_url and cancel_url must be on one of your site's registered addresses")
        metadata = data.get("metadata") or {}
        if not isinstance(metadata, dict) or len(json.dumps(metadata)) > 2000:
            raise ApiError(400, "invalid_metadata", "metadata: a JSON object, up to 2000 characters")
        customer = None
        if data.get("customer"):
            m = re.fullmatch(r"usr_(\d+)", str(data["customer"]))
            conn = conn_for(request)
            if not m or not conn.execute("SELECT 1 FROM users WHERE id = ?", (int(m.group(1)),)).fetchone():
                raise ApiError(400, "invalid_customer", "customer: a DarkCoin user id (usr_...) from /api/v1/me")
            customer = int(m.group(1))
        key = request.headers.get("idempotency-key") or None
        conn = conn_for(request)
        if key:
            old = conn.execute("SELECT * FROM payments WHERE app_id = ? AND idempotency_key = ?", (a["id"], key)).fetchone()
            if old:
                return JSONResponse(payment_json(old), status_code=200)
        pid = new_id("pay")
        try:
            conn.execute("""INSERT INTO payments (id, app_id, amount, description, order_ref, metadata, status, customer_id, return_url,
                            cancel_url, idempotency_key, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, 'pending', ?, ?, ?, ?, ?, ?)""",
                         (pid, a["id"], amount, description, str(data.get("order_ref") or "")[:100], json.dumps(metadata), customer,
                          return_url, cancel_url, key, now(), now() + s.payment_ttl_minutes * 60))
        except sqlite3.IntegrityError:  # the same Idempotency-Key at the same moment
            old = conn.execute("SELECT * FROM payments WHERE app_id = ? AND idempotency_key = ?", (a["id"], key)).fetchone()
            return JSONResponse(payment_json(old), status_code=200)
        return JSONResponse(payment_json(load_payment(conn, pid)), status_code=201)

    @app.get("/api/v1/payments/{pid}")
    def api_get_payment(request: Request, pid: str):
        a = api_app(request)
        p = load_payment(conn_for(request), pid, a["id"])
        if not p:
            raise ApiError(404, "not_found", "No such payment")
        return payment_json(p)

    @app.get("/api/v1/payments")
    def api_list_payments(request: Request, limit: int = 20, status: str = ""):
        a = api_app(request)
        q, args = "SELECT * FROM payments WHERE app_id = ?", [a["id"]]
        if status:
            q += " AND status = ?"
            args.append(status)
        rows = conn_for(request).execute(q + " ORDER BY created_at DESC, rowid DESC LIMIT ?", (*args, max(1, min(limit, 100)))).fetchall()
        return {"object": "list", "data": [payment_json(r) for r in rows]}

    @app.post("/api/v1/payments/{pid}/cancel")
    def api_cancel_payment(request: Request, pid: str):
        a = api_app(request)
        conn = conn_for(request)
        with tx(conn):
            p = load_payment(conn, pid, a["id"])
            if not p:
                raise ApiError(404, "not_found", "No such payment")
            if p["status"] != "pending":
                raise ApiError(409, "not_pending", f"The payment is {p['status']}")
            conn.execute("UPDATE payments SET status = 'canceled' WHERE id = ?", (pid,))
            webhooks.queue_event(conn, a["id"], "payment.canceled", payment_json(load_payment(conn, pid)))
        return payment_json(load_payment(conn, pid))

    @app.post("/api/v1/payments/{pid}/refunds")
    async def api_refund(request: Request, pid: str):
        a = api_app(request)
        data = await body_json(request) if await request.body() else {}
        conn = conn_for(request)
        try:
            with tx(conn):
                p = load_payment(conn, pid, a["id"])
                if not p:
                    raise ApiError(404, "not_found", "No such payment")
                if p["status"] not in ("succeeded", "refunded"):
                    raise ApiError(409, "not_paid", f"The payment is {p['status']}")
                left = p["amount"] - p["refunded"]
                amount = data.get("amount", left)
                if not isinstance(amount, int) or isinstance(amount, bool) or not 1 <= amount <= left:
                    raise ApiError(400, "invalid_amount", f"amount: 1 to {left} cents (what is left to refund)")
                rid = new_id("re")
                txn = ledger.transfer(conn, ledger.account_of(conn, a["owner_id"]), ledger.account_of(conn, p["payer_id"]), amount,
                                      "refund", ref=rid, memo=f"Refund from {a['name']}: {p['description']}")
                conn.execute("INSERT INTO refunds (id, payment_id, amount, reason, txn_id, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                             (rid, pid, amount, str(data.get("reason") or "")[:200], txn, now()))
                conn.execute("UPDATE payments SET refunded = refunded + ?, status = CASE WHEN refunded + ? >= amount THEN 'refunded' ELSE status END WHERE id = ?",
                             (amount, amount, pid))
                refund = {"id": rid, "object": "refund", "payment": pid, "amount": amount, "created": now()}
                webhooks.queue_event(conn, a["id"], "payment.refunded", {**payment_json(load_payment(conn, pid)), "refund": refund})
        except InsufficientFunds:
            raise ApiError(402, "insufficient_funds", "Your DarkCoin balance is too low for this refund") from None
        return JSONResponse(refund, status_code=201)

    @app.get("/api/v1/balance")
    def api_balance(request: Request):
        a = api_app(request)
        b = ledger.balance(conn_for(request), a["owner_id"])
        return {"object": "balance", "amount": b, "currency": s.symbol, "amount_display": f"{fmt(b)} {s.symbol}"}

    # ---------------------------------------------------------------- the customer's payment page

    def pay_context(request: Request, p, user):
        a = conn_for(request).execute("SELECT name FROM apps WHERE id = ?", (p["app_id"],)).fetchone()
        bal = ledger.balance(conn_for(request), user["id"]) if user else 0
        return {"p": p, "merchant": a["name"], "balance": bal, "short": max(0, p["amount"] - bal)}

    def cancel_payment_by_payer(conn, pid: str):
        with tx(conn):
            p = load_payment(conn, pid)
            if p and p["status"] == "pending":
                conn.execute("UPDATE payments SET status = 'canceled' WHERE id = ?", (pid,))
                webhooks.queue_event(conn, p["app_id"], "payment.canceled", payment_json(load_payment(conn, pid)))
        return load_payment(conn, pid)

    def pay_payment(conn, user, pid: str):
        """The customer pays [pid] from their wallet. Raises InsufficientFunds or LedgerError (nothing changes then)."""
        with tx(conn):
            p = load_payment(conn, pid)
            if not p or p["status"] != "pending":
                raise LedgerError(f"This payment is {p['status'] if p else 'not valid'}.")
            if p["customer_id"] and p["customer_id"] != user["id"]:
                raise LedgerError(f"This payment is for another {s.name} account. Sign out and sign in as that account.")
            a = conn.execute("SELECT * FROM apps WHERE id = ?", (p["app_id"],)).fetchone()
            if a["owner_id"] == user["id"]:
                raise LedgerError(f"{a['name']} is your own site: its payments come into this account, so it can't pay them. "
                                  f"Sign in with another {s.name} account to pay.")
            txn = ledger.transfer(conn, ledger.account_of(conn, user["id"]), ledger.account_of(conn, a["owner_id"]), p["amount"],
                                  "payment", ref=pid, memo=f"{a['name']}: {p['description']}")
            conn.execute("UPDATE payments SET status = 'succeeded', payer_id = ?, txn_id = ?, paid_at = ? WHERE id = ?",
                         (user["id"], txn, now(), pid))
            webhooks.queue_event(conn, a["id"], "payment.succeeded", payment_json(load_payment(conn, pid)))
        return load_payment(conn, pid)

    @app.get("/pay/{pid}", response_class=HTMLResponse)
    def pay_page(request: Request, pid: str):
        p = load_payment(conn_for(request), pid)
        if not p:
            return message(request, "Payment not found", "This payment link is not valid.", status=404)
        user, _ = current(request)
        if p["status"] == "pending" and not user:
            return login_redirect(request)
        return page(request, "pay.html", **pay_context(request, p, user), wrong_user=bool(user and p["customer_id"] and p["customer_id"] != user["id"]))

    @app.post("/pay/{pid}")
    def pay_confirm(request: Request, pid: str, action: str = Form(...), csrf: str = Form("")):
        user, _ = current(request)
        if not user:
            return login_redirect(request)
        if not check_csrf(request, csrf):
            return message(request, "Form expired", "Go back, reload the page and try again.")
        conn = conn_for(request)
        if action == "cancel":
            p = cancel_payment_by_payer(conn, pid)
            return RedirectResponse(add_query(p["cancel_url"], darkcoin_payment=pid), status_code=303) if p else message(request, "Not found", "")
        try:
            p = pay_payment(conn, user, pid)
        except InsufficientFunds:
            return page(request, "pay.html", status=402, **pay_context(request, load_payment(conn, pid), user),
                        error="Not enough balance. Top up first.")
        except LedgerError as e:
            return page(request, "pay.html", status=409, **pay_context(request, load_payment(conn, pid), user), error=str(e))
        return RedirectResponse(add_query(p["return_url"], darkcoin_payment=pid), status_code=303)

    # ---------------------------------------------------------------- "Log in with DarkCoin" (OAuth 2.0)

    def oauth_app(request: Request, client_id: str):
        return conn_for(request).execute("SELECT * FROM apps WHERE client_id = ?", (client_id,)).fetchone()

    @app.get("/oauth/authorize", response_class=HTMLResponse)
    def authorize(request: Request, client_id: str = "", redirect_uri: str = "", response_type: str = "code", scope: str = "profile",
                  state: str = "", code_challenge: str = "", code_challenge_method: str = ""):
        a = oauth_app(request, client_id)
        # A bad client or redirect address is shown here, never redirected to (it could be an attacker's address).
        if not a:
            return message(request, "Sign-in error", "Unknown client_id.")
        if redirect_uri not in json.loads(a["redirect_uris"]):
            return message(request, "Sign-in error", "redirect_uri is not one of this site's registered addresses.")
        def fail(err: str):
            return RedirectResponse(add_query(redirect_uri, error=err, **({"state": state} if state else {})), status_code=303)
        scopes = scope.split()
        if response_type != "code":
            return fail("unsupported_response_type")
        if not scopes or any(x not in SCOPES for x in scopes):
            return fail("invalid_scope")
        if code_challenge and code_challenge_method != "S256":
            return fail("invalid_request")
        user, _ = current(request)
        if not user:
            return login_redirect(request)
        return page(request, "consent.html", a=a, scopes=[(x, SCOPES[x]) for x in scopes], scope=" ".join(scopes),
                    redirect_uri=redirect_uri, state=state, code_challenge=code_challenge)

    @app.post("/oauth/authorize")
    def authorize_decide(request: Request, client_id: str = Form(...), redirect_uri: str = Form(...), scope: str = Form(...),
                         state: str = Form(""), code_challenge: str = Form(""), action: str = Form(...), csrf: str = Form("")):
        user, _ = current(request)
        a = oauth_app(request, client_id)
        if not user or not a or redirect_uri not in json.loads(a["redirect_uris"]) or not check_csrf(request, csrf):
            return message(request, "Sign-in error", "Go back to the site and try signing in again.")
        extra = {"state": state} if state else {}
        if action != "allow":
            return RedirectResponse(add_query(redirect_uri, error="access_denied", **extra), status_code=303)
        code = security.token("dc_code_")
        conn_for(request).execute("""INSERT INTO oauth_codes (code_hash, app_id, user_id, redirect_uri, scope, code_challenge, expires_at)
                                     VALUES (?, ?, ?, ?, ?, ?, ?)""",
                                  (security.sha256(code), a["id"], user["id"], redirect_uri, scope, code_challenge or None, now() + 600))
        return RedirectResponse(add_query(redirect_uri, code=code, **extra), status_code=303)

    @app.post("/oauth/token")
    async def token_endpoint(request: Request):
        form = dict((await request.form()).items())
        client_id, secret = form.get("client_id", ""), form.get("client_secret", "")
        auth = request.headers.get("authorization", "")
        if auth.lower().startswith("basic "):
            try:
                client_id, _, secret = base64.b64decode(auth[6:]).decode().partition(":")
            except Exception:
                pass
        def err(code: str, status: int = 400):
            return JSONResponse({"error": code}, status_code=status)
        if form.get("grant_type") != "authorization_code":
            return err("unsupported_grant_type")
        conn = conn_for(request)
        a = conn.execute("SELECT * FROM apps WHERE client_id = ?", (client_id,)).fetchone()
        if not a:
            return err("invalid_client", 401)
        with tx(conn):
            c = conn.execute("SELECT * FROM oauth_codes WHERE code_hash = ?", (security.sha256(form.get("code", "")),)).fetchone()
            if not c or c["used"] or c["expires_at"] < now() or c["app_id"] != a["id"] or c["redirect_uri"] != form.get("redirect_uri"):
                return err("invalid_grant")
            # A server proves itself with its secret; a browser or phone app (which cannot keep one) with PKCE.
            if secret:
                if not security.hmac.compare_digest(security.sha256(secret), a["secret_hash"]):
                    return err("invalid_client", 401)
            elif not (c["code_challenge"] and security.pkce_ok(form.get("code_verifier", ""), c["code_challenge"])):
                return err("invalid_grant")
            conn.execute("UPDATE oauth_codes SET used = 1 WHERE code_hash = ?", (c["code_hash"],))
            access = security.token("dc_at_")
            conn.execute("INSERT INTO oauth_tokens (token_hash, app_id, user_id, scope, expires_at) VALUES (?, ?, ?, ?, ?)",
                         (security.sha256(access), a["id"], c["user_id"], c["scope"], now() + 3600))
        return {"access_token": access, "token_type": "Bearer", "expires_in": 3600, "scope": c["scope"]}

    @app.get("/api/v1/me")
    def me(request: Request):
        auth = request.headers.get("authorization", "")
        tok = auth[7:].strip() if auth.lower().startswith("bearer ") else ""
        conn = conn_for(request)
        t = conn.execute("SELECT * FROM oauth_tokens WHERE token_hash = ? AND expires_at > ?", (security.sha256(tok), now())).fetchone()
        if not t:
            raise ApiError(401, "invalid_token", "Send a valid access token from /oauth/token")
        u = conn.execute("SELECT * FROM users WHERE id = ?", (t["user_id"],)).fetchone()
        scopes = t["scope"].split()
        out = {"id": public_user_id(u["id"]), "object": "user"}
        if "profile" in scopes:
            out["name"] = u["name"]
            out["account_number"] = ledger.format_number(ledger.number_of(conn, u["id"]))
        if "email" in scopes:
            out["email"] = u["email"]
        if "balance" in scopes:
            b = ledger.balance(conn, u["id"])
            out["balance"] = {"amount": b, "currency": s.symbol, "amount_display": f"{fmt(b)} {s.symbol}"}
        return out

    # ---------------------------------------------------------------- phone app API (/api/app/...)
    # The Android app signs in with email + password and gets a device token (Bearer dc_mt_...). Every money action
    # uses the same functions as the web pages: transfers are still reviewed and confirmed, payments still confirmed.

    APP_TOKEN_DAYS = 30

    def app_error(status: int, code: str, message_: str, field: str = "") -> JSONResponse:
        body = {"code": code, "message": message_}
        if field:
            body["field"] = field
        return JSONResponse({"error": body}, status_code=status)

    def app_user(request: Request):
        auth = request.headers.get("authorization", "")
        tok = auth[7:].strip() if auth.lower().startswith("bearer ") else ""
        if not tok.startswith("dc_mt_"):
            raise ApiError(401, "signed_out", "Sign in again.")
        conn = conn_for(request)
        h = security.sha256(tok)
        row = conn.execute("""SELECT u.* FROM app_tokens t JOIN users u ON u.id = t.user_id
                              WHERE t.token_hash = ? AND t.expires_at > ?""", (h, now())).fetchone()
        if not row:
            raise ApiError(401, "signed_out", "Your sign-in expired. Sign in again.")
        request.state.app_hash = h
        conn.execute("UPDATE app_tokens SET last_used_at = ?, expires_at = ? WHERE token_hash = ?",
                     (now(), now() + APP_TOKEN_DAYS * 86400, h))
        return row

    def new_app_token(conn, user_id: int, device: str) -> str:
        tok = security.token("dc_mt_")
        conn.execute("INSERT INTO app_tokens (token_hash, user_id, device, created_at, last_used_at, expires_at) VALUES (?, ?, ?, ?, ?, ?)",
                     (security.sha256(tok), user_id, device[:80], now(), now(), now() + APP_TOKEN_DAYS * 86400))
        return tok

    def profile_json(conn, u) -> dict:
        number = ledger.number_of(conn, u["id"])
        return {"name": u["name"], "email": u["email"], "account_number": ledger.format_number(number),
                "account_number_compact": number, "member_since": u["created_at"]}

    def line_json(r: dict) -> dict:
        keep = ("id", "kind", "kind_label", "direction", "amount", "balance_after", "created_at", "counterparty", "details",
                "other_number_display", "order_ref", "pay_description", "ref")
        return {k: r.get(k) for k in keep}

    @app.get("/api/app/config")
    def app_config():
        """What the app shows before sign-in."""
        return {"name": s.name, "symbol": s.symbol, "stripe": s.stripe_enabled, "test_mode": not s.stripe_enabled,
                "topup_min": s.topup_min_cents, "topup_max": s.topup_max_cents}

    @app.post("/api/app/login")
    async def app_login(request: Request):
        b = await body_json(request)
        email, password, device = str(b.get("email", "")).strip(), str(b.get("password", "")), str(b.get("device", ""))
        key = email.lower()
        recent = [t for t in login_failures[key] if t > time.time() - 900]
        login_failures[key] = recent
        if len(recent) >= 10:
            return app_error(429, "too_many_tries", "Too many tries. Wait 15 minutes and try again.")
        conn = conn_for(request)
        row = conn.execute("SELECT * FROM users WHERE email = ?", (email,)).fetchone()
        if not row or not security.check_password(password, row["password_hash"]):
            recent.append(time.time())
            return app_error(400, "wrong_login", "Wrong email or password.")
        login_failures.pop(key, None)
        return {"token": new_app_token(conn, row["id"], device), "profile": profile_json(conn, row)}

    @app.post("/api/app/signup")
    async def app_signup(request: Request):
        b = await body_json(request)
        email, name, password = str(b.get("email", "")).strip(), str(b.get("name", "")).strip(), str(b.get("password", ""))
        if not re.fullmatch(r"[^@\s]+@[^@\s]+\.[^@\s]+", email):
            return app_error(400, "invalid_email", "Enter a valid email address.", "email")
        if not 1 <= len(name) <= 60:
            return app_error(400, "invalid_name", "Enter your name (up to 60 characters).", "name")
        if len(password) < 10:
            return app_error(400, "weak_password", "Use a password of at least 10 characters.", "password")
        conn = conn_for(request)
        try:
            with tx(conn):
                cur = conn.execute("INSERT INTO users (email, name, password_hash, created_at) VALUES (?, ?, ?, ?)",
                                   (email, name, security.hash_password(password), now()))
                ledger.assign_number(conn, conn.execute("INSERT INTO accounts (user_id, kind) VALUES (?, 'user')", (cur.lastrowid,)).lastrowid)
        except sqlite3.IntegrityError:
            return app_error(400, "email_taken", "That email already has an account: sign in.", "email")
        row = conn.execute("SELECT * FROM users WHERE id = ?", (cur.lastrowid,)).fetchone()
        return {"token": new_app_token(conn, row["id"], str(b.get("device", ""))), "profile": profile_json(conn, row)}

    @app.post("/api/app/logout")
    def app_logout(request: Request):
        auth = request.headers.get("authorization", "")
        conn_for(request).execute("DELETE FROM app_tokens WHERE token_hash = ?", (security.sha256(auth[7:].strip()),))
        return {"ok": True}

    @app.get("/api/app/home")
    def app_home(request: Request):
        u = app_user(request)
        conn = conn_for(request)
        month = ledger.statement(conn, u["id"], start=month_start())
        return {"profile": profile_json(conn, u), "balance": ledger.balance(conn, u["id"]),
                "month": {k: month[k] for k in ("money_in", "money_out", "count", "opening")},
                "recent": [line_json(r) for r in ledger.history(conn, u["id"], limit=10)],
                "payees": [{"name": p["name"], "account_number": p["number_display"], "times": p["times"]} for p in recent_payees(conn, u["id"])]}

    @app.get("/api/app/statement")
    def app_statement(request: Request, period: str = "month", start: str = "", end: str = "", kind: str = "", direction: str = "", q: str = ""):
        u = app_user(request)
        st, _, _, label, period = statement_for(request, u, period, start, end, kind, direction, q)
        return {"label": label, "period": period, "opening": st["opening"], "closing": st["closing"], "money_in": st["money_in"],
                "money_out": st["money_out"], "count": st["count"], "lines": [line_json(r) for r in st["lines"]]}

    @app.get("/api/app/statement.csv")
    def app_statement_csv(request: Request, period: str = "month", start: str = "", end: str = "", kind: str = "", direction: str = "", q: str = ""):
        u = app_user(request)
        request.state.user, request.state.csrf = u, None   # statement_csv reads the signed-in user
        return statement_csv(request, period, start, end, kind, direction, q)

    @app.get("/api/app/transactions/{txn_id}")
    def app_transaction(request: Request, txn_id: str):
        u = app_user(request)
        line = ledger.statement_line(conn_for(request), u["id"], txn_id)
        if not line:
            raise ApiError(404, "not_found", "There is no such transaction on your account.")
        return line_json(line)

    @app.post("/api/app/transfer/check")
    async def app_transfer_check(request: Request):
        u = app_user(request)
        b = await body_json(request)
        info = payee_info(conn_for(request), u, str(b.get("number", "")), str(b.get("name", "")))
        info.pop("user_id", None)
        return info

    def review_json(conn, u, t) -> dict:
        prior = conn.execute("SELECT COUNT(*) AS n FROM transfers WHERE from_user = ? AND to_user = ? AND status = 'sent' AND id != ?",
                             (u["id"], t["to_user"], t["id"])).fetchone()["n"]
        bal = ledger.balance(conn, u["id"])
        shown = t["to_name"] if t["name_check"] in ("match", "close") or t["status"] == "sent" else ledger.masked_name(t["to_name"])
        status = "expired" if t["status"] == "review" and t["expires_at"] < now() else t["status"]
        return {"id": t["id"], "status": status, "amount": t["amount"], "reference": t["reference"], "name_entered": t["name_entered"],
                "name_check": t["name_check"], "holder": shown, "account_number": ledger.format_number(t["to_number"]),
                "member_since": t["to_since"], "new_payee": prior == 0, "balance": bal,
                "balance_after": bal - t["amount"] if status == "review" else bal, "expires_at": t["expires_at"],
                "txn_id": t["txn_id"], "created_at": t["created_at"]}

    @app.post("/api/app/transfers")
    async def app_transfer_create(request: Request):
        u = app_user(request)
        b = await body_json(request)
        conn = conn_for(request)
        tid, error, field = make_review(conn, u, str(b.get("number", "")), str(b.get("name", "")), str(b.get("amount", "")),
                                        str(b.get("reference", "")))
        if not tid:
            return app_error(400, "invalid_transfer", error, field)
        return review_json(conn, u, load_transfer(conn, tid, u["id"]))

    @app.get("/api/app/transfers/{tid}")
    def app_transfer_get(request: Request, tid: str):
        u = app_user(request)
        conn = conn_for(request)
        t = load_transfer(conn, tid, u["id"])
        if not t:
            raise ApiError(404, "not_found", "There is no such transfer.")
        return review_json(conn, u, t)

    @app.post("/api/app/transfers/{tid}/confirm")
    async def app_transfer_confirm(request: Request, tid: str):
        u = app_user(request)
        b = await body_json(request)
        conn = conn_for(request)
        t = load_transfer(conn, tid, u["id"])
        if not t:
            raise ApiError(404, "not_found", "There is no such transfer.")
        error = confirm_transfer(conn, u, t, bool(b.get("accept_mismatch")))
        if error:
            return app_error(400, "not_sent", error)
        return review_json(conn, u, load_transfer(conn, tid, u["id"]))

    @app.post("/api/app/transfers/{tid}/cancel")
    def app_transfer_cancel(request: Request, tid: str):
        u = app_user(request)
        conn = conn_for(request)
        conn.execute("UPDATE transfers SET status = 'canceled' WHERE id = ? AND from_user = ? AND status = 'review'", (tid, u["id"]))
        t = load_transfer(conn, tid, u["id"])
        if not t:
            raise ApiError(404, "not_found", "There is no such transfer.")
        return review_json(conn, u, t)

    @app.post("/api/app/topup")
    async def app_topup(request: Request):
        u = app_user(request)
        b = await body_json(request)
        try:
            cents = parse_amount(str(b.get("amount", "")))
        except ValueError as e:
            return app_error(400, "invalid_amount", str(e), "amount")
        if not s.topup_min_cents <= cents <= s.topup_max_cents:
            return app_error(400, "invalid_amount", f"Top up between {fmt(s.topup_min_cents)} and {fmt(s.topup_max_cents)} €.", "amount")
        if not s.stripe_enabled and not s.dev:
            return app_error(503, "unavailable", "Card payments are not set up on this server yet.")
        url = start_topup(conn_for(request), u, cents, app_return=True)
        return {"checkout_url": url, "credited": url is None, "balance": ledger.balance(conn_for(request), u["id"])}

    def app_payment_json(conn, u, p) -> dict:
        a = conn.execute("SELECT name FROM apps WHERE id = ?", (p["app_id"],)).fetchone()
        bal = ledger.balance(conn, u["id"])
        return {"id": p["id"], "status": p["status"], "merchant": a["name"], "amount": p["amount"], "description": p["description"],
                "order_ref": p["order_ref"], "balance": bal, "short": max(0, p["amount"] - bal) if p["status"] == "pending" else 0,
                "for_someone_else": bool(p["customer_id"] and p["customer_id"] != u["id"]), "expires_at": p["expires_at"],
                "return_url": add_query(p["return_url"], darkcoin_payment=p["id"]) if p["status"] in ("succeeded", "refunded")
                              else add_query(p["cancel_url"], darkcoin_payment=p["id"])}

    def payment_id_from(text: str) -> str:
        m = re.search(r"(pay_[A-Za-z0-9]+)", text)
        return m.group(1) if m else ""

    @app.get("/api/app/payment")
    def app_payment_by_link(request: Request, link: str = ""):
        """A whole pay link (or any text holding one), so the app can open links shared into it."""
        return app_payment_get(request, payment_id_from(link) or "none")

    @app.get("/api/app/payments/{ref}")
    def app_payment_get(request: Request, ref: str):
        u = app_user(request)
        conn = conn_for(request)
        p = load_payment(conn, payment_id_from(ref))
        if not p:
            raise ApiError(404, "not_found", "This payment link is not valid.")
        return app_payment_json(conn, u, p)

    @app.post("/api/app/payments/{pid}/pay")
    def app_payment_pay(request: Request, pid: str):
        u = app_user(request)
        conn = conn_for(request)
        try:
            p = pay_payment(conn, u, pid)
        except InsufficientFunds:
            return app_error(402, "insufficient_funds", "Not enough balance. Top up first.")
        except LedgerError as e:
            return app_error(409, "not_paid", str(e))
        return app_payment_json(conn, u, p)

    @app.post("/api/app/payments/{pid}/cancel")
    def app_payment_cancel(request: Request, pid: str):
        u = app_user(request)
        conn = conn_for(request)
        p = cancel_payment_by_payer(conn, pid)
        if not p:
            raise ApiError(404, "not_found", "This payment link is not valid.")
        return app_payment_json(conn, u, p)

    # ---- phone app: password and signed-in devices
    @app.post("/api/app/password")
    async def app_password(request: Request):
        u = app_user(request)
        b = await body_json(request)
        new = str(b.get("new", ""))
        error, field, n = change_password(conn_for(request), u, str(b.get("current", "")), new, str(b.get("repeat", new)),
                                          this_app=request.state.app_hash)
        if error:
            return app_error(429 if error.startswith("Too many") else 400, "not_changed", error, field)
        return {"ok": True, "signed_out": n}

    @app.get("/api/app/devices")
    def app_devices(request: Request):
        u = app_user(request)
        conn = conn_for(request)
        return {"devices": device_list(conn, u["id"], this_app=request.state.app_hash),
                "password_changed_at": u["password_changed_at"]}

    @app.post("/api/app/devices/signout-others")
    def app_devices_signout_others(request: Request):
        u = app_user(request)
        return {"ok": True, "signed_out": sign_out_others(conn_for(request), u["id"], this_app=request.state.app_hash)}

    @app.post("/api/app/devices/{device_id}/signout")
    def app_device_signout(request: Request, device_id: str):
        u = app_user(request)
        if not sign_out_device(conn_for(request), u["id"], device_id):
            return app_error(404, "not_found", "That device is not signed in.")
        return {"ok": True, "signed_out": 1, "was_this_phone": device_id == "app_" + request.state.app_hash[:16]}

    return app
