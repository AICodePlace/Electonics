"""DarkCoin SDK for Python: take DarkCoin payments on your site, and "Log in with DarkCoin".

    from darkcoin import DarkCoin
    dc = DarkCoin(secret_key=os.environ["DARKCOIN_SECRET_KEY"], base_url="https://darkcoin.example")
    payment = dc.create_payment(amount=1250, description="Blue T-shirt", return_url="https://shop.example/thanks")
    # send the customer to payment["pay_url"]; when they come back, check dc.get_payment(id)["status"] == "succeeded"

Amounts are whole cents of DarkCoin: 1250 = 12.50 DC = 12.50 EUR. Only the standard library is used.
"""
from __future__ import annotations

import base64
import hashlib
import hmac
import json
import secrets
import time
import urllib.error
import urllib.parse
import urllib.request
from decimal import Decimal

__all__ = ["DarkCoin", "DarkCoinError", "SignatureError", "construct_event", "to_cents", "fmt", "pkce_pair", "new_state"]
__version__ = "1.0.0"


class DarkCoinError(Exception):
    """An error answer from DarkCoin: .status (HTTP), .code (e.g. "invalid_amount", "insufficient_funds") and the message."""

    def __init__(self, status: int, code: str, message: str):
        super().__init__(f"{code}: {message}" if code else message)
        self.status, self.code, self.message = status, code, message


class SignatureError(Exception):
    """A webhook whose DarkCoin-Signature does not match: do not trust its contents."""


def to_cents(amount: str | int | float | Decimal) -> int:
    """'12.50' -> 1250. Use strings or Decimal for money, not floats."""
    d = Decimal(str(amount))
    if d != d.quantize(Decimal("0.01")) or d <= 0:
        raise ValueError(f"Not an amount with at most 2 decimals: {amount}")
    return int(d * 100)


def fmt(cents: int) -> str:
    """1250 -> '12.50'."""
    return f"{cents // 100}.{cents % 100:02d}"


def new_state() -> str:
    """A random value to put in the sign-in link and check when the customer comes back (stops login CSRF)."""
    return secrets.token_urlsafe(24)


def pkce_pair() -> tuple[str, str]:
    """(code_verifier, code_challenge) for sign-in without a client secret (apps and pages that cannot keep one)."""
    verifier = secrets.token_urlsafe(48)
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).rstrip(b"=").decode()
    return verifier, challenge


def construct_event(payload: bytes | str, signature_header: str, webhook_secret: str, tolerance: int = 300) -> dict:
    """Checks a webhook's DarkCoin-Signature header and returns the event. Pass the raw request body, unchanged.

    Raises SignatureError if the signature is wrong or older than [tolerance] seconds (a replayed request).
    """
    body = payload.encode() if isinstance(payload, str) else payload
    try:
        parts = dict(kv.split("=", 1) for kv in signature_header.split(","))
        t, v1 = int(parts["t"]), parts["v1"]
    except (ValueError, KeyError, AttributeError):
        raise SignatureError("Malformed DarkCoin-Signature header") from None
    expected = hmac.new(webhook_secret.encode(), f"{t}.".encode() + body, hashlib.sha256).hexdigest()
    if not hmac.compare_digest(expected, v1):
        raise SignatureError("Signature does not match")
    if abs(time.time() - t) > tolerance:
        raise SignatureError("Signature is too old")
    return json.loads(body)


