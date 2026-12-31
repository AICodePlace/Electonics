"""Balances and transfers. Amounts are integer cents of DC (100 cents = 1 DC = 1 EUR): never floats."""
from __future__ import annotations

import difflib
import re
import secrets
import sqlite3
import unicodedata
from decimal import Decimal, InvalidOperation

from .db import now


class LedgerError(Exception):
    pass


class InsufficientFunds(LedgerError):
    pass


def new_id(prefix: str) -> str:
    return f"{prefix}_{secrets.token_urlsafe(15).replace('-', 'x').replace('_', 'y')}"


def parse_amount(text: str) -> int:
    """'12.5', '12,50' or '12' (DC) -> cents. Raises ValueError for anything else, below 0.01 or with more than 2 decimals."""
    try:
        d = Decimal(str(text).strip().replace(",", "."))
    except InvalidOperation:
        raise ValueError("Not an amount") from None
    if not d.is_finite() or d <= 0 or d != d.quantize(Decimal("0.01")):
        raise ValueError("Enter an amount like 12.50")
    return int(d * 100)


def fmt(cents: int) -> str:
    sign = "-" if cents < 0 else ""
    cents = abs(cents)
    return f"{sign}{cents // 100:,}.{cents % 100:02d}"


# ---------------------------------------------------------------- account numbers
# "DC" + 2 check digits + 8 random digits, checked like an IBAN (ISO 7064 mod 97-10), shown as "DC47 1234 5678".
# A typo in one digit, or two swapped digits, always fails the check, so money never goes to a mistyped number.

def _check_digits(body: str) -> str:
    return f"{98 - int(body + '131200') % 97:02d}"   # D=13, C=12, then "00"


def number_valid(compact: str) -> bool:
    return bool(re.fullmatch(r"DC\d{10}", compact)) and int(compact[4:] + "1312" + compact[2:4]) % 97 == 1


def normalize_number(text: str) -> str:
    """'dc47 1234-5678' -> 'DC4712345678'."""
    return re.sub(r"[\s-]", "", text or "").upper()


def format_number(compact: str | None) -> str:
    if not compact:
        return ""
    return f"{compact[:4]} {compact[4:8]} {compact[8:]}"


def assign_number(conn: sqlite3.Connection, account_id: int) -> str:
    while True:
        body = f"{secrets.randbelow(10 ** 8):08d}"
        number = f"DC{_check_digits(body)}{body}"
        try:
            conn.execute("UPDATE accounts SET number = ? WHERE id = ?", (number, account_id))
            return number
        except sqlite3.IntegrityError:  # already taken: draw again
            continue


def account_by_number(conn: sqlite3.Connection, compact: str):
    return conn.execute("""SELECT a.id AS account_id, a.number, u.id AS user_id, u.name, u.created_at
                           FROM accounts a JOIN users u ON u.id = a.user_id WHERE a.number = ?""", (compact,)).fetchone()


def number_of(conn: sqlite3.Connection, user_id: int) -> str:
    return conn.execute("SELECT number FROM accounts WHERE user_id = ?", (user_id,)).fetchone()["number"]


# ---------------------------------------------------------------- payee name check
# Like a bank's "confirmation of payee": the sender types the name they expect; we say whether it matches the
# account holder, without letting anyone read names from account numbers they guess.

_GREEK = {"ου": "ou", "αι": "ai", "ει": "ei", "οι": "oi", "μπ": "b", "ντ": "d", "γκ": "g", "γγ": "ng", "τσ": "ts", "τζ": "tz",
          "θ": "th", "χ": "ch", "ψ": "ps", "ξ": "x", "α": "a", "β": "v", "γ": "g", "δ": "d", "ε": "e", "ζ": "z", "η": "i",
          "ι": "i", "κ": "k", "λ": "l", "μ": "m", "ν": "n", "ο": "o", "π": "p", "ρ": "r", "σ": "s", "ς": "s", "τ": "t",
          "υ": "y", "φ": "f", "ω": "o"}
_GREEK_RE = re.compile("|".join(sorted(_GREEK, key=len, reverse=True)))


def _name_words(name: str) -> list[str]:
    """Lower case, no accents, Greek written in Latin letters: 'Μαρία Παπαδοπούλου' -> ['maria', 'papadopoulou']."""
    plain = "".join(c for c in unicodedata.normalize("NFKD", name.casefold()) if not unicodedata.combining(c))
    plain = _GREEK_RE.sub(lambda m: _GREEK[m.group(0)], plain)
    return [w.replace("y", "i") for w in re.findall(r"[^\W_]+", plain)]   # y/i: Greek υ is written both ways


