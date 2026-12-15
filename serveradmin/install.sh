#!/bin/bash
# Installs the Server Admin API on Ubuntu: a key-protected HTTPS API that runs commands,
# long jobs (with a terminal if needed) and file transfers on this server, as the user who
# installs it. It gives the same power as an SSH login: keep the key secret.
#
#   sudo ./install.sh img.example.com                 # served at https://img.example.com/srvadmin
#   sudo ./install.sh img.example.com --sudo          # also let it run sudo without a password
#   sudo ./install.sh img.example.com --hours 8       # the API refuses all calls after 8 hours
#   sudo ./install.sh img.example.com --no-caddy      # you route /srvadmin/* to 127.0.0.1:8091 yourself
#
# Run it with sudo from your normal user account (not root). It can share the domain with the
# ImageGen backend (colabimagegen/backend/install.sh): each one adds its own route to Caddy.
set -euo pipefail

# ---- Caddy: one block per domain that imports /etc/caddy/routes/<domain>/*.caddy;
# ---- each service owns one route file in there. (Same function in colabimagegen/backend/install.sh.)
caddy_route() {  # <domain> <route-file-name> <route text>
  local d="$1" name="$2" route="$3" cf="${CADDYFILE:-/etc/caddy/Caddyfile}"
  local dir="${CADDY_ROUTES:-/etc/caddy/routes}/$1"
  if [ -z "${CADDYFILE:-}" ] && ! command -v caddy > /dev/null; then
    apt-get install -y -qq debian-keyring debian-archive-keyring apt-transport-https gnupg curl > /dev/null
    curl -1sLf https://dl.cloudsmith.io/public/caddy/stable/gpg.key \
      | gpg --dearmor --yes -o /usr/share/keyrings/caddy-stable-archive-keyring.gpg
    curl -1sLf https://dl.cloudsmith.io/public/caddy/stable/debian.deb.txt \
      > /etc/apt/sources.list.d/caddy-stable.list
    apt-get update -qq && apt-get install -y -qq caddy > /dev/null
  fi
  mkdir -p "$dir"
  printf '%s\n' "$route" > "$dir/$name"
  if [ -f "$cf" ] && grep -q "The Caddyfile is an easy way to configure" "$cf"; then
    cp "$cf" "$cf.bak.$(date +%s)"   # the stock example file (serves :80): replace it
    : > "$cf"
  fi
  touch "$cf"
  if ! grep -qF "import $dir/*.caddy" "$cf"; then
    cp "$cf" "$cf.bak.$(date +%s)"
    python3 - "$cf" "$d" "$dir" <<'PY'
import re, sys
cf, domain, rdir = sys.argv[1:]
text = open(cf).read()
imp = f"\timport {rdir}/*.caddy\n"
m = re.search(r"(?ms)^" + re.escape(domain) + r"\s*\{\n(.*?)^\}[ \t]*\n?", text)
if m:
    body = m.group(1)
    # An older ImageGen install proxied the whole domain here: move that to a route file.
    old = re.compile(r"(?m)^[ \t]*reverse_proxy 127\.0\.0\.1:8090[ \t]*\n")
    if old.search(body):
        body = old.sub("", body)
        with open(f"{rdir}/50-imggen.caddy", "w") as f:
            f.write("handle {\n\treverse_proxy 127.0.0.1:8090\n}\n")
    text = text[:m.start()] + f"{domain} {{\n{body}{imp}}}\n" + text[m.end():]
else:
    text = text.rstrip("\n") + ("\n\n" if text.strip() else "") + f"{domain} {{\n\tencode gzip\n{imp}}}\n"
open(cf, "w").write(text)
PY
  fi
  caddy validate --config "$cf" --adapter caddyfile > /dev/null 2>&1 \
    || { echo "!! Caddy rejected $cf:"; caddy validate --config "$cf" --adapter caddyfile; exit 1; }
  [ -n "${CADDYFILE:-}" ] && return 0
  systemctl reload caddy 2>/dev/null || systemctl restart caddy
  if command -v ufw > /dev/null && ufw status | grep -q "Status: active"; then
    ufw allow 80/tcp > /dev/null; ufw allow 443/tcp > /dev/null
  fi
}
[ -n "${CADDY_FUNCTION_ONLY:-}" ] && return 0   # tests source this file for caddy_route

DOMAIN="${1:-}"; shift || true
CADDY=1; SUDO=0; HOURS=""
while [ $# -gt 0 ]; do
  case "$1" in
    --no-caddy) CADDY=0 ;;
    --sudo) SUDO=1 ;;
    --hours) HOURS="${2:?--hours needs a number}"; shift ;;
    *) echo "Unknown option: $1"; exit 1 ;;
  esac
  shift
done
if [ -z "$DOMAIN" ] || [ "$(id -u)" != 0 ] || [ -z "${SUDO_USER:-}" ] || [ "$SUDO_USER" = root ]; then
  echo "Usage: sudo ./install.sh <your-domain> [--sudo] [--hours N] [--no-caddy]   (from your normal user)"
  exit 1
