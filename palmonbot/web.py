#!/usr/bin/env python3
"""Web page for the bot. Run it, and it opens in your browser. Only this computer can reach it."""
import argparse
import base64
import json
import os
import subprocess
import sys
import threading
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from types import SimpleNamespace

import cv2

import ai
import bot
from logic import parse_rules

LOCK = threading.RLock()   # one request at a time: they share the state below
STATE = SimpleNamespace(profile="main", serial=None, threshold=0.95, shots={}, count=0, learning=None, player=None, move=None)
SETTINGS = bot.PROFILES / "settings.json"


class Job:
    """One run of bot.py at a time, with its output."""

    def __init__(self):
        self.proc, self.lines, self.title = None, [], ""

    def running(self):
        return self.proc is not None and self.proc.poll() is None

    def start(self, title, *cmd, script="bot.py"):
        if self.running():
            sys.exit("The bot is already running. Stop it first.")
        full = [sys.executable, "-u", str(bot.HERE / script), "--profile", STATE.profile,
                "--threshold", str(STATE.threshold)]
        if STATE.serial:
            full += ["--serial", STATE.serial]
        self.title, self.lines = title, []
        self.proc = subprocess.Popen(full + list(cmd), stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                     stdin=subprocess.DEVNULL, encoding="utf-8", errors="replace",
                                     env={**os.environ, "PYTHONIOENCODING": "utf-8"})
        threading.Thread(target=self.collect, args=(self.proc, self.lines), daemon=True).start()

    @staticmethod
    def collect(proc, lines):
        for line in proc.stdout:
            lines.append(line.rstrip())
            del lines[:-1000]

    def stop(self):
        if self.running():
            self.proc.terminate()
            self.proc.wait(10)
            self.lines.append("Stopped by you.")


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
    JOB.start("Practice run" if dry else "Playing", "run", "--minutes", str(minutes), *(["--dry-run"] if dry else []))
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
        if self.path != "/":
            return self.reply(404, {"error": "Not found."})
        self.reply(200, (bot.HERE / "web.html").read_bytes(), "text/html; charset=utf-8")

    def do_POST(self):
        # A page on another site cannot send this header without permission, which is never given.
        if not self.allowed() or self.headers.get("X-Palmon-Bot") != "1":
            return self.reply(403, {"error": "Not allowed."})
        name = self.path.removeprefix("/api/")
        try:
            body = json.loads(self.rfile.read(int(self.headers.get("Content-Length") or 0)) or b"{}")
            # These two must answer at once, even while a screenshot is being taken.
            if name == "job":
                return self.reply(200, {"running": JOB.running(), "title": JOB.title, "lines": JOB.lines[-300:]})
            if name == "stop":
                JOB.stop()
                return self.reply(200, {})
            with LOCK:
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
