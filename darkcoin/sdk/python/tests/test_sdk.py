import hashlib
import hmac
import json
import os
import sys
import time

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(__file__)))
from darkcoin import DarkCoin, SignatureError, construct_event, fmt, pkce_pair, to_cents  # noqa: E402


def test_amounts():
    assert to_cents("12.50") == 1250 and to_cents(3) == 300 and fmt(1250) == "12.50" and fmt(5) == "0.05"
    with pytest.raises(ValueError):
        to_cents("1.234")


def test_webhook_signature():
    body = json.dumps({"id": "evt_1", "type": "payment.succeeded"}).encode()
    t = int(time.time())
    sig = f"t={t},v1=" + hmac.new(b"whsec_x", f"{t}.".encode() + body, hashlib.sha256).hexdigest()
    assert construct_event(body, sig, "whsec_x")["type"] == "payment.succeeded"
    with pytest.raises(SignatureError):
        construct_event(body + b" ", sig, "whsec_x")
    with pytest.raises(SignatureError):
        construct_event(body, sig, "whsec_other")
    old = t - 1000
    with pytest.raises(SignatureError):
        construct_event(body, f"t={old},v1=" + hmac.new(b"whsec_x", f"{old}.".encode() + body, hashlib.sha256).hexdigest(), "whsec_x")
    with pytest.raises(SignatureError):
        construct_event(body, "garbage", "whsec_x")


def test_authorize_url_and_pkce():
    v, c = pkce_pair()
    assert len(v) > 43 and "=" not in c
    url = DarkCoin(client_id="dc_app_1", base_url="https://dc.example/").authorize_url("https://shop/cb", state="s1", code_challenge=c)
    assert url.startswith("https://dc.example/oauth/authorize?") and "code_challenge_method=S256" in url and "state=s1" in url
