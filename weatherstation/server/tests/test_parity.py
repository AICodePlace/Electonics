"""The server's Python port must match firmware/lib/forecast (C++).

Expected numbers come from `pio test -e native` (test_dump_fixture, PARITY line).
"""
import math

from app.forecast import Hourly, physics_forecast

NOW = 1764763200
CPP = "now=K d1=K,10.55,19.45,1007.52,0.383,85 d2=K,10.51,19.49,1007.90,0.378,72 " \
      "d3=K,10.46,19.54,1008.35,0.373,61 d4=K,10.43,19.57,1008.73,0.368,52 d5=K,10.40,19.60,1009.02,0.365,44"


def build(hours, p0, slope):
    out = []
    for i in range(hours):
        ts = NOW - (hours - i) * 3600
        hod = (ts // 3600) % 24
        k = max(i - hours + 1, -24)
        out.append(Hourly(ts, 15.0 + 5.0 * math.sin((hod - 9.0) / 24.0 * 2 * math.pi), 60.0,
                          p0 + slope * k, 20000.0 if 7 < hod < 17 else 0.0))
    return out


def test_matches_cpp():
    fc = physics_forecast(build(120, 1008, -0.12), NOW, 0, 15, 60, 1008, 18000, True, 5)
    parts = CPP.split()
    assert fc["now"]["zambretti"] == parts[0].split("=")[1]
    for d, part in zip(fc["days"], parts[1:]):
        letter, tmin, tmax, p, rain, conf = part.split("=")[1].split(",")
        assert d["zambretti"] == letter
        assert abs(d["t_min"] - float(tmin)) < 0.02
        assert abs(d["t_max"] - float(tmax)) < 0.02
        assert abs(d["pressure"] - float(p)) < 0.02
        assert abs(d["rain_prob"] - float(rain)) < 0.002
        assert d["confidence"] == int(conf)
