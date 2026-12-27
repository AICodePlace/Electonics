# Palmon: Survival bot

Looks at the game's screen through ADB (Android's debugging tool) and taps for you. You teach it buttons,
actions and numbers, give them your own names, and write the rules it plays by.

- **Rules:** your own logic, free and fast.
- **AI player:** an AI model plays ready-made scenarios, using notes about the game.
- **Web page:** start with one click, control the game with your mouse, schedule runs, and see charts, history and cost.

**Risk:** the game's terms may forbid bots, and the account could be banned. Try it on an account you can
afford to lose. The bot does not modify the game or try to hide that it is a bot.

## Quick start

**On Ubuntu:** run `./setup-ubuntu.sh` once, then `./start-ubuntu.sh`. See [Ubuntu laptop](guide/9-ubuntu.md).

**On Windows:** after [installing](guide/1-install.md), double-click `start-windows.bat`, or run:

    python web.py

The bot's page opens in your browser. See [Use the web page](guide/8-web-page.md). Everything on the page can
also be done with the commands below.

## Guides, in order

1. [Install](guide/1-install.md): Python, ADB and the bot
2. [Connect the emulator or phone](guide/2-connect.md)
3. [Teach it](guide/3-teach.md): pictures, actions and numbers
4. [Write rules](guide/4-rules.md): your own logic
5. [Run it](guide/5-run.md): test, practice run, real run
6. [Fix problems](guide/6-problems.md)
7. [How it works](guide/7-how-it-works.md): what was built, the files, what has been tested
8. [Use the web page](guide/8-web-page.md): home page, mouse control, schedule, history, backup
9. [Ubuntu laptop](guide/9-ubuntu.md): two scripts that install and start everything
10. [AI player](guide/10-ai-player.md): let Claude, Gemini, OpenAI or a compatible model play ready-made scenarios

## All commands

| Command | What it does | Taps the game? |
|---|---|---|
| `python bot.py shot` | Saves the screen to `screen.png` | No |
| `python bot.py crop NAME` | Saves a picture of a button or screen | No |
| `python bot.py learn NAME` | Teaches an action, button by button | **Yes** |
| `python bot.py do NAME` | Tries one action | **Yes** |
| `python bot.py read NAME` | Saves the place of a number | No |
| `python bot.py list` | Lists everything taught, and the rules | No |
| `python bot.py test` | Shows what it sees and which rules are true | No |
| `python bot.py run --dry-run` | Says what it would do | No |
| `python bot.py run` | Plays by your rules | **Yes** |
| `python ai.py list` | Lists the AI's scenarios | No |
| `python ai.py next collect` | Asks the AI for one move | No |
| `python ai.py play collect,guild` | Lets the AI play scenarios | **Yes** |

Add `--open PACKAGE` after `run` or `play` to open the game first and play only in it.

If more than one device is connected, put `--serial NAME` straight after `bot.py`. For a second set of lessons,
add `--profile NAME` there too.
