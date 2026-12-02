# SmartList: a shopping list that learns what you buy

## Install
Download **[SmartList.apk](https://github.com/AICodePlace/electonics/releases/download/smartlist-latest/SmartList.apk)** on your phone and open it. Each push to `smartlist/` builds a new APK at the same link.

## The list
- Add items quickly. Suggestions come from things you've bought before as you type ("ol" offers *Olive oil*), and the things you buy most appear as one-tap chips.
- Items are grouped by aisle in shop order: fruit & veg, bakery, meat & fish, dairy & eggs, cupboard, herbs & spices, frozen, drinks, snacks, household, personal care, baby, pets. The aisle is guessed from the name; if you change it, the app remembers your choice for that item.
- Tick items as they go in the basket, then tap **Finish shopping**. The ticked items are saved as today's trip, and unticked ones stay on the list (or clear them all). You can also **share** the list as text.

## Recommendations: before you run out
- From your finished trips, SmartList works out how often you buy each item. It uses the median gap between purchases, so one early or late trip doesn't throw it off, and different spellings like "Olive Oil" and "olive oil" count as the same item.
- When something is due (by default 2 days before, or earlier for items you buy less often):
  - it's **added to your list automatically**, marked **auto · usually every 3 weeks · last bought 19 days ago**. If you remove an auto item it's snoozed, so it isn't added straight back;
  - a **daily "Running out soon" notification** lists what's due, even when the app is closed;
  - the **Suggestions** tab shows everything due or overdue with **Add / Add all**, plus your full buying rhythm (every N days or weeks, how many times bought, whether you buy it very regularly).
- Items you seem to have stopped buying (overdue by more than 3 cycles) aren't suggested.
- Settings let you turn auto-add or notifications off, and choose how many days before to remind you.

## History
- Every finished list is kept. Open one to **Shop again**: tick what you want and it goes back on the current list, without duplicates.
- **Add a past trip** (a date plus one item per line) teaches SmartList your rhythm from day one.

## Backup & transfer
**Save to file / Share…** puts your list, all past trips and your aisle choices in one file. **Import from file…** offers **Replace** (for a new phone) or **Merge** (no duplicate trips).

Everything stays on the phone. There's no account, AI or internet connection needed.

## Tests
```
cd smartlist && ./gradlew :core:test
```
The tests cover rhythm learning (median gaps, merging spellings), due and overdue detection with snoozes and items already on the list, not nagging about items you stopped buying, type-ahead and favourites, aisle guessing (the user's choice wins), and the backup format and merge.
