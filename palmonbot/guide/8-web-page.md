# 8. Use the web page

Double-click `start-windows.bat`, or run `python web.py` in the `palmonbot` folder. The page opens at
<http://127.0.0.1:8765>. Keep the black window open while you use it: closing it stops the bot.

## Connect

1. Choose **Connect emulator** and enter the address from BlueStacks, usually `127.0.0.1:5555`. A phone on a
   USB cable appears in **Device** by itself.
2. The game screen appears on the left. **Refresh screen** updates it, and **Keep refreshing** does so
   every few seconds.
3. For a second device, choose **Lessons for > Add another**. Each device needs its own lessons.

**Tap the box** presses the game without teaching anything, so you can move around from the page.

## Teach

- **Save a box:** draw it on the screen, choose what it is, name it and choose **Save box**. Start with the main
  screen, every purchase screen, and the close button (order 90). The page lists what is still missing.
- **Teach an action:** enter a name and choose **Start teaching**. For each button, draw a box and choose
  **Tap and save step**. After the last one, choose **Finish action**.
- **Try it** plays one action for real.

## Rules

Choose the checks, the actions in order, and how often at most, then **Add rule**. **Move up** makes a rule more
important. **Edit as text** shows the same rules as [text](4-rules.md).

## Play

1. **Check now** outlines what it recognises and shows the numbers and which rules are true.
2. **Practice run** says what it would do and taps nothing.
3. **Play for real** plays for the minutes you chose. **Stop** ends it at once.

## Who can open the page

Only this computer. It has no password, so do not put it on the internet or forward its port. If it runs on
another machine that you reach by SSH, use a tunnel and open the same address on your own computer:

    ssh -L 8765:127.0.0.1:8765 you@your-server

If the port is in use, run `python web.py --port 8770`.
