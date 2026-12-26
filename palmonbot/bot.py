#!/usr/bin/env python3
"""Tap known buttons in a mobile game through ADB. See README.md.

  bot.py shot                 save a screenshot to screen.png
  bot.py crop 10_help         draw a box round a button, save it as a template
  bot.py test                 show what matches on the screen now, tap nothing
  bot.py run [--dry-run]      find buttons and tap them (Ctrl+C stops)
"""
import argparse
import re
import subprocess
import sys
import time
from pathlib import Path

import cv2
import numpy as np

HERE = Path(__file__).resolve().parent
TEMPLATES = HERE / "templates"
MAX_REPEATS = 5   # taps on one button with no other button in between
REST = 300        # seconds a button is ignored after MAX_REPEATS


def adb(args, *cmd):
    base = ["adb"] + (["-s", args.serial] if args.serial else [])
    try:
        r = subprocess.run(base + list(cmd), capture_output=True, timeout=30)
    except FileNotFoundError:
        sys.exit("adb was not found. Install Android platform-tools and add it to PATH.")
    except subprocess.TimeoutExpired:
        sys.exit("adb did not answer within 30 seconds. Check the connection.")
    if r.returncode:
        sys.exit("adb failed: " + r.stderr.decode(errors="replace").strip())
    return r.stdout


def screenshot(args):
    raw = adb(args, "exec-out", "screencap", "-p")
    img = cv2.imdecode(np.frombuffer(raw, np.uint8), cv2.IMREAD_COLOR) if raw else None
    if img is None:
        sys.exit("The device did not return a screenshot. Is its screen on?")
    return img


def foreground(args):
    """Package name of the app on screen, or None if it cannot be read."""
    out = adb(args, "shell", "dumpsys", "window").decode(errors="replace")
    m = re.search(r"mCurrentFocus=Window\{\S+ \S+ ([\w.]+)/", out)
    return m.group(1) if m else None


def load_templates():
    found = {}
    for p in sorted(TEMPLATES.glob("*.png")):
        img = cv2.imread(str(p), cv2.IMREAD_COLOR)
        if img is None:
            sys.exit(f"Cannot read {p}")
        found[p.stem] = img
    if not found:
        sys.exit("No templates yet. Make one with: bot.py crop 10_help")
    return found


def match(screen, tpl):
    """Return (score, centre x, centre y) of the best match."""
    h, w = tpl.shape[:2]
    if h > screen.shape[0] or w > screen.shape[1]:
        return 0.0, 0, 0
    res = cv2.matchTemplate(screen, tpl, cv2.TM_SQDIFF_NORMED)
    low, _, (x, y), _ = cv2.minMaxLoc(res)
    return 1.0 - low, x + w // 2, y + h // 2


def cmd_shot(args):
    cv2.imwrite(str(HERE / "screen.png"), screenshot(args))
    print("Saved", HERE / "screen.png")


def cmd_crop(args):
    if not re.fullmatch(r"[\w-]+", args.name):
        sys.exit("Use only letters, digits, _ and - in the name.")
    img = screenshot(args)
    if args.box:
        x, y, w, h = args.box
    else:
        scale = min(1.0, 900 / max(img.shape[:2]))
        small = cv2.resize(img, None, fx=scale, fy=scale)
        box = cv2.selectROI("Draw a box, then press Enter", small)
        cv2.destroyAllWindows()
        x, y, w, h = (int(v / scale) for v in box)
    if x < 0 or y < 0 or w < 8 or h < 8 or x + w > img.shape[1] or y + h > img.shape[0]:
        sys.exit("The box is empty, too small or off the screen. Nothing saved.")
    TEMPLATES.mkdir(exist_ok=True)
    out = TEMPLATES / f"{args.name}.png"
    cv2.imwrite(str(out), img[y:y + h, x:x + w])
    print("Saved", out)


def cmd_test(args):
    screen = screenshot(args)
    for name, tpl in load_templates().items():
        score, x, y = match(screen, tpl)
        print(f"{'MATCH' if score >= args.threshold else '  -  '} {score:.3f} {name} at {x},{y}")


def cmd_run(args):
    tpls = load_templates()
    stops = {n: t for n, t in tpls.items() if n.startswith("stop")}
    taps = {n: t for n, t in tpls.items() if n not in stops}
    if not taps:
        sys.exit("There are only stop templates, so there is nothing to tap.")
    game = foreground(args)
    if not game:
        sys.exit("Cannot tell which app is open. Open the game and try again.")
    print(f"Playing {game} for up to {args.minutes} minutes. Ctrl+C stops.")
    end = time.monotonic() + args.minutes * 60
    last, repeats, resting = None, 0, {}
    while time.monotonic() < end:
        screen = screenshot(args)
        for name, tpl in stops.items():
            if match(screen, tpl)[0] >= args.threshold:
                print(f"Saw {name}: stopping so you can take over.")
                return
        # Checked after the screenshot, so a tap never lands in another app.
        if foreground(args) != game:
            print("The game is not in front. Waiting.")
            time.sleep(args.interval)
            continue
        now = time.monotonic()
        for name, tpl in taps.items():
            if resting.get(name, 0) > now:
                continue
            score, x, y = match(screen, tpl)
            if score < args.threshold:
                continue
            print(f"{time.strftime('%H:%M:%S')} {'would tap' if args.dry_run else 'tap'} "
                  f"{name} at {x},{y} ({score:.3f})", flush=True)
            if not args.dry_run:
                adb(args, "shell", "input", "tap", str(x), str(y))
            repeats = repeats + 1 if name == last else 1
            last = name
            if repeats >= MAX_REPEATS:
                print(f"{name} keeps coming back. Ignoring it for {REST // 60} minutes.")
                resting[name], repeats = now + REST, 0
            break
        time.sleep(args.interval)
    print("Time is up.")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--serial", help="device name from 'adb devices', if there are several")
    p.add_argument("--threshold", type=float, default=0.95, help="how close a match must be, 0 to 1")
    sub = p.add_subparsers(required=True)
    sub.add_parser("shot").set_defaults(fn=cmd_shot)
    c = sub.add_parser("crop")
    c.add_argument("name")
    c.add_argument("--box", type=int, nargs=4, metavar=("X", "Y", "W", "H"))
    c.set_defaults(fn=cmd_crop)
    sub.add_parser("test").set_defaults(fn=cmd_test)
    r = sub.add_parser("run")
    r.add_argument("--dry-run", action="store_true")
    r.add_argument("--minutes", type=float, default=30)
    r.add_argument("--interval", type=float, default=3, help="seconds between looks")
    r.set_defaults(fn=cmd_run)
    args = p.parse_args()
    try:
        args.fn(args)
    except KeyboardInterrupt:
        print("\nStopped.")


if __name__ == "__main__":
    main()
