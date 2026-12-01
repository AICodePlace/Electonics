# PhotoWise: translate and explain anything from a photo

## Install
Download **[PhotoWise.apk](https://github.com/AICodePlace/electonics/releases/download/photowise-latest/PhotoWise.apk)** on your phone and open it. Each push to `photowise/` builds a new APK at the same link.

## Two modes
- **Translate text:** photograph signs, menus, labels, packaging, documents or screens. Every piece of text is shown with its translation, in reading order, plus short notes where context helps (a dish, an idiom, a warning). There's a one-line summary, and **🔊 Speak** reads each item or everything aloud using the phone's text-to-speech. Prices, names and numbers are kept as they are.
- **Explain this:** photograph anything, such as a plant, a dashboard warning light, an error screen, a letter or form, a gadget or a building. You get its name, what it is, a plain explanation, key points, **warnings** (shown in red when something is urgent or unsafe) and what you can do next. If the AI isn't sure, it says so.

After either mode you can **ask follow-up questions** about the same photo, like a chat, for example "is it toxic to cats?" or "how do I say this back to the waiter?".

You can choose the language to translate into and get answers in (30 languages). It defaults to the phone's language.

## AI
- **Claude**, with an API key: Claude Opus 5.5 by default, using the official Anthropic Java SDK with structured outputs and server-side refusal fallback.
- **Gemini**, with an API key: uses the REST API with a response schema, and **Show available models** lists what your key can use.
- **No key (free):** the photo and instructions go to the Claude or Gemini app on your phone; copy the answer and paste it back. Follow-up questions need a key.

API keys are stored encrypted with the Android Keystore. Photos are only sent to the AI you chose. The last 60 results are kept on the phone and can be cleared in Settings.

## Tests
```
cd photowise && ./gradlew :core:test
```
The tests check the exact Claude and Gemini requests against local fake servers, for both modes and the follow-up chat (which keeps the photo and earlier answers in the conversation), and the parsing of answers pasted from chat apps.
