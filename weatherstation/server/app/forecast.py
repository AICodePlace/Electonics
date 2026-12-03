"""Forecasting.

1. `physics_forecast` -- a Python port of firmware/lib/forecast/forecast.cpp
   (Zambretti + damped pressure projection + diurnal temperature model).
   Keep it in sync with the C++ version; tests/test_parity.py checks it.
2. `analog_adjust` -- once the server holds >= ANALOG_MIN_DAYS of history it
   looks for past moments that resembled "now" (pressure, tendencies,
   humidity, temperature) and nudges the forecast toward what actually
   happened after them. The station learns its own local climate over time.
3. Optional blend with the Open-Meteo numerical model (see openmeteo.py),
   bias-corrected to this station's sensors.
"""
from __future__ import annotations

import math
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from typing import Optional, Sequence

P_CLIM = 1013.25
TAU_TREND_H = 18.0
TAU_REVERT_H = 72.0
TREND3_THRESHOLD = 1.6
DAY_TREND_THRESHOLD = 2.0
RAIN_CLIM = 0.30
DRIFT_DAMP = 0.6

Z_FALLING = "ABDHORUXZ"
Z_STEADY = "ABEKNPSWXZ"
Z_RISING = "ABCFGIJLMQTYZ"
LETTER_COND = "sspppppccpcccchhchrrrrrrtt"
COND_NAMES = ["sunny", "partly_cloudy", "cloudy", "showers", "rain", "storm"]
_COND_CODE = {"s": 0, "p": 1, "c": 2, "h": 3, "r": 4, "t": 5}

Z_TEXT = [
    "Settled fine", "Fine weather", "Becoming fine", "Fine, becoming less settled",
    "Fine, possible showers", "Fairly fine, improving", "Fairly fine, possible showers early",
    "Fairly fine, showery later", "Showery early, improving", "Changeable, mending",
    "Fairly fine, showers likely", "Rather unsettled, clearing later", "Unsettled, probably improving",
    "Showery, bright intervals", "Showery, becoming less settled", "Changeable, some rain",
    "Unsettled, short fine intervals", "Unsettled, rain later", "Unsettled, some rain",
    "Mostly very unsettled", "Occasional rain, worse later", "Rain at times, very unsettled",
    "Rain at frequent intervals", "Rain, very unsettled", "Stormy, may improve", "Stormy, much rain",
]


@dataclass
class Hourly:
    ts: int  # UTC hour start
    t: Optional[float]
    h: Optional[float]
    p: Optional[float]  # sea-level hPa
    lux: Optional[float]


def _ok(v) -> bool:
    return v is not None and not (isinstance(v, float) and math.isnan(v))


def clamp(v: float, lo: float, hi: float) -> float:
    return lo if v < lo else hi if v > hi else v


def local_day(ts: int, tz: int) -> int:
    return (ts + tz) // 86400


def local_hour(ts: int, tz: int) -> float:
    return ((ts + tz) % 86400) / 3600.0


def month_of_day(day: int) -> int:
    return (datetime(1970, 1, 1, tzinfo=timezone.utc) + timedelta(days=day)).month


def zambretti_index(p: float, trend: int, month: int, northern: bool) -> int:
    summer = (4 <= month <= 9) if northern else (month <= 3 or month >= 10)
    if trend < 0:
        z, lo, hi = 127.0 - 0.12 * p + (0 if summer else 1.0), 1, 9
    elif trend > 0:
        z, lo, hi = 185.0 - 0.16 * p - (1.0 if summer else 0), 20, 32
    else:
        z, lo, hi = 144.0 - 0.13 * p, 10, 19
    return int(clamp(math.floor(z + 0.5), lo, hi))


def zambretti_letter(p: float, trend: int, month: int, northern: bool) -> str:
    z = zambretti_index(p, trend, month, northern)
    if z <= 9:
        return Z_FALLING[z - 1]
    if z <= 19:
        return Z_STEADY[z - 10]
    return Z_RISING[z - 20]


