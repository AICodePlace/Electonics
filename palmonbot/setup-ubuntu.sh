#!/usr/bin/env bash
# Install everything on Ubuntu: the bot, ADB and an Android emulator. Safe to run again.
#   ./setup-ubuntu.sh           everything
#   ./setup-ubuntu.sh --phone   no emulator, for a phone on a USB cable
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
AVD=palmon
export ANDROID_AVD_HOME="${ANDROID_AVD_HOME:-$HOME/.android/avd}"   # the tools disagree on the default
IMAGE="system-images;android-34;google_apis_playstore;x86_64"
REPO=https://dl.google.com/android/repository
PHONE=0; [ "${1:-}" = "--phone" ] && PHONE=1

say() { printf '\n== %s\n' "$*"; }
die() { printf '\nStopped: %s\n' "$*" >&2; exit 1; }

[ "$(uname -m)" = x86_64 ] || die "this script is for Intel and AMD computers."
if [ "$PHONE" = 0 ]; then
  [ -e /dev/kvm ] || [ "${SKIP_KVM_CHECK:-}" = 1 ] || die "hardware virtualization is off.
Turn on Intel VT-x or AMD-V (SVM) in the laptop's BIOS, then run this again.
To use only a phone, run: ./setup-ubuntu.sh --phone"
  mkdir -p "$SDK"
  free=$(df -BG --output=avail "$SDK" | tail -1 | tr -dc 0-9)
  [ "$free" -ge 20 ] || die "the emulator needs about 20 GB of free disk, and there are $free GB."
fi

say "Installing Ubuntu packages (asks for your password)"
sudo apt-get update -q
sudo apt-get install -y -q python3-venv curl unzip openjdk-17-jre-headless libgl1 libpulse0 libnss3 \
  libxkbcommon0 libxkbfile1 libxcb-cursor0 android-sdk-platform-tools-common

say "Installing the bot"
[ -d .venv ] || python3 -m venv .venv
.venv/bin/pip install -q opencv-python numpy rapidocr onnxruntime anthropic
.venv/bin/python bot.py list >/dev/null

if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  say "Downloading Google's Android tools"
  tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
  curl -fsS "$REPO/repository2-3.xml" -o "$tmp/repo.xml"
  read -r file sum < <(python3 - "$tmp/repo.xml" <<'PY'
import sys, xml.etree.ElementTree as E
for p in E.parse(sys.argv[1]).getroot().iter("remotePackage"):
    if p.get("path") == "cmdline-tools;latest":
        for a in p.iter("archive"):
            if a.findtext("host-os") == "linux":
                print(a.findtext("complete/url"), a.findtext("complete/checksum"))
PY
)
  curl -f# "$REPO/$file" -o "$tmp/tools.zip"
  echo "$sum  $tmp/tools.zip" | sha1sum -c --quiet || die "the download is damaged. Run this again."
  unzip -q "$tmp/tools.zip" -d "$tmp"
  mkdir -p "$SDK/cmdline-tools"
  mv "$tmp/cmdline-tools" "$SDK/cmdline-tools/latest"
fi
sdk() { "$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" "$@"; }

say "Installing ADB. Google asks you to accept its licence: read it and type y"
sdk platform-tools

if [ "$PHONE" = 0 ]; then
  say "Installing the emulator and Android 14 with the Play Store (a few GB)"
  sdk emulator "$IMAGE"
  if ! "$SDK/emulator/emulator" -list-avds | grep -qx "$AVD"; then
    mkdir -p "$ANDROID_AVD_HOME"
    echo no | ANDROID_HOME="$SDK" "$SDK/cmdline-tools/latest/bin/avdmanager" -s create avd \
      -n "$AVD" -k "$IMAGE" -d pixel_5
    config="$ANDROID_AVD_HOME/$AVD.avd/config.ini"
    set_config() { sed -i "/^$1 *=/d" "$config"; echo "$1=$2" >> "$config"; }
    set_config hw.lcd.width 720        # a small screen keeps the bot and the laptop quick
    set_config hw.lcd.height 1280
    set_config hw.lcd.density 320
    set_config hw.ramSize 4096
    set_config hw.cpu.ncore 4
    set_config hw.gpu.enabled yes
    set_config hw.gpu.mode auto
    set_config hw.keyboard yes
    set_config disk.dataPartition.size 16G
    set_config PlayStore.enabled yes
    set_config showDeviceFrame no
  fi
  if [ -e /dev/kvm ] && [ ! -w /dev/kvm ]; then
    sudo usermod -aG kvm "$USER"
    say "Installed. Log out of Ubuntu and back in once, then run: ./start-ubuntu.sh"
    exit
  fi
  say "Installed. Now run: ./start-ubuntu.sh"
else
  say "Installed. Connect the phone, then run: ./start-ubuntu.sh --phone"
fi
