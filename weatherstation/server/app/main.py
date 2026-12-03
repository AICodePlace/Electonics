"""Weather station backend: ingest API, history, forecasts and the web UI."""
from __future__ import annotations

import hmac
import logging
import math
from datetime import datetime, timedelta
from pathlib import Path
from typing import Literal, Optional
from zoneinfo import ZoneInfo

from fastapi import Depends, FastAPI, Header, HTTPException, Query
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel, Field, field_validator

from . import forecast as fcmod
from . import openmeteo
from .config import Settings, settings as default_settings
from .db import Database, now_ts

log = logging.getLogger("weather")
STATIC = Path(__file__).parent / "static"

# Plausible sensor ranges; values outside are stored as NULL.
RANGES = {
    "temperature": (-50, 70),
    "humidity": (0, 100),
    "pressure": (300, 1100),
    "pressure_sea": (850, 1100),
    "lux": (0, 200000),
}
DEVICE_ID_RE = r"^[A-Za-z0-9_.-]{1,64}$"


class Reading(BaseModel):
    ts: Optional[int] = None
    temperature: Optional[float] = None
    humidity: Optional[float] = None
    pressure: Optional[float] = None
    pressure_sea: Optional[float] = None
    lux: Optional[float] = None


class IngestBody(BaseModel):
    device_id: str = Field(pattern=DEVICE_ID_RE)
    readings: list[Reading] = Field(min_length=1, max_length=500)
    forecast: Optional[dict] = None
    status: Optional[dict] = None

    @field_validator("status", "forecast")
    @classmethod
    def small(cls, v):
        if v is not None and len(str(v)) > 16000:
            raise ValueError("too large")
        return v


