# Threat Map: live cyber-attack map for Android

An Android app that shows cyber attacks on a world map as they are reported, plus the server that feeds it.
The server collects **33 public threat feeds** (29 work without any sign-up), finds where each attacking IP is,
and streams the attacks to the app over a WebSocket.

```
33 threat feeds ──► ThreatMap server ──► WebSocket ──► Android app
(DShield, abuse.ch,   (Python: polls,     (≈6 events/s)  (animated map, live list,
 Blocklist.de, …)     geolocates, dedupes)              stats, feeds, settings)
```

**Setting it up? Follow [DEPLOY.md](DEPLOY.md)**: server install (Docker, systemd or by hand), connecting the app,
HTTPS, updates and troubleshooting.

## Install the app
Download **[ThreatMap.apk](https://github.com/AICodePlace/electonics/releases/download/threatmap-latest/ThreatMap.apk)** on your phone and open it.
Each push to `threatmap/` (outside `server/`) builds a new APK at the same link.

On first start the app opens **Settings**: enter the server address (for example `192.168.1.20:8080`) and the token, if you set one,
then tap **Test** and **Save and connect**.

| Tab | What it shows |
|---|---|
| **Map** | Arcs fly from each attacker to its target, coloured by attack type. Pinch to zoom, drag to pan, double-tap to reset. Tap a type in the legend to hide it. The last three events are listed at the bottom; tap one for details. Landscape shows the map biggest. |
| **Live** | The latest 300 events: IP and port, attack type, from → to, feed, time. **NEW** marks an IP that just appeared in its feed. Tap for details and an AbuseIPDB lookup. |
| **Stats** | Events per minute on this phone, attack types and top countries over the last minute, plus the server's totals: feed entries, unique IPs, top source countries, and the most attacked ports today from SANS ISC DShield sensors. |
| **Feeds** | Every feed with its status, entry count, last update and new entries. Tap a feed to open its website. |
| **Settings** | Server and token, arcs on screen, flight speed, "only new IPs", keep the screen on. |

The app streams only while it is on screen.

## Run the server
You need Python 3.11 or newer. The server uses about 300 MB of RAM and downloads about 30 MB from the feeds every few hours.

```bash
cd threatmap/server
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
TM_TOKEN=pick-a-long-random-string .venv/bin/python -m threatmap_server
```

The first start downloads the free DB-IP City Lite database (about 60 MB) to `./data/`. The first events appear within a
minute; all feeds are loaded after about two minutes. Open `http://<server>:8080/?token=…` in a browser to check it: the
same map is there as a web page.

**Docker:** `cd threatmap/server && TM_TOKEN=… docker compose up -d --build`.
**systemd:** see `server/threatmap.service`.

To use the app away from home, put the server behind an HTTPS reverse proxy (Caddy, nginx) and enter `https://your.domain`
in the app. Always set `TM_TOKEN` when the server can be reached from the internet.

### Settings (environment variables)
| Variable | Default | Meaning |
|---|---|---|
| `TM_TOKEN` | *(none)* | Shared secret. Clients send `?token=` or `Authorization: Bearer`. |
| `TM_PORT` / `TM_HOST` | `8080` / `0.0.0.0` | Where to listen. |
| `TM_DATA_DIR` | `./data` | Where the GeoIP database is kept. |
| `TM_EVENTS_PER_SECOND` | `6` | How fast events are streamed. |
| `TM_POLL_SCALE` | `1` | Multiplies every feed's interval (2 = poll half as often). |
| `TM_FEEDS_DISABLED` | | Comma-separated feed ids to turn off. |
| `TM_FEEDS_ONLY` | | Comma-separated feed ids to keep (all others off). |
| `TM_GEOIP_DB` | | Use your own `.mmdb` (for example MaxMind GeoLite2-City) instead of DB-IP. |
| `ABUSEIPDB_KEY` | | Turns on the AbuseIPDB API feed ([free key](https://www.abuseipdb.com/register)). |
| `ABUSECH_AUTH_KEY` | | Turns on URLhaus and ThreatFox ([free key](https://auth.abuse.ch/)). |
| `OTX_KEY` | | Turns on AlienVault OTX ([free key](https://otx.alienvault.com/)). |

### API
| Call | Returns |
|---|---|
| `GET /api/health` | `{"ok": true, …}` |
| `GET /api/feeds` | Status of every feed |
| `GET /api/stats` | Live and feed statistics, top countries, top ports |
| `GET /api/recent?limit=100` | The latest events |
| `WS /ws` | `hello` (categories, feeds), then `events` batches 4 times a second and `stats` every 5 s |

An event looks like this:
```json
{"id": 506, "ts": 1796935607571, "feed": "blocklist_de_ssh", "feedName": "Blocklist.de SSH", "category": "bruteforce",
 "fresh": false, "ip": "5.167.65.55", "port": 22, "service": "SSH", "detail": "SSH brute force",
 "src": {"lat": 56.10, "lon": 47.28, "cc": "RU", "country": "Russia", "city": "Cheboksary"},
 "dst": {"lat": 32.78, "lon": -96.80, "cc": "US", "country": "United States", "city": "Dallas", "estimated": true}}
```

## What "real time" means here
- **The attackers are real.** Every IP comes from a feed that saw it scanning, brute-forcing, attacking web sites, running a
  botnet server, phishing or spamming, mostly within the last day or two.
- **The feeds are lists, not streams.** They are updated every 15 minutes to a day. The server downloads them, then plays them
  out as a steady stream. When an IP appears in a feed for the first time since the last download, it is sent first and
  marked `fresh` (NEW in the app). Otherwise the server shows entries the feeds currently list. "Only show IPs new in their
  feed" in Settings shows only the new ones (much fewer).
- **Targets are estimated.** Public feeds name attackers but not their victims, so each arc ends at a major hosting hub
  (Ashburn, Frankfurt, Singapore…), weighted by how much server capacity is there. Events carry `"estimated": true`.
- **Phase 2:** our own honeypots will add attacks that really are live, with real targets.

## Feeds
| Feed | Type | Every | Key | What it lists |
|---|---|---|---|---|
| [SANS ISC DShield top attackers](https://isc.sans.edu/) | Scanning | 30 min | no | The 500 sources that hit the most DShield sensors (firewalls and honeypots worldwide). |
| [SANS ISC DShield most reported today](https://isc.sans.edu/) | Scanning | 30 min | no | The 1,000 IPs with the most reports from DShield sensors today. |
| [SANS ISC DShield block list](https://isc.sans.edu/block.html) | Scanning | 1 h | no | The top 20 attacking /24 networks of the last 3 days. |
| [Blocklist.de SSH](https://www.blocklist.de/en/index.html) | Brute force | 30 min | no | SSH brute force, reported by Blocklist.de's fail2ban network in the last 48 hours. |
| [Blocklist.de Mail](https://www.blocklist.de/en/index.html) | Spam | 30 min | no | Mail server attack or spam, reported by Blocklist.de's fail2ban network in the last 48 hours. |
| [Blocklist.de Web (Apache)](https://www.blocklist.de/en/index.html) | Web attack | 30 min | no | Web server attack (RFI, SQLi, DDoS, bad bots), reported by Blocklist.de's fail2ban network in the last 48 hours. |
| [Blocklist.de IMAP/POP3](https://www.blocklist.de/en/index.html) | Brute force | 30 min | no | IMAP/POP3 login brute force, reported by Blocklist.de's fail2ban network in the last 48 hours. |
| [Blocklist.de FTP](https://www.blocklist.de/en/index.html) | Brute force | 30 min | no | FTP brute force, reported by Blocklist.de's fail2ban network in the last 48 hours. |
| [Blocklist.de SIP/VoIP](https://www.blocklist.de/en/index.html) | VoIP attack | 30 min | no | SIP/VoIP scan or toll-fraud attempt, reported by Blocklist.de's fail2ban network in the last 48 hours. |
| [Blocklist.de Bots](https://www.blocklist.de/en/index.html) | Web attack | 30 min | no | Bots posting spam or registering accounts, reported by Blocklist.de's fail2ban network in the last 48 hours. |
| [Blocklist.de Strong IPs](https://www.blocklist.de/en/index.html) | Bad reputation | 30 min | no | Long-term attacker (2 months or more, 5,000+ attacks), reported by Blocklist.de's fail2ban network in the last 48 hours. |
| [Blocklist.de Web login](https://www.blocklist.de/en/index.html) | Brute force | 30 min | no | Web login brute force (WordPress, Joomla…), reported by Blocklist.de's fail2ban network in the last 48 hours. |
| [GreenSnow](https://greensnow.co/) | Brute force | 30 min | no | IPs caught brute-forcing or scanning GreenSnow's sensors. |
| [CINS Army](https://cinsscore.com/) | Scanning | 1 h | no | The worst IPs by CINS Score, from Collective Intelligence Network Security sensors. |
| [Emerging Threats compromised](https://rules.emergingthreats.net/) | Compromised host | 1 h | no | Proofpoint Emerging Threats list of compromised hosts. |
| [IPsum (3+ lists)](https://github.com/stamparm/ipsum) | Bad reputation | 6 h | no | IPs that appear on 3 or more of 30+ public blocklists (daily). |
| [Binary Defense Artillery](https://www.binarydefense.com/) | Scanning | 1 h | no | Attackers seen by Binary Defense's Artillery honeypot network. |
| [BruteForceBlocker](https://danger.rulez.sk/index.php/bruteforceblocker/) | Brute force | 1 h | no | SSH brute-force sources reported by BruteForceBlocker users. |
| [AbuseIPDB top reported (mirror)](https://github.com/borestad/blocklist-abuseipdb) | Bad reputation | 6 h | no | IPs reported to AbuseIPDB in the last day with 100% confidence (daily public mirror). |
| [abuse.ch Feodo Tracker](https://feodotracker.abuse.ch/) | Botnet C2 | 30 min | no | Botnet C2 servers of Emotet, QakBot, Dridex, TrickBot, Pikabot and others. |
| [C2IntelFeeds](https://github.com/drb-ra/C2IntelFeeds) | Botnet C2 | 6 h | no | Command-and-control servers (Cobalt Strike, Sliver, Metasploit…) found by scanning, last 30 days. |
| [Threatview Cobalt Strike C2](https://threatview.io/) | Botnet C2 | 6 h | no | High-confidence Cobalt Strike beacon servers (daily). |
| [Botvrij.eu](https://www.botvrij.eu/) | Malware | 6 h | no | Destination IPs from Botvrij.eu's open-source malware indicators. |
| [OpenPhish](https://openphish.com/) | Phishing | 1 h | no | Live phishing URLs from OpenPhish's free community feed. |
| [CyberCrime Tracker](https://cybercrime-tracker.net/) | Botnet C2 | 6 h | no | Control panels of stealers and banking malware. |
| [StopForumSpam (1 day)](https://www.stopforumspam.com/) | Spam | 6 h | no | IPs that spammed forums and blogs in the last 24 hours (FireHOL mirror). |
| [Blocklist.net.ua](https://blocklist.net.ua/) | Brute force | 6 h | no | Attackers caught by Ukrainian ISP and hosting sensors (FireHOL mirror). |
| [Malicious IP aggregate](https://github.com/romainmarcoux/malicious-ip) | Bad reputation | 6 h | no | The 40,000 most recent malicious IPs merged from many feeds. |
| [Spamhaus DROP](https://www.spamhaus.org/drop/) | Compromised host | 12 h | no | Networks hijacked or run by criminals: drop all traffic. |
| [AbuseIPDB blacklist (API)](https://www.abuseipdb.com/) | Bad reputation | 6 h | `ABUSEIPDB_KEY` | The most reported IPs (90%+ confidence). Free plan: 5 downloads a day. |
| [abuse.ch URLhaus](https://urlhaus.abuse.ch/) | Malware | 15 min | `ABUSECH_AUTH_KEY` | The latest 1,000 URLs spreading malware. |
| [abuse.ch ThreatFox](https://threatfox.abuse.ch/) | Malware | 30 min | `ABUSECH_AUTH_KEY` | Malware and botnet indicators shared in the last 24 hours. |
| [AlienVault OTX](https://otx.alienvault.com/) | Bad reputation | 1 h | `OTX_KEY` | IPs from the OTX pulses you subscribe to, changed in the last 7 days. |

To add a feed, append a `Feed(...)` to `FEEDS` in `server/threatmap_server/feeds.py` with a parser (most lists work with `ip_list()`).

Not included: the legacy URLhaus and ThreatFox exports (abuse.ch requires a key since October 2026, so they are the keyed feeds
above), the AlienVault reputation file and the SSLBL IP list (both discontinued), Talos (blocks automated downloads), and Tor
exit nodes (not attackers).

## Develop
```bash
cd threatmap/server && .venv/bin/pip install -r requirements-dev.txt && .venv/bin/python -m pytest   # server tests
cd threatmap && ./gradlew :core:test                      # protocol, map maths, stats (run in CI)
cd threatmap && ./gradlew :app:assembleRelease            # APK
THREATMAP_TEST_SERVER=127.0.0.1:8080 ./gradlew :app:testDebugUnitTest   # screenshots of every tab against a running server
```
The screenshot test renders the app with Robolectric and saves PNGs in `app/build/screenshots/`.

## Licences and terms
- IP geolocation: [DB-IP.com](https://db-ip.com) IP to City Lite, CC BY 4.0 (credited in the app).
- Country outlines: [Natural Earth](https://www.naturalearthdata.com/), public domain.
- Each feed has its own terms. Most allow free non-commercial use; some (for example OpenPhish's community feed and
  Spamhaus DROP) restrict commercial use. Check a feed's website before using this commercially.