def letter_cond(letter: str) -> int:
    return _COND_CODE[LETTER_COND[ord(letter) - 65]]


def trend_name(t: int) -> str:
    return "rising" if t > 0 else "falling" if t < 0 else "steady"


def sea_level_pressure(station_hpa: float, altitude_m: float) -> float:
    return station_hpa / math.pow(1.0 - altitude_m / 44330.0, 5.255)


def _pressure_at(hist: Sequence[Hourly], now_ts: int, hours_ago: float) -> Optional[float]:
    target = now_ts - hours_ago * 3600.0
    best, best_d = None, 1.5 * 3600 + 1
    for s in hist:
        d = abs(s.ts + 1800.0 - target)
        if d < best_d and _ok(s.p):
            best_d, best = d, s.p
    return best


def classify_day(p: float, prev_p: float, month: int, northern: bool, h_mean: float, conf: float):
    delta = p - prev_p
    dt = 1 if delta >= DAY_TREND_THRESHOLD else -1 if delta <= -DAY_TREND_THRESHOLD else 0
    letter = zambretti_letter(p, dt, month, northern)
    rank = (ord(letter) - 65) / 25.0
    rain = clamp(0.05 + 0.9 * rank + (h_mean - 65.0) / 100.0 * 0.4, 0.02, 0.98)
    rain = RAIN_CLIM + (rain - RAIN_CLIM) * (0.5 + 0.5 * conf)
    c = letter_cond(letter)
    if rain >= 0.6 and c <= 2:
        c = 3
    if rain < 0.2 and c in (3, 4):
        c = 2
    return letter, c, rain


def day_temps(b_min: float, b_max: float, drift: float, p: float, cond: int, rain: float):
    wet = cond >= 3
    range_f = clamp(1.0 + (p - 1013.0) / 50.0, 0.6, 1.3)
    if wet:
        range_f *= 0.8
    mid = (b_max + b_min) * 0.5 + drift
    half = (b_max - b_min) * 0.5 * range_f
    return mid - half, mid + half - (1.5 * rain if wet else 0.0)


