"""Colab ImageGen backend: runs on your Ubuntu server.

It drives the Colab CLI (start / stop a GPU session, generate images), keeps a copy of
every image, and serves a small JSON API for the Android app. Every /api call except
/api/health needs the header `Authorization: Bearer <IMGGEN_API_KEY>`.

    uvicorn app:app --host 127.0.0.1 --port 8090      (install.sh sets this up)
"""
import hmac
import io
import json
import os
import re
import sys
import threading
import time
import traceback
import uuid
from collections import deque
from pathlib import Path

from fastapi import Body, Depends, FastAPI, HTTPException, Request
from fastapi.responses import FileResponse, Response
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
DATA = Path(os.environ.get("IMGGEN_DATA", "~/.local/share/colabimggen")).expanduser()
IMAGES = DATA / "images"
THUMBS = DATA / "thumbs"
for d in (IMAGES, THUMBS):
    d.mkdir(parents=True, exist_ok=True)
os.environ["IMGGEN_OUT"] = str(IMAGES)
import imggen  # noqa: E402  (the laptop script doubles as the Colab driver library)
import civitai  # noqa: E402
from catalog import Catalog, Secrets  # noqa: E402
import promptai  # noqa: E402

API_KEY = os.environ.get("IMGGEN_API_KEY", "")
if len(API_KEY) < 16:
    raise SystemExit("Set IMGGEN_API_KEY (at least 16 characters) in /etc/colabimggen.env")
# The Colab VM types the app offers. cu_per_hour is Colab's published rate (compute units per hour).
GPU_OPTIONS = [
    {"id": "T4", "label": "T4", "vram_gb": 16, "cu_per_hour": "1.1–1.2", "args": ["--gpu", "T4"],
     "note": "Cheapest, about 2–3× slower than L4. Free tier too. Roleplay: Rocinante 12B only."},
    {"id": "L4", "label": "L4", "vram_gb": 24, "cu_per_hour": "1.5–1.7", "args": ["--gpu", "L4"],
     "note": "Good speed for images and video, low cost. Fits Cydonia 24B. Recommended."},
    {"id": "A100", "label": "A100", "vram_gb": 40, "cu_per_hour": "5.3–5.4", "args": ["--gpu", "A100"],
     "note": "Fast; 720p video and big chat models fit easily. About 3× the cost of L4."},
    {"id": "A100-80", "label": "A100 80GB", "vram_gb": 80, "cu_per_hour": "6.8–7.5",
     "args": ["--gpu", "A100", "--high-mem"],
     "note": "A100 with high RAM (80 GB). The most room, about 4–5× the cost of L4."},
]
GPUS = [g["id"] for g in GPU_OPTIONS]
GPU_ARGS = {g["id"]: g["args"] for g in GPU_OPTIONS}
SCHEDULERS = ["dpmpp_2m_karras", "dpmpp_2m_sde_karras", "euler_a", "euler", "unipc"]
NAME_RE = re.compile(r"^[A-Za-z0-9._-]{1,120}\.(png|mp4)$")  # images and videos in the gallery
SETTINGS_FILE = DATA / "settings.json"
MONITOR_EVERY = float(os.environ.get("IMGGEN_MONITOR_SECONDS", "15"))
SYNC_EVERY = 120
# A `colab exec` without an answer for this long is reported as stuck (it is stopped at QUICK_TIMEOUT).
STUCK_AFTER = float(os.environ.get("IMGGEN_STUCK_SECONDS", "30"))
# Status checks in a row without an answer before a start is given up.
MAX_MISSED = 5
os.environ.setdefault("COLUMNS", "250")  # one line per session in `colab sessions`

# ------------------------------------------------------------ events (what happened, for the app)
EVENTS = deque(maxlen=500)
_ev_lock = threading.Lock()
_ev_last = 0


def event(level, kind, text):
    """level: info | warn | error. kind: state | colab | job | session | catalog."""
    global _ev_last
    with _ev_lock:
        _ev_last += 1
        EVENTS.append({"id": _ev_last, "time": time.time(), "level": level, "kind": kind, "text": text})
    print(f"[event {level}] {kind}: {text}", flush=True)


# One `colab` call at a time: the CLI keeps its own state files. Listing and stopping sessions
# skip this queue on purpose, so they still work while a call is stuck.
_cli_lock = threading.RLock()
_orig_colab = imggen.colab


def _locked_colab(*a, **k):
    with _cli_lock:
        return _orig_colab(*a, **k)


imggen.colab = _locked_colab


def retry(fn, what, tries=4):
    """Run fn(); a hung `colab` call (ColabTimeout) is tried again, up to `tries` times."""
    for i in range(tries):
        try:
            return fn()
        except imggen.ColabTimeout as e:
            if i == tries - 1:
                event("error", "colab", f"{what}: {e}. Gave up after {tries} tries.")
                raise
            event("warn", "colab", f"{what}: {e}. Trying again ({i + 2} of {tries}).")


CATALOG = Catalog(DATA, Path(__file__).resolve().parent.parent / "config.json")
SECRETS = Secrets(DATA)
imggen.CONFIG_PROVIDER = CATALOG.vm_config


def load_settings():
    s = {"auto_stop_minutes": float(os.environ.get("IMGGEN_AUTO_STOP_MINUTES", "30"))}
    if SETTINGS_FILE.exists():
        s.update(json.loads(SETTINGS_FILE.read_text()))
    return s


