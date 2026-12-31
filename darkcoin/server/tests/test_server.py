import base64
import hashlib
import hmac
import json
import re
import sqlite3
import threading
import time
from urllib.parse import parse_qs, urlsplit

import httpx
import pytest

from conftest import SHOP, Site, csrf_of
from darkcoin_server import db, ledger, webhooks


def balance(site, email):
    conn = db.connect(site.settings.db_path)
    uid = conn.execute("SELECT id FROM users WHERE email = ?", (email,)).fetchone()["id"]
    return ledger.balance(conn, uid)


def books(site):
    ledger.check_books(db.connect(site.settings.db_path))


def new_payment(c, keys, amount=1250, **extra):
    body = {"amount": amount, "description": "Blue T-shirt", "order_ref": "A-1", "return_url": SHOP + "/thanks",
            "cancel_url": SHOP + "/cart", **extra}
    return c.post("/api/v1/payments", json=body, headers=keys["auth"])


# ------------------------------------------------------------------ accounts and wallet

def test_signup_login_and_csrf(site):
    c = site.user("ann@example.com", "Ann")
    assert "Good to see you, Ann" in c.get("/wallet").text
    other = site.client()
    other.get("/login")
    assert other.post("/login", data={"email": "ann@example.com", "password": "correct horse battery", "csrf": "wrong"}).status_code == 400
    r = other.post("/login", data={"email": "ann@example.com", "password": "correct horse battery", "csrf": csrf_of(other.get("/login").text),
                                   "next": "//evil.example/x"})
    assert r.status_code == 303 and r.headers["location"] == "/wallet"  # no redirect off the site


def test_duplicate_email_and_short_password(site):
    site.user("ann@example.com")
    c = site.client()
    r = c.post("/signup", data={"email": "ANN@example.com", "name": "x", "password": "long enough pw", "csrf": csrf_of(c.get("/signup").text)})
    assert r.status_code == 400 and "already has an account" in r.text
    r = c.post("/signup", data={"email": "b@example.com", "name": "x", "password": "short", "csrf": csrf_of(c.get("/signup").text)})
    assert r.status_code == 400


def test_login_rate_limit(site):
    site.user("ann@example.com")
    c = site.client()
    for _ in range(10):
        c.post("/login", data={"email": "ann@example.com", "password": "nope", "csrf": csrf_of(c.get("/login").text)})
    r = c.post("/login", data={"email": "ann@example.com", "password": "correct horse battery", "csrf": csrf_of(c.get("/login").text)})
    assert r.status_code == 429


def test_dev_topup_send_and_books(site):
    ann = site.user("ann@example.com", "Ann")
    site.user("bob@example.com", "Bob")
    site.topup(ann, "20")
    assert balance(site, "ann@example.com") == 2000
    r = site.send(ann, "bob@example.com", "7.25", "Bob", "lunch")
    assert r.status_code == 303
    assert balance(site, "ann@example.com") == 1275 and balance(site, "bob@example.com") == 725
    r = site.send(ann, "bob@example.com", "100", "Bob")
    assert r.status_code == 400 and "not enough" in r.text
    assert balance(site, "ann@example.com") == 1275
    books(site)


def test_amount_parsing():
    assert ledger.parse_amount("12.5") == 1250 and ledger.parse_amount("12,50") == 1250 and ledger.parse_amount("3") == 300
    for bad in ("0", "-1", "1.234", "abc", "nan", "inf", ""):
        with pytest.raises(ValueError):
            ledger.parse_amount(bad)


def test_no_topup_without_stripe_outside_dev(tmp_path):
    site = Site(tmp_path)
    site.settings.dev = False
    c = site.user("ann@example.com")
    r = c.post("/topup", data={"amount": "10", "csrf": csrf_of(c.get("/wallet").text)})
    assert r.status_code == 503 and balance(site, "ann@example.com") == 0


