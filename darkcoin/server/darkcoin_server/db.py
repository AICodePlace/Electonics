"""SQLite storage. Every change of money happens inside one `with tx(conn):` block (BEGIN IMMEDIATE), so
two requests can never spend the same balance."""
from __future__ import annotations

import sqlite3
import time
from contextlib import contextmanager

SCHEMA = """
CREATE TABLE IF NOT EXISTS users (
    id INTEGER PRIMARY KEY,
    email TEXT NOT NULL UNIQUE COLLATE NOCASE,
    name TEXT NOT NULL,
    password_hash TEXT NOT NULL,
    created_at INTEGER NOT NULL
);
-- One account per user, plus the "issuance" account: it goes negative by every coin sold, so the sum of all
-- balances is always 0 and every coin in a wallet is matched by a euro received through Stripe.
CREATE TABLE IF NOT EXISTS accounts (
    id INTEGER PRIMARY KEY,
    user_id INTEGER UNIQUE REFERENCES users(id),
    kind TEXT NOT NULL CHECK (kind IN ('user', 'issuance')),
    balance INTEGER NOT NULL DEFAULT 0,
    CHECK (kind = 'issuance' OR balance >= 0)
);
CREATE TABLE IF NOT EXISTS txns (
    id TEXT PRIMARY KEY,
    kind TEXT NOT NULL,          -- topup, payment, refund, transfer
    ref TEXT,                    -- topup id, payment id, refund id
    memo TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS entries (
    id INTEGER PRIMARY KEY,
    txn_id TEXT NOT NULL REFERENCES txns(id),
    account_id INTEGER NOT NULL REFERENCES accounts(id),
    amount INTEGER NOT NULL      -- cents, + in / - out; the entries of one txn add up to 0
);
CREATE INDEX IF NOT EXISTS entries_account ON entries(account_id, id);
CREATE TABLE IF NOT EXISTS sessions (
    token_hash TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id),
    csrf TEXT NOT NULL,
    expires_at INTEGER NOT NULL,
    device TEXT NOT NULL DEFAULT '',          -- e.g. "Firefox on Windows", shown on the Security page
    created_at INTEGER NOT NULL DEFAULT 0,
    last_used_at INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS topups (
    id TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id),
    amount INTEGER NOT NULL,
    stripe_session_id TEXT UNIQUE,
    status TEXT NOT NULL,        -- pending, paid
    created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS apps (
    id INTEGER PRIMARY KEY,
    owner_id INTEGER NOT NULL REFERENCES users(id),
    name TEXT NOT NULL,
    client_id TEXT NOT NULL UNIQUE,
    secret_hash TEXT NOT NULL,
    secret_hint TEXT NOT NULL,
    webhook_url TEXT NOT NULL DEFAULT '',
    webhook_secret TEXT NOT NULL,
    redirect_uris TEXT NOT NULL DEFAULT '[]',   -- JSON list; return/cancel URLs must share an origin with one
    created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS payments (
    id TEXT PRIMARY KEY,
    app_id INTEGER NOT NULL REFERENCES apps(id),
    amount INTEGER NOT NULL,
    description TEXT NOT NULL,
    order_ref TEXT NOT NULL DEFAULT '',
    metadata TEXT NOT NULL DEFAULT '{}',
    status TEXT NOT NULL,        -- pending, succeeded, canceled, expired
    customer_id INTEGER REFERENCES users(id),   -- set by the shop (from "Log in with DarkCoin") or when paid
    payer_id INTEGER REFERENCES users(id),
    return_url TEXT NOT NULL,
    cancel_url TEXT NOT NULL,
    refunded INTEGER NOT NULL DEFAULT 0,
    idempotency_key TEXT,
    txn_id TEXT,
    created_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL,
    paid_at INTEGER,
    UNIQUE (app_id, idempotency_key)
);
CREATE TABLE IF NOT EXISTS refunds (
    id TEXT PRIMARY KEY,
    payment_id TEXT NOT NULL REFERENCES payments(id),
    amount INTEGER NOT NULL,
    reason TEXT NOT NULL DEFAULT '',
    txn_id TEXT NOT NULL,
    created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS oauth_codes (
    code_hash TEXT PRIMARY KEY,
    app_id INTEGER NOT NULL REFERENCES apps(id),
    user_id INTEGER NOT NULL REFERENCES users(id),
    redirect_uri TEXT NOT NULL,
    scope TEXT NOT NULL,
    code_challenge TEXT,
    expires_at INTEGER NOT NULL,
    used INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS oauth_tokens (
    token_hash TEXT PRIMARY KEY,
    app_id INTEGER NOT NULL REFERENCES apps(id),
    user_id INTEGER NOT NULL REFERENCES users(id),
    scope TEXT NOT NULL,
    expires_at INTEGER NOT NULL
);
-- A transfer between people is made in two steps: "review" (checked, shown to the sender with the payee's name)
-- and then "sent" once the sender confirms. A review lasts 10 minutes and can be confirmed only once.
CREATE TABLE IF NOT EXISTS transfers (
    id TEXT PRIMARY KEY,
    from_user INTEGER NOT NULL REFERENCES users(id),
    to_user INTEGER NOT NULL REFERENCES users(id),
    amount INTEGER NOT NULL,
    reference TEXT NOT NULL DEFAULT '',
    name_entered TEXT NOT NULL,
    name_check TEXT NOT NULL,    -- match, close, none
    status TEXT NOT NULL,        -- review, sent, canceled
    txn_id TEXT,
    created_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL
);
-- Sign-ins of the phone app: a bearer token per device (stored as SHA-256), valid 30 days from last use.
CREATE TABLE IF NOT EXISTS app_tokens (
    token_hash TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id),
    device TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL,
    last_used_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS webhook_events (
    id TEXT PRIMARY KEY,
    app_id INTEGER NOT NULL REFERENCES apps(id),
    type TEXT NOT NULL,
    payload TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at INTEGER NOT NULL,
    delivered_at INTEGER,
    last_error TEXT NOT NULL DEFAULT ''
);
"""