class Backend:
    def __init__(self):
        self.lock = threading.RLock()
        self.state = "off"  # off | starting | ready | stopping | error
        self.message = "No GPU session."
        self.gpu = None
        self.started_at = None
        self.remote = {}
        self.jobs = {}
        self.settings = load_settings()
        self.stop_requested = False
        self.last_sync = 0.0
        self.last_activity = time.time()

    # ------------------------------------------------------------ session
    def set(self, state=None, message=None, level=None):
        with self.lock:
            before = (self.state, self.message)
            if state:
                self.state = state
            if message is not None:
                self.message = message
            changed = (self.state, self.message) != before
        print(f"[{self.state}] {self.message}", flush=True)
        if changed:
            event(level or ("error" if self.state == "error" else "info"), "state", f"{self.state}: {self.message}")

    def start(self, gpu, join=False):
        with self.lock:
            if self.state in ("starting", "ready", "stopping"):
                raise HTTPException(409, f"Session is already {self.state}.")
            self.state, self.gpu, self.stop_requested = "starting", gpu, False
            self.message = f"Starting a {gpu} session..."
            self.started_at, self.remote = time.time(), {}
        event("info", "session", f"Joining the running session {imggen.SESSION} ({gpu})" if join
              else f"Start requested: {gpu} GPU")
        threading.Thread(target=self._bring_up, args=(gpu, join), daemon=True).start()

    def _bring_up(self, gpu, join=False):
        try:
            if join and not imggen.session_alive():
                self.set("error", f"The session {imggen.SESSION} is not running any more.")
                return
            if not imggen.session_alive():
                self.set(message=f"Creating Colab session with a {gpu} GPU...")
                r = imggen.colab("new", "-s", imggen.SESSION, *GPU_ARGS.get(gpu, ["--gpu", gpu]), capture=True, timeout=900)
                if r.returncode != 0:
                    err = (r.stderr or r.stdout or "").strip()[-600:]
                    self.set("error", f"Colab refused the session ({gpu}). {err or ''}\n"
                                      "Your plan may not offer this GPU right now: try T4.")
                    return
            if self.stop_requested:
                return
            self.set(message="Uploading the image server...")
            retry(imggen.launch_server, "Uploading the image server", tries=3)
            t0, missed = time.time(), 0
            while time.time() - t0 < 1800 and not self.stop_requested:
                try:
                    st = imggen.server_status()
                    missed = 0
                except imggen.ColabTimeout as e:
                    missed += 1
                    if self.stop_requested:
                        return
                    if missed >= MAX_MISSED:
                        self.set("error", f"The GPU stopped answering ({missed} checks in a row). "
                                          "Stop the session and start again.")
                        return
                    event("warn", "colab", f"Status check: {e}. Trying again ({missed} of {MAX_MISSED}).")
                    continue
                if st.get("offline"):
                    phase = st.get("phase")
                    if phase in ("install_failed", "stopped"):
                        self.set("error", "The image server failed to start.\n" + st.get("log", "")[-800:])
                        return
                    self.set(message={"installing": "Installing packages (3-5 min the first time)...",
                                      "running": "Starting the image server..."}.get(phase, "Starting..."))
                elif st["status"] == "error":
                    self.remote = st
                    self.set("error", st.get("error") or "Model failed to load.")
                    return
                elif st["status"] == "ready":
                    self.remote = st
                    self.last_activity = time.time()
                    self.set("ready", f"Ready · {st.get('model')}")
                    return
                else:
                    self.remote = st
                    self.set(message=st["status"].capitalize() + "...")
                time.sleep(5)
            if not self.stop_requested:
                self.set("error", "Timed out waiting for the image server.")
        except Exception as e:
            traceback.print_exc()
            if not self.stop_requested:
                self.set("error", f"Start failed: {e}")

    def stop(self, reason="Stopped."):
        with self.lock:
            if self.state == "stopping":
                return
            self.stop_requested = True
            was_ready = self.state == "ready"
            self.state = "stopping"
        event("info", "session", f"Stop requested ({reason.rstrip('.')})")
        n = imggen.cancel_calls(older_than=STUCK_AFTER)
        if n:
            event("warn", "colab", f"Cancelled {n} stuck Colab call(s) so the stop can go ahead.")
        threading.Thread(target=self._stop, args=(was_ready, reason), daemon=True).start()

    def _stop(self, was_ready, reason):
        try:
            if was_ready:
                self.set(message="Copying images from the GPU...")
                try:
                    self.sync_images()
                except Exception as e:
                    print("sync before stop failed:", e, flush=True)
            self.set(message="Stopping the Colab session...")
            retry(lambda: imggen.colab("stop", "-s", imggen.SESSION, capture=True, timeout=120),
                  "Stopping the session", tries=3)
        except Exception as e:
            traceback.print_exc()
            reason += f" (stop reported: {e})"
        with self.lock:
            self.remote, self.gpu, self.started_at = {}, None, None
        if imggen.SESSION != DEFAULT_SESSION:
            use_session(DEFAULT_SESSION)
        self.set("off", reason)

    # ------------------------------------------------------------ images
    @staticmethod
    def fetch_output(remote):
        """Copy one output from the GPU. A video (.mp4) also brings its poster (.jpg) and details (.mp4.json)."""
        local = imggen.download(remote)
        if remote.endswith(".mp4"):
            for extra in (remote[:-4] + ".jpg", remote + ".json"):
                try:
                    imggen.download(extra)
                except Exception as e:
                    event("warn", "job", f"Could not copy {Path(extra).name}: {e}")
        return local

    def sync_images(self):
        res = imggen.api("GET", "/outputs")
        if res.get("offline"):
            return 0
        n = 0
        for f in res["files"]:
            if not (IMAGES / Path(f).name).exists():
                try:
                    self.fetch_output(f)
                    n += 1
                except Exception as e:
                    event("warn", "job", f"Could not copy {Path(f).name} from the GPU yet: {e}")
        self.last_sync = time.time()
        return n

    # ------------------------------------------------------------ generation
    def generate(self, params):
        if self.state != "ready":
            raise HTTPException(409, "The GPU session is not ready. Start it first.")
        jid = uuid.uuid4().hex[:10]
        self.jobs[jid] = {"status": "queued", "progress": "queued", "images": [], "error": None,
                          "created": time.time()}
        self.last_activity = time.time()
        threading.Thread(target=self._run_job, args=(jid, params), daemon=True).start()
        return jid

    def _run_job(self, jid, params):
        job = self.jobs[jid]
        t0 = time.time()
        try:
            params = {k: v for k, v in params.items() if v not in (None, "", [])}
            video = CATALOG.is_video_model(params.get("model"))
            if video:
                params["count"] = 1
                if params.get("image"):
                    job["progress"] = "sending the start image"
                    params["image"] = retry(lambda: upload_start_image(params["image"]), "Sending the start image",
                                            tries=3)
                event("info", "job", f"Making a video with {params['model']}"
                                     f"{' from ' + Path(params['image']).name if params.get('image') else ''}")
            else:
                params.pop("image", None)
            n = params.get("count", 1)
            if not video:
                event("info", "job", f"Generating {n} image{'s' if n != 1 else ''}"
                                     f"{' with ' + params['model'] if params.get('model') else ''}")
            # Retried too: at worst a hung first try did reach the GPU and the images are made twice.
            r = retry(lambda: imggen.api("POST", "/generate", params), "Sending the job", tries=3)
            if r.get("offline"):
                raise RuntimeError("The image server is not responding.")
            job["status"] = "running"
            failing = None  # Colab calls can hang for a minute while the GPU is busy: keep checking
            while True:
                try:
                    # Without the shared colab lock, and the VM holds the answer until the job ends (up to 15 s),
                    # so a queue of jobs does not flood the link with checks.
                    j = _vm_api("GET", f"/job/{r['job']}?wait=15", timeout=90)
                    if j.get("offline"):
                        raise RuntimeError(j.get("reason") or "The image server is not responding.")
                    failing = None
                except Exception as e:
                    failing = failing or time.time()
                    if time.time() - failing > 300:
                        raise RuntimeError(f"Lost contact with the GPU for 5 minutes: {e}")
                    time.sleep(3)
                    continue
                job["progress"] = j.get("progress", "")
                if j["status"] in ("done", "error", "unknown"):
                    break
                time.sleep(2)
            if j["status"] != "done":
                raise RuntimeError(j.get("error") or "The job was lost (did the GPU restart?).")
            job["progress"] = "downloading"
            job["images"] = [retry(lambda f=f: self.fetch_output(f), "Copying the file", tries=3).name
                             for f in j["files"]]
            job.update(status="done", seed=j.get("seed"), model=j.get("model"))
            what = "Video" if video else f"{len(job['images'])} image{'s' if len(job['images']) != 1 else ''}"
            event("info", "job", f"{what} ready in {time.time() - t0:.0f} s")
        except Exception as e:
            traceback.print_exc()
            job.update(status="error", error=str(e))
            event("error", "job", f"Generation failed after {time.time() - t0:.0f} s: {e}")
        finally:
            self.last_activity = time.time()
            for k in [k for k, v in self.jobs.items() if time.time() - v["created"] > 3600]:
                self.jobs.pop(k, None)

    # ------------------------------------------------------------ monitor (auto-stop, health, sync)
    def resume_if_running(self):
        try:
            if imggen.session_alive():
                st = imggen.server_status()
                # Any answer counts (also "generating" or "loading"): the VM is up and ours.
                if not st.get("offline") and st.get("status") not in (None, "error"):
                    self.remote, self.started_at = st, time.time()
                    self.last_activity = time.time()
                    self.set("ready", f"Ready · {st.get('model')} (resumed)")
        except Exception as e:
            print("resume check failed:", e, flush=True)

    def monitor(self):
        self.resume_if_running()
        while True:
            time.sleep(MONITOR_EVERY)
            try:
                if self.state != "ready":
                    continue
                st = imggen.server_status()
                if st.get("offline"):
                    if not imggen.session_alive():
                        with self.lock:
                            self.remote, self.gpu, self.started_at = {}, None, None
                        self.set("off", "The Colab session ended (Colab reclaimed it or it was stopped elsewhere).")
                    else:
                        self.set(message="The image server is not responding.")
                    continue
                self.remote = st
                self.set(message=f"Ready · {st.get('model')}" if st["status"] == "ready" else
                         st["status"].capitalize() + "...")
                if time.time() - self.last_sync > SYNC_EVERY:
                    self.sync_images()
                minutes = self.settings["auto_stop_minutes"]
                if minutes > 0 and self.idle_seconds() > minutes * 60:
                    event("info", "session", f"No images for {minutes:g} min: stopping the GPU by itself.")
                    self.stop(f"Stopped automatically after {minutes:g} minutes without use.")
            except imggen.ColabTimeout as e:
                event("warn", "colab", f"Background check: {e}. Will check again.")
            except Exception as e:
                traceback.print_exc()
                self.set(message=f"Monitor: {e}", level="warn")

    def idle_seconds(self):
        if any(j["status"] in ("queued", "running") for j in self.jobs.values()) or \
                any(j["status"] not in ("done", "error") for j in CHAT_JOBS.values()):
            return 0
        local = time.time() - self.last_activity
        return min(local, self.remote.get("idle_seconds", local))

    def snapshot(self):
        r = self.remote
        minutes = self.settings["auto_stop_minutes"]
        idle = self.idle_seconds() if self.state == "ready" else 0
        return {
            "state": self.state, "message": self.message, "gpu": self.gpu, "gpus": GPUS,
            "gpu_options": [{k: v for k, v in g.items() if k != "args"} for g in GPU_OPTIONS],
            "started_at": self.started_at, "auto_stop_minutes": minutes,
            "idle_minutes": round(idle / 60, 1),
            "stops_in_minutes": round(max(0, minutes * 60 - idle) / 60, 1) if minutes > 0 and self.state == "ready"
            else None,
            "model": r.get("model"), "status": r.get("status"), "gpu_info": r.get("gpu"),
            **CATALOG.state_view(), "defaults": r.get("defaults") or CATALOG.vm_config()["defaults"],
            "schedulers": r.get("schedulers") or SCHEDULERS, "ui_url": r.get("ui_url"), "ui_user": r.get("ui_user"),
            "ui_password": r.get("ui_password"),
            "jobs_running": sum(j["status"] in ("queued", "running") for j in self.jobs.values()),
            "colab_calls": (calls := imggen.running_calls()),
            "stuck": any(c["cmd"] == "exec" and c["seconds"] >= STUCK_AFTER for c in calls),
            "last_event_id": _ev_last,
            "llms": llm_view(r.get("llm") or {}),
        }


