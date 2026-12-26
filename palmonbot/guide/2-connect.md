# 2. Connect the emulator or phone

Start with the emulator, where you can watch what the bot does.

## Emulator (BlueStacks 5)

Menu names can vary by version.

1. Install BlueStacks 5, and Palmon: Survival from the Play Store inside it.
2. In **Settings > Advanced**, turn on **Android Debug Bridge**. Note the address, usually `127.0.0.1:5555`.
3. Connect:

       adb connect 127.0.0.1:5555
       adb devices

   The address must be listed with the word `device`.
4. Move the window to your second screen. The bot does not use your mouse, so you can keep working.

Choose the emulator's resolution before you teach the bot anything. Changing it means teaching everything again.

## Android phone

1. In **Settings > About phone**, tap **Build number** seven times.
2. In **Developer options**, turn on **USB debugging**. Xiaomi phones may also need
   **USB debugging (Security settings)** before taps work.
3. Connect the USB cable, unlock the phone and accept **Allow USB debugging**.
4. Run `adb devices` and copy the phone's name.

Keep the phone unlocked with the game open, and do not use it while the bot runs.

## Using both

- Say which device you mean, straight after `bot.py`:

      python bot.py --serial 127.0.0.1:5555 test

- The screens differ in size, so each device needs its own lessons. Give each a profile, also straight after
  `bot.py`. Without one, the profile is `main`:

      python bot.py --profile phone --serial PHONE_NAME test

  Lessons are saved in `profiles/main`, `profiles/phone` and so on. If you use the same names in both, you can
  copy `rules.txt` from one to the other.
- With one game account, run one device at a time: logging in on one will probably disconnect the other.

Next: [Teach it](3-teach.md)
