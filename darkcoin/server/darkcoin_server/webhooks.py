"""Tells partner sites about their payments by POSTing signed JSON events to their webhook URL, with retries."""
from __future__ import annotations

import json
import logging
import sqlite3
import threading
import time

import httpx

from .db import now, tx
from .ledger import new_id
from .security import public_host, sign_webhook

log = logging.getLogger("darkcoin.webhooks")

# Seconds to wait after each failed attempt; gives up after the last.
RETRY_DELAYS = [30, 120, 600, 1800, 3600, 6 * 3600, 24 * 3600]


def queue_event(conn: sqlite3.Connection, app_id: int, type_: str, data: dict) -> str:
    """Records an event to send (call inside the same tx as the change it describes, so neither happens alone)."""
    evt = new_id("evt")
    body = {"id": evt, "type": type_, "created": now(), "data": data}
    conn.execute("INSERT INTO webhook_events (id, app_id, type, payload, created_at, next_attempt_at) VALUES (?, ?, ?, ?, ?, ?)",
                 (evt, app_id, type_, json.dumps(body, separators=(",", ":")), now(), now()))
    return evt


def deliver_due(conn: sqlite3.Connection, allow_private: bool, client: httpx.Client | None = None) -> int:
    """Sends every event that is due. Returns how many were delivered."""
    rows = conn.execute("""SELECT e.id, e.payload, e.attempts, a.webhook_url, a.webhook_secret FROM webhook_events e
                           JOIN apps a ON a.id = e.app_id
                           WHERE e.delivered_at IS NULL AND e.next_attempt_at <= ? AND e.attempts <= ?
                           ORDER BY e.created_at LIMIT 50""", (now(), len(RETRY_DELAYS))).fetchall()
    sent = 0
    own = client is None
    client = client or httpx.Client(timeout=10, follow_redirects=False)
    try:
        for r in rows:
            error = ""
            if not r["webhook_url"]:
                error = "no webhook URL"
            elif not allow_private and not public_host(r["webhook_url"]):
                error = "webhook URL is not a public address"
            else:
                body = r["payload"].encode()
                try:
                    resp = client.post(r["webhook_url"], content=body, headers={
                        "Content-Type": "application/json", "DarkCoin-Signature": sign_webhook(r["webhook_secret"], body),
                        "User-Agent": "DarkCoin-Webhooks/1"})
                    if 200 <= resp.status_code < 300:
                        conn.execute("UPDATE webhook_events SET delivered_at = ?, attempts = attempts + 1, last_error = '' WHERE id = ?",
                                     (now(), r["id"]))
                        sent += 1
                        continue
                    error = f"HTTP {resp.status_code}"
                except httpx.HTTPError as e:
                    error = type(e).__name__
            delay = RETRY_DELAYS[min(r["attempts"], len(RETRY_DELAYS) - 1)]
            conn.execute("UPDATE webhook_events SET attempts = attempts + 1, next_attempt_at = ?, last_error = ? WHERE id = ?",
                         (now() + delay, error, r["id"]))
    finally:
        if own:
            client.close()
    return sent


def start_worker(db_path: str, allow_private: bool) -> threading.Thread:
    from .db import connect

    def loop():
        conn = connect(db_path)
        while True:
            try:
                deliver_due(conn, allow_private)
            except Exception:  # keep going: a bad row must not stop deliveries
                log.exception("webhook delivery")
            time.sleep(5)

    t = threading.Thread(target=loop, name="webhooks", daemon=True)
    t.start()
    return t