def upload_start_image(name):
    """Put a gallery image on the GPU VM for image-to-video; returns its path there."""
    src = image_path(name)
    if src.suffix != ".png":
        raise HTTPException(400, "The start image must be an image, not a video.")
    remote = f"{imggen.REMOTE_HOME}/input_{src.name}"
    r = imggen.colab("upload", "-s", imggen.SESSION, str(src), remote, capture=True, timeout=180)
    if r.returncode != 0:
        raise RuntimeError(f"Upload failed: {(r.stderr or r.stdout or '').strip()[-200:]}")
    return remote


DEFAULT_SESSION = imggen.SESSION


def use_session(name):
    """Point every colab call at session `name`; remembered across restarts in settings.json."""
    imggen.SESSION = name
    B.settings["session"] = name
    SETTINGS_FILE.write_text(json.dumps(B.settings))


B = Backend()
imggen.SESSION = B.settings.get("session") or DEFAULT_SESSION
app = FastAPI(title="Colab ImageGen backend")


def auth(request: Request):
    h = request.headers.get("authorization", "")
    token = h[7:] if h.lower().startswith("bearer ") else ""
    if not hmac.compare_digest(token.encode(), API_KEY.encode()):
        time.sleep(1)  # slows down guessing
        raise HTTPException(401, "Wrong API key.")