def name_check(entered: str, actual: str) -> str:
    """'match', 'close' or 'none'."""
    a, b = _name_words(entered), _name_words(actual)
    if not a or not b:
        return "none"
    if a == b or sorted(a) == sorted(b):
        return "match"
    if set(a) <= set(b) and len(a) < len(b):          # "Maria" for "Maria Papadopoulou"
        return "close"
    if a[-1] == b[-1] and a[0][0] == b[0][0]:          # "M Papadopoulou", "Mary Papadopoulou"
        return "close"
    if difflib.SequenceMatcher(None, " ".join(sorted(a)), " ".join(sorted(b))).ratio() >= 0.85:  # small typo
        return "close"
    return "none"


def masked_name(name: str) -> str:
    """'Maria Papadopoulou' -> 'M•••• P•••••••••••'."""
    return " ".join(w[0] + "•" * (len(w) - 1) for w in name.split())


# ---------------------------------------------------------------- accounts

def issuance_account(conn: sqlite3.Connection) -> int:
    return conn.execute("SELECT id FROM accounts WHERE kind = 'issuance'").fetchone()["id"]


def account_of(conn: sqlite3.Connection, user_id: int) -> int:
    row = conn.execute("SELECT id FROM accounts WHERE user_id = ?", (user_id,)).fetchone()
    if not row:
        raise LedgerError("No account")
    return row["id"]


def balance(conn: sqlite3.Connection, user_id: int) -> int:
    return conn.execute("SELECT balance FROM accounts WHERE user_id = ?", (user_id,)).fetchone()["balance"]


def transfer(conn: sqlite3.Connection, from_account: int, to_account: int, amount: int,
             kind: str, ref: str = "", memo: str = "") -> str:
    """Moves [amount] cents. Call inside `with tx(conn):`. Raises InsufficientFunds (and changes nothing) if short."""
    if not isinstance(amount, int) or amount <= 0:
        raise LedgerError("Amount must be a positive number of cents")
    if from_account == to_account:
        raise LedgerError("Cannot pay yourself")
    src = conn.execute("SELECT kind, balance FROM accounts WHERE id = ?", (from_account,)).fetchone()
    if src is None or conn.execute("SELECT 1 FROM accounts WHERE id = ?", (to_account,)).fetchone() is None:
        raise LedgerError("No such account")
    if src["kind"] == "user" and src["balance"] < amount:
        raise InsufficientFunds("Not enough balance")
    txn = new_id("txn")
    conn.execute("INSERT INTO txns (id, kind, ref, memo, created_at) VALUES (?, ?, ?, ?, ?)", (txn, kind, ref, memo[:200], now()))
    conn.execute("INSERT INTO entries (txn_id, account_id, amount) VALUES (?, ?, ?)", (txn, from_account, -amount))
    conn.execute("INSERT INTO entries (txn_id, account_id, amount) VALUES (?, ?, ?)", (txn, to_account, amount))
    conn.execute("UPDATE accounts SET balance = balance - ? WHERE id = ?", (amount, from_account))
    conn.execute("UPDATE accounts SET balance = balance + ? WHERE id = ?", (amount, to_account))
    return txn


KIND_LABELS = {"topup": "Card top-up", "payment": "Payment", "refund": "Refund", "transfer": "Transfer"}

_STATEMENT_SQL = """
    WITH mine AS (
        SELECT e.id AS entry_id, e.txn_id, e.amount,
               SUM(e.amount) OVER (ORDER BY e.id) AS balance_after
        FROM entries e WHERE e.account_id = :acct
    )
    SELECT m.entry_id, m.amount, m.balance_after, t.id, t.kind, t.ref, t.memo, t.created_at,
           oa.kind AS other_kind, oa.number AS other_number, ou.name AS other_person,
           ap.name AS merchant, p.description AS pay_description, p.order_ref,
           tr.reference AS transfer_reference
    FROM mine m
    JOIN txns t ON t.id = m.txn_id
    JOIN entries oe ON oe.txn_id = t.id AND oe.account_id != :acct
    JOIN accounts oa ON oa.id = oe.account_id
    LEFT JOIN users ou ON ou.id = oa.user_id
    LEFT JOIN refunds rf ON t.kind = 'refund' AND rf.id = t.ref
    LEFT JOIN payments p ON p.id = CASE WHEN t.kind = 'payment' THEN t.ref WHEN t.kind = 'refund' THEN rf.payment_id END
    LEFT JOIN apps ap ON ap.id = p.app_id
    LEFT JOIN transfers tr ON t.kind = 'transfer' AND tr.id = t.ref
"""