fi

RUN_USER="$SUDO_USER"
RUN_HOME="$(getent passwd "$RUN_USER" | cut -d: -f6)"
DIR="$(cd "$(dirname "$0")" && pwd)"
ENV_FILE=/etc/srvadmin.env
PORT=8091
as_user() { sudo -u "$RUN_USER" -H bash -lc "$*"; }


echo "==> Packages"
apt-get update -qq
apt-get install -y -qq python3 python3-venv python3-pip curl ca-certificates > /dev/null

echo "==> Python environment"
as_user "python3 -m venv '$DIR/.venv' && '$DIR/.venv/bin/pip' install -q --upgrade pip && \
         '$DIR/.venv/bin/pip' install -q -r '$DIR/requirements.txt'"

echo "==> Settings in $ENV_FILE"
if [ ! -f "$ENV_FILE" ]; then
  cat > "$ENV_FILE" <<EOF
# Server Admin API. Restart after changes: sudo systemctl restart srvadmin
SRVADMIN_DATA=$RUN_HOME/.local/share/srvadmin
# After this time (server local time, ISO format) every call is refused:
SRVADMIN_EXPIRES_AT=
EOF
fi
if ! grep -q "^SRVADMIN_KEY=." "$ENV_FILE"; then   # first install, or the key line was deleted
  sed -i '/^SRVADMIN_KEY=/d' "$ENV_FILE"
  echo "SRVADMIN_KEY=$(python3 -c "import secrets;print('sa-' + secrets.token_urlsafe(36))")" >> "$ENV_FILE"
fi
if [ -n "$HOURS" ]; then
  EXP="$(date -d "+$HOURS hours" +%Y-%m-%dT%H:%M:%S)"
  sed -i "s/^SRVADMIN_EXPIRES_AT=.*/SRVADMIN_EXPIRES_AT=$EXP/" "$ENV_FILE"
fi
chown root:root "$ENV_FILE"   # systemd reads it as root; the service user and the API can't
chmod 600 "$ENV_FILE"

SUDOERS=/etc/sudoers.d/srvadmin
if [ "$SUDO" = 1 ]; then
  echo "==> sudo without password for $RUN_USER (remove: sudo rm $SUDOERS)"
  echo "$RUN_USER ALL=(ALL) NOPASSWD: ALL" > "$SUDOERS.tmp"
  chmod 440 "$SUDOERS.tmp"
  visudo -cf "$SUDOERS.tmp" > /dev/null && mv "$SUDOERS.tmp" "$SUDOERS"
fi

echo "==> systemd service srvadmin"
cat > /etc/systemd/system/srvadmin.service <<EOF
[Unit]
Description=Server Admin API
After=network-online.target
Wants=network-online.target

[Service]
User=$RUN_USER
WorkingDirectory=$DIR
EnvironmentFile=$ENV_FILE
Environment=PATH=$RUN_HOME/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
Environment=PYTHONUNBUFFERED=1
ExecStart=$DIR/.venv/bin/python -m uvicorn app:app --host 127.0.0.1 --port $PORT --proxy-headers --forwarded-allow-ips 127.0.0.1
Restart=always
RestartSec=5
# Commands it starts belong to the service: stopping it stops them too.
KillMode=control-group

[Install]
WantedBy=multi-user.target
EOF
systemctl daemon-reload
systemctl enable --now srvadmin > /dev/null
systemctl restart srvadmin

if [ "$CADDY" = 1 ]; then
  echo "==> Caddy route https://$DOMAIN/srvadmin"
  caddy_route "$DOMAIN" 10-srvadmin.caddy "handle_path /srvadmin/* {
	reverse_proxy 127.0.0.1:$PORT
}"
  URL="https://$DOMAIN/srvadmin"
else
  URL="https://$DOMAIN/srvadmin  (route /srvadmin/* to http://127.0.0.1:$PORT, stripping the prefix)"
fi

sleep 2
if curl -fsS "http://127.0.0.1:$PORT/api/health" > /dev/null; then echo "==> Admin API is running"; else
  echo "!! Admin API did not start: journalctl -u srvadmin -n 50"; fi

KEY="$(grep ^SRVADMIN_KEY= "$ENV_FILE" | cut -d= -f2)"
cat <<EOF

============================================================
 Server Admin API is installed.
   SRVADMIN_URL=$URL
   SRVADMIN_KEY=$KEY
   Expires:     $(grep ^SRVADMIN_EXPIRES_AT= "$ENV_FILE" | cut -d= -f2 | sed 's/^$/never/')
   sudo:        $([ -f "$SUDOERS" ] && echo "without password" || echo "asks for a password (not usable through the API)")

 This key is as powerful as an SSH login to this server.
 Turn the API off:   sudo systemctl disable --now srvadmin
 New key:            sudo sed -i '/^SRVADMIN_KEY=/d' $ENV_FILE && sudo ./install.sh $DOMAIN
 What was done:      ~/.local/share/srvadmin/audit.log
============================================================
EOF