def watchdog():
    """Reports `colab exec` calls that get no answer (they are stopped at imggen.QUICK_TIMEOUT)."""
    warned = set()
    while True:
        time.sleep(5)
        now, live = time.time(), set()
        for key, c in list(imggen.RUNNING.items()):
            live.add(key)
            if c["cmd"] == "exec" and now - c["started"] >= STUCK_AFTER and key not in warned:
                warned.add(key)
                event("warn", "colab", f"A Colab call has had no answer for {STUCK_AFTER:g} s (the GPU is not "
                                       f"responding). It is stopped and retried at {imggen.QUICK_TIMEOUT:g} s.")
        warned &= live


@app.on_event("startup")
def _startup():
    event("info", "state", "Backend started")
    threading.Thread(target=B.monitor, daemon=True).start()
    threading.Thread(target=watchdog, daemon=True).start()


@app.get("/api/health")
def health():
    return {"ok": True}


@app.get("/api/state", dependencies=[Depends(auth)])
def state():
    return B.snapshot()


@app.post("/api/session", dependencies=[Depends(auth)])
def start_session(body: dict = Body(default={})):
    gpu = (body.get("gpu") or "L4").upper()
    if gpu not in GPUS:
        raise HTTPException(400, f"GPU must be one of {', '.join(GPUS)}")
    B.start(gpu)
    return B.snapshot()


@app.delete("/api/session", dependencies=[Depends(auth)])
def stop_session():
    if B.state == "off":
        # Still ask Colab, in case a session was left over.
        threading.Thread(target=lambda: imggen.colab("stop", "-s", imggen.SESSION, capture=True, timeout=300),
                         daemon=True).start()
        return B.snapshot()
    B.stop("Stopped and deleted.")
    return B.snapshot()


@app.post("/api/generate", dependencies=[Depends(auth)])
def generate(params: dict = Body(...)):
    if not str(params.get("prompt", "")).strip():
        raise HTTPException(400, "Prompt is empty.")
    return {"job": B.generate(params)}


@app.get("/api/jobs/{jid}", dependencies=[Depends(auth)])
def job(jid: str):
    j = B.jobs.get(jid)
    if not j:
        raise HTTPException(404, "Unknown job.")
    return {k: v for k, v in j.items() if k != "created"}


@app.post("/api/load", dependencies=[Depends(auth)])
def load_model(body: dict = Body(...)):
    if B.state != "ready":
        raise HTTPException(409, "The GPU session is not ready.")
    imggen.api("POST", "/load", {"model": body["model"]})
    B.last_activity = time.time()
    B.remote["status"] = f"loading model {body['model']}"
    return {"ok": True}


# ------------------------------------------------------------ events + Colab sessions + stuck calls
@app.get("/api/events", dependencies=[Depends(auth)])
def events(since: int = 0, limit: int = 200):
    """Events newer than id `since`, oldest first (at most `limit`, the newest ones)."""
    with _ev_lock:
        new = [e for e in EVENTS if e["id"] > since]
    return {"events": new[-max(1, min(limit, 500)):], "last_id": _ev_last,
            "colab_calls": imggen.running_calls()}