def physics_forecast(
    hist: Sequence[Hourly],
    now_ts: int,
    tz: int,
    t_now: Optional[float],
    h_now: Optional[float],
    p_now: Optional[float],
    lux_now: Optional[float],
    northern: bool = True,
    days: int = 5,
) -> Optional[dict]:
    days = int(clamp(days, 1, 7))
    if not _ok(p_now) and hist:
        p_now = hist[-1].p
    if not _ok(p_now):
        return None

    hist_hours = sum(1 for s in hist if _ok(s.t) or _ok(s.p))
    ps = [s.p for s in hist if _ok(s.p)]
    p3 = _pressure_at(hist, now_ts, 3)
    p24 = _pressure_at(hist, now_ts, 24)
    trend3 = p_now - p3 if p3 is not None else None
    trend24 = p_now - p24 if p24 is not None else None
    if trend3 is not None and trend24 is not None:
        rate = 0.4 * trend3 / 3.0 + 0.6 * trend24 / 24.0
    elif trend3 is not None:
        rate = 0.5 * trend3 / 3.0
    elif trend24 is not None:
        rate = trend24 / 24.0
    else:
        rate = 0.0
    p_mean = 0.5 * (sum(ps) / len(ps)) + 0.5 * P_CLIM if hist_hours >= 48 and ps else P_CLIM

    today = local_day(now_ts, tz)
    month = month_of_day(today)

    t3 = trend3 if trend3 is not None else rate * 3.0
    tr = 1 if t3 >= TREND3_THRESHOLD else -1 if t3 <= -TREND3_THRESHOLD else 0
    letter = zambretti_letter(p_now, tr, month, northern)

    hour_now = local_hour(now_ts, tz)
    sky = "unknown"
    if lux_now is not None and lux_now >= 0:
        ref = max([s.lux for s in hist if _ok(s.lux) and s.ts + 72 * 3600 >= now_ts] or [0])
        if hour_now < 6 or hour_now >= 20:
            sky = "night"
        elif 10 <= hour_now < 16 and ref > 1000:
            r = lux_now / ref
            sky = "clear" if r > 0.6 else "partly_cloudy" if r > 0.25 else "overcast"

    hs = [s.h for s in hist if s.ts + 24 * 3600 >= now_ts and _ok(s.h)]
    h_mean = sum(hs) / len(hs) if hs else (h_now if _ok(h_now) else 65.0)

    # complete local days among the 8 before today
    per_day: dict[int, list[float]] = {}
    recent: list[float] = []
    for s in hist:
        if not _ok(s.t):
            continue
        if s.ts + 24 * 3600 >= now_ts:
            recent.append(s.t)
        k = local_day(s.ts, tz) - (today - 8)
        if 0 <= k < 8:
            per_day.setdefault(k, []).append(s.t)
    complete = [(k, min(v), max(v), sum(v) / len(v)) for k, v in sorted(per_day.items()) if len(v) >= 18]

    slope = 0.0
    if complete:
        use = complete[-3:]
        w = list(range(1, len(use) + 1))
        b_min = sum(wi * c[1] for wi, c in zip(w, use)) / sum(w)
        b_max = sum(wi * c[2] for wi, c in zip(w, use)) / sum(w)
        if len(complete) >= 2:
            sel = complete[-5:]
            mx = sum(c[0] for c in sel) / len(sel)
            my = sum(c[3] for c in sel) / len(sel)
            sxx = sum((c[0] - mx) ** 2 for c in sel)
            sxy = sum((c[0] - mx) * (c[3] - my) for c in sel)
            slope = clamp(sxy / sxx, -3.0, 3.0) if sxx > 0 else 0.0
    elif len(recent) >= 6:
        b_min, b_max = min(recent), max(recent)
        if b_max - b_min < 6.0:
            mid = sum(recent) / len(recent)
            b_min, b_max = mid - 3.0, mid + 3.0
    else:
        t0 = t_now if _ok(t_now) else 15.0
        b_min, b_max = t0 - 4.0, t0 + 4.0

    base_conf = 0.35 + 0.5 * clamp(hist_hours / 72.0, 0, 1)
    hours_to_midnight = 24.0 - hour_now
    prev_p = p_now
    drift = 0.0
    out_days = []
    for d in range(1, days + 1):
        h = hours_to_midnight + 12.0 + 24.0 * (d - 1)
        p = p_mean + (p_now - p_mean) * math.exp(-h / TAU_REVERT_H) + rate * TAU_TREND_H * (
            1.0 - math.exp(-h / TAU_TREND_H)
        )
        p = clamp(p, 950.0, 1050.0)
        conf = base_conf * 0.85 ** (d - 1)
        dletter, c, rain = classify_day(p, prev_p, month_of_day(today + d), northern, h_mean, conf)
        drift += slope * DRIFT_DAMP**d
        t_min, t_max = day_temps(b_min, b_max, drift, p, c, rain)
        out_days.append(
            {
                "day": d,
                "t_min": t_min,
                "t_max": t_max,
                "humidity": clamp(h_mean + (rain - RAIN_CLIM) * 30.0, 15.0, 100.0),
                "pressure": p,
                "rain_prob": rain,
                "condition": COND_NAMES[c],
                "zambretti": dletter,
                "text": Z_TEXT[ord(dletter) - 65],
                "confidence": int(conf * 100.0 + 0.5),
                "_drift": drift,
            }
        )
        prev_p = p

    return {
        "history_hours": hist_hours,
        "now": {
            "pressure": p_now,
            "trend_3h": trend3,
            "trend": trend_name(tr),
            "zambretti": letter,
            "text": Z_TEXT[ord(letter) - 65],
            "condition": COND_NAMES[letter_cond(letter)],
            "sky": sky,
        },
        "days": out_days,
        "_base": {"t_min": b_min, "t_max": b_max, "h_mean": h_mean, "p_now": p_now, "month": month, "today": today},
    }


