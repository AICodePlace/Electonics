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

import utils.transport
import utils.session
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


def _min(xs):
    return round(min(xs), 1) if xs else None


def _max(xs):
    return round(max(xs), 1) if xs else None


def _synthetic_hourly(days: list[dict], today: dict, now: int, off: int, hours: int = 72) -> list[dict]:
    """Hourly curve from daily min/max (used when no model data is available)."""
    by_day = {0: today, **{d["day"]: d for d in days}}
    start = now - now % 3600
    today_idx = (now + off) // 86400
    out = []
    for ts in range(start, start + hours * 3600, 3600):
        local = ts + off
        d = by_day.get(local // 86400 - today_idx)
        if not d or d.get("t_min") is None or d.get("t_max") is None:
            continue
        hour = (local % 86400) / 3600
        mid, half = (d["t_max"] + d["t_min"]) / 2, (d["t_max"] - d["t_min"]) / 2
        cond = d.get("condition") or "cloudy"
        out.append({
            "ts": ts, "t": round(mid + half * math.sin(2 * math.pi * (hour - 9) / 24), 1),
            "rain_prob": d.get("rain_prob"), "precip_mm": None, "humidity": d.get("humidity"), "wind": None,
            "is_day": 6 <= hour < 18, "condition": cond, "icon": d.get("icon") or cond, "text": d.get("text"),
        })
    return out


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
        today = datetime.fromtimestamp(now, tz).date()
        loc = location()
        nwp = data = None
        bias = 0.0
        if loc:
            data = openmeteo.fetch(loc["lat"], loc["lon"], cfg.timezone, ndays)
            if data:
                sensor = {h.ts: h.t for h in recent if h.t is not None}
                bias = openmeteo.sensor_bias(data, sensor, now)
                nwp = openmeteo.daily_by_offset(data, today, bias)
        fc = fcmod.blend(fc, analog, nwp, cfg.northern, lambda d: cfg.nwp_weight(d, ndays))
        fc = fcmod.round_forecast(fc)
        for d in fc["days"]:
            d["date"] = (today + timedelta(days=d["day"])).isoformat()

        # today: what the sensor has seen so far + the model's expectation
        seen = [h.t for h in recent if h.t is not None and fcmod.local_day(h.ts, off) == fcmod.local_day(now, off)]
        if cur.get("temperature") is not None:
            seen.append(cur["temperature"])
        t0 = (nwp or {}).get(0) or {}
        today_block = {
            "date": today.isoformat(),
            "t_min": _min(seen + ([t0["t_min"]] if t0.get("t_min") is not None else [])),
            "t_max": _max(seen + ([t0["t_max"]] if t0.get("t_max") is not None else [])),
            **{k: t0.get(k) for k in ("rain_prob", "precip_mm", "wind_max", "wind_dir", "uv",
                                       "sunrise", "sunset", "condition", "icon", "text")},
        }
        if nwp:
            hourly = openmeteo.hourly_series(data, now, bias, 72)
            hourly_src = "open-meteo"
            fc["now"]["model"] = openmeteo.current(data, bias)
        else:
            hourly = _synthetic_hourly(fc["days"], today_block, now, off)
            hourly_src = "estimated"

        fc.update(
            source="server", generated_at=now, timezone=cfg.timezone, today=today_block,
            hourly=hourly, hourly_source=hourly_src, model_bias=round(bias, 1) if nwp else None,
            location=loc and {"name": loc.get("name"), "lat": loc["lat"], "lon": loc["lon"]},
            model_weights=[round(cfg.nwp_weight(d["day"], ndays), 2) for d in fc["days"]] if nwp else None,
        )
        db.save_forecast(device_id, "server", now, {k: v for k, v in fc.items() if k != "hourly"})
        if device_fc:
            for d in device_fc.get("days", []):
                d.setdefault("date", (today + timedelta(days=d.get("day", 0))).isoformat())
        return {"device_id": device_id, "server": fc, "device": device_fc}

    _loc_cache: dict = {}

    def location() -> Optional[dict]:
        """Resolved station location (or None if the model blend is disabled/unknown)."""
        if not cfg.use_openmeteo:
            return None
        if cfg.latitude is not None and cfg.longitude is not None:
            return {"lat": cfg.latitude, "lon": cfg.longitude, "name": cfg.location_name or cfg.location or None}
        if "geo" not in _loc_cache:
            g = openmeteo.geocode(cfg.location)
            if g is None:
                return None
            _loc_cache["geo"] = g
        g = dict(_loc_cache["geo"])
        if cfg.location_name:
            g["name"] = cfg.location_name
        return g

    @app.get("/api/config")
    def public_config():
        loc = location()
        return {
            "timezone": cfg.timezone,
            "forecast_days": cfg.forecast_days,
            "model_blend": bool(loc),
            "location": loc and {"name": loc.get("name"), "lat": loc["lat"], "lon": loc["lon"]},
        }

    # ------------------------------------------------------------------ UI
    app.mount("/static", StaticFiles(directory=STATIC), name="static")

    @app.get("/", include_in_schema=False)
    def index():
        return FileResponse(STATIC / "index.html")

    return app


app = create_app()
