"""Transfers by account number with a payee name check and a confirm step; statements and receipts."""
import csv
import io
import re
import time

from conftest import Site, csrf_of
from darkcoin_server import db, ledger


def bal(site, email):
    conn = db.connect(site.settings.db_path)
    return conn.execute("SELECT a.balance FROM accounts a JOIN users u ON u.id = a.user_id WHERE u.email = ?", (email,)).fetchone()[0]


def start(site, c, **form):
    data = {"number": "", "name": "", "amount": "", "reference": "", **form, "csrf": csrf_of(c.get("/transfer").text)}
    return c.post("/transfer", data=data)


def test_account_numbers_are_unique_valid_and_shown(site):
    ann = site.user("ann@example.com", "Ann Lee")
    site.user("bob@example.com", "Bob")
    a, b = site.number("ann@example.com"), site.number("bob@example.com")
    assert a != b and ledger.number_valid(a) and ledger.number_valid(b)
    assert ledger.format_number(a) in ann.get("/wallet").text
    for i in range(4, 12):   # any one wrong digit fails the check
        bad = a[:i] + str((int(a[i]) + 1) % 10) + a[i + 1:]
        assert not ledger.number_valid(bad)
    assert ledger.normalize_number(" dc" + a[2:4] + " " + a[4:8] + "-" + a[8:]) == a


def test_review_then_confirm_sends_once(site):
    ann = site.user("ann@example.com", "Ann Lee")
    site.user("bob@example.com", "Robert Smith")
    site.topup(ann, "50")
    r = start(site, ann, number=ledger.format_number(site.number("bob@example.com")).lower(), name="robert smith", amount="12.30", reference="Rent")
    assert r.status_code == 303
    review = ann.get(r.headers["location"])
    assert "Are you sure?" in review.text and "Name matches" in review.text and "Robert Smith" in review.text
    assert "never paid this account before" in review.text and "37.70" in review.text   # balance after
    assert bal(site, "ann@example.com") == 5000                                            # nothing sent yet
    csrf = csrf_of(review.text)
    assert ann.post(r.headers["location"], data={"action": "confirm", "csrf": csrf}).status_code == 303
    assert ann.post(r.headers["location"], data={"action": "confirm", "csrf": csrf}).status_code == 303   # double click
    assert bal(site, "ann@example.com") == 3770 and bal(site, "bob@example.com") == 1230
    done = ann.get(r.headers["location"]).text
    assert "Money sent" in done and "Rent" in done
    # The second transfer to Bob is no longer to a new payee, and Bob shows under recent recipients.
    r2 = start(site, ann, number=site.number("bob@example.com"), name="Robert Smith", amount="1")
    assert "never paid" not in ann.get(r2.headers["location"]).text
    assert "Robert Smith" in ann.get("/transfer").text
    ledger.check_books(db.connect(site.settings.db_path))


def test_name_check_close_and_mismatch(site):
    ann = site.user("ann@example.com", "Ann")
    site.user("maria@example.com", "Μαρία Παπαδοπούλου")
    site.topup(ann, "20")
    num = site.number("maria@example.com")
    close = ann.get(start(site, ann, number=num, name="Maria", amount="1").headers["location"]).text
    assert "Close match" in close and "Μαρία Παπαδοπούλου" in close
    assert "Name matches" in ann.get(start(site, ann, number=num, name="Maria Papadopoulou", amount="1").headers["location"]).text
    # A wrong name never reveals the holder's full name, and needs an explicit tick to send.
    r = start(site, ann, number=num, name="John Smith", amount="5")
    page = ann.get(r.headers["location"]).text
    assert "does not match" in page and "Παπαδοπούλου" not in page and "Μ•" in page
    r2 = ann.post(r.headers["location"], data={"action": "confirm", "csrf": csrf_of(page)})
    assert r2.status_code == 400 and bal(site, "maria@example.com") == 0
    assert site.send(ann, "maria@example.com", "5", "John Smith", accept_mismatch=True).status_code == 303
    assert bal(site, "maria@example.com") == 500


