"""Threat feeds: where to fetch them and how to read them.

Each feed lists IP addresses (or URLs/host names) that were seen attacking, scanning, hosting
malware, running botnet command servers, phishing, or spamming. Add a feed by appending a Feed
to FEEDS with a parser that turns the downloaded text into Indicators.
"""
from __future__ import annotations

import csv
import datetime as dt
import io
import ipaddress
import json
from dataclasses import dataclass, field
from typing import Callable, Iterable
from urllib.parse import urlsplit

from .models import Indicator

Parser = Callable[[str], Iterable[Indicator]]


@dataclass
class Feed:
    id: str
    name: str
    url: str
    category: str
    interval_min: float
    parser: Parser
    homepage: str
    description: str
    key_env: str = ""  # environment variable holding the API key, when the feed needs one
    method: str = "GET"
    headers: Callable[[str], dict] = field(default=lambda key: {})
    body: Callable[[], dict] | None = None  # JSON body for POST feeds
    url_fn: Callable[[], str] | None = None  # builds the URL at fetch time, when it changes

    def fetch_url(self) -> str:
        return self.url_fn() if self.url_fn else self.url


# ---------------------------------------------------------------- helpers


def clean_ip(token: str) -> str:
    """Return a normalised public IP from an IP or CIDR token, or '' if it is not one."""
    token = token.strip().strip(",;")
    if not token:
        return ""
    try:
        if "/" in token:
            net = ipaddress.ip_network(token, strict=False)
            addr = net.network_address if net.num_addresses == 1 else net.network_address + 1
        else:
            # DShield pads octets with zeros ("058.010.001.002"); ipaddress rejects that.
            if token.count(".") == 3 and all(p.isdigit() for p in token.split(".")):
                token = ".".join(str(int(p)) for p in token.split("."))
            addr = ipaddress.ip_address(token)
    except ValueError:
        return ""
    return str(addr) if addr.is_global else ""


def _lines(text: str) -> Iterable[str]:
    for line in text.splitlines():
        line = line.strip()
        if line and line[0] not in "#;/":
            yield line


def ip_list(detail: str = "", port: int | None = None, min_score: int | None = None) -> Parser:
    """One IP or CIDR per line; anything after '#' or ';' is a comment.

    With min_score, the second column is a score and lower rows are skipped (IPsum)."""

    def parse(text: str) -> Iterable[Indicator]:
        for line in _lines(text):
            parts = line.split("#", 1)[0].split(";", 1)[0].split()
            if not parts:
                continue
            if min_score is not None:
                try:
                    score = int(parts[1])
                except (IndexError, ValueError):
                    continue
                if score < min_score:
                    continue
                d = f"Listed on {score} blocklists"
            else:
                d = detail
            ip = clean_ip(parts[0])
            if ip:
                yield Indicator(ip=ip, port=port, detail=d)

    return parse


def host_from_url(raw: str) -> tuple[str, int | None]:
    raw = raw.strip()
    if "://" not in raw:
        raw = "http://" + raw
    try:
        parts = urlsplit(raw)
        host = (parts.hostname or "").lower().rstrip(".")
        port = parts.port
    except ValueError:
        return "", None
    return host, port


def url_list(detail: str) -> Parser:
    """One URL per line (with or without a scheme). Host names are resolved later."""

    def parse(text: str) -> Iterable[Indicator]:
        for line in _lines(text):
            host, port = host_from_url(line.split()[0])
            if not host:
                continue
            ip = clean_ip(host)
            if ip:
                yield Indicator(ip=ip, port=port, detail=detail)
            elif "." in host and not host.replace(".", "").isdigit():
                yield Indicator(host=host, port=port, detail=detail)

    return parse


# ---------------------------------------------------------------- feed-specific parsers


def parse_dshield_sources(text: str) -> Iterable[Indicator]:
    for row in json.loads(text):
        if not isinstance(row, dict):
            continue
        ip = clean_ip(str(row.get("ip") or row.get("source") or ""))
        if not ip:
            continue
        if "reports" in row:  # /api/topips
            yield Indicator(ip=ip, detail=f"{row['reports']} reports today, {row.get('targets', '?')} targets")
        else:  # /api/sources/attacks
            yield Indicator(ip=ip, detail=f"{row.get('count', '?')} reports, {row.get('attacks', '?')} sensors hit")


