# 3. Teach it

These are the commands. With the [web page](8-web-page.md) you do the same with buttons.

You choose every name. Use letters, digits, `_` and `-`, with no spaces. Action and reading names must start
with a letter. When a picture of the game opens, draw a box and press Enter.

## Start with these three pictures

    python bot.py crop home
    python bot.py crop 90_close
    python bot.py crop stop_buy

- `home`: something seen only on the main screen. Rules run only while it shows.
- `90_close`: the X or back button that leads back to the main screen.
- `stop_buy`: something seen only on a purchase screen. The bot ends when it sees it. **Make one for every
  purchase or premium-currency screen**, such as `stop_buy2` and `stop_crystals`.

## Pictures: `crop NAME`

The start of the name decides what happens:

| Name | What happens |
|---|---|
| Starts with a number: `10_help`, `20_collect`, `30_claim` | Tapped whenever seen, lowest number first |
| Starts with `stop` | The bot ends |
| Anything else: `home`, `barracks_idle` | Only looked at, for rules |

Draw tightly. Leave out numbers, timers and moving backgrounds.

## Actions: `learn NAME`

An action is a series of taps, such as training soldiers.

    python bot.py learn train_soldiers

1. Start on the main screen.
2. Press Enter in the terminal, then draw a box round the first button. The bot **really taps it**.
3. When the next screen has opened, do the same for the next button.
4. Type `done` after the last button.

Try it with `python bot.py do train_soldiers`. To teach it again, delete `profiles/main/actions/train_soldiers` first.
Teach others the same way: `train_airplanes`, `collect_food`, `heal_wounded`.

End an action back on the main screen, unless another action continues from where it ends.

### Speed-ups

1. Teach `train_soldiers` and type `done` while still on the training screen.
2. From that screen, run `python bot.py learn use_speedup` and show the speed-up buttons, then the way back.
   You need at least one speed-up item to teach this.
3. Put both in one rule: `do train_soldiers, use_speedup`

With no speed-up left, its button does not appear and the action gives up. `90_close` then goes back.

**Box the free speed-up item, never a "finish now" button that spends crystals.** The bot taps whatever you
teach it.

## Numbers: `read NAME`

    python bot.py read army
    python bot.py read money
    python bot.py read crystals

The number must be on the main screen. Box the number only, without its icon, with room for it to grow.
The bot prints what it read, so check it.

| On screen | What rules get |
|---|---|
| `12,345` | 12345 |
| `1.2M`, `873K` | 1200000, 873000 |
| `3/500` in `army` | `army` is 3, `army_max` is 500 |
| `01:30:00` | 5400 (seconds) |

If it reads wrongly, run the same command again with a better box; the new one replaces the old. When the bot
is not sure of a number, it ignores it and the rules that use it wait.

`python bot.py list` shows everything taught. To remove a picture, delete its file in `profiles/main/templates`.

Next: [Write rules](4-rules.md)
