# 1. Install

You need a computer, and either an Android emulator on it or an Android phone. iPhones do not work.
The steps are for Windows; on Mac or Linux only the ways to install Python and ADB differ.

## Python

1. Download Python 3 from <https://www.python.org/downloads/>.
2. In the installer, tick **Add Python to PATH**.
3. Open a new terminal and check it: `python --version`

## ADB

1. Download [Android platform-tools](https://developer.android.com/tools/releases/platform-tools) and unzip it,
   for example to `C:\platform-tools`.
2. Add that folder to PATH: search Windows for **environment variables**, open **Environment Variables**,
   select **Path**, choose **Edit > New**, and enter the folder.
3. Open a new terminal and check it: `adb version`

## The bot

1. Open the [repository on GitHub](https://github.com/AICodePlace/Electonics),
   choose **Code > Download ZIP** and unzip it.
2. Open a terminal in the `palmonbot` folder.
3. Install what it needs:

       pip install opencv-python numpy rapidocr onnxruntime anthropic

   `anthropic` is only for playing with Claude.

4. Check it: `python bot.py list` should print `none` for pictures, actions and readings.

## Updating later

Download it again and replace the old files. Keep the `profiles` and `my` folders: they hold
everything you taught the bot. They are only on your computer, so back them up: **Settings > Download backup** on the web page does it, without
your API keys.

Next: [Connect the emulator or phone](2-connect.md)
