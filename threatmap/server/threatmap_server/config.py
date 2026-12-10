"""Settings, read from environment variables (all optional)."""
from __future__ import annotations

import os
from dataclasses import dataclass, field
from pathlib import Path


def _env(name: str, default: str = "") -> str:
    return os.environ.get(name, default).strip()


def _env_float(name: str, default: float) -> float:
    try:
        return float(_env(name, str(default)))
    except ValueError:
        return default


def _env_set(name: str) -> set[str]:
    return {x.strip() for x in _env(name).split(",") if x.strip()}


@dataclass
class Settings:
    host: str = field(default_factory=lambda: _env("TM_HOST", "0.0.0.0"))
    port: int = field(default_factory=lambda: int(_env_float("TM_PORT", 8080)))
    # Optional shared secret. When set, clients must send it (?token=… or Authorization: Bearer …).
    token: str = field(default_factory=lambda: _env("TM_TOKEN"))
    data_dir: Path = field(default_factory=lambda: Path(_env("TM_DATA_DIR", "./data")))
    # How many map events per second the server streams to each client.
    events_per_second: float = field(default_factory=lambda: _env_float("TM_EVENTS_PER_SECOND", 6.0))
    # Multiplies every feed's poll interval (e.g. 2 = poll half as often).
    poll_scale: float = field(default_factory=lambda: _env_float("TM_POLL_SCALE", 1.0))
    # Comma-separated feed ids to turn off, or to keep (if TM_FEEDS_ONLY is set).
    feeds_disabled: set[str] = field(default_factory=lambda: _env_set("TM_FEEDS_DISABLED"))
    feeds_only: set[str] = field(default_factory=lambda: _env_set("TM_FEEDS_ONLY"))
    # Path to a GeoLite2-City.mmdb / dbip-city-lite.mmdb. If empty, DB-IP City Lite is downloaded.
    geoip_db: str = field(default_factory=lambda: _env("TM_GEOIP_DB"))
    user_agent: str = field(default_factory=lambda: _env("TM_USER_AGENT", "ThreatMap-server/1.0 (threat feed aggregator)"))
    # Optional API keys for the feeds that need one.
    abuseipdb_key: str = field(default_factory=lambda: _env("ABUSEIPDB_KEY"))
    abusech_key: str = field(default_factory=lambda: _env("ABUSECH_AUTH_KEY"))
    otx_key: str = field(default_factory=lambda: _env("OTX_KEY"))

    def key_for(self, name: str) -> str:
        return {"ABUSEIPDB_KEY": self.abuseipdb_key, "ABUSECH_AUTH_KEY": self.abusech_key, "OTX_KEY": self.otx_key}.get(name, "")
