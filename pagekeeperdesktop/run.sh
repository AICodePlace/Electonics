#!/usr/bin/env bash
# PageKeeper desktop launcher. Creates a local virtualenv on first run, then starts the app.
set -e
cd "$(dirname "$0")"
if [ ! -d ".venv" ]; then
    echo "First run: setting up (installing Python dependencies)…"
    python3 -m venv .venv
    ./.venv/bin/pip install --upgrade pip >/dev/null
    ./.venv/bin/pip install -r requirements.txt
fi
exec ./.venv/bin/python pagekeeper_desktop.py "$@"
