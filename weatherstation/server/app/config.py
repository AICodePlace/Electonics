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
    # Optional: blend in a numerical weather model (Open-Meteo, free, no key)
    latitude: float | None = field(default_factory=lambda: _float("LATITUDE"))
    longitude: float | None = field(default_factory=lambda: _float("LONGITUDE"))
    openmeteo_enabled: bool = field(default_factory=lambda: _bool("OPENMETEO_ENABLED", False))
    openmeteo_weight: float = field(default_factory=lambda: _float("OPENMETEO_WEIGHT") or 0.7)

    @property
    def use_openmeteo(self) -> bool:
        return self.openmeteo_enabled and self.latitude is not None and self.longitude is not None


settings = Settings()
