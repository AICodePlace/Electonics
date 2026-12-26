#!/usr/bin/env python3
"""Manage an ImageGen server from any terminal, through its API (Python 3 standard library only).

    export IMGGEN_URL=https://img.example.com IMGGEN_KEY=xxxxx-xxxxx-xxxxx-xxxxx-xxxxx

    imggenctl.py state                         GPU state, model, auto-stop
    imggenctl.py catalog                       all models and LoRAs
    imggenctl.py civitai <link> [--name N] [--weight W] [--category C] [--dry-run]
    imggenctl.py add-model <name> <source> [--arch sdxl|sd15|wan5b]   (wan5b: Wan 2.2 TI2V-5B video repo)
    imggenctl.py add-lora <name> <source> [--arch sdxl|sd15|wan5b] [--weight W] [--trigger "a, b"]
    imggenctl.py set-lora <name> [--weight W] [--trigger "a, b"] [--family F] [--category sex|bdsm|hentai|pixg|presex|ansex|hesex|gore|any]
    imggenctl.py set-model <name> [--family F] [--category sex|bdsm|hentai|pixg|presex|ansex|hesex|gore|any]   F: sdxl|pony|illustrious|sd15|wan5b|any|auto
                                               (which LoRAs the app lists for a model; auto = from Civitai)
    imggenctl.py rm <model|lora> <name>
    imggenctl.py default <model>
    imggenctl.py token civitai|civitai_red|hf [<value>]    set a token (empty value or --clear removes it)
    imggenctl.py tokens                        which tokens are set
    imggenctl.py start [L4|T4|A100|A100-80]  /  stop
    imggenctl.py autostop <minutes>            0 = never
    imggenctl.py gen "<prompt>" [-n 2] [--model M] [--lora name:0.8] [--out DIR]
                     with a video model: [--image GALLERY.png] [--seconds 3] [--size 480x832] [--steps N]
    imggenctl.py log
"""
import argparse
import getpass
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path


def call(method, path, body=None, raw=False):
    base = os.environ.get("IMGGEN_URL", "").rstrip("/")
    key = os.environ.get("IMGGEN_KEY", "")
    if not base or not key:
        sys.exit("Set IMGGEN_URL and IMGGEN_KEY first.")
    if "://" not in base:
        base = "https://" + base
    req = urllib.request.Request(base + path, method=method,
                                 data=None if body is None else json.dumps(body).encode(),
                                 headers={"Authorization": f"Bearer {key}", "Content-Type": "application/json",
                                          "User-Agent": "imggenctl"})
    try:
        with urllib.request.urlopen(req, timeout=120) as r:
            data = r.read()
            return data if raw else (json.loads(data) if data else {})
    except urllib.error.HTTPError as e:
        try:
            detail = json.loads(e.read()).get("detail")
        except Exception:
            detail = None
        sys.exit(f"Error {e.code}: {detail or e.reason}")
    except urllib.error.URLError as e:
        sys.exit(f"Can't reach {base}: {e.reason}")


def show(x):
    print(json.dumps(x, indent=2, ensure_ascii=False))


