#!/usr/bin/env python3
"""Colab ImageGen: run Stable Diffusion photo models on a Colab GPU from your laptop.

Needs the Google Colab CLI (`colab`) on your PATH, logged in.

    python3 imggen.py            interactive menu
    python3 imggen.py up         start GPU session, install, load model, print web UI link
    python3 imggen.py gen "a photo of ..." [-n 2] [--seed 42] [--model realvis-xl-v5] [--lora name:0.8]
    python3 imggen.py ui         print the web UI link and login
    python3 imggen.py status
    python3 imggen.py stop       stop the session and release the GPU
"""
import argparse
import base64
import json
import os
import shlex
import shutil
import subprocess
import sys
import time
import webbrowser
from pathlib import Path

HERE = Path(__file__).resolve().parent
REMOTE_HOME = "/content/imggen"
MARK = "@@IG@@"
SESSION = os.environ.get("IMGGEN_SESSION", "imggen")
OUT_DIR = Path(os.environ.get("IMGGEN_OUT", HERE / "outputs"))
GPUS = ["L4", "T4", "A100", "H100", "G4"]
SIZES = {"1": ("portrait", 832, 1216), "2": ("landscape", 1216, 832), "3": ("square", 1024, 1024),
         "4": ("tall 9:16", 768, 1344), "5": ("wide 16:9", 1344, 768)}

_exec_extra = None


# ------------------------------------------------------------------ colab CLI wrappers
COLAB_ARGS = shlex.split(os.environ.get("IMGGEN_COLAB_ARGS", ""))  # e.g. "--auth adc"


class ColabTimeout(RuntimeError):
    """A `colab` call that hung and was stopped (timed out, or cancelled with cancel_calls()).
    The Colab CLI sometimes never gets an answer from the VM; the next call usually works."""


# Calls in flight: id -> {"proc", "cmd", "started", "cancelled"}. Lets a server show and cancel stuck calls.
RUNNING = {}

# Seconds before a quick call (status, job poll, catalog push) counts as hung and is stopped.
QUICK_TIMEOUT = float(os.environ.get("IMGGEN_QUICK_TIMEOUT", "60"))


def colab(*args, capture=False, stdin=None, check=False, timeout=None):
    cmd = ["colab", *COLAB_ARGS, *args]
    try:
        p = subprocess.Popen(cmd, text=True,
                             stdin=subprocess.PIPE if stdin is not None else (subprocess.DEVNULL if capture else None),
                             stdout=subprocess.PIPE if capture else None, stderr=subprocess.PIPE if capture else None)
    except FileNotFoundError:
        raise SystemExit("The `colab` command was not found. Install it with: uv tool install google-colab-cli")
    call = {"proc": p, "cmd": args[0], "started": time.time(), "cancelled": False}
    RUNNING[id(p)] = call
    try:
        out, err = p.communicate(stdin, timeout=timeout)
    except subprocess.TimeoutExpired:
        p.kill()
        p.communicate()
        raise ColabTimeout(f"`colab {args[0]}` did not answer in {timeout:g}s")
    finally:
        RUNNING.pop(id(p), None)
    if call["cancelled"]:
        raise ColabTimeout(f"`colab {args[0]}` was cancelled after {time.time() - call['started']:.0f}s")
    r = subprocess.CompletedProcess(cmd, p.returncode, out, err)
    if check and r.returncode != 0:
        msg = (r.stderr or r.stdout or "").strip() if capture else ""
        raise RuntimeError(f"`{' '.join(cmd[:3])}` failed ({r.returncode}) {msg}")
    return r


def exec_extra():
    """Pass --timeout to `colab exec` when this CLI version has it."""
    global _exec_extra
    if _exec_extra is None:
        h = colab("exec", "--help", capture=True)
        _exec_extra = ["--timeout", "600"] if "--timeout" in (h.stdout + h.stderr) else []
    return _exec_extra


def running_calls():
    """The `colab` calls in flight, oldest first: [{"cmd", "seconds"}]."""
    now = time.time()
    return [{"cmd": c["cmd"], "seconds": round(now - c["started"], 1)}
            for c in sorted(list(RUNNING.values()), key=lambda c: c["started"])]


