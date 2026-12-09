#!/usr/bin/env bash
# Installs DirSync for this user:
#   - adb (asks for your password once, if it is missing)
#   - the `dirsync` command in ~/.local/bin
#   - a "DirSync" entry in the app menu
#   - with --watch: a background service that syncs whenever the phone is plugged in
set -e
DIR="$(cd "$(dirname "$0")" && pwd)"

if ! command -v adb >/dev/null; then
    echo "Installing adb..."
    sudo apt-get update -q && sudo apt-get install -y adb python3-venv
fi
chmod +x "$DIR/dirsync.py" "$DIR/run.sh"

mkdir -p "$HOME/.local/bin"
ln -sf "$DIR/dirsync.py" "$HOME/.local/bin/dirsync"
echo "Installed the dirsync command: $HOME/.local/bin/dirsync"

mkdir -p "$HOME/.local/share/applications"
sed "s|@DIR@|$DIR|g" "$DIR/dirsync.desktop" > "$HOME/.local/share/applications/dirsync.desktop"
echo "Added DirSync to the app menu."

if [ "$1" = "--watch" ]; then
    mkdir -p "$HOME/.config/systemd/user"
    sed "s|@DIR@|$DIR|g" "$DIR/dirsync-watch.service" > "$HOME/.config/systemd/user/dirsync-watch.service"
    systemctl --user daemon-reload
    systemctl --user enable --now dirsync-watch.service
    echo "Background sync is on: it syncs every pair when the phone is plugged in."
    echo "  Log:  journalctl --user -u dirsync-watch -f"
    echo "  Stop: systemctl --user disable --now dirsync-watch"
fi

case ":$PATH:" in
    *":$HOME/.local/bin:"*) ;;
    *) echo "Note: open a new terminal (or log out and in) so that 'dirsync' is on your PATH." ;;
esac
