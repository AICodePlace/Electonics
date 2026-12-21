# AIDessert: desserts from what you have

## Install
Download **[AIDessert.apk](https://github.com/AICodePlace/electonics/releases/download/desserts-latest/AIDessert.apk)** on your phone and open it. Each push to `desserts/` builds a new APK at the same link.

## Uses AIChef's AI key (no typing it twice)
If AIChef is installed, AIDessert uses **the AI key and model you set in AIChef**, plus AIChef's diet, allergies and language. It also reads AIChef's **"At home"** list, so eggs, butter, fruit and the like you already have count for desserts. Meat, fish, pasta and other non-dessert things are left out.

- **AIDessert → Settings → AIChef → *Use AIChef's settings*:** on by default.
- **AIChef → Settings → *Share with AIDessert*:** on by default. Both switches must be on.
- **AIChef 1.0.17 or newer is needed.** The top of the Desserts tab says if AIChef needs updating, or if sharing is off.
- **How it stays safe:**
  - AIChef shares through a content provider guarded by a **signature** permission, so only an app signed with AIChef's own key can read it.
  - It also checks that the caller is AIDessert's package.
  - AIDessert reads the key each time it's needed and never stores it.
  - That's why AIDessert is signed with the same key as AIChef (`desserts/app/sideload.keystore` is a copy of `pantry/app/sideload.keystore`).
- Without AIChef, or with the link off, you can put a Claude or Gemini key in AIDessert's own Settings, where it's stored encrypted. Or use **no key**: the request goes to the Claude or Gemini app and you paste the answer back.

## Sweet cupboard
- **Sections:** 🌾 Flour & grains, 🍯 Sugar & sweeteners, 🥚 Dairy & eggs, 🧈 Butter & oils, 🍫 Chocolate & cocoa, 🍓 Fruit, 🥜 Nuts & seeds, 🫙 Spices & flavourings, 🧪 Raising & setting, 🍪 Biscuits & ready-made. The section is guessed from the name, and you can change it.
- **Adding things:** type a name, or tap a common one (flour, sugar, eggs, butter, cocoa, vanilla, gelatine, filo pastry…).
- **From a photo:** take or choose a photo of a shelf or your shopping. AI lists the ingredients, and you untick any you don't want.
- **Details:** each item can have an amount and a "use within" date (cream, fruit). Things close to their date are used first.
- **From AIChef · At home:** a read-only list of AIChef's items. Change those in AIChef.

## Desserts
- **What sweet can I make?** suggests 4 desserts.
- **Choices:**
  - kind: cakes, cookies & bars, pies & tarts, creamy & puddings, frozen, fruit, chocolate, syrup cakes & pastries, pancakes & crêpes;
  - time: ≤30 min, ≤1 h or ≤2 h, with chilling time extra;
  - **No oven** and **Lighter, less sugar**;
  - **Only what I have** or **May buy 1–2 things**;
  - a style (e.g. Greek) and wishes (e.g. a birthday).
- **What each recipe gives:** exact amounts, oven temperature, tin size, time plus setting time, equipment, servings (6 by default; change it in Settings), numbered steps and tips.
- **✓ / 🛒:** ✓ means you have it and 🛒 means you need to buy it. This is checked against your real cupboard (yours plus AIChef's), not taken from the AI.
- **Missing ingredients:** add them to **SmartList** with one tap (if installed, with SmartList's link switch on), or share them as a list.
- **More:** ❤ favourites (a tab of their own), sharing, and **I made this**, which removes used-up items from the cupboard.

## Backup & transfer (Settings)
**Save to file**, **Share…** and **Import from file…** (Replace or Merge) cover your cupboard, favourites and preferences. API keys are never included.

## Tests
```
cd desserts && ./gradlew :core:test
```
The tests cover:
- section guessing;
- ingredient matching ("unsalted butter, softened" ↔ *Butter*, "heavy cream" ↔ *Double cream*);
- prompts (use soon first, expired items left out, no oven, diet);
- dessert and photo parsing;
- the AIChef import (meat and pasta left out, no duplicates);
- the backup format;
- the exact Claude request, checked against a local fake server.