# ---------------------------------------------------------------------------
# Analog ensemble ("learn from your own history")
# ---------------------------------------------------------------------------
ANALOG_MIN_DAYS = 10
ANALOG_K = 15


def analog_adjust(fc: dict, hist: Sequence[Hourly], now_ts: int, tz: int, northern: bool) -> Optional[dict]:
    """Return per-day analog estimates {day: {t_min,t_max,humidity,dp}} or None."""
    by_ts = {s.ts: s for s in hist}
    if not hist:
        return None
    span_days = (hist[-1].ts - hist[0].ts) / 86400
    if span_days < ANALOG_MIN_DAYS:
        return None
    ndays = len(fc["days"])

    def at(ts):
        return by_ts.get(ts - ts % 3600)

    def daily(day_idx):
        start = day_idx * 86400 - tz
        vals = [by_ts[t] for t in range(start, start + 86400, 3600) if t in by_ts]
        ts_ = [v.t for v in vals if _ok(v.t)]
        hs_ = [v.h for v in vals if _ok(v.h)]
        noon = by_ts.get(start + 12 * 3600)
        if len(ts_) < 18:
            return None
        return {
            "t_min": min(ts_),
            "t_max": max(ts_),
            "h": sum(hs_) / len(hs_) if hs_ else None,
            "p": noon.p if noon and _ok(noon.p) else None,
        }

    def features(ts):
        s0, s3, s24 = at(ts - 3600), at(ts - 4 * 3600), at(ts - 25 * 3600)
        if not (s0 and s3 and s24 and _ok(s0.p) and _ok(s3.p) and _ok(s24.p) and _ok(s0.t)):
            return None
        hs = [x.h for x in (at(ts - k * 3600) for k in range(1, 25)) if x and _ok(x.h)]
        return (s0.p, s0.p - s3.p, s0.p - s24.p, sum(hs) / len(hs) if hs else 65.0, s0.t)

    now_hour = now_ts - now_ts % 3600
    f_now = features(now_hour)
    if f_now is None:
        return None
    base = fc["_base"]
    scale = (4.0, 1.0, 3.0, 15.0, 4.0)

    cands = []
    t = now_hour - (ndays + 1) * 86400
    t -= (t - now_hour) % 86400  # same local hour as now
    while t > hist[0].ts + 2 * 86400:
        f = features(t)
        if f:
            dist = sum(abs(a - b) / s for a, b, s in zip(f, f_now, scale))
            cands.append((dist, t, f))
        t -= 86400
    if len(cands) < 5:
        return None
    cands.sort()
    chosen = cands[:ANALOG_K]

    result = {}
    for d in range(1, ndays + 1):
        acc = {"t_min": [], "t_max": [], "humidity": [], "dp": [], "w": []}
        for dist, ts, f in chosen:
            ref = daily(local_day(ts, tz) - 1)
            out = daily(local_day(ts, tz) + d)
            if not (ref and out):
                continue
            w = 1.0 / (0.5 + dist)
            acc["t_min"].append(out["t_min"] - ref["t_min"])
            acc["t_max"].append(out["t_max"] - ref["t_max"])
            acc["humidity"].append(out["h"] if out["h"] is not None else base["h_mean"])
            acc["dp"].append(out["p"] - f[0] if out["p"] is not None else 0.0)
            acc["w"].append(w)
        if len(acc["w"]) < 3:
            continue
        ws = sum(acc["w"])
        avg = {k: sum(v * w for v, w in zip(acc[k], acc["w"])) / ws for k in ("t_min", "t_max", "humidity", "dp")}
        mean_dist = sum(c[0] for c in chosen) / len(chosen)
        result[d] = {
            "t_min": base["t_min"] + avg["t_min"],
            "t_max": base["t_max"] + avg["t_max"],
            "humidity": avg["humidity"],
            "pressure": base["p_now"] + avg["dp"],
            "n": len(acc["w"]),
            "quality": clamp(1.0 / (1.0 + mean_dist), 0, 1),
        }
    return result or None


