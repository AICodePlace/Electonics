#!/usr/bin/env python3
"""Web page for the bot. Run it, and it opens in your browser. Only this computer can reach it."""
import argparse
import base64
import io
import json
import os
import re
import subprocess
import sys
import threading
import time
import webbrowser
import zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from types import SimpleNamespace

import cv2

import ai
import bot
from logic import parse_rules

LOCK = threading.RLock()   # one request at a time: they share the state below
STATE = SimpleNamespace(profile="main", serial=None, threshold=0.95, shots={}, count=0, learning=None, player=None, move=None)
SETTINGS = bot.PROFILES / "settings.json"
RUNS = ai.MY / "runs"
SCHEDULE = ai.MY / "schedule.json"
FILES = {"/": ("index.html", "text/html; charset=utf-8"), "/style.css": ("style.css", "text/css; charset=utf-8"),
         "/app.js": ("app.js", "text/javascript; charset=utf-8"), "/fredoka.woff2": ("fredoka.woff2", "font/woff2"),
         "/nunito.woff2": ("nunito.woff2", "font/woff2")}


class Job:
    """One run of bot.py or ai.py at a time, with its output."""

    def __init__(self):
        self.proc, self.lines, self.title, self.began, self.stopped = None, [], "", 0, False

    def running(self):
        return self.proc is not None and self.proc.poll() is None

    def start(self, title, *cmd, script="bot.py", by="you"):
        if self.running():
            sys.exit("The bot is already running. Stop it first.")
        full = [sys.executable, "-u", str(bot.HERE / script), "--profile", STATE.profile,
                "--threshold", str(STATE.threshold)]
        if STATE.serial:
            full += ["--serial", STATE.serial]
        full += cmd
        game = ai.my_settings()["game"]
        if game and cmd[0] in ("run", "play"):
            full += ["--open", game]
        self.title, self.lines, self.began, self.stopped = title, [], time.time(), False
        self.proc = subprocess.Popen(full, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                     stdin=subprocess.DEVNULL, encoding="utf-8", errors="replace",
                                     env={**os.environ, "PYTHONIOENCODING": "utf-8"})
        keep = cmd[0] in ("run", "play") and "--dry-run" not in cmd
        threading.Thread(target=self.collect, args=(self.proc, self.lines, keep, title, by), daemon=True).start()

    def collect(self, proc, lines, keep, title, by):
        began = time.time()
        for line in proc.stdout:
            lines.append(line.rstrip())
            del lines[:-3000]
        proc.wait()
        if self.stopped:
            lines.append("Stopped by you.")
        if keep:
            text = "\n".join(lines)
            tokens = re.search(r"^Tokens used: ([\d,]+) in, ([\d,]+) out", text, re.M)
            last = next((l for l in reversed(lines) if l and not l.startswith("Tokens")), "")
            run = {"id": f"{int(began * 1000)}", "title": title, "by": by, "began": began, "ended": time.time(),
                   "moves": len(re.findall(r"^\d+\. ", text, re.M)) if tokens else
                   len(re.findall(r"^\d\d:\d\d:\d\d (?:tap|action) ", text, re.M)),
                   "in": int(tokens[1].replace(",", "")) if tokens else 0,
                   "out": int(tokens[2].replace(",", "")) if tokens else 0,
                   "result": last[:200], "attention": needs_you(lines), "log": lines}
            RUNS.mkdir(parents=True, exist_ok=True)
            (RUNS / f"{run['id']}.json").write_text(json.dumps(run), encoding="utf-8")
            for old in sorted(RUNS.glob("*.json"))[:-100]:
                old.unlink()

    def stop(self):
        if self.running():
            self.stopped = True
            self.proc.terminate()
            self.proc.wait(10)


def needs_you(lines):
    return any(l.startswith(("Stopping: please look", "Saw stop")) for l in lines[-6:])


JOB = Job()


def idle():
    if JOB.running():
        sys.exit("The bot is running. Stop it first.")


def take_shot():
    STATE.count += 1
    STATE.shots[STATE.count] = bot.screenshot(STATE)
    for old in list(STATE.shots)[:-5]:
        del STATE.shots[old]
    return STATE.count


def shot_of(body):
    img = STATE.shots.get(body.get("shot"))
    if img is None:
        sys.exit("That picture of the screen is too old. Refresh and draw the box again.")
    return img


