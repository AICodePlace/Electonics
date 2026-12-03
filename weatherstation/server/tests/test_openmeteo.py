import time
from datetime import datetime, timezone

from fastapi.testclient import TestClient

from app import forecast as fc
from app import openmeteo
from app.config import Settings
from app.main import create_app


def fake_data(now: int, days: int = 6) -> dict:
    today = datetime.fromtimestamp(now, timezone.utc).date()
    midnight = int(datetime(today.year, today.month, today.day, tzinfo=timezone.utc).timestamp())
    hours = list(range(midnight - 86400, midnight + days * 86400, 3600))
    n = days
    return {
        "utc_offset_seconds": 0,
        "current": {"apparent_temperature": 9.0, "weather_code": 2, "wind_speed_10m": 12.0,
                    "wind_direction_10m": 225, "wind_gusts_10m": 30.0, "is_day": 1},
        "hourly": {
            "time": hours,
            "temperature_2m": [10.0] * len(hours),
            "precipitation_probability": [40] * len(hours),
            "precipitation": [0.1] * len(hours),
            "weather_code": [61] * len(hours),
            "relative_humidity_2m": [80] * len(hours),
            "pressure_msl": [1008.0] * len(hours),
            "wind_speed_10m": [10.0] * len(hours),
            "is_day": [1] * len(hours),
        },
        "daily": {
            "time": [midnight + 86400 * i for i in range(n)],
            "temperature_2m_max": [14, 15, 16, 17, 18, 19][:n],
            "temperature_2m_min": [4, 5, 6, 7, 8, 9][:n],
            "precipitation_probability_max": [10, 80, 20, 0, 50, 30][:n],
            "precipitation_sum": [0, 6.5, 0.2, 0, 2, 1][:n],
            "weather_code": [0, 63, 2, 1, 95, 73][:n],
            "relative_humidity_2m_mean": [60, 90, 70, 65, 75, 80][:n],
            "wind_speed_10m_max": [10, 30, 15, 8, 40, 20][:n],
            "wind_direction_10m_dominant": [180, 200, 220, 240, 260, 280][:n],
            "uv_index_max": [2, 1, 3, 4, 1, 2][:n],
            "sunrise": [midnight + 86400 * i + 7 * 3600 for i in range(n)],
            "sunset": [midnight + 86400 * i + 17 * 3600 for i in range(n)],
        },
    }


def test_bias_daily_hourly():
    now = int(time.time())
    data = fake_data(now)
    hour = now - now % 3600
    sensor = {hour - k * 3600: 12.0 for k in range(1, 25)}  # sensor reads 2 degC warmer than the model
    bias = openmeteo.sensor_bias(data, sensor, now)
    assert bias == 1.0
    today = datetime.fromtimestamp(now, timezone.utc).date()
    d = openmeteo.daily_by_offset(data, today, bias)
    assert set(d) == {0, 1, 2, 3, 4, 5}
    assert d[1]["t_max"] == 16.0 and d[1]["condition"] == "rain" and d[1]["rain_prob"] == 0.8
    assert d[5]["icon"] == "snow" and d[4]["condition"] == "storm" and d[1]["pressure"] == 1008.0
    h = openmeteo.hourly_series(data, now, bias, 48)
    assert len(h) == 48 and h[0]["t"] == 11.0 and h[0]["icon"] == "rain"
    assert openmeteo.current(data, bias)["wind_speed"] == 12.0


def test_model_weight_grows_with_lead_time():
    cfg = Settings()
    w = [cfg.nwp_weight(d, 5) for d in range(1, 6)]
    assert w[0] == 0.55 and abs(w[-1] - 0.9) < 1e-9 and w == sorted(w)

    now = int(time.time()) // 3600 * 3600
    data = fake_data(now)
    today = datetime.fromtimestamp(now, timezone.utc).date()
    nwp = openmeteo.daily_by_offset(data, today, 0.0)
    hist = [fc.Hourly(now - k * 3600, 12.0, 70.0, 1010.0, 0.0) for k in range(72, 0, -1)]
    f = fc.physics_forecast(hist, now, 0, 12, 70, 1010, -1, True, 5)
    local = {d["day"]: d["t_max"] for d in f["days"]}
    out = fc.round_forecast(fc.blend(f, None, nwp, True, lambda d: cfg.nwp_weight(d, 5)))
    assert out["method"] == "physics+open-meteo"
    d1, d5 = out["days"][0], out["days"][4]
    assert d1["condition"] == "rain" and d1["rain_prob"] > 0.5 and d1["wind_max"] == 30
    # model weight: 0.55 for tomorrow (model 15), 0.9 for day 5 (model 19)
    assert abs(d1["t_max"] - (0.45 * local[1] + 0.55 * 15)) < 0.15
    assert abs(d5["t_max"] - (0.1 * local[5] + 0.9 * 19)) < 0.15
    assert d5["model_weight"] == 0.9


def test_endpoint_with_model(monkeypatch):
    now = int(time.time())
    monkeypatch.setattr(openmeteo, "fetch", lambda *a, **k: fake_data(now))
    cfg = Settings()
    cfg.db_path, cfg.device_api_keys = ":memory:", ["k"]
    cfg.latitude, cfg.longitude, cfg.location_name = 37.98, 23.72, "Home"
    c = TestClient(create_app(cfg))
    rows = [{"ts": now - k * 600, "temperature": 12, "humidity": 70, "pressure_sea": 1010 - k * 0.01}
            for k in range(0, 300)]
    assert c.post("/api/readings", json={"device_id": "esp", "readings": rows}, headers={"X-API-Key": "k"}).status_code == 200
    s = c.get("/api/devices/esp/forecast").json()["server"]
    assert s["method"].endswith("open-meteo") and s["hourly_source"] == "open-meteo"
    assert len(s["hourly"]) == 72 and s["location"]["name"] == "Home"
    assert s["now"]["model"]["wind_dir"] == 225
    assert s["today"]["sunrise"] and s["today"]["t_max"] >= 12
    assert all("icon" in d for d in s["days"])
    assert c.get("/api/config").json()["model_blend"] is True


def test_without_model_hourly_is_estimated():
    cfg = Settings()
    cfg.db_path, cfg.device_api_keys, cfg.openmeteo_enabled = ":memory:", ["k"], False
    c = TestClient(create_app(cfg))
    now = int(time.time())
    rows = [{"ts": now - k * 600, "temperature": 12, "humidity": 70, "pressure_sea": 1012} for k in range(200)]
    c.post("/api/readings", json={"device_id": "esp", "readings": rows}, headers={"X-API-Key": "k"})
    s = c.get("/api/devices/esp/forecast").json()["server"]
    assert s["method"] == "physics" and s["hourly_source"] == "estimated" and len(s["hourly"]) > 40


def test_fetch_failure_is_soft(monkeypatch):
    def boom(*a, **k):
        raise RuntimeError("offline")

    monkeypatch.setattr(openmeteo.httpx, "get", boom)
    openmeteo._cache.clear()
    assert openmeteo.fetch(1.0, 2.0, "UTC", 5) is None
