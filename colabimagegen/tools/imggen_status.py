#!/usr/bin/env python3
"""A safe summary of the ImageGen server for an agent: GPU state, Colab sessions and cost, and how many things are
running. Prints no prompt, title, story, picture, model or LoRA name. Python 3 standard library only.

  export IMGGEN_URL=https://img.example.com IMGGEN_KEY=...
  python3 colabimagegen/tools/imggen_status.py           # summary
  python3 colabimagegen/tools/imggen_status.py --idle    # exit 0 if nothing runs (safe to restart), 1 if busy
  python3 colabimagegen/tools/imggen_status.py --wait ready [--timeout 900]   # wait for a GPU state
"""
import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.request

U = os.environ["IMGGEN_URL"].rstrip("/")
K = os.environ["IMGGEN_KEY"]


def get(p):
    r = urllib.request.Request(U + p, headers={"Authorization": "Bearer " + K})
    try:
        with urllib.request.urlopen(r, timeout=60) as o:
            return json.load(o)
    except urllib.error.HTTPError as e:
        return {"_error": e.code}
    except Exception as e:
        return {"_error": type(e).__name__}


def busy():
    """Counts of running things, by kind."""
    wf = get("/api/workflow").get("workflows") or []
    ag = get("/api/agent").get("chats") or []
    jobs = get("/api/jobs").get("jobs") or []
    ba = get("/api/batch").get("batches") or []
    st = get("/api/story").get("stories") or []
    return {
        "workflows": sum(w.get("status") in ("running", "queued", "scheduled") for w in wf),
        "agent": sum(c.get("status") == "thinking" for c in ag),
        "jobs": sum(j.get("status") not in ("done", "error", "cancelled") for j in jobs),
        "multi": sum(b.get("status") == "running" for b in ba),
        "stories": sum(s.get("status") in ("waiting", "starting", "writing") for s in st),
    }


def state():
    s = get("/api/state")
    return {"state": s.get("state"), "gpu": s.get("gpu"), "link": s.get("link"),
            "prompt_models_loaded": sum(m.get("state") == "ready" for m in s.get("llms") or [] if m.get("role") == "prompt"),
            "chat_models_loaded": sum(m.get("state") == "ready" for m in s.get("llms") or [] if m.get("role") == "chat")}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--idle", action="store_true")
    ap.add_argument("--wait")
    ap.add_argument("--timeout", type=int, default=900)
    a = ap.parse_args()
    if a.wait:
        t0 = time.time()
        while time.time() - t0 < a.timeout:
            s = state()
            if s["state"] == a.wait or s["state"] == "error":
                print(json.dumps(s))
                sys.exit(0 if s["state"] == a.wait else 1)
            time.sleep(15)
        print(json.dumps(state()))
        sys.exit(1)
    b = busy()
    if a.idle:
        print(json.dumps(b))
        sys.exit(1 if any(b.values()) else 0)
    c = get("/api/colab/sessions")
    print(json.dumps({**state(),
                      "colab_sessions": [{"hardware": x.get("hardware"), "ours": x.get("ours"),
                                          "joinable": x.get("joinable")} for x in c.get("sessions") or []],
                      "usage": c.get("usage"), "running": b}, indent=1))


if __name__ == "__main__":
    main()
