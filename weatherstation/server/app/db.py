"""SQLite storage. One file, no external database needed."""
from __future__ import annotations

import json
import os
import sqlite3
import threading
import time
from contextlib import contextmanager
from typing import Any, Iterable

SCHEMA = """
CREATE TABLE IF NOT EXISTS devices (
    id          TEXT PRIMARY KEY,
    first_seen  INTEGER NOT NULL,
    last_seen   INTEGER NOT NULL,
    status      TEXT
);
CREATE TABLE IF NOT EXISTS readings (
    device_id    TEXT NOT NULL,
    ts           INTEGER NOT NULL,
    temperature  REAL,
    humidity     REAL,
    pressure     REAL,
    pressure_sea REAL,
    lux          REAL,
    PRIMARY KEY (device_id, ts)
) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS forecasts (
    device_id  TEXT NOT NULL,
    hour       INTEGER NOT NULL,      -- issued_at // 3600 (one stored per hour)
    issued_at  INTEGER NOT NULL,
    source     TEXT NOT NULL,         -- 'device' | 'server'
    payload    TEXT NOT NULL,
    PRIMARY KEY (device_id, source, hour)
) WITHOUT ROWID;
"""

FIELDS = ("temperature", "humidity", "pressure", "pressure_sea", "lux")


class Database:
    def __init__(self, path: str):
        if path != ":memory:":
            os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
        self._conn = sqlite3.connect(path, check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        self._lock = threading.Lock()
        with self._lock:
            self._conn.execute("PRAGMA journal_mode=WAL")
            self._conn.executescript(SCHEMA)

    @contextmanager
    def tx(self):
        with self._lock:
            try:
                yield self._conn
                self._conn.commit()
            except Exception:
                self._conn.rollback()
                raise

    def query(self, sql: str, args: Iterable[Any] = ()) -> list[sqlite3.Row]:
        with self._lock:
            return self._conn.execute(sql, tuple(args)).fetchall()

    # ---- writes ----------------------------------------------------------
    def touch_device(self, device_id: str, status: dict | None, now: int) -> None:
        with self.tx() as c:
            c.execute(
                """INSERT INTO devices(id, first_seen, last_seen, status) VALUES (?,?,?,?)
                   ON CONFLICT(id) DO UPDATE SET last_seen=excluded.last_seen,
                   status=COALESCE(excluded.status, devices.status)""",
                (device_id, now, now, json.dumps(status) if status else None),
            )

    def insert_readings(self, device_id: str, rows: list[dict]) -> int:
        with self.tx() as c:
            cur = c.executemany(
                f"""INSERT OR REPLACE INTO readings(device_id, ts, {", ".join(FIELDS)})
                    VALUES (?, ?, {", ".join("?" * len(FIELDS))})""",
                [(device_id, r["ts"], *(r.get(f) for f in FIELDS)) for r in rows],
            )
            return cur.rowcount

    def save_forecast(self, device_id: str, source: str, issued_at: int, payload: dict) -> None:
        with self.tx() as c:
            c.execute(
                "INSERT OR REPLACE INTO forecasts(device_id, hour, issued_at, source, payload) VALUES (?,?,?,?,?)",
                (device_id, issued_at // 3600, issued_at, source, json.dumps(payload)),
            )

    def prune(self, older_than: int) -> None:
        with self.tx() as c:
            c.execute("DELETE FROM readings WHERE ts < ?", (older_than,))
            c.execute("DELETE FROM forecasts WHERE issued_at < ?", (older_than,))

    # ---- reads -----------------------------------------------------------
    def devices(self) -> list[dict]:
        out = []
        for r in self.query("SELECT * FROM devices ORDER BY last_seen DESC"):
            d = dict(r)
            d["status"] = json.loads(d["status"]) if d["status"] else None
            out.append(d)
        return out

    def device_exists(self, device_id: str) -> bool:
        return bool(self.query("SELECT 1 FROM devices WHERE id=?", (device_id,)))

    def latest(self, device_id: str) -> dict | None:
        r = self.query("SELECT * FROM readings WHERE device_id=? ORDER BY ts DESC LIMIT 1", (device_id,))
        return dict(r[0]) if r else None

    def raw(self, device_id: str, start: int, end: int) -> list[dict]:
        return [
            dict(r)
            for r in self.query(
                "SELECT * FROM readings WHERE device_id=? AND ts>=? AND ts<? ORDER BY ts", (device_id, start, end)
            )
        ]

    def bucketed(self, device_id: str, start: int, end: int, seconds: int, offset: int = 0) -> list[dict]:
        """Averages per bucket. `offset` shifts bucket edges (local-day buckets)."""
        avgs = ", ".join(f"AVG({f}) AS {f}" for f in FIELDS)
        mins = "MIN(temperature) AS t_min, MAX(temperature) AS t_max, COUNT(*) AS n"
        rows = self.query(
            f"""SELECT ((ts + ?) / ?) * ? - ? AS ts, {avgs}, {mins}
                FROM readings WHERE device_id=? AND ts>=? AND ts<?
                GROUP BY (ts + ?) / ? ORDER BY 1""",
            (offset, seconds, seconds, offset, device_id, start, end, offset, seconds),
        )
        return [dict(r) for r in rows]

    def latest_forecast(self, device_id: str, source: str) -> dict | None:
        r = self.query(
            "SELECT issued_at, payload FROM forecasts WHERE device_id=? AND source=? ORDER BY issued_at DESC LIMIT 1",
            (device_id, source),
        )
        if not r:
            return None
        p = json.loads(r[0]["payload"])
        p["issued_at"] = r[0]["issued_at"]
        return p


def now_ts() -> int:
    return int(time.time())
