# Boards: electronics board database for Android

The Android app version of the [board database website](../docs). It holds a photo, description, usage, pinout and specs for each board, and AI identifies a board from its photo.

## Install
Download **[Boards.apk](https://github.com/AICodePlace/electonics/releases/download/boards-latest/Boards.apk)** on your phone and open it. Each push to `boards/` builds a new APK at the same link.

## How AI fills in a board
1. Tap **Add board**, then **Take photo** or **Choose photo**. You can add a hint like "ESP32 board from AliExpress".
2. Pick one of these:
   - **Identify with Claude / Gemini (one tap):** add an API key in **Settings** first. The app sends the photo and instructions straight to the AI, and the answer comes back as structured JSON. It fills in name, maker, category, chip, voltage, description, usage, the **pinout table**, specs, interfaces, tags, datasheet link (only if the AI is sure) and notes, including how confident the AI is.
   - **Ask in Claude app / Gemini app (no key, free):** the photo and prompt go to the AI app on your phone, and the prompt is also copied. Copy the AI's reply, tap **Paste answer…**, and the form fills in.
3. Check the fields, fix anything, and tap **Save**. **Edit → Re-check with Claude/Gemini** asks the AI to correct and complete an existing board.

| Provider | Default model | Notes |
|---|---|---|
| Claude | `claude-opus-5-5` | Uses the official Anthropic Java SDK with structured outputs, effort *high*, and server-side refusal fallback turned on. You can change the model in Settings. Usually a few cents per board. |
| Gemini | `gemini-2.5-flash` | Uses the REST API with a response schema. **Show available models** lists what your key can use, since Gemini model names change often. |

API keys are stored encrypted with the Android Keystore and are only sent to that AI company.

## Database
- The database is `boards.csv` plus `photos/<id>.jpg`, the same format and layout as the website's `docs/data/`.
- **Settings → Load from website** downloads the boards and photos from https://aicodeplace.github.io/electonics/.
- **Import…** reads a CSV, or a ZIP exported by this app.
- **Export ZIP** shares `boards.csv` + `photos/`. You can back it up, or unzip it into the repo's `docs/data/` folder to update the website.

## Tests
`core` is plain Kotlin. Its tests check that:
- the website CSV reads and writes back unchanged;
- AI JSON becomes a board correctly;
- answers pasted from chat apps are parsed, inside code fences or as CSV;
- the exact Claude and Gemini requests are correct (model, image, JSON schema, refusal fallback), using local fake servers;
- error messages are readable.
```
cd boards && ./gradlew :core:test
```
