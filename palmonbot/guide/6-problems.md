# 6. Fix problems

| Problem | What to do |
|---|---|
| `adb was not found` | Add platform-tools to PATH and open a new terminal ([Install](1-install.md)) |
| `more than one device` | Add `--serial NAME` straight after `bot.py` |
| `adb devices` lists nothing | Emulator: turn on Android Debug Bridge and run `adb connect` again. Phone: try another cable and check USB debugging |
| `unauthorized` in `adb devices` | Unlock the phone and accept the message |
| `No module named cv2` | Run the `pip install` line again |
| `Readings need: pip install ...` | Run the command it shows |
| `Cannot tell which app is open` | Open the game, unlock the screen and try again. If it continues, this Android version reports the open app differently and the script needs a change |
| It finds a button but nothing happens | On Xiaomi phones, turn on USB debugging (Security settings) |
| A button is not found | See its score with `test`. Crop it again more tightly, or try `--threshold 0.9` |
| The wrong thing is tapped | Raise the threshold to `0.97`, or crop a more distinctive part |
| A number is misread or ignored | Run `read NAME` again, without the icon |
| `The screen size changed` | Go back to the old resolution, or teach everything again |
| `Not on the main screen, so rules are waiting` | Normal in menus. If it stays there, teach `90_close` for that screen. If you are on the main screen, crop `home` again |
| `step 02 did not appear` | A pop-up was in the way, the button was greyed out, or it looks different now. Teach the action again |
| A rule is true in `test` but does not run | It needs two looks in a row, and must wait for its `every` time |
| `rules.txt line 3: ...` | Fix that line. `python bot.py list` shows the names you can use |

If you ask for help, send the `test` output and a screenshot (`python bot.py shot` saves `screen.png`).
Check first that it shows nothing private.