SESSION_RE = re.compile(r"^\[(?P<name>[^\]]*)\]\s+(?P<endpoint>\S+)\s*(?:\|(?P<rest>.*))?$")


def parse_sessions(text):
    """Parses `colab sessions`: "[imggen] gpu-l4-s-... | Hardware: L4 | Shape: Standard | Variant: GPU"."""
    out = []
    for line in text.splitlines():
        m = SESSION_RE.match(line.strip())
        if not m or m["name"] == "colab":  # "[colab] No active sessions found on server."
            continue
        info = {}
        for part in (m["rest"] or "").split("|"):
            if ":" in part:
                k, v = part.split(":", 1)
                info[k.strip().lower()] = v.strip()
        name = None if m["name"] in ("?", "") else m["name"]
        out.append({"name": name, "endpoint": m["endpoint"], "hardware": info.get("hardware"),
                    "shape": info.get("shape"), "variant": info.get("variant"), "ours": name == imggen.SESSION,
                    # exec/status/download only work by name, so only sessions this server created can be joined
                    "joinable": name is not None and (info.get("hardware") or "CPU").upper() != "CPU"})
    return out


def parse_usage(text):
    bal = re.search(r"balance:\s*([\d.]+)", text)
    rate = re.search(r"rate:\s*([\d.]+)", text)
    return {"balance": float(bal[1]) if bal else None, "rate_per_hour": float(rate[1]) if rate else None}


def list_sessions():
    # Not queued behind the lock: this must work while another call is stuck.
    r = _orig_colab("sessions", capture=True, timeout=45)
    if r.returncode != 0 and "No active sessions" not in (r.stdout + r.stderr):
        raise HTTPException(502, "colab sessions failed: " + (r.stderr or r.stdout).strip()[-300:])
    return parse_sessions(r.stdout + "\n" + r.stderr)


@app.get("/api/colab/sessions", dependencies=[Depends(auth)])
def colab_sessions():
    """Every Colab session on the account (also ones this server did not start), plus compute units."""
    try:
        sessions = list_sessions()
        u = _orig_colab("usage", capture=True, timeout=45)
    except imggen.ColabTimeout as e:
        raise HTTPException(504, f"Colab did not answer: {e}")
    return {"sessions": sessions, "usage": parse_usage(u.stdout + u.stderr)}


@app.delete("/api/colab/sessions/{key}", dependencies=[Depends(auth)])
def colab_session_delete(key: str):
    """Stops and deletes a Colab session by endpoint or name, even while a call is stuck."""
    try:
        match = next((s for s in list_sessions() if key in (s["endpoint"], s["name"])), None)
    except imggen.ColabTimeout as e:
        raise HTTPException(504, f"Colab did not answer: {e}")
    if match is None:
        raise HTTPException(404, "No such Colab session (it may already be gone).")
    ours = match["ours"]
    label = match["name"] or match["endpoint"]
    event("info", "session", f"Deleting Colab session {label} ({match['hardware'] or '?'}) from the app")
    if ours:
        with B.lock:
            B.stop_requested = True
            B.state, B.message = "stopping", "Deleting the session..."
        n = imggen.cancel_calls()
        if n:
            event("warn", "colab", f"Cancelled {n} Colab call(s) for the delete.")
    try:
        r = _orig_colab("stop", "-s", match["name"] or match["endpoint"], capture=True, timeout=120)
    except imggen.ColabTimeout as e:
        event("error", "session", f"Deleting {label}: {e}")
        raise HTTPException(504, f"Colab did not answer: {e}")
    if r.returncode != 0:
        msg = (r.stderr or r.stdout).strip()[-300:]
        event("error", "session", f"Deleting {label} failed: {msg}")
        raise HTTPException(502, f"colab stop failed: {msg}")
    if ours:
        with B.lock:
            B.remote, B.gpu, B.started_at = {}, None, None
        use_session(DEFAULT_SESSION)
        B.set("off", "Session deleted from the app.")
    event("info", "session", f"Deleted Colab session {label}")
    return colab_sessions()


@app.post("/api/colab/sessions/{key}/join", dependencies=[Depends(auth)])
def colab_session_join(key: str):
    """Use a running GPU session (one this server started, by name) instead of starting a new one:
    for example after the backend lost track of it. Loads the image server if it is not up."""
    if B.state in ("starting", "ready", "stopping"):
        raise HTTPException(409, f"ImageGen is {B.state}: stop it first, or delete the other session.")
    try:
        match = next((s for s in list_sessions() if key in (s["endpoint"], s["name"])), None)
    except imggen.ColabTimeout as e:
        raise HTTPException(504, f"Colab did not answer: {e}")
    if match is None:
        raise HTTPException(404, "No such Colab session (it may already be gone).")
    if not match["joinable"]:
        raise HTTPException(400, "This session can't be joined: it was started outside this server "
                                 "(only listing and deleting work for it), or it has no GPU.")
    use_session(match["name"])
    hw = (match["hardware"] or "GPU").upper()
    if hw == "A100" and "high" in (match.get("shape") or "").lower():
        hw = "A100-80"
    B.start(hw, join=True)
    return B.snapshot()


@app.post("/api/colab/cancel", dependencies=[Depends(auth)])
def colab_cancel(body: dict = Body(default={})):
    """Stops `colab` calls that have run longer than `older_than` seconds (default STUCK_AFTER)."""
    n = imggen.cancel_calls(older_than=float(body.get("older_than", STUCK_AFTER)))
    event("warn" if n else "info", "colab", f"Cancelled {n} stuck Colab call(s) from the app." if n
          else "No stuck Colab call to cancel.")
    return {"cancelled": n, **B.snapshot()}


