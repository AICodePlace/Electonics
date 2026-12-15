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

# ---- Caddy: one block per domain that imports /etc/caddy/routes/<domain>/*.caddy;
# ---- each service owns one route file in there. (Same function in serveradmin/install.sh.)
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
  caddy_route "$DOMAIN" 50-imggen.caddy "handle {
	reverse_proxy 127.0.0.1:8090
}"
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
