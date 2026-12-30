#!/usr/bin/env python3
"""Sample photos: one photo per SDXL LoRA (sex and bdsm categories), each on the best-liked photo-real model of the
LoRA's family. Order: Illustrious, then Pony, then SDXL. Prompt AI on the server writes every prompt from IDEA and
the LoRA; this script never prints a prompt, a picture, a model or a LoRA name: only counts, job ids, statuses and
yes/no flags. It resumes: every LoRA it tried is kept in STATE_DIR/done.json, so run it again to go on.

Python 3 standard library only.

  export IMGGEN_URL=https://img.example.com IMGGEN_KEY=...
  IDEA="a realistic photo of ..." ALBUM=samplephotos python3 lora_photo_test.py

Environment:
  IMGGEN_URL, IMGGEN_KEY  the ImageGen API (required)
  IDEA                    the base idea (required); keep every person an adult
  ALBUM                   album name for the photos (default samplephotos)
  STATE_DIR               where done.json and album.txt are kept (default ~/.imggen-loratest/<ALBUM>)
  RETRY=1                 try again the LoRAs that failed or got no prompt last time

The GPU must already be on (state "ready"): the script waits up to 2 hours for it and never starts one.
"""
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request

U = os.environ["IMGGEN_URL"].rstrip("/")
K = os.environ["IMGGEN_KEY"]
IDEA = os.environ["IDEA"]
ALBUM = os.environ.get("ALBUM", "samplephotos")
STATE = os.path.expanduser(os.environ.get("STATE_DIR") or f"~/.imggen-loratest/{ALBUM}")
SIZES = {"portrait": (832, 1216), "landscape": (1216, 832), "square": (1024, 1024)}
REAL = re.compile(r"real|photo|lustify|juggernaut|natural|bigasp|pornmaster|analog|\braw\b|cinema|life ?like", re.I)
ORDER = {"illustrious": 0, "pony": 1, "sdxl": 2}
PROMPT_WAIT = 15 * 60   # Prompt AI on a T4 can take several minutes
PICTURE_WAIT = 25 * 60  # give up on a picture job after this (it is tried again next run)


