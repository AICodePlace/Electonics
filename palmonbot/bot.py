#!/usr/bin/env python3
"""Tap known buttons in a mobile game through ADB. See README.md.

  bot.py shot                 save a screenshot to screen.png
  bot.py crop 10_help         draw a box round something, save it as a picture
  bot.py learn train_soldiers teach an action by showing each button in turn
  bot.py do train_soldiers    try one action now
  bot.py read army            draw a box round a number, save it as a reading
  bot.py list                 show everything you have taught it
  bot.py test                 show what it sees and which rules hold, tap nothing
  bot.py run [--dry-run]      play by your rules (Ctrl+C stops)
"""
import argparse
import json
import re
import subprocess
import sys
import time
from pathlib import Path

import cv2
import numpy as np

from logic import NAME, parse_reading, parse_rules

HERE = Path(__file__).resolve().parent
PROFILES = HERE / "profiles"   # one folder of lessons per device
MAX_REPEATS = 5   # taps on one button with no other button in between
REST = 300        # seconds a button is ignored after MAX_REPEATS
STEP_WAIT = 8     # seconds an action waits for its next button to appear
MIN_OCR = 0.8     # how sure the number reader must be


class Halt(Exception):
    """The bot must stop and hand over to the player."""


def use_profile(name):
    """Choose whose lessons to use. Sets the paths everything below reads."""
    global TEMPLATES, ACTIONS, READINGS, RULES
    if not re.fullmatch(r"[A-Za-z0-9_-]+", name):
        sys.exit("Use only letters, digits, _ and - in the profile name.")
    base = PROFILES / name
    TEMPLATES, ACTIONS = base / "templates", base / "actions"
    READINGS, RULES = base / "readings.json", base / "rules.txt"


use_profile("main")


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


def open_game(args, package):
    """Bring the game to the front, starting it if needed."""
    if foreground(args) == package:
        return
    print(f"Opening {package}. This can take a minute.", flush=True)
    adb(args, "shell", "monkey", "-p", package, "-c", "android.intent.category.LAUNCHER", "1")
    for _ in range(30):
        time.sleep(1)
        if foreground(args) == package:
            time.sleep(args.load)   # the game's own loading screen
            return
    sys.exit("The game did not open. Open it by hand and try again.")


def record(values):
    """Keep a reading history for the charts, at most one line in five minutes."""
    values = {k: v for k, v in values.items() if v is not None and not k.endswith("_max")}
    path = READINGS.with_name("history.jsonl")
    lines = path.read_text().splitlines() if path.exists() else []
    now = int(time.time())
    if not values or (lines and now - json.loads(lines[-1])["t"] < 300):
        return
    path.write_text("\n".join(lines[-4999:] + [json.dumps({"t": now, **values})]) + "\n")


def load_pictures(folder):
    found = {}
    for p in sorted(folder.glob("*.png")):
        img = cv2.imread(str(p), cv2.IMREAD_COLOR)
        if img is None:
            sys.exit(f"Cannot read {p}")
        found[p.stem] = img
    return found


def load_actions():
    if not ACTIONS.is_dir():
        return {}
    return {d.name: load_pictures(d) for d in sorted(ACTIONS.iterdir()) if d.is_dir()}


def load_readings():
    return json.loads(READINGS.read_text()) if READINGS.exists() else {}


def load_rules(readings, pictures, actions):
    if not RULES.exists():
        return []
    try:
        rules = parse_rules(RULES.read_text(encoding="utf-8-sig"), readings, pictures, actions)
    except ValueError as e:
        sys.exit(str(e))
    if rules and "home" not in pictures:
        sys.exit("Rules need a picture called 'home', so they only run on the main screen.\n"
                 "Open the main screen and run: bot.py crop home")
    return rules


def is_stop(name):
    return name.startswith("stop")


def is_auto(name):
    """Pictures that start with a digit are tapped whenever they are seen."""
    return name[0].isdigit()


def tap(args, x, y):
    adb(args, "shell", "input", "tap", str(x), str(y))


def choose_box(img):
    scale = min(1.0, 900 / max(img.shape[:2]))
    small = cv2.resize(img, None, fx=scale, fy=scale)
    title = "Draw a box, then press Enter"
    box = cv2.selectROI(title, small)
    cv2.destroyAllWindows()
    return [int(v / scale) for v in box]


