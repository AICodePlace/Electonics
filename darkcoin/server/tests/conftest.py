import os
import re
import sys

import pytest
from fastapi.testclient import TestClient

sys.path.insert(0, os.path.dirname(os.path.dirname(__file__)))
from darkcoin_server.app import create_app  # noqa: E402
from darkcoin_server.config import Settings  # noqa: E402

SHOP = "https://shop.example.com"


def csrf_of(html: str) -> str:
    return re.search(r'name="csrf" (?:value|content)="([^"]+)"', html).group(1)


class Site:
    def __init__(self, tmp_path, **kw):
        self.settings = Settings(db_path=str(tmp_path / "dc.db"), dev=True, webhook_worker=False, base_url="http://testserver", **kw)
        self.app = create_app(self.settings)

    def client(self) -> TestClient:
        return TestClient(self.app, follow_redirects=False)

    def user(self, email: str, name: str = "User", password: str = "correct horse battery"):
        c = self.client()
        r = c.get("/signup")
        r = c.post("/signup", data={"email": email, "name": name, "password": password, "csrf": csrf_of(r.text)})
        assert r.status_code == 303, r.text
        return c

    def topup(self, c, amount: str):
        r = c.post("/topup", data={"amount": amount, "csrf": csrf_of(c.get("/wallet").text)})
        assert r.status_code == 303, r.text

    def number(self, email: str) -> str:
        from darkcoin_server import db
        conn = db.connect(self.settings.db_path)
        return conn.execute("SELECT a.number FROM accounts a JOIN users u ON u.id = a.user_id WHERE u.email = ?", (email,)).fetchone()["number"]

    def send(self, c, to_email: str, amount: str, name: str, reference: str = "", confirm: bool = True, accept_mismatch: bool = False):
        """Fills in the transfer form (account number of [to_email]), then confirms on the review page."""
        r = c.post("/transfer", data={"number": self.number(to_email), "name": name, "amount": amount, "reference": reference,
                                      "csrf": csrf_of(c.get("/transfer").text)})
        if r.status_code != 303 or not confirm:
            return r
        review = r.headers["location"]
        data = {"action": "confirm", "csrf": csrf_of(c.get(review).text)}
        if accept_mismatch:
            data["accept_mismatch"] = "1"
        return c.post(review, data=data)

    def register_app(self, c, name="Shop", uris=SHOP + "/callback", webhook="http://hooks.example/wh"):
        r = c.post("/developers/apps", data={"name": name, "redirect_uris": uris, "webhook_url": webhook,
                                             "csrf": csrf_of(c.get("/developers").text)})
        assert r.status_code == 200, r.text
        secret = re.search(r"(dc_sk_[\w-]+)", r.text).group(1)
        client_id = re.search(r"(dc_app_[\w-]+)", r.text).group(1)
        whsec = re.search(r"(whsec_[\w-]+)", r.text).group(1)
        return {"secret": secret, "client_id": client_id, "whsec": whsec, "auth": {"Authorization": f"Bearer {secret}"}}


@pytest.fixture
def site(tmp_path):
    return Site(tmp_path)
