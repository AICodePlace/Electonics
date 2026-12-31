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
- Phone app API: the `/api/app/...` routes at the end of `app.py` (Bearer `dc_mt_` device tokens in `app_tokens`).
  They call the same helpers as the web pages (`make_review`, `confirm_transfer`, `pay_payment`, `start_topup`, ...):
  never give the app its own copy of a money rule.
- `android/`: the Kotlin/Compose app. `Api.kt` (HTTP), `Store.kt` (settings; token encrypted with the Keystore),
  `Money.kt` (amounts, account-number check digits), `Theme.kt` (light and dark colours, same as `style.css`),
  `AppState.kt` (tabs and screen stack), one file per group of screens, `MainActivity.kt` (app lock, shared links).
- Web theme: CSS variables at the top of `style.css`, overridden in `:root[data-theme="dark"]`; the choice is in
  `localStorage["dc-theme"]` (light, dark, system), applied by the inline script in `base.html` and `app.js`.
  Use the variables for any new colour, so both themes keep working.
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
9. Changing the password always signs out every other session, app token and OAuth token (`change_password`), and
   wrong current passwords count towards the sign-in limit. A device can only be signed out by its own account.

## After a change
```bash
cd darkcoin/server && python3 -m pytest -q tests
cd ../sdk/python && python3 -m pytest -q tests
cd ../js && npm test
cd ../../examples/forum && python3 -m pytest -q tests   # DarkForum
cd ../.. && python3 -m pytest -q tests          # end to end (needs Playwright; the global install is used)
cd android && ./gradlew --no-daemon :app:testReleaseUnitTest --tests '*MoneyTest' :app:assembleRelease
```
The app needs an Android SDK (`local.properties`, not committed). Screens of the app, light and dark, render to PNG
without a phone: `./gradlew :app:testDebugUnitTest --tests '*ScreenshotTest' -Pscreenshots=/some/dir` (Robolectric;
if Maven Central rate-limits its runtime jar, download it yourself and add `-ProbolectricJars=<folder>`).
The app's network code (`Api.kt`) can be tested against a running test-mode server:
`DC_DEV=1 DC_DB=/tmp/x.db DC_SECRET=x python3 -m uvicorn darkcoin_server.app:create_app --factory --port 8766` (in
`server/`), then `./gradlew :app:testDebugUnitTest --tests '*ApiLiveTest' -PliveServer=http://127.0.0.1:8766`.
In the app, a transfer or payment must keep the server's review step and ask for the screen lock before confirming.
Add a test for each new route or rule. Update `docs/API.md` and `docs/INTEGRATION.md` when the API changes, and both
SDKs together. When `/api/app` changes, update `android/.../Api.kt` and the API.md section with it.
