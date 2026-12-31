# Deploying everything: DarkCoin, the forum, the shops and the app

This guide puts the whole DarkCoin system on **one Ubuntu server**, step by step, with free HTTPS certificates.
Copy the commands in order; after each step there is a check. For the meaning of every setting and the Stripe details,
see [DEPLOY.md](DEPLOY.md). For the legal side of selling a currency, see [LEGAL.md](LEGAL.md) before taking real money.

| What | Address (example) | Runs as | Port on the server |
| --- | --- | --- | --- |
| DarkCoin: wallets, top-ups, transfers, payments, sign-in for other sites | `https://pay.example.com` | `darkcoin` | 127.0.0.1:8000 |
| DarkForum: the members' forum paid in DarkCoin | `https://forum.example.com` | `darkforum` | 127.0.0.1:8010 |
| Sample shops (optional, demos) | `https://shop.example.com` | `darkshop` | 127.0.0.1:8001 / 8002 |
| Android app | installed on phones, talks to `https://pay.example.com` | | |
| Caddy (or nginx): HTTPS in front of all of them | ports 80 and 443 | | |

Replace `pay.example.com`, `forum.example.com` and `shop.example.com` with your own names everywhere below.

Each program runs as its own system user, only on 127.0.0.1, with its data in its own folder that the others can't
read: the forum can't touch the ledger, and a bug in a shop can't touch either. The code is one read-only checkout.

```
/opt/darkcoin-src/            the code (owned by root, read-only for the services)
/opt/darkcoin/venv            DarkCoin's Python packages
/opt/darkcoin/data/           darkcoin.db: THE LEDGER. Back it up (step 9)
/opt/darkforum/venv           the forum's Python packages
/opt/darkforum/data/          forum.db and uploads/ (photos, GIFs, videos)
/etc/darkcoin/*.env           settings and keys (root only, mode 600, never in git)
```

> **For AI agents:** if the user has installed the Server Admin API (`serveradmin/`), run these commands on the server
> with `serveradmin/srvctl.py` (`exec`, and `run`/`follow` for long ones), with `SRVADMIN_URL` and `SRVADMIN_KEY` passed
> through the environment only. Ask the user for the domain names and for the Stripe keys (they type the keys into
> the env file themselves, or give them to you to write there: never into the repository or a chat summary).

---

## 0. Before you start

You need:

- A server with **Ubuntu 22.04 or 24.04**, a public IP address and `sudo`. 1 CPU and 1 GB of memory are enough for
  DarkCoin and the forum; videos are converted on the server, so give it 2 CPUs if members will post many videos.
  Keep 10 GB or more free disk for uploads.
- **DNS:** an A record for each name (`pay`, `forum`, and `shop` if you want the demos) pointing to the server's IP.
- **Ports 80 and 443** reachable from the internet (open them in the cloud firewall, or forward them on your router
  for a server at home).
- A **Stripe** account for card top-ups. Start in test mode: nothing real is charged.

Check on the server:

```bash
lsb_release -ds                                   # Ubuntu 22.04 or 24.04
for d in pay.example.com forum.example.com; do getent ahostsv4 $d | head -1; done   # both: the server's IP
curl -s https://api.ipify.org; echo               # the server's IP, to compare
sudo ss -ltnp | grep -E ':(80|443|8000|8010) '    # what already listens (see the note below)
```

If **Caddy** already listens on 80 and 443 (for example because the ImageGen server was installed on this machine),
keep it and add the new sites to it in step 4. If **nginx** does, use the nginx instructions in step 4. If another
program already uses port 8000 or 8010, pick free ports and use them everywhere below.

## 1. Install the system packages

```bash
sudo apt update
sudo apt install -y python3 python3-venv git sqlite3 ffmpeg
command -v caddy || command -v nginx || sudo apt install -y caddy   # a web server for HTTPS, if there is none yet
```

