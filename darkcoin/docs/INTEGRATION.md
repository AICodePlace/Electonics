# Add DarkCoin payments to a site

For developers and AI agents integrating a site. Follow the steps in order. Every amount is **whole cents of DC**:
`1250` = 12.50 DC = 12.50 €. Never use floats for money.

## 0. What you need from the site owner

- The DarkCoin address, e.g. `https://darkcoin.example` (`DARKCOIN_URL`). Locally: `http://localhost:8000`.
- A DarkCoin account. Under **Developers → Register a site** they enter:
  - **Site name**: customers see it on the pay page.
  - **Return / callback addresses**: the site's callback URL, e.g. `https://shop.example.com/darkcoin/callback`.
    Payment `return_url`s must be on the same site (scheme + host + port) as one of these. "Log in with DarkCoin" must
    use one of them **exactly**.
  - **Webhook URL** (recommended): e.g. `https://shop.example.com/darkcoin/webhook`.
- From the page shown after registering, as **environment variables on the site's server** (never in code, a repository,
  a web page or an app):
  - `DARKCOIN_SECRET_KEY` = `dc_sk_…` (shown **once**; "New secret key" replaces it)
  - `DARKCOIN_CLIENT_ID` = `dc_app_…` (public)
  - `DARKCOIN_WEBHOOK_SECRET` = `whsec_…`

Payments go into the wallet of the account that registered the site.

## 1. Install the kit

- **Python:** copy `darkcoin/sdk/python/darkcoin/` into the project, or `pip install ./darkcoin/sdk/python`.
  Standard library only.
- **Node 18+:** copy `darkcoin/sdk/js/` (or `npm install ./darkcoin/sdk/js`), then `import { DarkCoin } from "darkcoin"`.
  No dependencies.
- **Any other language:** call the HTTP API directly ([API.md](API.md)). It is small: JSON in and out, with
  `Authorization: Bearer <secret key>`.

## 2. Take a payment (payment link)

On your **server**, when the customer clicks "Pay with DarkCoin":

```python
from darkcoin import DarkCoin
dc = DarkCoin(secret_key=os.environ["DARKCOIN_SECRET_KEY"], base_url=os.environ["DARKCOIN_URL"])

payment = dc.create_payment(
    amount=order.total_cents,                       # whole cents
    description="Order 1001: Blue T-shirt",         # shown to the customer
    order_ref=order.id,                             # your id; comes back in the payment and webhooks
    idempotency_key=order.id,                       # a retried call returns the same payment, not a second one
    return_url=f"https://shop.example.com/darkcoin/return?order={order.id}",
    cancel_url=f"https://shop.example.com/cart",
)
save(order.id, payment["id"])
redirect(payment["pay_url"])                        # 303 redirect
```

```js
import { DarkCoin } from "darkcoin";
const dc = new DarkCoin({ secretKey: process.env.DARKCOIN_SECRET_KEY, baseUrl: process.env.DARKCOIN_URL });
const payment = await dc.createPayment({ amount: order.totalCents, description: `Order ${order.id}`, orderRef: order.id,
  idempotencyKey: order.id, returnUrl: `https://shop.example.com/darkcoin/return?order=${order.id}`, cancelUrl: "https://shop.example.com/cart" });
res.redirect(303, payment.pay_url);
```

The customer signs in on DarkCoin (or opens an account and tops up), sees your site's name, the amount and description,
and taps **Pay**. DarkCoin then sends them to `return_url` with `darkcoin_payment=pay_…` added. If they cancel, it sends
them to `cancel_url`. A payment not paid within **30 minutes** expires.

**A payment button in the page:** `sdk/js/browser.js` turns a button into one that POSTs to your server and then goes to
`pay_url`. Your server answers `{"pay_url": "…"}`. See `examples/node-shop/server.mjs` (`/checkout`).

## 3. Confirm it, and never trust the return link alone

Anyone can type `?darkcoin_payment=…` into an address bar. On the return page, **ask DarkCoin**:

```python
p = dc.get_payment(request.args["darkcoin_payment"])
if p["status"] == "succeeded" and p["order_ref"] == order.id and p["amount"] == order.total_cents:
    mark_paid(order)        # idempotent: the webhook may have done it already