def blend(fc: dict, analog: Optional[dict], nwp: Optional[dict], northern: bool, nwp_weight=0.7) -> dict:
    """Merge physics + analog (+ numerical model) into the final per-day forecast.

    `nwp_weight` is a number or a function day -> weight (lead-time dependent).
    """
    weight = nwp_weight if callable(nwp_weight) else (lambda d: nwp_weight)
    base = fc["_base"]
    methods = ["physics"]
    if analog:
        methods.append("analog")
    if nwp:
        methods.append("open-meteo")
    prev_p = base["p_now"]
    for day in fc["days"]:
        d = day["day"]
        day["icon"] = day["condition"]
        sources = {"local": {k: day[k] for k in ("t_min", "t_max", "rain_prob", "pressure", "condition")}}
        a = analog.get(d) if analog else None
        if a:
            w = clamp(0.25 + 0.5 * a["quality"] * min(1.0, a["n"] / 10), 0, 0.6)
            for k in ("t_min", "t_max", "humidity", "pressure"):
                day[k] = (1 - w) * day[k] + w * a[k]
            letter, c, rain = classify_day(
                day["pressure"], prev_p, month_of_day(base["today"] + d), northern, day["humidity"], day["confidence"] / 100
            )
            day.update(zambretti=letter, text=Z_TEXT[ord(letter) - 65], condition=COND_NAMES[c], rain_prob=rain,
                       icon=COND_NAMES[c])
            day["confidence"] = int(min(95, day["confidence"] + 10 * w))
            sources["analog"] = {k: a[k] for k in ("t_min", "t_max", "humidity", "pressure", "n")}
        n = nwp.get(d) if nwp else None
        if n:
            w = clamp(weight(d), 0, 1)
            for k in ("t_min", "t_max", "humidity", "rain_prob", "pressure"):
                if n.get(k) is not None:
                    day[k] = (1 - w) * day[k] + w * n[k]
            if day["t_min"] > day["t_max"]:
                day["t_min"], day["t_max"] = day["t_max"], day["t_min"]
            if n.get("condition") and w >= 0.5:
                day.update(condition=n["condition"], icon=n.get("icon") or n["condition"], text=n.get("text") or day["text"])
            for k in ("precip_mm", "wind_max", "wind_dir", "uv", "sunrise", "sunset"):
                if n.get(k) is not None:
                    day[k] = n[k]
            day["confidence"] = int(max(day["confidence"], 92 - 7 * (d - 1)))
            day["model_weight"] = round(w, 2)
            sources["open-meteo"] = {k: n.get(k) for k in ("t_min", "t_max", "rain_prob", "condition")}
        day["sources"] = sources
        prev_p = day["pressure"]
    fc["method"] = "+".join(methods)
    return fc


def round_forecast(fc: dict) -> dict:
    fc.pop("_base", None)
    n = fc["now"]
    n["pressure"] = round(n["pressure"], 1)
    n["trend_3h"] = None if n["trend_3h"] is None else round(n["trend_3h"], 1)
    for d in fc["days"]:
        d.pop("_drift", None)
        for k in ("t_min", "t_max", "pressure"):
            d[k] = round(d[k], 1)
        d["humidity"] = round(d["humidity"])
        d["rain_prob"] = round(d["rain_prob"], 2)
        for k in ("precip_mm", "wind_max", "uv"):
            if isinstance(d.get(k), float):
                d[k] = round(d[k], 1)
        for src in d.get("sources", {}).values():
            for k, v in list(src.items()):
                if isinstance(v, float):
                    src[k] = round(v, 2 if k == "rain_prob" else 1)
    return fc
