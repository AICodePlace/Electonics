"""Shared data types and the attack categories the app knows about."""
from __future__ import annotations

from dataclasses import dataclass

# id -> (label, description). The Android app has the same ids and picks colours for them.
CATEGORIES: dict[str, tuple[str, str]] = {
    "bruteforce": ("Brute force", "Password guessing against SSH, FTP, mail or web logins"),
    "scan": ("Scanning", "Port scans and probes seen by sensor networks"),
    "web": ("Web attack", "Attacks against web servers and web apps"),
    "botnet": ("Botnet C2", "Command-and-control servers that steer infected machines"),
    "malware": ("Malware", "Servers that host or spread malware"),
    "phishing": ("Phishing", "Sites that steal passwords or payment details"),
    "spam": ("Spam", "Mail and forum spam senders"),
    "voip": ("VoIP attack", "SIP scanning and toll fraud"),
    "compromised": ("Compromised host", "Machines known to be infected or hijacked"),
    "reputation": ("Bad reputation", "IPs reported by many users or listed by many blocklists"),
}


@dataclass(slots=True)
class Indicator:
    """One entry of a feed: a bad IP (or a host name still to be resolved)."""

    ip: str = ""
    host: str = ""
    port: int | None = None
    detail: str = ""
    category: str = ""  # overrides the feed's category when set

    def key(self) -> str:
        return self.ip or self.host


@dataclass(slots=True)
class GeoPoint:
    lat: float
    lon: float
    cc: str = ""
    country: str = ""
    city: str = ""

    def to_json(self) -> dict:
        return {"lat": round(self.lat, 4), "lon": round(self.lon, 4), "cc": self.cc, "country": self.country, "city": self.city}