def test_stripe_webhook_credits_once(tmp_path):
    site = Site(tmp_path, stripe_webhook_secret="whsec_test")
    c = site.user("ann@example.com")
    conn = db.connect(site.settings.db_path)
    uid = conn.execute("SELECT id FROM users").fetchone()["id"]
    conn.execute("INSERT INTO topups (id, user_id, amount, stripe_session_id, status, created_at) VALUES ('top_1', ?, 2500, 'cs_1', 'pending', 0)", (uid,))
    event = {"id": "evt_1", "object": "event", "type": "checkout.session.completed",
             "data": {"object": {"id": "cs_1", "object": "checkout.session", "payment_status": "paid", "amount_total": 2500,
                                 "currency": "eur", "metadata": {"topup_id": "top_1"}}}}
    payload = json.dumps(event)
    t = int(time.time())
    sig = hmac.new(b"whsec_test", f"{t}.{payload}".encode(), hashlib.sha256).hexdigest()
    for _ in range(2):  # Stripe may deliver twice
        r = c.post("/stripe/webhook", content=payload, headers={"Stripe-Signature": f"t={t},v1={sig}"})
        assert r.status_code == 200, r.text
    assert balance(site, "ann@example.com") == 2500
    assert c.post("/stripe/webhook", content=payload, headers={"Stripe-Signature": f"t={t},v1={'0' * 64}"}).status_code == 400
    books(site)


# ------------------------------------------------------------------ payments

def test_payment_flow_with_webhook(site):
    shop_owner = site.user("shop@example.com", "Shop Owner")
    keys = site.register_app(shop_owner, name="Tee Shop")
    api = site.client()
    r = new_payment(api, keys)
    assert r.status_code == 201, r.text
    p = r.json()
    assert p["status"] == "pending" and p["amount"] == 1250 and p["pay_url"].endswith("/pay/" + p["id"])

    cust = site.user("cust@example.com", "Cust")
    site.client()  # signed-out visitor is sent to sign in
    assert site.client().get(f"/pay/{p['id']}").headers["location"].startswith("/login?next=%2Fpay%2F")
    page = cust.get(f"/pay/{p['id']}")
    assert "Tee Shop" in page.text and "You need 12.50" in page.text
    site.topup(cust, "20")
    page = cust.get(f"/pay/{p['id']}")
    assert page.headers["x-frame-options"] == "DENY"
    r = cust.post(f"/pay/{p['id']}", data={"action": "pay", "csrf": csrf_of(page.text)})
    assert r.status_code == 303 and r.headers["location"] == f"{SHOP}/thanks?darkcoin_payment={p['id']}"
    # Paying twice does not take money twice.
    r = cust.post(f"/pay/{p['id']}", data={"action": "pay", "csrf": csrf_of(page.text)})
    assert r.status_code == 409
    assert balance(site, "cust@example.com") == 750 and balance(site, "shop@example.com") == 1250
    got = api.get(f"/api/v1/payments/{p['id']}", headers=keys["auth"]).json()
    assert got["status"] == "succeeded" and got["payer"].startswith("usr_")
    assert api.get("/api/v1/balance", headers=keys["auth"]).json()["amount"] == 1250

    # The webhook is signed with the app's secret.
    seen = []
    def handler(request: httpx.Request):
        seen.append(request)
        return httpx.Response(200)
    conn = db.connect(site.settings.db_path)
    assert webhooks.deliver_due(conn, allow_private=True, client=httpx.Client(transport=httpx.MockTransport(handler))) == 1
    body = seen[0].content
    t, v1 = (kv.split("=", 1)[1] for kv in seen[0].headers["DarkCoin-Signature"].split(","))
    assert hmac.compare_digest(v1, hmac.new(keys["whsec"].encode(), f"{t}.".encode() + body, hashlib.sha256).hexdigest())
    evt = json.loads(body)
    assert evt["type"] == "payment.succeeded" and evt["data"]["id"] == p["id"]
    books(site)