def _describe(r: sqlite3.Row, receiving_side: bool) -> dict:
    """One statement line: who was on the other side and what it was, for people to read."""
    d = dict(r)
    d["direction"] = "in" if d["amount"] > 0 else "out"
    d["kind_label"] = KIND_LABELS.get(d["kind"], d["kind"].title())
    d["other_number_display"] = format_number(d["other_number"])
    if d["kind"] == "topup":
        d["counterparty"], d["details"] = "Card payment (Stripe)", ""
    elif d["kind"] in ("payment", "refund") and d["merchant"]:
        if d["direction"] == "out" and d["kind"] == "payment" or d["direction"] == "in" and d["kind"] == "refund":
            d["counterparty"] = d["merchant"]                        # the customer's view
            d["other_number_display"] = ""                           # a shop's owner account stays private
        else:
            d["counterparty"] = f"{d['other_person']} (customer)"   # the shop owner's view
        d["details"] = d["pay_description"] + (f" · order {d['order_ref']}" if d["order_ref"] else "")
    else:
        d["counterparty"] = d["other_person"] or "—"
        d["details"] = d["transfer_reference"] or d["memo"] or ""
    return d


def statement(conn: sqlite3.Connection, user_id: int, start: int | None = None, end: int | None = None,
              kind: str = "", direction: str = "", query: str = "", limit: int = 1000) -> dict:
    """Lines between [start, end) (unix times), newest first, each with the balance after it, plus the opening and
    closing balance of the period and the money in and out."""
    acct = account_of(conn, user_id)
    rows = [_describe(r, True) for r in conn.execute(_STATEMENT_SQL + " ORDER BY m.entry_id DESC", {"acct": acct})]
    inside = [r for r in rows if (start is None or r["created_at"] >= start) and (end is None or r["created_at"] < end)]
    before = [r for r in rows if start is not None and r["created_at"] < start]
    opening = before[0]["balance_after"] if before else 0
    if inside:
        closing = inside[0]["balance_after"]
    else:
        after_start = [r for r in rows if end is not None and r["created_at"] < end]
        closing = after_start[0]["balance_after"] if after_start else opening
    lines = inside
    if kind:
        lines = [r for r in lines if r["kind"] == kind]
    if direction in ("in", "out"):
        lines = [r for r in lines if r["direction"] == direction]
    if query:
        q = query.lower()
        lines = [r for r in lines if any(q in str(r.get(k) or "").lower()
                                         for k in ("counterparty", "details", "id", "other_number", "kind_label"))]
    return {"lines": lines[:limit], "opening": opening, "closing": closing,
            "money_in": sum(r["amount"] for r in lines if r["amount"] > 0),
            "money_out": -sum(r["amount"] for r in lines if r["amount"] < 0), "count": len(lines)}


def history(conn: sqlite3.Connection, user_id: int, limit: int = 50) -> list[dict]:
    """The user's latest movements, newest first."""
    return statement(conn, user_id, limit=limit)["lines"]


def statement_line(conn: sqlite3.Connection, user_id: int, txn_id: str) -> dict | None:
    """One transaction as the user sees it (None if it is not theirs)."""
    acct = account_of(conn, user_id)
    r = conn.execute(_STATEMENT_SQL + " WHERE t.id = :txn", {"acct": acct, "txn": txn_id}).fetchone()
    return _describe(r, True) if r else None


def check_books(conn: sqlite3.Connection) -> None:
    """Raises if the books do not balance: all balances add up to 0, and each equals the sum of its entries."""
    total = conn.execute("SELECT COALESCE(SUM(balance), 0) AS s FROM accounts").fetchone()["s"]
    if total != 0:
        raise LedgerError(f"Balances add up to {total}, not 0")
    bad = conn.execute("""SELECT a.id FROM accounts a LEFT JOIN entries e ON e.account_id = a.id
                          GROUP BY a.id HAVING a.balance != COALESCE(SUM(e.amount), 0)""").fetchall()
    if bad:
        raise LedgerError(f"Accounts {[r['id'] for r in bad]} do not match their entries")
