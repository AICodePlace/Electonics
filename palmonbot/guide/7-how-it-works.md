# 7. How it works

Every 3 seconds the bot takes a screenshot through ADB, compares it with your pictures, reads your numbers,
checks your rules, and sends a tap if there is something to do. All of this runs on your computer and does exactly what
your rules and pictures say.

The [AI player](10-ai-player.md) is separate: it sends the screenshot to an AI service, which chooses the move.

## What was built

1. **Chore bot:** taps buttons it has been shown, stops on purchase screens, waits when the game is not in front.
2. **Actions:** named series of taps, taught by showing each button.
3. **Readings:** named numbers read from the screen with RapidOCR.
4. **Rules:** your own logic in a text file.
5. **Web page:** all of the above in the browser, and profiles for several devices.
6. **AI player:** a model from Claude, Google, OpenAI or a compatible service chooses the moves.
7. **Scenarios and game knowledge:** ready-made goals, notes from player guides, and facts the AI learns by playing.
8. **New web page:** home page, mouse control, schedule, history and cost, charts, daily AI limit, alerts and backup.

## Files

| File | Purpose |
|---|---|
| `bot.py` | The commands, screenshots, matching and taps |
| `logic.py` | Turns screen text into numbers, and `rules.txt` into rules |
| `ai.py` | The AI player and its safety checks |
| `web.py`, `web/` | The web page, the schedule, run history and backup. It uses `bot.py` and `ai.py` to play |
| `test_logic.py`, `test_ai.py`, `test_web.py` | Automatic checks: `python -m unittest` |
| `rules.example.txt` | Rules to copy |
| `scenarios.json`, `knowledge/` | The AI's ready-made scenarios and game notes |
| `my/` | Your own scenarios and notes, what the AI learned, the schedule, run logs and AI use. Only on your computer |
| `profiles/` | What you teach it. Only on your computer, not on GitHub |

## What has been tested

Tested with a simulated device and a small fake game: matching, teaching and running actions, reading numbers,
rules, having no speed-up, stopping on a purchase screen, and practice runs. Waiting when another app opens was
tested in the first version. The web page was tested in Chromium: drawing boxes, teaching, rules, a practice
run, a real run and stopping.

The AI player, its scenarios and notes, the schedule, history, mouse control and backup were tested the same way, with a
fake AI service.

**Not tested yet:** real AI services, the real game, BlueStacks, a real phone, Windows, and drawing boxes in the
command-line version. Expect some tuning.

## What it does not do

- Fight battles, plan upgrades or understand new screens, unless you use the AI player
- Hide from the game's bot detection, or run many accounts