def cancel_calls(older_than=0.0):
    """Stop `colab` calls running longer than `older_than` seconds. Returns how many were stopped."""
    n = 0
    for c in list(RUNNING.values()):
        if time.time() - c["started"] >= older_than and c["proc"].poll() is None:
            c["cancelled"] = True
            c["proc"].kill()
            n += 1
    return n


def remote(code, quiet=False, timeout=700):
    """Run Python on the VM; the code reports back by printing MARK + json."""
    r = colab("exec", "-s", SESSION, *exec_extra(), capture=True, stdin=code, timeout=timeout)
    for line in (r.stdout or "").splitlines():
        if MARK in line:
            return json.loads(line.split(MARK, 1)[1])
    if not quiet:
        print(r.stdout[-2000:] if r.stdout else "", r.stderr[-2000:] if r.stderr else "", sep="\n")
    raise RuntimeError("No answer from the VM (is the session running? try menu option 1)")


API_SNIPPET = r'''
import json, urllib.request, urllib.error, pathlib
def _ig(method, path, body=None):
    req = urllib.request.Request("http://127.0.0.1:7861" + path, method=method,
        data=None if body is None else json.dumps(body).encode(),
        headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            out = json.loads(r.read())
    except Exception as e:
        h = pathlib.Path("%(home)s")
        rd = lambda n, k=0: (h / n).read_text()[-k:] if (h / n).exists() else ""
        out = {"offline": True, "reason": str(e), "phase": rd("phase").strip(),
               "log": rd("server.log", 1500) or rd("install.log", 1500) or rd("bootstrap.log", 1500)}
    print("%(mark)s" + json.dumps(out))
'''


def api(method, path, body=None, timeout=None):
    """Call the image server on the VM. Every call is quick (the server answers within 30 s), so a call
    that takes longer than QUICK_TIMEOUT is a hung `colab exec` and raises ColabTimeout."""
    code = API_SNIPPET % {"home": REMOTE_HOME, "mark": MARK}
    code += f"\n_ig({method!r}, {path!r}, json.loads({json.dumps(json.dumps(body))}))\n"
    return remote(code, timeout=timeout or QUICK_TIMEOUT)


# The backend replaces this to send its own model / LoRA catalog to the VM.
CONFIG_PROVIDER = None


def remote_files_code():
    """Python for the VM that writes the server code and the catalog there."""
    config = (json.dumps(CONFIG_PROVIDER(), indent=1).encode() if CONFIG_PROVIDER
              else (HERE / "config.json").read_bytes())
    files = {
        f"{REMOTE_HOME}/server.py": (HERE / "remote" / "server.py").read_bytes(),
        f"{REMOTE_HOME}/bootstrap.sh": (HERE / "remote" / "bootstrap.sh").read_bytes(),
        f"{REMOTE_HOME}/train_lora.py": (HERE / "remote" / "train_lora.py").read_bytes(),
        f"{REMOTE_HOME}/config.json": config,
    }
    payload = {k: base64.b64encode(v).decode() for k, v in files.items()}
    return (
        "import base64, json, os\n"
        f"os.makedirs({REMOTE_HOME!r} + '/loras', exist_ok=True)\n"
        f"for p, b in json.loads({json.dumps(json.dumps(payload))}).items():\n"
        "    open(p, 'wb').write(base64.b64decode(b))\n"
        f"print({MARK!r} + json.dumps({{'ok': True}}))\n"
    )


def write_remote_files():
    remote(remote_files_code(), timeout=180)


def launch_code(extra_env=None):
    """Python for the VM that starts bootstrap.sh (install once, then server.py) in the background."""
    env = {k: os.environ[k] for k in ("HF_TOKEN", "CIVITAI_TOKEN", "CIVITAI_RED_TOKEN", "IMGGEN_UI_PASSWORD", "IMGGEN_UI_USER")
           if os.environ.get(k)}
    env.update(extra_env or {})
    return (
        "import subprocess, os, json\n"
        f"env = dict(os.environ, **json.loads({json.dumps(json.dumps(env))}))\n"
        f"log = open({REMOTE_HOME!r} + '/bootstrap.log', 'a')\n"
        f"subprocess.Popen(['bash', {REMOTE_HOME!r} + '/bootstrap.sh'], cwd={REMOTE_HOME!r}, env=env,\n"
        "                 stdout=log, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, start_new_session=True)\n"
        f"print({MARK!r} + json.dumps({{'started': True}}))\n"
    )


