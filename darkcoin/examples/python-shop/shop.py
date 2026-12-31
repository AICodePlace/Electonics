"""A sample shop that takes DarkCoin, using the Python SDK. Run it next to the DarkCoin server:

    DARKCOIN_URL=http://127.0.0.1:8000 DARKCOIN_SECRET_KEY=dc_sk_... DARKCOIN_CLIENT_ID=dc_app_... \
    DARKCOIN_WEBHOOK_SECRET=whsec_... SHOP_URL=http://localhost:8001 uvicorn shop:app --port 8001

Register the shop on DarkCoin (Developers) with the return address http://localhost:8001/callback
and the webhook URL http://localhost:8001/webhook.
"""
import html
import os
import secrets
import sys
import threading
from pathlib import Path

from fastapi import FastAPI, Form, Request
from fastapi.responses import HTMLResponse, JSONResponse, RedirectResponse

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "sdk" / "python"))
from darkcoin import DarkCoin, DarkCoinError, SignatureError, construct_event, fmt, new_state  # noqa: E402

SHOP_URL = os.environ.get("SHOP_URL", "http://localhost:8001").rstrip("/")
WEBHOOK_SECRET = os.environ.get("DARKCOIN_WEBHOOK_SECRET", "")
dc = DarkCoin(secret_key=os.environ.get("DARKCOIN_SECRET_KEY"), client_id=os.environ.get("DARKCOIN_CLIENT_ID"),
              base_url=os.environ.get("DARKCOIN_URL", "http://127.0.0.1:8000"))

PRODUCTS = {"tee": ("Dark T-shirt", 1250), "mug": ("Coffee mug", 800), "sticker": ("Sticker pack", 150)}
orders: dict[str, dict] = {}       # a real shop keeps these in its database
sessions: dict[str, dict] = {}     # browser session id -> {"state", "user"}
lock = threading.Lock()
app = FastAPI()


def session(request: Request) -> tuple[str, dict]:
    sid = request.cookies.get("shop_sid")
    if not sid or sid not in sessions:
        sid = secrets.token_urlsafe(16)
        sessions[sid] = {}
    return sid, sessions[sid]


def respond(sid: str, body: str) -> HTMLResponse:
    r = HTMLResponse(f"""<!doctype html><meta charset=utf-8><title>Dark Shop</title>
<style>body{{font:16px system-ui;max-width:720px;margin:30px auto;padding:0 16px}} .p{{border:1px solid #ddd;border-radius:10px;padding:14px;margin:10px 0}}
button,a.b{{background:#6d28d9;color:#fff;border:0;border-radius:8px;padding:9px 14px;text-decoration:none;cursor:pointer}}</style>
<h1><a href="/" style="color:inherit;text-decoration:none">Dark Shop</a></h1>{body}""")
    r.set_cookie("shop_sid", sid, httponly=True, samesite="lax")
    return r


def mark_paid(order_id: str, payment: dict, how: str) -> None:
    """Marks an order paid only if DarkCoin says this payment succeeded, for this order and the full amount."""
    with lock:
        o = orders.get(order_id)
        if o and payment["status"] in ("succeeded", "refunded") and payment["amount"] == o["amount"] and payment["order_ref"] == order_id:
            if o["status"] == "unpaid":
                o.update(status="paid", payment=payment["id"], confirmed_by=how)


@app.get("/", response_class=HTMLResponse)
def home(request: Request):
    sid, s = session(request)
    user = s.get("user")
    who = (f"<p>Signed in with DarkCoin as <b>{html.escape(user['name'])}</b>. Payments are made out to your account.</p>" if user
           else '<p><a class="b" href="/login">Log in with DarkCoin</a> <small>(optional: you can also just buy)</small></p>')
    items = "".join(f"""<div class=p><b>{html.escape(name)}</b> · {fmt(price)} DC
        <form method=post action="/buy/{sku}" style="display:inline;float:right"><button>Buy with DarkCoin</button></form></div>"""
                    for sku, (name, price) in PRODUCTS.items())
    return respond(sid, who + items + '<p><a href="/orders">Orders</a></p>')