def parse_dshield_block(text: str) -> Iterable[Indicator]:
    for line in _lines(text):
        cols = line.split("\t")
        if len(cols) < 4 or cols[0].lower() == "start":
            continue
        ip = clean_ip(cols[0])
        if ip:
            name = cols[4].strip() if len(cols) > 4 else ""
            d = f"/{cols[2]} network, {cols[3]} attacks"
            yield Indicator(ip=ip, detail=f"{d} ({name})" if name and name != "-" else d)


def parse_feodo(text: str) -> Iterable[Indicator]:
    for row in json.loads(text):
        ip = clean_ip(str(row.get("ip_address", "")))
        if ip:
            malware = row.get("malware") or "Botnet"
            yield Indicator(ip=ip, port=row.get("port"), detail=f"{malware} C2 ({row.get('status', 'unknown')})")


def parse_c2intel(text: str) -> Iterable[Indicator]:
    for row in csv.reader(io.StringIO(text)):
        if not row or row[0].startswith("#"):
            continue
        ip = clean_ip(row[0])
        if ip:
            yield Indicator(ip=ip, detail=(row[1] if len(row) > 1 else "C2 server").strip())


def parse_threatview_cs(text: str) -> Iterable[Indicator]:
    for row in csv.reader(io.StringIO(text)):
        if not row or row[0].startswith("#"):
            continue
        ip = clean_ip(row[0])
        if ip:
            proto = (row[3] if len(row) > 3 else "").strip().lower()
            yield Indicator(ip=ip, port={"https": 443, "http": 80, "dns": 53}.get(proto), detail="Cobalt Strike beacon server")


def parse_bruteforceblocker(text: str) -> Iterable[Indicator]:
    for line in _lines(text):
        parts = line.split()
        ip = clean_ip(parts[0])
        if not ip:
            continue
        count = parts[-2] if len(parts) >= 5 else "?"
        yield Indicator(ip=ip, port=22, detail=f"{count} SSH login attempts")


def parse_abuseipdb_mirror(text: str) -> Iterable[Indicator]:
    for line in _lines(text):
        ip_part, _, comment = line.partition("#")
        ip = clean_ip(ip_part.split()[0]) if ip_part.split() else ""
        if ip:
            bits = comment.split(None, 2)  # CC, ASN, AS name
            yield Indicator(ip=ip, detail="Reported to AbuseIPDB (100% confidence)" + (f", {bits[2].strip()}" if len(bits) > 2 else ""))


def parse_abuseipdb_api(text: str) -> Iterable[Indicator]:
    for row in json.loads(text).get("data", []):
        ip = clean_ip(row.get("ipAddress", ""))
        if ip:
            yield Indicator(ip=ip, detail=f"AbuseIPDB confidence {row.get('abuseConfidenceScore', '?')}%")


def parse_urlhaus(text: str) -> Iterable[Indicator]:
    for row in json.loads(text).get("urls", []) or []:
        host, port = host_from_url(row.get("url", ""))
        threat = (row.get("threat") or "malware_download").replace("_", " ")
        tags = ", ".join(row.get("tags") or [])
        detail = f"Malware URL: {threat}" + (f" ({tags})" if tags else "")
        ip = clean_ip(host)
        if ip:
            yield Indicator(ip=ip, port=port, detail=detail)
        elif host:
            yield Indicator(host=host, port=port, detail=detail)


def parse_threatfox(text: str) -> Iterable[Indicator]:
    data = json.loads(text).get("data") or []
    if not isinstance(data, list):
        return
    for row in data:
        ioc, kind = str(row.get("ioc", "")), row.get("ioc_type", "")
        cat = "botnet" if row.get("threat_type") == "botnet_cc" else "malware"
        detail = f"{row.get('malware_printable') or 'Malware'} ({(row.get('threat_type') or '').replace('_', ' ')})"
        if kind == "ip:port":
            ip_s, _, port_s = ioc.rpartition(":")
            ip = clean_ip(ip_s)
            if ip:
                yield Indicator(ip=ip, port=int(port_s) if port_s.isdigit() else None, detail=detail, category=cat)
        elif kind in ("domain", "url"):
            host, port = host_from_url(ioc)
            if host:
                yield Indicator(host=host, port=port, detail=detail, category=cat)


