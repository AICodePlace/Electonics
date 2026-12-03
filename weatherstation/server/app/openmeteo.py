"""Numerical weather model input from Open-Meteo (free, no API key).

Used for the long range (days 2-5+) where local-sensor methods are weak, for
the hourly outlook, and for things the station cannot measure (wind, UV,
sunrise/sunset). Temperatures are bias-corrected against this station's own
sensor over the last 24 h (micro-climate, sensor placement).
"""
from __future__ import annotations

import logging
import threading
import time
from datetime import date, datetime, timezone
from typing import Optional

import httpx

log = logging.getLogger("openmeteo")
URL = "https://api.open-meteo.com/v1/forecast"
GEO_URL = "https://geocoding-api.open-meteo.com/v1/search"
CACHE_S = 3600          # refresh at most once per hour
STALE_OK_S = 12 * 3600  # serve the last good answer for up to 12 h if the API is down
_cache: dict[tuple, tuple[float, dict]] = {}
_geo_cache: dict[str, Optional[dict]] = {}
_lock = threading.Lock()

# WMO weather code -> (condition, icon, text)
WMO = {
    0: ("sunny", "sunny", "Clear sky"), 1: ("sunny", "sunny", "Mainly clear"),
    2: ("partly_cloudy", "partly_cloudy", "Partly cloudy"), 3: ("cloudy", "cloudy", "Overcast"),
    45: ("cloudy", "fog", "Fog"), 48: ("cloudy", "fog", "Freezing fog"),
    51: ("showers", "showers", "Light drizzle"), 53: ("showers", "showers", "Drizzle"),
    55: ("showers", "showers", "Heavy drizzle"), 56: ("showers", "showers", "Freezing drizzle"),
    57: ("showers", "showers", "Freezing drizzle"),
    61: ("rain", "rain", "Light rain"), 63: ("rain", "rain", "Rain"), 65: ("rain", "rain", "Heavy rain"),
    66: ("rain", "rain", "Freezing rain"), 67: ("rain", "rain", "Freezing rain"),
    71: ("rain", "snow", "Light snow"), 73: ("rain", "snow", "Snow"), 75: ("rain", "snow", "Heavy snow"),
    77: ("rain", "snow", "Snow grains"),
    80: ("showers", "showers", "Light showers"), 81: ("showers", "showers", "Showers"),
    82: ("rain", "rain", "Violent showers"), 85: ("rain", "snow", "Snow showers"),
    86: ("rain", "snow", "Heavy snow showers"),
    95: ("storm", "storm", "Thunderstorm"), 96: ("storm", "storm", "Thunderstorm with hail"),
    99: ("storm", "storm", "Thunderstorm with heavy hail"),
}


def describe(code) -> tuple[str, str, str]:
    if code is None:
        return ("cloudy", "cloudy", "Unknown")
    return WMO.get(int(code), ("cloudy", "cloudy", "Unknown"))


def geocode(name: str) -> Optional[dict]:
    """City name -> {lat, lon, name}. Cached for the process lifetime."""
    if name in _geo_cache:
        return _geo_cache[name]
    try:
        r = httpx.get(GEO_URL, params={"name": name, "count": 1}, timeout=10)
        r.raise_for_status()
        res = (r.json().get("results") or [None])[0]
    except Exception as e:
        log.warning("geocoding %r failed: %s", name, e)
        return None  # not cached: retry next time
    out = None
    if res:
        label = ", ".join(x for x in (res.get("name"), res.get("country")) if x)
        out = {"lat": res["latitude"], "lon": res["longitude"], "name": label}
    _geo_cache[name] = out
    return out


def fetch(lat: float, lon: float, tz_name: str, days: int) -> Optional[dict]:
    key = (round(lat, 3), round(lon, 3), tz_name, days)
    with _lock:
        hit = _cache.get(key)
        if hit and time.time() - hit[0] < CACHE_S:
            return hit[1]
    params = {
        "latitude": lat,
        "longitude": lon,
        "timezone": tz_name,
        "forecast_days": min(16, days + 1),
        "past_days": 1,
        "timeformat": "unixtime",
        "current": "temperature_2m,apparent_temperature,weather_code,wind_speed_10m,"
        "wind_direction_10m,wind_gusts_10m,is_day",
        "hourly": "temperature_2m,relative_humidity_2m,precipitation_probability,precipitation,"
        "weather_code,pressure_msl,wind_speed_10m,is_day",
        "daily": "temperature_2m_max,temperature_2m_min,precipitation_probability_max,precipitation_sum,"
        "weather_code,relative_humidity_2m_mean,wind_speed_10m_max,wind_direction_10m_dominant,"
        "uv_index_max,sunrise,sunset",
    }
    try:
        r = httpx.get(URL, params=params, timeout=10)
        r.raise_for_status()
        data = r.json()
        if data.get("error"):
            raise RuntimeError(data.get("reason"))
    except Exception as e:  # network down, rate limited ... -> stale copy or nothing
        log.warning("open-meteo fetch failed: %s", e)
        if hit and time.time() - hit[0] < STALE_OK_S:
            return hit[1]
        return None
    with _lock:
        _cache[key] = (time.time(), data)
    return data