@app.get("/login")
def login(request: Request):
    sid, s = session(request)
    s["state"] = new_state()
    r = RedirectResponse(dc.authorize_url(f"{SHOP_URL}/callback", state=s["state"], scope="profile"), status_code=303)
    r.set_cookie("shop_sid", sid, httponly=True, samesite="lax")
    return r


@app.get("/callback")
def callback(request: Request, code: str = "", state: str = "", error: str = ""):
    sid, s = session(request)
    if error or not code or state != s.pop("state", None):
        return respond(sid, "<p>Sign-in was cancelled or expired. <a href='/'>Back</a></p>")
    tok = dc.exchange_code(code, f"{SHOP_URL}/callback")
    s["user"] = dc.me(tok["access_token"])
    return RedirectResponse("/", status_code=303)


@app.post("/buy/{sku}")
def buy(request: Request, sku: str):
    sid, s = session(request)
    name, price = PRODUCTS[sku]
    order_id = "ord_" + secrets.token_hex(6)
    with lock:
        orders[order_id] = {"id": order_id, "item": name, "amount": price, "status": "unpaid"}
    payment = dc.create_payment(
        amount=price, description=name, order_ref=order_id, idempotency_key=order_id,
        return_url=f"{SHOP_URL}/done?order={order_id}", cancel_url=f"{SHOP_URL}/?cancelled={order_id}",
        customer=(s.get("user") or {}).get("id"))
    return RedirectResponse(payment["pay_url"], status_code=303)


@app.get("/done", response_class=HTMLResponse)
def done(request: Request, order: str, darkcoin_payment: str = ""):
    sid, _ = session(request)
    # Never trust the return link alone: ask DarkCoin.
    try:
        payment = dc.get_payment(darkcoin_payment)
    except DarkCoinError:
        return respond(sid, "<p>Unknown payment.</p>")
    mark_paid(order, payment, "return page")
    o = orders.get(order, {})
    if o.get("status") == "paid":
        return respond(sid, f"<p>Thank you! Order <b>{order}</b> ({html.escape(o['item'])}) is <b>paid</b>.</p><a href='/'>Shop more</a>")
    return respond(sid, f"<p>Order {html.escape(order)} is not paid (payment {html.escape(payment['status'])}).</p>")


@app.post("/webhook")
async def webhook(request: Request):
    try:
        event = construct_event(await request.body(), request.headers.get("DarkCoin-Signature", ""), WEBHOOK_SECRET)
    except SignatureError:
        return JSONResponse({"error": "bad signature"}, status_code=400)
    p = event["data"]
    if event["type"] == "payment.succeeded":
        mark_paid(p["order_ref"], p, "webhook")
    elif event["type"] == "payment.refunded":
        with lock:
            if p["order_ref"] in orders:
                orders[p["order_ref"]]["status"] = "refunded" if p["status"] == "refunded" else "partly refunded"
    return {"ok": True}


@app.get("/orders", response_class=HTMLResponse)
def list_orders(request: Request):
    sid, _ = session(request)
    rows = "".join(f"""<div class=p>{o['id']} · {html.escape(o['item'])} · {fmt(o['amount'])} DC · <b>{o['status']}</b>
        {'(confirmed by ' + o['confirmed_by'] + ')' if o.get('confirmed_by') else ''}
        {f'<form method=post action="/refund/{o["id"]}" style="display:inline;float:right"><button>Refund</button></form>' if o['status'] == 'paid' else ''}</div>"""
                   for o in orders.values())
    return respond(sid, rows or "<p>No orders yet.</p>")


@app.get("/orders.json")
def orders_json():
    return list(orders.values())


@app.post("/refund/{order_id}")
def refund(order_id: str):
    o = orders[order_id]
    dc.refund(o["payment"], reason="Refunded from the sample shop")
    with lock:
        o["status"] = "refunded"
    return RedirectResponse("/orders", status_code=303)