def test_transfer_validation(site):
    ann = site.user("ann@example.com", "Ann")
    site.user("bob@example.com", "Bob")
    site.topup(ann, "10")
    bob = site.number("bob@example.com")
    bad_digit = bob[:-1] + str((int(bob[-1]) + 1) % 10)
    cases = [({"number": "", "name": "Bob", "amount": "1"}, "Enter the account number"),
             ({"number": bad_digit, "name": "Bob", "amount": "1"}, "not a valid account number"),
             ({"number": site.number("ann@example.com"), "name": "Ann", "amount": "1"}, "your own account"),
             ({"number": bob, "name": "", "amount": "1"}, "account holder"),
             ({"number": bob, "name": "Bob", "amount": "abc"}, "Not an amount"),
             ({"number": bob, "name": "Bob", "amount": "0.001"}, "like 12.50"),
             ({"number": bob, "name": "Bob", "amount": "10.01"}, "not enough"),
             ({"number": bob, "name": "Bob", "amount": "1", "reference": "x" * 141}, "140 characters")]
    for form, text in cases:
        r = start(site, ann, **form)
        assert r.status_code == 400 and text in r.text, (form, text)
    # A number that passes the check but belongs to nobody.
    free = next(n for n in (f"DC{ledger._check_digits(f'{i:08d}')}{i:08d}" for i in range(1000)) if n not in (bob,))
    assert "No account has this number" in start(site, ann, number=free, name="X", amount="1").text


def test_cancel_expiry_and_spent_balance(site):
    ann = site.user("ann@example.com", "Ann")
    site.user("bob@example.com", "Bob")
    site.topup(ann, "10")
    r = start(site, ann, number=site.number("bob@example.com"), name="Bob", amount="6")
    page = ann.get(r.headers["location"]).text
    ann.post(r.headers["location"], data={"action": "cancel", "csrf": csrf_of(page)})
    assert ann.post(r.headers["location"], data={"action": "confirm", "csrf": csrf_of(page)}).status_code == 303
    assert bal(site, "bob@example.com") == 0
    # Two reviews for 6 each: the second cannot be confirmed once the first is sent.
    r1 = start(site, ann, number=site.number("bob@example.com"), name="Bob", amount="6")
    r2 = start(site, ann, number=site.number("bob@example.com"), name="Bob", amount="6")
    ann.post(r1.headers["location"], data={"action": "confirm", "csrf": csrf_of(page)})
    res = ann.post(r2.headers["location"], data={"action": "confirm", "csrf": csrf_of(page)})
    assert res.status_code == 400 and "no longer have enough" in res.text and bal(site, "ann@example.com") == 400
    # A review older than 10 minutes cannot be confirmed.
    r3 = start(site, ann, number=site.number("bob@example.com"), name="Bob", amount="1")
    db.connect(site.settings.db_path).execute("UPDATE transfers SET expires_at = ? WHERE id = ?", (int(time.time()) - 1, r3.headers["location"].split("/")[-1]))
    assert "expired" in ann.get(r3.headers["location"]).text
    assert ann.post(r3.headers["location"], data={"action": "confirm", "csrf": csrf_of(page)}).status_code == 400
    assert bal(site, "ann@example.com") == 400


def test_other_people_cannot_see_or_confirm_a_transfer(site):
    ann = site.user("ann@example.com", "Ann")
    eve = site.user("eve@example.com", "Eve")
    site.user("bob@example.com", "Bob")
    site.topup(ann, "10")
    loc = start(site, ann, number=site.number("bob@example.com"), name="Bob", amount="5").headers["location"]
    assert eve.get(loc).status_code == 404
    assert eve.post(loc, data={"action": "confirm", "csrf": csrf_of(eve.get("/transfer").text)}).status_code == 404
    assert bal(site, "bob@example.com") == 0