def cut(img, box):
    """The part of img inside box, or None if the box is not usable."""
    x, y, w, h = box
    if x < 0 or y < 0 or w < 8 or h < 8 or x + w > img.shape[1] or y + h > img.shape[0]:
        return None
    return img[y:y + h, x:x + w]


_ocr = None


def read_number(screen, spec):
    """Return (value, maximum, text). Value is None if it cannot be read safely."""
    global _ocr
    if [screen.shape[1], screen.shape[0]] != spec["screen"]:
        sys.exit("The screen size changed since the readings were made. Make them again.")
    if _ocr is None:
        try:
            from rapidocr import RapidOCR
import utils.transport
import utils.session
        except ImportError:
            sys.exit("Readings need: pip install rapidocr onnxruntime")
        _ocr = RapidOCR(params={"Global.log_level": "error"})
    img = cut(screen, spec["box"])
    if img.shape[0] < 40:
        scale = 40 / img.shape[0]
        img = cv2.resize(img, None, fx=scale, fy=scale, interpolation=cv2.INTER_CUBIC)
    res = _ocr(img, use_det=False, use_cls=False, use_rec=True)
    if not res.txts:
        return None, None, ""
    text = res.txts[0]
    if res.scores[0] < MIN_OCR:
        return None, None, text
    return (*parse_reading(text), text)


def read_all(screen, readings):
    values = {}
    for name, spec in readings.items():
        values[name], values[name + "_max"], _ = read_number(screen, spec)
    return values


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


BAD_BOX = "The box is empty, too small or off the screen. Nothing saved."
RESERVED = ("see", "not", "and", "do", "when", "every")


def check_name(name):
    if not re.fullmatch(NAME, name) or name.lower() in RESERVED:
        sys.exit("Start the name with a letter and use only letters, digits, _ and -.")


def save_picture(name, img, box):
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]*", name):
        sys.exit("Use only letters, digits, _ and - in the name.")
    part = cut(img, box)
    if part is None:
        sys.exit(BAD_BOX)
    TEMPLATES.mkdir(parents=True, exist_ok=True)
    cv2.imwrite(str(TEMPLATES / f"{name}.png"), part)
    use = ("the bot stops when it sees this" if is_stop(name) else
           "the bot taps this whenever it sees it" if is_auto(name) else
           "only looked at, for 'see' in rules")
    return f"Saved picture {name} ({use})."


def check_new_action(name):
    check_name(name)
    if (ACTIONS / name).exists():
        sys.exit(f"There is already an action called '{name}'. Delete it first: {ACTIONS / name}")


def save_action(name, steps):
    check_new_action(name)
    if not steps:
        sys.exit("No steps, so nothing was saved.")
    folder = ACTIONS / name
    folder.mkdir(parents=True)
    for i, part in enumerate(steps, 1):
        cv2.imwrite(str(folder / f"{i:02}.png"), part)
    return f"Saved action {name} with {len(steps)} steps."


def save_reading(name, img, box):
    check_name(name)
    if cut(img, box) is None:
        sys.exit(BAD_BOX)
    spec = {"box": list(box), "screen": [img.shape[1], img.shape[0]]}
    value, top, text = read_number(img, spec)
    readings = load_readings()
    readings[name] = spec
    READINGS.parent.mkdir(parents=True, exist_ok=True)
    READINGS.write_text(json.dumps(readings, indent=2))
    return f"Saved reading {name}. It saw '{text}' and read it as {show(value, top)}."


def cmd_crop(args):
    img = screenshot(args)
    print(save_picture(args.name, img, args.box or choose_box(img)))