# ------------------------------------------------------------ chat models (roleplay chat + Prompt AI)
CHAT_JOBS = {}


def llm_view(vm=None):
    """The chat models from the config with their state on the GPU (off when no session runs)."""
    vm = vm if vm is not None else (B.remote.get("llm") or {})
    states = vm.get("models") or {}
    llms = json.loads((Path(__file__).resolve().parent.parent / "config.json").read_text()).get("llms", {})
    out = []
    for name, m in llms.items():
        st = (states.get(name) or {}) if B.state == "ready" else {}
        out.append({"name": name, "role": m.get("role", "chat"), "title": m.get("title", ""),
                    "exclusive": bool(m.get("exclusive")), "size_gb": m.get("size_gb"),
                    "state": st.get("state", "off"), "progress": st.get("progress") or "",
                    "error": st.get("error")})
    return out


def _need_gpu():
    if B.state != "ready":
        raise HTTPException(409, "Start the GPU session first (GPU tab).")


def _llm_refresh():
    """Fresh chat-model states from the GPU (download progress moves faster than the background check)."""
    try:
        v = imggen.api("GET", "/llm/status")
        if not v.get("offline"):
            B.remote["llm"] = v
    except Exception as e:
        print("llm status:", e, flush=True)
    return llm_view()


@app.get("/api/llm", dependencies=[Depends(auth)])
def llm_list():
    """Chat models: name, role (chat | prompt), title, exclusive (needs the whole GPU), size_gb, state
    (off | starting | downloading | loading | ready | error), progress, error."""
    return {"models": _llm_refresh() if B.state == "ready" else llm_view({})}


@app.post("/api/llm/start", dependencies=[Depends(auth)])
def llm_start(body: dict = Body(...)):
    """{model} Download (first time in a session) and load a chat model. An exclusive one frees the GPU first."""
    _need_gpu()
    r = retry(lambda: imggen.api("POST", "/llm/start", {"name": body["model"]}), "Starting the chat model", tries=2)
    if r.get("state") == "error":
        raise HTTPException(409, r.get("error") or "Could not start it.")
    event("info", "chat", f"Starting chat model {body['model']}")
    B.last_activity = time.time()
    return {"models": _llm_refresh()}


@app.post("/api/llm/stop", dependencies=[Depends(auth)])
def llm_stop(body: dict = Body(...)):
    """{model} Unload a chat model from the GPU."""
    _need_gpu()
    retry(lambda: imggen.api("POST", "/llm/stop", {"name": body["model"]}), "Stopping the chat model", tries=2)
    event("info", "chat", f"Stopped chat model {body['model']}")
    return {"models": _llm_refresh()}


def _vm_api(method, path, body=None, timeout=60):
    """imggen.api without the shared `colab` lock: chat calls are many and must not queue behind (or hold up)
    the status checks and image jobs."""
    code = imggen.API_SNIPPET % {"home": imggen.REMOTE_HOME, "mark": imggen.MARK}
    code += f"\n_ig({method!r}, {path!r}, json.loads({json.dumps(json.dumps(body))}))\n"
    r = _orig_colab("exec", "-s", imggen.SESSION, *imggen.exec_extra(), capture=True, stdin=code, timeout=timeout)
    for line in (r.stdout or "").splitlines():
        if imggen.MARK in line:
            return json.loads(line.split(imggen.MARK, 1)[1])
    raise RuntimeError("No answer from the VM.")


def _run_chat(jid, name, messages, options, fmt, after=None):
    job = CHAT_JOBS[jid]
    try:
        body = {"name": name, "messages": messages, "options": options, "format": fmt}
        r = None
        for i in range(3):
            try:
                r = _vm_api("POST", "/llm/chat", body)
                break
            except Exception as e:
                if i == 2:
                    raise RuntimeError(f"Could not send the message: {e}")
                time.sleep(3)
        if r.get("offline") or not r.get("job"):
            raise RuntimeError("The GPU server is not responding.")
        job["status"] = "running"
        failing = None  # when the VM stopped answering (it can stall for a minute installing Ollama)
        while True:
            time.sleep(0.3)
            try:
                # The VM holds the call until there is new text (up to 6 s): fewer, fuller calls.
                j = _vm_api("GET", f"/llm/job/{r['job']}?since={len(job['text'])}&wait=6")
                if j.get("offline"):
                    raise RuntimeError(j.get("reason") or "The GPU server is not responding.")
                failing = None
            except Exception as e:
                failing = failing or time.time()
                if time.time() - failing > 180:
                    raise RuntimeError(f"The GPU stopped answering for 3 minutes: {e}")
                job["progress"] = "waiting for the GPU (busy)"
                time.sleep(3)
                continue
            job["text"] = j.get("text") or ""
            job["progress"] = j.get("status", "")
            B.last_activity = time.time()
            if j.get("status") in ("done", "error", "unknown"):
                break
        if j["status"] != "done":
            raise RuntimeError(j.get("error") or "The reply was lost (did the GPU restart?).")
        if after:
            job["result"] = after(job["text"])
        job["status"] = "done"
    except Exception as e:
        traceback.print_exc()
        job.update(status="error", error=str(e))


def _start_chat(name, messages, options=None, fmt=None, after=None):
    jid = uuid.uuid4().hex[:10]
    CHAT_JOBS[jid] = {"status": "queued", "text": "", "progress": "", "error": None, "created": time.time()}
    for old in sorted(CHAT_JOBS, key=lambda k: CHAT_JOBS[k]["created"])[:-50]:
        CHAT_JOBS.pop(old, None)
    B.last_activity = time.time()
    threading.Thread(target=_run_chat, args=(jid, name, messages, options, fmt, after), daemon=True).start()
    return {"job": jid}