def box_of(body):
    box = body.get("box")
    if not isinstance(box, list) or len(box) != 4:
        sys.exit("Draw a box on the screen first.")
    return [int(v) for v in box]


def png(img):
    return cv2.imencode(".png", img)[1].tobytes()


def thumb(img):
    return "data:image/png;base64," + base64.b64encode(png(img)).decode()


def rules_text():
    return bot.RULES.read_text(encoding="utf-8-sig") if bot.RULES.exists() else ""


def check_rules(text, pictures=None, readings=None, actions=None):
    return parse_rules(text,
                       bot.load_readings() if readings is None else readings,
                       bot.load_pictures(bot.TEMPLATES) if pictures is None else pictures,
                       bot.load_actions() if actions is None else actions)


def save_settings():
    bot.PROFILES.mkdir(exist_ok=True)
    data = json.loads(SETTINGS.read_text()) if SETTINGS.exists() else {}
    data["profile"] = STATE.profile
    data.setdefault("devices", {})[STATE.profile] = {"serial": STATE.serial, "threshold": STATE.threshold}
    SETTINGS.write_text(json.dumps(data, indent=2))


def switch_profile(name):
    bot.use_profile(name)
    data = json.loads(SETTINGS.read_text()) if SETTINGS.exists() else {}
    saved = data.get("devices", {}).get(name, {})
    STATE.profile, STATE.learning, STATE.shots = name, None, {}
    STATE.player = STATE.move = None
    STATE.serial, STATE.threshold = saved.get("serial"), saved.get("threshold", 0.95)


# Each function below answers POST /api/<its name without "api_">.

def api_state(body):
    profiles = {p.name for p in bot.PROFILES.iterdir() if p.is_dir()} if bot.PROFILES.is_dir() else set()
    text = rules_text()
    problem = ""
    try:
        check_rules(text)
    except ValueError as e:
        problem = str(e)
    return {
        "profile": STATE.profile, "profiles": sorted(profiles | {STATE.profile, "main"}),
        "serial": STATE.serial, "threshold": STATE.threshold,
        "pictures": [{"name": n, "img": thumb(i),
                      "kind": "stop" if bot.is_stop(n) else "tap" if bot.is_auto(n) else "home" if n == "home" else "see"}
                     for n, i in bot.load_pictures(bot.TEMPLATES).items()],
        "actions": [{"name": n, "steps": [thumb(i) for i in s.values()]} for n, s in bot.load_actions().items()],
        "readings": list(bot.load_readings()),
        "rules": text, "rules_problem": problem,
        "learning": STATE.learning and {"name": STATE.learning["name"],
                                        "steps": [thumb(i) for i in STATE.learning["steps"]]},
    }


def api_devices(body):
    out = bot.adb(SimpleNamespace(serial=None), "devices").decode(errors="replace")
    rows = [line.split("\t") for line in out.splitlines()[1:] if "\t" in line]
    return {"devices": [{"name": r[0], "state": r[1].strip()} for r in rows]}


def api_connect(body):
    address = str(body.get("address", "")).strip()
    if not address or address.startswith("-"):
        sys.exit("Enter the emulator's address, such as 127.0.0.1:5555")
    out = bot.adb(SimpleNamespace(serial=None), "connect", address).decode(errors="replace").strip()
    if not out.startswith(("connected", "already connected")):   # adb reports failure with exit code 0
        sys.exit(out or "Could not connect.")
    idle()
    STATE.serial, STATE.shots = address, {}
    save_settings()
    return {"message": f"Connected to {address}."}


def api_settings(body):
    idle()
    if "profile" in body:
        switch_profile(str(body["profile"]))
    if "serial" in body:
        STATE.serial, STATE.shots = body["serial"] or None, {}
    if "threshold" in body:
        value = float(body["threshold"])
        if not 0.5 <= value <= 1:
            sys.exit("Matching must be between 0.5 and 1.")
        STATE.threshold = value
    save_settings()
    return {}


def api_picture(body):
    return {"message": bot.save_picture(str(body.get("name", "")), shot_of(body), box_of(body))}


def api_reading(body):
    return {"message": bot.save_reading(str(body.get("name", "")), shot_of(body), box_of(body))}


