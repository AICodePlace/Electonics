"""Settings, all from environment variables (see docs/DEPLOY.md)."""
from __future__ import annotations

import os
from dataclasses import dataclass, field


def _bool(name: str, default: bool = False) -> bool:
    return os.environ.get(name, "1" if default else "0").lower() in ("1", "true", "yes", "on")


@dataclass
class Settings:
    # The currency's name and symbol: change them here (and nowhere else) to rename it.
    name: str = field(default_factory=lambda: os.environ.get("DC_NAME", "DarkCoin"))
    symbol: str = field(default_factory=lambda: os.environ.get("DC_SYMBOL", "DC"))
    # The public address of this site, used in links, redirects and Stripe return pages.
    base_url: str = field(default_factory=lambda: os.environ.get("DC_BASE_URL", "http://localhost:8000").rstrip("/"))
    db_path: str = field(default_factory=lambda: os.environ.get("DC_DB", "darkcoin.db"))
    stripe_secret_key: str = field(default_factory=lambda: os.environ.get("STRIPE_SECRET_KEY", ""))
    stripe_webhook_secret: str = field(default_factory=lambda: os.environ.get("STRIPE_WEBHOOK_SECRET", ""))
    # Development: a "test top-up" button when Stripe is not configured, cookies over plain http,
    # and webhooks to local addresses (for the sample shops on localhost). Never on a public server.
    dev: bool = field(default_factory=lambda: _bool("DC_DEV"))
    topup_min_cents: int = field(default_factory=lambda: int(os.environ.get("DC_TOPUP_MIN", "100")))
    topup_max_cents: int = field(default_factory=lambda: int(os.environ.get("DC_TOPUP_MAX", "100000")))
    payment_max_cents: int = field(default_factory=lambda: int(os.environ.get("DC_PAYMENT_MAX", "1000000")))
    payment_ttl_minutes: int = 30
    session_days: int = 14
    # Background redelivery of merchant webhooks (off in tests, which call deliver_due() themselves).
    webhook_worker: bool = True

    @property
    def stripe_enabled(self) -> bool:
        return bool(self.stripe_secret_key)

    @property
    def secure_cookies(self) -> bool:
        return self.base_url.startswith("https://")