@app.post("/api/chat", dependencies=[Depends(auth)])
def chat(body: dict = Body(...)):
    """{model, messages: [{role: system|user|assistant, content}], temperature?, max_tokens?} -> {job}.
    Poll GET /api/chat/{job} for the reply as it grows."""
    _need_gpu()
    msgs = [{"role": m.get("role"), "content": str(m.get("content", ""))} for m in body.get("messages") or []
            if m.get("role") in ("system", "user", "assistant")]
    if not msgs:
        raise HTTPException(400, "No messages.")
    opts = {"temperature": float(body.get("temperature", 0.9)), "num_predict": int(body.get("max_tokens", 400))}
    return _start_chat(body["model"], msgs, opts)


@app.get("/api/chat/{jid}", dependencies=[Depends(auth)])
def chat_job(jid: str):
    """{status: queued|running|done|error, text, progress, error, result?} (result: Prompt AI's job)."""
    j = CHAT_JOBS.get(jid)
    if not j:
        raise HTTPException(404, "Unknown chat job.")
    return {k: v for k, v in j.items() if k != "created"}


@app.post("/api/promptai", dependencies=[Depends(auth)])
def prompt_ai(body: dict = Body(...)):
    """{idea, target: image|video, model?} -> {job}. The finished job's result: {target, model, loras:
    [{name, weight}], prompt, negative_prompt, shape: portrait|landscape|square, seconds (video), notes}."""
    _need_gpu()
    target = "video" if body.get("target") == "video" else "image"
    llms = {m["name"]: m for m in llm_view()}
    name = body.get("model") or next((n for n, m in llms.items() if m["role"] == "prompt"), None)
    if name not in llms:
        raise HTTPException(400, "Unknown prompt model.")
    try:
        messages, schema, cands = promptai.build(str(body.get("idea") or ""), target, CATALOG.listing(),
                                                 CATALOG.listing().get("default_model"))
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    if not str(body.get("idea") or "").strip():
        raise HTTPException(400, "Describe your idea first.")
    return _start_chat(name, messages, {"temperature": 0.7, "num_predict": 700}, schema,
                       after=lambda text: promptai.check(text, target, cands))


# ------------------------------------------------------------ catalog (models + LoRAs)
def push_to_vm(path, body):
    """Apply a catalog change to the running GPU too (best effort)."""
    if B.state == "ready":
        try:
            imggen.api("POST", path, body)
        except Exception as e:
            print("push to VM failed:", e, flush=True)


def _catalog_add(kind, body, replace=False):
    try:
        entry = CATALOG.add(kind, body.get("name"), body.get("source", ""), body.get("arch", "sdxl"),
                            body.get("weight", body.get("default_weight", 1.0)), replace=replace,
                            **{k: body.get(k) for k in ("trigger_words", "base_model", "title", "civitai_url",
                                                        "size_mb", "vae")})
    except KeyError as e:
        raise HTTPException(409, e.args[0])
    except ValueError as e:
        raise HTTPException(400, str(e))
    push_to_vm("/add", {"kind": kind, "name": entry["name"], "source": entry["source"], "arch": entry["arch"],
                        "weight": entry.get("default_weight", 1.0)})
    return entry


@app.get("/api/catalog", dependencies=[Depends(auth)])
def catalog():
    """Every model and LoRA, with source, type, trigger words and Civitai link."""
    return CATALOG.listing()


@app.post("/api/catalog/models", dependencies=[Depends(auth)])
def catalog_add_model(body: dict = Body(...)):
    """{name, source, arch: sdxl|sd15, vae?} source: HF repo owner/name, or a .safetensors link."""
    return _catalog_add("models", body, bool(body.get("replace")))


@app.post("/api/catalog/loras", dependencies=[Depends(auth)])
def catalog_add_lora(body: dict = Body(...)):
    """{name, source, arch, weight, trigger_words?: [..]}"""
    return _catalog_add("loras", body, bool(body.get("replace")))


@app.post("/api/catalog/civitai", dependencies=[Depends(auth)])
def catalog_add_civitai(body: dict = Body(...)):
    """{url, name?, weight?, dry_run?} Looks the link up on Civitai, civitai.com or civitai.red (checkpoint or LoRA, SDXL or SD 1.5)
    and adds it. With dry_run it only returns what it would add."""
    try:
        kind, suggested, entry = civitai.resolve(body.get("url", ""), {k: SECRETS.get(k) for k in ("civitai_token", "civitai_red_token")})
    except civitai.CivitaiError as e:
        raise HTTPException(400, str(e))
    name = (body.get("name") or suggested).strip()
    result = {"kind": kind, "name": name, **entry, "token_set": SECRETS.status()["civitai_token"] or SECRETS.status()["civitai_red_token"]}
    if kind == "loras":
        result["default_weight"] = float(body.get("weight", 1.0))
    if body.get("dry_run"):
        return result
    added = _catalog_add(kind, {**entry, "name": name, "weight": body.get("weight", 1.0)},
                         bool(body.get("replace")))
    return {"kind": kind, **added, "token_set": result["token_set"]}


@app.patch("/api/catalog/{kind}/{name}", dependencies=[Depends(auth)])
@app.post("/api/catalog/{kind}/{name}", dependencies=[Depends(auth)])  # for clients without PATCH
def catalog_update(kind: str, name: str, body: dict = Body(...)):
    """{default_weight?, trigger_words?, arch?, family?} family: sdxl, pony, illustrious, sd15, wan5b, any or auto."""
    try:
        e = CATALOG.update(kind, name, **body)
    except LookupError as e:
        raise HTTPException(404, e.args[0])
    except ValueError as e:
        raise HTTPException(400, str(e))
    push_to_vm("/add", {"kind": kind, "name": name, "source": e["source"], "arch": e["arch"],
                        "weight": e.get("default_weight", 1.0)})
    return e