def parse_otx(text: str) -> Iterable[Indicator]:
    for pulse in json.loads(text).get("results", []):
        name = pulse.get("name", "OTX pulse")
        for ind in pulse.get("indicators", []):
            if ind.get("type") in ("IPv4", "IPv6"):
                ip = clean_ip(ind.get("indicator", ""))
                if ip:
                    yield Indicator(ip=ip, detail=f"OTX: {name}"[:160])


def _otx_url_since() -> str:
    return (dt.datetime.now(dt.timezone.utc) - dt.timedelta(days=7)).strftime("%Y-%m-%dT%H:%M:%S")


# ---------------------------------------------------------------- the feeds

BLOCKLIST_DE = "https://www.blocklist.de/en/index.html"


def _bl_de(service: str, name: str, category: str, port: int | None, what: str) -> Feed:
    return Feed(
        id=f"blocklist_de_{service}",
        name=f"Blocklist.de {name}",
        url=f"https://lists.blocklist.de/lists/{service}.txt",
        category=category,
        interval_min=30,
        parser=ip_list(detail=what, port=port),
        homepage=BLOCKLIST_DE,
        description=f"{what}, reported by Blocklist.de's fail2ban network in the last 48 hours.",
    )


FEEDS: list[Feed] = [
    Feed(
        id="dshield_sources", name="SANS ISC DShield top attackers",
        url="https://isc.sans.edu/api/sources/attacks/500?json", category="scan", interval_min=30,
        parser=parse_dshield_sources, homepage="https://isc.sans.edu/",
        description="The 500 sources that hit the most DShield sensors (firewalls and honeypots worldwide).",
    ),
    Feed(
        id="dshield_topips", name="SANS ISC DShield most reported today",
        url="https://isc.sans.edu/api/topips/records/1000?json", category="scan", interval_min=30,
        parser=parse_dshield_sources, homepage="https://isc.sans.edu/",
        description="The 1,000 IPs with the most reports from DShield sensors today.",
    ),
    Feed(
        id="dshield_block", name="SANS ISC DShield block list",
        url="https://feeds.dshield.org/block.txt", category="scan", interval_min=60,
        parser=parse_dshield_block, homepage="https://isc.sans.edu/block.html",
        description="The top 20 attacking /24 networks of the last 3 days.",
    ),
    _bl_de("ssh", "SSH", "bruteforce", 22, "SSH brute force"),
    _bl_de("mail", "Mail", "spam", 25, "Mail server attack or spam"),
    _bl_de("apache", "Web (Apache)", "web", None, "Web server attack (RFI, SQLi, DDoS, bad bots)"),
    _bl_de("imap", "IMAP/POP3", "bruteforce", 143, "IMAP/POP3 login brute force"),
    _bl_de("ftp", "FTP", "bruteforce", 21, "FTP brute force"),
    _bl_de("sip", "SIP/VoIP", "voip", 5060, "SIP/VoIP scan or toll-fraud attempt"),
    _bl_de("bots", "Bots", "web", None, "Bots posting spam or registering accounts"),
    _bl_de("strongips", "Strong IPs", "reputation", None, "Long-term attacker (2 months or more, 5,000+ attacks)"),
    _bl_de("bruteforcelogin", "Web login", "bruteforce", 443, "Web login brute force (WordPress, Joomla…)"),
    Feed(
        id="greensnow", name="GreenSnow",
        url="https://blocklist.greensnow.co/greensnow.txt", category="bruteforce", interval_min=30,
        parser=ip_list(detail="Brute force or port scan seen by GreenSnow"), homepage="https://greensnow.co/",
        description="IPs caught brute-forcing or scanning GreenSnow's sensors.",
    ),
    Feed(
        id="cins_army", name="CINS Army",
        url="https://cinsscore.com/list/ci-badguys.txt", category="scan", interval_min=60,
        parser=ip_list(detail="Poor reputation in CINS Score (Sentinel IPS)"), homepage="https://cinsscore.com/",
        description="The worst IPs by CINS Score, from Collective Intelligence Network Security sensors.",
    ),
    Feed(
        id="et_compromised", name="Emerging Threats compromised",
        url="https://rules.emergingthreats.net/blockrules/compromised-ips.txt", category="compromised", interval_min=60,
        parser=ip_list(detail="Known compromised or hostile host"), homepage="https://rules.emergingthreats.net/",
        description="Proofpoint Emerging Threats list of compromised hosts.",
    ),
    Feed(
        id="ipsum", name="IPsum (3+ lists)",
        url="https://raw.githubusercontent.com/stamparm/ipsum/master/ipsum.txt", category="reputation", interval_min=360,
        parser=ip_list(min_score=3), homepage="https://github.com/stamparm/ipsum",
        description="IPs that appear on 3 or more of 30+ public blocklists (daily).",
    ),
    Feed(
        id="binarydefense", name="Binary Defense Artillery",
        url="https://www.binarydefense.com/banlist.txt", category="scan", interval_min=60,
        parser=ip_list(detail="Attacked Binary Defense Artillery honeypots"), homepage="https://www.binarydefense.com/",
        description="Attackers seen by Binary Defense's Artillery honeypot network.",
    ),
    Feed(
        id="bruteforceblocker", name="BruteForceBlocker",
        url="https://danger.rulez.sk/projects/bruteforceblocker/blist.php", category="bruteforce", interval_min=60,
        parser=parse_bruteforceblocker, homepage="https://danger.rulez.sk/index.php/bruteforceblocker/",
        description="SSH brute-force sources reported by BruteForceBlocker users.",
    ),
    Feed(
        id="abuseipdb_top", name="AbuseIPDB top reported (mirror)",
        url="https://raw.githubusercontent.com/borestad/blocklist-abuseipdb/main/abuseipdb-s100-1d.ipv4",
        category="reputation", interval_min=360,
        parser=parse_abuseipdb_mirror, homepage="https://github.com/borestad/blocklist-abuseipdb",
        description="IPs reported to AbuseIPDB in the last day with 100% confidence (daily public mirror).",
    ),
    Feed(
        id="feodo", name="abuse.ch Feodo Tracker",
        url="https://feodotracker.abuse.ch/downloads/ipblocklist.json", category="botnet", interval_min=30,
        parser=parse_feodo, homepage="https://feodotracker.abuse.ch/",
        description="Botnet C2 servers of Emotet, QakBot, Dridex, TrickBot, Pikabot and others.",
    ),
    Feed(
        id="c2intel", name="C2IntelFeeds",
        url="https://raw.githubusercontent.com/drb-ra/C2IntelFeeds/master/feeds/IPC2s-30day.csv",
        category="botnet", interval_min=360,
        parser=parse_c2intel, homepage="https://github.com/drb-ra/C2IntelFeeds",
        description="Command-and-control servers (Cobalt Strike, Sliver, Metasploit…) found by scanning, last 30 days.",
    ),
    Feed(
        id="threatview_cs", name="Threatview Cobalt Strike C2",
        url="https://threatview.io/Downloads/High-Confidence-CobaltStrike-C2%20-Feeds.txt",
        category="botnet", interval_min=360,
        parser=parse_threatview_cs, homepage="https://threatview.io/",
        description="High-confidence Cobalt Strike beacon servers (daily).",
    ),
    Feed(
        id="botvrij", name="Botvrij.eu",
        url="https://www.botvrij.eu/data/ioclist.ip-dst.raw", category="malware", interval_min=360,
        parser=ip_list(detail="Malware infrastructure (Botvrij.eu)"), homepage="https://www.botvrij.eu/",
        description="Destination IPs from Botvrij.eu's open-source malware indicators.",
    ),
    Feed(
        id="openphish", name="OpenPhish",
        url="https://raw.githubusercontent.com/openphish/public_feed/refs/heads/main/feed.txt",
        category="phishing", interval_min=60,
        parser=url_list(detail="Phishing site"), homepage="https://openphish.com/",
        description="Live phishing URLs from OpenPhish's free community feed.",
    ),
    Feed(
        id="cybercrime_tracker", name="CyberCrime Tracker",
        url="https://cybercrime-tracker.net/all.php", category="botnet", interval_min=360,
        parser=url_list(detail="Malware control panel"), homepage="https://cybercrime-tracker.net/",
        description="Control panels of stealers and banking malware.",
    ),
    Feed(
        id="stopforumspam", name="StopForumSpam (1 day)",
        url="https://raw.githubusercontent.com/firehol/blocklist-ipsets/master/stopforumspam_1d.ipset",
        category="spam", interval_min=360,
        parser=ip_list(detail="Forum or comment spammer"), homepage="https://www.stopforumspam.com/",
        description="IPs that spammed forums and blogs in the last 24 hours (FireHOL mirror).",
    ),
    Feed(
        id="blocklist_net_ua", name="Blocklist.net.ua",
        url="https://raw.githubusercontent.com/firehol/blocklist-ipsets/master/blocklist_net_ua.ipset",
        category="bruteforce", interval_min=360,
        parser=ip_list(detail="Brute force, spam or scanning (blocklist.net.ua)"), homepage="https://blocklist.net.ua/",
        description="Attackers caught by Ukrainian ISP and hosting sensors (FireHOL mirror).",
    ),
    Feed(
        id="malicious_ip_aggr", name="Malicious IP aggregate",
        url="https://raw.githubusercontent.com/romainmarcoux/malicious-ip/main/full-40k.txt",
        category="reputation", interval_min=360,
        parser=ip_list(detail="Listed by several threat feeds"), homepage="https://github.com/romainmarcoux/malicious-ip",
        description="The 40,000 most recent malicious IPs merged from many feeds.",
    ),
    Feed(
        id="spamhaus_drop", name="Spamhaus DROP",
        url="https://www.spamhaus.org/drop/drop.txt", category="compromised", interval_min=720,
        parser=ip_list(detail="Hijacked or criminal-run network (Spamhaus DROP)"), homepage="https://www.spamhaus.org/drop/",
        description="Networks hijacked or run by criminals: drop all traffic.",
    ),
    # ---- feeds that need a free API key (set the environment variable to turn them on)
    Feed(
        id="abuseipdb_api", name="AbuseIPDB blacklist (API)",
        url="https://api.abuseipdb.com/api/v2/blacklist?confidenceMinimum=90&limit=10000",
        category="reputation", interval_min=360, parser=parse_abuseipdb_api,
        homepage="https://www.abuseipdb.com/", key_env="ABUSEIPDB_KEY",
        headers=lambda key: {"Key": key, "Accept": "application/json"},
        description="The most reported IPs (90%+ confidence). Free plan: 5 downloads a day.",
    ),
    Feed(
        id="urlhaus", name="abuse.ch URLhaus",
        url="https://urlhaus-api.abuse.ch/v1/urls/recent/limit/1000/", category="malware", interval_min=15,
        parser=parse_urlhaus, homepage="https://urlhaus.abuse.ch/", key_env="ABUSECH_AUTH_KEY",
        headers=lambda key: {"Auth-Key": key},
        description="The latest 1,000 URLs spreading malware.",
    ),
    Feed(
        id="threatfox", name="abuse.ch ThreatFox",
        url="https://threatfox-api.abuse.ch/api/v1/", category="malware", interval_min=30,
        parser=parse_threatfox, homepage="https://threatfox.abuse.ch/", key_env="ABUSECH_AUTH_KEY",
        method="POST", headers=lambda key: {"Auth-Key": key}, body=lambda: {"query": "get_iocs", "days": 1},
        description="Malware and botnet indicators shared in the last 24 hours.",
    ),
    Feed(
        id="otx", name="AlienVault OTX",
        url="https://otx.alienvault.com/api/v1/pulses/subscribed?limit=20", category="reputation", interval_min=60,
        parser=parse_otx, homepage="https://otx.alienvault.com/", key_env="OTX_KEY",
        headers=lambda key: {"X-OTX-API-KEY": key},
        url_fn=lambda: f"https://otx.alienvault.com/api/v1/pulses/subscribed?limit=20&modified_since={_otx_url_since()}",
        description="IPs from the OTX pulses you subscribe to, changed in the last 7 days.",
    ),
]
