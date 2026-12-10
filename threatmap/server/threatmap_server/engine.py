"""Polls the feeds, keeps what each one currently lists, and streams map events to clients.

Public feeds are published as lists every few minutes or hours, not as a live stream. The engine
turns them into a steady stream: each tick it picks an entry from a feed and sends it as an event.
Entries that just appeared in a feed (since its previous download) are sent first and marked
"fresh": true. When nothing new is waiting, it shows entries the feeds currently list.
"""
from __future__ import annotations

import asyncio
import json
import logging
import math
import random
import socket
import time
from collections import Counter, deque
from dataclasses import dataclass, field

import httpx

from .config import Settings
from .feeds import FEEDS, Feed
from .geo import GeoIP, ensure_dbip, pick_target
from .models import CATEGORIES, Indicator

log = logging.getLogger("threatmap.engine")

MAX_FRESH_QUEUE = 3000
MAX_NEW_HOSTS_PER_POLL = 400
LIVE_WINDOW_S = 300
RECENT_KEEP = 300

PORT_NAMES = {
    21: "FTP", 22: "SSH", 23: "Telnet", 25: "SMTP", 53: "DNS", 80: "HTTP", 81: "HTTP-alt", 110: "POP3",
    123: "NTP", 143: "IMAP", 161: "SNMP", 389: "LDAP", 443: "HTTPS", 445: "SMB", 465: "SMTPS", 587: "SMTP",
    993: "IMAPS", 995: "POP3S", 1433: "MSSQL", 1723: "PPTP", 1883: "MQTT", 2222: "SSH-alt", 2323: "Telnet-alt",
    3306: "MySQL", 3389: "RDP", 5060: "SIP", 5432: "PostgreSQL", 5555: "ADB", 5900: "VNC", 6379: "Redis",
    7547: "TR-069", 8080: "HTTP-alt", 8443: "HTTPS-alt", 8888: "HTTP-alt", 9200: "Elasticsearch", 27017: "MongoDB",
}


@dataclass
class FeedState:
    feed: Feed
    enabled: bool
    disabled_reason: str = ""
    active: list[Indicator] = field(default_factory=list)
    keys: set[str] = field(default_factory=set)
    fresh: deque = field(default_factory=lambda: deque(maxlen=MAX_FRESH_QUEUE))
    loaded: bool = False
    last_ok: float | None = None
    last_try: float | None = None
    next_poll: float | None = None
    last_error: str = ""
    last_new: int = 0
    countries: Counter = field(default_factory=Counter)
    emitted: int = 0

    def to_json(self) -> dict:
        f = self.feed
        return {
            "id": f.id, "name": f.name, "category": f.category, "homepage": f.homepage,
            "description": f.description, "intervalMin": f.interval_min, "needsKey": f.key_env or None,
            "enabled": self.enabled, "disabledReason": self.disabled_reason,
            "status": self.status(), "count": len(self.active), "lastNew": self.last_new,
            "freshQueued": len(self.fresh), "emitted": self.emitted, "lastError": self.last_error,
            "lastOk": _ms(self.last_ok), "lastTry": _ms(self.last_try), "nextPoll": _ms(self.next_poll),
        }

    def status(self) -> str:
        if not self.enabled:
            return "disabled"
        if self.last_error and not self.loaded:
            return "error"
        if self.last_error:
            return "stale"
        return "ok" if self.loaded else "loading"


def _ms(t: float | None) -> int | None:
    return int(t * 1000) if t else None


class Hub:
    """Fan-out of event batches to connected WebSocket clients."""

    def __init__(self) -> None:
        self.clients: set[asyncio.Queue] = set()

    def subscribe(self) -> asyncio.Queue:
        q: asyncio.Queue = asyncio.Queue(maxsize=64)
        self.clients.add(q)
        return q

    def unsubscribe(self, q: asyncio.Queue) -> None:
        self.clients.discard(q)

    def publish(self, message: str) -> None:
        for q in list(self.clients):
            if q.full():  # slow client: drop its oldest message
                try:
                    q.get_nowait()
                except asyncio.QueueEmpty:
                    pass
            q.put_nowait(message)


