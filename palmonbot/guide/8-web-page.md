# 8. Use the web page

Start it with `./start-ubuntu.sh`, `start-windows.bat` or `python web.py`. It opens at <http://127.0.0.1:8765>. Keep
the window with the program open: closing it stops the bot and the schedule. The page works on this computer only.

## First time

The **Home** page has a **Get ready** list. Choose **Do it** next to each step:

1. **Connect your game device.** In Settings, choose it under **Device**. For BlueStacks, use **Connect by address**.
2. **Remember which app is the game.** Open Palmon on the device, then choose **Remember this game**. The bot can then
   open the game by itself, and it never plays in another app.
3. **Show it the main screen, the purchase screens and the close button.** See Teach below.
4. **Connect an AI**, if you want one. See [AI player](10-ai-player.md).

## The game screen

It is always beside the page. The three buttons above it choose what your mouse does:

- **Watch**: nothing is tapped.
- **Control**: click to tap, drag to swipe, press longer to hold. This plays the game for real.
- **Draw box**: mark a button or number to teach.

**Live** keeps the picture up to date. **Back** presses Android's back button.

## Pages

| Page | What it is for |
|---|---|
| Home | Start play with one click, today's AI use, charts of your numbers, latest runs |
| AI player | Tick scenarios, set limits, start, or try one move at a time |
| Rules | Make rules from lists, put them in order, practice, and play without AI |
| Teach | Save buttons, numbers and actions |
| Knowledge | What the AI knows. Add guides from the web and your own notes |
| Schedule | Start play by itself at set times |
| History | AI moves per day, and the log of the last 100 runs |
| Settings | Device, AI service, daily limit, prices, alerts, backup |

While the bot plays, a bar at the bottom shows what it does, with **Show log** and **Stop**.

## Teach

**A button, screen or number:** choose **Refresh**, draw a box round it, say what it is, name it and choose **Save box**.
Save one **Purchase screen** for every shop screen.

**An action:** name it and choose **Start teaching**. Box a button and choose **Tap and save step**, wait for the next
screen, and repeat. Then choose **Finish action**. Every button is really tapped.

## Schedule

1. Tick your scenarios on **AI player**, or have rules ready.
2. On **Schedule**, choose the time, the days and the limits, then **Add to schedule**.

The computer must be awake, with this program and the device running. The page itself can be closed. A start is
skipped if the bot is busy, and is not made up later if the computer was off. Try the same scenarios by hand first,
because nobody is asked when a scheduled run starts.

## Limits and cost

**Most AI moves in a day** covers everything: manual, scheduled and single moves. If you enter the prices from your AI
service, Home and History show an estimate. It is the highest likely cost, because cheaper repeated input is not taken
off. Your service's own page has the real amount.

## Alerts and backup

- **Tell me when a run ends or needs me** uses your browser's notifications. The page must stay open in a tab.
- **Download backup** saves lessons, rules, scenarios, notes, schedule and settings in one zip, without API keys, run
  logs or AI use. **Restore** puts it back, with every scheduled start turned off until you turn it on.

## Play by rules

On **Rules**: **Check now** outlines what the bot recognises and shows your numbers and which rules are true.
**Practice run** says what it would do and taps nothing. **Start play** plays for the minutes you chose.

## Who can open the page

Only this computer. It has no password, so do not put it on the internet or forward its port. If it runs on
another machine that you reach by SSH, use a tunnel and open the same address on your own computer:

    ssh -L 8765:127.0.0.1:8765 you@your-server

If the port is in use, run `python web.py --port 8770`.
