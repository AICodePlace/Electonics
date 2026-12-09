# PageKeeper — Ubuntu setup guide (desktop app + sync server)

This guide is written for an **agent setting PageKeeper up on an Ubuntu laptop/server**.
Commands are copy‑pasteable and non‑interactive where possible. Run them as the normal
user (use `sudo` only where shown).

PageKeeper is a "read‑it‑later" app: save web pages, read them offline. It runs on
Android (phone) and on Ubuntu/Linux (desktop), and the two can share a library through a
small self‑hosted **sync server**.

- **Repo:** `AICodePlace/Electonics` — the desktop app is in `pagekeeperdesktop/`, the sync
  server is in `pagekeepersync/`.
- **Android APK (phone):**
  <https://github.com/AICodePlace/Electonics/releases/download/pagekeeper-latest/PageKeeper.apk>

There are three independent pieces; install what you need:
1. **Desktop app** on this Ubuntu machine — Part A.
2. **Sync server** (run it on an always‑on machine: this one, a home server, or a VPS) — Part B.
3. **Connect** the desktop app and the phone to the server — Part C.

---

## Part A — Install the PageKeeper desktop app on Ubuntu

### A.1 Prerequisites

Needs Python 3.9+, `venv`, and a Chromium/Chrome browser (the app window is a Chromium
`--app` window; it falls back to the default browser if needed).

```sh
sudo apt-get update
sudo apt-get install -y python3 python3-venv python3-pip git chromium-browser
```

> Notes
> - On some Ubuntu versions the package is `chromium` instead of `chromium-browser`
>   (`sudo apt-get install -y chromium`). Google Chrome also works if already installed.
> - `lxml` installs as a prebuilt wheel on current pip, so no compiler is normally needed.
>   If `pip install lxml` ever fails to build, run:
>   `sudo apt-get install -y libxml2-dev libxslt1-dev python3-dev build-essential`.

### A.2 Get the code

```sh
git clone https://github.com/AICodePlace/Electonics.git
cd Electonics/pagekeeperdesktop
```

(If the repo is already cloned, just `cd` into `pagekeeperdesktop` and `git pull`.)

### A.3 Run it

`run.sh` creates a local virtualenv on first launch, installs the Python dependencies,
and starts the app:

```sh
./run.sh
```

First run prints "setting up…" while it builds `.venv/` and installs
`requests`, `readability-lxml`, `beautifulsoup4`, `lxml`. After that it opens the
PageKeeper window. Subsequent launches are instant.

- The library is stored at `~/.local/share/pagekeeper/` — one folder per page, identical
  in format to the phone, so phone/desktop `.zip` import‑export and server sync all work.
- Everything runs locally: the app serves its UI on `127.0.0.1` only; nothing is exposed
  off the machine unless you set up the sync server (Part B).

### A.4 (Optional) Add a desktop launcher / app menu entry

```sh
cd ~/Electonics/pagekeeperdesktop   # adjust if cloned elsewhere
install -Dm644 pagekeeper-desktop.desktop ~/.local/share/applications/pagekeeper.desktop
sed -i "s|/PATH/TO/pagekeeperdesktop/run.sh|$PWD/run.sh|" ~/.local/share/applications/pagekeeper.desktop
update-desktop-database ~/.local/share/applications 2>/dev/null || true
```

"PageKeeper" will now appear in the app menu.

### A.5 Verify

```sh
# App window opens, and a local server is listening on 127.0.0.1:
./run.sh &
sleep 4
curl -s "$(ss -ltnp 2>/dev/null | grep -o '127.0.0.1:[0-9]*' | head -1)/api/list" | head -c 200; echo
```

A JSON array (even `[]` on a fresh install) means the app backend is healthy.

---

## Part B — Install the PageKeeper sync server

Run this on a machine that's **always on** and reachable by your devices (the Ubuntu
laptop itself, a home server, or a VPS). It stores the central copy of your library and
speaks a tiny REST API. **Last‑write‑wins per page**, and **deleting a page in an app
removes it everywhere**; a page present on only one device is copied to the others.

### B.1 Pick a shared token

Every device and the server use the same secret token. Generate one and keep it private:

```sh
openssl rand -hex 24
```

### B.2 Option 1 — Docker Compose (recommended)

Prerequisites:

```sh
sudo apt-get update
sudo apt-get install -y docker.io docker-compose-plugin
sudo systemctl enable --now docker
# optional: run docker without sudo (log out/in afterwards)
sudo usermod -aG docker "$USER"
```

Start it:

```sh
cd ~/Electonics/pagekeepersync          # adjust path if needed
echo "PAGEKEEPER_TOKEN=$(openssl rand -hex 24)" > .env   # keep this file private
docker compose up -d --build
cat .env                                 # <-- note the token; you'll enter it in the apps
```

- The library persists in the named Docker volume `pagekeeper-data` (survives restarts/rebuilds).
- `restart: unless-stopped` is set, so it comes back after a reboot.
- To change the port, edit the `ports:` line in `docker-compose.yml` (e.g. `"9000:8000"`).

Manage it:

```sh
docker compose logs -f       # view logs
docker compose down          # stop
docker compose up -d         # start
```

### B.3 Option 2 — Plain Python + systemd (no Docker)

The server is a single stdlib‑only file, so Docker is optional.

