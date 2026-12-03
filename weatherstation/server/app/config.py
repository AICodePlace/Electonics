"""Runtime configuration (environment variables, see .env.example)."""
from __future__ import annotations

import os
from dataclasses import dataclass, field


def _bool(name: str, default: bool) -> bool:
    v = os.getenv(name)
    if v is None or v == "":
        return default
    return v.strip().lower() in ("1", "true", "yes", "on")


def _float(name: str) -> float | None:
    v = os.getenv(name)
    try:
        return float(v) if v not in (None, "") else None
    except ValueError:
        return None


@dataclass
class Settings:
    db_path: str = field(default_factory=lambda: os.getenv("DB_PATH", "data/weather.db"))
    device_api_keys: list[str] = field(
        default_factory=lambda: [k.strip() for k in os.getenv("DEVICE_API_KEYS", "").split(",") if k.strip()]
    )
    timezone: str = field(default_factory=lambda: os.getenv("TZ_NAME", os.getenv("TZ", "UTC")) or "UTC")
    northern: bool = field(default_factory=lambda: _bool("NORTHERN_HEMISPHERE", True))
    forecast_days: int = field(default_factory=lambda: max(1, min(7, int(os.getenv("FORECAST_DAYS", "5")))))
    retention_days: int = field(default_factory=lambda: int(os.getenv("RETENTION_DAYS", "730")))
    # Location: LATITUDE/LONGITUDE, or LOCATION="Athens" (geocoded once)
    latitude: float | None = field(default_factory=lambda: _float("LATITUDE"))
    longitude: float | None = field(default_factory=lambda: _float("LONGITUDE"))
    location: str = field(default_factory=lambda: os.getenv("LOCATION", "").strip())
    location_name: str = field(default_factory=lambda: os.getenv("LOCATION_NAME", "").strip())
    # Blend with the Open-Meteo numerical model (free, no key). Its weight grows
    # with lead time: local sensors win for tomorrow, the model for days 3-5+.
    openmeteo_enabled: bool = field(default_factory=lambda: _bool("OPENMETEO_ENABLED", True))
    openmeteo_weight_day1: float = field(default_factory=lambda: _float("OPENMETEO_WEIGHT_DAY1") or 0.55)
    openmeteo_weight_max: float = field(default_factory=lambda: _float("OPENMETEO_WEIGHT_MAX") or 0.9)

    def nwp_weight(self, day: int, ndays: int) -> float:
        if ndays <= 1:
            return self.openmeteo_weight_day1
        f = min(1.0, (day - 1) / max(1, min(ndays, 5) - 1))
        return self.openmeteo_weight_day1 + (self.openmeteo_weight_max - self.openmeteo_weight_day1) * f

    @property
    def use_openmeteo(self) -> bool:
        return self.openmeteo_enabled and (
            (self.latitude is not None and self.longitude is not None) or bool(self.location)
        )


settings = Settings()
