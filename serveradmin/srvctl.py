#!/usr/bin/env python3
"""Client for the Server Admin API (Python 3 standard library only).

    export SRVADMIN_URL=https://img.example.com/srvadmin SRVADMIN_KEY=...

    srvctl.py info                                   host, OS, memory, disk, sudo, expiry
    srvctl.py exec "df -h /" [--cwd DIR] [--timeout S]   run, print output, exit with its code
    srvctl.py run "sudo apt-get upgrade -y" [--tty]  start a background job and follow its output
    srvctl.py jobs                                   list jobs
    srvctl.py follow <id>                            follow a job's output until it ends
    srvctl.py send <id> "text"                       type a line into a job (add --no-newline to skip Enter)
    srvctl.py kill <id>
    srvctl.py get <remote> [local]                   download a file
    srvctl.py put <local> <remote> [--mode 644]      upload a file
    srvctl.py ls [remote-dir]
    srvctl.py audit [--lines N]
"""
import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path


def call(method, path, body=None, raw_body=None, raw=False, timeout=960):
    base = os.environ.get("SRVADMIN_URL", "").rstrip("/")
    key = os.environ.get("SRVADMIN_KEY", "")
    if not base or not key:
        sys.exit("Set SRVADMIN_URL (e.g. https://img.example.com/srvadmin) and SRVADMIN_KEY.")
    if "://" not in base:
        base = "https://" + base
    data = raw_body if raw_body is not None else (None if body is None else json.dumps(body).encode())
    req = urllib.request.Request(base + path, data=data, method=method, headers={
        "Authorization": f"Bearer {key}", "User-Agent": "srvctl",
        "Content-Type": "application/octet-stream" if raw_body is not None else "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            out = r.read()
            return out if raw else (json.loads(out) if out else {})
    except urllib.error.HTTPError as e:
        try:
            detail = json.loads(e.read()).get("detail")
        except Exception:
            detail = None
        sys.exit(f"Error {e.code}: {detail or e.reason}")
    except urllib.error.URLError as e:
        sys.exit(f"Can't reach {base}: {e.reason}")


def follow(jid):
    since = 0
    try:
        while True:
            j = call("GET", f"/api/jobs/{jid}?since={since}")
            if j["skipped"]:
                print("\n[... earlier output dropped ...]", file=sys.stderr)
            sys.stdout.write(j["output"])
            sys.stdout.flush()
            since = j["next"]
            if not j["running"]:
                print(f"\n[job {jid} ended with exit code {j['exit_code']}]", file=sys.stderr)
                return j["exit_code"]
            time.sleep(1)
    except KeyboardInterrupt:
        print(f"\n[detached; the job keeps running. Follow again: srvctl.py follow {jid}]", file=sys.stderr)
        return 130


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="c", required=True)
    sub.add_parser("info")
    e = sub.add_parser("exec"); e.add_argument("cmd"); e.add_argument("--cwd", default="~")
    e.add_argument("--timeout", type=int, default=120); e.add_argument("--json", action="store_true")
    r = sub.add_parser("run"); r.add_argument("cmd"); r.add_argument("--cwd", default="~")
    r.add_argument("--tty", action="store_true", help="give it a terminal (for programs that prompt)")
    r.add_argument("--detach", action="store_true")
    sub.add_parser("jobs")
    f = sub.add_parser("follow"); f.add_argument("id")
    s = sub.add_parser("send"); s.add_argument("id"); s.add_argument("text")
    s.add_argument("--no-newline", action="store_true")
    k = sub.add_parser("kill"); k.add_argument("id")
    g = sub.add_parser("get"); g.add_argument("remote"); g.add_argument("local", nargs="?")
    p = sub.add_parser("put"); p.add_argument("local"); p.add_argument("remote"); p.add_argument("--mode", default="644")
    l = sub.add_parser("ls"); l.add_argument("path", nargs="?", default="~")
    a = sub.add_parser("audit"); a.add_argument("--lines", type=int, default=50)
    x = ap.parse_args()
    q = urllib.parse.quote

    if x.c == "info":
        print(json.dumps(call("GET", "/api/info"), indent=2))
    elif x.c == "exec":
        res = call("POST", "/api/exec", {"cmd": x.cmd, "cwd": x.cwd, "timeout": x.timeout})
        if x.json:
            print(json.dumps(res, indent=2))
        else:
            sys.stdout.write(res["stdout"])
            sys.stderr.write(res["stderr"])
            if res["timed_out"]:
                print(f"[timed out after {x.timeout}s]", file=sys.stderr)
        sys.exit(0 if res["exit_code"] == 0 else (res["exit_code"] if res["exit_code"] > 0 else 1))
    elif x.c == "run":
        j = call("POST", "/api/jobs", {"cmd": x.cmd, "cwd": x.cwd, "tty": x.tty})
        print(f"[job {j['id']}]", file=sys.stderr)
        if not x.detach:
            sys.exit(follow(j["id"]) or 0)
    elif x.c == "jobs":
        for j in call("GET", "/api/jobs"):
            state = "running" if j["running"] else f"exit {j['exit_code']}"
            print(f"{j['id']}  {state:<9} {time.strftime('%H:%M:%S', time.localtime(j['started']))}  {j['cmd'][:80]}")
    elif x.c == "follow":
        sys.exit(follow(x.id) or 0)
    elif x.c == "send":
        call("POST", f"/api/jobs/{x.id}/stdin", {"data": x.text + ("" if x.no_newline else "\n")})
    elif x.c == "kill":
        print(json.dumps(call("DELETE", f"/api/jobs/{x.id}"), indent=2))
    elif x.c == "get":
        data = call("GET", f"/api/files?path={q(x.remote)}", raw=True)
        dest = Path(x.local or Path(x.remote).name)
        dest.write_bytes(data)
        print(f"{dest} ({len(data)} bytes)")
    elif x.c == "put":
        data = Path(x.local).read_bytes()
        print(json.dumps(call("PUT", f"/api/files?path={q(x.remote)}&mode={x.mode}", raw_body=data)))
    elif x.c == "ls":
        res = call("GET", f"/api/ls?path={q(x.path)}")
        print(res["path"])
        for e in res["entries"]:
            print(f"  {e.get('type', '?'):<4} {e.get('mode', ''):<7} {e.get('size', ''):>12}  {e['name']}")
    elif x.c == "audit":
        sys.stdout.write(call("GET", f"/api/audit?lines={x.lines}", raw=True).decode())


if __name__ == "__main__":
    main()
