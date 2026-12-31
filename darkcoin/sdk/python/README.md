# darkcoin (Python)

Take DarkCoin payments and offer "Log in with DarkCoin". Standard library only, Python 3.9+.

```python
from darkcoin import DarkCoin, construct_event
dc = DarkCoin(secret_key=os.environ["DARKCOIN_SECRET_KEY"], client_id=os.environ["DARKCOIN_CLIENT_ID"],
              base_url=os.environ["DARKCOIN_URL"])
p = dc.create_payment(amount=1250, description="Blue T-shirt", order_ref="ord_1", idempotency_key="ord_1",
                      return_url="https://shop.example.com/done")
# redirect to p["pay_url"]; then dc.get_payment(id)["status"] == "succeeded"
```

Calls: `create_payment`, `get_payment`, `list_payments`, `cancel_payment`, `refund`, `balance`, `authorize_url`,
`exchange_code`, `me`. Helpers: `construct_event` (webhooks), `pkce_pair`, `new_state`, `to_cents`, `fmt`. Errors raise
`DarkCoinError` (`.status`, `.code`). Guide: [../../docs/INTEGRATION.md](../../docs/INTEGRATION.md).