def test_payment_validation(site):
    owner = site.user("shop@example.com")
    keys = site.register_app(owner)
    api = site.client()
    assert api.post("/api/v1/payments", json={"amount": 100}).status_code == 401
    assert api.post("/api/v1/payments", json={}, headers={"Authorization": "Bearer dc_sk_nope"}).status_code == 401
    assert new_payment(api, keys, amount=12.5).json()["error"]["code"] == "invalid_amount"
    assert new_payment(api, keys, amount=0).status_code == 400
    assert new_payment(api, keys, amount=True).status_code == 400
    assert new_payment(api, keys, return_url="https://evil.example/x").json()["error"]["code"] == "invalid_return_url"
    assert new_payment(api, keys, cancel_url="javascript:alert(1)").status_code == 400
    assert new_payment(api, keys, customer="usr_999").json()["error"]["code"] == "invalid_customer"
    assert new_payment(api, keys, description="").status_code == 400


def test_idempotency_key(site):
    keys = site.register_app(site.user("shop@example.com"))
    api = site.client()
    h = {**keys["auth"], "Idempotency-Key": "order-77"}
    body = {"amount": 500, "description": "x", "return_url": SHOP + "/ok"}
    a = api.post("/api/v1/payments", json=body, headers=h)
    b = api.post("/api/v1/payments", json=body, headers=h)
    assert a.status_code == 201 and b.status_code == 200 and a.json()["id"] == b.json()["id"]


def test_other_apps_cannot_see_payment(site):
    k1 = site.register_app(site.user("one@example.com"))
    k2 = site.register_app(site.user("two@example.com"), uris="https://other.example/cb")
    api = site.client()
    pid = new_payment(api, k1).json()["id"]
    assert api.get(f"/api/v1/payments/{pid}", headers=k2["auth"]).status_code == 404
    assert api.post(f"/api/v1/payments/{pid}/refunds", json={}, headers=k2["auth"]).status_code == 404


def test_customer_bound_payment(site):
    keys = site.register_app(site.user("shop@example.com"))
    ann = site.user("ann@example.com")
    bob = site.user("bob@example.com")
    site.topup(bob, "50")
    ann_id = "usr_" + str(db.connect(site.settings.db_path).execute("SELECT id FROM users WHERE email = 'ann@example.com'").fetchone()[0])
    pid = new_payment(site.client(), keys, customer=ann_id).json()["id"]
    page = bob.get(f"/pay/{pid}")
    assert "for another" in page.text
    r = bob.post(f"/pay/{pid}", data={"action": "pay", "csrf": csrf_of(page.text)})
    assert r.status_code == 409 and balance(site, "bob@example.com") == 5000


def test_site_owner_cannot_pay_own_site(site):
    owner = site.user("shop@example.com")
    keys = site.register_app(owner, name="Tee Shop")
    site.topup(owner, "50")
    pid = new_payment(site.client(), keys).json()["id"]
    page = owner.get(f"/pay/{pid}")
    r = owner.post(f"/pay/{pid}", data={"action": "pay", "csrf": csrf_of(page.text)})
    assert r.status_code == 409 and "is your own site" in r.text and balance(site, "shop@example.com") == 5000


def test_cancel_and_expiry(site):
    keys = site.register_app(site.user("shop@example.com"))
    api = site.client()
    cust = site.user("cust@example.com")
    pid = new_payment(api, keys).json()["id"]
    page = cust.get(f"/pay/{pid}")
    r = cust.post(f"/pay/{pid}", data={"action": "cancel", "csrf": csrf_of(page.text)})
    assert r.headers["location"] == f"{SHOP}/cart?darkcoin_payment={pid}"
    assert api.get(f"/api/v1/payments/{pid}", headers=keys["auth"]).json()["status"] == "canceled"
    pid2 = new_payment(api, keys).json()["id"]
    db.connect(site.settings.db_path).execute("UPDATE payments SET expires_at = 1 WHERE id = ?", (pid2,))
    assert api.get(f"/api/v1/payments/{pid2}", headers=keys["auth"]).json()["status"] == "expired"
    pid3 = new_payment(api, keys).json()["id"]
    assert api.post(f"/api/v1/payments/{pid3}/cancel", headers=keys["auth"]).json()["status"] == "canceled"
    assert api.post(f"/api/v1/payments/{pid3}/cancel", headers=keys["auth"]).status_code == 409


