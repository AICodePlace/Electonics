# 5. Run it

Open the game on its main screen, then go in this order. With several devices, put `--serial NAME` straight
after `bot.py`.

1. **Look.** Shows matches, numbers and which rules are true. Taps nothing.

       python bot.py test

2. **Try each action once.** This really taps.

       python bot.py do train_soldiers

3. **Practice run.** Says what it would do. Taps nothing.

       python bot.py run --dry-run --minutes 2

4. **Short real run.** Watch it.

       python bot.py run --minutes 5

5. **Longer run**, once you trust it. Without `--minutes` it plays for 30.

       python bot.py run --minutes 60

Press **Ctrl+C** in the terminal to stop it at any time.

## Options

| Option | Where it goes | Meaning |
|---|---|---|
| `--serial NAME` | after `bot.py` | Which device |
| `--profile phone` | after `bot.py` | Which set of lessons. Normally `main` |
| `--threshold 0.97` | after `bot.py` | How exact a match must be. Normally 0.95 |
| `--minutes 60` | after `run` | How long to play |
| `--interval 5` | after `run` | Seconds between looks. Normally 3 |
| `--dry-run` | after `run` | Tap nothing |
| `--open PACKAGE` | after `run` | Open this app first, and play only in it |
| `--load 40` | after `run` | Seconds the game needs to load after opening. Normally 25 |

    python bot.py --serial 127.0.0.1:5555 --threshold 0.97 run --minutes 60 --interval 5

## Built-in limits

- It ends when it sees a `stop` picture. It knows only the purchase screens you showed it.
- It waits while another app is in front.
- It ignores a numbered button for 5 minutes after tapping it 5 times in a row.

Something wrong? See [Fix problems](6-problems.md)
