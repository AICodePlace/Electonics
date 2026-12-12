"""IP geolocation with a local .mmdb database, and the list of estimated targets.

By default the free DB-IP "IP to City Lite" database (CC BY 4.0, https://db-ip.com) is downloaded
once a month. A MaxMind GeoLite2-City.mmdb works too: point TM_GEOIP_DB at it.
"""
from __future__ import annotations

import datetime as dt
import gzip
import ipaddress
import logging
import random
import shutil
import time
from pathlib import Path

import httpx
import maxminddb

from .models import GeoPoint

log = logging.getLogger("threatmap.geo")

DBIP_URL = "https://download.db-ip.com/free/dbip-city-lite-{ym}.mmdb.gz"
MAX_AGE_DAYS = 35


def is_public_ip(value: str) -> bool:
    try:
        return ipaddress.ip_address(value).is_global
    except ValueError:
        return False


class GeoIP:
    def __init__(self, path: Path | None = None):
        self._reader: maxminddb.Reader | None = None
        self.path: Path | None = None
        self.source = ""
        if path:
            self.open(path)

    @property
    def ready(self) -> bool:
        return self._reader is not None

    def open(self, path: Path) -> None:
        reader = maxminddb.open_database(str(path))
        old, self._reader = self._reader, reader
        self.path = path
        self.source = reader.metadata().database_type
        if old:
            old.close()
        log.info("GeoIP database loaded: %s (%s)", path, self.source)

    def lookup(self, ip: str) -> GeoPoint | None:
        if not self._reader:
            return None
        try:
            rec = self._reader.get(ip)
        except ValueError:
            return None
        if not rec:
            return None
        loc = rec.get("location") or {}
        lat, lon = loc.get("latitude"), loc.get("longitude")
        if lat is None or lon is None:
            return None
        country = rec.get("country") or rec.get("registered_country") or {}
        city = rec.get("city") or {}
        return GeoPoint(
            lat=float(lat),
            lon=float(lon),
            cc=country.get("iso_code", ""),
            country=(country.get("names") or {}).get("en", ""),
            city=(city.get("names") or {}).get("en", ""),
        )


def _months_back(n: int) -> list[str]:
    today = dt.date.today().replace(day=1)
    out = []
    for _ in range(n):
        out.append(today.strftime("%Y-%m"))
        today = (today - dt.timedelta(days=1)).replace(day=1)
    return out


async def ensure_dbip(data_dir: Path, user_agent: str) -> Path | None:
    """Return a path to a fresh-enough DB-IP City Lite file, downloading it if needed."""
    data_dir.mkdir(parents=True, exist_ok=True)
    target = data_dir / "dbip-city-lite.mmdb"
    if target.exists() and time.time() - target.stat().st_mtime < MAX_AGE_DAYS * 86400:
        return target
    async with httpx.AsyncClient(timeout=300, follow_redirects=True, headers={"User-Agent": user_agent}) as client:
        for ym in _months_back(3):
            url = DBIP_URL.format(ym=ym)
            tmp_gz = data_dir / "dbip.download.gz"
            try:
                log.info("Downloading GeoIP database %s", url)
                async with client.stream("GET", url) as r:
                    if r.status_code != 200:
                        log.warning("GeoIP download %s: HTTP %s", url, r.status_code)
                        continue
                    with tmp_gz.open("wb") as fh:
                        async for chunk in r.aiter_bytes(1 << 20):
                            fh.write(chunk)
                tmp = data_dir / "dbip.download.mmdb"
                with gzip.open(tmp_gz, "rb") as src, tmp.open("wb") as dst:
                    shutil.copyfileobj(src, dst, 1 << 20)
                tmp.replace(target)
                return target
            except (httpx.HTTPError, OSError, EOFError) as e:
                log.warning("GeoIP download failed (%s): %s", url, e)
            finally:
                tmp_gz.unlink(missing_ok=True)
    return target if target.exists() else None