def q(s):
    return urllib.parse.quote(s, safe="")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("state")
    sub.add_parser("catalog")
    c = sub.add_parser("civitai")
    c.add_argument("url")
    c.add_argument("--name")
    c.add_argument("--weight", type=float, default=1.0)
    c.add_argument("--dry-run", action="store_true")
    c.add_argument("--replace", action="store_true")
    c.add_argument("--category", choices=["sex", "bdsm", "hentai", "pixg", "presex", "ansex", "hesex", "gore", "any"])
    m = sub.add_parser("add-model")
    m.add_argument("name"); m.add_argument("source"); m.add_argument("--arch", default="sdxl")
    m.add_argument("--replace", action="store_true")
    l = sub.add_parser("add-lora")
    l.add_argument("name"); l.add_argument("source"); l.add_argument("--arch", default="sdxl")
    l.add_argument("--weight", type=float, default=1.0); l.add_argument("--trigger", default="")
    l.add_argument("--replace", action="store_true")
    sl = sub.add_parser("set-lora")
    sl.add_argument("name"); sl.add_argument("--weight", type=float); sl.add_argument("--trigger")
    sl.add_argument("--family")
    sl.add_argument("--category", choices=["sex", "bdsm", "hentai", "pixg", "presex", "ansex", "hesex", "gore", "any"])
    sm = sub.add_parser("set-model")
    sm.add_argument("name"); sm.add_argument("--family")
    sm.add_argument("--category", choices=["sex", "bdsm", "hentai", "pixg", "presex", "ansex", "hesex", "gore", "any"])
    r = sub.add_parser("rm")
    r.add_argument("kind", choices=["model", "lora"]); r.add_argument("name")
    d = sub.add_parser("default")
    d.add_argument("model")
    t = sub.add_parser("token")
    t.add_argument("which", choices=["civitai", "civitai_red", "hf"]); t.add_argument("value", nargs="?")
    t.add_argument("--clear", action="store_true")
    sub.add_parser("tokens")
    s = sub.add_parser("start")
    s.add_argument("gpu", nargs="?", default="L4")
    sub.add_parser("stop")
    a = sub.add_parser("autostop")
    a.add_argument("minutes", type=float)
    g = sub.add_parser("gen")
    g.add_argument("prompt"); g.add_argument("-n", "--count", type=int, default=1)
    g.add_argument("--model"); g.add_argument("--lora", action="append", default=[])
    g.add_argument("--seed", type=int, default=-1); g.add_argument("--out", default=".")
    g.add_argument("--image", help="video: gallery image to animate"); g.add_argument("--seconds", type=float)
    g.add_argument("--size", help="WIDTHxHEIGHT"); g.add_argument("--steps", type=int)
    sub.add_parser("log")
    x = ap.parse_args()

    if x.cmd == "state":
        st = call("GET", "/api/state")
        show({k: st.get(k) for k in ("state", "message", "gpu", "model", "gpu_info", "auto_stop_minutes",
                                     "stops_in_minutes", "ui_url", "default_model")})
    elif x.cmd == "catalog":
        show(call("GET", "/api/catalog"))
    elif x.cmd == "civitai":
        show(call("POST", "/api/catalog/civitai", {"url": x.url, "name": x.name, "weight": x.weight,
                                                   "dry_run": x.dry_run, "replace": x.replace,
                                                   "category": x.category}))
    elif x.cmd == "add-model":
        show(call("POST", "/api/catalog/models", {"name": x.name, "source": x.source, "arch": x.arch,
                                                  "replace": x.replace}))
    elif x.cmd == "add-lora":
        show(call("POST", "/api/catalog/loras", {
            "name": x.name, "source": x.source, "arch": x.arch, "weight": x.weight, "replace": x.replace,
            "trigger_words": [w.strip() for w in x.trigger.split(",") if w.strip()]}))
    elif x.cmd == "set-model":
        body = {k: v for k, v in (("family", x.family), ("category", x.category)) if v is not None}
        if not body:
            sys.exit("Give --family and/or --category.")
        show(call("PATCH", f"/api/catalog/models/{q(x.name)}", body))
    elif x.cmd == "set-lora":
        body = {}
        if x.family is not None:
            body["family"] = x.family
        if x.category is not None:
            body["category"] = x.category
        if x.weight is not None:
            body["default_weight"] = x.weight
        if x.trigger is not None:
            body["trigger_words"] = [w.strip() for w in x.trigger.split(",") if w.strip()]
        show(call("PATCH", f"/api/catalog/loras/{q(x.name)}", body))
    elif x.cmd == "rm":
        call("DELETE", f"/api/catalog/{x.kind}s/{q(x.name)}")
        print("removed")
    elif x.cmd == "default":
        show(call("PUT", "/api/catalog/default", {"model": x.model})["default_model"])
    elif x.cmd == "token":
        value = "" if x.clear else (x.value if x.value is not None else getpass.getpass(f"{x.which} token: "))
        show(call("PUT", "/api/secrets", {f"{x.which}_token": value}))
    elif x.cmd == "tokens":
        show(call("GET", "/api/secrets"))
    elif x.cmd == "start":
        show(call("POST", "/api/session", {"gpu": x.gpu})["message"])
    elif x.cmd == "stop":
        show(call("DELETE", "/api/session")["message"])
    elif x.cmd == "autostop":
        show(call("PUT", "/api/settings", {"auto_stop_minutes": x.minutes})["auto_stop_minutes"])
    elif x.cmd == "log":
        print(call("GET", "/api/log")["log"])
    elif x.cmd == "gen":
        loras = []
        for item in x.lora:
            n, _, w = item.partition(":")
            loras.append({"name": n, **({"weight": float(w)} if w else {})})
        body = {"prompt": x.prompt, "count": x.count, "model": x.model, "loras": loras, "seed": x.seed,
                "image": x.image, "steps": x.steps}
        if x.seconds:
            body["frames"] = int(x.seconds * 24) // 4 * 4 + 1
        if x.size:
            body["width"], body["height"] = (int(v) for v in x.size.lower().split("x"))
        jid = call("POST", "/api/generate", {k: v for k, v in body.items() if v is not None})["job"]
        while True:
            j = call("GET", f"/api/jobs/{jid}")
            print(f"\r{j['status']}: {j.get('progress', '')[:60]:<60}", end="", flush=True)
            if j["status"] in ("done", "error"):
                break
            time.sleep(2)
        print()
        if j["status"] == "error":
            sys.exit(j.get("error"))
        out = Path(x.out)
        out.mkdir(parents=True, exist_ok=True)
        for name in j["images"]:
            (out / name).write_bytes(call("GET", f"/api/images/{q(name)}", raw=True))
            print("saved", out / name)


if __name__ == "__main__":
    main()