def api_tap(body):
    idle()
    img, (x, y, w, h) = shot_of(body), box_of(body)
    if bot.cut(img, (x, y, w, h)) is None:
        sys.exit("The box is too small or off the screen. Nothing was tapped.")
    bot.tap(STATE, x + w // 2, y + h // 2)
    return {"message": "Tapped."}


def api_learn_start(body):
    name = str(body.get("name", ""))
    bot.check_new_action(name)
    STATE.learning = {"name": name, "steps": []}
    return {}


def need_learning():
    if not STATE.learning:
        sys.exit("No action is being taught.")
    return STATE.learning


def api_learn_step(body):
    learning = need_learning()
    part = bot.cut(shot_of(body), box_of(body))
    api_tap(body)
    learning["steps"].append(part.copy())
    return {"message": f"Step {len(learning['steps'])} saved and tapped."}


def api_learn_undo(body):
    if need_learning()["steps"]:
        STATE.learning["steps"].pop()
    return {"message": "Last step removed. The tap in the game is not undone."}


def api_learn_save(body):
    learning = need_learning()
    message = bot.save_action(learning["name"], learning["steps"])
    STATE.learning = None
    return {"message": message}


def api_learn_cancel(body):
    STATE.learning = None
    return {}


def api_delete(body):
    idle()
    kind, name = body.get("kind"), body.get("name")
    have = {"pictures": bot.load_pictures(bot.TEMPLATES), "actions": bot.load_actions(),
            "readings": bot.load_readings()}
    if kind not in have or name not in have[kind]:
        sys.exit("That is already gone.")
    try:
        check_rules(rules_text(), **have)
        before = True
    except ValueError:
        before = False
    have[kind] = {k: v for k, v in have[kind].items() if k != name}
    if before:
        try:
            check_rules(rules_text(), **have)
        except ValueError as e:
            sys.exit(f"A rule still uses '{name}'. Change that rule first. ({e})")
    if kind == "pictures":
        (bot.TEMPLATES / f"{name}.png").unlink()
    elif kind == "readings":
        bot.READINGS.write_text(json.dumps(have[kind], indent=2))
    else:
        folder = bot.ACTIONS / name
        for step in folder.glob("*.png"):
            step.unlink()
        folder.rmdir()
    return {"message": f"Deleted {name}."}


def api_rules(body):
    idle()
    text = str(body.get("text", ""))
    try:
        check_rules(text)
    except ValueError as e:
        sys.exit(f"Not saved. {e}")
    bot.RULES.parent.mkdir(parents=True, exist_ok=True)
    bot.RULES.write_text(text.strip() + "\n", encoding="utf-8")
    return {"message": "Rules saved."}


def api_look(body):
    shot = take_shot()
    return {"shot": shot, **bot.look(STATE, STATE.shots[shot])}


def api_run(body):
    minutes = float(body.get("minutes", 30))
    if not 0 < minutes <= 1440:
        sys.exit("Choose between 1 and 1440 minutes.")
    dry = bool(body.get("dry", True))
    if STATE.learning:
        sys.exit("Finish or cancel the action you are teaching first.")
    JOB.start("Practice run" if dry else "Playing by rules", "run", "--minutes", str(minutes), *(["--dry-run"] if dry else []))
    return {}


def api_do(body):
    name = str(body.get("name", ""))
    if name not in bot.load_actions():
        sys.exit(f"There is no action called '{name}'.")
    if STATE.learning:
        sys.exit("Finish or cancel the action you are teaching first.")
    JOB.start(f"Trying {name}", "do", name)
    return {}


def api_ai_state(body):
    data = ai.load_config()
    # Keys stay on the server: the page only learns whether there is one.
    return {"provider": data["provider"], "providers": {
        n: {**{k: v for k, v in c.items() if k != "key"}, "title": ai.PROVIDERS[n]["title"], "has_key": bool(c["key"]),
            "env_key": bool(ai.key_of(n, {"key": ""}))} for n, c in data["providers"].items()}}


def api_ai_save(body):
    idle()
    data = ai.load_config()
    name = body.get("provider", data["provider"])
    if name not in ai.PROVIDERS:
        sys.exit("Choose a provider.")
    cfg = data["providers"][name]
    if name == "compatible" and "base_url" in body:
        url = ai.check_url(str(body["base_url"]))
        if url != cfg["base_url"]:
            cfg["base_url"], cfg["key"] = url, ""   # never send one server's key to another
    if body.get("key"):
        key = str(body["key"]).strip()
        if not key.isascii() or not key.isprintable() or " " in key:
            sys.exit("That does not look like an API key.")
        cfg["key"] = key
    if body.get("forget_key"):
        cfg["key"] = ""
    if "model" in body:
        cfg["model"] = str(body["model"]).strip()
    if body.get("effort", "") in ("", "low", "medium", "high") and "effort" in body:
        cfg["effort"] = body["effort"]
    if body.get("coords") in ("pixels", "1000"):
        cfg["coords"] = body["coords"]
    data["provider"] = name
    ai.save_config(data)
    STATE.player = STATE.move = None
    return {"message": "AI settings saved."}


def api_ai_models(body):
    data = ai.load_config()
    models = ai.list_models(data["provider"], data["providers"][data["provider"]])
    return {"models": models, "message": f"Connected. {len(models)} models found."}


def api_ai_next(body):
    idle()
    STATE.move = None
    scenario = ai.pick([str(body.get("scenario", ""))])[0]
    if STATE.player is None or STATE.player.goal != scenario["goal"]:
        STATE.player = ai.Player(STATE, ai.load_config(), bot.need_game(STATE), scenario)
    shot = take_shot()
    try:
        move = STATE.player.choose(STATE.shots[shot])
    except ValueError as e:
        sys.exit(f"The AI's answer could not be used: {e}. Try again.")
    STATE.move = (move, STATE.shots[shot])
    return {"shot": shot, "move": {**move, "text": ai.describe(move)}, "tokens": STATE.player.tokens}


def api_ai_do(body):
    idle()
    if not STATE.move or not STATE.player:
        sys.exit("Ask for a move first.")
    (move, seen), STATE.move = STATE.move, None
    result = STATE.player.perform(move, seen)
    return {"message": {"done": "Done.", "nothing": "It had no effect, or the screen had changed.",
                        "refused": "Refused: the screen looks like spending.",
                        "stop": "The AI says this scenario is finished.",
                        "help": "The AI needs you: please look at the game."}[result]}


def api_ai_play(body):
    ids = [str(i) for i in body.get("scenarios") or []]
    if not ids:
        sys.exit("Tick at least one scenario.")
    ai.pick(ids)
    moves, minutes = int(body.get("moves", 100)), float(body.get("minutes", 60))
    rounds, every = int(body.get("rounds", 1)), float(body.get("every", 120))
    if not 1 <= moves <= 5000 or not 0 < minutes <= 1440 or not 1 <= rounds <= 24 or not 1 <= every <= 1440:
        sys.exit("Choose 1 to 5000 moves, 1 to 1440 minutes and 1 to 24 rounds.")
    if STATE.learning:
        sys.exit("Finish or cancel the action you are teaching first.")
    STATE.player = STATE.move = None
    JOB.start("AI playing", "play", ",".join(ids), "--moves", str(moves), "--minutes", str(minutes),
              "--rounds", str(rounds), "--every", str(every), script="ai.py")
    return {}


def api_ai_library(body):
    return {"scenarios": list(ai.load_scenarios().values()), "notes": ai.load_notes(), "learned": ai.learned()}


def api_ai_scenario(body):
    sid = str(body.get("id", ""))
    if body.get("delete"):
        ai.write_scenarios([s for s in ai.my_scenarios() if s["id"] != sid])
        return {"message": "Scenario restored." if sid in ai.load_scenarios() else "Scenario deleted."}
    ai.save_scenario(sid, str(body.get("name", "")), str(body.get("goal", "")), int(body.get("moves") or 0))
    return {"message": "Scenario saved."}


def api_ai_note(body):
    file = str(body.get("file", ""))
    if body.get("delete"):
        if file not in [n["file"] for n in ai.load_notes() if n["mine"]]:
            sys.exit("That note is gone.")
        (ai.MY / "knowledge" / file).unlink()
        message = "Note deleted."
    else:
        source = str(body.get("source", "")).strip()
        if source and (not source.startswith(("https://", "http://")) or len(source.split()) > 1):
            sys.exit("The source must be a web address.")
        ai.save_note(str(body.get("title", "")), str(body.get("text", "")), source, file)
        message = "Note saved. The AI reads it from now on."
    STATE.player = STATE.move = None
    return {"message": message}


def api_ai_fetch(body):
    return ai.condense(str(body.get("url", "")))


def api_ai_forget(body):
    (ai.MY / "learned.txt").unlink(missing_ok=True)
    return {"message": "The AI has forgotten what it learned."}


def load_runs():
    if not RUNS.is_dir():
        return []
    return [json.loads(p.read_text(encoding="utf-8")) for p in sorted(RUNS.glob("*.json"), reverse=True)]


def cost(use):
    s = ai.my_settings()
    return round((use["in"] * s["price_in"] + use["out"] * s["price_out"]) / 1e6, 4)


def api_history(body):
    return {"runs": [{**{k: v for k, v in r.items() if k != "log"}, "cost": cost(r)} for r in load_runs()],
            "days": [{"day": d, **u, "cost": cost(u)} for d, u in sorted(ai.usage().items())[-14:]]}


def api_run_log(body):
    for r in load_runs():
        if r["id"] == body.get("id"):
            return {"lines": r["log"]}
    sys.exit("That run is gone.")


def api_history_clear(body):
    idle()
    for p in RUNS.glob("*.json"):
        p.unlink()
    return {"message": "Run history cleared."}


def api_home(body):
    path = bot.READINGS.with_name("history.jsonl")
    points = [json.loads(l) for l in path.read_text().splitlines()] if path.exists() else []
    points = [p for p in points if p["t"] > time.time() - 7 * 86400]
    series = {}
    for name in bot.load_readings():
        got = [[p["t"], p[name]] for p in points if name in p]
        series[name] = got[::max(1, len(got) // 100)] + (got[-1:] if len(got) > 100 else [])
    today = ai.used_today()
    config = ai.load_config()
    return {"series": series, "today": {**today, "cost": cost(today)}, "settings": ai.my_settings(),
            "runs": api_history({})["runs"][:4], "next": next_run(),
            "ai_ready": bool(config["providers"][config["provider"]]["model"])}


def api_my_settings(body):
    idle()
    s = ai.my_settings()
    if "daily_moves" in body:
        s["daily_moves"] = int(body["daily_moves"])
        if not 1 <= s["daily_moves"] <= 10000:
            sys.exit("Choose a daily limit of 1 to 10,000 moves.")
    for k in ("price_in", "price_out"):
        if k in body:
            s[k] = float(body[k] or 0)
            if not 0 <= s[k] <= 10000:
                sys.exit("Enter the price for one million tokens.")
    if body.get("game") == "":
        s["game"] = ""
    write_my_settings(s)
    return {"message": "Saved."}


def write_my_settings(s):
    ai.MY.mkdir(exist_ok=True)
    (ai.MY / "settings.json").write_text(json.dumps(s, indent=2), encoding="utf-8")


def api_game_remember(body):
    game = bot.foreground(STATE)
    if not game or "launcher" in game.lower() or game.startswith("com.android."):
        sys.exit("Open Palmon on the device first, then try again.")
    write_my_settings({**ai.my_settings(), "game": game})
    return {"message": f"Remembered {game} as your game."}


def api_game_open(body):
    idle()
    game = ai.my_settings()["game"]
    if not game:
        sys.exit("Open the game by hand once, then choose Remember this game in Settings.")
    bot.open_game(SimpleNamespace(serial=STATE.serial, load=1), game)
    return {"message": "The game is open."}


def api_touch(body):
    """Mouse control from the page: a tap, a swipe or the back button."""
    idle()
    if body.get("key") == "back":
        bot.adb(STATE, "shell", "input", "keyevent", "4")
        return {}
    h, w = shot_of(body).shape[:2]
    x, y, x2, y2 = (int(body[k]) for k in ("x", "y", "x2", "y2"))
    if not (0 <= x < w and 0 <= y < h and 0 <= x2 < w and 0 <= y2 < h):
        sys.exit("That is off the screen.")
    if abs(x - x2) + abs(y - y2) < 12 and body.get("ms", 0) < 500:
        bot.tap(STATE, x, y)
    else:
        ms = min(max(int(body.get("ms", 300)), 100), 5000)
        bot.adb(STATE, "shell", "input", "swipe", *map(str, (x, y, x2, y2, ms)))
    return {}


# ---- schedule

def load_schedule():
    return json.loads(SCHEDULE.read_text(encoding="utf-8")) if SCHEDULE.exists() else []


def write_schedule(items):
    ai.MY.mkdir(exist_ok=True)
    SCHEDULE.write_text(json.dumps(items, indent=2), encoding="utf-8")


def next_run():
    """The next start, as {"at": seconds, "name": ...}, or None."""
    best = None
    now = time.time()
    for s in load_schedule():
        if not s["on"]:
            continue
        hour, minute = map(int, s["time"].split(":"))
        for ahead in range(8):
            d = time.localtime(now)
            at = time.mktime((d.tm_year, d.tm_mon, d.tm_mday + ahead, hour, minute, 0, 0, 0, -1))
            if at > now and time.localtime(at).tm_wday in s["days"]:
                if not best or at < best["at"]:
                    best = {"at": at, "name": schedule_name(s)}
                break
    return best


def schedule_name(s):
    if s["kind"] == "rules":
        return "Play by rules"
    have = ai.load_scenarios()
    return ", ".join(have[i]["name"] for i in s["scenarios"] if i in have) or "Nothing left to play"


def api_schedule(body):
    return {"items": [{**s, "name": schedule_name(s)} for s in load_schedule()], "next": next_run()}


def api_schedule_save(body):
    items = load_schedule()
    if body.get("delete"):
        write_schedule([s for s in items if s["id"] != body["delete"]])
        return {"message": "Removed from the schedule."}
    if "toggle" in body:
        for s in items:
            if s["id"] == body["toggle"]:
                s["on"] = not s["on"]
        write_schedule(items)
        return {}
    kind, clock = body.get("kind"), str(body.get("time", ""))
    days = sorted({int(d) for d in body.get("days") or []})
    if not re.fullmatch(r"([01]\d|2[0-3]):[0-5]\d", clock):
        sys.exit("Choose a time.")
    if not days or days[0] < 0 or days[-1] > 6:
        sys.exit("Choose at least one day.")
    ids = [str(i) for i in body.get("scenarios") or []]
    if kind == "ai":
        ai.pick(ids)
    elif kind != "rules":
        sys.exit("Choose what to play.")
    moves, minutes = int(body.get("moves") or 0), float(body.get("minutes") or 0)
    if not 1 <= moves <= 5000 or not 1 <= minutes <= 1440:
        sys.exit("Choose 1 to 5000 moves and 1 to 1440 minutes.")
    new = {"id": str(int(time.time() * 1000)), "on": True, "kind": kind, "time": clock, "days": days,
           "scenarios": ids, "moves": moves, "minutes": minutes, "profile": STATE.profile, "last": ""}
    write_schedule(sorted(items + [new], key=lambda s: s["time"]))
    return {"message": "Added to the schedule."}


def run_due():
    """Start what is planned for this minute. Something missed while the page was closed is not made up for."""
    now, today = time.strftime("%H:%M"), time.strftime("%Y-%m-%d")
    items = load_schedule()
    for s in items:
        if not s["on"] or s["time"] != now or time.localtime().tm_wday not in s["days"] or s["last"] == today:
            continue
        s["last"] = today
        write_schedule(items)
        if JOB.running() or STATE.learning:
            print(f"{now} skipped '{schedule_name(s)}': the bot was busy.", flush=True)
            continue
        if s["profile"] != STATE.profile:
            switch_profile(s["profile"])
        try:
            if s["kind"] == "rules":
                JOB.start("Playing by rules", "run", "--minutes", str(s["minutes"]), by="schedule")
            else:
                have = ai.load_scenarios()
                ids = [i for i in s["scenarios"] if i in have]
                if ids:
                    JOB.start("AI playing", "play", ",".join(ids), "--moves", str(s["moves"]),
                              "--minutes", str(s["minutes"]), script="ai.py", by="schedule")
        except SystemExit as e:
            print(f"{now} could not start: {e}", flush=True)
        return


def watch_clock():
    while True:
        try:
            with LOCK:
                run_due()
        except Exception as e:   # one bad entry must not end the schedule
            print(f"Schedule problem: {type(e).__name__}: {e}", flush=True)
        time.sleep(15)


# ---- backup

SAFE = re.compile(r"(?:profiles/[\w-]+/(?:templates/[\w-]+\.png|actions/[\w-]+/\d+\.png|readings\.json|rules\.txt|history\.jsonl)"
                  r"|my/(?:scenarios\.json|schedule\.json|settings\.json|learned\.txt|knowledge/[\w-]+\.md))", re.A)


def make_backup():
    """Everything taught and written, as a zip. Never the API keys, which are in profiles/ai.json."""
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for root in (bot.PROFILES, ai.MY):
            for p in sorted(root.rglob("*")) if root.is_dir() else ():
                name = p.relative_to(bot.HERE).as_posix()
                if p.is_file() and SAFE.fullmatch(name):
                    z.write(p, name)
    return out.getvalue()


def restore_backup(data):
    idle()
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            items = [i for i in z.infolist() if not i.is_dir()]
            if not items or any(not SAFE.fullmatch(i.filename) for i in items):
                sys.exit("That is not a backup made by this bot. Nothing was changed.")
            if sum(i.file_size for i in items) > 200_000_000:
                sys.exit("That backup is too large. Nothing was changed.")
            files = {i.filename: z.read(i) for i in items}
            for name, content in files.items():
                if name.endswith(".json"):
                    json.loads(content)
    except (zipfile.BadZipFile, ValueError, RuntimeError, NotImplementedError, EOFError):
        sys.exit("That file is damaged or is not a backup. Nothing was changed.")
    for name, content in files.items():
        path = bot.HERE / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(content)
    if "my/schedule.json" in files:   # nothing should start by itself just because a backup came back
        write_schedule([{**s, "on": False} for s in load_schedule()])
    STATE.player = STATE.move = STATE.learning = None
    return {"message": f"Restored {len(files)} files. Any schedule is switched off until you turn it on."}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, code, body, kind="application/json", **headers):
        data = body if isinstance(body, bytes) else json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Frame-Options", "DENY")
        for k, v in headers.items():
            self.send_header(k.replace("_", "-"), str(v))
        self.end_headers()
        self.wfile.write(data)

    def allowed(self):
        """Refuse other web sites open in the same browser: they must not control the game."""
        port = self.server.server_address[1]
        return self.headers.get("Host") in (f"127.0.0.1:{port}", f"localhost:{port}")

    def do_GET(self):
        if not self.allowed():
            return self.reply(403, {"error": "Not allowed."})
        if self.path not in FILES:
            return self.reply(404, {"error": "Not found."})
        file, kind = FILES[self.path]
        self.reply(200, (bot.HERE / "web" / file).read_bytes(), kind)

    def do_POST(self):
        # A page on another site cannot send this header without permission, which is never given.
        if not self.allowed() or self.headers.get("X-Palmon-Bot") != "1":
            return self.reply(403, {"error": "Not allowed."})
        name = self.path.removeprefix("/api/")
        try:
            size = int(self.headers.get("Content-Length") or 0)
            if size > (100_000_000 if name == "restore" else 5_000_000):
                self.close_connection = True
                return self.reply(413, {"error": "That is too large."})
            raw = self.rfile.read(size)
            if name == "restore":
                with LOCK:
                    return self.reply(200, restore_backup(raw))
            body = json.loads(raw or b"{}")
            # These two must answer at once, even while a screenshot is being taken.
            if name == "job":
                return self.reply(200, {"running": JOB.running(), "title": JOB.title, "lines": JOB.lines[-300:],
                                        "began": JOB.began, "attention": not JOB.running() and needs_you(JOB.lines)})
            if name == "stop":
                JOB.stop()
                return self.reply(200, {})
            with LOCK:
                if name == "backup":
                    return self.reply(200, make_backup(), "application/zip")
                if name == "shot":
                    shot = body.get("shot") or take_shot()
                    return self.reply(200, png(shot_of({"shot": shot})), "image/png", X_Shot=shot)
                fn = globals().get("api_" + name)
                if not fn:
                    return self.reply(404, {"error": "Not found."})
                self.reply(200, fn(body))
        except SystemExit as e:   # bot.py reports problems this way
            self.reply(400, {"error": str(e)})
        except bot.Halt as e:
            self.reply(400, {"error": str(e)})
        except ConnectionError:
            pass
        except Exception as e:
            self.reply(500, {"error": f"{type(e).__name__}: {e}"})


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--port", type=int, default=8765)
    p.add_argument("--no-browser", action="store_true")
    args = p.parse_args()
    if SETTINGS.exists():
        switch_profile(json.loads(SETTINGS.read_text()).get("profile", "main"))
    try:
        server = ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    except OSError:
        sys.exit(f"Port {args.port} is in use. Is the page open already? Otherwise try --port {args.port + 1}")
    url = f"http://127.0.0.1:{args.port}"
    print(f"Open {url}\nKeep this window open. Ctrl+C closes the page and stops the bot.")
    threading.Thread(target=watch_clock, daemon=True).start()
    if not args.no_browser:
        webbrowser.open(url)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        JOB.stop()


if __name__ == "__main__":
    main()
