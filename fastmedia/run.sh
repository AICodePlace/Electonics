#!/usr/bin/env bash
# FastMedia launcher — creates a local virtualenv on first run, then starts the app.
set -e
cd "$(dirname "$0")"

if [ ! -d ".venv" ]; then
    echo "First run: creating virtual environment and installing PySide6..."
    python3 -m venv .venv
    ./.venv/bin/pip install --upgrade pip
    ./.venv/bin/pip install -r requirements.txt
fi

exec ./.venv/bin/python fastmedia.py "$@"
