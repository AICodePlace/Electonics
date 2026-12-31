"""Runs the DarkCoin server and both sample shops as real programs, then buys from each like a customer would.

    cd darkcoin && python3 -m pytest -q tests/test_end_to_end.py
"""
import os
import re
import socket
import sqlite3
import subprocess
import sys
import time
from pathlib import Path
from urllib.parse import urlsplit

import httpx
import pytest

ROOT = Path(__file__).resolve().parents[1]


def free_port() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def wait_port(port: int, proc: subprocess.Popen, timeout: float = 20):
    end = time.time() + timeout
    while time.time() < end:
        if proc.poll() is not None:
            raise RuntimeError(f"process exited: {proc.stdout.read().decode(errors='replace')[-2000:]}")
        try:
            socket.create_connection(("127.0.0.1", port), timeout=0.5).close()
            return
        except OSError:
            time.sleep(0.2)
    raise TimeoutError(port)


def csrf(html: str) -> str:
    return re.search(r'name="csrf" (?:value|content)="([^"]+)"', html).group(1)


@pytest.fixture(scope="module")
def world(tmp_path_factory):
    tmp = tmp_path_factory.mktemp("e2e")
    procs = []
    dc_port, py_port, node_port = free_port(), free_port(), free_port()
    # DarkCoin on 127.0.0.1, the shops on localhost: different hosts, so their cookies stay apart, as on the real web.
    dc_url, py_url, node_url = f"http://127.0.0.1:{dc_port}", f"http://localhost:{py_port}", f"http://localhost:{node_port}"
    env = {**os.environ, "DC_DEV": "1", "DC_DB": str(tmp / "dc.db"), "DC_BASE_URL": dc_url}
    p = subprocess.Popen([sys.executable, "-m", "uvicorn", "--factory", "darkcoin_server.app:create_app", "--port", str(dc_port)],
                         cwd=ROOT / "server", env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    procs.append(p)
    wait_port(dc_port, p)

    # The merchant opens an account and registers both shops.
    m = httpx.Client(base_url=dc_url)
    m.post("/signup", data={"email": "merchant@example.com", "name": "Merchant", "password": "merchant password 1",
                            "csrf": csrf(m.get("/signup").text)})
    keys = {}
    for shop, url in (("py", py_url), ("node", node_url)):
        r = m.post("/developers/apps", data={"name": f"{shop} shop", "redirect_uris": f"{url}/callback", "webhook_url": f"{url}/webhook",
                                             "csrf": csrf(m.get("/developers").text)})
        keys[shop] = {k: re.search(rf"({k}[\w-]+)", r.text).group(1) for k in ("dc_sk_", "dc_app_", "whsec_")}

    for shop, port, url, cmd, cwd in (
        ("py", py_port, py_url, [sys.executable, "-m", "uvicorn", "shop:app", "--port", str(py_port)], ROOT / "examples" / "python-shop"),
        ("node", node_port, node_url, ["node", "server.mjs"], ROOT / "examples" / "node-shop"),
    ):
        k = keys[shop]
        shop_env = {**os.environ, "DARKCOIN_URL": dc_url, "DARKCOIN_SECRET_KEY": k["dc_sk_"], "DARKCOIN_CLIENT_ID": k["dc_app_"],
                    "DARKCOIN_WEBHOOK_SECRET": k["whsec_"], "SHOP_URL": url, "PORT": str(port)}
        p = subprocess.Popen(cmd, cwd=cwd, env=shop_env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        procs.append(p)
        wait_port(port, p)

    # The customer opens an account and tops up 50 DC (test top-up: the server runs without Stripe).
    c = httpx.Client(follow_redirects=True, timeout=20)
    c.post(f"{dc_url}/signup", data={"email": "cust@example.com", "name": "Cust", "password": "customer password 1",
                                     "csrf": csrf(c.get(f"{dc_url}/signup").text)})
    c.post(f"{dc_url}/topup", data={"amount": "50", "csrf": csrf(c.get(f"{dc_url}/wallet").text)})
    yield {"dc": dc_url, "py": py_url, "node": node_url, "c": c, "db": str(tmp / "dc.db")}
    for p in procs:
        p.terminate()
        p.wait(10)


def balance(world, email):
    conn = sqlite3.connect(world["db"])
    return conn.execute("SELECT a.balance FROM accounts a JOIN users u ON u.id = a.user_id WHERE u.email = ?", (email,)).fetchone()[0]


def test_python_shop(world):
    c, dc, shop = world["c"], world["dc"], world["py"]
    assert balance(world, "cust@example.com") == 5000
    # Log in with DarkCoin: the shop sends us to DarkCoin's consent page; we allow; DarkCoin sends us back.
    consent = c.get(f"{shop}/login")
    assert urlsplit(str(consent.url)).path == "/oauth/authorize" and "Sign in to py shop" in consent.text
    form = dict(re.findall(r'name="(\w+)" value="([^"]*)"', consent.text))
    home = c.post(f"{dc}/oauth/authorize", data={**form, "action": "allow"})
    assert str(home.url) == shop + "/" and "Signed in with DarkCoin as <b>Cust</b>" in home.text
    # Buy: the shop creates the payment and sends us to DarkCoin's pay page.
    pay = c.post(f"{shop}/buy/tee")
    assert "/pay/pay_" in str(pay.url) and "12.50" in pay.text and "py shop" in pay.text
    done = c.post(str(pay.url), data={"action": "pay", "csrf": csrf(pay.text)})
    assert str(done.url).startswith(shop + "/done") and "is <b>paid</b>" in done.text
    assert balance(world, "cust@example.com") == 3750 and balance(world, "merchant@example.com") == 1250
    # The webhook reaches the shop (the server's worker sends it within a few seconds).
    conn = sqlite3.connect(world["db"])
    for _ in range(40):
        if conn.execute("SELECT COUNT(*) FROM webhook_events WHERE type = 'payment.succeeded' AND delivered_at IS NOT NULL").fetchone()[0]:
            break
        time.sleep(0.5)
    else:
        pytest.fail("payment.succeeded webhook was not delivered: " + str(conn.execute("SELECT last_error FROM webhook_events").fetchall()))
    order = c.get(f"{shop}/orders.json").json()[0]
    assert order["status"] == "paid"
    # Refund from the shop.
    c.post(f"{shop}/refund/{order['id']}")
    assert balance(world, "cust@example.com") == 5000 and balance(world, "merchant@example.com") == 0


def test_node_shop_in_a_real_browser(world):
    r = subprocess.run(["node", str(ROOT / "tests" / "browser_flow.mjs")], capture_output=True, text=True, timeout=120,
                       env={**os.environ, "DC_URL": world["dc"], "SHOP_URL": world["node"], "EMAIL": "cust@example.com",
                            "PASSWORD": "customer password 1", "NODE_PATH": subprocess.run(["npm", "root", "-g"], capture_output=True,
                                                                                            text=True).stdout.strip()})
    print(r.stdout, r.stderr)
    assert r.returncode == 0, r.stdout + r.stderr
    assert balance(world, "cust@example.com") == 3500
    orders = httpx.get(f"{world['node']}/orders.json").json()
    assert [o["status"] for o in orders] == ["paid"]


def test_books_balance(world):
    sys.path.insert(0, str(ROOT / "server"))
    from darkcoin_server import db, ledger
    ledger.check_books(db.connect(world["db"]))
