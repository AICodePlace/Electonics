#!/bin/bash
# Installs the Colab ImageGen backend on Ubuntu.
#
#   sudo ./install.sh img.example.com            # with Caddy + free HTTPS certificate
#   sudo ./install.sh img.example.com --no-caddy # you already have nginx/Caddy in front
#
# Run it with sudo from your normal user account: the service runs as that user,
# and the Colab CLI is installed and logged in for that user.
set -euo pipefail

DOMAIN="${1:-}"
CADDY=1
[ "${2:-}" = "--no-caddy" ] && CADDY=0
if [ -z "$DOMAIN" ] || [ "$(id -u)" != 0 ] || [ -z "${SUDO_USER:-}" ] || [ "$SUDO_USER" = root ]; then
  echo "Usage: sudo ./install.sh <your-domain> [--no-caddy]   (from your normal user, not root)"
  exit 1
fi

RUN_USER="$SUDO_USER"
RUN_HOME="$(getent passwd "$RUN_USER" | cut -d: -f6)"
DIR="$(cd "$(dirname "$0")" && pwd)"
ENV_FILE=/etc/colabimggen.env
as_user() { sudo -u "$RUN_USER" -H bash -lc "$*"; }

echo "==> Packages"
apt-get update -qq
apt-get install -y -qq python3 python3-venv python3-pip curl ca-certificates debian-keyring \
  debian-archive-keyring apt-transport-https gnupg > /dev/null

echo "==> Python environment for the backend"
as_user "python3 -m venv '$DIR/.venv' && '$DIR/.venv/bin/pip' install -q --upgrade pip && \
         '$DIR/.venv/bin/pip' install -q -r '$DIR/requirements.txt'"

echo "==> Colab CLI for $RUN_USER"
if ! as_user "command -v colab" > /dev/null 2>&1; then
  as_user "command -v uv > /dev/null || curl -LsSf https://astral.sh/uv/install.sh | sh"
  as_user "\$HOME/.local/bin/uv tool install --python 3.13 google-colab-cli"
fi
COLAB_BIN="$(as_user 'PATH=$HOME/.local/bin:$PATH command -v colab')"
echo "    $COLAB_BIN"

echo "==> Settings in $ENV_FILE"
if [ ! -f "$ENV_FILE" ]; then
  KEY="$(python3 -c "import secrets,string;a=string.ascii_lowercase+string.digits;print('-'.join(''.join(secrets.choice(a) for _ in range(5)) for _ in range(5)))")"
  cat > "$ENV_FILE" <<EOF
# Colab ImageGen backend. Restart after changes: sudo systemctl restart colabimggen
IMGGEN_API_KEY=$KEY
IMGGEN_DATA=$RUN_HOME/.local/share/colabimggen
IMGGEN_AUTO_STOP_MINUTES=30
# Needed for Civitai download links and gated Hugging Face models:
#CIVITAI_TOKEN=
#HF_TOKEN=
# Fixed web UI login (default: user admin, random password per session):
#IMGGEN_UI_PASSWORD=
# Extra options for every colab command, e.g. --auth adc
#IMGGEN_COLAB_ARGS=
EOF
fi
chown "$RUN_USER" "$ENV_FILE"
chmod 600 "$ENV_FILE"

echo "==> systemd service colabimggen"
cat > /etc/systemd/system/colabimggen.service <<EOF
[Unit]
Description=Colab ImageGen backend
After=network-online.target
Wants=network-online.target

[Service]
User=$RUN_USER
WorkingDirectory=$DIR
EnvironmentFile=$ENV_FILE
Environment=PATH=$RUN_HOME/.local/bin:/usr/local/bin:/usr/bin:/bin
Environment=PYTHONUNBUFFERED=1
ExecStart=$DIR/.venv/bin/python -m uvicorn app:app --host 127.0.0.1 --port 8090
Restart=always
RestartSec=5

[Install]
WantedBy=multi-user.target
EOF
systemctl daemon-reload
systemctl enable --now colabimggen > /dev/null
systemctl restart colabimggen

if [ "$CADDY" = 1 ]; then
  echo "==> Caddy (HTTPS for $DOMAIN)"
  if ! command -v caddy > /dev/null; then
    curl -1sLf https://dl.cloudsmith.io/public/caddy/stable/gpg.key \
      | gpg --dearmor --yes -o /usr/share/keyrings/caddy-stable-archive-keyring.gpg
    curl -1sLf https://dl.cloudsmith.io/public/caddy/stable/debian.deb.txt \
      > /etc/apt/sources.list.d/caddy-stable.list
    apt-get update -qq && apt-get install -y -qq caddy > /dev/null
  fi
  CF=/etc/caddy/Caddyfile
  if [ -f "$CF" ] && grep -q "The Caddyfile is an easy way to configure" "$CF"; then
    cp "$CF" "$CF.bak.$(date +%s)"   # the stock example file (serves :80): replace it
    : > "$CF"
  fi
  if ! grep -q "^$DOMAIN" "$CF" 2>/dev/null; then
    cat >> "$CF" <<EOF

$DOMAIN {
	encode gzip
	reverse_proxy 127.0.0.1:8090
}
EOF
  fi
  caddy validate --config "$CF" --adapter caddyfile > /dev/null
  systemctl reload caddy || systemctl restart caddy
  if command -v ufw > /dev/null && ufw status | grep -q "Status: active"; then
    ufw allow 80/tcp > /dev/null; ufw allow 443/tcp > /dev/null
  fi
  URL="https://$DOMAIN"
else
  URL="https://$DOMAIN  (point your proxy at http://127.0.0.1:8090)"
fi

sleep 2
if curl -fsS http://127.0.0.1:8090/api/health > /dev/null; then echo "==> Backend is running"; else
  echo "!! Backend did not start: journalctl -u colabimggen -n 50"; fi

KEY="$(grep ^IMGGEN_API_KEY= "$ENV_FILE" | cut -d= -f2)"
cat <<EOF

============================================================
 Done. In the Android app enter:
   Server:  $URL
   Key:     $KEY

 One more step: log the Colab CLI in for $RUN_USER (once):
   colab sessions
 Follow the link it prints (open it on any device). Then check: colab usage

 Logs:     journalctl -u colabimggen -f
 Settings: $ENV_FILE  (then: sudo systemctl restart colabimggen)
============================================================
EOF
