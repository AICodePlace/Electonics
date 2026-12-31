# DarkCoin HTTP API (v1)

Base URL: your DarkCoin address, e.g. `https://darkcoin.example`. JSON in and out. Amounts are **integers, cents of
DC** (1250 = 12.50 DC = 12.50 €); `currency` is always `"DC"`.

**Authentication:** partner-site calls send the site's secret key: `Authorization: Bearer dc_sk_…`. `/api/v1/me` takes
an OAuth access token instead (`Bearer dc_at_…`).

**Errors:** a non-2xx status with `{"error": {"code": "invalid_amount", "message": "…"}}`. OAuth's `/oauth/token`
answers in OAuth's format: `{"error": "invalid_grant"}`.

| Code | HTTP | Meaning |
| --- | --- | --- |
| `unauthorized` | 401 | Missing, unknown or replaced secret key |
| `invalid_json` | 400 | The body is not a JSON object |
| `invalid_amount` | 400 | Not whole cents in range |
| `invalid_description` | 400 | Empty or over 200 characters |
| `invalid_return_url` | 400 | `return_url` / `cancel_url` not on one of the site's registered addresses |
| `invalid_metadata` | 400 | Not an object, or over 2000 characters |
| `invalid_customer` | 400 | Not an existing `usr_…` id |
| `not_found` | 404 | No such payment for this site |
| `not_pending` / `not_paid` | 409 | Wrong state for this action |
| `insufficient_funds` | 402 | Your balance cannot cover the refund |
| `invalid_token` | 401 | Bad or expired OAuth access token |

## The payment object

```json
{
  "id": "pay_Q2x…", "object": "payment", "status": "succeeded",
  "amount": 1250, "currency": "DC", "amount_display": "12.50 DC",
  "description": "Blue T-shirt", "order_ref": "ord_1001", "metadata": {"sku": "tee"},
  "customer": null, "payer": "usr_7", "amount_refunded": 0,
  "pay_url": "https://darkcoin.example/pay/pay_Q2x…",
  "return_url": "https://shop.example.com/done?order=ord_1001", "cancel_url": "https://shop.example.com/cart",
  "created": 1767225600, "expires_at": 1767227400, "paid_at": 1767225700
}
```

`status` is one of `pending` (waiting for the customer), `succeeded`, `refunded` (fully), `canceled` or `expired`
(30 minutes passed unpaid). A partly refunded payment stays `succeeded`, with `amount_refunded` > 0.

## Payments

### `POST /api/v1/payments`
Body: `amount` (required), `description` (required, shown to the customer), `return_url` (required), `cancel_url`
(default: `return_url`), `order_ref` (your id, up to 100 characters), `metadata` (object), `customer` (`usr_…`: only
this account may pay). Optional header: `Idempotency-Key`, so the same key on the same site returns the existing payment
(200) instead of making a new one (201).

DarkCoin adds `darkcoin_payment=<id>` to `return_url` / `cancel_url` when it sends the customer back.

### `GET /api/v1/payments/{id}`
The payment as it is now.

### `GET /api/v1/payments?limit=20&status=succeeded`
`{"object": "list", "data": [payment, …]}`, newest first, `limit` 1–100.

### `POST /api/v1/payments/{id}/cancel`
Cancels a `pending` payment.

### `POST /api/v1/payments/{id}/refunds`
Body (optional): `amount` (default: all not yet refunded), `reason`. Returns
`{"id": "re_…", "object": "refund", "payment": "pay_…", "amount": 500, "created": …}`. The money moves from the site
owner's wallet to the payer's.

### `GET /api/v1/balance`
`{"object": "balance", "amount": 125000, "currency": "DC", "amount_display": "1,250.00 DC"}`: the wallet of the
account that registered the site.

## Webhooks

`POST` to the site's webhook URL with `Content-Type: application/json` and the header
`DarkCoin-Signature: t=<unix time>,v1=<hex HMAC-SHA256 of "<t>.<raw body>" with the webhook secret>`.
Reject if the HMAC differs or `t` is more than 5 minutes off. Body:

```json
{"id": "evt_…", "type": "payment.succeeded", "created": 1767225700, "data": { …payment… }}
```

Types: `payment.succeeded`, `payment.canceled`, `payment.refunded` (`data` is the payment plus `data.refund`).
Answer 2xx within 10 seconds. Anything else is retried after 30 s, 2 min, 10 min, 30 min, 1 h, 6 h, 24 h. On a public
server, webhook URLs must resolve to public addresses.