```sh
cd ~/Electonics/pagekeepersync
TOKEN="$(openssl rand -hex 24)"; echo "token: $TOKEN"   # save this

# quick test run (Ctrl‑C to stop):
PAGEKEEPER_TOKEN="$TOKEN" PAGEKEEPER_DATA="$HOME/.local/share/pagekeeper-sync" \
  python3 server.py
```

To run it as a service that survives reboots, create a systemd unit (replace `YOUR_TOKEN`
and the user/path if different):

```sh
sudo tee /etc/systemd/system/pagekeeper-sync.service >/dev/null <<EOF
[Unit]
Description=PageKeeper Sync server
After=network.target

[Service]
User=$USER
Environment=PAGEKEEPER_TOKEN=YOUR_TOKEN
Environment=PAGEKEEPER_DATA=$HOME/.local/share/pagekeeper-sync
Environment=PAGEKEEPER_PORT=8000
ExecStart=/usr/bin/python3 $HOME/Electonics/pagekeepersync/server.py
Restart=unless-stopped

[Install]
WantedBy=multi-user.target
EOF

sudo systemctl daemon-reload
sudo systemctl enable --now pagekeeper-sync
systemctl status pagekeeper-sync --no-pager
```

### B.4 Put it behind HTTPS (recommended if reachable from the internet)

The token is sent on every request, so don't expose plain port 8000 to the internet.
Terminate TLS with a reverse proxy. Example with Caddy (automatic certificates):

```sh
sudo apt-get install -y caddy
sudo tee /etc/caddy/Caddyfile >/dev/null <<'EOF'
sync.example.com {
    reverse_proxy 127.0.0.1:8000
}
EOF
sudo systemctl reload caddy
```

Then devices use `sync.example.com` (or `https://sync.example.com`) as the server address.
On a purely local network (LAN) you can skip this and use `IP:8000` directly.

### B.5 Verify the server

```sh
# Health (no auth):
curl -s http://127.0.0.1:8000/health            # -> {"ok": true}

# Manifest (needs the token — use your real token):
curl -s -H "Authorization: Bearer YOUR_TOKEN" http://127.0.0.1:8000/manifest
# -> {"pages": {...}, "tombstones": {...}}

# A wrong token must be rejected:
curl -s -o /dev/null -w "%{http_code}\n" -H "Authorization: Bearer wrong" \
  http://127.0.0.1:8000/manifest                # -> 401
```

Find the machine's LAN address to use from other devices: `hostname -I`.

---

## Part C — Connect the apps to the server

Do this on **each** device (the Ubuntu desktop app and the phone). Use the **same**
server address and the **same** token everywhere.

1. Open **⚙ (gear) → Backup & sync** in the header.
2. Under **Sync server**, enter:
   - **Address:** `host:port` (e.g. `192.168.1.50:8000`) or your HTTPS domain
     (e.g. `sync.example.com`).
   - **Shared token:** the token from `.env` / your systemd unit.
3. Tap **Save**, then **Sync now**. The status line shows the result
   (e.g. "Synced · 2 in, 0 out").

After **Sync now**, the status line shows exactly what moved (e.g. "Synced · 2
received · 1 sent"). Both apps also sync automatically in the background (about
hourly). From then on:

- Saving a page on one device makes it appear on the others on the next sync.
- **Deleting a page in an app removes it from the server and the other devices.**
- A page that exists on only one device is copied to the others, so every app ends up
  with every page.

### Browse the server library in a browser (view only)

The sync server also serves a **read-only web view** — open the server address in any
browser (`http://<server>:8000/`, or your HTTPS domain), enter the token once, and you
get a clean, read-only list of everything stored, each page opening in a reader. It
never changes or deletes anything. The **View server library** button in each app's
**Backup & sync** sheet opens this same view.

### Phone (Android)

Install the APK from:
<https://github.com/AICodePlace/Electonics/releases/download/pagekeeper-latest/PageKeeper.apk>
(enable "install unknown apps" for your browser/file manager if prompted), then do Part C
in the phone app. The `.zip` **Export/Import** in the same sheet is an alternative/one‑off
way to move a library between devices without a server.

---

## Backups

The whole library is just files under the data directory — copy it to back up.

```sh
# Docker server volume:
docker run --rm -v pagekeeper-data:/data -v "$PWD":/out alpine \
  tar czf /out/pagekeeper-backup.tgz -C /data .

# Plain Python server or the desktop app (adjust the path):
tar czf pagekeeper-backup.tgz -C "$HOME/.local/share" pagekeeper-sync   # server
tar czf pagekeeper-desktop-backup.tgz -C "$HOME/.local/share" pagekeeper # desktop app
```

## Troubleshooting

- **App window doesn't open:** make sure `chromium-browser` (or `chromium`/Chrome) is
  installed; otherwise the app falls back to your default browser — look for a new tab.
- **`pip install lxml` fails to build:** `sudo apt-get install -y libxml2-dev libxslt1-dev python3-dev build-essential`, then delete `.venv` and run `./run.sh` again.
- **Sync says "wrong token":** the app's token doesn't match the server's — re‑enter it on
  the device; they must be byte‑for‑byte identical.
- **Sync says it can't connect:** check the address/port, that the server is running
  (`curl .../health`), and that any firewall allows the port (`sudo ufw allow 8000/tcp`).
- **Docker permission denied:** add yourself to the `docker` group (B.2) and re‑login, or
  prefix commands with `sudo`.
