# AIChef: what's in your kitchen, and what to cook with it

## Install
Download **[AIChef.apk](https://github.com/AICodePlace/electonics/releases/download/aichef-latest/AIChef.apk)** on your phone and open it. Each push to `pantry/` builds a new APK at the same link.

## At home: an index of what you have
- **Categories:** a grid of tiles such as 🥩 Meat, 🐟 Fish & seafood, 🧀 Cheeses, 🥛 Milk, butter & yogurt, 🥚 Eggs, 🍝 Pasta & noodles, 🍚 Rice & grains, 🍞 Bread & bakery, 🌿 Fresh herbs, 🧂 Dried herbs & spices, 🥕 Vegetables, 🍎 Fruit, 🫘 Beans & legumes, 🥫 Canned & jars, 🫒 Sauces & oils, 🥜 Nuts & seeds, 🧊 Frozen and more. Each tile shows how many you have, the first few names, and anything to use soon. Empty categories are shown faded so you can add to them.
- **A–Z:** everything you have alphabetically, with letter headings.
- Tap a category to see everything in it. Each item has 🛒 **running low** (adds it to the shopping list) and ✓ **used up** (removes it, with Undo), and tapping an item edits it. **Add to [category]** pre-fills the category and usual storage place.

## Pantry
- Keeps your herbs, spices and food, sorted by category (herbs & spices, vegetables, dairy, …) and filterable by where they're kept (fridge, freezer, cupboard, spice rack, fruit bowl).
- Each item can have an amount and a **best-before date**, using quick buttons (3 days / 1 week / 2 weeks / 1 month) or a date picker. A **Use soon** section at the top shows anything expired or due within 3 days.
- **Add** items by typing, or **take or choose a photo** of your shopping, fridge or spice rack. AI lists what it sees, with category, storage place and a typical keep-by date, and you untick or rename items before adding them.

## Recipes
- **What can I cook?** gives 3 recipes from what's in your pantry. Items to use soon come first, and expired items are never used.
- Choose the meal (breakfast, lunch, dinner, snack, dessert), time (≤15 / 30 / 60 min), **Only what I have** or **May buy 1–2 things**, a cuisine and wishes. Your **diet and allergies** and serving count from Settings always apply.
- Each recipe shows ✓ for ingredients you have and 🛒 for ones to buy. **The app checks this against your real pantry** instead of taking the AI's word for it. It also gives numbered steps, time, servings, difficulty, approximate calories and tips.
- **Add missing to shopping list**, ❤ **favourite** recipes, share them, and after cooking tap **I cooked this** to remove used-up items from the pantry.

## Shopping
Add items yourself or from recipes, tick them off in the shop, then tap **Bought: move ticked to pantry**.

## AI
- **Claude** with an API key: Claude Opus 5.5 via the official Anthropic Java SDK, with structured outputs.
- **Gemini** with an API key: uses the REST API with a response schema, and a model picker in Settings.
- **No key (free):** the request goes to the Claude or Gemini app and you paste the answer back.

Only your pantry list, preferences and any photo you choose are sent to the AI. Keys are stored encrypted with the Android Keystore. All data stays on the phone.

## Tests
```
cd pantry && ./gradlew :core:test
```
The tests cover ingredient matching ("3 cloves garlic, minced" matches *Garlic*, *Parmesan* is missing), recipe prompts (use-soon first, expired items excluded, diet rules), recipe and photo-scan parsing, data round trips, and the exact Claude request, checked against a local fake server.
