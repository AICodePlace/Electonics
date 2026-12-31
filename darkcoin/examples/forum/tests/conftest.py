"""A pretend DarkCoin for the forum's tests: it signs people in and keeps payments, like the real server's API."""
import hashlib
import hmac
import io
import json
import re
import sys
import time
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

import pytest
from fastapi.testclient import TestClient
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from darkforum.app import Settings, create_app  # noqa: E402
from darkcoin import DarkCoinError  # noqa: E402  (create_app put the SDK on the path)

WHSEC = "whsec_test"


class FakeDarkCoin:
    def __init__(self):
        self.codes, self.payments, self.next_user = {}, {}, None

    # Log in with DarkCoin
    def authorize_url(self, redirect_uri, state, scope="profile", code_challenge=None):
        code = f"code{len(self.codes)}"
        self.codes[code] = self.next_user
        return f"https://dc.test/oauth/authorize?code={code}&state={state}"

    def exchange_code(self, code, redirect_uri, code_verifier=None):
        if code not in self.codes:
            raise DarkCoinError(400, "invalid_grant", "bad code")
        return {"access_token": "at_" + code}

    def me(self, token):
        return self.codes[token[3:]]

    # payments
    def create_payment(self, amount, description, return_url, cancel_url=None, order_ref=None, metadata=None, customer=None, idempotency_key=None):
        pid = f"pay_{len(self.payments) + 1}"
        self.payments[pid] = {"id": pid, "status": "pending", "amount": amount, "order_ref": order_ref, "customer": customer,
                              "payer": None, "description": description, "return_url": return_url}
        return {**self.payments[pid], "pay_url": f"https://dc.test/pay/{pid}"}

    def get_payment(self, pid):
        if pid not in self.payments:
            raise DarkCoinError(404, "not_found", "no such payment")
        return dict(self.payments[pid])

    def pay(self, pid, payer):
        self.payments[pid].update(status="succeeded", payer=payer)


class Forum:
    def __init__(self, tmp_path, **kw):
        self.dc = FakeDarkCoin()
        self.settings = Settings(db_path=str(tmp_path / "forum.db"), uploads=str(tmp_path / "up"), forum_url="http://testserver",
                                 webhook_secret=WHSEC, **kw)
        self.app = create_app(self.settings, self.dc)

    def client(self):
        return TestClient(self.app, follow_redirects=False)

    def sign_in(self, dc_user, name="Someone"):
        """Log in with DarkCoin. Returns a client with the forum's session cookie."""
        c = self.client()
        self.dc.next_user = {"id": dc_user, "name": name}
        r = c.get("/login")
        q = parse_qs(urlsplit(r.headers["location"]).query)
        r = c.get(f"/callback?code={q['code'][0]}&state={q['state'][0]}")
        assert r.status_code == 303, r.text
        return c

    def csrf(self, c, path="/"):
        return re.search(r'name="csrf" value="([^"]+)"', c.get(path).text).group(1)

    def join(self, dc_user, username, pay=True):
        c = self.sign_in(dc_user, username.title())
        r = c.post("/join", data={"username": username, "agree": "1", "csrf": self.csrf(c, "/join")})
        assert r.status_code == 303 and r.headers["location"].startswith("https://dc.test/pay/"), r.text
        pid = r.headers["location"].rsplit("/", 1)[1]
        if pay:
            self.dc.pay(pid, dc_user)
            ref = self.dc.payments[pid]["order_ref"]
            assert c.get(f"/paid?ref={ref}").headers["location"] == "/?n=joined"
        return c

    def webhook(self, c, event: dict, secret=WHSEC):
        body = json.dumps(event).encode()
        t = int(time.time())
        sig = hmac.new(secret.encode(), f"{t}.".encode() + body, hashlib.sha256).hexdigest()
        return c.post("/webhook", content=body, headers={"DarkCoin-Signature": f"t={t},v1={sig}", "content-type": "application/json"})


def jpeg(w=1200, h=900, color=(200, 30, 90), exif_gps=False) -> bytes:
    img = Image.new("RGB", (w, h), color)
    buf = io.BytesIO()
    if exif_gps:
        ex = Image.Exif()
        ex[0x010F] = "PhoneMaker"                 # Make
        ex[0x010E] = "Taken at home, 12 Secret St"
        img.save(buf, "JPEG", exif=ex)
    else:
        img.save(buf, "JPEG")
    return buf.getvalue()


@pytest.fixture
def forum(tmp_path):
    return Forum(tmp_path)
