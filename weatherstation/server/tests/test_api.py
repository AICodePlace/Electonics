import sys
import time
from pathlib import Path

from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from simulate_device import weather_at  # noqa: E402

from app.config import Settings  # noqa: E402
from app.main import create_app  # noqa: E402

KEY = "test-key"


def client(**kw):
    cfg = Settings()
    cfg.db_path = ":memory:"
    cfg.device_api_keys = [KEY]
    for k, v in kw.items():
        setattr(cfg, k, v)
    return TestClient(create_app(cfg))


def backfill(c, days, device="esp-1"):
    now = int(time.time()) // 300 * 300
    rows = [weather_at(ts) for ts in range(now - int(days * 86400), now + 1, 300)]
    for i in range(0, len(rows), 500):
        r = c.post("/api/readings", json={"device_id": device, "readings": rows[i:i + 500]},
                   headers={"X-API-Key": KEY})
        assert r.status_code == 200, r.text


def test_auth_required():
    c = client()
    body = {"device_id": "esp-1", "readings": [{"temperature": 20}]}
    assert c.post("/api/readings", json=body).status_code == 401
    assert c.post("/api/readings", json=body, headers={"X-API-Key": "nope"}).status_code == 401
    r = c.post("/api/readings", json=body, headers={"X-API-Key": KEY})
    assert r.status_code == 200 and r.json()["stored"] == 1 and r.json()["server_time"] > 0


def test_invalid_values_dropped_and_ids_validated():
    c = client()
    h = {"X-API-Key": KEY}
    r = c.post("/api/readings", json={"device_id": "esp-1", "readings": [{"temperature": 999, "humidity": 50}]}, headers=h)
    assert r.status_code == 200
    latest = c.get("/api/devices/esp-1/latest").json()
    assert latest["temperature"] is None and latest["humidity"] == 50
    bad = c.post("/api/readings", json={"device_id": "../etc", "readings": [{"temperature": 1}]}, headers=h)
    assert bad.status_code == 422
    assert c.get("/api/devices/unknown/forecast").status_code == 404


def test_history_and_forecast_flow():
    c = client()
    backfill(c, 3)
    devs = c.get("/api/devices").json()
    assert devs[0]["id"] == "esp-1" and devs[0]["latest"]["temperature"] is not None
    raw = c.get("/api/devices/esp-1/readings?hours=24").json()
    assert raw["bucket"] == "raw" and len(raw["rows"]) > 250
    hourly = c.get("/api/devices/esp-1/readings?hours=72&bucket=hour").json()
    assert 70 <= len(hourly["rows"]) <= 74
    daily = c.get("/api/devices/esp-1/readings?hours=72&bucket=day").json()
    assert 3 <= len(daily["rows"]) <= 5 and "t_max" in daily["rows"][0]
    compact = c.get("/api/devices/esp-1/hourly?hours=48").json()
    assert len(compact["ts"]) == len(compact["p"]) == 48

    # device-side forecast is stored and returned next to the server one
    dev_fc = {"source": "device", "now": {"text": "Fine"}, "days": [{"day": 1, "t_min": 5, "t_max": 15}]}
    c.post("/api/readings", json={"device_id": "esp-1", "readings": [weather_at(int(time.time()))],
                                  "forecast": dev_fc}, headers={"X-API-Key": KEY})
    fc = c.get("/api/devices/esp-1/forecast").json()
    assert fc["device"]["days"][0]["t_max"] == 15 and "date" in fc["device"]["days"][0]
    s = fc["server"]
    assert s["method"] == "physics" and len(s["days"]) == 5
    for d in s["days"]:
        assert d["t_min"] <= d["t_max"]
        assert 0 <= d["rain_prob"] <= 1 and 0 <= d["confidence"] <= 100
        assert d["condition"] in {"sunny", "partly_cloudy", "cloudy", "showers", "rain", "storm"}


def test_analog_kicks_in_with_long_history():
    c = client()
    backfill(c, 21)
    s = c.get("/api/devices/esp-1/forecast?days=3").json()["server"]
    assert s["method"] == "physics+analog"
    assert len(s["days"]) == 3 and "analog" in s["days"][0]["sources"]


def test_ui_served():
    c = client()
    assert "Weather station" in c.get("/").text
    assert c.get("/static/app.js").status_code == 200
