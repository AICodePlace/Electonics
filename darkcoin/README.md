# DarkCoin: a wallet currency worth exactly 1 €

People open an account, top up with a card through **Stripe** (1 DC = 1 €, always), and pay at partner sites from their
wallet, on the website or in the **Android app**. Partner sites take DarkCoin with **payment links** or **"Log in with
DarkCoin"**, using the **Python** or **JavaScript** kit. Website and app both have a **light and a dark theme**.

> **Before taking real money, read [docs/LEGAL.md](docs/LEGAL.md).** A coin fixed at 1 € that is spent at other
> businesses is e-money in the EU, and normally needs a licence or a licensed partner. Everything here runs in Stripe
> **test mode** until you decide.

| Folder | What it is |
| --- | --- |
| `server/` | The DarkCoin site and API (FastAPI + SQLite): accounts, wallet, Stripe top-ups, sending, payments, refunds, webhooks, OAuth |
| `android/` | The Android wallet app (Kotlin, Jetpack Compose) |
| `sdk/python/` | Python kit for partner sites (standard library only) |
| `sdk/js/` | JavaScript kit: `index.mjs` for Node servers, `browser.js` for the Pay button and sign-in in web pages |
| `examples/python-shop/` | A sample shop in Python (FastAPI) |
| `examples/node-shop/` | A sample shop in Node (no dependencies) using the browser Pay button |
| `examples/forum/` | DarkForum: a members' forum with admins, members and paying VIPs, photos, GIFs and videos, profile albums and private messages ([README](examples/forum/README.md)) |
| `docs/` | [USER_GUIDE.md](docs/USER_GUIDE.md) (for people using the wallet), [INTEGRATION.md](docs/INTEGRATION.md) (add DarkCoin to a site: start here), [API.md](docs/API.md), [DEPLOY.md](docs/DEPLOY.md), [ANDROID.md](docs/ANDROID.md), [LEGAL.md](docs/LEGAL.md); [index](docs/README.md) |
| `tests/` | End-to-end test: server + both shops + a real browser |
| `AGENTS.md` | Notes for AI agents working on DarkCoin itself |

## The wallet

- **Overview:** balance, account number (copy button), this month's money in and out, people you paid recently.
- **Send money:** to an account number (`DC47 1234 5678`, with IBAN-style check digits, so a mistyped digit is caught).
  You also type the holder's name, and it is checked as you type, like a bank's "confirmation of payee". The result is
  *match*, *close match* (the real name is shown) or *no match* (only the initials are shown, so guessing numbers
  reveals nothing). A **"Are you sure?"** page follows with the payee, member since, a new-payee warning and the balance
  after. A non-matching name needs an extra tick. A review lasts 10 minutes and sends only once.
- **Statement:** period presets or dates, filter by type and direction, search; opening and closing balance, money in
  and out, running balance per line; CSV download and print/PDF; a receipt page for every transaction.
- **Security:** change the password (signs out every other browser and phone), see every signed-in browser and
  phone, sign one out (a lost phone), or sign out everywhere else.
- **Light / Dark / Auto:** the switch is in the sidebar (on phones, the button in the top bar). Auto follows the
  device. The choice is kept in the browser.

## The Android app

Download `DarkCoin.apk` from the **darkcoin-latest** release of this repository (built by
`.github/workflows/darkcoin-apk.yml` on every push to `main` that changes `darkcoin/android/`), open it on the phone,
enter the server's address (for example `https://pay.example.com`) and sign in or open an account.

- **Home:** balance card with the account number (copy, share), Send / Top up / Pay link, this month, "send again",
  recent activity.
- **Send:** account number formatted as you type, its check digits verified on the phone, then the same live name check
  as the website; amount with "balance after"; then the **"Are you sure?"** screen (red button and an extra tick when
  the name does not match). Sending asks for your **fingerprint or screen lock**.
- **Statement:** periods, money in/out, search, opening/closing balance, day headers with the balance after each line,
  CSV export through the share sheet; a receipt for every line, with Share and "Send again".
- **Top up:** opens Stripe's card page in the browser; "Back to the app" returns you (`darkcoin://` link).
- **Pay a shop's link:** share a payment link to the app (or paste it), then pay with your fingerprint. Shops need
  nothing new: it is the same payment link.
- **Settings:** Light / Dark / Phone setting; change password; signed-in devices (sign out a device, or all others); fingerprint lock (asked on opening and after a minute away); hide in
  recent apps and block screenshots (on by default); sign out.
- Security: the sign-in is a device token (`dc_mt_…`, 30 days, renewed while used), stored encrypted with an Android
  Keystore key; plain `http://` is refused except to `localhost` / `10.0.2.2` (the emulator's address for your
  computer); no app backups.

The app uses the server's `/api/app/...` routes ([docs/API.md](docs/API.md#phone-app-api-apiapp)), which run the
same money code as the website.

## How paying works

```
Customer        Partner site (shop)                 DarkCoin
   │  "Buy"  ──────▶ │ create_payment(1250, ...) ───────▶ │  payment pay_… (pending)
   │ ◀────────────── │ redirect to pay_url                 │
   │ ───────────────────────────────────────────────────▶ │  sign in, "Pay 12.50 DC"
   │ ◀─────────────────────────────── redirect to return_url?darkcoin_payment=pay_…
   │ ──────────────▶ │ get_payment(pay_…) ───────────────▶ │  status: succeeded
   │                 │ ◀──── webhook payment.succeeded ──  │  (signed, retried)
```

The customer always confirms on DarkCoin, so a site can never take money by itself. With **"Log in with DarkCoin"**
the site also learns who the customer is (name, id, optionally email and balance), and can make a payment only that
person can confirm.

## Try it on your computer

```bash
cd darkcoin/server
pip install -r requirements.txt
DC_DEV=1 uvicorn --factory darkcoin_server.app:create_app --port 8000
```

Open http://localhost:8000 and make an account. Without Stripe keys, `DC_DEV=1` gives a **"test coins"** button instead
of card payment. Under *Developers*, register a site to get its keys, then run a sample shop
(see `examples/*/` headers). For real card top-ups, see [docs/DEPLOY.md](docs/DEPLOY.md). To put everything on a server, follow
[docs/DEPLOY_EVERYTHING.md](docs/DEPLOY_EVERYTHING.md).

## Tests

```bash
cd darkcoin/server && python3 -m pytest -q tests        # 38 server tests: ledger, transfers, statements, payments, refunds, OAuth, webhooks, Stripe, app API, account security
cd darkcoin/sdk/python && python3 -m pytest -q tests    # Python kit
cd darkcoin/sdk/js && npm test                          # JavaScript kit
cd darkcoin/examples/forum && python3 -m pytest -q tests # DarkForum
cd darkcoin && python3 -m pytest -q tests               # end to end: real server, both shops, the forum, real browser (needs Playwright)
cd darkcoin/android && ./gradlew :app:testReleaseUnitTest --tests '*MoneyTest' :app:assembleRelease   # app tests + APK
```

The name and symbol are settings (`DC_NAME`, `DC_SYMBOL`). "Darkcoin" was the original name of the cryptocurrency now
called Dash, so check the name before you launch it publicly.
