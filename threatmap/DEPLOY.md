# Deploying Threat Map

You need two things: the **server** running on a machine that is always on, and the **app** on your phone pointing at it.

| Where to run the server | Good for | Phone works |
|---|---|---|
| A home PC, NAS or Raspberry Pi | Free, simple | On your home Wi-Fi (or anywhere, with a VPN such as Tailscale) |
| A small cloud server (VPS) | Works from anywhere | Anywhere, over HTTPS |

**Requirements:** Linux (or macOS/Windows with Docker), 1 CPU, 512 MB of free RAM (the server uses about 300 MB),
1 GB of disk, and outgoing internet access. A Raspberry Pi 4 or newer is enough. The server makes only outgoing
connections to the feeds; the only incoming port is the one the app uses (8080 by default).

---

## Step 1: pick a token
The token is a password shared by the server and the app. Make a long random one:
```bash
openssl rand -hex 24
```
Keep it; you will enter it in the app. On a home network a token is optional, but use one anyway. It is **required**
if the server can be reached from the internet.

## Step 2: install the server
Pick **one** of the three options.

### Option A: Docker (easiest)
Install Docker ([docs.docker.com/engine/install](https://docs.docker.com/engine/install/)), then:
```bash
git clone https://github.com/AICodePlace/electonics.git
cd electonics/threatmap/server
echo "TM_TOKEN=paste-your-token-here" > .env
docker compose up -d --build
docker compose logs -f          # Ctrl+C to stop watching
```
It restarts by itself after a reboot. The GeoIP database is kept in the `threatmap-data` volume.

### Option B: systemd service (Ubuntu, Debian, Raspberry Pi OS)
```bash
sudo apt update && sudo apt install -y git python3 python3-venv
sudo useradd --system --home /opt/threatmap --shell /usr/sbin/nologin threatmap
sudo git clone https://github.com/AICodePlace/electonics.git /opt/threatmap-src
sudo mkdir -p /opt/threatmap && sudo cp -r /opt/threatmap-src/threatmap/server /opt/threatmap/server
cd /opt/threatmap/server
sudo python3 -m venv .venv
sudo .venv/bin/pip install -r requirements.txt
sudo chown -R threatmap:threatmap /opt/threatmap

# settings (the service reads this file)
echo "TM_TOKEN=paste-your-token-here" | sudo tee /etc/threatmap.env
sudo chmod 600 /etc/threatmap.env

sudo cp threatmap.service /etc/systemd/system/threatmap.service
sudo systemctl daemon-reload
sudo systemctl enable --now threatmap
journalctl -u threatmap -f      # watch the log; Ctrl+C to stop watching
```

### Option C: run it by hand (for a quick try)
```bash
cd electonics/threatmap/server
python3 -m venv .venv && .venv/bin/pip install -r requirements.txt
TM_TOKEN=paste-your-token-here .venv/bin/python -m threatmap_server
```
It stops when you close the terminal.

## Step 3: check that it works
On first start the server downloads the free DB-IP GeoIP database (about 60 MB), then loads the feeds. After
about two minutes:
```bash
curl -H "Authorization: Bearer paste-your-token-here" http://localhost:8080/api/health
```
You should see `"ok":true` and about `"feeds":{"enabled":29,"ok":29}`. You can also open
`http://SERVER-IP:8080/?token=paste-your-token-here` in a browser: the same map is there as a web page.

Find the server's address on your network with `hostname -I` (the first number, for example `192.168.1.20`).

## Step 4: open the firewall (if there is one)
```bash
sudo ufw allow from 192.168.0.0/16 to any port 8080 proto tcp   # home network only
```
On a VPS where you add HTTPS (step 6), open 80 and 443 instead and keep 8080 closed.

## Step 5: set up the app
1. On your phone, download
   [ThreatMap.apk](https://github.com/AICodePlace/electonics/releases/download/threatmap-latest/ThreatMap.apk)
   and open it. Android may ask you to allow installs from your browser: allow it once.
2. The app opens **Settings** the first time (later: the **Settings** tab).
3. **Server address:** `192.168.1.20:8080` (your server's IP), or `https://map.example.com` if you set up HTTPS.
4. **Token:** the token from step 1.
5. Tap **Test**. It should say *Connected. 29 of 29 feeds online.* Then tap **Save and connect**.

The address and token are stored on the phone and can be changed at any time in **Settings**. The same screen sets
the number of arcs on screen, the arc speed, "only show IPs new in their feed", and keeping the screen on.

## Step 6 (optional): reach it from anywhere
**Easiest: a VPN.** Install [Tailscale](https://tailscale.com/) on the server and the phone, then use the server's
Tailscale address (`100.x.y.z:8080`) in the app. Nothing is exposed to the internet.

**Or HTTPS on a VPS** with [Caddy](https://caddyserver.com/), which gets certificates by itself. Point a domain
(for example `map.example.com`) at the server, then:
```bash
sudo apt install -y caddy
echo 'map.example.com {
    reverse_proxy localhost:8080
}' | sudo tee /etc/caddy/Caddyfile
sudo systemctl reload caddy
sudo ufw allow 80,443/tcp
```
In the app use `https://map.example.com`. WebSockets pass through Caddy with no extra settings.
Do not forward port 8080 on your router: it is plain HTTP, so the token would cross the internet unencrypted.

## Settings
Put these in `.env` (Docker) or `/etc/threatmap.env` (systemd), then restart.

| Variable | Default | Meaning |
|---|---|---|
| `TM_TOKEN` | *(none)* | Shared secret with the app. |
| `TM_PORT` | `8080` | Port to listen on. |
| `TM_EVENTS_PER_SECOND` | `6` | How many attacks per second are sent to the app. |
| `TM_POLL_SCALE` | `1` | `2` = check the feeds half as often. |
| `TM_FEEDS_DISABLED` | | Feed ids to turn off, comma-separated (ids are in the app's Feeds tab and `/api/feeds`). |
| `ABUSEIPDB_KEY` | | Adds the AbuseIPDB feed. Free key: [abuseipdb.com/register](https://www.abuseipdb.com/register). |
| `ABUSECH_AUTH_KEY` | | Adds URLhaus and ThreatFox. Free key: [auth.abuse.ch](https://auth.abuse.ch/). |
| `OTX_KEY` | | Adds AlienVault OTX. Free key: [otx.alienvault.com](https://otx.alienvault.com/). |

Restart: `docker compose up -d` (Docker) or `sudo systemctl restart threatmap` (systemd).
All settings are listed in [README.md](README.md#settings-environment-variables).

## Updating
- **App:** download the APK again from the same link and open it; it installs over the old one and keeps your settings.
- **Server, Docker:** `git pull && docker compose up -d --build` in `threatmap/server`.
- **Server, systemd:**
  ```bash
  cd /opt/threatmap-src && sudo git pull
  sudo cp -r threatmap/server/. /opt/threatmap/server/
  sudo /opt/threatmap/server/.venv/bin/pip install -r /opt/threatmap/server/requirements.txt
  sudo chown -R threatmap:threatmap /opt/threatmap && sudo systemctl restart threatmap
  ```

## Troubleshooting
| What you see | What to do |
|---|---|
| App: *Cannot reach the server* | Phone and server on the same Wi-Fi? Right IP and port? Firewall open (step 4)? Try `http://IP:8080/` in the phone's browser. |
| App: *the token is wrong* | The token in the app must match `TM_TOKEN` exactly. |
| App connects but the map stays empty for a minute | Normal on the server's first start: it is downloading the GeoIP database. |
| A feed shows an error in the Feeds tab | Feeds are sometimes down or rate-limit. The server keeps the last good data and retries every 5 minutes. |
| `No GeoIP database yet` in the log | The server could not reach download.db-ip.com. It retries every 10 minutes. Or download a `.mmdb` yourself and set `TM_GEOIP_DB=/path/to/file.mmdb`. |
| High memory on a small device | Turn off the biggest feeds: `TM_FEEDS_DISABLED=blocklist_net_ua,abuseipdb_top,malicious_ip_aggr` (about half the memory). |
