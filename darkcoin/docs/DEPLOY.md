# Running the DarkCoin server

For a complete walkthrough that puts DarkCoin, the forum and the shops on one Ubuntu server (users, systemd, HTTPS,
backups, updates), follow [DEPLOY_EVERYTHING.md](DEPLOY_EVERYTHING.md). This page is the reference for the settings.

## Settings (environment variables)

| Variable | Default | |
| --- | --- | --- |
| `DC_BASE_URL` | `http://localhost:8000` | The public address, e.g. `https://darkcoin.example`. With `https://`, cookies are marked Secure |
| `DC_DB` | `darkcoin.db` | SQLite file. **Back it up**: it is the ledger |
| `STRIPE_SECRET_KEY` | (empty) | `sk_test_…` for testing, `sk_live_…` for real money. Empty = no card top-ups |
| `STRIPE_WEBHOOK_SECRET` | (empty) | `whsec_…` of the Stripe webhook endpoint below |
| `DC_NAME`, `DC_SYMBOL` | `DarkCoin`, `DC` | The currency's name and symbol |
| `DC_TOPUP_MIN` / `DC_TOPUP_MAX` | `100` / `100000` | Top-up limits in cents (1 € / 1,000 €) |
| `DC_PAYMENT_MAX` | `1000000` | Largest payment, cents |
| `DC_DEV` | off | **Development only:** "test coins" button without Stripe, webhooks to local addresses. Never on a public server |

## Locally

```bash
cd darkcoin/server && pip install -r requirements.txt
DC_DEV=1 uvicorn --factory darkcoin_server.app:create_app --port 8000
```

## Stripe (card top-ups)

1. In the Stripe Dashboard (start in **test mode**), copy the secret key into `STRIPE_SECRET_KEY`.
2. **Developers → Webhooks → Add endpoint:** `https://darkcoin.example/stripe/webhook`, events
   `checkout.session.completed` and `checkout.session.async_payment_succeeded`. Copy its signing secret into
   `STRIPE_WEBHOOK_SECRET`.
3. Locally, `stripe listen --forward-to localhost:8000/stripe/webhook` prints a `whsec_…` to use.
4. Test card `4242 4242 4242 4242`, any future date, any CVC.

A top-up opens Stripe Checkout for exactly the amount in EUR. DarkCoin credits it once, when Stripe's webhook arrives or
when the customer returns, whichever is first. The amount and currency are checked against what was asked.
**Stripe's fee is paid by you**, the operator, because 1 DC must stay 1 €. Price that in, or add a top-up fee in
`app.py` (`topup`) and show it before payment.

## On a server

```bash
sudo useradd -r -m -d /opt/darkcoin darkcoin
sudo -u darkcoin git clone <repo> /opt/darkcoin/src
cd /opt/darkcoin && sudo -u darkcoin python3 -m venv venv && sudo -u darkcoin venv/bin/pip install -r src/darkcoin/server/requirements.txt
```

`/etc/systemd/system/darkcoin.service`:

```ini
[Unit]
Description=DarkCoin
After=network.target

[Service]
User=darkcoin
WorkingDirectory=/opt/darkcoin/src/darkcoin/server
EnvironmentFile=/opt/darkcoin/darkcoin.env
ExecStart=/opt/darkcoin/venv/bin/uvicorn --factory darkcoin_server.app:create_app --host 127.0.0.1 --port 8000 --proxy-headers
Restart=always

[Install]
WantedBy=multi-user.target
```

`/opt/darkcoin/darkcoin.env` (mode 600, never in git) holds `DC_BASE_URL`, `DC_DB=/opt/darkcoin/darkcoin.db`,
`STRIPE_SECRET_KEY` and `STRIPE_WEBHOOK_SECRET`. Put it behind nginx or Caddy with HTTPS. Run **one** process: the
webhook sender runs inside it, and SQLite has one writer. For a backup: `sqlite3 darkcoin.db ".backup backup.db"`.

## Before real money: checklist

- [ ] The legal side is settled ([LEGAL.md](LEGAL.md)), and terms of service and a privacy policy are on the site.
- [ ] HTTPS only; `DC_DEV` unset; `sk_live_` keys only in the env file.
- [ ] Database backups, tested by restoring one.
- [ ] Book check daily: `python3 -c "from darkcoin_server import db, ledger; ledger.check_books(db.connect('/opt/darkcoin/darkcoin.db'))"`.
  It raises if the balances do not add up to zero or do not match their entries.
- [ ] Stripe balance ≥ total coins in wallets (the issuance account shows the total coins sold, as a negative number).
- [ ] Decide what is still missing: email verification and password reset, two-factor sign-in, cashing out to a bank
  account (Stripe Connect payouts), refunds of top-ups, disputes and chargebacks (a card chargeback leaves coins already
  spent), fraud limits, and identity checks (KYC/AML) as your licence requires.
