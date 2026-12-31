"""The phone app's API: device sign-in, home, statement, transfers (review + confirm), top-up, paying links."""
from conftest import SHOP
from darkcoin_server import db, ledger


def sign_up(c, email, name):
    r = c.post("/api/app/signup", json={"email": email, "name": name, "password": "a long password", "device": "Pixel 8"})
    assert r.status_code == 200, r.text
    return {"Authorization": "Bearer " + r.json()["token"]}, r.json()["profile"]


def test_signup_login_logout(site):
    c = site.client()
    assert c.get("/api/app/config").json()["test_mode"] is True
    h, prof = sign_up(c, "ann@example.com", "Ann")
    assert ledger.number_valid(prof["account_number_compact"]) and prof["account_number"].startswith("DC")
    assert c.post("/api/app/signup", json={"email": "ann@example.com", "name": "A", "password": "a long password"}).json()["error"]["field"] == "email"
    assert c.post("/api/app/signup", json={"email": "x@example.com", "name": "A", "password": "short"}).json()["error"]["field"] == "password"
    bad = c.post("/api/app/login", json={"email": "ann@example.com", "password": "nope"})
    assert bad.status_code == 400 and bad.json()["error"]["code"] == "wrong_login"
    r = c.post("/api/app/login", json={"email": "ann@example.com", "password": "a long password", "device": "Tablet"})
    h2 = {"Authorization": "Bearer " + r.json()["token"]}
    assert c.get("/api/app/home", headers=h2).json()["profile"]["name"] == "Ann"
    c.post("/api/app/logout", headers=h2)
    assert c.get("/api/app/home", headers=h2).status_code == 401
    assert c.get("/api/app/home", headers=h).status_code == 200       # the other device stays signed in
    assert c.get("/api/app/home").status_code == 401
    # A web session cookie or a partner key is not an app token.
    assert c.get("/api/app/home", headers={"Authorization": "Bearer dc_sk_x"}).status_code == 401


def test_transfer_flow_and_statement(site):
    c = site.client()
    ha, _ = sign_up(c, "ann@example.com", "Ann Lee")
    hb, bob = sign_up(c, "bob@example.com", "Bob Jones")
    r = c.post("/api/app/topup", json={"amount": "40"}, headers=ha).json()
    assert r["credited"] and r["checkout_url"] is None and r["balance"] == 4000
    assert c.post("/api/app/topup", json={"amount": "0.5"}, headers=ha).status_code == 400
    chk = c.post("/api/app/transfer/check", json={"number": bob["account_number"], "name": "bob jones"}, headers=ha).json()
    assert chk["check"] == "match" and chk["holder"] == "Bob Jones"
    bad = c.post("/api/app/transfers", json={"number": bob["account_number"], "name": "Bob", "amount": "99"}, headers=ha)
    assert bad.status_code == 400 and bad.json()["error"]["field"] == "amount"
    rv = c.post("/api/app/transfers", json={"number": bob["account_number"], "name": "Zed", "amount": "15", "reference": "Tickets"}, headers=ha).json()
    assert rv["status"] == "review" and rv["name_check"] == "none" and rv["holder"] == "B•• J••••" and rv["new_payee"] and rv["balance_after"] == 2500
    assert ledger.balance(db.connect(site.settings.db_path), 2) == 0
    no = c.post(f"/api/app/transfers/{rv['id']}/confirm", json={}, headers=ha)
    assert no.status_code == 400 and "does not match" in no.json()["error"]["message"]
    assert c.get(f"/api/app/transfers/{rv['id']}", headers=hb).status_code == 404          # not Bob's to see
    sent = c.post(f"/api/app/transfers/{rv['id']}/confirm", json={"accept_mismatch": True}, headers=ha).json()
    assert sent["status"] == "sent" and sent["holder"] == "Bob Jones" and sent["txn_id"]
    again = c.post(f"/api/app/transfers/{rv['id']}/confirm", json={"accept_mismatch": True}, headers=ha).json()
    assert again["status"] == "sent"
    assert c.get("/api/app/home", headers=hb).json()["balance"] == 1500
    rv2 = c.post("/api/app/transfers", json={"number": bob["account_number"], "name": "Bob Jones", "amount": "1"}, headers=ha).json()
    assert not rv2["new_payee"]
    assert c.post(f"/api/app/transfers/{rv2['id']}/cancel", headers=ha).json()["status"] == "canceled"
    assert c.post(f"/api/app/transfers/{rv2['id']}/confirm", json={}, headers=ha).status_code == 400
    home = c.get("/api/app/home", headers=ha).json()
    assert home["balance"] == 2500 and home["month"]["money_out"] == 1500 and home["payees"][0]["name"] == "Bob Jones"
    st = c.get("/api/app/statement?period=all", headers=ha).json()
    assert [l["balance_after"] for l in st["lines"]] == [2500, 4000] and st["lines"][0]["details"] == "Tickets"
    one = c.get(f"/api/app/transactions/{st['lines'][0]['id']}", headers=ha).json()
    assert one["counterparty"] == "Bob Jones" and one["other_number_display"] == bob["account_number"]
    assert c.get(f"/api/app/transactions/{st['lines'][0]['id']}", headers=site.client().post(
        "/api/app/signup", json={"email": "e@example.com", "name": "E", "password": "a long password"}).json() and
        {"Authorization": "Bearer " + c.post("/api/app/login", json={"email": "e@example.com", "password": "a long password"}).json()["token"]}).status_code == 404
    csv_text = c.get("/api/app/statement.csv?period=all", headers=ha).text
    assert csv_text.startswith("Date,Time,Type") and "Tickets" in csv_text
    ledger.check_books(db.connect(site.settings.db_path))


def test_paying_a_link_in_the_app(site):
    keys = site.register_app(site.user("shop@example.com", "Shop Owner"), name="Dark Shop")
    api = site.client()
    pid = api.post("/api/v1/payments", json={"amount": 1250, "description": "Tee", "order_ref": "o1", "return_url": SHOP + "/done"},
                   headers=keys["auth"]).json()["id"]
    c = site.client()
    h, _ = sign_up(c, "cust@example.com", "Cust")
    p = c.get("/api/app/payment", params={"link": f"Pay here: https://dc.example/pay/{pid} thanks"}, headers=h).json()   # a whole link works too
    assert p["merchant"] == "Dark Shop" and p["amount"] == 1250 and p["short"] == 1250
    assert c.post(f"/api/app/payments/{pid}/pay", headers=h).status_code == 402
    c.post("/api/app/topup", json={"amount": "20"}, headers=h)
    paid = c.post(f"/api/app/payments/{pid}/pay", headers=h).json()
    assert paid["status"] == "succeeded" and paid["return_url"] == f"{SHOP}/done?darkcoin_payment={pid}" and paid["balance"] == 750
    assert c.post(f"/api/app/payments/{pid}/pay", headers=h).status_code == 409
    assert api.get(f"/api/v1/payments/{pid}", headers=keys["auth"]).json()["status"] == "succeeded"
    pid2 = api.post("/api/v1/payments", json={"amount": 100, "description": "x", "return_url": SHOP + "/done"}, headers=keys["auth"]).json()["id"]
    assert c.post(f"/api/app/payments/{pid2}/cancel", headers=h).json()["status"] == "canceled"
    assert c.get("/api/app/payments/nothing", headers=h).status_code == 404