class DarkCoin:
    """A client for one site. Keep [secret_key] on your server only (environment variable, not in code or web pages)."""

    def __init__(self, secret_key: str | None = None, base_url: str = "http://localhost:8000", client_id: str | None = None,
                 timeout: float = 20):
        self.secret_key, self.client_id, self.timeout = secret_key, client_id, timeout
        self.base_url = base_url.rstrip("/")

    # ------------------------------------------------------------ HTTP

    def _request(self, method: str, path: str, body: dict | None = None, token: str | None = None,
                 form: dict | None = None, headers: dict | None = None) -> dict:
        h = {"Accept": "application/json", "User-Agent": f"darkcoin-python/{__version__}", **(headers or {})}
        auth = token or self.secret_key
        if auth:
            h["Authorization"] = f"Bearer {auth}"
        data = None
        if form is not None:
            data = urllib.parse.urlencode(form).encode()
            h["Content-Type"] = "application/x-www-form-urlencoded"
        elif body is not None:
            data = json.dumps(body).encode()
            h["Content-Type"] = "application/json"
        req = urllib.request.Request(self.base_url + path, data=data, method=method, headers=h)
        try:
            with urllib.request.urlopen(req, timeout=self.timeout) as r:
                return json.loads(r.read() or b"{}")
        except urllib.error.HTTPError as e:
            raw = e.read()
            try:
                err = json.loads(raw)
            except ValueError:
                raise DarkCoinError(e.code, "http_error", raw[:200].decode(errors="replace")) from None
            if isinstance(err.get("error"), dict):
                raise DarkCoinError(e.code, err["error"].get("code", ""), err["error"].get("message", "")) from None
            raise DarkCoinError(e.code, str(err.get("error", "")), str(err.get("error_description", ""))) from None

    def _need_secret(self):
        if not self.secret_key:
            raise ValueError("This call needs your secret key: DarkCoin(secret_key=...)")

    # ------------------------------------------------------------ payments

    def create_payment(self, amount: int, description: str, return_url: str, cancel_url: str | None = None,
                       order_ref: str | None = None, metadata: dict | None = None, customer: str | None = None,
                       idempotency_key: str | None = None) -> dict:
        """Creates a payment and returns it; send the customer to its "pay_url".

        amount: whole cents (1250 = 12.50 DC). return_url / cancel_url: on one of your site's registered addresses;
        DarkCoin adds ?darkcoin_payment=<id>. customer: a "usr_..." id from me(), so only that person can pay.
        idempotency_key: e.g. your order number, so a retried call does not make a second payment.
        """
        self._need_secret()
        body = {"amount": amount, "description": description, "return_url": return_url}
        for k, v in (("cancel_url", cancel_url), ("order_ref", order_ref), ("metadata", metadata), ("customer", customer)):
            if v is not None:
                body[k] = v
        return self._request("POST", "/api/v1/payments", body,
                             headers={"Idempotency-Key": idempotency_key} if idempotency_key else None)

    def get_payment(self, payment_id: str) -> dict:
        """The payment as it is now. Check "status" == "succeeded" (and the amount) before you ship anything."""
        self._need_secret()
        return self._request("GET", f"/api/v1/payments/{urllib.parse.quote(payment_id)}")

    def list_payments(self, limit: int = 20, status: str | None = None) -> list[dict]:
        self._need_secret()
        q = urllib.parse.urlencode({"limit": limit, **({"status": status} if status else {})})
        return self._request("GET", f"/api/v1/payments?{q}")["data"]

    def cancel_payment(self, payment_id: str) -> dict:
        self._need_secret()
        return self._request("POST", f"/api/v1/payments/{urllib.parse.quote(payment_id)}/cancel")

    def refund(self, payment_id: str, amount: int | None = None, reason: str | None = None) -> dict:
        """Gives money back to the payer from your balance: all that is left, or [amount] cents."""
        self._need_secret()
        body = {k: v for k, v in (("amount", amount), ("reason", reason)) if v is not None}
        return self._request("POST", f"/api/v1/payments/{urllib.parse.quote(payment_id)}/refunds", body)

    def balance(self) -> dict:
        """Your site's balance (the wallet of the account that registered it)."""
        self._need_secret()
        return self._request("GET", "/api/v1/balance")

    # ------------------------------------------------------------ Log in with DarkCoin

    def authorize_url(self, redirect_uri: str, state: str, scope: str = "profile", code_challenge: str | None = None) -> str:
        """The link for a "Log in with DarkCoin" button. Scopes: profile, email, balance (space-separated)."""
        if not self.client_id:
            raise ValueError("Sign-in needs your client id: DarkCoin(client_id=...)")
        q = {"response_type": "code", "client_id": self.client_id, "redirect_uri": redirect_uri, "scope": scope, "state": state}
        if code_challenge:
            q.update(code_challenge=code_challenge, code_challenge_method="S256")
        return f"{self.base_url}/oauth/authorize?{urllib.parse.urlencode(q)}"

    def exchange_code(self, code: str, redirect_uri: str, code_verifier: str | None = None) -> dict:
        """Turns the ?code= DarkCoin sent back into {"access_token", "expires_in", "scope"} (valid for an hour)."""
        form = {"grant_type": "authorization_code", "code": code, "redirect_uri": redirect_uri, "client_id": self.client_id or ""}
        if code_verifier:
            form["code_verifier"] = code_verifier
        else:
            self._need_secret()
            form["client_secret"] = self.secret_key
        old, self.secret_key = self.secret_key, None  # the token endpoint takes the secret in the form, not as a Bearer key
        try:
            return self._request("POST", "/oauth/token", form=form)
        finally:
            self.secret_key = old

    def me(self, access_token: str) -> dict:
        """Who signed in: {"id": "usr_...", "name", and "email" / "balance" if you asked for those scopes}."""
        return self._request("GET", "/api/v1/me", token=access_token)