def call(m, p, b=None):
    r = urllib.request.Request(U + p, data=json.dumps(b).encode() if b is not None else None, method=m,
                               headers={"Authorization": "Bearer " + K, "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(r, timeout=120) as o:
            return o.status, json.load(o)
    except urllib.error.HTTPError as e:
        return e.code, {"detail": e.read().decode(errors="replace")}
    except Exception as e:
        return 0, {"detail": type(e).__name__}


def say(*a):
    print(time.strftime("%H:%M"), *a, flush=True)


def flags(e):
    """Yes/no flags for an error text, so the text itself (which can quote rules or prompts) is never shown."""
    e = (e if isinstance(e, str) else json.dumps(e)).lower()
    return {k: k in e for k in ("minor", "consent", "real person", "memory", "size mismatch", "unknown lora", "gpu")}


def cats(x):
    return [c.strip() for c in str(x.get("category") or "sex").split(",")]


def main():
    os.makedirs(STATE, exist_ok=True)
    done_f, album_f = os.path.join(STATE, "done.json"), os.path.join(STATE, "album.txt")
    for _ in range(120):
        st, s = call("GET", "/api/state")
        if st == 200 and s.get("state") == "ready":
            break
        time.sleep(60)
    else:
        say("GPU not ready, stopped")
        sys.exit(1)

    _, c = call("GET", "/api/catalog")
    _, stats = call("GET", "/api/catalog/stats")
    stats = stats.get("stats", {})
    best = {}
    for fam in ORDER:
        ms = [m for m in c["models"] if m["arch"] == "sdxl" and m.get("family") == fam]
        real = [m for m in ms if REAL.search(m["name"] + " " + str(m.get("title")))
                and "hentai" not in str(m.get("category"))
                and any(x in str(m.get("category")) for x in ("sex", "bdsm", "any"))] or ms
        if real:
            best[fam] = max(real, key=lambda m: (stats.get(m["name"]) or {}).get("up", 0))["name"]
    loras = sorted([l for l in c["loras"] if l["arch"] == "sdxl" and l.get("family") in ORDER
                    and any(x in ("sex", "bdsm") for x in cats(l))], key=lambda l: ORDER[l["family"]])

    done = json.load(open(done_f)) if os.path.exists(done_f) else {}
    if os.environ.get("RETRY") == "1":
        done = {k: v for k, v in done.items() if v == "done"}
    if os.path.exists(album_f):
        aid = open(album_f).read().strip()
    else:
        _, a = call("POST", "/api/albums", {"name": ALBUM})
        aid = a.get("id") or ""
        open(album_f, "w").write(aid)
    say("LoRAs", len(loras), {f: sum(l["family"] == f for l in loras) for f in ORDER},
        "already tried", sum(l["name"] in done for l in loras), "album", bool(aid))

    def keep(name, v):
        done[name] = v
        json.dump(done, open(done_f, "w"))

    ok = fail = 0
    for i, l in enumerate(loras, 1):
        if l["name"] in done:
            continue
        model = best.get(l.get("family")) or best.get("sdxl")
        if not model:
            continue
        mode = "sex" if "sex" in cats(l) else "bdsm"
        kw = ", ".join(l.get("trigger_words") or [])
        idea = (f"With {model}: {IDEA}. Use the LoRA {l['name']}" + (f" (its keywords: {kw})" if kw else "") +
                ". Study what this LoRA is about and decide from it whether the picture shows one woman, several "
                "women, or a woman or women with a man.")
        st, r = call("POST", "/api/promptai", {"idea": idea, "target": "image", "mode": mode})
        res, j = None, {}
        if st == 200:
            t0 = time.time()
            while time.time() - t0 < PROMPT_WAIT:
                time.sleep(5)
                st2, j = call("GET", f"/api/chat/{r['job']}")
                if st2 == 200 and j.get("status") in ("done", "error"):
                    break
            if j.get("status") == "done":
                res = j.get("result")
            else:
                say(i, "prompt failed", "error" if j.get("status") == "error" else "timeout", flags(j.get("error") or ""))
        else:
            say(i, "prompt refused", st, flags(r.get("detail", "")))
        if not res or not res.get("prompt"):
            fail += 1
            keep(l["name"], "noprompt")
            continue
        prompt = res["prompt"]
        missing = [w for w in (l.get("trigger_words") or []) if w.lower() not in prompt.lower()]
        if missing:
            prompt += ", " + ", ".join(missing)
        w, h = SIZES.get(res.get("shape"), SIZES["portrait"])
        st, r = call("POST", "/api/generate", {
            "prompt": prompt, "negative_prompt": res.get("negative_prompt") or "", "model": model,
            "loras": [{"name": l["name"], "weight": l.get("default_weight", 0.8)}], "width": w, "height": h})
        if st != 200:
            fail += 1
            say(i, "refused", st, flags(r.get("detail", "")))
            keep(l["name"], "refused")
            continue
        jid, t0, lost = r["job"], time.time(), False
        while True:
            time.sleep(10)
            st, j = call("GET", f"/api/jobs/{jid}")
            if st == 200 and j.get("status") in ("done", "error", "cancelled"):
                break
            if st == 404 or time.time() - t0 > PICTURE_WAIT:  # backend restarted, or stuck
                lost = True
                break
        if lost:
            say(i, "job lost or too slow, tried again next run", st)
            continue
        if j["status"] == "done":
            ok += 1
            if aid:
                call("POST", f"/api/albums/{aid}/items", {"add": j.get("images") or []})
            say(i, "done", jid)
            keep(l["name"], "done")
        else:
            fail += 1
            say(i, "failed", jid, flags(j.get("error") or ""))
            keep(l["name"], "failed")
    say("finished: done", ok, "failed", fail)


if __name__ == "__main__":
    main()