class Engine:
    def __init__(self, settings: Settings, geo: GeoIP | None = None, feeds: list[Feed] | None = None):
        self.s = settings
        self.geo = geo or GeoIP()
        self.hub = Hub()
        self.rng = random.Random()
        self.states: list[FeedState] = []
        for f in feeds if feeds is not None else FEEDS:
            enabled, reason = True, ""
            if self.s.feeds_only and f.id not in self.s.feeds_only:
                enabled, reason = False, "not in TM_FEEDS_ONLY"
            elif f.id in self.s.feeds_disabled:
                enabled, reason = False, "in TM_FEEDS_DISABLED"
            elif f.key_env and not self.s.key_for(f.key_env):
                enabled, reason = False, f"set {f.key_env} to turn on"
            self.states.append(FeedState(feed=f, enabled=enabled, disabled_reason=reason))
        self.recent: deque[dict] = deque(maxlen=RECENT_KEEP)
        self.live: deque[tuple[float, str, str, str]] = deque()  # (time, category, country, feed)
        self.total_emitted = 0
        self.started = time.time()
        self.top_ports: list[dict] = []
        self._next_id = 1
        self._dns_cache: dict[str, str] = {}
        self._dns_sem = asyncio.Semaphore(32)
        self._unique: int = 0
        self._tasks: list[asyncio.Task] = []
        self.client: httpx.AsyncClient | None = None

    # ------------------------------------------------------------ lifecycle

    async def start(self) -> None:
        self.client = httpx.AsyncClient(
            timeout=httpx.Timeout(60, connect=15), follow_redirects=True,
            headers={"User-Agent": self.s.user_agent}, limits=httpx.Limits(max_connections=12),
        )
        self._tasks.append(asyncio.create_task(self._init_geo()))
        for i, st in enumerate(s for s in self.states if s.enabled):
            self._tasks.append(asyncio.create_task(self._poll_loop(st, delay=i * 1.5)))
        self._tasks.append(asyncio.create_task(self._pacer()))
        self._tasks.append(asyncio.create_task(self._stats_loop()))
        self._tasks.append(asyncio.create_task(self._ports_loop()))

    async def stop(self) -> None:
        for t in self._tasks:
            t.cancel()
        await asyncio.gather(*self._tasks, return_exceptions=True)
        if self.client:
            await self.client.aclose()

    async def _init_geo(self) -> None:
        from pathlib import Path

        loaded_mtime = 0.0
        while True:
            try:
                if self.s.geoip_db:
                    self.geo.open(Path(self.s.geoip_db))
                    await self._recount_countries()
                    return  # a user-supplied file is the user's to refresh
                path = await ensure_dbip(self.s.data_dir, self.s.user_agent)
                if not path:
                    log.error("No GeoIP database yet; retrying in 10 minutes")
                    await asyncio.sleep(600)
                    continue
                if path.stat().st_mtime != loaded_mtime:
                    await asyncio.get_running_loop().run_in_executor(None, self.geo.open, path)
                    loaded_mtime = path.stat().st_mtime
                    await self._recount_countries()
                await asyncio.sleep(86400)  # check for the next monthly file once a day
            except asyncio.CancelledError:
                raise
            except Exception:  # noqa: BLE001 - keep the server up
                log.exception("GeoIP setup failed; retrying in 10 minutes")
                await asyncio.sleep(600)

    # ------------------------------------------------------------ polling

    async def _poll_loop(self, st: FeedState, delay: float) -> None:
        await asyncio.sleep(delay)
        while True:
            interval = st.feed.interval_min * 60 * self.s.poll_scale
            try:
                await self.poll(st)
            except asyncio.CancelledError:
                raise
            except Exception as e:  # noqa: BLE001
                st.last_error = f"{type(e).__name__}: {e}"[:300]
                log.warning("Feed %s failed: %s", st.feed.id, st.last_error)
                interval = min(interval, 300)  # retry sooner after a failure; old data stays in use
            wait = interval * self.rng.uniform(0.9, 1.1)
            st.next_poll = time.time() + wait
            await asyncio.sleep(wait)

    async def fetch(self, feed: Feed) -> str:
        assert self.client is not None
        key = self.s.key_for(feed.key_env) if feed.key_env else ""
        headers = feed.headers(key)
        if feed.method == "POST":
            r = await self.client.post(feed.fetch_url(), headers=headers, json=feed.body() if feed.body else None)
        else:
            r = await self.client.get(feed.fetch_url(), headers=headers)
        if r.status_code != 200:
            raise RuntimeError(f"HTTP {r.status_code}: {r.text[:120].strip()}")
        if not r.text.strip():
            raise RuntimeError("empty reply (the feed may be rate-limiting us)")
        return r.text

    async def poll(self, st: FeedState, text: str | None = None) -> None:
        st.last_try = time.time()
        if text is None:
            text = await self.fetch(st.feed)
        loop = asyncio.get_running_loop()
        items: list[Indicator] = await loop.run_in_executor(None, lambda: list(st.feed.parser(text)))
        items = await self._resolve_hosts(items)
        unique: dict[str, Indicator] = {}
        for it in items:
            unique.setdefault(it.key(), it)
        if not unique and text.strip() and not st.loaded:
            raise RuntimeError("feed downloaded but no entries could be read")
        new_keys = unique.keys() - st.keys
        if st.loaded and new_keys:
            new_items = [unique[k] for k in new_keys]
            self.rng.shuffle(new_items)
            st.fresh.extend(new_items[:MAX_FRESH_QUEUE])
        st.last_new = len(new_keys) if st.loaded else 0
        st.active = list(unique.values())
        st.keys = set(unique.keys())
        st.countries = await self._count_countries(st.active)
        st.loaded, st.last_ok, st.last_error = True, time.time(), ""
        log.info("Feed %-24s %6d entries, %5d new", st.feed.id, len(st.active), st.last_new)

    async def _recount_countries(self) -> None:
        for st in self.states:
            if st.active:
                st.countries = await self._count_countries(st.active)

    async def _count_countries(self, items: list[Indicator]) -> Counter:
        if not self.geo.ready:
            return Counter()

        def count() -> Counter:
            c: Counter = Counter()
            for it in items:
                g = self.geo.lookup(it.ip)
                if g and g.cc:
                    c[g.cc] += 1
            return c

        return await asyncio.get_running_loop().run_in_executor(None, count)

    async def _resolve_hosts(self, items: list[Indicator]) -> list[Indicator]:
        hosts = {it.host for it in items if it.host and not it.ip}
        todo = [h for h in hosts if h not in self._dns_cache][:MAX_NEW_HOSTS_PER_POLL]
        if todo:
            await asyncio.gather(*(self._resolve(h) for h in todo))
        out = []
        for it in items:
            if it.host and not it.ip:
                ip = self._dns_cache.get(it.host, "")
                if not ip:
                    continue
                it.ip = ip
            out.append(it)
        return out

    async def _resolve(self, host: str) -> None:
        from .feeds import clean_ip

        async with self._dns_sem:
            try:
                infos = await asyncio.wait_for(
                    asyncio.get_running_loop().getaddrinfo(host, None, family=socket.AF_INET, type=socket.SOCK_STREAM), 5
                )
                self._dns_cache[host] = clean_ip(infos[0][4][0]) if infos else ""
            except (OSError, asyncio.TimeoutError, UnicodeError):
                self._dns_cache[host] = ""
        if len(self._dns_cache) > 50000:
            self._dns_cache.clear()

    async def _ports_loop(self) -> None:
        """Top attacked ports across DShield sensors today (real global numbers)."""
        assert self.client is not None
        while True:
            try:
                r = await self.client.get("https://isc.sans.edu/api/topports/records/10?json")
                data = r.json()
                rows = [v for k, v in data.items() if k.isdigit()] if isinstance(data, dict) else data
                self.top_ports = [
                    {"port": int(x["targetport"]), "name": PORT_NAMES.get(int(x["targetport"]), ""),
                     "records": int(x["records"]), "sources": int(x["sources"]), "targets": int(x["targets"])}
                    for x in rows
                ]
            except asyncio.CancelledError:
                raise
            except Exception as e:  # noqa: BLE001
                log.warning("DShield top ports failed: %s", e)
            await asyncio.sleep(3600)

    # ------------------------------------------------------------ events

    def next_event(self) -> dict | None:
        ready = [s for s in self.states if s.active]
        if not ready or not self.geo.ready:
            return None
        for _ in range(8):
            with_fresh = [s for s in ready if s.fresh]
            fresh = bool(with_fresh) and self.rng.random() < 0.6
            if fresh:
                st = self.rng.choices(with_fresh, weights=[math.sqrt(len(s.fresh)) for s in with_fresh])[0]
                ind = st.fresh.popleft()
                if ind.key() not in st.keys:
                    continue  # it left the feed again before we showed it
            else:
                st = self.rng.choices(ready, weights=[math.sqrt(min(len(s.active), 20000)) for s in ready])[0]
                ind = self.rng.choice(st.active)
            src = self.geo.lookup(ind.ip)
            if not src:
                continue
            return self._make_event(st, ind, src, fresh)
        return None

    def _make_event(self, st: FeedState, ind: Indicator, src, fresh: bool) -> dict:
        dst = pick_target(self.rng, avoid_cc=src.cc)
        cat = ind.category or st.feed.category
        ev = {
            "id": self._next_id, "ts": int(time.time() * 1000), "feed": st.feed.id, "feedName": st.feed.name,
            "category": cat, "fresh": fresh, "ip": ind.ip, "port": ind.port,
            "service": PORT_NAMES.get(ind.port or -1, ""), "detail": ind.detail,
            "src": src.to_json(), "dst": {**dst.to_json(), "estimated": True},
        }
        self._next_id += 1
        st.emitted += 1
        self.total_emitted += 1
        self.recent.append(ev)
        self.live.append((time.time(), cat, src.cc, st.feed.id))
        return ev

    async def _pacer(self) -> None:
        tick, budget = 0.25, 0.0
        while True:
            await asyncio.sleep(tick)
            budget += self.s.events_per_second * tick * self.rng.uniform(0.5, 1.5)
            batch = []
            while budget >= 1:
                budget -= 1
                ev = self.next_event()
                if ev:
                    batch.append(ev)
            if batch and self.hub.clients:
                self.hub.publish(json.dumps({"type": "events", "events": batch}, separators=(",", ":")))

    async def _stats_loop(self) -> None:
        n = 0
        while True:
            await asyncio.sleep(5)
            if n % 12 == 0:  # once a minute
                self._unique = len(set().union(*(s.keys for s in self.states))) if self.states else 0
            n += 1
            if self.hub.clients:
                self.hub.publish(json.dumps({"type": "stats", "stats": self.stats()}, separators=(",", ":")))

    # ------------------------------------------------------------ stats

    def stats(self) -> dict:
        now = time.time()
        while self.live and now - self.live[0][0] > LIVE_WINDOW_S:
            self.live.popleft()
        last_min = sum(1 for t, *_ in self.live if now - t <= 60)
        live_cat = Counter(c for _, c, _, _ in self.live)
        live_cc = Counter(cc for _, _, cc, _ in self.live if cc)
        ds_cat: Counter = Counter()
        ds_cc: Counter = Counter()
        for s in self.states:
            ds_cat[s.feed.category] += len(s.active)
            ds_cc.update(s.countries)
        return {
            "serverTime": int(now * 1000),
            "uptimeS": int(now - self.started),
            "geoip": self.geo.source or None,
            "feeds": {
                "total": len(self.states),
                "enabled": sum(1 for s in self.states if s.enabled),
                "ok": sum(1 for s in self.states if s.status() == "ok"),
                "failing": sum(1 for s in self.states if s.status() in ("error", "stale")),
            },
            "live": {
                "windowS": LIVE_WINDOW_S, "perMinute": last_min, "emitted": self.total_emitted,
                "byCategory": dict(live_cat.most_common()),
                "topCountries": [{"cc": cc, "count": n} for cc, n in live_cc.most_common(10)],
            },
            "dataset": {
                "indicators": sum(len(s.active) for s in self.states),
                "uniqueIps": self._unique,
                "newLastPoll": sum(s.last_new for s in self.states),
                "byCategory": dict(ds_cat.most_common()),
                "topCountries": [{"cc": cc, "count": n} for cc, n in ds_cc.most_common(15)],
            },
            "topPorts": self.top_ports,
        }

    def hello(self) -> dict:
        return {
            "type": "hello", "server": "ThreatMap", "protocol": 1, "eventsPerSecond": self.s.events_per_second,
            "categories": [{"id": k, "label": v[0], "description": v[1]} for k, v in CATEGORIES.items()],
            "feeds": [s.to_json() for s in self.states],
            "geoAttribution": "" if self.s.geoip_db else "IP geolocation by DB-IP.com (CC BY 4.0)",
        }
