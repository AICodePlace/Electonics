# 10. AI player

An AI model looks at the screen and chooses each move. It can tap, hold, swipe (to move the map, scroll or push a
joystick), go back, wait, and run the actions you taught. It cannot type, so it cannot chat.

Use it for goals that need judgement. [Rules](4-rules.md) are faster and free, so keep them for routine jobs.

## Connect

On the web page, open **AI player** and go to **Connection**.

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

## Play

1. Write a clear **Goal**. Say what to do, what to avoid and when to stop:

   > Collect all resources and claim free rewards. If the army is not full, train soldiers. Do not attack anyone.
   > Stop when nothing is left to collect.

2. **Suggest a move** shows the move on the screen and taps nothing. **Do this move** carries it out. Do this
   about 10 times first, to see whether the model understands the game and aims well.
3. **Let AI play** plays by itself, up to your limits. The log shows what it sees and why it chose each move.

It plays better if you have taught it `home`, your numbers, and actions for the jobs you do often.

## Cost

Every move is one paid question with one picture. **Most moves** is the limit. The log ends with the tokens used:
play 10 moves, look at the cost on the service's own page, and work out the rest from that. For a lower cost, choose
a smaller model or **Low** thinking. A local model in Ollama or LM Studio costs nothing, but aims less well.

## Safety

The bot itself enforces these, whatever the AI says:

- It stops when it sees one of your `stop` pictures, or when another app, such as the Google Play payment window,
  is in front.
- It refuses to tap or hold next to text that looks like a price or a shop button. It reads English words and
  currency signs only, and this also blocks buying with in-game gold.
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

    python ai.py next
    python ai.py --serial emulator-5554 run --moves 20 --minutes 15

They use the settings from the web page.