def sensor_bias(data: dict, sensor_hourly: dict[int, float], now: Optional[float] = None) -> float:
    """Half of the mean (sensor - model) temperature difference over the last 24 h, clamped to +-5."""
    now = now or time.time()
    hourly = data.get("hourly") or {}
    diffs = []
    for ts, t in zip(hourly.get("time", []), hourly.get("temperature_2m", [])):
        if t is None or ts > now:
            continue
        s = sensor_hourly.get(int(ts) - int(ts) % 3600)
        if s is not None:
            diffs.append(s - t)
    if len(diffs) < 6:
        return 0.0
    diffs = diffs[-24:]
    return max(-5.0, min(5.0, 0.5 * sum(diffs) / len(diffs)))


def _local(ts: int, data: dict) -> datetime:
    return datetime.fromtimestamp(ts + (data.get("utc_offset_seconds") or 0), timezone.utc)


def daily_by_offset(data: dict, today: date, bias: float) -> dict[int, dict]:
    """{day_offset: {...}} for today (0) and the following days, temperatures bias-corrected."""
    out: dict[int, dict] = {}
    d = data.get("daily") or {}
    hourly = data.get("hourly") or {}
    noon_p = {}
    for ts, p in zip(hourly.get("time", []), hourly.get("pressure_msl", [])):
        local = _local(ts, data)
        if local.hour == 12 and p is not None:
            noon_p[local.date()] = p

    for i, ts in enumerate(d.get("time", [])):
        day = _local(ts, data).date()
        off = (day - today).days
        if off < 0:
            continue

        def g(name):
            arr = d.get(name) or []
            return arr[i] if i < len(arr) else None

        cond, icon, text = describe(g("weather_code"))
        pp = g("precipitation_probability_max")
        tmax, tmin = g("temperature_2m_max"), g("temperature_2m_min")
        out[off] = {
            "t_max": tmax + bias if tmax is not None else None,
            "t_min": tmin + bias if tmin is not None else None,
            "rain_prob": pp / 100.0 if pp is not None else None,
            "precip_mm": g("precipitation_sum"),
            "humidity": g("relative_humidity_2m_mean"),
            "pressure": noon_p.get(day),
            "wind_max": g("wind_speed_10m_max"),
            "wind_dir": g("wind_direction_10m_dominant"),
            "uv": g("uv_index_max"),
            "sunrise": g("sunrise"),
            "sunset": g("sunset"),
            "condition": cond,
            "icon": icon,
            "text": text,
            "bias": bias,
        }
    return out


def hourly_series(data: dict, now: int, bias: float, hours: int = 72) -> list[dict]:
    h = data.get("hourly") or {}
    out = []
    start = now - now % 3600
    keys = ("temperature_2m", "precipitation_probability", "precipitation", "weather_code",
            "relative_humidity_2m", "wind_speed_10m", "is_day")
    cols = [h.get(k) or [] for k in keys]
    for i, ts in enumerate(h.get("time", [])):
        if ts < start or ts >= start + hours * 3600:
            continue
        t, pp, pr, code, rh, ws, day = (c[i] if i < len(c) else None for c in cols)
        cond, icon, text = describe(code)
        out.append({
            "ts": ts,
            "t": None if t is None else round(t + bias, 1),
            "rain_prob": None if pp is None else pp / 100.0,
            "precip_mm": pr,
            "humidity": rh,
            "wind": ws,
            "is_day": bool(day) if day is not None else None,
            "condition": cond,
            "icon": icon,
            "text": text,
        })
    return out


def current(data: dict, bias: float) -> Optional[dict]:
    c = data.get("current")
    if not c:
        return None
    cond, icon, text = describe(c.get("weather_code"))
    at = c.get("apparent_temperature")
    return {
        "apparent_temperature": None if at is None else round(at + bias, 1),
        "wind_speed": c.get("wind_speed_10m"),
        "wind_gusts": c.get("wind_gusts_10m"),
        "wind_dir": c.get("wind_direction_10m"),
        "is_day": bool(c.get("is_day")) if c.get("is_day") is not None else None,
        "condition": cond,
        "icon": icon,
        "text": text,
    }