def test_refunds(site):
    owner = site.user("shop@example.com")
    keys = site.register_app(owner)
    api = site.client()
    cust = site.user("cust@example.com")
    site.topup(cust, "30")
    pid = new_payment(api, keys, amount=2000).json()["id"]
    page = cust.get(f"/pay/{pid}")
    cust.post(f"/pay/{pid}", data={"action": "pay", "csrf": csrf_of(page.text)})
    r = api.post(f"/api/v1/payments/{pid}/refunds", json={"amount": 500, "reason": "damaged"}, headers=keys["auth"])
    assert r.status_code == 201 and r.json()["amount"] == 500
    assert balance(site, "cust@example.com") == 1500 and balance(site, "shop@example.com") == 1500
    assert api.post(f"/api/v1/payments/{pid}/refunds", json={"amount": 1600}, headers=keys["auth"]).status_code == 400
    # The shop spends its money, then cannot refund the rest.
    site.user("x@example.com")
    site.user("x2@example.com", "Xena")
    assert site.send(owner, "x2@example.com", "14", "Xena").status_code == 303
    assert api.post(f"/api/v1/payments/{pid}/refunds", headers=keys["auth"]).status_code == 402
    owner_topup = site.topup(owner, "20")
    r = api.post(f"/api/v1/payments/{pid}/refunds", headers=keys["auth"])
    assert r.status_code == 201 and r.json()["amount"] == 1500
    p = api.get(f"/api/v1/payments/{pid}", headers=keys["auth"]).json()
    assert p["status"] == "refunded" and p["amount_refunded"] == 2000
    assert balance(site, "cust@example.com") == 3000
    books(site)


def test_no_double_spend_under_concurrency(site):
    """Two payments at the same moment from a wallet that can afford only one."""
    cust = site.user("cust@example.com")
    site.user("shop@example.com")
    site.topup(cust, "10")
    conn0 = db.connect(site.settings.db_path)
    ids = [r["id"] for r in conn0.execute("SELECT a.id FROM accounts a JOIN users u ON u.id = a.user_id ORDER BY u.id")]
    results = []
    def spend():
        conn = db.connect(site.settings.db_path)
        try:
            with db.tx(conn):
                ledger.transfer(conn, ids[0], ids[1], 800, "payment")
                time.sleep(0.05)
            results.append("ok")
        except ledger.InsufficientFunds:
            results.append("short")
    threads = [threading.Thread(target=spend) for _ in range(4)]
    [t.start() for t in threads]
    [t.join() for t in threads]
    assert sorted(results) == ["ok", "short", "short", "short"]
    assert balance(site, "cust@example.com") == 200
    books(site)


# ------------------------------------------------------------------ Log in with DarkCoin

def oauth_start(c, keys, **params):
    q = {"client_id": keys["client_id"], "redirect_uri": SHOP + "/callback", "response_type": "code", "scope": "profile email",
         "state": "xyz", **params}
    return c.get("/oauth/authorize", params=q)


def approve(c, page):
    form = dict(re.findall(r'name="(\w+)" value="([^"]*)"', page.text))
    return c.post("/oauth/authorize", data={**form, "action": "allow"})


