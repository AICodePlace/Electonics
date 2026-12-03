#!/usr/bin/env python3
"""Fake ESP: generates plausible weather and posts it to the server.

Useful to try the UI / forecasts before the hardware is ready.

    python tools/simulate_device.py --url http://localhost:8000 --key change-me-device-key --days 14
    python tools/simulate_device.py ... --live        # keep sending every 5 min
"""
from __future__ import annotations

import argparse
import json
import math
import random
import time
import urllib.request


def weather_at(ts: int, seed: int = 1) -> dict:
    rnd = random.Random(ts // 300 + seed)
    day = ts / 86400.0
    # synoptic systems: two superposed waves, 4.5 and 7 day periods
    p = 1013 + 9 * math.sin(2 * math.pi * day / 4.5) + 5 * math.sin(2 * math.pi * day / 7 + 1.3)
    dp = 9 * math.cos(2 * math.pi * day / 4.5) / 4.5 + 5 * math.cos(2 * math.pi * day / 7 + 1.3) / 7
    hour = (ts % 86400) / 3600.0
    sun = max(0.0, math.sin(math.pi * (hour - 6) / 12)) if 6 <= hour <= 18 else 0.0
    cloud = min(1.0, max(0.0, 0.5 - (p - 1013) / 20 - dp / 6))
    t = 12 + 0.3 * (p - 1013) * 0.2 + (7 - 4 * cloud) * math.sin(2 * math.pi * (hour - 9) / 24)
    h = min(98, max(25, 70 - 20 * math.sin(2 * math.pi * (hour - 9) / 24) * (1 - cloud) + 20 * cloud))
    lux = 60000 * sun * (1 - 0.8 * cloud)
    return {
        "ts": ts,
        "temperature": round(t + rnd.gauss(0, 0.2), 1),
        "humidity": round(h + rnd.gauss(0, 1), 1),
        "pressure": round(p - 11.9 + rnd.gauss(0, 0.1), 1),  # station at ~100 m
        "pressure_sea": round(p + rnd.gauss(0, 0.1), 1),
        "lux": round(max(0, lux + rnd.gauss(0, 200))),
    }


def post(url: str, key: str, device: str, readings: list[dict]) -> dict:
    body = json.dumps({"device_id": device, "readings": readings, "status": {"fw": "sim", "rssi": -60}}).encode()
    req = urllib.request.Request(
        url + "/api/readings", data=body, headers={"Content-Type": "application/json", "X-API-Key": key}
    )
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read())


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--url", default="http://localhost:8000")
    ap.add_argument("--key", default="change-me-device-key")
    ap.add_argument("--device", default="esp-sim")
    ap.add_argument("--days", type=float, default=7, help="history to backfill")
    ap.add_argument("--live", action="store_true")
    a = ap.parse_args()

    now = int(time.time()) // 300 * 300
    batch = []
    for ts in range(int(now - a.days * 86400), now + 1, 300):
        batch.append(weather_at(ts))
        if len(batch) == 500:
            post(a.url, a.key, a.device, batch)
            batch = []
    if batch:
        print(post(a.url, a.key, a.device, batch))
    while a.live:
        time.sleep(300)
        print(post(a.url, a.key, a.device, [weather_at(int(time.time()))]))


if __name__ == "__main__":
    main()