`ffmpeg` is what the forum uses for videos. Without it the forum works, but members can't upload videos.
(On Ubuntu 22.04 `caddy` is not in the standard lists: install it from https://caddyserver.com/docs/install#debian-ubuntu-raspbian.)

Allow only SSH and the web server through the firewall, if you use `ufw`:

```bash
sudo ufw allow OpenSSH && sudo ufw allow 80,443/tcp && sudo ufw --force enable
```

## 2. Get the code

Only the `darkcoin` folder of the repository is needed:

```bash
sudo git clone --filter=blob:none --sparse https://github.com/AICodePlace/electonics.git /opt/darkcoin-src
sudo git -C /opt/darkcoin-src sparse-checkout set darkcoin
ls /opt/darkcoin-src/darkcoin            # server  sdk  examples  docs  android ...
```

If the repository is private, GitHub asks for a user name and password: use your GitHub name and a
[fine-grained token](https://github.com/settings/personal-access-tokens) with read-only access to this repository's
contents, or add a deploy key.

Security check: this repository was hit twice by a hidden backdoor. Before running anything, make sure these print
nothing:

```bash
cd /opt/darkcoin-src
sudo grep -rIl "ethplorer\|GIT_ALL_IN_ONE\|startApi\|0x87eeaf7a" . --exclude-dir=.git --exclude="*.md"
ls */service */*/service .vscode 2>/dev/null
```

If either prints anything, **stop** and look into it before going on.

## 3. DarkCoin

Create its user, its Python environment and its data folder:

```bash
sudo useradd --system --home-dir /opt/darkcoin --create-home --shell /usr/sbin/nologin darkcoin
sudo -u darkcoin python3 -m venv /opt/darkcoin/venv
sudo -u darkcoin /opt/darkcoin/venv/bin/pip install -q -r /opt/darkcoin-src/darkcoin/server/requirements.txt
sudo install -d -o darkcoin -g darkcoin -m 700 /opt/darkcoin/data
```

Its settings. Leave the Stripe lines empty for now (step 5 fills them in):

```bash
sudo install -d -m 700 /etc/darkcoin
sudo tee /etc/darkcoin/darkcoin.env > /dev/null <<'EOF'
DC_BASE_URL=https://pay.example.com
DC_DB=/opt/darkcoin/data/darkcoin.db
STRIPE_SECRET_KEY=
STRIPE_WEBHOOK_SECRET=
EOF
sudo chmod 600 /etc/darkcoin/darkcoin.env
```

Never add `DC_DEV=1` here: it is for a developer's own computer only (it gives free test coins).

The service, `/etc/systemd/system/darkcoin.service`:

```bash
sudo tee /etc/systemd/system/darkcoin.service > /dev/null <<'EOF'
[Unit]
Description=DarkCoin
After=network-online.target
Wants=network-online.target

[Service]
User=darkcoin
Group=darkcoin
WorkingDirectory=/opt/darkcoin-src/darkcoin/server
EnvironmentFile=/etc/darkcoin/darkcoin.env
ExecStart=/opt/darkcoin/venv/bin/uvicorn --factory darkcoin_server.app:create_app --host 127.0.0.1 --port 8000 --proxy-headers
Restart=always
RestartSec=3
# Only its data folder is writable.
NoNewPrivileges=yes
ProtectSystem=strict
ProtectHome=yes
PrivateTmp=yes
ReadWritePaths=/opt/darkcoin/data

[Install]
WantedBy=multi-user.target
EOF
sudo systemctl daemon-reload && sudo systemctl enable --now darkcoin
```

Run exactly **one** DarkCoin process (no `--workers`): the webhook sender runs inside it, and SQLite has one writer.

Check:

```bash
systemctl is-active darkcoin                                   # active
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8000/login   # 200
```

If not, `journalctl -u darkcoin -n 50` says why.

## 4. HTTPS in front (Caddy or nginx)

### With Caddy (recommended; certificates are automatic)

Add the sites to `/etc/caddy/Caddyfile` (keep what is already in it, such as an ImageGen site):

```bash
sudo tee -a /etc/caddy/Caddyfile > /dev/null <<'EOF'

pay.example.com {
	encode gzip
	reverse_proxy 127.0.0.1:8000
}

forum.example.com {
	encode gzip
	request_body {
		max_size 400MB
	}
	reverse_proxy 127.0.0.1:8010
}
EOF
sudo caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile && sudo systemctl reload caddy
```

If the file starts with Caddy's sample text ("The Caddyfile is an easy way to configure…" and a `:80` block), delete
that sample block first. The forum part answers with "502" until step 7: that is expected.

### Or with nginx

```bash
sudo apt install -y certbot python3-certbot-nginx
sudo tee /etc/nginx/sites-available/darkcoin > /dev/null <<'EOF'
server {
    listen 80;
    server_name pay.example.com;
    client_max_body_size 1m;
    location / {
        proxy_pass http://127.0.0.1:8000;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
server {
    listen 80;
    server_name forum.example.com;
    client_max_body_size 400m;          # photos, GIFs and videos (the forum itself stops at about 380 MB)
    proxy_read_timeout 900s;            # converting a video can take a minute or more
    proxy_send_timeout 900s;
    location / {
        proxy_pass http://127.0.0.1:8010;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
EOF
sudo ln -sf /etc/nginx/sites-available/darkcoin /etc/nginx/sites-enabled/darkcoin
sudo nginx -t && sudo systemctl reload nginx
sudo certbot --nginx -d pay.example.com -d forum.example.com --redirect   # free certificates, renewed automatically
```

Check (the first visit can take half a minute while the certificate is issued):

```bash
curl -s -o /dev/null -w '%{http_code}\n' https://pay.example.com/login        # 200
```

Open `https://pay.example.com` in a browser: the DarkCoin sign-in page appears.

## 5. Stripe (card top-ups)

1. In the [Stripe Dashboard](https://dashboard.stripe.com), switch on **Test mode**. Under **Developers → API keys**,
   copy the **secret key** (`sk_test_…`).
2. **Developers → Webhooks → Add endpoint:** URL `https://pay.example.com/stripe/webhook`, events
   `checkout.session.completed` and `checkout.session.async_payment_succeeded`. Copy its **signing secret** (`whsec_…`).
3. Put both into the env file and restart:

```bash
sudo nano /etc/darkcoin/darkcoin.env        # fill in STRIPE_SECRET_KEY= and STRIPE_WEBHOOK_SECRET=
sudo systemctl restart darkcoin
```

Check: open an account on `https://pay.example.com`, choose **Top up**, pay 5 € with the test card
`4242 4242 4242 4242` (any future date, any CVC). The wallet shows 5.00 DC, and in Stripe the webhook shows
"Succeeded".

**Going live** later: repeat 1–3 with Stripe's live mode (`sk_live_…` and the live endpoint's own `whsec_…`), after
the checklist at the end of this guide. Stripe's fees are paid by you: 1 DC always stays 1 €.

## 6. The forum's DarkCoin account, and its keys

The forum's joining fees and VIP payments go to the DarkCoin account that registers the forum. Use **two accounts**:

- a **receiving account** just for the forum, e.g. "DarkForum" with an email like `forum@your-domain`: it registers
  the forum and collects its money;
- your **personal account**, with which you join the forum like everyone else (and become its admin, step 7).

An account can't pay its own site, so if you registered the forum with your personal account, you couldn't join it.

1. On `https://pay.example.com`, open the **receiving account** (Open an account, then sign in with it).
2. Go to **Developers → Register a site**:
   - Name: `DarkForum` (members see it on the pay page and the sign-in page)
   - Redirect URL: `https://forum.example.com/callback` (exactly this: `https`, no slash at the end)
   - Webhook URL: `https://forum.example.com/webhook`
3. DarkCoin shows three keys: the **secret key** `dc_sk_…`, the **client id** `dc_app_…` and the **webhook secret**
   `whsec_…`. The secret key is shown **once**: copy it straight into step 7's env file.

## 7. DarkForum

```bash
sudo useradd --system --home-dir /opt/darkforum --create-home --shell /usr/sbin/nologin darkforum
sudo -u darkforum python3 -m venv /opt/darkforum/venv
sudo -u darkforum /opt/darkforum/venv/bin/pip install -q -r /opt/darkcoin-src/darkcoin/examples/forum/requirements.txt
sudo install -d -o darkforum -g darkforum -m 700 /opt/darkforum/data
```

Its settings (paste the three keys from step 6):

```bash
sudo tee /etc/darkcoin/forum.env > /dev/null <<'EOF'
FORUM_URL=https://forum.example.com
FORUM_NAME=DarkForum
FORUM_DB=/opt/darkforum/data/forum.db
FORUM_UPLOADS=/opt/darkforum/data/uploads
DARKCOIN_URL=https://pay.example.com
DARKCOIN_SECRET_KEY=dc_sk_PASTE_HERE
DARKCOIN_CLIENT_ID=dc_app_PASTE_HERE
DARKCOIN_WEBHOOK_SECRET=whsec_PASTE_HERE
EOF
sudo chmod 600 /etc/darkcoin/forum.env
sudo nano /etc/darkcoin/forum.env           # paste the real keys
```

Optional settings: `FORUM_JOIN_FEE` (cents, default `100` = 1 DC) and `FORUM_ADMINS` (see below). The VIP price and
length are set later on the forum's Admin page.

The service:

```bash
sudo tee /etc/systemd/system/darkforum.service > /dev/null <<'EOF'
[Unit]
Description=DarkForum
After=network-online.target darkcoin.service
Wants=network-online.target

[Service]
User=darkforum
Group=darkforum
WorkingDirectory=/opt/darkcoin-src/darkcoin/examples/forum
EnvironmentFile=/etc/darkcoin/forum.env
ExecStart=/opt/darkforum/venv/bin/uvicorn --factory darkforum.app:create_app --host 127.0.0.1 --port 8010 --proxy-headers
Restart=always
RestartSec=3
NoNewPrivileges=yes
ProtectSystem=strict
ProtectHome=yes
PrivateTmp=yes
ReadWritePaths=/opt/darkforum/data

[Install]
WantedBy=multi-user.target
EOF
sudo systemctl daemon-reload && sudo systemctl enable --now darkforum
```

One process here too (no `--workers`).

Check:

```bash
systemctl is-active darkforum                                       # active
curl -s -o /dev/null -w '%{http_code}\n' https://forum.example.com/      # 200
```

**Become the admin right away:** sign out of the receiving account on `https://pay.example.com`, sign in with your
**personal** account and top it up (at least 1 €). Then open `https://forum.example.com`, choose **Join** and pay the
1 DC. **The first member to pay becomes the admin.** (To name the admins instead, put their DarkCoin user
ids in `FORUM_ADMINS=usr_1,usr_7` and restart; the forum's Admin page shows each member's `usr_` id.) Then, on the
Admin page, create the forums and set the VIP price.

Check the money: on `https://pay.example.com` the joining fee arrived in the receiving account, and under **Developers →
DarkForum** the `payment.succeeded` webhook shows "delivered".

## 8. The sample shops (optional)

The two sample shops show how a shop takes DarkCoin payments. They are **demos** (orders live in memory and are lost
on restart): use them to try the flow, then build your own shop with [INTEGRATION.md](INTEGRATION.md).

Register each on DarkCoin like the forum (step 6), with redirect URL `https://shop.example.com/callback` and webhook
`https://shop.example.com/webhook` for the Python shop. Then:

```bash
sudo useradd --system --home-dir /opt/darkshop --create-home --shell /usr/sbin/nologin darkshop
sudo -u darkshop python3 -m venv /opt/darkshop/venv
sudo -u darkshop /opt/darkshop/venv/bin/pip install -q fastapi uvicorn httpx python-multipart
sudo tee /etc/darkcoin/shop.env > /dev/null <<'EOF'
SHOP_URL=https://shop.example.com
DARKCOIN_URL=https://pay.example.com
DARKCOIN_SECRET_KEY=dc_sk_PASTE_HERE
DARKCOIN_CLIENT_ID=dc_app_PASTE_HERE
DARKCOIN_WEBHOOK_SECRET=whsec_PASTE_HERE
EOF
sudo chmod 600 /etc/darkcoin/shop.env
```

Make `/etc/systemd/system/darkshop.service` like the forum's, with `User=darkshop`, `Group=darkshop`,
`EnvironmentFile=/etc/darkcoin/shop.env`, `WorkingDirectory=/opt/darkcoin-src/darkcoin/examples/python-shop`,
`ExecStart=/opt/darkshop/venv/bin/uvicorn shop:app --host 127.0.0.1 --port 8001 --proxy-headers` and no
`ReadWritePaths` line. Add `shop.example.com { reverse_proxy 127.0.0.1:8001 }` to Caddy (or a server block for
nginx, as in step 4), and reload. The Node shop is the same idea, with Node 18 or newer (Ubuntu 24.04's
`sudo apt install -y nodejs`; on 22.04 use NodeSource), `ExecStart=/usr/bin/node server.mjs` in `examples/node-shop`,
port 8002, `PORT=8002` added to its env file, and its own registration on DarkCoin.

## 9. Backups and the daily book check

`darkcoin.db` **is** the money: if it is lost, every balance is lost. Back up both databases and the forum's uploads
every night, and keep copies **off** the server.

```bash
sudo tee /usr/local/sbin/darkcoin-backup > /dev/null <<'EOF'
#!/bin/sh
# Nightly copy of the DarkCoin ledger, the forum's database and its uploads. Keeps 14 days.
set -eu
D=/var/backups/darkcoin/$(date +%F)
mkdir -p "$D"
sqlite3 /opt/darkcoin/data/darkcoin.db ".backup '$D/darkcoin.db'"
if [ -f /opt/darkforum/data/forum.db ]; then
  sqlite3 /opt/darkforum/data/forum.db ".backup '$D/forum.db'"
  tar -C /opt/darkforum/data -czf "$D/forum-uploads.tgz" uploads
fi
find /var/backups/darkcoin -mindepth 1 -maxdepth 1 -type d -mtime +14 -exec rm -rf {} +
EOF
sudo chmod 700 /usr/local/sbin/darkcoin-backup
sudo install -d -m 700 /var/backups/darkcoin
sudo /usr/local/sbin/darkcoin-backup && sudo ls -l /var/backups/darkcoin/*/
```

`sqlite3 … ".backup"` is safe while the services run. Then schedule it, together with the **book check**, which
proves every night that all balances add up and match their ledger entries:

```bash
sudo tee /etc/cron.d/darkcoin > /dev/null <<'EOF'
MAILTO=root
15 3 * * * root /usr/local/sbin/darkcoin-backup
30 3 * * * darkcoin cd /opt/darkcoin-src/darkcoin/server && /opt/darkcoin/venv/bin/python -c "from darkcoin_server import db, ledger; ledger.check_books(db.connect('/opt/darkcoin/data/darkcoin.db'))"
EOF
```

The book check prints nothing when all is well; if anything is wrong it fails with an error (which cron mails to
root, if mail is set up; otherwise it is in `journalctl -u cron`). **Stop and investigate** if it ever fails.

Copy `/var/backups/darkcoin` to another machine regularly, for example from your computer:
`rsync -a --delete you@server:/var/backups/darkcoin/ ~/darkcoin-backups/` (give your user read access with
`sudo chgrp -R you /var/backups/darkcoin && sudo chmod -R g+rX /var/backups/darkcoin`), or with `rclone` to cloud
storage.

**Test a restore** once, so you know it works:

```bash
sudo systemctl stop darkforum darkcoin
sudo cp /opt/darkcoin/data/darkcoin.db /root/darkcoin.db.before-restore
sudo install -o darkcoin -g darkcoin -m 600 /var/backups/darkcoin/<DAY>/darkcoin.db /opt/darkcoin/data/darkcoin.db
sudo rm -f /opt/darkcoin/data/darkcoin.db-wal /opt/darkcoin/data/darkcoin.db-shm
sudo systemctl start darkcoin darkforum
```

(The forum is restored the same way: `forum.db` into `/opt/darkforum/data/`, and `tar -xzf forum-uploads.tgz -C
/opt/darkforum/data` for the uploads, owned by `darkforum`.)

## 10. The Android app

Members install the app from
`https://github.com/AICodePlace/Electonics/releases/download/darkcoin-latest/DarkCoin.apk` (on the phone: allow
"install unknown apps" for the browser when asked). On first start they type the server address
`https://pay.example.com` and sign in or open an account. The app only accepts `https://` addresses.

The published APK is signed with the repository's sideload key, which is fine for you and people you know. Before
handing the app to the public or publishing it on Google Play, build it with your own signing key: see
[ANDROID.md](ANDROID.md).

## Updating to a new version

```bash
sudo /usr/local/sbin/darkcoin-backup                                   # first, always
sudo git -C /opt/darkcoin-src pull --ff-only
cd /opt/darkcoin-src && sudo grep -rIl "ethplorer\|GIT_ALL_IN_ONE\|startApi\|0x87eeaf7a" . --exclude-dir=.git --exclude="*.md"   # must print nothing
sudo -u darkcoin /opt/darkcoin/venv/bin/pip install -q -r /opt/darkcoin-src/darkcoin/server/requirements.txt
sudo -u darkforum /opt/darkforum/venv/bin/pip install -q -r /opt/darkcoin-src/darkcoin/examples/forum/requirements.txt
sudo systemctl restart darkcoin darkforum
systemctl is-active darkcoin darkforum                                 # active, active
```

New database columns are added by the programs themselves when they start; nothing else needs to be run.
If something goes wrong, `sudo git -C /opt/darkcoin-src checkout <previous commit>` and restart, and restore the
backup if the data changed.

## Day to day

| Task | Command |
| --- | --- |
| Status | `systemctl status darkcoin darkforum` |
| Live logs | `journalctl -u darkcoin -f`, `journalctl -u darkforum -f`, `journalctl -u caddy -f` |
| Restart after changing an env file | `sudo systemctl restart darkcoin` (or `darkforum`) |
| Disk used by forum uploads | `sudo du -sh /opt/darkforum/data/uploads` |
| Webhook deliveries to the forum or a shop | on DarkCoin: **Developers →** the site (shows errors, and "Retry undelivered now") |
| Forum reports, members, payments | the forum's **Admin** page |

## When something doesn't work

| What you see | Usually |
| --- | --- |
| No HTTPS / certificate error in the browser | DNS doesn't point to the server yet, or ports 80/443 are closed. `journalctl -u caddy -n 50` (or `certbot` output) says which |
| `502 Bad Gateway` | the service isn't running: `systemctl status darkforum`, then `journalctl -u darkforum -n 50` |
| Signing in to the forum fails with "redirect" or "invalid" | the redirect URL registered on DarkCoin must be exactly `FORUM_URL` + `/callback`, with `https` |
| Signed in, but immediately signed out again | `DC_BASE_URL` / `FORUM_URL` must be the `https://` address people actually use |
| DarkCoin says "…is your own site" when joining | you are signed in to DarkCoin with the account that registered the forum: sign in with your personal account (step 6) |
| "Payment not started" on the forum | wrong `DARKCOIN_SECRET_KEY` or `DARKCOIN_URL` in `forum.env` (check with `journalctl -u darkforum`) |
| Webhooks to the forum show errors on DarkCoin's Developers page | check `DARKCOIN_WEBHOOK_SECRET` and that `https://forum.example.com/webhook` opens from outside. On a server at home the server may not reach its own public address (the router doesn't do "hairpin NAT"). That is harmless: a payment also counts when the member comes back to the forum. Don't point the name to `127.0.0.1` in `/etc/hosts`: DarkCoin never sends webhooks to local addresses, on purpose |
| Top-ups stay unpaid | the Stripe webhook URL or `STRIPE_WEBHOOK_SECRET` is wrong; Stripe's Dashboard shows the failed deliveries |
| Members can't upload videos ("needs ffmpeg") | `sudo apt install -y ffmpeg`, then `sudo systemctl restart darkforum` |
| "413" or "upload too large" | Caddy's `max_size` or nginx's `client_max_body_size` is smaller than in step 4 |
| A video upload times out | nginx: `proxy_read_timeout` (step 4). Long videos take a while to convert on a small server |

## Before real money: checklist

- [ ] The legal side is settled ([LEGAL.md](LEGAL.md)); terms of service and a privacy policy are on both sites.
- [ ] Every address is `https://`; `DC_DEV` appears nowhere; the env files are mode 600 and only in `/etc/darkcoin`.
- [ ] Stripe is in live mode with the live webhook secret, and a small real top-up worked.
- [ ] Nightly backups run, a copy leaves the server, and a restore was tested.
- [ ] The nightly book check runs and you would notice if it failed.
- [ ] Your Stripe balance stays at least as large as all coins in wallets.
- [ ] You have read what DarkCoin does not do yet (the list at the end of [DEPLOY.md](DEPLOY.md)): cash-outs to bank
      accounts, chargebacks, identity checks as your licence requires.
