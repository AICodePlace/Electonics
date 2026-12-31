# DarkCoin: notes for AI agents

**To integrate DarkCoin into another site**, follow [docs/INTEGRATION.md](docs/INTEGRATION.md). The API reference is
[docs/API.md](docs/API.md). Copy the patterns in `examples/`.

**To work on DarkCoin itself:**

## Layout
- `server/darkcoin_server/app.py`: every route: web pages (accounts, wallet, top-up, send, developers, pay page,
  OAuth consent), the partner API (`/api/v1/...`), Stripe (`/topup`, `/topup/done`, `/stripe/webhook`), OAuth
  (`/oauth/authorize`, `/oauth/token`, `/api/v1/me`).
- `ledger.py`: balances and `transfer()`; `db.py`: schema and `tx()`; `security.py`: passwords, tokens, signatures;
  `webhooks.py`: queue and delivery of partner webhooks; `templates/`, `static/style.css`.
- `sdk/python/darkcoin/__init__.py`, `sdk/js/index.mjs` (Node) and `sdk/js/browser.js` (pages): keep the two SDKs'
  calls the same.

## Rules (never break these)
1. **Money is integer cents.** Never floats. Parse user input with `ledger.parse_amount`.
2. **Every balance change goes through `ledger.transfer()` inside `with tx(conn):`**, together with the rows that
   explain it (payment status, refund row, webhook event). Never `UPDATE accounts SET balance` anywhere else.
3. **The books must balance:** `ledger.check_books()` must pass after any change. Coins are created only by a
   credited top-up (from the issuance account); 1 DC is always 1 €. Never add a way to create or remove coins
   without a matching euro movement.
4. **A partner site can never move a customer's money by itself.** Customers confirm every payment on the pay page.
   Don't add an API that charges a user without that, even with OAuth.
5. Secrets (Stripe keys, `dc_sk_`, webhook secrets) only in environment variables or the database (keys stored as
   SHA-256). Never in code, docs, logs or commits.
6. Keep the protections: CSRF on every form, `X-Frame-Options: DENY` (clickjacking on Pay), return URLs limited to the
   site's registered origins, exact OAuth `redirect_uri` match, single-use codes, PKCE, webhook signatures, no
   webhooks to private addresses outside `DC_DEV`, Stripe amount/currency check, Idempotency-Key.
7. Transfers between people stay two-step (review, then confirm once) with the payee name check. Never show a
   payee's full name for a name that does not match, and keep the per-user lookup limit.
8. Don't run the server with `DC_DEV=1` anywhere public.

## After a change
```bash
cd darkcoin/server && python3 -m pytest -q tests
cd ../sdk/python && python3 -m pytest -q tests
cd ../js && npm test
cd ../.. && python3 -m pytest -q tests          # end to end (needs Playwright; the global install is used)
```
Add a test for each new route or rule. Update `docs/API.md` and `docs/INTEGRATION.md` when the API changes, and both
SDKs together.