@app.delete("/api/catalog/{kind}/{name}", dependencies=[Depends(auth)])
def catalog_remove(kind: str, name: str):
    try:
        CATALOG.remove(kind, name)
    except LookupError as e:
        raise HTTPException(404, e.args[0])
    except ValueError as e:
        raise HTTPException(400, str(e))
    push_to_vm("/remove", {"kind": kind, "name": name})
    return Response(status_code=204)


@app.put("/api/catalog/default", dependencies=[Depends(auth)])
def catalog_default(body: dict = Body(...)):
    """{model} The model loaded when a GPU session starts."""
    try:
        CATALOG.set_default(body.get("model", ""))
    except LookupError as e:
        raise HTTPException(404, e.args[0])
    except ValueError as e:
        raise HTTPException(400, str(e))
    return CATALOG.listing()


@app.post("/api/models", dependencies=[Depends(auth)])
def add_model_compat(body: dict = Body(...)):
    """Older app versions: {kind, name, source, arch, weight}."""
    if body.get("kind") not in ("models", "loras"):
        raise HTTPException(400, "kind must be 'models' or 'loras'.")
    _catalog_add(body["kind"], body)
    return B.snapshot()


# ------------------------------------------------------------ tokens
@app.get("/api/secrets", dependencies=[Depends(auth)])
def secrets_status():
    """Only says which tokens are set; never returns them."""
    return SECRETS.status()


@app.put("/api/secrets", dependencies=[Depends(auth)])
def secrets_set(body: dict = Body(...)):
    """{civitai_token?, civitai_red_token?, hf_token?} An empty string removes a token."""
    changed = {}
    for k in SECRETS.KEYS:
        if k in body:
            try:
                SECRETS.set(k, body[k])
            except ValueError as e:
                raise HTTPException(400, str(e))
            changed[k] = SECRETS.get(k) or ""
    if changed:
        push_to_vm("/secrets", changed)
    return SECRETS.status()


@app.put("/api/settings", dependencies=[Depends(auth)])
def put_settings(body: dict = Body(...)):
    if "auto_stop_minutes" in body:
        B.settings["auto_stop_minutes"] = max(0.0, float(body["auto_stop_minutes"]))
    SETTINGS_FILE.write_text(json.dumps(B.settings))
    return B.snapshot()


@app.get("/api/log", dependencies=[Depends(auth)])
def log():
    if B.state not in ("ready", "starting", "error"):
        return {"log": "No GPU session."}
    try:
        return {"log": imggen.remote_logs()}
    except Exception as e:
        return {"log": f"Could not read the log: {e}"}


# ------------------------------------------------------------ images
_meta_cache = {}


def image_meta(p: Path):
    key = (p.name, p.stat().st_mtime)
    if key not in _meta_cache and p.suffix == ".mp4":
        side = p.with_name(p.name + ".json")
        try:
            _meta_cache[key] = json.loads(side.read_text()) if side.exists() else {"type": "video"}
        except Exception:
            _meta_cache[key] = {"type": "video"}
    if key not in _meta_cache:
        try:
            with Image.open(p) as im:
                meta = json.loads(im.info.get("parameters", "{}"))
                meta.setdefault("width", im.width)
                meta.setdefault("height", im.height)
        except Exception:
            meta = {}
        _meta_cache[key] = meta
    return _meta_cache[key]


def image_path(name):
    if not NAME_RE.match(name) or not (IMAGES / name).is_file():
        raise HTTPException(404, "No such image.")
    return IMAGES / name


@app.get("/api/images", dependencies=[Depends(auth)])
def images(offset: int = 0, limit: int = 100):
    files = sorted([*IMAGES.glob("*.png"), *IMAGES.glob("*.mp4")], key=lambda p: p.stat().st_mtime, reverse=True)
    page = files[offset:offset + limit]
    return {"total": len(files),
            "images": [{"name": p.name, "time": int(p.stat().st_mtime), "meta": image_meta(p)} for p in page]}


@app.get("/api/images/{name}", dependencies=[Depends(auth)])
def image_file(name: str):
    p = image_path(name)
    return FileResponse(p, media_type="video/mp4" if p.suffix == ".mp4" else "image/png")


@app.get("/api/images/{name}/thumb", dependencies=[Depends(auth)])
def image_thumb(name: str):
    src = image_path(name)
    t = THUMBS / (name[:-4] + ".jpg")
    if src.suffix == ".mp4":  # a video's thumbnail is its first frame
        src = src.with_suffix(".jpg")
        if not src.exists():
            raise HTTPException(404, "This video has no poster.")
    if not t.exists() or t.stat().st_mtime < src.stat().st_mtime:
        with Image.open(src) as im:
            im = im.convert("RGB")
            im.thumbnail((512, 512))
            buf = io.BytesIO()
            im.save(buf, "JPEG", quality=85)
        t.write_bytes(buf.getvalue())
    return FileResponse(t, media_type="image/jpeg")


@app.delete("/api/images/{name}", dependencies=[Depends(auth)])
def delete_image(name: str):
    p = image_path(name)
    p.unlink()
    (THUMBS / (name[:-4] + ".jpg")).unlink(missing_ok=True)
    if p.suffix == ".mp4":
        p.with_suffix(".jpg").unlink(missing_ok=True)
        p.with_name(p.name + ".json").unlink(missing_ok=True)
    return Response(status_code=204)