# ------------------------------------------------------------------ actions
def session_alive():
    try:
        return colab("status", "-s", SESSION, capture=True, timeout=QUICK_TIMEOUT).returncode == 0
    except ColabTimeout:
        return True  # no answer is not proof it is gone; the next check decides


ADOPT_CODE = """
import json, sys
from colab_cli.state import StateStore, SessionState
a = json.loads(sys.argv[1])
# No token and no expiry: the CLI fetches a fresh runtime token for this endpoint at its next call.
StateStore().add(SessionState(name=a["name"], token="", url="", endpoint=a["endpoint"],
                              accelerator=a.get("accelerator") or "NONE", variant="GPU"))
print("adopted")
"""


def colab_python():
    """The Python the Colab CLI runs on (from the `colab` script's first line)."""
    exe = shutil.which("colab")
    if not exe:
        raise RuntimeError("The `colab` command was not found.")
    with open(exe, "rb") as f:
        first = f.readline().decode(errors="ignore").strip()
    if not first.startswith("#!"):
        raise RuntimeError("Can't tell which Python the Colab CLI uses.")
    return first[2:].strip().split()[0]


def adopt_session(endpoint, name=None, accelerator=None):
    """Make a session started elsewhere (the Colab website, say) usable by name: the CLI only runs commands on
    sessions in its own list, so add one for this endpoint. The session itself is not touched."""
    import json
    payload = json.dumps({"name": name or SESSION, "endpoint": endpoint, "accelerator": accelerator})
    r = subprocess.run([colab_python(), "-c", ADOPT_CODE, payload], capture_output=True, text=True, timeout=60)
    if r.returncode != 0 or "adopted" not in r.stdout:
        raise RuntimeError("Could not add the session to the Colab CLI: " + (r.stderr or r.stdout).strip()[-300:])


def session_listed(tries=3):
    """For a new start: is the session really on the account? `colab sessions` lists it ("[imggen] gpu-..."). Unlike
    session_alive, a slow answer is not taken as yes: a session still being stopped must not be reused."""
    for _ in range(tries):
        try:
            r = colab("sessions", capture=True, timeout=QUICK_TIMEOUT)
        except ColabTimeout:
            continue
        if r.returncode == 0:
            return f"[{SESSION}]" in (r.stdout or "")
    return False


def start_session(gpu=None):
    if session_alive():
        print(f"Session '{SESSION}' is already running.")
        return True
    if not gpu:
        print("GPU: " + "  ".join(f"{i + 1}) {g}" for i, g in enumerate(GPUS)))
        c = input("Choose GPU [1 = L4]: ").strip() or "1"
        gpu = GPUS[int(c) - 1] if c.isdigit() and 0 < int(c) <= len(GPUS) else c
    print(f"Creating Colab session '{SESSION}' with a {gpu} GPU (a browser login may open on first use)...")
    r = colab("new", "-s", SESSION, "--gpu", gpu)
    if r.returncode != 0:
        print("Could not create the session. Your Colab plan may not offer this GPU right now; try T4.")
        return False
    return True


def server_status():
    return api("GET", "/status")


def launch_server():
    """Upload code and start bootstrap.sh in the background (no-op if already running)."""
    st = server_status()
    if not st.get("offline"):
        return st
    if st.get("phase") in ("installing", "running"):
        return st  # already on its way up
    print("Uploading server code...")
    write_remote_files()
    remote(launch_code(), timeout=120)
    return {"offline": True, "phase": "installing"}


