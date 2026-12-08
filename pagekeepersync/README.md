# PageKeeper Sync

A tiny, self-hosted server that keeps your PageKeeper library in sync across your
phone and desktop. You run it on a server (or any always-on machine) you control,
point both apps at it, and your saved pages flow between them.

- **Add-only.** Every page carries an `updatedAt` time and the newest version of a
  page wins, so edits propagate. A page that exists on one device and not the other
  is simply copied across. Sync **never deletes** — removing a page in an app is
  local only, and if another synced device still has it, it comes back on the next
  sync. Nothing is ever lost through syncing.
- **Single user, one shared token.** Every request must carry the same secret
  token. Keep it private; anyone with it can read and change your library.
- **No dependencies.** Pure Python standard library — one file, `server.py`.

## 1. Pick a token

Generate a strong shared secret (used by the server and by every device):

```sh
openssl rand -hex 24
```

## 2. Run it

### With Docker Compose (recommended)

```sh
cd pagekeepersync
echo "PAGEKEEPER_TOKEN=$(openssl rand -hex 24)" > .env   # keep this file private
docker compose up -d --build
```

The library is stored in the named volume `pagekeeper-data` (survives restarts and
rebuilds). To see your token again: `cat .env`.

### With plain Docker

```sh
docker build -t pagekeeper-sync pagekeepersync
docker run -d --name pagekeeper-sync --restart unless-stopped \
  -p 8000:8000 \
  -e PAGEKEEPER_TOKEN="your-token-here" \
  -v pagekeeper-data:/data \
  pagekeeper-sync
```

### Without Docker (Python 3.8+)

```sh
export PAGEKEEPER_TOKEN="your-token-here"
export PAGEKEEPER_DATA=./data        # optional, default ./data
python3 pagekeepersync/server.py
```

## 3. Put it behind HTTPS (strongly recommended)

The token is sent on every request, so run the server behind a reverse proxy with
TLS (Caddy, nginx, Traefik) rather than exposing port 8000 directly to the internet.
Example with Caddy:

```
sync.example.com {
    reverse_proxy 127.0.0.1:8000
}
```

Then use `sync.example.com` (or `https://sync.example.com`) as the server address
in the apps.

## 4. Point the apps at it

**Android** and **Desktop**: open **Settings → Backup & sync**, enter the server
address (`host:port`, or your HTTPS domain) and the same shared token, then tap
**Sync now**. The desktop app and the phone also sync in the background on their own.

## Configuration

| Env var | Default | Meaning |
|---|---|---|
| `PAGEKEEPER_TOKEN` | *(required)* | Shared secret every device must send. |
| `PAGEKEEPER_DATA` | `./data` (`/data` in Docker) | Where the library is stored. |
| `PAGEKEEPER_PORT` | `8000` | Port to listen on. |
| `PAGEKEEPER_HOST` | `0.0.0.0` | Interface to bind. |

## API

All requests authenticate with `Authorization: Bearer <token>` (or `X-PK-Token: <token>`).

| Method & path | Purpose |
|---|---|
| `GET /health` | Liveness check (`{"ok": true}`), no auth. |
| `GET /manifest` | `{"pages": {id: updatedAt}}` |
| `GET /page/<id>` | Zip of that page's files. |
| `PUT /page/<id>` | Upload a page zip; header `X-Updated-At: <ms>`. |

There is no delete endpoint: the library is add-only by design.

## Backups

Everything lives under the data directory (the `pagekeeper-data` volume in Docker).
Copy it to back up, e.g.:

```sh
docker run --rm -v pagekeeper-data:/data -v "$PWD":/out alpine \
  tar czf /out/pagekeeper-backup.tgz -C /data .
```
