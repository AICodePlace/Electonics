# 9. Ubuntu laptop

BlueStacks does not run on Ubuntu, so this uses Google's own Android emulator. Two scripts replace guides 1 and 2.

You need an Intel or AMD laptop, about 20 GB of free disk, and preferably 16 GB of memory.

## Install, once

    sudo apt install git
    git clone https://github.com/AICodePlace/Electonics.git
    cd Electonics/palmonbot
    ./setup-ubuntu.sh

It asks for your Ubuntu password, and for a `y` to Google's licence. It installs the bot, ADB and an emulator
called `palmon` with the Play Store. If it says to log out and back in, do that once.

For a phone on a USB cable only: `./setup-ubuntu.sh --phone`

## Update

In the `palmonbot` folder, with the bot stopped:

    git switch main
    git pull
    ./setup-ubuntu.sh

What you taught the bot stays. `git switch main` matters only if you installed it before it was merged into `main`.

## Start, every time

    ./start-ubuntu.sh

The emulator opens, then the bot's page. For a phone only: `./start-ubuntu.sh --phone`

The first time, sign in to the Play Store in the emulator yourself and install Palmon: Survival. Then follow
[Use the web page](8-web-page.md). The emulator is already under **Device** in Settings, usually as `emulator-5554`.

Ctrl+C in the terminal stops the bot and the page. The emulator stays open; close its window when you are done.

## Commands

For any `python bot.py` command in the other guides, first run these in the `palmonbot` folder:

    source .venv/bin/activate
    export PATH="$HOME/Android/Sdk/platform-tools:$PATH"

## Problems

| Problem | What to do |
|---|---|
| `hardware virtualization is off` | Turn on Intel VT-x or AMD-V (SVM) in the laptop's BIOS |
| `cannot use virtualization yet` | Log out of Ubuntu and back in |
| The emulator closes at once | The reason is in `emulator.log` |
| The Play Store will not offer the game, or the game closes | The game may refuse emulators. Use a phone |
| Everything is slow | Close other programs. If it stays slow, use a phone |

## Tested

The installer was run on Ubuntu 24.04, and so was the page with `--phone`. Starting the emulator, and the game
in it, have not been tested yet.

## Remove

Delete the `palmonbot` folder (this also deletes what you taught the bot) and `~/.android/avd/palmon.*`. If you do
not use Android Studio, also delete `~/Android/Sdk`.