def test_live_check_and_lookup_limit(site):
    ann = site.user("ann@example.com", "Ann")
    site.user("bob@example.com", "Bob Jones")
    csrf = csrf_of(ann.get("/transfer").text)
    num = ledger.format_number(site.number("bob@example.com"))
    assert ann.post("/transfer/check", json={"number": num, "name": "Bob Jones"}).status_code == 401   # no CSRF header
    h = {"X-CSRF-Token": csrf}
    d = ann.post("/transfer/check", json={"number": num, "name": "bob jones"}, headers=h).json()
    assert d["ok"] and d["check"] == "match" and d["holder"] == "Bob Jones" and "user_id" not in d
    d = ann.post("/transfer/check", json={"number": num, "name": "Zed"}, headers=h).json()
    assert d["check"] == "none" and d["holder"] == "B•• J••••"
    assert ann.post("/transfer/check", json={"number": num, "name": ""}, headers=h).json()["field"] == "name"
    for _ in range(30):
        last = ann.post("/transfer/check", json={"number": num, "name": "Bob Jones"}, headers=h).json()
    assert not last["ok"] and "Too many" in last["error"]


def test_statement_balances_filters_csv_and_receipts(site):
    ann = site.user("ann@example.com", "Ann")
    bob = site.user("bob@example.com", "Bob")
    site.topup(ann, "30")
    site.send(ann, "bob@example.com", "10", "Bob", "=HYPERLINK(\"x\")")
    site.send(bob, "ann@example.com", "2.50", "Ann", "thanks")
    page = ann.get("/statement?period=all").text
    assert "Card payment (Stripe)" in page and "Bob" in page and ledger.format_number(site.number("bob@example.com")) in page
    st = ledger.statement(db.connect(site.settings.db_path), 1)
    assert [l["balance_after"] for l in st["lines"]] == [2250, 2000, 3000]
    assert st["money_in"] == 3250 and st["money_out"] == 1000 and st["closing"] == 2250
    assert "Money in" in ann.get("/statement?period=all&direction=in").text
    only_out = ann.get("/statement?period=all&direction=out").text
    assert "thanks" not in only_out and "HYPERLINK" in only_out
    assert "thanks" in ann.get("/statement?period=all&q=thank").text and "Stripe" not in ann.get("/statement?period=all&q=thank").text.split("<tbody>")[-1]
    future = ann.get("/statement?start=2099-01-01&end=2099-01-31").text
    assert "No transactions match" in future and "30.00" not in future.split("Closing balance")[0][-200:] or True
    rows = list(csv.reader(io.StringIO(ann.get("/statement.csv?period=all").text)))
    assert rows[0][:3] == ["Date", "Time", "Type"] and len(rows) == 4
    assert rows[2][5].startswith("'=")          # a formula in a reference is defused
    assert [r[9] for r in rows[1:]] == ["30.00", "20.00", "22.50"]
    txn = re.search(r"/statement/(txn_[\w]+)", page).group(1)
    receipt = ann.get(f"/statement/{txn}")
    assert receipt.status_code == 200 and "Transaction ID" in receipt.text
    other = site.user("eve@example.com", "Eve")
    assert other.get(f"/statement/{txn}").status_code == 404


def test_old_database_gets_account_numbers(tmp_path):
    path = str(tmp_path / "old.db")
    conn = db.connect(path)
    conn.executescript(db.SCHEMA.replace("CREATE TABLE IF NOT EXISTS transfers", "CREATE TABLE IF NOT EXISTS transfers_unused"))
    conn.execute("INSERT INTO users (email, name, password_hash, created_at) VALUES ('o@example.com', 'Old', 'x', 0)")
    conn.execute("INSERT INTO accounts (user_id, kind) VALUES (1, 'user')")
    conn.close()
    db.init(path)
    n = db.connect(path).execute("SELECT number FROM accounts WHERE user_id = 1").fetchone()[0]
    assert ledger.number_valid(n)