```

## 4. Webhooks: hear about payments even if the customer closes the tab

DarkCoin POSTs JSON events to your webhook URL, signed with your webhook secret. Check the signature on the **raw**
body, answer `2xx` quickly, and make handling **idempotent**: the same event can arrive twice. Failed deliveries are
retried after 30 s, 2 min, 10 min, 30 min, 1 h, 6 h and 24 h.

```python
from darkcoin import construct_event, SignatureError
try:
    event = construct_event(raw_body_bytes, request.headers["DarkCoin-Signature"], os.environ["DARKCOIN_WEBHOOK_SECRET"])
except SignatureError:
    return 400
if event["type"] == "payment.succeeded":
    p = event["data"]       # the payment, same shape as get_payment()
    mark_paid_if_matches(p["order_ref"], p["amount"])
return 200
```

```js
import { constructEvent } from "darkcoin";
const event = constructEvent(rawBodyBuffer, req.headers["darkcoin-signature"], process.env.DARKCOIN_WEBHOOK_SECRET);
```

Events: `payment.succeeded`, `payment.canceled`, `payment.refunded` (with `data.refund`). Express users: use
`express.raw({ type: "application/json" })` on the webhook route, because the parsed JSON body cannot be checked. The
site's Developers page lists recent events, whether they were delivered, and has a "Retry undelivered now" button.

## 5. Refunds

```python
dc.refund(payment_id)                   # everything not yet refunded
dc.refund(payment_id, amount=500, reason="damaged")
```

The money comes from your site's DarkCoin balance. If the balance is too low, the error code is `insufficient_funds`
(HTTP 402).

## 6. "Log in with DarkCoin" (optional)

This is OAuth 2.0, authorization code flow. The customer is shown your site's name and what you will see, then taps
**Allow**. Scopes, space separated: `profile` (id and name), `email`, `balance`. No scope lets a site take money: every
payment is still confirmed on DarkCoin.

**Site with a server** (uses the secret key):

```python
state = new_state(); session["dc_state"] = state
redirect(dc.authorize_url("https://shop.example.com/darkcoin/callback", state=state, scope="profile email"))

# on /darkcoin/callback:
if request.args.get("state") != session.pop("dc_state", None): abort(400)       # stops login CSRF
tok = dc.exchange_code(request.args["code"], "https://shop.example.com/darkcoin/callback")
user = dc.me(tok["access_token"])   # {"id": "usr_12", "name": "Ann", "email": "…"}
```

Construct the client with `DarkCoin(secret_key=..., client_id=os.environ["DARKCOIN_CLIENT_ID"], base_url=...)`.
Access tokens last 1 hour; there are no refresh tokens, so sign in again when you need fresh data.

**One-tap payments for a signed-in customer:** pass `customer=user["id"]` to `create_payment`. Only that DarkCoin account
can pay it; anyone else is told to switch accounts.

**Pages or apps with no server** (cannot keep a secret): use PKCE. In a browser, `DarkCoin.login({...})` and
`DarkCoin.handleLogin({...})` from `browser.js` do it all. Elsewhere, use `pkce_pair()` / `pkcePair()` and pass
`code_challenge` to `authorize_url` and `code_verifier` to `exchange_code`. `/oauth/token` and `/api/v1/me` allow
calls from any origin (CORS) for this.

## 7. Checklist before going live

- [ ] Secret key and webhook secret come from environment variables; none are in the repository or the browser.
- [ ] The return page calls `get_payment` and checks status, `order_ref` and amount.
- [ ] The webhook checks the signature on the raw body and is idempotent.
- [ ] `idempotency_key` = your order id, so retries never create two payments.
- [ ] All addresses are `https://` (http is allowed only for `localhost`).
- [ ] "Log in with DarkCoin" checks `state`.

Working samples: `examples/python-shop/shop.py` and `examples/node-shop/server.mjs`. Both are covered by
`tests/test_end_to_end.py`.