# Where attacks land. Public feeds only list attackers, not their victims, so the server picks a
# destination among major hosting and internet-exchange hubs, weighted roughly by how much server
# capacity sits there. Events carry "estimated": true for these. Phase 2 honeypots give real targets.
TARGET_HUBS: list[tuple[str, str, str, float, float, int]] = [
    # city, cc, country, lat, lon, weight
    ("Ashburn", "US", "United States", 39.04, -77.49, 14),
    ("New York", "US", "United States", 40.71, -74.01, 6),
    ("Chicago", "US", "United States", 41.88, -87.63, 4),
    ("Dallas", "US", "United States", 32.78, -96.80, 4),
    ("Los Angeles", "US", "United States", 34.05, -118.24, 4),
    ("San Jose", "US", "United States", 37.34, -121.89, 5),
    ("Seattle", "US", "United States", 47.61, -122.33, 3),
    ("Atlanta", "US", "United States", 33.75, -84.39, 3),
    ("Miami", "US", "United States", 25.76, -80.19, 2),
    ("Toronto", "CA", "Canada", 43.65, -79.38, 2),
    ("Montreal", "CA", "Canada", 45.50, -73.57, 2),
    ("São Paulo", "BR", "Brazil", -23.55, -46.63, 3),
    ("Mexico City", "MX", "Mexico", 19.43, -99.13, 1),
    ("Bogotá", "CO", "Colombia", 4.71, -74.07, 1),
    ("Santiago", "CL", "Chile", -33.45, -70.67, 1),
    ("London", "GB", "United Kingdom", 51.51, -0.13, 6),
    ("Frankfurt", "DE", "Germany", 50.11, 8.68, 7),
    ("Amsterdam", "NL", "Netherlands", 52.37, 4.90, 6),
    ("Paris", "FR", "France", 48.86, 2.35, 4),
    ("Dublin", "IE", "Ireland", 53.35, -6.26, 3),
    ("Stockholm", "SE", "Sweden", 59.33, 18.07, 2),
    ("Warsaw", "PL", "Poland", 52.23, 21.01, 1),
    ("Madrid", "ES", "Spain", 40.42, -3.70, 2),
    ("Milan", "IT", "Italy", 45.46, 9.19, 2),
    ("Zurich", "CH", "Switzerland", 47.38, 8.54, 1),
    ("Athens", "GR", "Greece", 37.98, 23.73, 1),
    ("Istanbul", "TR", "Turkey", 41.01, 28.98, 1),
    ("Moscow", "RU", "Russia", 55.76, 37.62, 2),
    ("Tel Aviv", "IL", "Israel", 32.09, 34.78, 1),
    ("Dubai", "AE", "United Arab Emirates", 25.20, 55.27, 1),
    ("Johannesburg", "ZA", "South Africa", -26.20, 28.05, 1),
    ("Lagos", "NG", "Nigeria", 6.52, 3.38, 1),
    ("Mumbai", "IN", "India", 19.08, 72.88, 3),
    ("Chennai", "IN", "India", 13.08, 80.27, 1),
    ("Singapore", "SG", "Singapore", 1.35, 103.82, 5),
    ("Hong Kong", "HK", "Hong Kong", 22.32, 114.17, 3),
    ("Tokyo", "JP", "Japan", 35.68, 139.69, 5),
    ("Osaka", "JP", "Japan", 34.69, 135.50, 1),
    ("Seoul", "KR", "South Korea", 37.57, 126.98, 3),
    ("Taipei", "TW", "Taiwan", 25.03, 121.57, 1),
    ("Beijing", "CN", "China", 39.90, 116.40, 2),
    ("Shanghai", "CN", "China", 31.23, 121.47, 2),
    ("Jakarta", "ID", "Indonesia", -6.21, 106.85, 1),
    ("Sydney", "AU", "Australia", -33.87, 151.21, 3),
    ("Melbourne", "AU", "Australia", -37.81, 144.96, 1),
    ("Auckland", "NZ", "New Zealand", -36.85, 174.76, 1),
]
_TARGET_WEIGHTS = [t[5] for t in TARGET_HUBS]


def pick_target(rng: random.Random, avoid_cc: str = "") -> GeoPoint:
    for _ in range(4):
        city, cc, country, lat, lon, _w = rng.choices(TARGET_HUBS, weights=_TARGET_WEIGHTS)[0]
        if cc != avoid_cc:
            break
    return GeoPoint(lat=lat, lon=lon, cc=cc, country=country, city=city)