def create_app(cfg: Settings | None = None) -> FastAPI:
    cfg = cfg or default_settings
    db = Database(cfg.db_path)
    tz = ZoneInfo(cfg.timezone)
    app = FastAPI(title="ESP weather station", version="1.0.0")
    app.state.db = db
    app.state.cfg = cfg

    if not cfg.device_api_keys:
        log.warning("DEVICE_API_KEYS is empty: ingest endpoint is open (dev mode)")
    db.prune(now_ts() - cfg.retention_days * 86400)

    def tz_offset(ts: int) -> int:
        return int(datetime.fromtimestamp(ts, tz).utcoffset().total_seconds())

    def require_key(x_api_key: Optional[str] = Header(default=None)):
        if not cfg.device_api_keys:
            return
        if not x_api_key or not any(hmac.compare_digest(x_api_key, k) for k in cfg.device_api_keys):
            raise HTTPException(401, "invalid or missing X-API-Key")

    def device_or_404(device_id: str):
        if not db.device_exists(device_id):
            raise HTTPException(404, "unknown device")

    # ------------------------------------------------------------------ ingest
    @app.post("/api/readings", dependencies=[Depends(require_key)])
    def ingest(body: IngestBody):
        now = now_ts()
        rows = []
        for r in body.readings:
            ts = r.ts if r.ts and r.ts <= now + 300 else now
            if ts < now - 30 * 86400:
                continue
            row = {"ts": int(ts)}
            for f, (lo, hi) in RANGES.items():
                v = getattr(r, f)
                row[f] = v if v is not None and math.isfinite(v) and lo <= v <= hi else None
            rows.append(row)
        db.touch_device(body.device_id, body.status, now)
        stored = db.insert_readings(body.device_id, rows) if rows else 0
        if body.forecast:
            db.save_forecast(body.device_id, "device", now, body.forecast)
        return {"ok": True, "stored": stored, "server_time": now}

    # ------------------------------------------------------------------ reads
    @app.get("/api/health")
    def health():
        return {"ok": True, "time": now_ts()}

    @app.get("/api/devices")
    def devices():
        out = []
        for d in db.devices():
            d["latest"] = db.latest(d["id"])
            out.append(d)
        return out

    @app.get("/api/devices/{device_id}/latest")
    def latest(device_id: str):
        device_or_404(device_id)
        return db.latest(device_id)

    @app.get("/api/devices/{device_id}/readings")
    def readings(
        device_id: str,
        hours: int = Query(72, ge=1, le=24 * 400),
        bucket: Literal["auto", "raw", "hour", "day"] = "auto",
    ):
        device_or_404(device_id)
        end = now_ts() + 1
        start = end - hours * 3600
        if bucket == "auto":
            bucket = "raw" if hours <= 48 else "hour" if hours <= 24 * 45 else "day"
        if bucket == "raw":
            rows = db.raw(device_id, start, end)
        elif bucket == "hour":
            rows = db.bucketed(device_id, start, end, 3600)
        else:
            rows = db.bucketed(device_id, start, end, 86400, tz_offset(end))
        return {"device_id": device_id, "bucket": bucket, "from": start, "to": end, "rows": rows}

    @app.get("/api/devices/{device_id}/hourly")
    def hourly_compact(device_id: str, hours: int = Query(168, ge=1, le=24 * 30)):
        """Compact hourly series - used by the ESP to restore its history."""
        device_or_404(device_id)
        end = now_ts() // 3600 * 3600  # complete hours only
        rows = db.bucketed(device_id, end - hours * 3600, end, 3600)

        def r(v, n=1):
            return None if v is None else round(v, n)

        return {
            "ts": [x["ts"] for x in rows],
            "t": [r(x["temperature"]) for x in rows],
            "h": [r(x["humidity"]) for x in rows],
            "p": [r(x["pressure_sea"]) for x in rows],
            "l": [r(x["lux"], 0) for x in rows],
        }

    @app.get("/api/devices/{device_id}/forecast")
    def forecast(device_id: str, days: Optional[int] = Query(None, ge=1, le=7)):
        device_or_404(device_id)
        ndays = days or cfg.forecast_days
        now = now_ts()
        off = tz_offset(now)
        # full history (hourly) for physics (last 7 days) + analogs (all)
        rows = db.bucketed(device_id, now - 400 * 86400, now // 3600 * 3600, 3600)
        hist = [
            fcmod.Hourly(r["ts"], r["temperature"], r["humidity"], r["pressure_sea"], r["lux"]) for r in rows
        ]
        recent = [h for h in hist if h.ts >= now - 7 * 86400]
        cur = db.latest(device_id) or {}
        fc = fcmod.physics_forecast(
            recent, now, off, cur.get("temperature"), cur.get("humidity"), cur.get("pressure_sea"),
            cur.get("lux"), cfg.northern, ndays,
        )
        device_fc = db.latest_forecast(device_id, "device")
        if fc is None:
            return {"device_id": device_id, "server": None, "device": device_fc,
                    "message": "no pressure data yet"}
        analog = fcmod.analog_adjust(fc, hist, now, off, cfg.northern)
        nwp = None
        if cfg.use_openmeteo:
            data = openmeteo.fetch(cfg.latitude, cfg.longitude, cfg.timezone, ndays)
            if data:
                today = datetime.fromtimestamp(now, tz).date()
                sensor = {h.ts: h.t for h in recent if h.t is not None}
                nwp = openmeteo.daily_by_offset(data, today, sensor)
        fc = fcmod.round_forecast(fcmod.blend(fc, analog, nwp, cfg.northern, cfg.openmeteo_weight))
        today = datetime.fromtimestamp(now, tz).date()
        for d in fc["days"]:
            d["date"] = (today + timedelta(days=d["day"])).isoformat()
        fc.update(source="server", generated_at=now, timezone=cfg.timezone)
        db.save_forecast(device_id, "server", now, fc)
        if device_fc:
            for d in device_fc.get("days", []):
                d.setdefault("date", (today + timedelta(days=d.get("day", 0))).isoformat())
        return {"device_id": device_id, "server": fc, "device": device_fc}

    # ------------------------------------------------------------------ UI
    app.mount("/static", StaticFiles(directory=STATIC), name="static")

    @app.get("/", include_in_schema=False)
    def index():
        return FileResponse(STATIC / "index.html")

    return app


app = create_app()
