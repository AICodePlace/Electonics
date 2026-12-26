# Palmon: Survival chore bot

Looks at the game's screen through ADB and taps buttons you have shown it.
It does not modify the game, and it makes no attempt to hide that it is a bot.

**Risk:** the game's terms may forbid automation, and the account could be banned.
Try it on an account you can afford to lose.

## Setup

1. Install Python 3 and [Android platform-tools](https://developer.android.com/tools/releases/platform-tools) (`adb`).
2. `pip install opencv-python numpy rapidocr onnxruntime`
3. Use an Android emulator with ADB turned on, or a phone with USB debugging on.
4. `adb devices` must list the device. With several, add `--serial NAME` before the command.

## Teach it

Every command that needs a box opens a picture of the game: draw the box, then press Enter.
You choose all the names. `python bot.py list` shows everything taught so far.

### Pictures: `crop NAME`

Draw tightly, and avoid numbers, timers and moving backgrounds. The name decides what the bot does with it:

| Name | What happens |
|---|---|
| Starts with a number, such as `10_help`, `90_close` | Tapped whenever it is seen, lowest number first |
| Starts with `stop`, such as `stop_buy` | The bot ends. **Make one for every purchase or premium-currency screen** |
| `home` | Something seen only on the main screen. Rules run only while it shows |
| Anything else, such as `barracks_idle` | Only looked at, for `see` in rules |

### Actions: `learn NAME`

    python bot.py learn train_soldiers

Start on the main screen. For each step, press Enter, draw a box round the button, and the bot taps it for real.
When the next screen has opened, do the next button. Type `done` to finish. End each action back on the main
screen, except one that another action continues from (see the example below).

`python bot.py do train_soldiers` tries it once. If a button does not appear within 8 seconds, the action
gives up. To teach it again, delete its folder in `actions`.

### Readings: `read NAME`

    python bot.py read money

Draw round the number only, without its icon. It understands `12,345`, `1.2M`, `873K` and timers such as
`01:30:00` (as seconds). For `3/500`, `army` is 3 and `army_max` is 500. Readings must be on the main screen.
A number it is not sure of is ignored.

## Rules: `rules.txt`

Copy `rules.example.txt` to `rules.txt` and edit it. One rule per line, most important first:

    when army < 1 do train_soldiers, use_speedup every 10m
    when army < army_max and money > 50K do train_airplanes every 30m
    when see barracks_idle and not see event_banner do train_soldiers

- Compare with `<`, `<=`, `>`, `>=`, `=` and `!=`. Join conditions with `and`; for "or", write two rules.
- `every` is the shortest time between runs (`s`, `m` or `h`). Without it, 5 minutes.
- Actions run in order. If one gives up, the rest are skipped.
- A rule must hold on two looks in a row before it runs, in case a number was misread.

In the first rule, `train_soldiers` ends on the training screen and `use_speedup` starts there. With no speed-up,
its button never appears and the action gives up, so teach `90_close` to get back to the main screen.
**When teaching a speed-up, box the free item, never a "finish now" button that spends crystals.**

## Run

    python bot.py test              # what it sees and which rules hold; taps nothing
    python bot.py run --dry-run     # says what it would do
    python bot.py run --minutes 30  # really plays; Ctrl+C stops

Wrong button matched: raise `--threshold` (`python bot.py --threshold 0.97 run`). Button missed: lower it,
or crop again. If the screen size changes, teach everything again. For a second device, use a second copy of
this folder without `templates`, `actions` and `readings.json`.
