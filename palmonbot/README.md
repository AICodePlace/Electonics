# Palmon: Survival chore bot

Looks at the game's screen through ADB and taps buttons you have shown it.
It does not modify the game, and it makes no attempt to hide that it is a bot.

**Risk:** the game's terms may forbid automation, and the account could be banned.
Try it on an account you can afford to lose.

## Setup

1. Install Python 3 and [Android platform-tools](https://developer.android.com/tools/releases/platform-tools) (`adb`).
2. `pip install opencv-python numpy`
3. Use an Android emulator with ADB turned on, or a phone with USB debugging on.
4. `adb devices` must list the device. With several, add `--serial NAME` before the command.

## Teach it the buttons

Open the game so that the button is visible, then draw a box tightly round it:

    python bot.py crop 10_help

Avoid numbers, timers and moving backgrounds in the box. Names set the order: lower goes first.

| Name | Button |
|---|---|
| `10_help` | Alliance help |
| `20_collect` | Resource bubble |
| `30_claim` | Claim reward |
| `90_close` | The X on pop-ups |
| `stop_buy` | Anything on a purchase screen |

If any template whose name starts with `stop` is on screen, the bot ends. **Make one for every purchase
or premium-currency screen**, and never make a tap template of a buy button.

## Run

    python bot.py test              # what matches now; taps nothing
    python bot.py run --dry-run     # says what it would tap
    python bot.py run --minutes 30  # really taps; Ctrl+C stops

Wrong button matched: raise `--threshold` (`python bot.py --threshold 0.97 run`). Button missed: lower it,
or crop again. Crop again too if the screen resolution changes.
