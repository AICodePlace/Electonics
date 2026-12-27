# 10. AI player

An AI model looks at the screen and chooses each move. It can tap, hold, swipe (to move the map, scroll or push a
joystick), go back, wait, and run the actions you taught. It cannot type, so it cannot chat.

Use it for goals that need judgement. [Rules](4-rules.md) are faster and free, so keep them for routine jobs.

## Connect

On the web page, open **Settings** and go to **AI service**.

| Service | What to enter |
|---|---|
| Claude | A key from <https://platform.claude.com> |
| Google Gemini | A key from <https://aistudio.google.com> |
| OpenAI | A key from <https://platform.openai.com> |
| OpenAI-compatible | The address and, if needed, a key. OpenRouter: `https://openrouter.ai/api/v1`. Ollama: `http://localhost:11434/v1`. LM Studio: `http://localhost:1234/v1` |

Choose **Save and load models**, pick a model **that can see images**, then **Save**. API keys are billed separately
from Claude, Gemini or ChatGPT subscriptions.

- Keys can also come from `ANTHROPIC_API_KEY`, `GEMINI_API_KEY` or `OPENAI_API_KEY`. For Claude, a sign-in with
  `ant auth login` works too ([ant CLI](https://platform.claude.com/docs/en/cli-sdks-libraries/cli/quickstart)).
- **How it gives positions** (compatible services): if taps land in the wrong place, try the other setting.
  Gemini and some Qwen models use 0 to 1000.
- Claude: if a model reports an error about data retention, choose another or change the setting in your account. If
  it reports an error about effort, set **Thinking** to "Model's own setting". When a model declines a request,
  Claude's service may answer with another Claude model.

## Start play

1. Tick one or more **scenarios**. They are played in the order shown.
2. Choose **Suggest a move**: it shows the next move and taps nothing. **Do this move** carries it out. Do this
   about 10 times first, to see whether the model understands the game and aims well.
3. Set the limits and choose **Start play**. The log shows what the AI sees and why it chose each move.

| Scenario | Name in commands |
|---|---|
| Collect and claim everything free | `collect` |
| Guild help and gifts | `guild` |
| Heal and train Armigos (the game's troops) | `army` |
| Train Armigos with speed-ups you own | `army_fast` |
| Upgrade the Camp | `build` |
| Start research | `research` |
| Put idle Palmon to work | `workers` |
| Trial of Growth | `trial` |
| Look around and learn the screens | `learn` |

**Start with `learn`.** It opens menus, starts nothing, and keeps short facts about where things are for later runs.

- **Rounds** repeats the list, for example 4 rounds, one every 2 hours. Raise **Minutes** to cover the whole time, and
  leave the game open and the computer awake.
- **Edit** changes a scenario. **New scenario** makes a new one: say what to do, what to avoid and when to
  stop. Both are saved in `my/scenarios.json`.
- A scenario ends when the AI says so, after its own number of moves, or after 5 moves in a row without effect.
  Everything ends when two scenarios in a row get stuck, or when the AI needs you.

It plays better if you have taught it `home`, your numbers, and actions for the jobs you do often.

## Game knowledge

The AI reads these with every move:

- **Notes that come with the bot**, in `knowledge/`: names and buildings, what not to spend, the Camp, the army and the
  daily routine. They were written in December 2026 from player guides, which are linked under each note. Guides can be
  wrong or out of date, so the AI is told to believe the screen first.
- **Your notes**, in `my/knowledge/`. Write or paste one, or enter a guide's address and choose **Read
  page**. The AI then writes short notes, and you check them before saving. Some sites refuse this: paste the text.
- **Learned while playing**, in `my/learned.txt`: up to 60 facts the AI found out. Check the list sometimes, and
  choose **Forget all** if it is wrong.

A note is a plain text file: a title line starting with `#`, an empty line, then the facts. Keep notes short, since
all of yours are sent with every move and are part of the cost.

## Cost

Every move is one paid question with one picture. **Most moves** limits one start, and **Most AI moves in
a day** in Settings limits everything together. The log ends with the tokens used:
play 10 moves, look at the cost on the service's own page, and work out the rest from that. For a lower cost, choose
a smaller model or **Low** thinking. A local model in Ollama or LM Studio costs nothing, but aims less well.

## Safety

The bot itself enforces these, whatever the AI says:

- It stops when it sees one of your `stop` pictures, or when another app, such as the Google Play payment window,
  is in front.
- It refuses to tap or hold next to text that looks like a price or a shop button. It reads English words and
  currency signs only, and this also blocks buying with in-game gold.
- It refuses to confirm a question it can read about Rubies, Pallite, gems, diamonds or crystals. A price shown only as
  an icon is not recognised.
- It does not tap if that spot changed while the AI was thinking.
- It stops after 5 moves in a row that do nothing.

The AI is also told not to spend premium currency, log in, send messages or change alliances, but **that is an
instruction, not a guarantee**. Teach a `stop` picture for each shop and crystal screen, turn on purchase
approval in Google Play, and watch the first runs.

## Privacy

Each screenshot goes to the service you choose, with the names and chat on it. Nothing is sent while the AI is not
playing. A model on your own computer keeps everything there. Keys are in `profiles/ai.json`, which is not uploaded
to GitHub: do not share that file.

## Commands

    python ai.py list
    python ai.py next collect
    python ai.py --serial emulator-5554 play collect,guild,army --moves 60 --rounds 2 --every 120 --minutes 180

They use the settings from the web page.