def wait_ready(timeout=1800):
    """Poll until the model is loaded. First run: ~3-6 min install + model download."""
    t0, last = time.time(), None
    while time.time() - t0 < timeout:
        st = server_status()
        if st.get("offline"):
            msg = {"installing": "installing packages (first run takes a few minutes)",
                   "running": "starting server", "install_failed": "INSTALL FAILED"}.get(st.get("phase"),
                                                                                    st.get("phase") or "starting")
            if st.get("phase") in ("install_failed", "stopped"):
                print(f"\nServer is not running ({msg}). Last log lines:\n{st.get('log', '')}")
                return None
        else:
            msg = f"{st['status']}" + (f" ({st['model']})" if st.get("model") else "")
            if st["status"] == "ready":
                print(f"\r{'ready':<70}")
                return st
            if st["status"] == "error":
                print(f"\nError: {st.get('error')}")
                return st
        if msg != last:
            print(f"\r[{int(time.time() - t0):4d}s] {msg:<60}", end="", flush=True)
            last = msg
        time.sleep(5)
    print("\nTimed out waiting for the server.")
    return None


def show_ui(st=None, open_browser=False):
    st = st or server_status()
    if st.get("offline"):
        print("The server is not running. Use 'Set up / start server' first.")
        return
    print("\n  Web UI:   ", st.get("ui_url") or "(tunnel not up yet, ask again in a few seconds)")
    print("  User:     ", st["ui_user"])
    print("  Password: ", st["ui_password"])
    print("  GPU:      ", st["gpu"])
    print("  Model:    ", st.get("model"), f"[{st['status']}]")
    if open_browser and st.get("ui_url"):
        webbrowser.open(st["ui_url"])


def bring_up(gpu=None, open_browser=False):
    if not start_session(gpu):
        return None
    launch_server()
    st = wait_ready()
    if st:
        show_ui(st, open_browser)
    return st


def download(remote_path):
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    local = OUT_DIR / Path(remote_path).name
    try:
        r = colab("download", "-s", SESSION, remote_path, str(local), capture=True, timeout=180)
        ok = r.returncode == 0 and local.exists()
    except ColabTimeout:
        ok = False
    if not ok:
        # Fallback: move the bytes through exec as base64.
        res = remote(f"import base64, json\nprint({MARK!r} + json.dumps({{'b': base64.b64encode("
                     f"open({remote_path!r}, 'rb').read()).decode()}}))\n", timeout=240)
        local.write_bytes(base64.b64decode(res["b"]))
    return local


