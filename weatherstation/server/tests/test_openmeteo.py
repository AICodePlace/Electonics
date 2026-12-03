import time
from datetime import date, datetime, timezone

from app import forecast as fc
from app import openmeteo


def test_bias_corrected_daily_and_blend():
    now = int(time.time()) // 3600 * 3600
    today = datetime.fromtimestamp(now, timezone.utc).date()
    midnight = int(datetime(today.year, today.month, today.day, tzinfo=timezone.utc).timestamp())
    data = {
        "utc_offset_seconds": 0,
        "hourly": {"time": [now - k * 3600 for k in range(24, 0, -1)], "temperature_2m": [10.0] * 24},
        "daily": {
            "time": [midnight + 86400 * i for i in range(4)],
            "temperature_2m_max": [15, 16, 17, 18],
            "temperature_2m_min": [5, 6, 7, 8],
            "precipitation_probability_max": [10, 80, 20, 0],
            "weather_code": [0, 63, 2, 1],
            "relative_humidity_2m_mean": [60, 90, 70, 65],
        },
    }
    sensor = {now - k * 3600: 12.0 for k in range(24, 0, -1)}  # sensor reads 2 degC warmer
    d = openmeteo.daily_by_offset(data, today, sensor)
    assert set(d) == {1, 2, 3}
    assert d[1]["bias"] == 1.0  # half of the 2 degC difference
    assert d[1]["t_max"] == 17.0 and d[1]["condition"] == "rain" and d[1]["rain_prob"] == 0.8

    hist = [fc.Hourly(now - k * 3600, 12.0, 70.0, 1010.0, 0.0) for k in range(72, 0, -1)]
    f = fc.physics_forecast(hist, now, 0, 12, 70, 1010, -1, True, 3)
    out = fc.round_forecast(fc.blend(f, None, d, True, 0.7))
    assert out["method"] == "physics+open-meteo"
    assert out["days"][0]["condition"] == "rain"
    assert out["days"][0]["rain_prob"] > 0.6
    assert "open-meteo" in out["days"][0]["sources"]


def test_fetch_failure_is_soft(monkeypatch):
    def boom(*a, **k):
        raise RuntimeError("offline")

    monkeypatch.setattr(openmeteo.httpx, "get", boom)
    openmeteo._cache.clear()
    assert openmeteo.fetch(1.0, 2.0, "UTC", 5) is None
