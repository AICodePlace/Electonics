#!/usr/bin/env bash
# Start the emulator, if it is not running, and the bot's web page.
#   ./start-ubuntu.sh           emulator and page
#   ./start-ubuntu.sh --phone   page only
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_AVD_HOME="${ANDROID_AVD_HOME:-$HOME/.android/avd}"
export ANDROID_HOME="$SDK" PATH="$SDK/platform-tools:$PATH"
[ -x .venv/bin/python ] && [ -x "$SDK/platform-tools/adb" ] || { echo "Run ./setup-ubuntu.sh first."; exit 1; }

if [ "${1:-}" = "--phone" ]; then
  shift
else
  [ -x "$SDK/emulator/emulator" ] || { echo "No emulator is installed. Run ./setup-ubuntu.sh, or use --phone."; exit 1; }
  [ -w /dev/kvm ] || { echo "The emulator cannot use virtualization yet. Log out and back in, or check the BIOS."; exit 1; }
  adb start-server
  if ! adb devices | grep -q '^emulator-'; then
    log="$PWD/emulator.log"
    echo "Starting the emulator. The first start can take a few minutes."
    setsid nohup "$SDK/emulator/emulator" -avd palmon >"$log" 2>&1 &
    pid=$!
    for _ in $(seq 150); do
      kill -0 "$pid" 2>/dev/null || { echo "The emulator closed. Its last messages:"; tail -n 15 "$log"; exit 1; }
      [ "$(adb -e shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break
      sleep 2
    done
  fi
fi
exec .venv/bin/python web.py "$@"