## OAuth 2.0: "Log in with DarkCoin"

### `GET /oauth/authorize`
Query: `response_type=code`, `client_id`, `redirect_uri` (exactly a registered one), `scope` (`profile`, `email`,
`balance`, space separated), `state` (recommended), and for PKCE `code_challenge` + `code_challenge_method=S256`.
The customer signs in if needed and taps Allow or Cancel, then goes to `redirect_uri?code=…&state=…` or
`?error=access_denied&state=…`. An unknown `client_id` or unregistered `redirect_uri` shows an error page and never
redirects.

### `POST /oauth/token`
Form-encoded: `grant_type=authorization_code`, `code`, `redirect_uri` (same as before), `client_id`, and either
`client_secret` (servers; HTTP Basic also works) or `code_verifier` (PKCE). Codes last 10 minutes and work once.
Returns `{"access_token": "dc_at_…", "token_type": "Bearer", "expires_in": 3600, "scope": "profile email"}`.
Allows any origin (CORS).

### `GET /api/v1/me`
`Authorization: Bearer dc_at_…`. Returns `{"id": "usr_12", "object": "user", "name": "Ann", "account_number": "DC47 1234 5678", "email": "…", "balance": {"amount": 4250, "currency": "DC", "amount_display": "42.50 DC"}}`,
with fields according to the scopes granted (`name` and `account_number` need `profile`). Allows any origin (CORS).

## Phone app API (`/api/app`)

Used by the DarkCoin Android app; partner sites use `/api/v1` instead. JSON in and out. Errors are
`{"error": {"code": "…", "message": "…", "field": "…"}}`; a 401 with code `signed_out` means the device token is gone.
Every route except config, login and signup takes `Authorization: Bearer dc_mt_…`. A device token lasts 30 days and is
renewed each time it is used; only its SHA-256 is stored.

| Route | What it does |
| --- | --- |
| `GET /api/app/config` | `{name, symbol, test_mode, topup_min, topup_max}`: lets the app check it is talking to a DarkCoin server |
| `POST /api/app/login` `{email, password}` | `{token, profile}`; shares the website's limit on failed sign-ins |
| `POST /api/app/signup` `{name, email, password}` | Opens an account: `{token, profile}` |
| `POST /api/app/logout` | Deletes this device's token |
| `GET /api/app/home` | Profile, balance, this month in/out/count, recent lines, recent payees |
| `GET /api/app/statement?period=&direction=&q=&start=&end=&kind=` | Same filters as the website's statement; `statement.csv` returns the CSV |
| `GET /api/app/transactions/{txn_id}` | One statement line (receipt) |
| `POST /api/app/transfer/check` `{number, name}` | The live payee check (counts towards the 30 lookups per 10 minutes) |
| `POST /api/app/transfers` `{number, name, amount, reference}` | Creates a review (nothing is sent); errors name the `field` |
| `GET /api/app/transfers/{id}` | The review: holder, name check, new payee, balance after, status |
| `POST /api/app/transfers/{id}/confirm` `{accept_mismatch}` | Sends once; a name that does not match needs `accept_mismatch: true` |
| `POST /api/app/transfers/{id}/cancel` | Cancels a review |
| `POST /api/app/topup` `{amount}` | `{checkout_url}` for Stripe (back to the app through `darkcoin://wallet`), or `{credited: true}` in test mode |
| `GET /api/app/payment?link=…` | Reads a partner's payment link: merchant, amount, `short` (how much is missing), `for_someone_else`, `return_url` |
| `POST /api/app/payments/{id}/pay` | Pays it (402 `insufficient_funds`) |
| `POST /api/app/payments/{id}/cancel` | The customer cancels it |
| `POST /api/app/password` `{current, new}` | Changes the password; signs out every other browser and phone and partner sign-ins; this phone stays in. `{signed_out}`. Errors name the `field` (`current`, `new`); wrong current passwords count like failed sign-ins |
| `GET /api/app/devices` | `{devices: [{id, kind: "web"\|"app", name, created_at, last_used_at, current}], password_changed_at}` |
| `POST /api/app/devices/{id}/signout` | Signs one of the account's own devices out (404 for anything else) |
| `POST /api/app/devices/signout-others` | Signs out everything except this phone. `{signed_out}` |
