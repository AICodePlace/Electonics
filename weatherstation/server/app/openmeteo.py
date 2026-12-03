"""Optional numerical-model input from Open-Meteo (free, no API key).

Enabled with OPENMETEO_ENABLED=true + LATITUDE/LONGITUDE. The model's
temperatures are bias-corrected against this station's own sensor over the
last 24 h (micro-climate, sensor placement).
"""
from __future__ import annotations

import logging
import time
from datetime import date, datetime, timezone
from typing import Optional

import httpx

log = logging.getLogger("openmeteo")
URL = "https://api.open-meteo.com/v1/forecast"
CACHE_S = 3600
_cache: dict[tuple, tuple[float, dict]] = {}

WMO = {
    0: ("sunny", "Clear sky"), 1: ("sunny", "Mainly clear"), 2: ("partly_cloudy", "Partly cloudy"),
    3: ("cloudy", "Overcast"), 45: ("cloudy", "Fog"), 48: ("cloudy", "Rime fog"),
    51: ("showers", "Light drizzle"), 53: ("showers", "Drizzle"), 55: ("showers", "Dense drizzle"),
    56: ("showers", "Freezing drizzle"), 57: ("showers", "Freezing drizzle"),
    61: ("rain", "Light rain"), 63: ("rain", "Rain"), 65: ("rain", "Heavy rain"),
    66: ("rain", "Freezing rain"), 67: ("rain", "Freezing rain"),
    71: ("rain", "Light snow"), 73: ("rain", "Snow"), 75: ("rain", "Heavy snow"), 77: ("rain", "Snow grains"),
    80: ("showers", "Light showers"), 81: ("showers", "Showers"), 82: ("rain", "Violent showers"),
    85: ("rain", "Snow showers"), 86: ("rain", "Heavy snow showers"),
    95: ("storm", "Thunderstorm"), 96: ("storm", "Thunderstorm, hail"), 99: ("storm", "Thunderstorm, heavy hail"),
}


def fetch(lat: float, lon: float, tz_name: str, days: int) -> Optional[dict]:
    key = (round(lat, 3), round(lon, 3), tz_name, days)
    hit = _cache.get(key)
    if hit and time.time() - hit[0] < CACHE_S:
        return hit[1]
    params = {
        "latitude": lat,
        "longitude": lon,
        "timezone": tz_name,
        "forecast_days": days + 1,
        "past_days": 1,
        "daily": "temperature_2m_max,temperature_2m_min,precipitation_probability_max,"
        "weather_code,relative_humidity_2m_mean",
        "hourly": "temperature_2m",
        "timeformat": "unixtime",
    }
    try:
        r = httpx.get(URL, params=params, timeout=10)
        r.raise_for_status()
        data = r.json()
    except Exception as e:  # network down etc. -> just skip the NWP part
        log.warning("open-meteo fetch failed: %s", e)
        return None
    _cache[key] = (time.time(), data)
    return data


def daily_by_offset(data: dict, today: date, sensor_hourly: dict[int, float]) -> dict[int, dict]:
    """Map {day_offset: {...}} with temperatures bias-corrected to the sensor."""
    # bias = sensor - model over overlapping past hours
    bias = 0.0
    hourly = data.get("hourly") or {}
    diffs = []
    now = time.time()
    for ts, t in zip(hourly.get("time", []), hourly.get("temperature_2m", [])):
        if t is None or ts > now:
            continue
        s = sensor_hourly.get(int(ts) - int(ts) % 3600)
        if s is not None:
            diffs.append(s - t)
    if len(diffs) >= 6:
        diffs = diffs[-24:]
        bias = max(-5.0, min(5.0, 0.5 * sum(diffs) / len(diffs)))

    out: dict[int, dict] = {}
    d = data.get("daily") or {}
    for i, ts in enumerate(d.get("time", [])):
        # daily timestamps are local midnight expressed as unix time
        local_date = datetime.fromtimestamp(ts + (data.get("utc_offset_seconds") or 0), timezone.utc).date()
        off = (local_date - today).days
        if off < 1:
            continue

        def g(name):
            arr = d.get(name) or []
            return arr[i] if i < len(arr) else None

        code = g("weather_code")
        cond, text = WMO.get(int(code), ("cloudy", "Unknown")) if code is not None else (None, None)
        pp = g("precipitation_probability_max")
        tmax, tmin = g("temperature_2m_max"), g("temperature_2m_min")
        out[off] = {
            "t_max": tmax + bias if tmax is not None else None,
            "t_min": tmin + bias if tmin is not None else None,
            "rain_prob": pp / 100.0 if pp is not None else None,
            "humidity": g("relative_humidity_2m_mean"),
            "condition": cond,
            "text": text,
            "bias": bias,
        }
    return out