def test_oauth_with_secret(site):
    keys = site.register_app(site.user("shop@example.com"))
    ann = site.user("ann@example.com", "Ann")
    page = oauth_start(ann, keys)
    assert "Sign in to Shop" in page.text and "your email address" in page.text
    r = approve(ann, page)
    loc = urlsplit(r.headers["location"])
    q = parse_qs(loc.query)
    assert f"{loc.scheme}://{loc.netloc}{loc.path}" == SHOP + "/callback" and q["state"] == ["xyz"]
    api = site.client()
    tok = api.post("/oauth/token", data={"grant_type": "authorization_code", "code": q["code"][0], "redirect_uri": SHOP + "/callback",
                                          "client_id": keys["client_id"], "client_secret": keys["secret"]})
    assert tok.status_code == 200, tok.text
    me = api.get("/api/v1/me", headers={"Authorization": "Bearer " + tok.json()["access_token"]}).json()
    assert me["name"] == "Ann" and me["email"] == "ann@example.com" and "balance" not in me
    # A code works once.
    again = api.post("/oauth/token", data={"grant_type": "authorization_code", "code": q["code"][0], "redirect_uri": SHOP + "/callback",
                                            "client_id": keys["client_id"], "client_secret": keys["secret"]})
    assert again.status_code == 400


def test_oauth_pkce_and_bad_requests(site):
    keys = site.register_app(site.user("shop@example.com"))
    ann = site.user("ann@example.com")
    verifier = "v" * 50
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).rstrip(b"=").decode()
    r = approve(ann, oauth_start(ann, keys, code_challenge=challenge, code_challenge_method="S256", scope="balance"))
    code = parse_qs(urlsplit(r.headers["location"]).query)["code"][0]
    api = site.client()
    base = {"grant_type": "authorization_code", "code": code, "redirect_uri": SHOP + "/callback", "client_id": keys["client_id"]}
    assert api.post("/oauth/token", data={**base, "code_verifier": "wrong"}).status_code == 400
    tok = api.post("/oauth/token", data={**base, "code_verifier": verifier})
    assert tok.status_code == 200
    me = api.get("/api/v1/me", headers={"Authorization": "Bearer " + tok.json()["access_token"]}).json()
    assert me["balance"]["amount"] == 0 and "name" not in me
    # Unregistered redirect address: an error page, never a redirect there.
    bad = oauth_start(ann, keys, redirect_uri="https://evil.example/cb")
    assert bad.status_code == 400 and "location" not in bad.headers
    denied = ann.post("/oauth/authorize", data={**dict(re.findall(r'name="(\w+)" value="([^"]*)"', oauth_start(ann, keys).text)), "action": "deny"})
    assert "error=access_denied" in denied.headers["location"]
    assert api.get("/api/v1/me", headers={"Authorization": "Bearer dc_at_nope"}).status_code == 401


def test_oauth_then_customer_payment(site):
    """The shop learns who you are with OAuth, then makes a payment only you can confirm."""
    keys = site.register_app(site.user("shop@example.com"))
    ann = site.user("ann@example.com")
    site.topup(ann, "10")
    r = approve(ann, oauth_start(ann, keys))
    code = parse_qs(urlsplit(r.headers["location"]).query)["code"][0]
    api = site.client()
    tok = api.post("/oauth/token", data={"grant_type": "authorization_code", "code": code, "redirect_uri": SHOP + "/callback",
                                          "client_id": keys["client_id"], "client_secret": keys["secret"]}).json()["access_token"]
    uid = api.get("/api/v1/me", headers={"Authorization": f"Bearer {tok}"}).json()["id"]
    pid = new_payment(api, keys, amount=300, customer=uid).json()["id"]
    page = ann.get(f"/pay/{pid}")
    assert ann.post(f"/pay/{pid}", data={"action": "pay", "csrf": csrf_of(page.text)}).status_code == 303
    assert balance(site, "ann@example.com") == 700


def test_webhook_retry_and_private_addresses(site):
    keys = site.register_app(site.user("shop@example.com"), webhook="http://127.0.0.1:9/wh")
    api = site.client()
    api.post(f"/api/v1/payments/{new_payment(api, keys).json()['id']}/cancel", headers=keys["auth"])
    conn = db.connect(site.settings.db_path)
    assert webhooks.deliver_due(conn, allow_private=False) == 0
    row = conn.execute("SELECT * FROM webhook_events").fetchone()
    assert row["attempts"] == 1 and "not a public address" in row["last_error"] and row["next_attempt_at"] > time.time()
