# DarkCoin: a wallet currency worth exactly 1 €

People open an account, top up with a card through **Stripe** (1 DC = 1 €, always), and pay at partner sites from their
wallet. Partner sites take DarkCoin with **payment links** or **"Log in with DarkCoin"**, using the **Python** or
**JavaScript** kit.

> **Before taking real money, read [docs/LEGAL.md](docs/LEGAL.md).** A coin fixed at 1 € that is spent at other
> businesses is e-money in the EU, and normally needs a licence or a licensed partner. Everything here runs in Stripe
> **test mode** until you decide.

| Folder | What it is |
| --- | --- |
| `server/` | The DarkCoin site and API (FastAPI + SQLite): accounts, wallet, Stripe top-ups, sending, payments, refunds, webhooks, OAuth |
| `sdk/python/` | Python kit for partner sites (standard library only) |
| `sdk/js/` | JavaScript kit: `index.mjs` for Node servers, `browser.js` for the Pay button and sign-in in web pages |
| `examples/python-shop/` | A sample shop in Python (FastAPI) |
| `examples/node-shop/` | A sample shop in Node (no dependencies) using the browser Pay button |
| `docs/` | [INTEGRATION.md](docs/INTEGRATION.md) (add DarkCoin to a site: start here), [API.md](docs/API.md), [DEPLOY.md](docs/DEPLOY.md), [LEGAL.md](docs/LEGAL.md) |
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
(see `examples/*/` headers). For real card top-ups, see [docs/DEPLOY.md](docs/DEPLOY.md).

## Tests

```bash
cd darkcoin/server && python3 -m pytest -q tests        # 28 server tests: ledger, transfers, statements, payments, refunds, OAuth, webhooks, Stripe
cd darkcoin/sdk/python && python3 -m pytest -q tests    # Python kit
cd darkcoin/sdk/js && npm test                          # JavaScript kit
cd darkcoin && python3 -m pytest -q tests               # end to end: real server, both shops, real browser (needs Playwright)
```

The name and symbol are settings (`DC_NAME`, `DC_SYMBOL`). "Darkcoin" was the original name of the cryptocurrency now
called Dash, so check the name before you launch it publicly.
