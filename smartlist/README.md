# SmartList: a shopping list that learns what you buy

## Install
Download **[SmartList.apk](https://github.com/AICodePlace/electonics/releases/download/smartlist-latest/SmartList.apk)** on your phone and open it. Each push to `smartlist/` builds a new APK at the same link.

## First start: "What do you buy regularly?"
- On first launch, tick the things you buy regularly from a list of common items (milk, bread, eggs, coffee, olive oil, toilet paper, detergent, …) or add your own.
- For each one, choose **Last bought** (today … 2 months ago) and **Usually every** (3 days … 3 months). Sensible amounts are pre-filled.
- Your answers are saved as *estimated* past trips, so reminders and auto-add work from day one. For example, "olive oil every 3 weeks, last bought 2 weeks ago" means it's due in a week. Your real shopping then gradually takes over.
- **Skip** is fine. You can reopen it any time from History or Settings (**Set up regular items**).

## Lists
- Keep **several lists**, e.g. Supermarket, Pharmacy or Market. Tap the list name at the top to switch, create, rename or delete lists.
- Each list has its own **aisle order**: drag ≡ (or use ↑ ↓) to match the order you walk through that shop. Items that become due are added to the list you usually buy them from.

## The list
- Add items quickly. Suggestions come from things you've bought before as you type ("ol" offers *Olive oil*), and the things you buy most appear as one-tap chips.
- Items are grouped by aisle in shop order: fruit & veg, bakery, meat & fish, dairy & eggs, cupboard, herbs & spices, frozen, drinks, snacks, household, personal care, baby, pets. The aisle is guessed from the name; if you change it, the app remembers your choice for that item.
- **Swipe right** to tick an item (into the basket), **swipe left** to delete it. The **− / +** buttons change the amount.
- **Scan a barcode** (▥) to add a product. Google's scanner is used, so no camera permission is needed. The name comes from the free **Open Food Facts** database (only the barcode number is sent). Unknown products are named once by you, and every barcode is remembered, so the next scan is instant and works offline.
- **Often bought with:** after adding something (e.g. spaghetti), the items you usually buy together with it (tomato sauce, parmesan) appear as one-tap chips.
- **Amounts are learned:** an item is added with the amount you usually buy (the most common of your recent purchases).
- Tick items as they go in the basket, then tap **Finish shopping**. The ticked items are saved as today's trip, and unticked ones stay on the list (or clear them all). You can also **share** the list as text.

## Recommendations: before you run out
- From your finished trips, SmartList works out how often you buy each item. It uses the median gap between purchases, so one early or late trip doesn't throw it off, and different spellings like "Olive Oil" and "olive oil" count as the same item.
- When something is due (by default 2 days before, or earlier for items you buy less often):
  - it's **added to your list automatically**, marked **auto · usually every 3 weeks · last bought 19 days ago**. If you remove an auto item it's snoozed, so it isn't added straight back;
  - a **daily "Running out soon" notification** lists what's due, even when the app is closed;
  - the **Suggestions** tab shows everything due or overdue with **Add / Add all**, plus your full buying rhythm (every N days or weeks, how many times bought, whether you buy it very regularly).
- Items you seem to have stopped buying (overdue by more than 3 cycles) aren't suggested.
- Settings let you turn auto-add or notifications off, and choose how many days before to remind you.

## Home-screen widget
Long-press the home screen → **Widgets** → **SmartList**. It shows the open list's items in aisle order: tap an item to tick it off, or tap the title or **+** to open the app. It updates by itself whenever the list changes (including auto-added items and items from AIChef).

## AIChef link
If AIChef is installed, the two apps share one shopping list:
- AIChef's **running low** and **add missing to shopping list** put items on your open SmartList list (marked *from AIChef*).
- When you **finish shopping**, the bought items are added to AIChef's pantry, with category and storage place guessed. Things it already has aren't duplicated.
- Each app has a **Link** switch in Settings (on by default). The apps talk only when **both** are on; switching it off in either app stops that app from sending *and* receiving. Either app works fine on its own.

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
The tests cover the first-start setup (estimates become a working rhythm that real trips then refine), several lists (and which list due items go on), "often bought with", amount learning and the − / + steps, cleaning of items received from AIChef, version-1 backup migration, rhythm learning (median gaps, merging spellings), due and overdue detection with snoozes and items already on the list, not nagging about items you stopped buying, type-ahead and favourites, aisle guessing (the user's choice wins), and the backup format and merge.