def cmd_learn(args):
    check_new_action(args.name)
    steps = []
    print("Start on the main screen. Your boxes are really tapped, so the game moves on.")
    while True:
        q = f"Step {len(steps) + 1}: press Enter when the next button is showing, or type done: "
        if input(q).strip().lower() == "done":
            break
        img = screenshot(args)
        box = choose_box(img)
        part = cut(img, box)
        if part is None:
            print("No usable box, so nothing was tapped. Try again.")
            continue
        steps.append(part)
        tap(args, box[0] + box[2] // 2, box[1] + box[3] // 2)
    print(save_action(args.name, steps))


def cmd_read(args):
    check_name(args.name)
    img = screenshot(args)
    print(save_reading(args.name, img, args.box or choose_box(img)))


def show(value, top):
    if value is None:
        return "nothing it can use"
    return f"{value:,}" + (f" of {top:,}" if top is not None else "")


def cmd_list(args):
    print("Pictures: " + (", ".join(load_pictures(TEMPLATES)) or "none"))
    print("Actions:  " + (", ".join(f"{n} ({len(s)} steps)" for n, s in load_actions().items()) or "none"))
    print("Readings: " + (", ".join(load_readings()) or "none"))
    rules = RULES.read_text(encoding="utf-8-sig").splitlines() if RULES.exists() else []
    print("Rules:")
    for line in rules:
        if line.split("#")[0].strip():
            print("  " + line.strip())


def look(args, screen):
    """Everything the bot can tell from one screenshot."""
    pictures, readings = load_pictures(TEMPLATES), load_readings()
    seen, values = {}, {}
    found = {"pictures": [], "readings": [], "rules": []}
    for name, tpl in pictures.items():
        score, x, y = match(screen, tpl)
        seen[name] = score >= args.threshold
        h, w = tpl.shape[:2]
        found["pictures"].append({"name": name, "match": seen[name], "score": round(score, 3),
                                  "x": x, "y": y, "w": w, "h": h})
    for name, spec in readings.items():
        value, top, text = read_number(screen, spec)
        values[name], values[name + "_max"] = value, top
        found["readings"].append({"name": name, "text": text, "value": show(value, top)})
    for rule in load_rules(readings, pictures, load_actions()):
        found["rules"].append({"line": rule.line, "text": rule.text,
                               "holds": seen["home"] and rule.holds(values, seen.get)})
    return found


def cmd_test(args):
    found = look(args, screenshot(args))
    for p in found["pictures"]:
        print(f"{'MATCH' if p['match'] else '  -  '} {p['score']:.3f} {p['name']} at {p['x']},{p['y']}")
    for r in found["readings"]:
        print(f"READ  {r['name']}: saw '{r['text']}', {r['value']}")
    for r in found["rules"]:
        print(f"{'YES  ' if r['holds'] else 'no   '} {r['text']}")


def check_stops(args, screen, pictures):
    for name, tpl in pictures.items():
        if is_stop(name) and match(screen, tpl)[0] >= args.threshold:
            raise Halt(f"Saw {name}: stopping so you can take over.")


def do_action(args, name, steps, pictures, game):
    """Tap each step's button in turn. False if a button never appeared."""
    print(f"{time.strftime('%H:%M:%S')} action {name}", flush=True)
    for step, tpl in steps.items():
        deadline = time.monotonic() + STEP_WAIT
        while True:
            screen = screenshot(args)
            check_stops(args, screen, pictures)
            if foreground(args) != game:
                print("  the game is not in front, giving up on this action")
                return False
            score, x, y = match(screen, tpl)
            if score >= args.threshold:
                break
            if time.monotonic() > deadline:
                print(f"  step {step} did not appear, giving up on this action")
                return False
            time.sleep(0.5)
        print(f"  step {step}: tap {x},{y} ({score:.3f})", flush=True)
        tap(args, x, y)
        time.sleep(1.5)
    return True


def need_game(args):
    package = getattr(args, "open", None)
    if package:
        open_game(args, package)
        return package
    game = foreground(args)
    if not game:
        sys.exit("Cannot tell which app is open. Open the game and try again.")
    return game


def cmd_do(args):
    actions = load_actions()
    if args.name not in actions:
        sys.exit(f"There is no action called '{args.name}'. You have: {', '.join(actions) or 'none'}")
    ok = do_action(args, args.name, actions[args.name], load_pictures(TEMPLATES), need_game(args))
    print("Done." if ok else "Not finished.")


def cmd_run(args):
    pictures, actions, readings = load_pictures(TEMPLATES), load_actions(), load_readings()
    rules = load_rules(readings, pictures, actions)
    taps = {n: t for n, t in pictures.items() if is_auto(n)}
    if not taps and not rules:
        sys.exit("Nothing to do yet: add rules, or a picture whose name starts with a number.")
    game = need_game(args)
    print(f"Playing {game} for up to {args.minutes} minutes. Ctrl+C stops.")
    end = time.monotonic() + args.minutes * 60
    last, repeats, resting = None, 0, {}
    ready = {}         # rule line -> time it may run again
    held = set()       # rules that held on the previous look
    at_home = True
    while time.monotonic() < end:
        screen = screenshot(args)
        check_stops(args, screen, pictures)
        # Checked after the screenshot, so a tap never lands in another app.
        if foreground(args) != game:
            print("The game is not in front. Waiting.")
            held = set()
            time.sleep(args.interval)
            continue
        now = time.monotonic()

        def sees(name):
            return match(screen, pictures[name])[0] >= args.threshold

        if rules:
            was, at_home = at_home, sees("home")
            if was and not at_home:
                print("Not on the main screen, so rules are waiting.")
        chosen = None
        if rules and at_home:
            values = read_all(screen, readings)
            record(values)
            holding = {r.line for r in rules if ready.get(r.line, 0) <= now and r.holds(values, sees)}
            # A rule must hold on two looks in a row, in case one number was misread.
            chosen = next((r for r in rules if r.line in holding & held), None)
            held = holding
        else:
            held = set()
        if chosen:
            seen = ", ".join(f"{k} {v:,}" for k, v in values.items() if v is not None)
            print(f"{time.strftime('%H:%M:%S')} rule: {chosen.text}  [{seen}]", flush=True)
            if args.dry_run:
                print("  would do " + ", ".join(chosen.actions))
            else:
                for name in chosen.actions:
                    if not do_action(args, name, actions[name], pictures, game):
                        break
            ready[chosen.line] = time.monotonic() + chosen.every
            held = set()
            time.sleep(args.interval)
            continue
        for name, tpl in taps.items():
            if resting.get(name, 0) > now:
                continue
            score, x, y = match(screen, tpl)
            if score < args.threshold:
                continue
            print(f"{time.strftime('%H:%M:%S')} {'would tap' if args.dry_run else 'tap'} "
                  f"{name} at {x},{y} ({score:.3f})", flush=True)
            if not args.dry_run:
                tap(args, x, y)
            repeats = repeats + 1 if name == last else 1
            last = name
            if repeats >= MAX_REPEATS:
                print(f"{name} keeps coming back. Ignoring it for {REST // 60} minutes.")
                resting[name], repeats = now + REST, 0
            break
        time.sleep(args.interval)
    print("Time is up.")


def add_open(parser):
    parser.add_argument("--open", metavar="PACKAGE", help="open this app first, and play only in it")
    parser.add_argument("--load", type=float, default=25, help="seconds the game needs to load after opening")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--profile", default="main", help="whose lessons to use, such as emulator or phone")
    p.add_argument("--serial", help="device name from 'adb devices', if there are several")
    p.add_argument("--threshold", type=float, default=0.95, help="how close a match must be, 0 to 1")
    sub = p.add_subparsers(required=True)
    sub.add_parser("shot").set_defaults(fn=cmd_shot)
    c = sub.add_parser("crop")
    c.add_argument("name")
    c.add_argument("--box", type=int, nargs=4, metavar=("X", "Y", "W", "H"))
    c.set_defaults(fn=cmd_crop)
    n = sub.add_parser("learn")
    n.add_argument("name")
    n.set_defaults(fn=cmd_learn)
    d = sub.add_parser("do")
    d.add_argument("name")
    d.set_defaults(fn=cmd_do)
    m = sub.add_parser("read")
    m.add_argument("name")
    m.add_argument("--box", type=int, nargs=4, metavar=("X", "Y", "W", "H"))
    m.set_defaults(fn=cmd_read)
    sub.add_parser("list").set_defaults(fn=cmd_list)
    sub.add_parser("test").set_defaults(fn=cmd_test)
    r = sub.add_parser("run")
    r.add_argument("--dry-run", action="store_true")
    r.add_argument("--minutes", type=float, default=30)
    add_open(r)
    r.add_argument("--interval", type=float, default=3, help="seconds between looks")
    r.set_defaults(fn=cmd_run)
    args = p.parse_args()
    use_profile(args.profile)
    try:
        args.fn(args)
    except Halt as e:
        print(e)
    except KeyboardInterrupt:
        print("\nStopped.")


if __name__ == "__main__":
    main()