def open_image(path):
    opener = "open" if sys.platform == "darwin" else "xdg-open"
    if shutil.which(opener):
        subprocess.Popen([opener, str(path)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def generate(params, show=True):
    params = {k: v for k, v in params.items() if v not in (None, "", [])}
    job = api("POST", "/generate", params)
    if job.get("offline"):
        print("The server is not running. Use 'Set up / start server' first.")
        return []
    jid, t0, last = job["job"], time.time(), None
    while True:
        j = api("GET", f"/job/{jid}")
        if j["status"] in ("done", "error", "unknown"):
            break
        st = server_status().get("status", "")
        if st != last:
            print(f"\r[{int(time.time() - t0):3d}s] {st:<50}", end="", flush=True)
            last = st
        time.sleep(2)
    print()
    if j["status"] != "done":
        print("Generation failed:", j.get("error") or j["status"])
        return []
    print(f"Done in {int(time.time() - t0)}s · seed {j['seed']} · model {j['model']}")
    paths = []
    for f in j["files"]:
        p = download(f)
        print("  saved", p)
        paths.append(p)
        if show:
            open_image(p)
    return paths


# ------------------------------------------------------------------ interactive menu
def ask(prompt, default=None, cast=str):
    s = input(f"{prompt}" + (f" [{default}]" if default not in (None, "") else "") + ": ").strip()
    if not s:
        return default
    try:
        return cast(s)
    except ValueError:
        print("  (not understood, using default)")
        return default


def parse_loras(text):
    out = []
    for part in (text or "").split(","):
        part = part.strip()
        if not part:
            continue
        name, _, w = part.partition(":")
        out.append({"name": name.strip(), **({"weight": float(w)} if w else {})})
    return out


def menu_generate(last):
    st = server_status()
    if st.get("offline"):
        print("The server is not running. Use 'Set up / start server' first.")
        return last
    print("\nPrompt (finish with an empty line; empty prompt = repeat last with a new seed):")
    lines = []
    while True:
        line = input("> " if not lines else "  ")
        if not line:
            break
        lines.append(line)
    if not lines:
        if not last:
            print("Nothing to repeat yet.")
            return last
        p = dict(last, seed=-1)
        generate(p)
        return p
    p = {"prompt": " ".join(lines)}
    if (ask("Advanced options? (y/N)", "n") or "n").lower().startswith("y"):
        models = list(st["models"])
        print("Models: " + "  ".join(f"{i + 1}) {m}" for i, m in enumerate(models)))
        mi = ask("Model", str(models.index(st["model"]) + 1 if st.get("model") in models else 1))
        p["model"] = models[int(mi) - 1] if str(mi).isdigit() and 0 < int(mi) <= len(models) else mi
        print("LoRAs available: " + (", ".join(f"{k} ({v['arch']})" for k, v in st["loras"].items()) or "none"))
        p["loras"] = parse_loras(ask("LoRAs as name:weight, comma separated", ""))
        p["negative_prompt"] = ask("Negative prompt (empty = default)", "")
        print("Size: " + "  ".join(f"{k}) {v[0]} {v[1]}x{v[2]}" for k, v in SIZES.items()) + "  (or WxH)")
        sz = ask("Size", "")
        if sz in SIZES:
            p["width"], p["height"] = SIZES[sz][1:]
        elif sz and "x" in sz:
            p["width"], p["height"] = (int(x) for x in sz.lower().split("x"))
        p["steps"] = ask("Steps", st["defaults"]["steps"], int)
        p["cfg"] = ask("CFG", st["defaults"]["cfg"], float)
        print("Samplers: " + ", ".join(st["schedulers"]))
        p["scheduler"] = ask("Sampler", st["defaults"]["scheduler"])
        p["seed"] = ask("Seed (-1 random)", -1, int)
    p["count"] = ask("How many images", 1, int)
    generate(p)
    return p


def menu_models():
    st = server_status()
    if st.get("offline"):
        print("The server is not running.")
        return
    print("\nModels:")
    for m, arch in st["models"].items():
        print(f"  {'*' if m == st.get('model') else ' '} {m} ({arch})")
    print("LoRAs:")
    for n, v in st["loras"].items():
        print(f"    {n} ({v['arch']}, default weight {v['default_weight']})")
    print("\n 1) Switch model   2) Add model   3) Add LoRA from URL   4) Upload LoRA file from laptop   0) Back")
    c = input("> ").strip()
    if c == "1":
        name = ask("Model name")
        if name:
            api("POST", "/load", {"model": name})
            wait_ready()
    elif c == "2":
        name = ask("Name for it")
        src = ask("Hugging Face repo (owner/repo) or .safetensors URL")
        arch = ask("Type sdxl or sd15", "sdxl")
        if name and src:
            api("POST", "/add", {"kind": "models", "name": name, "source": src, "arch": arch})
            print("Added. Switch to it with option 1, or pick it when generating.")
    elif c in ("3", "4"):
        name = ask("Name for it")
        if not name:
            return
        arch = ask("Type sdxl or sd15", "sdxl")
        weight = ask("Default weight", 1.0, float)
        if c == "3":
            src = ask("URL (Civitai / Hugging Face .safetensors link)")
        else:
            local = Path(os.path.expanduser(ask("Path to the .safetensors file on this laptop") or ""))
            if not local.is_file():
                print("File not found.")
                return
            src = f"{REMOTE_HOME}/loras/{local.stem.replace(' ', '_')}.safetensors"
            print("Uploading...")
            if colab("upload", "-s", SESSION, str(local), src).returncode != 0:
                print("Upload failed.")
                return
        api("POST", "/add", {"kind": "loras", "name": name, "source": src, "arch": arch, "weight": weight})
        print("Added.")


def remote_logs():
    code = (f"import json, pathlib\nh = pathlib.Path({REMOTE_HOME!r})\n"
            "t = ''.join((h / n).read_text()[-3000:] for n in ('bootstrap.log', 'install.log', 'server.log')"
            " if (h / n).exists())\n"
            f"print({MARK!r} + json.dumps({{'log': t[-4000:]}}))\n")
    return remote(code, timeout=120)["log"]


def menu_log():
    print(remote_logs())


def menu_download_all():
    st = api("GET", "/outputs")
    if st.get("offline"):
        print("The server is not running.")
        return
    new = [f for f in st["files"] if not (OUT_DIR / Path(f).name).exists()]
    print(f"{len(st['files'])} images on the VM, {len(new)} new.")
    for f in new:
        print("  saved", download(f))


def stop():
    print(f"Stopping session '{SESSION}' and releasing the GPU...")
    colab("stop", "-s", SESSION)


def menu():
    last = None
    while True:
        print(f"""
=== Colab ImageGen  (session: {SESSION}, images go to {OUT_DIR}) ===
 1) Start GPU session + set up + load model   (does everything)
 2) Generate image from a prompt
 3) Show web UI link and login
 4) Models & LoRAs
 5) Download all images from the VM
 6) Status
 7) Server log
 8) Restart server (after editing config.json / server.py)
 9) STOP session and release the GPU
 0) Quit (session keeps running and keeps using compute units)""")
        c = input("> ").strip()
        try:
            if c == "1":
                bring_up(open_browser=(ask("Open the web UI in the browser when ready? (Y/n)", "y")
                                       .lower().startswith("y")))
            elif c == "2":
                last = menu_generate(last)
            elif c == "3":
                show_ui(open_browser=(ask("Open in browser? (y/N)", "n").lower().startswith("y")))
            elif c == "4":
                menu_models()
            elif c == "5":
                menu_download_all()
            elif c == "6":
                colab("status", "-s", SESSION)
                st = server_status()
                print(json.dumps({k: st.get(k) for k in ("status", "model", "gpu", "error", "phase", "reason")
                                  if st.get(k)}, indent=2))
            elif c == "7":
                menu_log()
            elif c == "8":
                remote(f"import os, signal, json, pathlib\np = pathlib.Path({REMOTE_HOME!r}) / 'server.pid'\n"
                       "try: os.kill(int(p.read_text()), signal.SIGTERM)\nexcept Exception: pass\n"
                       "os.system('pkill -f cloudflared')\n"
                       f"(pathlib.Path({REMOTE_HOME!r}) / 'phase').write_text('stopped')\n"
                       f"print({MARK!r} + '{{}}')\n")
                time.sleep(3)
                launch_server()
                st = wait_ready()
                if st:
                    show_ui(st)
            elif c == "9":
                if (ask("Really stop the session? Images not downloaded are lost. (y/N)", "n")
                        .lower().startswith("y")):
                    stop()
            elif c == "0":
                if session_alive():
                    print("The Colab session is still running. Run this script again and pick 9 to stop it.")
                return
        except KeyboardInterrupt:
            print("\n(interrupted)")
        except Exception as e:
            print("Error:", e)


# ------------------------------------------------------------------ CLI
def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd")
    up = sub.add_parser("up")
    up.add_argument("--gpu", default="L4")
    up.add_argument("--open", action="store_true", help="open the web UI in the browser")
    g = sub.add_parser("gen")
    g.add_argument("prompt")
    g.add_argument("-n", "--count", type=int, default=1)
    g.add_argument("--seed", type=int, default=-1)
    g.add_argument("--model")
    g.add_argument("--lora", action="append", default=[], help="name:weight, repeatable")
    g.add_argument("--neg", dest="negative_prompt")
    g.add_argument("--size", help="WxH, e.g. 832x1216")
    g.add_argument("--steps", type=int)
    g.add_argument("--cfg", type=float)
    g.add_argument("--sampler", dest="scheduler")
    g.add_argument("--no-open", action="store_true")
    sub.add_parser("ui")
    sub.add_parser("status")
    sub.add_parser("stop")
    a = ap.parse_args()

    if a.cmd == "up":
        bring_up(a.gpu, a.open)
    elif a.cmd == "gen":
        p = {k: getattr(a, k) for k in ("prompt", "count", "seed", "model", "negative_prompt", "steps", "cfg",
                                        "scheduler")}
        p["loras"] = parse_loras(",".join(a.lora))
        if a.size:
            p["width"], p["height"] = (int(x) for x in a.size.lower().split("x"))
        generate(p, show=not a.no_open)
    elif a.cmd == "ui":
        show_ui()
    elif a.cmd == "status":
        colab("status", "-s", SESSION)
        print(json.dumps(server_status(), indent=2))
    elif a.cmd == "stop":
        stop()
    else:
        menu()


if __name__ == "__main__":
    main()