def connect(path: str) -> sqlite3.Connection:
    conn = sqlite3.connect(path, isolation_level=None, check_same_thread=False, timeout=30)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON")
    conn.execute("PRAGMA journal_mode = WAL")
    conn.execute("PRAGMA busy_timeout = 30000")
    return conn


def init(path: str) -> None:
    conn = connect(path)
    conn.executescript(SCHEMA)
    # Account numbers (added after the first version): give every user account one.
    if "number" not in [r["name"] for r in conn.execute("PRAGMA table_info(accounts)")]:
        conn.execute("ALTER TABLE accounts ADD COLUMN number TEXT")
    conn.execute("CREATE UNIQUE INDEX IF NOT EXISTS accounts_number ON accounts(number)")
    from .ledger import assign_number  # noqa: PLC0415 (ledger imports db)
    for r in conn.execute("SELECT id FROM accounts WHERE kind = 'user' AND number IS NULL").fetchall():
        assign_number(conn, r["id"])
    # Device names and times on web sessions, and when the password last changed (added later).
    have = [r["name"] for r in conn.execute("PRAGMA table_info(sessions)")]
    for col, decl in (("device", "TEXT NOT NULL DEFAULT ''"), ("created_at", "INTEGER NOT NULL DEFAULT 0"),
                      ("last_used_at", "INTEGER NOT NULL DEFAULT 0")):
        if col not in have:
            conn.execute(f"ALTER TABLE sessions ADD COLUMN {col} {decl}")
    if "password_changed_at" not in [r["name"] for r in conn.execute("PRAGMA table_info(users)")]:
        conn.execute("ALTER TABLE users ADD COLUMN password_changed_at INTEGER")
    if not conn.execute("SELECT 1 FROM accounts WHERE kind = 'issuance'").fetchone():
        conn.execute("INSERT INTO accounts (kind, balance) VALUES ('issuance', 0)")
    conn.close()


@contextmanager
def tx(conn: sqlite3.Connection):
    """One all-or-nothing change: BEGIN IMMEDIATE takes the write lock first, so balances read inside are current."""
    conn.execute("BEGIN IMMEDIATE")
    try:
        yield conn
        conn.execute("COMMIT")
    except BaseException:
        conn.execute("ROLLBACK")
        raise


def now() -> int:
    return int(time.time())
