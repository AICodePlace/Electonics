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
import tempfile
import threading
import time
import traceback
import uuid
import zipfile
from collections import deque
from pathlib import Path

from fastapi import Body, Depends, FastAPI, HTTPException, Request
from fastapi.responses import FileResponse, Response
from starlette.background import BackgroundTask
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
import search  # noqa: E402
import chats  # noqa: E402
import story  # noqa: E402
import albums  # noqa: E402
import autoalbums  # noqa: E402
import favs  # noqa: E402
import jsonstore  # noqa: E402
import rules  # noqa: E402
import train  # noqa: E402
import gpu_turns  # noqa: E402
import agent  # noqa: E402
import contextlib  # noqa: E402
from catalog import VIDEO_ARCHS, WAN14_FIELDS, categories, family_of, lora_fits  # noqa: E402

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
     "note": "A100 with high RAM (80 GB). Lots of room, about 4–5× the cost of L4."},
    {"id": "G4", "label": "G4", "vram_gb": 96, "cu_per_hour": "about 10", "args": ["--gpu", "G4"],
     "note": "NVIDIA RTX PRO 6000 (96 GB): the most room and very fast, about 6× the cost of L4. "
             "Colab doesn't publish its rate; about 10 units an hour has been measured."},
]
# When Colab has no free GPU of the kind asked for, the next ones are tried in this order (biggest first).
FALLBACK_ORDER = ["G4", "A100-80", "A100", "L4", "T4"]
# Errors that another GPU type would not fix: no fallback for these.
NO_FALLBACK = re.compile(r"auth|login|credential|token|compute unit|balance|quota exceeded|payment|subscription", re.I)
GPUS = [g["id"] for g in GPU_OPTIONS]


def gpu_from_name(name):
    """The GPU id from the VM's own report ("Tesla T4, 1.2/15.0 GB used"), for a VM this backend did not start."""
    card = str(name or "").split(",")[0].upper()
    total = re.search(r"/\s*([\d.]+)\s*GB", str(name or ""))
    if "A100" in card:
        return "A100-80" if total and float(total.group(1)) > 50 else "A100"
    if "RTX PRO 6000" in card or "RTX 6000" in card or card.strip() == "G4":
        return "G4"
    return next((g for g in ("T4", "L4") if g in card), None)
GPU_ARGS = {g["id"]: g["args"] for g in GPU_OPTIONS}
SINGLE_SHAPE = ("L4",)  # the CLI ignores --high-mem for these


def gpu_args(gpu, high_mem=False):
    """The `colab new` options for a GPU id; high_mem adds --high-mem (high-RAM machine, Colab Pro or Pro+)."""
    args = list(GPU_ARGS.get(gpu, ["--gpu", gpu]))
    if high_mem and "--high-mem" not in args and gpu not in SINGLE_SHAPE:
        args.append("--high-mem")
    return args


def a_gpu(g):
    """"an A100", "an L4", "a G4", "a T4"."""
    return ("an " if str(g)[:1] in "AEFHILMNORSX" else "a ") + str(g)


def fallback_chain(gpu, enabled=True):
    """The GPUs to try for a start: the one asked for, then (with fallback on) the smaller ones after it."""
    if not enabled or gpu not in FALLBACK_ORDER:
        return [gpu]
    return FALLBACK_ORDER[FALLBACK_ORDER.index(gpu):]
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
EVENTS = deque(maxlen=1000)
_ev_lock = threading.Lock()
_ev_last = 0
EVENTS_FILE = DATA / "events.jsonl"  # kept across restarts: one event per line, trimmed to the last 1000


def _load_events():
    global _ev_last
    try:
        lines = EVENTS_FILE.read_text().splitlines()[-1000:]
    except Exception:
        return
    for line in lines:
        try:
            e = json.loads(line)
            EVENTS.append(e)
            _ev_last = max(_ev_last, int(e.get("id") or 0))
        except Exception:
            continue
    if len(lines) >= 1000:  # trim the file now and then
        try:
            EVENTS_FILE.write_text("".join(json.dumps(e) + "\n" for e in EVENTS))
        except Exception:
            pass


_load_events()


GPU_KINDS = ("state", "colab", "session", "gpu")
GPU_TEXT = re.compile(r"\b(chat model|picture model|unloading|loading the model|GPU)\b", re.I)


def event(level, kind, text):
    """level: info | warn | error. kind: state | colab | job | session | catalog | gpu (models loading and stopping).
    gpu: true for what the GPU itself does (start, stop, models in and out): the apps' GPU activity list."""
    global _ev_last
    with _ev_lock:
        _ev_last += 1
        e = {"id": _ev_last, "time": time.time(), "level": level, "kind": kind, "text": text,
             "gpu": kind in GPU_KINDS or bool(GPU_TEXT.search(text))}
        EVENTS.append(e)
        try:
            EVENTS_FILE.parent.mkdir(parents=True, exist_ok=True)
            with open(EVENTS_FILE, "a") as f:
                f.write(json.dumps(e) + "\n")
        except OSError:
            pass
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
            print(f"[colab] {what}: {e}. Trying again ({i + 2} of {tries}).", flush=True)


CATALOG = Catalog(DATA, Path(__file__).resolve().parent.parent / "config.json")
SECRETS = Secrets(DATA)
# The VM's config; "preload": False when the owner starts the GPU for the agent (no image model at start).
imggen.CONFIG_PROVIDER = lambda: {**CATALOG.vm_config(), "preload": B.settings.get("start_with") != "agent"}
START_WITH = ("pictures", "agent")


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
        if state == "ready" and before[0] != "ready":
            push_tokens_to_vm()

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
            if not imggen.session_listed():  # not session_alive: a slow answer there counts as alive
                high = bool(self.settings.get("high_mem"))
                chain = fallback_chain(gpu, self.settings.get("fallback", True))
                for n, g in enumerate(chain):
                    if self.stop_requested:
                        return
                    self.gpu = g
                    self.set(message=f"Creating Colab session with {a_gpu(g)} GPU{' (high RAM)' if high else ''}..."
                             + (" Colab can take a few minutes to hand out a big GPU." if g in ("A100", "A100-80", "G4") else ""))
                    r = imggen.colab("new", "-s", imggen.SESSION, *gpu_args(g, high), capture=True, timeout=900)
                    if r.returncode == 0 or imggen.session_listed(1):
                        if g != gpu:
                            event("warn", "session", f"No {gpu} was free: started {a_gpu(g)} instead.")
                        break
                    err = (r.stderr or r.stdout or "").strip()[-600:]
                    last = n == len(chain) - 1
                    if last or NO_FALLBACK.search(err):
                        tried = ", ".join(chain[:n + 1])
                        self.set("error", f"Colab refused the session ({tried}). {err or ''}\n" +
                                 ("Your plan may not offer these GPUs right now: try again later."
                                  if len(chain) > 1 else "Your plan may not offer this GPU right now: try another, "
                                  "or turn on 'Try a smaller GPU' on the GPU tab."))
                        return
                    event("warn", "session", f"Colab has no {g} free ({err[-160:] or 'refused'}): trying {a_gpu(chain[n + 1])}.")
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
                elif st["status"] == "error" and not join:
                    self.remote = st
                    self.set("error", st.get("error") or "Model failed to load.")
                    return
                elif st["status"] == "ready" or join:  # a running GPU whose last model load failed still works
                    self.remote = st
                    self.last_activity = time.time()
                    self.set("ready", f"Ready · {st.get('model') or 'no picture model'}")
                    if self.settings.get("start_with") == "agent":
                        start_agent_model()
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
        video = CATALOG.is_video_model(params.get("model"))
        self.jobs[jid] = {"status": "queued", "progress": "queued", "images": [], "error": None,
                          "created": time.time(), "kind": "video" if video else "image",
                          "prompt": str(params.get("prompt", ""))[:200], "model": params.get("model")}
        self.last_activity = time.time()
        threading.Thread(target=self._run_job, args=(jid, params), daemon=True).start()
        return jid

    def _run_job(self, jid, params):
        job = self.jobs[jid]
        t0 = time.time()
        try:
            params = {k: v for k, v in params.items() if v not in (None, "", [])}
            label = label_text(params) if params.pop("label", False) else None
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
            if params.get("edit_source"):  # a picture tool (Upscale, Fix, Variations, Outpaint, Pose)
                job["progress"] = "sending the picture"
                params["init_image"] = retry(lambda: upload_start_image(params["edit_source"]),
                                             "Sending the picture", tries=3)
                params["source_name"] = params.pop("edit_source")
            if params.get("inpaint_source"):  # Inpaint: the picture and its mask go to the GPU first
                job["progress"] = "sending the picture and its mask"
                params["init_image"] = retry(lambda: upload_start_image(params["inpaint_source"]),
                                             "Sending the picture", tries=3)
                mask = Path(params.pop("mask_file"))
                params["mask"] = retry(lambda: upload_file(mask, f"mask_{mask.name}"), "Sending the mask", tries=3)
                params["source_name"] = params.pop("inpaint_source")
            n = params.get("count", 1)
            if not video:
                event("info", "job", f"Generating {n} image{'s' if n != 1 else ''}"
                                     f"{' with ' + params['model'] if params.get('model') else ''}")
            note = lambda t: job.update(progress=t)  # noqa: E731
            with TURNS.use("pictures", note=note):  # waits for a story or chat on the big chat model
                _unload_chat_model(note)
                if not video:
                    _make_room_for_pictures(note)
                if video:
                    _make_room_for_video(note)
                LINK.wait_ready(job)
                params["client_id"] = jid  # the VM ignores a resend of the same job
                _vm_ensure_loras(params)
                r = send_to_vm("POST", "/generate", params, "Sending the job")
                if "job" not in r:
                    raise RuntimeError(r.get("detail") or "The GPU refused the job.")
                job["sent"] = True
                j = LINK.follow(r["job"], "jobs", job, on_update=lambda j, snap: job.update(
                    status="running" if j["status"] == "running" else job["status"],
                    progress=(f"in the GPU queue ({j['position']} to go)" if j["status"] == "queued" else
                              (snap["status"].get("status") or "working"))))
            if j["status"] != "done":
                raise RuntimeError(j.get("error") or "The job was lost (did the GPU restart?).")
            job["progress"] = "downloading"
            job["images"] = [patient(lambda f=f: self.fetch_output(f), "Copying the file").name for f in j["files"]]
            if label and not video:
                for name in job["images"]:
                    try:
                        stamp(IMAGES / name, label)
                    except Exception:
                        traceback.print_exc()
            job.update(status="done", progress="", seed=j.get("seed"), model=j.get("model"))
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
                # Any answer counts (also "generating", "loading", or "error" after a model failed to load): the
                # VM is up and ours, and it keeps costing units until it is stopped.
                if not st.get("offline") and st.get("status") is not None:
                    self.remote, self.started_at = st, time.time()
                    self.gpu = self.gpu or gpu_from_name(st.get("gpu"))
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
                if LINK.stale_for() < 120:
                    st = self.remote  # kept fresh by the link
                else:
                    st = imggen.server_status()
                if not st or st.get("offline"):
                    if not imggen.session_alive():
                        with self.lock:
                            self.remote, self.gpu, self.started_at = {}, None, None
                        self.set("off", "The Colab session ended (Colab reclaimed it or it was stopped elsewhere).")
                    else:
                        self.set(message="The image server is not responding.")
                    continue
                self.remote = st
                self.set(message=f"Ready · {st.get('model')}" if st.get("status") == "ready" else
                         str(st.get("status") or "working").capitalize() + "...")
                if time.time() - self.last_sync > SYNC_EVERY:
                    self.sync_images()
                minutes = self.settings["auto_stop_minutes"]
                if minutes > 0 and self.idle_seconds() > minutes * 60:
                    event("info", "session", f"No images for {minutes:g} min: stopping the GPU by itself.")
                    self.stop(f"Stopped automatically after {minutes:g} minutes without use.")
            except Exception as e:
                print("monitor:", e, flush=True)  # the next round tries again; the link reports a real outage

    def idle_seconds(self):
        if any(j["status"] in ("queued", "running") for j in self.jobs.values()) or \
                any(j["status"] not in ("done", "error") for j in CHAT_JOBS.values()) or \
                any(d.get("state") in ("queued", "downloading") for d in (self.remote.get("downloads") or {}).values()) or \
                any(b["status"] == "running" for b in BATCHES.values()) or \
                any(s["status"] in ("waiting", "starting", "writing") for s in STORIES.values()) or \
                _main_training():
            return 0  # chat, stories, pre-downloads and a training on this GPU count as work too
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
            "start_with": self.settings.get("start_with") or "pictures",
            "high_mem": bool(self.settings.get("high_mem")), "fallback": self.settings.get("fallback", True) is not False,
            "idle_minutes": round(idle / 60, 1),
            "stops_in_minutes": round(max(0, minutes * 60 - idle) / 60, 1) if minutes > 0 and self.state == "ready"
            else None,
            "model": r.get("model"), "status": r.get("status"), "gpu_info": r.get("gpu"),
            **CATALOG.state_view(), "defaults": r.get("defaults") or CATALOG.vm_config()["defaults"],
            "schedulers": r.get("schedulers") or SCHEDULERS, "ui_url": r.get("ui_url"), "ui_user": r.get("ui_user"),
            "ui_password": r.get("ui_password"),
            "jobs_running": sum(j["status"] in ("queued", "running") for j in self.jobs.values()),
            "colab_calls": (calls := imggen.running_calls()),
            "stuck": self.state == "ready" and LINK.stale_for() > 90,
            "link": LINK.view(),
            "last_event_id": _ev_last,
            "llms": llm_view(r.get("llm") or {}),
            "downloads": r.get("downloads") or {}, "on_disk": r.get("on_disk") or [], "disk": r.get("disk"),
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


def upload_file(src, name):
    """Put a file from this server on the GPU VM; returns its path there."""
    remote = f"{imggen.REMOTE_HOME}/{name}"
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
# Wan 2.2 14B (and its LoRAs) only shows while an A100 session is on: smaller GPUs cannot hold it.
CATALOG.big_ok = lambda: B.state != "off" and str(B.gpu or "").upper().startswith("A100")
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
                print(f"[colab] a call has had no answer for {STUCK_AFTER:g} s", flush=True)
        warned &= live


@app.on_event("startup")
def _startup():
    event("info", "state", "Backend started")
    threading.Thread(target=B.monitor, daemon=True).start()
    threading.Thread(target=watchdog, daemon=True).start()
    threading.Thread(target=LINK.run, daemon=True).start()
    _resume_workflows()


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


MASKS = DATA / "masks"
INPAINT_KEYS = ("negative_prompt", "steps", "cfg", "seed", "scheduler", "loras")


def inpaint_params(body):
    """The job for POST /api/inpaint, checked like Create's; the mask is saved here until the job sends it."""
    import base64
    src = image_path(str(body.get("image") or ""))
    if src.suffix != ".png":
        raise HTTPException(400, "Only pictures can be inpainted, not videos.")
    prompt = str(body.get("prompt") or "").strip()
    if not prompt:
        raise HTTPException(400, "Write what the painted part should show.")
    raw = str(body.get("mask") or "")
    try:
        data = base64.b64decode(raw.split(",", 1)[1] if raw.startswith("data:") else raw, validate=False)
        with Image.open(io.BytesIO(data)) as im:
            if max(im.size) > 4096:
                raise ValueError
            mask = im.convert("L")
    except Exception:
        raise HTTPException(400, "The mask must be a PNG picture.")
    if mask.point(lambda v: 255 if v > 127 else 0).getbbox() is None:
        raise HTTPException(400, "Paint the part to redraw first.")
    meta = image_meta(src)
    with Image.open(src) as im:
        width, height = im.size
    params = {"prompt": prompt, "model": body.get("model") or meta.get("model") or CATALOG.listing().get("default_model"),
              "width": width, "height": height, "inpaint_source": src.name,
              "strength": max(0.05, min(1.0, float(body.get("strength", 0.7)))),
              "only_masked": bool(body.get("only_masked", True)),
              "padding": max(0, min(512, int(body.get("padding", 64)))),
              "count": max(1, min(4, int(body.get("count", 1)))),
              **{k: body[k] for k in INPAINT_KEYS if body.get(k) not in (None, "", [])}}
    if CATALOG.is_video_model(params["model"]):
        raise HTTPException(400, "Pick a picture model: videos can't be inpainted.")
    mode = str(body.get("mode") or "")
    promptai.refuse_minors(prompt)
    if mode in promptai.MODES:
        promptai.refuse_for_mode(mode, prompt)
    check_generate(params, mode)
    MASKS.mkdir(parents=True, exist_ok=True)
    for old in MASKS.glob("*.png"):  # masks are only needed until their job has sent them
        if time.time() - old.stat().st_mtime > 86400:
            old.unlink(missing_ok=True)
    mp = MASKS / f"{uuid.uuid4().hex[:12]}.png"
    mask.save(mp)
    params["mask_file"] = str(mp)
    return params


@app.post("/api/inpaint", dependencies=[Depends(auth)])
def inpaint(body: dict = Body(...)):
    """{image: a gallery picture, mask: PNG (base64 or data URL; white = redraw), prompt, negative_prompt?,
    strength?: 0.05-1 (0.7), only_masked?: true (the part is drawn at full resolution, then blended back),
    padding?: px round the mask (64), count?: 1-4, model? (the picture's own), loras?, steps?, cfg?, seed?,
    mode?} -> {job}. The results are new pictures; the original stays as it is. Same checks as Create."""
    try:
        params = inpaint_params(body)
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    except (TypeError, ValueError):
        raise HTTPException(400, "strength, padding and count must be numbers.")
    return {"job": B.generate(params)}


EDIT_OPS = ("upscale", "fix", "vary", "outpaint", "pose")
EDIT_WORDS = {"upscale": "Upscaling", "fix": "Fixing faces and hands in", "vary": "Making variations of",
              "outpaint": "Extending", "pose": "Posing a new picture like"}


def edit_params(body):
    """The job for POST /api/edit: one of the picture tools on a gallery picture, checked like Create's."""
    op = body.get("op")
    if op not in EDIT_OPS:
        raise HTTPException(400, "op is upscale, fix, vary, outpaint or pose.")
    src = image_path(str(body.get("image") or ""))
    if src.suffix != ".png":
        raise HTTPException(400, "This works on pictures, not videos.")
    meta = image_meta(src)
    with Image.open(src) as im:
        width, height = im.size
    num = lambda k, d, lo, hi: max(lo, min(hi, float(body.get(k, d) if body.get(k) not in (None, "") else d)))  # noqa: E731
    params = {"op": op, "edit_source": src.name, "count": 1}
    if op == "upscale":
        if max(width, height) > 2048:
            raise HTTPException(400, "This picture is already large: upscale works up to 2048 px.")
        params["prompt"] = str(meta.get("prompt") or "")[:2000]  # kept in the new picture's details
        return params
    prompt = str(body.get("prompt") if body.get("prompt") is not None else meta.get("prompt") or "").strip()
    if not prompt:
        raise HTTPException(400, "Write what the picture should show.")
    model = body.get("model") or meta.get("model") or CATALOG.listing().get("default_model")
    if CATALOG.is_video_model(model):
        raise HTTPException(400, "Pick a picture model: this tool doesn't work with video models.")
    params.update(prompt=prompt, model=model)
    if body.get("keep_loras", True) and meta.get("loras") and "loras" not in body:
        params["loras"] = [{"name": n, "weight": w} for n, w in (meta.get("loras") or []) if isinstance(n, str)]
    for k in INPAINT_KEYS:
        if body.get(k) not in (None, "", []):
            params[k] = body[k]
    if "negative_prompt" not in params and meta.get("negative_prompt") and op != "pose":
        params["negative_prompt"] = meta["negative_prompt"]
    if op == "fix":
        parts = [p for p in (body.get("parts") or ["face", "hand"]) if p in ("face", "hand")]
        if not parts:
            raise HTTPException(400, "Choose faces, hands or both.")
        params.update(parts=parts, strength=num("strength", 0.4, 0.1, 0.8), count=int(num("count", 1, 1, 2)))
    elif op == "vary":
        params.update(strength=num("strength", 0.5, 0.1, 0.9), count=int(num("count", 2, 1, 4)))
    elif op == "outpaint":
        sides = {k: num(k, 0, 0, 1) for k in ("left", "right", "top", "bottom")}
        if not any(sides.values()):
            raise HTTPException(400, "Choose at least one side to extend.")
        if max(width * (1 + sides["left"] + sides["right"]), height * (1 + sides["top"] + sides["bottom"])) > 3072:
            raise HTTPException(400, "That would be too big (over 3072 px): extend less.")
        params.update(sides, count=int(num("count", 1, 1, 4)))
    elif op == "pose":
        shape = body.get("shape")
        if shape in SHAPE_SIZES:
            w, h = SHAPE_SIZES[shape]
        else:  # the reference picture's shape
            k = 1024 / max(width, height)
            w, h = width * k, height * k
        arch = next((m.get("arch") for m in CATALOG.listing()["models"] if m["name"] == model), "sdxl")
        if arch == "sd15":
            w, h = w * 768 / 1216 if shape else w * 0.75, h * 768 / 1216 if shape else h * 0.75
        params.update(width=int(w) // 8 * 8, height=int(h) // 8 * 8, control=num("control", 0.8, 0.2, 1.5),
                      count=int(num("count", 2, 1, 4)))
    mode = str(body.get("mode") or "")
    promptai.refuse_minors(prompt)
    if mode in promptai.MODES:
        promptai.refuse_for_mode(mode, prompt)
    check_generate(params, mode)
    return params


@app.post("/api/edit", dependencies=[Depends(auth)])
def edit(body: dict = Body(...)):
    """{op, image: a gallery picture, ...} -> {job}: the picture tools. The results are new pictures; the
    original stays. op: upscale (twice the size, Real-ESRGAN) | fix {parts?: [face, hand], strength? 0.1-0.8 (0.4),
    count? 1-2} | vary {strength? 0.1-0.9 (0.5), count? 1-4} | outpaint {left/right/top/bottom: 0-1 of the size,
    count?} | pose {prompt (the new picture), shape? portrait|landscape|square (the picture's own), control? 0.2-1.5
    (0.8), count?}. Fix, vary, outpaint and pose take prompt? (the picture's own), model?, keep_loras? (true),
    negative_prompt?, steps?, cfg?, seed?, mode?; same checks as Create."""
    try:
        params = edit_params(body)
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    except (TypeError, ValueError):
        raise HTTPException(400, "The numbers are not right.")
    event("info", "job", f"{EDIT_WORDS[params['op']]} {params['edit_source']}")
    return {"job": B.generate(params)}


@app.post("/api/generate", dependencies=[Depends(auth)])
def generate(params: dict = Body(...)):
    if not str(params.get("prompt", "")).strip():
        raise HTTPException(400, "Prompt is empty.")
    try:
        check_generate(params)
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    return {"job": B.generate(params)}


def check_generate(params, mode=None):
    """Every image or video job: nothing about minors, and no sexual content mixed with gore."""
    loras = {l["name"]: l for l in CATALOG.listing()["loras"]}
    names = [x.get("name") if isinstance(x, dict) else (x[0] if isinstance(x, (list, tuple)) and x else x)
             for x in params.get("loras") or []]
    promptai.refuse_minors(str(params.get("prompt")))
    model = next((m for m in CATALOG.listing()["models"] if m["name"] == params.get("model")), {})
    promptai.check_mix(str(params.get("prompt")),
                       [c for n in names if n in loras for c in (categories(loras[n].get("category", "sex")) or ["sex"])] +
                       (["gore"] if "gore" in categories(model.get("category")) else []))  # a gore model counts too
    if promptai.needs_hentai_guard(mode or params.get("mode"), [model] + [loras[n] for n in names if n in loras]):
        params["prompt"], params["negative_prompt"] = promptai.hentai_guard(params.get("prompt"), params.get("negative_prompt"))


# ------------------------------------------------------------ rules the owner can tune
@app.get("/api/rules", dependencies=[Depends(auth)])
def get_rules():
    """{lists: [{id, title, about, builtin: [locked words], words: [the owner's words]}],
    texts: [{id, title, text}]}: see rules.py."""
    return rules.view()


@app.put("/api/rules", dependencies=[Depends(auth)])
def put_rules(body: dict = Body(...)):
    """{lists?: {id: [words]}, texts?: {id: text}}: replaces the owner's words of those lists and those texts.
    Built-in words can't be removed. A trailing * matches any ending."""
    lists = body.get("lists") or {}
    texts = body.get("texts") or {}
    if not isinstance(lists, dict) or not isinstance(texts, dict):
        raise HTTPException(400, "lists and texts must be objects.")
    rules.save(lists, texts)
    event("info", "settings", "Rules and keywords updated")
    return rules.view()


# ------------------------------------------------------------ labels under pictures
def label_text(params):
    """'lustify-v9 · creampie-xl 0.8 · detail-tweaker-xl 0.6': what made a picture."""
    parts = [str(params.get("model") or CATALOG.listing().get("default_model") or "default model")]
    for x in params.get("loras") or []:
        if isinstance(x, dict):
            parts.append(f"{x.get('name')} {float(x.get('weight', 0.8)):g}")
        elif isinstance(x, (list, tuple)) and x:
            parts.append(f"{x[0]} {float(x[1]):g}" if len(x) > 1 else str(x[0]))
        else:
            parts.append(str(x))
    return " · ".join(parts)


def _font(size):
    from PIL import ImageFont
    for f in ("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", "DejaVuSans.ttf"):
        try:
            return ImageFont.truetype(f, size)
        except OSError:
            pass
    return ImageFont.load_default(size=size)


def stamp(path, text):
    """Adds a black band under the picture with the text in white, wrapped to the width."""
    from PIL import ImageDraw
    with Image.open(path) as im:
        im = im.convert("RGB")
    w, h = im.size
    font = _font(max(16, w // 38))
    pad = font.size // 2
    probe = ImageDraw.Draw(im)
    lines, line = [], ""
    for word in text.split(" "):
        test = (line + " " + word).strip()
        if line and probe.textlength(test, font=font) > w - 2 * pad:
            lines.append(line)
            line = word
        else:
            line = test
    lines.append(line)
    step = int(font.size * 1.3)
    out = Image.new("RGB", (w, h + len(lines) * step + 2 * pad), "black")
    out.paste(im, (0, 0))
    d = ImageDraw.Draw(out)
    for i, ln in enumerate(lines):
        d.text((pad, h + pad + i * step), ln, fill="white", font=font)
    out.save(path)


# ------------------------------------------------------------ multi generator
# A list of ideas runs one after another on the server: Prompt AI writes each prompt, then the image is
# made. It goes on with the app closed; the pictures land in the gallery.
BATCHES = {}
SHAPE_SIZES = {"portrait": (832, 1216), "landscape": (1216, 832), "square": (1024, 1024)}
VIDEO_SIZES = {"portrait": (480, 832), "landscape": (832, 480), "square": (640, 640)}  # as the Video tab
SD15_SIZES = {"portrait": (512, 768), "landscape": (768, 512), "square": (512, 512)}  # SD 1.5 is trained at 512


def picture_sizes(model):
    """The shape -> size table for a picture model: SD 1.5 models get their own, smaller sizes."""
    arch = next((m.get("arch") for m in CATALOG.listing()["models"] if m["name"] == model), "sdxl")
    return SD15_SIZES if arch == "sd15" else SHAPE_SIZES
TARGETS = ("image", "video")


def video_frames(seconds, fps=24):
    """Wan wants 4k+1 frames; the same count as the apps' Video tab."""
    return int(seconds * fps) // 4 * 4 + 1


def _batch_view(b):
    return {k: v for k, v in b.items() if k not in ("cancel", "force")}


@app.post("/api/batch", dependencies=[Depends(auth)])
def start_batch(body: dict = Body(...)):
    """{ideas: [text, ...] or prompts: [Prompt AI results, as the Complex tab got them], mode?: sex|bdsm|hentai|pixg|gore|god,
    model?: prompt model, count?: images per idea (1-4),
    label?: print the model and LoRAs under each picture, target?: image|video, seconds?: video length 2-5
    (empty: Prompt AI picks it)}
    -> the batch. Each idea goes to Prompt AI, then its image (or one video clip) is made; see GET /api/batch."""
    _need_gpu()
    target = str(body.get("target") or "image")
    if target not in TARGETS:
        raise HTTPException(400, "target must be image or video.")
    plans = None
    if body.get("prompts"):  # the Complex tab's finished prompts: checked again, then run without writing
        plans = []
        for r in list(body["prompts"])[:150]:
            try:
                cands = promptai.candidates(str((r or {}).get("prompt") or ""), target, CATALOG.listing(),
                                            str(body.get("mode") or "god"))
                plans.append({**promptai.check_obj(r, target, cands), "idea": str(r.get("idea") or r.get("prompt"))[:400]})
            except (promptai.PromptAIError, TypeError, AttributeError) as e:
                raise HTTPException(400, f"Prompt {len(plans) + 1}: {e}")
    ideas = [p["idea"] for p in plans] if plans else \
        [str(i).strip() for i in body.get("ideas") or [] if str(i).strip()][:150]
    if not ideas:
        raise HTTPException(400, "Write at least one idea (one per paragraph).")
    seconds = None
    if target == "video" and body.get("seconds") not in (None, "", 0):
        try:
            seconds = max(2, min(5, int(body["seconds"])))
        except (TypeError, ValueError):
            raise HTTPException(400, "seconds must be 2 to 5.")
    if target == "video" and not any(CATALOG.is_video_model(m["name"]) for m in CATALOG.listing()["models"]):
        raise HTTPException(400, "There is no video model on the server.")
    b = _new_batch(ideas, str(body.get("mode") or "god"), body.get("count") or 1, bool(body.get("label", True)),
                   body.get("model"), target=target, seconds=seconds, plans=plans)
    event("info", "job", f"Multi generator started: {len(ideas)} {'video ' if target == 'video' else ''}ideas")
    return _batch_view(b)


def _forced(res, force):
    """Prompt AI's result with the reader's model and LoRAs; LoRA trigger words it left out go on the prompt."""
    res = dict(res, model=force["model"], loras=[{"name": l["name"], "weight": l["weight"]} for l in force["loras"]])
    if force.get("shape"):
        res["shape"] = force["shape"]
    words = {l["name"]: l.get("trigger_words") or [] for l in CATALOG.listing()["loras"]}
    prompt = res["prompt"]
    for l in force["loras"]:
        for w in reversed(l.get("keywords") or words.get(l["name"], [])[:1]):  # the owner's picks, else the first
            if w and w.lower() not in prompt.lower():
                prompt = f"{w}, {prompt}"
    res["prompt"] = prompt
    return res


def _new_batch(ideas, mode, count, label, model, target="image", seconds=None, plans=None, force=None):
    """Starts a multi generation (Prompt AI writes each prompt, then the image or video is made) and returns it."""
    llms = {m["name"]: m for m in llm_view()}
    name = prompt_model_for_gpu(model if model in llms else
                                next((n for n, m in llms.items() if m["role"] == "prompt"), None))
    if not name:
        raise HTTPException(400, "There is no prompt model on the server.")
    if any(b["status"] == "running" for b in BATCHES.values()):
        raise HTTPException(409, "A multi generation is already running: wait for it or cancel it.")
    bid = uuid.uuid4().hex[:10]
    b = BATCHES[bid] = {
        "id": bid, "created": time.time(), "status": "running", "mode": mode, "target": target,
        "seconds": seconds,  # videos: a fixed length, or None for Prompt AI's choice
        "count": 1 if target == "video" else max(1, min(4, int(count or 1))), "prompt_model": name, "cancel": False,
        "label": label and target == "image",  # on unless the app turns it off; videos get no band
        "force": force,
        "items": [{"idea": i, "status": "waiting", "prompt": None, "model": None, "loras": [], "notes": None,
                   "images": [], "error": None} for i in ideas],
    }
    for it, plan in zip(b["items"], plans or []):
        it["plan"] = plan
    for old in sorted(BATCHES, key=lambda k: BATCHES[k]["created"])[:-10]:
        BATCHES.pop(old, None)
    B.last_activity = time.time()
    threading.Thread(target=_run_batch, args=(bid,), daemon=True).start()
    return b


@app.get("/api/batch", dependencies=[Depends(auth)])
def list_batches():
    """The last multi generations, newest first, with each idea's state: waiting, writing, generating,
    done, error or cancelled."""
    return {"batches": [_batch_view(b) for b in sorted(BATCHES.values(), key=lambda b: -b["created"])]}


@app.post("/api/batch/{bid}/cancel", dependencies=[Depends(auth)])
def cancel_batch(bid: str):
    b = BATCHES.get(bid)
    if not b:
        raise HTTPException(404, "Unknown batch.")
    b["cancel"] = True
    return _batch_view(b)


def _wait(get, done, limit):
    end = time.time() + limit
    while time.time() < end:
        j = get()
        if j and done(j):
            return j
        time.sleep(2)
    raise RuntimeError("timed out")


def _run_batch(bid):
    b = BATCHES[bid]
    target = b.get("target", "image")
    video = target == "video"
    for it in b["items"]:
        if b["cancel"]:
            it["status"] = "cancelled"
            continue
        if B.state != "ready":
            it.update(status="error", error="The GPU session is not running.")
            continue
        try:
            if it.get("plan"):
                res = it["plan"]
            else:
                it["status"] = "writing"
                messages, schema, cands = promptai.build(it["idea"], target, CATALOG.listing(),
                                                         CATALOG.listing().get("default_model"), b["mode"])
                cj = _start_chat(b["prompt_model"], messages, {"temperature": 0.7, "num_predict": 700}, schema,
                                 after=lambda text, c=cands: promptai.check(text, target, c))["job"]
                j = _wait(lambda: CHAT_JOBS.get(cj), lambda j: j["status"] in ("done", "error"), 20 * 60)
                if j["status"] == "error":
                    raise RuntimeError(j.get("error") or "Prompt AI failed")
                res = j["result"]
            if b.get("force"):  # a Workflow picture set: the model and LoRAs (and weights) the reader picked
                res = _forced(res, b["force"])
                if b["force"].get("real_person"):  # the agent's real-person rule (builtin_agent_rules.py)
                    res = agent.guard_result(res)
            it.update(prompt=res["prompt"], model=res["model"], loras=res["loras"], notes=res.get("notes"))
            if b["cancel"]:
                it["status"] = "cancelled"
                continue
            sizes = VIDEO_SIZES if video else picture_sizes(res["model"])
            w, h = sizes.get(res.get("shape"), sizes["portrait"])
            params = {"prompt": res["prompt"], "negative_prompt": res.get("negative_prompt"), "model": res["model"],
                      "loras": res["loras"], "width": w, "height": h, "count": b["count"], "label": b.get("label")}
            if video:
                secs = b.get("seconds") or res.get("seconds") or 3
                it["seconds"] = secs
                params.update(frames=video_frames(secs), fps=24)
            check_generate(params, b["mode"])
            it["status"] = "generating"
            gid = B.generate(params)
            g = _wait(lambda: B.jobs.get(gid), lambda g: g["status"] in ("done", "error"), (60 if video else 30) * 60)
            if g["status"] == "error":
                raise RuntimeError(g.get("error") or "the image failed")
            it.update(status="done", images=list(g.get("images") or []))
        except (promptai.PromptAIError, HTTPException) as e:
            it.update(status="error", error=getattr(e, "detail", None) or str(e))
        except Exception as e:
            traceback.print_exc()
            it.update(status="error", error=str(e)[:300])
    done = sum(i["status"] == "done" for i in b["items"])
    b["status"] = "cancelled" if b["cancel"] else "done"
    event("info", "job", f"Multi generator finished: {done} of {len(b['items'])} {'video ' if video else ''}ideas made")


# ------------------------------------------------------------ story writer
# The chat model writes an erotic story (consenting adults only) in parts of ~1000 words; it goes on with the
# app closed. Finished stories are kept on disk, the last 30.
STORIES_FILE = DATA / "stories.json"
STORIES_LOCK = threading.Lock()


def _load_stories():
    try:
        out = json.loads(STORIES_FILE.read_text())
    except Exception:
        return {}
    for s in out.values():  # a story cut off by a restart
        if s["status"] in ("waiting", "starting", "writing"):
            s.update(status="error", error="The server restarted while writing.")
        if s.get("cover_status") == "making":
            s["cover_status"] = "failed: the server restarted"
        if (s.get("illus_status") or "").startswith(("choosing", "making")):
            s["illus_status"] = "failed: the server restarted"
    return out


STORIES = _load_stories()


def _save_stories():
    with STORIES_LOCK:
        keep = sorted(story.prune(list(STORIES.values())), key=lambda s: -s["created"])  # no limit: all stay
        for s in list(STORIES):
            if STORIES[s] not in keep:
                STORIES.pop(s, None)
        STORIES_FILE.parent.mkdir(parents=True, exist_ok=True)
        tmp = STORIES_FILE.with_suffix(".tmp")
        tmp.write_text(json.dumps({s["id"]: _story_view(s) for s in keep}))
        tmp.replace(STORIES_FILE)


def _story_view(s, text=True):
    v = {k: x for k, x in s.items() if k not in ("cancel", "rewrite")}
    if not text:
        v["text"] = (s.get("text") or "")[:300]
        v.pop("prev_text", None)
    return v


@app.post("/api/story", dependencies=[Depends(auth)])
def start_story(body: dict = Body(...)):
    """{women, men, plot, notes?: extra instructions, length: short|medium|long (or words), model?: a chat
    model, title?} -> the story. It is planned, then written in parts; follow
    GET /api/story/{id}. Starts the chat model if it is off (that frees the GPU of the image model)."""
    _need_gpu()
    women, men, plot, notes = (str(body.get(k) or "") for k in ("women", "men", "plot", "notes"))
    try:
        story.check(women, men, plot, notes)
        if str(body.get("title") or "").strip():
            story.check("", "", str(body["title"]))
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    return _story_view(_create_story(women, men, plot, notes, body))


def _create_story(women, men, plot, notes, body, **extra):
    length = body.get("length") if body.get("length") in story.LENGTHS else None
    own = story.plot_parts(plot)  # the reader numbered the parts: one part each, in that order
    words = story.words_with_parts(story.words_for(length, body.get("words")), len(own))
    name = _story_writer(body.get("model"))
    sid = uuid.uuid4().hex[:10]
    s = STORIES[sid] = {
        "id": sid, "created": time.time(), "status": "waiting",
        "title": " ".join(str(body.get("title") or "").split())[:120] or story.title_of(plot, women, men),
        "women": women, "men": men, "plot": plot, "notes": notes, "length": length, "words": words,
        "model": name, "part": 0,
        "parts": len(own) or story.parts(words), "progress": "", "text": "", "error": None, "cancel": False,
        "own_plan": bool(own),
    }
    s.update(extra)
    B.last_activity = time.time()
    threading.Thread(target=_run_story, args=(sid,), daemon=True).start()
    event("info", "chat", f"Story started: {words} words with {name}")
    return s


@app.post("/api/story/{sid}/next", dependencies=[Depends(auth)])
def next_chapter(sid: str, body: dict = Body(default={})):
    """{length?, notes?: what should happen in this part, model?} -> a new story: the next part, with the same
    characters, written knowing how the previous part ended. Titled "… — Part N"; kept if the previous was."""
    _need_gpu()
    prev = STORIES.get(sid)
    if not prev:
        raise HTTPException(404, "Unknown story.")
    if prev["status"] in story.RUNNING:
        raise HTTPException(409, "This story is still being written.")
    if not (prev.get("text") or "").strip():
        raise HTTPException(400, "This story has no text yet: there is nothing to follow.")
    notes = str(body.get("notes") or "")
    try:
        story.check(prev["women"], prev["men"], prev["plot"], notes)
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    n = int(prev.get("part_no") or 1) + 1
    end = " ".join((prev.get("text") or "").split()[-300:])
    s = _create_story(prev["women"], prev["men"], prev["plot"], notes,
                      {**body, "model": body.get("model") or prev.get("model")},
                      title=story.chapter_title(prev.get("title"), n), series=prev.get("series") or prev["id"],
                      part_no=n, context=end, kept=bool(prev.get("kept")))
    if not prev.get("series"):
        prev.update(series=prev["id"], part_no=1)
        _save_stories()
    return _story_view(s)


@app.post("/api/story/{sid}/rewrite", dependencies=[Depends(auth)])
def rewrite_story(sid: str, body: dict = Body(default={})):
    """{notes?: what to improve, model?} -> a new story: the chat model reads this one and writes it again,
    section by section, as better prose with the same events and characters. Titled "1 <title>" (a rewrite of
    a rewrite: "2 <title>"); the original is not changed. Kept in Files → Stories if the original was."""
    _need_gpu()
    prev = STORIES.get(sid)
    if not prev:
        raise HTTPException(404, "Unknown story.")
    if prev["status"] in story.RUNNING:
        raise HTTPException(409, "This story is still being written.")
    text = (prev.get("text") or "").strip()
    if not text:
        raise HTTPException(400, "This story has no text to rewrite.")
    direction = str(body.get("notes") or "")
    try:
        story.check(prev["women"], prev["men"], prev["plot"], direction)
        story.check(prev["women"], prev["men"], prev["plot"], text)  # an edited text gets every check too
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    root = prev.get("rewrite_of") or prev["id"]
    n = 1 + max([int(s.get("rewrite_no") or 0) for s in STORIES.values() if s.get("rewrite_of") == root] or [0])
    words = len(text.split())
    s = _create_story(prev["women"], prev["men"], prev["plot"], prev.get("notes") or "",
                      {"model": body.get("model") or prev.get("model"), "words": words},  # as long as the original
                      length=prev.get("length"), title=story.rewrite_title(prev.get("title"), n),
                      rewrite_of=root, rewrite_no=n,
                      kept=bool(prev.get("kept")), part_no=prev.get("part_no"), context=prev.get("context"),
                      rewrite={"text": text, "notes": direction})
    return _story_view(s)


@app.post("/api/story/from-chat", dependencies=[Depends(auth)])
def story_from_chat(body: dict = Body(...)):
    """{title, character: {name, persona, scenario?}, user_name?, messages: [{role: user|assistant, content}],
    notes?, model?} -> a new story: the chat model turns the roleplay into prose, part by part, in order.
    Chats live on the device, so the app sends the conversation. Every story check applies."""
    _need_gpu()
    title = str(body.get("title") or "").strip()[:120]
    if not title:
        raise HTTPException(400, "Give the story a title.")
    c = body.get("character") or {}
    name = str(c.get("name") or "").strip()[:80] or "The character"
    user = str(body.get("user_name") or "").strip()[:80] or "You"
    plot = story.chat_plot(name, str(c.get("persona") or ""), str(c.get("scenario") or ""), user)
    transcript = story.chat_transcript(body.get("messages"), name, user)
    words = len(transcript.split())
    if not words:
        raise HTTPException(400, "The chat is empty: there is nothing to turn into a story.")
    if words > 20000:
        raise HTTPException(400, f"The chat is too long ({words} words; up to 20000): undo some of it or start over.")
    direction = str(body.get("notes") or "")
    try:
        for t in (title, direction, transcript):
            story.check("", "", plot, t)
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    s = _create_story("", "", plot, "", {"model": body.get("model"), "words": max(500, min(6000, int(words * 1.3)))},
                      title=title, from_chat=name,
                      rewrite={"text": transcript, "notes": direction, "kind": "chat", "user": user})
    return _story_view(s)


def _prompt_model():
    return prompt_model_for_gpu(next((m["name"] for m in llm_view() if m["role"] == "prompt"), None))


def prompt_model_for_gpu(name):
    """On a T4 Prompt AI uses the smallest prompt model, which fits beside a picture model; the other prompt
    models are unloaded (in the background) so that the pictures have room. A chat model asked for by name stays."""
    if str(B.gpu or "").upper() != "T4" or not name:
        return name
    llms = {m["name"]: m for m in llm_view()}
    if name in llms and llms[name]["role"] != "prompt":
        return name
    small = min((m for m in llms.values() if m["role"] == "prompt"), key=lambda m: m.get("size_gb") or 99, default=None)
    if not small:
        return name
    for n, m in llms.items():
        if m["role"] == "prompt" and n != small["name"] and m["state"] in ON_GPU:
            _llm_mark(n, "starting", "stopping")
            background(lambda n=n: _stop_llm(n), f"Stopping {n} (a T4 uses {small['name']} for Prompt AI)")
    return small["name"]


@app.post("/api/story/{sid}/illustrate", dependencies=[Depends(auth)])
def illustrate_story(sid: str, body: dict = Body(default={})):
    """{count?: 4-8} -> the story; Prompt AI picks moments of the story, then a Multi run makes a picture of
    each (every check applies). `illustrations` [{p: paragraph, image}] fill in when it is done."""
    _need_gpu()
    s = STORIES.get(sid)
    if not s:
        raise HTTPException(404, "Unknown story.")
    if s["status"] in story.RUNNING:
        raise HTTPException(409, "This story is still being written.")
    if not story.paragraphs(s.get("text") or ""):
        raise HTTPException(400, "This story has no text to illustrate.")
    if (s.get("illus_status") or "").startswith(("choosing", "making")):
        raise HTTPException(409, "The pictures are already being made.")
    if any(b["status"] == "running" for b in BATCHES.values()):
        raise HTTPException(409, "A multi generation is already running: wait for it or cancel it.")
    if not _prompt_model():
        raise HTTPException(400, "There is no prompt model on the server.")
    try:
        count = max(4, min(8, int(body.get("count") or 6)))
    except (TypeError, ValueError):
        count = 6
    s["illus_status"] = "choosing the scenes"
    threading.Thread(target=_run_illustrate, args=(sid, count), daemon=True).start()
    event("info", "job", f"Story illustrations started: {count} pictures")
    return _story_view(s)


def _run_illustrate(sid, count):
    s = STORIES[sid]
    try:
        paras = story.paragraphs(s["text"])
        cj = _start_chat(_prompt_model(), story.scenes_messages(s.get("women") or "", s.get("men") or "",
                                                                s["text"], count),
                         {"temperature": 0.4, "num_predict": 900})["job"]
        j = _wait(lambda: CHAT_JOBS.get(cj), lambda j: j["status"] in ("done", "error"), 20 * 60)
        if j["status"] == "error":
            raise RuntimeError(j.get("error") or "Prompt AI failed")
        scenes = story.parse_scenes(j.get("text") or "", len(paras), count)
        if not scenes:
            raise RuntimeError("Prompt AI did not pick any scenes; try again")
        cast = "; ".join(x for x in (s.get("women"), s.get("men")) if x)[:500]
        ideas = [f"{sc['scene']}. Characters: {cast}. All adults aged 21 or older, consensual, no text or letters."
                 for sc in scenes]
        s["illus_status"] = "making the pictures"
        b = _new_batch(ideas, "sex", 1, False, None)
        while b.get("status") == "running":
            time.sleep(3)
        pics = [{"p": sc["p"], "image": it["images"][0]} for sc, it in zip(scenes, b["items"])
                if it.get("status") == "done" and it.get("images")]
        if not pics:
            raise RuntimeError("no picture was made")
        s.update(illustrations=sorted(pics, key=lambda x: x["p"]), illus_status=None)
    except Exception as e:
        s["illus_status"] = "failed: " + str(getattr(e, "detail", None) or e)[:200]
    _save_stories()


def _story_writer(name):
    """The chat model to write with (the one asked for, else a ready one, else the first); 409 when busy."""
    llms = {m["name"]: m for m in llm_view() if m["role"] == "chat"}
    if name not in llms:
        name = next((n for n, m in llms.items() if m["state"] == "ready"), None) or next(iter(llms), None)
    if not name:
        raise HTTPException(400, "There is no chat model on the server.")
    if any(s["status"] in ("waiting", "starting", "writing") for s in STORIES.values()):
        raise HTTPException(409, "A story is already being written: wait for it or cancel it.")
    return name


@app.post("/api/story/{sid}/continue", dependencies=[Depends(auth)])
def continue_story(sid: str, body: dict = Body(default={})):
    """{length?: short|medium|long (about 500/1000/2000 more words), notes?: what should happen next,
    model?} -> the story, writing again: the chat model goes on from where the text stops and brings it to
    an ending. Follow GET /api/story/{id} as for a new story."""
    _need_gpu()
    s = STORIES.get(sid)
    if not s:
        raise HTTPException(404, "Unknown story.")
    if s["status"] in ("waiting", "starting", "writing"):
        raise HTTPException(409, "This story is still being written.")
    if not (s.get("text") or "").strip():
        raise HTTPException(400, "This story has no text to continue: create a new one.")
    direction = str(body.get("notes") or "")
    try:
        story.check(s["women"], s["men"], s["plot"], direction)
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    more = story.MORE.get(body.get("length"), story.MORE["medium"])
    name = _story_writer(body.get("model") or s.get("model"))
    s.update(status="waiting", model=name, part=0, progress="", error=None, cancel=False,
             continued=int(s.get("continued") or 0) + 1)
    B.last_activity = time.time()
    threading.Thread(target=_run_story, args=(sid, {"words": more, "notes": direction}), daemon=True).start()
    event("info", "chat", f"Story continued: about {more} more words with {name}")
    return _story_view(s)


@app.get("/api/story", dependencies=[Depends(auth)])
def list_stories():
    """The last stories, newest first; text is cut to its start (GET /api/story/{id} has it all)."""
    return {"stories": [_story_view(s, text=False) for s in sorted(STORIES.values(), key=lambda s: -s["created"])]}


@app.get("/api/story/{sid}", dependencies=[Depends(auth)])
def get_story(sid: str):
    """{id, status: waiting|starting|writing|done|error|cancelled, part, parts, progress, text, ...}"""
    s = STORIES.get(sid)
    if not s:
        raise HTTPException(404, "Unknown story.")
    return _story_view(s)


@app.post("/api/story/{sid}/cancel", dependencies=[Depends(auth)])
def cancel_story(sid: str):
    s = STORIES.get(sid)
    if not s:
        raise HTTPException(404, "Unknown story.")
    s["cancel"] = True
    return _story_view(s)


@app.api_route("/api/story/{sid}", methods=["PATCH", "POST"], dependencies=[Depends(auth)])  # POST: Android
def patch_story(sid: str, body: dict = Body(...)):
    """{title?, text?, kept?: in the Library, bookmark?: paragraph index or null, rating?: 1-5 stars (0 or
    null: none)} -> the story. A text edit
    keeps the previous text (prev_text). Not while the story is being written."""
    s = STORIES.get(sid)
    if not s:
        raise HTTPException(404, "Unknown story.")
    if s["status"] in story.RUNNING and set(body) != {"rating"}:
        raise HTTPException(409, "This story is still being written: wait for it or stop it first.")
    try:
        story.patch(s, body)
    except ValueError as e:
        raise HTTPException(400, str(e))
    _save_stories()
    return _story_view(s)


@app.post("/api/story/{sid}/cover", dependencies=[Depends(auth)])
def make_cover(sid: str):
    """Makes a cover picture from the story's characters and plot (never its text): a one-idea Multi run with
    Prompt AI and every check; when it is done the story's `cover` is the picture's name."""
    _need_gpu()
    s = STORIES.get(sid)
    if not s:
        raise HTTPException(404, "Unknown story.")
    if s.get("cover_status") == "making":
        raise HTTPException(409, "The cover is already being made.")
    b = _new_batch([story.cover_idea(s)], "sex", 1, False, None)
    s.update(cover_status="making", cover_batch=b["id"])
    threading.Thread(target=_wait_cover, args=(sid, b["id"]), daemon=True).start()
    event("info", "job", "Story cover started")
    return _story_view(s)


def _wait_cover(sid, bid):
    b = BATCHES.get(bid) or {}
    while b.get("status") == "running":
        time.sleep(3)
    s = STORIES.get(sid)
    if not s:
        return
    it = (b.get("items") or [{}])[0]
    if it.get("status") == "done" and it.get("images"):
        s.update(cover=it["images"][0], cover_status=None)
    else:
        s["cover_status"] = "failed: " + (it.get("error") or b.get("status") or "unknown")[:200]
    _save_stories()


@app.delete("/api/story/{sid}", dependencies=[Depends(auth)])
def delete_story(sid: str):
    s = STORIES.get(sid)
    if not s:
        raise HTTPException(404, "Unknown story.")
    if s["status"] in ("waiting", "starting", "writing"):
        raise HTTPException(409, "Cancel the story first.")
    STORIES.pop(sid, None)
    _save_stories()
    return {"ok": True}


def _llm_state(name):
    return next((m for m in llm_view() if m["name"] == name), {}).get("state", "off")


# ---- whose turn on the GPU: a big chat model (stories, roleplay) or pictures + Prompt AI (see gpu_turns.py)
TURNS = gpu_turns.Turns()


LLM_EDITS_FILE = DATA / "llms.json"  # the owner's changes to the chat model list: {"hidden": [...], "titles": {...}}


def _llm_edits():
    try:
        d = json.loads(LLM_EDITS_FILE.read_text())
        return {"hidden": [str(x) for x in d.get("hidden") or []], "titles": dict(d.get("titles") or {})}
    except Exception:
        return {"hidden": [], "titles": {}}


def _llm_cfg(all_models=False):
    """config.json with the owner's edits: removed chat models left out (all_models keeps them), titles changed."""
    cfg = json.loads((Path(__file__).resolve().parent.parent / "config.json").read_text())
    ed = _llm_edits()
    llms = {}
    for n, m in (cfg.get("llms") or {}).items():
        if n in ed["hidden"] and not all_models:
            continue
        llms[n] = {**m, "title": ed["titles"].get(n) or m.get("title", "")}
    cfg["llms"] = llms
    return cfg


def _gpu_vram():
    """The GPU's memory in GB: as the VM measured it, else the size of the GPU asked for (a little less)."""
    vm = (B.remote.get("llm") or {}).get("vram_gb")
    if vm:
        return float(vm)
    g = next((g for g in GPU_OPTIONS if g["id"] == B.gpu), None)
    return (g["vram_gb"] if g else 24) - 1.5


def _chat_gb(m, rule):
    return float(m.get("size_gb") or 0) + float(m.get("extra_gb", rule.get("chat_extra_gb", 2)))


ON_GPU = ("starting", "downloading", "loading", "ready")


def _needs_whole_gpu(name, states=None, reserve="image_gb", cfg=None):
    """A big ("exclusive") chat model needs the whole GPU only when it does not fit beside the image model
    (`reserve`: image_gb, or video_gb for a video) and the other chat models on the GPU. On an L4 a 24B model
    does not fit; on an A100 it stays loaded beside the agent model and the pictures."""
    cfg = cfg or _llm_cfg()
    llms, rule = cfg.get("llms", {}), cfg.get("gpu_memory") or {}
    m = llms.get(name)
    if not m or not m.get("exclusive"):
        return False
    states = states if states is not None else ((B.remote.get("llm") or {}).get("models") or {})
    used = sum(_chat_gb(x, rule) for n, x in llms.items()
               if n != name and (states.get(n) or {}).get("state") in ON_GPU)
    need = {"image_gb": 12, "video_gb": 30}[reserve]
    return used + _chat_gb(m, rule) + float(rule.get(reserve, need)) > _gpu_vram()


def _is_big(name):
    """Work on this chat model takes the GPU's chat turn (pictures wait) because it needs the whole GPU."""
    return _needs_whole_gpu(name)


def _big_loaded():
    """The chat model holding the whole GPU (loaded or loading), if any."""
    excl = (B.remote.get("llm") or {}).get("exclusive")
    if excl:
        return excl
    states = (B.remote.get("llm") or {}).get("models") or {}
    return next((n for n, st in states.items() if (st or {}).get("state") in ON_GPU and _needs_whole_gpu(n)), None)


def real_gpu(report):
    """The card the VM reports is the one that counts: Colab sometimes gives a T4 when an L4 was asked for."""
    real = gpu_from_name(report)
    if real and B.gpu and real != B.gpu:
        event("warn", "gpu", f"Colab gave a {real} instead of the {B.gpu} asked for: using it as a {real}.")
        B.gpu = real
    elif real and not B.gpu:
        B.gpu = real


def _make_room_for_pictures(note=None):
    """On a T4 only the smallest prompt model fits beside a picture model: unload the other prompt models first
    (the agent's bigger model loads again when it next thinks)."""
    if str(B.gpu or "").upper() != "T4":
        return
    llms = {m["name"]: m for m in llm_view()}
    small = min((m for m in llms.values() if m["role"] == "prompt"), key=lambda m: m.get("size_gb") or 99, default=None)
    for n, m in llms.items():
        if m["role"] == "prompt" and small and n != small["name"] and m["state"] in ON_GPU:
            _stop_llm(n, note)


def _make_room_for_video(note=None):
    """A video needs much more memory than a picture: stop big chat models that do not fit beside it."""
    cfg = _llm_cfg()
    while True:
        states = (B.remote.get("llm") or {}).get("models") or {}
        on = [n for n, st in states.items() if (st or {}).get("state") in ON_GPU
              and (cfg["llms"].get(n) or {}).get("exclusive")]
        if not on or not any(_needs_whole_gpu(n, states, "video_gb", cfg) for n in on):
            return
        _stop_llm(on[-1], note)


def _stop_llm(name, note=None):
    if note:
        note(f"unloading {name}")
    event("info", "chat", f"Unloading {name} to make room on the GPU")
    send_to_vm("POST", "/llm/stop", {"name": name}, "Stopping the chat model")
    _llm_mark(name, "off")
    vm = B.remote.get("llm") or {}
    if vm.get("exclusive") == name:
        vm["exclusive"] = None


def _unload_chat_model(note=None):
    """In the pictures' turn: stop a big chat model so images, videos and Prompt AI can use the GPU."""
    name = _big_loaded()
    if name:
        _stop_llm(name, note)


def _load_chat_model(name, note=None, cancelled=None):
    """In the chat turn: make `name` ready. Another big chat model is stopped first; starting a big one frees
    the GPU of the image model (the VM does that)."""
    if _llm_state(name) == "ready":
        return
    other = _big_loaded()
    if other and other != name:
        _stop_llm(other, note)
    elif _needs_whole_gpu(name):
        _stop_others_for(name, note)
    if note:
        note(f"starting {name}")
    _llm_mark(name, "starting")
    event("info", "chat", f"Starting chat model {name}")
    r = send_to_vm("POST", "/llm/start", {"name": name}, "Starting the chat model")
    if r.get("detail"):
        raise RuntimeError(r["detail"])
    end = time.time() + 30 * 60
    while time.time() < end:
        if cancelled and cancelled():
            return
        m = next((m for m in llm_view() if m["name"] == name), {})
        if m.get("state") == "ready":
            return
        if m.get("state") == "error":
            raise RuntimeError(m.get("error") or f"{name} did not start.")
        if note:
            note(m.get("progress") or f"starting {name}")
        B.last_activity = time.time()
        time.sleep(3)
    raise RuntimeError(f"{name} did not start in 30 minutes.")


def _stop_others_for(name, note=None):
    """`name` needs the whole GPU: stop the other big chat models it would not fit beside."""
    cfg = _llm_cfg()
    states = (B.remote.get("llm") or {}).get("models") or {}
    for n, st in list(states.items()):
        if n != name and (st or {}).get("state") in ON_GPU and (cfg["llms"].get(n) or {}).get("exclusive"):
            _stop_llm(n, note)


def _run_story(sid, more=None):
    """Writes a new story, or with `more` ({words, notes}) continues one from where its text stops."""
    s = STORIES[sid]
    turn = contextlib.ExitStack()
    try:
        name = s["model"]
        # The story keeps the GPU's chat turn from its first part to its last: pictures asked meanwhile wait.
        # When the writer fits beside the pictures (a big GPU) the story shares the GPU with them instead.
        turn.enter_context(TURNS.use("chat" if _is_big(name) else "pictures", note=lambda t: s.update(progress=t),
                                     cancelled=lambda: s["cancel"]))
        if _llm_state(name) != "ready":
            other = _big_loaded()
            if other and other != name:
                _stop_llm(other, lambda t: s.update(progress=t))
            elif _needs_whole_gpu(name):
                _stop_others_for(name, lambda t: s.update(progress=t))
            s.update(status="starting", progress=f"starting {name}")
            _llm_mark(name, "starting")
            r = send_to_vm("POST", "/llm/start", {"name": name}, "Starting the chat model")
            if r.get("detail"):
                raise RuntimeError(r["detail"])
            end = time.time() + 30 * 60
            while time.time() < end and not s["cancel"]:
                m = next((m for m in llm_view() if m["name"] == name), {})
                if m.get("state") == "ready":
                    break
                if m.get("state") == "error":
                    raise RuntimeError(m.get("error") or f"{name} did not start.")
                s["progress"] = m.get("progress") or f"starting {name}"
                B.last_activity = time.time()
                time.sleep(3)
            else:
                if not s["cancel"]:
                    raise RuntimeError(f"{name} did not start in 30 minutes.")
        args = (s["women"], s["men"], s["plot"], s["words"])
        notes = story.with_previous(s.get("notes") or "", s.get("context") or "")

        def write(msgs, max_tokens, prefix, glue="\n\n"):
            """One chat call; the story text grows live as prefix + the new text."""
            cj = _start_chat(name, msgs, {"temperature": 0.85, "num_predict": max_tokens,
                                          "repeat_penalty": 1.08})["job"]
            while True:
                j = CHAT_JOBS.get(cj) or {}
                piece = story.clean(j.get("text") or "")
                if prefix is not None:
                    s["text"] = (prefix + glue + piece).strip() if piece else prefix
                if j.get("status") in ("done", "error") or s["cancel"]:
                    break
                time.sleep(2)
            if j.get("status") == "error":
                raise RuntimeError(j.get("error") or "The chat model failed.")
            return story.clean(j.get("text") or "")

        if more is not None:
            _continue_story(s, write, args, notes, more)
            return
        if s.get("rewrite"):
            _rewrite_story(s, write, args, notes, s.pop("rewrite"))
            return

        beats = None
        own_plan = bool(s.get("own_plan"))
        if own_plan:
            beats = story.plot_parts(s["plot"])  # the reader's own parts, as written
            s["outline"] = beats
        elif s["parts"] > 1 and not s["cancel"]:
            s.update(status="writing", progress="planning the story")
            beats = story.parse_outline(write(story.outline_messages(*args, s["parts"], notes), 500, None),
                                        s["parts"])
            s["outline"] = beats
        done, cut = "", False
        size = round(s["words"] / s["parts"])
        for part in range(1, s["parts"] + 1):
            if s["cancel"]:
                break
            if B.state != "ready":
                raise RuntimeError("The GPU session stopped.")
            s.update(status="writing", part=part, progress=f"writing part {part} of {s['parts']}")
            piece = write(story.messages(*args, part, s["parts"], done, beats, notes, own_plan), int(size * 1.7) + 300,
                          done)
            kept = story.whole_sentences(piece)
            cut = not story.ends_cleanly(piece)  # stopped mid-sentence by the token limit
            done = (done + "\n\n" + kept).strip()
            s["text"] = done
        if not s["cancel"] and done and cut:
            s["progress"] = "writing the ending"
            piece = write(story.finish_messages(*args, done, notes), 450, done)
            glue = "\n\n" if story.ends_cleanly(done) else " "  # a sentence left open goes on
            done = (done + glue + story.whole_sentences(piece)).strip()
            s["text"] = done
        s.update(status="cancelled" if s["cancel"] else "done", progress="")
        event("info", "chat", f"Story {'cancelled' if s['cancel'] else 'finished'}: "
                              f"{len(s['text'].split())} words")
    except Exception as e:
        traceback.print_exc()
        s.update(status="error", progress="", error=str(e)[:300])
        event("error", "chat", f"Story failed: {e}")
    finally:
        turn.close()
        _save_stories()


def _continue_story(s, write, args, notes, more):
    """Goes on from where the text stops (mid-sentence too), then closes the story if the piece was cut off."""
    base = (s.get("text") or "").rstrip()
    glue = "\n\n" if story.ends_cleanly(base) else " "  # a sentence left open goes on
    s.update(status="writing", progress="writing the continuation")
    piece = write(story.continue_messages(*args, base, more["words"], notes, more["notes"]),
                  int(more["words"] * 1.7) + 300, base, glue)
    done = (base + glue + story.whole_sentences(piece)).strip() if piece else base
    s["text"] = done
    if not s["cancel"] and piece and not story.ends_cleanly(piece):
        s["progress"] = "writing the ending"
        glue = "\n\n" if story.ends_cleanly(done) else " "
        piece = write(story.finish_messages(*args, done, notes), 450, done, glue)
        done = (done + glue + story.whole_sentences(piece)).strip() if piece else done
        s["text"] = done
    s.update(status="cancelled" if s["cancel"] else "done", progress="")
    event("info", "chat", f"Story {'continuation cancelled' if s['cancel'] else 'continued'}: "
                          f"{len(s['text'].split())} words")


def _rewrite_story(s, write, args, notes, src):
    """Writes the original again section by section; the new text grows live."""
    chat = src.get("kind") == "chat"  # a roleplay turned into a story, else a rewrite of a story
    chunks = story.rewrite_chunks(src["text"], 900 if chat else 700)
    s["parts"] = len(chunks)
    done = ""
    for i, chunk in enumerate(chunks, 1):
        if s["cancel"]:
            break
        if B.state != "ready":
            raise RuntimeError("The GPU session stopped.")
        s.update(status="writing", part=i, progress=f"{'writing' if chat else 'rewriting'} part {i} of {len(chunks)}")
        size = len(chunk.split())
        msgs = (story.chat_story_messages(*args, chunk, i, len(chunks), done, notes, src["notes"], src.get("user", "You"))
                if chat else story.rewrite_messages(*args, chunk, i, len(chunks), done, notes, src["notes"]))
        piece = write(msgs, int(size * 2.0) + 300, done)
        done = (done + "\n\n" + story.whole_sentences(piece)).strip()
        s["text"] = done
    s.update(status="cancelled" if s["cancel"] else "done", progress="")
    what = "Chat story" if chat else "Story rewrite"
    event("info", "chat", f"{what} {'cancelled' if s['cancel'] else 'finished'}: {len(s['text'].split())} words")


@app.get("/api/jobs", dependencies=[Depends(auth)])
def jobs_list():
    """Image and video jobs of the last hour, newest first: id, kind, status, progress, prompt, images, error."""
    out = [{"id": k, **{f: v for f, v in j.items() if f not in ("sent",)}}
           for k, j in sorted(B.jobs.items(), key=lambda kv: kv[1]["created"], reverse=True)]
    return {"jobs": out}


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
    B.last_activity = time.time()
    B.remote["status"] = f"loading model {body['model']}"
    background(lambda: send_to_vm("POST", "/load", {"model": body["model"]}, "Loading the model"),
               f"Loading {body['model']}")
    return {"ok": True}


@app.post("/api/downloads", dependencies=[Depends(auth)])
def start_downloads(body: dict = Body(...)):
    """{items: [{kind: models|loras, name}]}: put them on the GPU VM's disk now, without loading them, so a
    later generate starts at once. Follow them in /api/state's downloads ("kind/name" -> state) and on_disk."""
    _need_gpu()
    items = [{"kind": i.get("kind"), "name": i.get("name")} for i in body.get("items") or []
             if i.get("kind") in ("models", "loras") and i.get("name")]
    if not items:
        raise HTTPException(400, "Choose at least one model or LoRA.")
    B.last_activity = time.time()
    downloads = B.remote.setdefault("downloads", {})
    for i in items:  # shown at once; the link's next copy from the VM replaces it
        downloads.setdefault(f"{i['kind']}/{i['name']}", {"state": "queued"})
    background(lambda: send_to_vm("POST", "/prefetch", {"items": items}, "Starting the downloads"),
               "Starting the downloads")
    return {"queued": len(items)}


@app.post("/api/downloads/cancel", dependencies=[Depends(auth)])
def cancel_downloads():
    _need_gpu()
    background(lambda: send_to_vm("POST", "/prefetch/cancel", {}, "Cancelling the downloads"),
               "Cancelling the downloads")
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
                    "training": name == TRAIN_SESSION,
                    # exec/status/download only work by name, so only sessions this server created can be joined
                    "joinable": name is not None and name != TRAIN_SESSION and
                    (info.get("hardware") or "CPU").upper() != "CPU",
                    # started outside this server (the Colab website): it can be adopted, then used like our own
                    "adoptable": name is None and (info.get("hardware") or "CPU").upper() != "CPU"})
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
    if match.get("adoptable"):
        return _adopt(match)
    if not match["joinable"]:
        raise HTTPException(400, "This session can't be joined: it was started outside this server "
                                 "(only listing and deleting work for it), or it has no GPU.")
    use_session(match["name"])
    hw = (match["hardware"] or "GPU").upper()
    if hw == "A100" and "high" in (match.get("shape") or "").lower():
        hw = "A100-80"
    B.start(hw, join=True)
    return B.snapshot()


def _adopt(match):
    """Use a GPU session started outside this server (on the Colab website): add it to the Colab CLI's list under
    ImageGen's name, then start as usual on it (the image server is uploaded and loaded, no new VM)."""
    ours = [s for s in list_sessions() if s["name"] == DEFAULT_SESSION and s["endpoint"] != match["endpoint"]]
    if ours:
        raise HTTPException(409, f"ImageGen already has a session ({ours[0]['hardware'] or '?'}): "
                                 "reconnect to it, or delete it first.")
    hw = (match["hardware"] or "GPU").upper()
    if hw == "A100" and "high" in (match.get("shape") or "").lower():
        hw = "A100-80"
    try:
        imggen.adopt_session(match["endpoint"], DEFAULT_SESSION, match["hardware"])
    except Exception as e:
        raise HTTPException(502, str(e))
    use_session(DEFAULT_SESSION)
    event("info", "session", f"Adopted the Colab session {match['endpoint']} ({hw}) started outside ImageGen")
    B.start(hw)  # the session is now listed under our name, so no new one is made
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
    cfg = _llm_cfg()
    llms = cfg.get("llms", {})
    out = []
    for name, m in llms.items():
        st = (states.get(name) or {}) if B.state == "ready" else {}
        # exclusive: on this GPU, with what is loaded now, it needs the whole GPU (pictures wait while it runs)
        out.append({"name": name, "role": m.get("role", "chat"), "title": m.get("title", ""),
                    "exclusive": _needs_whole_gpu(name, states, cfg=cfg), "size_gb": m.get("size_gb"),
                    "state": st.get("state", "off"), "progress": st.get("progress") or "",
                    "error": st.get("error"), "downloaded": name in (vm.get("on_disk") or [])})
    return out


def _need_gpu():
    if B.state != "ready":
        raise HTTPException(409, "Start the GPU session first (GPU tab).")


def _llm_mark(name, state, progress=""):
    """Show the change at once; the link's next copy from the VM replaces it."""
    models = B.remote.setdefault("llm", {}).setdefault("models", {})
    models[name] = {**(models.get(name) or {}), "state": state, "progress": progress, "error": None}


@app.get("/api/llm", dependencies=[Depends(auth)])
def llm_list():
    """Chat models: name, role (chat | prompt), title, exclusive (needs the whole GPU), size_gb, state
    (off | starting | downloading | loading | ready | error), progress, error."""
    return {"models": llm_view() if B.state == "ready" else llm_view({})}


def _llm_known(name):
    if name not in {m["name"] for m in llm_view({})}:
        raise HTTPException(400, f"Unknown chat model '{name}'.")


@app.post("/api/llm/start", dependencies=[Depends(auth)])
def llm_start(body: dict = Body(...)):
    """{model} Download (first time in a session) and load a chat model. An exclusive one frees the GPU first.
    Returns at once; follow the progress in GET /api/llm (or /api/state's llms)."""
    _need_gpu()
    name = body["model"]
    _llm_known(name)
    _start_llm(name)
    return {"models": llm_view()}


def start_agent_model():
    """After a start with "Start with: Agent": download (first time) and load the chat model the agent last used."""
    try:
        last = max(AGENT_CHATS.list(), key=lambda c: c.get("updated") or 0, default=None)
        name = _agent_model((last or {}).get("model"))
        if name:
            event("info", "chat", f"Start with Agent: loading {name}, no picture model")
            _start_llm(name)
    except Exception as e:
        event("error", "chat", f"The agent model did not start: {e}")


@app.post("/api/model/unload", dependencies=[Depends(auth)])
def unload_image_model():
    """Frees the GPU of the picture model (for the agent or a chat model); the next picture loads it again."""
    _need_gpu()

    def go():
        with TURNS.use("pictures"):
            r = send_to_vm("POST", "/unload", {}, "Unloading the picture model")
            if r.get("detail"):
                raise RuntimeError(r["detail"])
            B.remote["model"] = None
    background(go, "Unloading the picture model")
    event("info", "job", "Unloading the picture model")
    return B.snapshot()


def _start_llm(name):
    _llm_mark(name, "starting", "waiting for the GPU" if TURNS.busy("pictures" if _is_big(name) else "chat") else "")
    B.last_activity = time.time()

    def go():
        # Waits its turn: a big chat model starts once the pictures are done (and frees the GPU of the image
        # model); Prompt AI starts once a story or chat on a big chat model is done (and that one is stopped).
        try:
            big = _is_big(name)
            with TURNS.use("chat" if big else "pictures"):
                if big:
                    _load_chat_model(name)
                else:
                    _unload_chat_model()
                    r = send_to_vm("POST", "/llm/start", {"name": name}, "Starting the chat model")
                    if r.get("state") == "error" or r.get("detail"):
                        raise RuntimeError(r.get("error") or r.get("detail"))
        except Exception as e:
            _llm_mark(name, "error")
            event("error", "chat", f"{name} did not start: {e}")
    background(go, f"Starting {name}")
    event("info", "chat", f"Starting chat model {name}")


@app.post("/api/llm/download", dependencies=[Depends(auth)])
def llm_download(body: dict = Body(...)):
    """{model} Puts a chat model on the GPU's disk without loading it, so a later start is quick."""
    _need_gpu()
    name = body["model"]
    _llm_known(name)
    _llm_mark(name, "downloading", "starting the download")
    B.last_activity = time.time()

    def go():
        r = send_to_vm("POST", "/llm/pull", {"name": name}, "Downloading the chat model")
        if r.get("state") == "error" or r.get("detail"):
            _llm_mark(name, "error")
            event("error", "chat", f"{name} did not download: {r.get('error') or r.get('detail')}")
    background(go, f"Downloading {name}")
    event("info", "gpu", f"Downloading chat model {name}")
    return {"models": llm_view()}


def _model_row(name, title, size_gb, state, progress="", error=None, downloaded=False, **extra):
    return {"name": name, "title": title or "", "size_gb": size_gb, "state": state, "progress": progress or "",
            "error": error, "downloaded": bool(downloaded), **extra}


@app.get("/api/models/overview", dependencies=[Depends(auth)])
def models_overview():
    """Every model by what it is for, in this order: agent (and Prompt AI), chat (role play and stories), video,
    images. state: off | queued | downloading | starting | loading | ready | error; downloaded: on the GPU's disk.
    The apps' Models screen shows these with Download, Start and Stop (POST /api/models/action)."""
    ready = B.state == "ready"
    llms = llm_view() if ready else llm_view({})
    remote = B.remote if ready else {}
    disk, dls = set(remote.get("on_disk") or []), remote.get("downloads") or {}
    loaded, status = remote.get("model"), str(remote.get("status") or "")
    groups = {"agent": [], "chat": [], "video": [], "image": []}
    for m in llms:
        st = m["state"] if m["state"] in ("off", "starting", "downloading", "loading", "ready", "error") else "loading"
        groups["agent" if m["role"] == "prompt" else "chat"].append(_model_row(
            m["name"], m["title"], m["size_gb"], st, m["progress"], m["error"], m.get("downloaded") or st == "ready",
            kind="llm", exclusive=m["exclusive"]))
    for c in CATALOG.listing()["models"]:
        name, key = c["name"], f"models/{c['name']}"
        d = dls.get(key) or {}
        if loaded == name:
            st, prog = "ready", ""
        elif status.startswith("loading") and name in status:
            st, prog = "loading", status
        elif d.get("state") in ("queued", "downloading"):
            st = d["state"]
            prog = f"downloading {d.get('done_mb') or 0} of {d['total_mb']} MB" if d.get("total_mb") else "downloading"
        elif d.get("state") == "error":
            st, prog = "error", ""
        else:
            st, prog = "off", ""
        groups["video" if CATALOG.is_video_model(name) else "image"].append(_model_row(
            name, c.get("title"), round(c["size_mb"] / 1024, 1) if c.get("size_mb") else None, st, prog,
            d.get("error") if st == "error" else None, key in disk or loaded == name,
            kind="picture", category=c.get("category") or "", arch=c.get("arch") or ""))
    rank = {"ready": 0, "loading": 1, "starting": 1, "downloading": 2, "queued": 2, "error": 3}
    for k in ("video", "image"):  # loaded first, then on the disk, then the rest by name
        groups[k].sort(key=lambda r: (rank.get(r["state"], 4 if r["downloaded"] else 5), r["name"]))
    return {"gpu": B.state, "groups": [{"id": k, "title": t, "models": groups[k]} for k, t in (
        ("agent", "Agent & Prompt AI"), ("chat", "Chat, role play & stories"), ("video", "Video"), ("image", "Images"))]}


@app.post("/api/models/action", dependencies=[Depends(auth)])
def models_action(body: dict = Body(...)):
    """{kind: llm | picture, name, action: download | start | stop} -> the new overview."""
    kind, name, action = body.get("kind"), str(body.get("name") or ""), body.get("action")
    if action not in ("download", "start", "stop"):
        raise HTTPException(400, "action is download, start or stop.")
    _need_gpu()
    if kind == "llm":
        {"download": llm_download, "start": llm_start, "stop": llm_stop}[action]({"model": name})
    elif kind == "picture":
        if not any(m["name"] == name for m in CATALOG.listing()["models"]):
            raise HTTPException(400, f"Unknown model '{name}'.")
        if action == "download":
            start_downloads({"items": [{"kind": "models", "name": name}]})
        elif action == "start":
            load_model({"model": name})
        elif B.remote.get("model") == name:
            unload_image_model()
    else:
        raise HTTPException(400, "kind is llm or picture.")
    return models_overview()


@app.get("/api/llm/manage", dependencies=[Depends(auth)])
def llm_manage_list():
    """Every chat model, also removed ones: {models: [{name, role, title, size_gb, source, removed}]}."""
    ed = _llm_edits()
    return {"models": [{"name": n, "role": m.get("role", "chat"), "title": m.get("title", ""),
                        "size_gb": m.get("size_gb"), "source": m.get("source", ""), "removed": n in ed["hidden"]}
                       for n, m in _llm_cfg(all_models=True)["llms"].items()]}


@app.put("/api/llm/manage/{name}", dependencies=[Depends(auth)])
def llm_manage_edit(name: str, body: dict = Body(...)):
    """{title?: text shown for it ("" = the original), removed?: true (left out of every list and never started)
    | false (back)}. The last model of a role can't be removed; a removed model that is on the GPU is stopped."""
    all_llms = _llm_cfg(all_models=True)["llms"]
    if name not in all_llms:
        raise HTTPException(404, f"No chat model {name}.")
    ed = _llm_edits()
    if "title" in body:
        t = str(body.get("title") or "").strip()[:200]
        if t:
            ed["titles"][name] = t
        else:
            ed["titles"].pop(name, None)
    if "removed" in body:
        if body["removed"]:
            role = all_llms[name].get("role", "chat")
            left = [n for n, m in all_llms.items() if m.get("role", "chat") == role and n != name and n not in ed["hidden"]]
            if not left:
                raise HTTPException(400, f"{name} is the last {role} model: it can't be removed.")
            if name not in ed["hidden"]:
                ed["hidden"].append(name)
            st = ((B.remote.get("llm") or {}).get("models") or {}).get(name) or {}
            if B.state == "ready" and st.get("state") in ON_GPU:
                background(lambda: _stop_llm(name), f"Stopping {name} (removed)")
        else:
            ed["hidden"] = [n for n in ed["hidden"] if n != name]
    LLM_EDITS_FILE.parent.mkdir(parents=True, exist_ok=True)
    LLM_EDITS_FILE.write_text(json.dumps(ed, indent=1))
    event("info", "catalog", f"Chat model {name}: " + ("removed" if body.get("removed") else
                                                       "back in the lists" if "removed" in body else "edited"))
    return llm_manage_list()


@app.post("/api/llm/stop", dependencies=[Depends(auth)])
def llm_stop(body: dict = Body(...)):
    """{model} Unload a chat model from the GPU. Returns at once."""
    _need_gpu()
    name = body["model"]
    _llm_known(name)
    _llm_mark(name, "starting", "stopping")
    background(lambda: send_to_vm("POST", "/llm/stop", {"name": name}, "Stopping the chat model"), f"Stopping {name}")
    event("info", "chat", f"Stopping chat model {name}")
    return {"models": llm_view()}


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


# ------------------------------------------------------------ the link to the GPU VM
VM_VERSION = int(re.search(r"^SERVER_VERSION = (\d+)", (Path(__file__).resolve().parent.parent / "remote" /
                                                        "server.py").read_text(), re.M)[1])


def patient(fn, what, tries=6):
    """fn(), tried again on any failure (Colab calls fail now and then), waiting a little longer each time."""
    for i in range(tries):
        try:
            return fn()
        except Exception as e:
            if i == tries - 1:
                raise
            print(f"[link] {what}: {e}. Trying again.", flush=True)
            time.sleep(3 * (i + 1))


def background(fn, what):
    """Run an action for the app without keeping it waiting on Colab; a failure shows in the events."""
    def run():
        try:
            fn()
        except Exception as e:
            traceback.print_exc()
            event("error", "job", f"{what} failed: {e}")
    threading.Thread(target=run, daemon=True).start()


def gpu_changes(old, new):
    """Events for what changed on the GPU between two status reports: the picture model, its LoRAs, chat models."""
    old, new = old or {}, new or {}
    if not old.get("status") or not new.get("status"):
        return
    if new.get("model") != old.get("model"):
        event("info", "gpu", f"Picture model loaded: {new['model']}" if new.get("model") else "Picture model unloaded")
    elif new.get("status", "").startswith("loading") and not old.get("status", "").startswith("loading"):
        event("info", "gpu", f"Picture model {new['status']}")
    a, b = set(old.get("loaded_loras") or []), set(new.get("loaded_loras") or [])
    if b - a:
        event("info", "gpu", "LoRAs loaded: " + ", ".join(sorted(b - a)))
    if a - b and not b - a:
        event("info", "gpu", "LoRAs unloaded: " + ", ".join(sorted(a - b)))
    om = ((old.get("llm") or {}).get("models")) or {}
    for n, m in (((new.get("llm") or {}).get("models")) or {}).items():
        st, was = (m or {}).get("state"), (om.get(n) or {}).get("state")
        if st != was and was and st in ("ready", "off", "error"):  # loading is told by "Starting chat model"
            text = "downloaded" if (st, was) == ("off", "downloading") else {"ready": "ready", "off": "stopped", "error": "failed"}[st]
            event("error" if st == "error" else "info", "gpu", f"Chat model {n} {text}")


def send_to_vm(method, path, body, what, give_up_after=240):
    """One request to the VM, sent again while Colab calls hang. Safe for jobs: they carry a client_id the
    VM uses to ignore a second copy. A 4xx answer is returned as {"detail": ...} and not sent again."""
    t0, wait = time.time(), 3
    while True:
        try:
            r = _vm_api(method, path, body, timeout=75)
            reason = str(r.get("reason") or "")
            if not r.get("offline"):
                return r
            if reason.startswith("HTTP Error 4"):
                return {"detail": reason}
            err = reason or "the image server is not responding"
        except Exception as e:
            err = str(e)
        if time.time() - t0 > give_up_after or B.state != "ready":
            raise RuntimeError(f"{what}: the GPU did not answer ({err}).")
        print(f"[link] {what}: {err}. Sending again in {wait} s.", flush=True)
        time.sleep(wait)
        wait = min(wait + 3, 10)


class VMLink:
    """One loop keeps a fresh copy of everything on the VM (status, image/video queue, chat replies, chat
    models) with one long-polled Colab call at a time: the VM answers when something changes, or after 15 s.
    Jobs and the app read this copy instead of each calling the VM, so a slow Colab link costs one call."""

    def __init__(self):
        self.cond = threading.Condition()
        self.snap, self.sig, self.ok_at, self.active_since = None, "", 0.0, time.time()
        self.warned, self.updating, self.last_update = False, False, 0.0

    def stale_for(self):
        return time.time() - max(self.ok_at, self.active_since)

    def view(self):
        return {"ok": self.stale_for() < 30, "seconds_since_answer": round(self.stale_for()),
                "updating": self.updating}

    def wait_change(self, timeout):
        with self.cond:
            self.cond.wait(timeout)

    def wait_ready(self, job, limit=300):
        """Before sending a job: wait until the link has a recent answer from the VM."""
        t0 = time.time()
        while self.stale_for() > 45 or self.snap is None:
            if B.state != "ready":
                raise RuntimeError("The GPU session is not running.")
            if time.time() - t0 > limit:
                raise RuntimeError("The GPU has not answered for 5 minutes (Colab). Try again, or restart it.")
            job["progress"] = "updating the GPU server" if self.updating else "waiting for the GPU to answer"
            self.wait_change(5)

    def follow(self, vm_job, key, job, on_update):
        """Wait for a job on the VM to end, calling on_update(job, snapshot) with every fresh copy."""
        sent, missing = time.time(), None
        while True:
            with self.cond:
                snap, ok_at = self.snap, self.ok_at
            j = ((snap or {}).get(key) or {}).get(vm_job)
            if j:
                missing = None
                on_update(j, snap)
                if j.get("status") in ("done", "error"):
                    return j
            elif ok_at > sent + 1:
                missing = missing or ok_at
                if ok_at - missing > 60:
                    raise RuntimeError("The GPU lost this job (did it restart?). Try again.")
            if B.state != "ready":
                raise RuntimeError("The GPU session stopped.")
            if self.stale_for() > 300:
                raise RuntimeError("Lost contact with the GPU for 5 minutes (Colab). Try again.")
            if self.stale_for() > 30:
                job["progress"] = "waiting for the GPU to answer (Colab is slow)"
            self.wait_change(10)

    def _failed(self, why):
        print(f"[link] no snapshot: {why}", flush=True)
        if self.stale_for() > 90 and not self.warned:
            self.warned = True
            event("warn", "colab", "The GPU has not answered for 90 s (Colab is slow). Jobs wait and continue "
                                   "when it answers.")

    def run(self):
        was_ready = False
        while True:
            if B.state != "ready":
                self.active_since = time.time()  # "no answer for N s" counts from when the session is ready
                if was_ready:
                    with self.cond:
                        self.snap, self.sig, self.ok_at = None, "", 0.0
                        self.cond.notify_all()
                was_ready = False
                time.sleep(2)
                continue
            if not was_ready:
                was_ready, self.active_since = True, time.time()
            try:
                s = _vm_api("GET", f"/snapshot?since={self.sig}&wait=15", timeout=80)
            except Exception as e:
                self._failed(e)
                time.sleep(3)
                continue
            if s.get("offline"):
                if "404" in str(s.get("reason")):
                    self.update_vm("has no snapshot")  # GPU server code from before this version
                else:
                    self._failed(s.get("reason"))
                time.sleep(3)
                continue
            with self.cond:
                self.snap, self.sig, self.ok_at = s, s.get("sig", ""), time.time()
                self.cond.notify_all()
            if self.warned:
                self.warned = False
                event("info", "colab", "The GPU answers again.")
            gpu_changes(B.remote, s["status"])
            real_gpu(s["status"].get("gpu"))
            B.remote = s["status"]
            if s["status"].get("server_version") != VM_VERSION:
                self.update_vm(f"version {s['status'].get('server_version')}")

    def update_vm(self, why):
        """Put this backend's server.py on a running VM and restart the server there (keeping its
        environment). Only while nothing runs; it reloads the image model, and Ollama keeps its models."""
        if self.updating or time.time() - self.last_update < 600:
            return
        busy = any(j.get("sent") and j["status"] not in ("done", "error") for j in B.jobs.values()) or \
            any(j.get("sent") and j["status"] not in ("done", "error") for j in CHAT_JOBS.values())
        st = B.remote.get("status") or ""
        if busy or st.startswith(("generating", "loading")) or _main_training():
            return  # (a training on the VM would be lost)
        self.updating, self.last_update = True, time.time()
        event("info", "session", f"Updating the GPU server code ({why}); the image model loads again (about 1 min).")
        try:
            import base64
            rdir = Path(__file__).resolve().parent.parent / "remote"
            src, trainer = (rdir / "server.py").read_bytes(), (rdir / "train_lora.py").read_bytes()
            code = UPDATE_VM_CODE.replace("@HOME@", imggen.REMOTE_HOME).replace(
                "@SRC@", base64.b64encode(src).decode()).replace(
                "@TRAIN@", base64.b64encode(trainer).decode()).replace(
                "@CFG@", base64.b64encode(json.dumps(imggen.CONFIG_PROVIDER(), indent=1).encode()).decode()).replace(
                "@MARK@", imggen.MARK)
            r = _orig_colab("exec", "-s", imggen.SESSION, *imggen.exec_extra(), capture=True, stdin=code,
                            timeout=150)
            if imggen.MARK not in (r.stdout or ""):
                raise RuntimeError((r.stderr or r.stdout or "no answer")[-300:])
        except Exception as e:
            event("warn", "session", f"Could not update the GPU server code: {e}")
        finally:
            self.updating = False


UPDATE_VM_CODE = r"""
import base64, json, os, signal, subprocess, time
home = "@HOME@"
open(home + "/server.py", "wb").write(base64.b64decode("@SRC@"))
open(home + "/train_lora.py", "wb").write(base64.b64decode("@TRAIN@"))
open(home + "/config.json", "wb").write(base64.b64decode("@CFG@"))  # new chat models and settings
pid = open(home + "/server.pid").read().strip() if os.path.exists(home + "/server.pid") else ""
if not pid or not os.path.exists("/proc/" + pid):
    pid = (subprocess.run(["pgrep", "-f", "python3 server.py"], capture_output=True, text=True).stdout.split()
           or [""])[0]
env = dict(os.environ)
if pid:
    env = dict(x.split("=", 1) for x in open("/proc/%s/environ" % pid, "rb").read().decode().split("\0") if "=" in x)
    os.kill(int(pid), signal.SIGTERM)
    for _ in range(30):
        if not os.path.exists("/proc/" + pid):
            break
        time.sleep(0.5)
    else:
        os.kill(int(pid), signal.SIGKILL)
p = subprocess.Popen(["python3", "server.py"], cwd=home, env=env, stdout=open(home + "/server.log", "a"),
                     stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, start_new_session=True)
print("@MARK@" + json.dumps({"restarted": p.pid}))
"""
LINK = VMLink()


def _run_chat(jid, name, messages, options, fmt, after=None):
    job = CHAT_JOBS[jid]
    turn = contextlib.ExitStack()
    try:
        note = lambda t: job.update(progress=t)  # noqa: E731
        big = _is_big(name)
        turn.enter_context(TURNS.use("chat" if big else "pictures", note=note))
        if big:
            _load_chat_model(name, note)
        else:
            _unload_chat_model(note)  # Prompt AI shares the GPU with pictures, not with a big chat model
        job["progress"] = ""
        LINK.wait_ready(job)
        r = send_to_vm("POST", "/llm/chat", {"name": name, "messages": messages, "options": options,
                                             "format": fmt, "client_id": jid}, "Sending the message")
        if "job" not in r:
            raise RuntimeError(r.get("detail") or "The GPU refused the message.")
        job["sent"] = True
        job["status"] = "running"

        def upd(j, snap):
            job["text"] = j.get("text") or ""
            job["progress"] = j.get("status", "")
            B.last_activity = time.time()
        j = LINK.follow(r["job"], "llm_jobs", job, on_update=upd)
        job["text"] = j.get("text") or job["text"]
        if j["status"] != "done":
            raise RuntimeError(j.get("error") or "The reply was lost (did the GPU restart?).")
        if after:
            job["result"] = after(job["text"])
        job["status"] = "done"
    except Exception as e:
        traceback.print_exc()
        job.update(status="error", error=str(e))
    finally:
        turn.close()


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
    return {k: v for k, v in j.items() if k not in ("created", "sent")}


@app.post("/api/promptai", dependencies=[Depends(auth)])
def prompt_ai(body: dict = Body(...)):
    """{idea, target: image|video, model?, mode?: sex|bdsm|hentai|pixg|gore|god} -> {job}. The finished job's result: {target, model, loras:
    [{name, weight}], prompt, negative_prompt, shape: portrait|landscape|square, seconds (video), notes}."""
    _need_gpu()
    target = "video" if body.get("target") == "video" else "image"
    llms = {m["name"]: m for m in llm_view()}
    name = prompt_model_for_gpu(body.get("model") or next((n for n, m in llms.items() if m["role"] == "prompt"), None))
    if name not in llms:
        raise HTTPException(400, "Unknown prompt model.")
    try:
        messages, schema, cands = promptai.build(str(body.get("idea") or ""), target, CATALOG.listing(),
                                                 CATALOG.listing().get("default_model"), str(body.get("mode") or "sex"))
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    if not str(body.get("idea") or "").strip():
        raise HTTPException(400, "Describe your idea first.")
    return _start_chat(name, messages, {"temperature": 0.7, "num_predict": 700}, schema,
                       after=lambda text: promptai.check(text, target, cands))


# Complex tab: plan up to 30 variations of an idea, then write each prompt with the longer guidance. The job
# runs on the server; GET /api/promptai/plan/{id} shows the prompts as they come.
PLAN_JOBS = {}


@app.post("/api/promptai/plan", dependencies=[Depends(auth)])
def prompt_plan(body: dict = Body(...)):
    """{idea, target: image|video, count: 1-30, model?: prompt model, mode?} -> the plan job:
    {id, status: planning|writing|done|error|cancelled, count, variations, items: [Prompt AI results + idea], error}."""
    _need_gpu()
    idea = str(body.get("idea") or "").strip()
    if not idea:
        raise HTTPException(400, "Describe your idea first.")
    target = "video" if body.get("target") == "video" else "image"
    mode = str(body.get("mode") or "sex")
    try:
        count = max(1, min(promptai.MAX_PLAN, int(body.get("count") or 1)))
    except (TypeError, ValueError):
        raise HTTPException(400, "count must be 1 to 30.")
    llms = {m["name"]: m for m in llm_view()}
    name = prompt_model_for_gpu(body.get("model") or next((n for n, m in llms.items() if m["role"] == "prompt"), None))
    if name not in llms:
        raise HTTPException(400, "Unknown prompt model.")
    pick = _plan_pick(body.get("pick"), target)
    try:  # refuses now, not halfway through
        promptai.candidates(_pick_idea(idea, pick), target, CATALOG.listing(), mode)
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    pid = uuid.uuid4().hex[:10]
    PLAN_JOBS[pid] = {"id": pid, "created": time.time(), "status": "planning", "idea": idea, "target": target,
                      "mode": mode, "count": count, "model": name, "pick": pick, "variations": [], "items": [], "errors": 0,
                      "progress": "", "error": None, "cancel": False}
    for old in sorted(PLAN_JOBS, key=lambda k: PLAN_JOBS[k]["created"])[:-10]:
        PLAN_JOBS.pop(old, None)
    B.last_activity = time.time()
    threading.Thread(target=_run_plan, args=(pid,), daemon=True).start()
    return _plan_view(PLAN_JOBS[pid])


def _plan_pick(pick, target):
    """Manual: {model, loras: [{name, weight, keywords?}]} the owner picked, checked; None: Prompt AI picks (auto)."""
    if not isinstance(pick, dict) or not pick.get("model"):
        return None
    _, sets = _wf_clean({"images": [{"prompt": "x", "model": pick.get("model"), "loras": pick.get("loras") or [],
                                     "kind": target}]})
    return {"model": sets[0]["model"], "loras": sets[0]["loras"]}


def _pick_idea(idea, pick):
    """The idea with the picked model and LoRAs named (and their keywords), so Prompt AI writes for them."""
    if not pick:
        return idea
    return _wf_ideas({"model": pick["model"], "loras": pick["loras"], "prompt": idea, "count": 1})[0]


def _plan_view(p):
    return {k: v for k, v in p.items() if k not in ("cancel",)}


@app.get("/api/promptai/plan/{pid}", dependencies=[Depends(auth)])
def prompt_plan_job(pid: str):
    p = PLAN_JOBS.get(pid)
    if not p:
        raise HTTPException(404, "Unknown plan.")
    return _plan_view(p)


@app.post("/api/promptai/plan/{pid}/cancel", dependencies=[Depends(auth)])
def prompt_plan_cancel(pid: str):
    p = PLAN_JOBS.get(pid)
    if not p:
        raise HTTPException(404, "Unknown plan.")
    p["cancel"] = True
    return _plan_view(p)


def _chat_result(name, messages, options, schema, after, what):
    cj = _start_chat(name, messages, options, schema, after=after)["job"]
    j = _wait(lambda: CHAT_JOBS.get(cj), lambda j: j["status"] in ("done", "error"), 20 * 60)
    if j["status"] == "error":
        raise promptai.PromptAIError(j.get("error") or f"{what} failed")
    return j["result"]


def _run_plan(pid):
    p = PLAN_JOBS[pid]
    idea, target, mode, count = p["idea"], p["target"], p["mode"], p["count"]
    try:
        if count == 1:
            p["variations"] = [idea]
        else:
            p["progress"] = f"planning {count} variations"
            messages, schema = promptai.plan_messages(idea, count, target, mode)
            p["variations"] = _chat_result(
                p["model"], messages, {"temperature": 0.9, "num_predict": 120 + 70 * count}, schema,
                lambda text: promptai.check_plan(text, count, mode, idea), "Planning")
        p["status"] = "writing"
        for i, v in enumerate(p["variations"]):
            if p["cancel"]:
                break
            p["progress"] = f"writing prompt {i + 1} of {len(p['variations'])}"
            try:
                pick = p.get("pick")
                messages, schema, cands = promptai.build(_pick_idea(v, pick), target, CATALOG.listing(),
                                                         CATALOG.listing().get("default_model"), mode, expert=True)
                res = _chat_result(p["model"], messages, {"temperature": 0.7, "num_predict": 800}, schema,
                                   lambda text, c=cands: promptai.check(text, target, c), "Prompt AI")
                if pick:  # manual: exactly the owner's model and LoRAs
                    res = _forced(res, {**pick, "shape": None})
                p["items"].append({**res, "idea": v})
            except (promptai.PromptAIError, RuntimeError) as e:
                p["errors"] += 1
                p["error"] = str(e)[:300]
        p["status"] = "cancelled" if p["cancel"] else "done" if p["items"] else "error"
        if p["status"] == "error" and not p["error"]:
            p["error"] = "No prompt came back: try again."
    except Exception as e:
        if not isinstance(e, promptai.PromptAIError):
            traceback.print_exc()
        p.update(status="error", error=str(e)[:300])
    p["progress"] = ""


@app.post("/api/promptai/story", dependencies=[Depends(auth)])
def prompt_story(body: dict = Body(...)):
    """{text: what the reader wants, in their words, parts?: 0 (the AI decides) or 2-12, model?: prompt model}
    -> {job}. The finished job's result: {title, women, men, plot (numbered parts), notes, length} for the
    Story tab."""
    _need_gpu()
    text = str(body.get("text") or "").strip()
    if not text:
        raise HTTPException(400, "Write what the story should be about first.")
    try:
        story.check("", "", text)  # the same rules as for a story
        parts = int(body.get("parts") or 0)
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    except (TypeError, ValueError):
        raise HTTPException(400, "parts must be a number.")
    llms = {m["name"]: m for m in llm_view()}
    name = prompt_model_for_gpu(body.get("model") or next((n for n, m in llms.items() if m["role"] == "prompt"), None))
    if name not in llms:
        raise HTTPException(400, "Unknown prompt model.")
    messages, schema = promptai.story_messages(text[:6000], parts)
    return _start_chat(name, messages, {"temperature": 0.8, "num_predict": 1800}, schema,
                       after=lambda t: promptai.check_story(t, story.check))


# ------------------------------------------------------------ workflow
# A list of stories and picture sets that runs on the server one after the other: first each story idea
# (Prompt AI plans it, the chat model writes it), then each picture set (Prompt AI writes that many different
# prompts with the model and LoRAs the reader picked, the pictures go into the set's album). It can start the
# GPU first and stop it at the end. The draft (the lists being written) is shared by the web app and the phone.
WORKFLOWS_FILE = DATA / "workflows.json"
WORKFLOW_DRAFT = DATA / "workflow_draft.json"
WF_SAVED = jsonstore.JsonList(DATA / "workflows_saved.json")  # named lists to load again
WF_SHAPES = ("portrait", "landscape", "square")
WF_LOCK = threading.Lock()
WF_TURN = threading.Lock()  # one run at a time: a run started while another goes on waits its turn ("queued")
WF_ACTIVE = ("running", "queued", "scheduled")


def _load_workflows():
    try:
        out = json.loads(WORKFLOWS_FILE.read_text())
    except Exception:
        return {}
    for w in out.values():
        w["cancel"] = False
        if w["status"] == "running":  # cut off by a restart
            w.update(status="error", error="The server restarted during the workflow.", step="")
    return out


WORKFLOWS = _load_workflows()


def _save_workflows():
    with WF_LOCK:
        WORKFLOWS_FILE.parent.mkdir(parents=True, exist_ok=True)
        tmp = WORKFLOWS_FILE.with_suffix(".tmp")
        tmp.write_text(json.dumps({k: _wf_view(w) for k, w in WORKFLOWS.items()}))
        tmp.replace(WORKFLOWS_FILE)


def lora_keywords(lora, wanted):
    """The keywords the owner picked for a LoRA, kept only when they are among its own keywords (catalog spelling)."""
    own = {str(w).strip().lower(): str(w).strip() for w in lora.get("trigger_words") or [] if str(w).strip()}
    if isinstance(wanted, str):
        wanted = wanted.split(",")
    out = []
    for w in wanted or []:
        k = own.get(str(w).strip().lower())
        if k and k not in out:
            out.append(k)
    return out[:10]


def _wf_clean(body):
    """{stories: [text], images: [{album, model, loras: [{name, weight}], count, shape?, prompt}], ...} checked."""
    stories = [str(t).strip()[:6000] for t in (body.get("stories") or []) if str(t).strip()][:30]
    listing = CATALOG.listing()
    models = {m["name"] for m in listing["models"] if not CATALOG.is_video_model(m["name"])}
    vmodels = {m["name"] for m in listing["models"] if CATALOG.is_video_model(m["name"])}
    lmap = {l["name"]: l for l in listing["loras"]}
    images = []
    for n, x in enumerate((body.get("images") or [])[:50], 1):
        x = x or {}
        album = " ".join(str(x.get("album") or "").split())[:80]
        exact = bool(x.get("exact"))  # a finished prompt (Prompt AI → Complex): made as it is, not rewritten
        prompt = str(x.get("prompt") or "").strip()[:4000 if exact else 2000]
        model = str(x.get("model") or "")
        if not prompt:  # no album: the pictures stay out of albums until the owner sorts them
            raise HTTPException(400, f"Picture set {n}: give it a description.")
        video = x.get("kind") == "video"
        if model not in (vmodels if video else models):
            raise HTTPException(400, f"Set {n}: pick {'a video' if video else 'an image'} model.")
        loras = []
        for l in (x.get("loras") or [])[:4]:
            name = str((l or {}).get("name") or "")
            if name not in lmap:
                raise HTTPException(400, f"Picture set {n}: unknown LoRA {name}.")
            try:
                w = round(max(0.2, min(1.2, float(l.get("weight", lmap[name].get("default_weight", 0.8))))), 2)
            except (TypeError, ValueError):
                w = 0.8
            kw = lora_keywords(lmap[name], l.get("keywords"))
            loras.append({"name": name, "weight": w, **({"keywords": kw} if kw else {})})
        try:
            count = max(1, min(50, int(x.get("count") or 1)))
            seconds = max(2, min(5, int(x.get("seconds") or 3)))
        except (TypeError, ValueError):
            raise HTTPException(400, f"Set {n}: the number must be 1 to 50 (clips: 2 to 5 seconds).")
        shape = x.get("shape") if x.get("shape") in WF_SHAPES else "portrait"
        images.append({"album": album, "model": model, "loras": loras, "count": count, "shape": shape,
                       "prompt": prompt, "kind": "video" if video else "image", "seconds": seconds if video else None,
                       **({"exact": True, "negative": str(x.get("negative") or "").strip()[:2000]} if exact else {})})
    return stories, images


def _wf_ideas(it):
    """The picture set as Multi ideas: naming the model and LoRAs makes Prompt AI use them."""
    names = " and ".join([it["model"]] + [l["name"] for l in it["loras"]])
    n = it["count"]
    what = "clip" if it.get("kind") == "video" else "picture"
    safe = "fully clothed, non-sexual: " if it.get("real_person") else ""  # the agent's real-person rule
    kws = [w for l in it["loras"] for w in l.get("keywords") or []]
    use = f" (write these LoRA keywords in the prompt exactly: {', '.join(kws)})" if kws else ""
    return [f"With {names}: {safe}{it['prompt']}{use}" + (f" ({what} {k} of {n}: a different pose, angle and moment "
                                                     f"from the others)" if n > 1 else "") for k in range(1, n + 1)]


def _wf_draft_clean(body):
    return {"stories": str(body.get("stories") or "")[:200000],
            "images": [x for x in list(body.get("images") or [])[:50] if isinstance(x, dict)],
            "stories_on": bool(body.get("stories_on", True)), "images_on": bool(body.get("images_on", True)),
            "auto_gpu": bool(body.get("auto_gpu", True)), "story_cover": bool(body.get("story_cover", False)),
            "story_pictures": bool(body.get("story_pictures", False)), "updated": time.time()}


@app.get("/api/workflow/saved", dependencies=[Depends(auth)])
def saved_workflows():
    """Named Workflow lists, newest first: {saved: [{id, name, updated, draft}]}."""
    return {"saved": sorted(WF_SAVED.list(), key=lambda x: -x.get("updated", 0))}


@app.post("/api/workflow/saved", dependencies=[Depends(auth)])
def save_workflow(body: dict = Body(...)):
    """{id?, name, draft} -> the saved list (with its id: replaces it; a name already used replaces that one)."""
    name = " ".join(str(body.get("name") or "").split())[:80]
    if not name:
        raise HTTPException(400, "Give the workflow a name.")
    iid = body.get("id") or next((x["id"] for x in WF_SAVED.list() if x["name"].lower() == name.lower()), None)
    return WF_SAVED.upsert({"id": iid, "name": name, "updated": time.time(),
                            "draft": _wf_draft_clean(body.get("draft") or {})})


@app.delete("/api/workflow/saved/{iid}", dependencies=[Depends(auth)])
def delete_saved_workflow(iid: str):
    if not WF_SAVED.delete(iid):
        raise HTTPException(404, "Unknown saved workflow.")
    return {"ok": True}


@app.get("/api/workflow/draft", dependencies=[Depends(auth)])
def workflow_draft():
    try:
        return json.loads(WORKFLOW_DRAFT.read_text())
    except Exception:
        return _wf_draft_clean({})


@app.put("/api/workflow/draft", dependencies=[Depends(auth)])
@app.post("/api/workflow/draft", dependencies=[Depends(auth)])  # Android
def save_workflow_draft(body: dict = Body(...)):
    """The Workflow tab's lists as they are being written, so the web app and the phone show the same."""
    d = _wf_draft_clean(body)
    WORKFLOW_DRAFT.parent.mkdir(parents=True, exist_ok=True)
    tmp = WORKFLOW_DRAFT.with_suffix(".tmp")
    tmp.write_text(json.dumps(d))
    tmp.replace(WORKFLOW_DRAFT)
    return d


@app.post("/api/workflow/draft/sets", dependencies=[Depends(auth)])
def add_workflow_sets(body: dict = Body(...)):
    """{sets: [picture or clip sets, as in a workflow]} -> {added, draft}: put at the end of the Workflow tab's list
    (Prompt AI → Complex: each result the owner liked becomes its own set)."""
    _, sets = _wf_clean({"images": body.get("sets") or []})
    if not sets:
        raise HTTPException(400, "Nothing to add.")
    d = workflow_draft()
    if len(d.get("images") or []) + len(sets) > 50:
        raise HTTPException(400, "The Workflow list holds 50 sets: make or remove some first.")
    d["images"] = list(d.get("images") or []) + sets
    return {"added": len(sets), "draft": save_workflow_draft(d)}


def _wf_view(w):
    return {k: v for k, v in w.items() if k != "cancel"}


@app.post("/api/workflow", dependencies=[Depends(auth)])
def start_workflow(body: dict = Body(...)):
    return _start_workflow(body)


def _start_workflow(body, source=None, paused=False):
    """{stories: [idea, ...], images: [picture sets], auto_gpu?: start the GPU if it is off and stop it at the end,
    gpu?: T4|L4|..., mode?, length?: short|medium|long, story_model?, prompt_model?} -> the workflow.
    Follow it with GET /api/workflow; POST /api/workflow/{id}/cancel stops it after the step it is on."""
    stories, images = _wf_clean(body)
    if not stories and not images:
        raise HTTPException(400, "Add a story idea or a picture set first.")
    if source == "agent":  # the agent's rules: real people only clothed, and no stories about them
        try:
            for t in stories:
                agent.check_story(t)
            for it in images:
                it["real_person"] = agent.check_set(it["prompt"] + " " + it["album"], [l["name"] for l in it["loras"]])
        except promptai.PromptAIError as e:
            raise HTTPException(400, str(e))
    mode = str(body.get("mode") or "god")
    try:
        for t in stories:
            story.check("", "", t)
        for it in images:
            promptai.candidates(_wf_ideas(it)[0], it["kind"], CATALOG.listing(), mode)
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    auto = bool(body.get("auto_gpu", True))
    at = None
    if body.get("at"):
        try:
            at = float(body["at"])
        except (TypeError, ValueError):
            raise HTTPException(400, "at must be a time (seconds since 1970).")
        if at < time.time() - 60 or at > time.time() + 8 * 86400:
            raise HTTPException(400, "Pick a time within the next 7 days.")
        if not auto:
            raise HTTPException(400, "A run at a set time needs \"Start the GPU if needed\" on.")
    elif not auto and not paused:
        _need_gpu()
    gpu = str(body.get("gpu") or B.gpu or "L4").upper()
    wid = uuid.uuid4().hex[:10]
    w = WORKFLOWS[wid] = {
        "id": wid, "created": time.time(), "status": "paused" if paused else "scheduled" if at else "queued",
        "at": None if paused else at, "source": source, "queued_at": None if paused or at else time.time(),
        "step": "", "error": None, "cancel": False,
        "story_cover": bool(body.get("story_cover")), "story_pictures": bool(body.get("story_pictures")),
        "auto_gpu": auto, "gpu": gpu if gpu in GPUS else "L4", "mode": mode,
        "length": body.get("length") if body.get("length") in story.LENGTHS else "medium",
        "story_model": body.get("story_model"), "prompt_model": body.get("prompt_model"), "started_gpu": False,
        "stories": [{"text": t, "status": "waiting", "story_id": None, "title": None, "error": None, "extras": None}
                    for t in stories],
        "images": [dict(it, status="waiting", done=0, batch_id=None, album_id=None, error=None) for it in images],
    }
    if paused:  # a copy: it waits for Start
        w["step"] = "waiting for you to press Start"
        _save_workflows()
        event("info", "job", f"Workflow copied: {len(stories)} stories, {len(images)} sets (waits for Start)")
        return _wf_view(w)
    if not at:
        _wf_take_turn(w)
    for old in sorted(WORKFLOWS, key=lambda k: WORKFLOWS[k]["created"])[:-10]:
        if WORKFLOWS[old]["status"] not in WF_ACTIVE + ("paused",):
            WORKFLOWS.pop(old, None)
    _save_workflows()
    threading.Thread(target=_run_workflow, args=(wid,), daemon=True).start()
    event("info", "job", f"Workflow {'set for later' if at else w['status']}: {len(stories)} stories, {len(images)} sets")
    return _wf_view(w)


def _wf_take_turn(w):
    """A queued run starts when no other run is going and no run queued before it waits. True when it started."""
    with WF_TURN:
        if w["status"] != "queued":
            return w["status"] == "running"
        if any(x["status"] == "running" for x in WORKFLOWS.values()):
            return False
        first = min((x for x in WORKFLOWS.values() if x["status"] == "queued"), key=lambda x: x.get("queued_at") or x["created"])
        if first is not w:
            return False
        w["status"] = "running"
        w["step"] = ""
        return True


@app.get("/api/workflow", dependencies=[Depends(auth)])
def list_workflows():
    return {"workflows": [_wf_view(w) for w in sorted(WORKFLOWS.values(), key=lambda w: -w["created"])]}


@app.post("/api/workflow/{wid}/cancel", dependencies=[Depends(auth)])
def cancel_workflow(wid: str):
    w = WORKFLOWS.get(wid)
    if not w:
        raise HTTPException(404, "Unknown workflow.")
    w["cancel"] = True
    if w["status"] == "paused":
        w["status"] = "queued"  # cancelled just below, with its sets
    for s in STORIES.values():  # the story or picture set it is on stops too
        if s["id"] in {x["story_id"] for x in w["stories"]} and s["status"] in ("waiting", "starting", "writing"):
            s["cancel"] = True
    for x in w["images"]:
        if x["batch_id"] in BATCHES:
            BATCHES[x["batch_id"]]["cancel"] = True
    if w["status"] in ("scheduled", "queued"):
        w["status"] = "cancelled"
        for x in w["stories"] + w["images"]:
            x["status"] = "cancelled"
        _save_workflows()
    return _wf_view(w)


@app.post("/api/workflow/{wid}/pause", dependencies=[Depends(auth)])
def pause_workflow(wid: str):
    """A running run stops after the set it is on (that set finishes); a waiting run steps out of the queue.
    POST /start goes on with the sets not done, in the same place in the queue."""
    w = WORKFLOWS.get(wid)
    if not w:
        raise HTTPException(404, "Unknown workflow.")
    if w["status"] in ("queued", "scheduled"):
        w.update(status="paused", step="paused")
        _save_workflows()
    elif w["status"] == "running":
        w["pause"] = True
        w["step"] = (w.get("step") or "") + " · pausing after this set"
    else:
        raise HTTPException(409, "Only a running or waiting workflow can be paused.")
    return _wf_view(w)


@app.post("/api/workflow/{wid}/start", dependencies=[Depends(auth)])
def resume_workflow(wid: str):
    """Goes on with a paused run (its sets not done yet), or starts a run set for later now."""
    w = WORKFLOWS.get(wid)
    if not w:
        raise HTTPException(404, "Unknown workflow.")
    if w["status"] == "scheduled":
        w["at"] = time.time()
    elif w["status"] == "paused":
        w["pause"] = False
        if not any(x["status"] == "waiting" for x in w["stories"] + w["images"]):
            raise HTTPException(409, "Nothing is left to make in this workflow: use Rerun.")
        w.update(status="queued", step="", cancel=False, queued_at=w.get("queued_at") or time.time())
        _save_workflows()
        threading.Thread(target=_run_workflow, args=(wid,), daemon=True).start()
    elif w["status"] == "running" and w.get("pause"):
        w["pause"] = False  # changed its mind before the set ended
        w["step"] = (w.get("step") or "").replace(" · pausing after this set", "")
    else:
        raise HTTPException(409, "This workflow is not paused or set for later.")
    return _wf_view(w)


@app.post("/api/workflow/{wid}/copy", dependencies=[Depends(auth)])
def copy_workflow(wid: str):
    """The same stories and sets as a new run that waits (paused) until POST /start: change or delete its sets first."""
    return rerun_workflow(wid, paused=True)


@app.delete("/api/workflow/{wid}/sets/{n}", dependencies=[Depends(auth)])
def delete_workflow_set(wid: str, n: int):
    """Takes out a picture set that has not started yet."""
    w = WORKFLOWS.get(wid)
    if not w:
        raise HTTPException(404, "Unknown workflow.")
    if not 0 <= n < len(w["images"]):
        raise HTTPException(404, "Unknown set.")
    if w["images"][n]["status"] != "waiting" or w["status"] not in WF_ACTIVE + ("paused",):
        raise HTTPException(409, "Only a set that has not started yet can be deleted.")
    w["images"].pop(n)
    _save_workflows()
    return _wf_view(w)


@app.post("/api/workflow/{wid}/rerun", dependencies=[Depends(auth)])
def rerun_workflow(wid: str, paused: bool = False):
    """The same stories and sets again, as a new run (it waits its turn)."""
    w = WORKFLOWS.get(wid)
    if not w:
        raise HTTPException(404, "Unknown workflow.")
    keys = ("album", "model", "loras", "count", "shape", "prompt", "kind", "seconds")
    body = {"stories": [x["text"] for x in w["stories"]],
            "images": [{k: x.get(k) for k in keys} for x in w["images"]],
            **{k: w.get(k) for k in ("auto_gpu", "gpu", "mode", "length", "story_model", "prompt_model",
                                     "story_cover", "story_pictures")}}
    if not body["auto_gpu"] and B.state != "ready":
        body["auto_gpu"] = True
    return _start_workflow(body, source=w.get("source"), paused=paused)


@app.put("/api/workflow/{wid}/sets/{n}", dependencies=[Depends(auth)])
def edit_workflow_set(wid: str, n: int, body: dict = Body(...)):
    """{album, model, loras, count, shape, prompt, kind, seconds}: changes a picture set that has not started yet."""
    w = WORKFLOWS.get(wid)
    if not w:
        raise HTTPException(404, "Unknown workflow.")
    if not 0 <= n < len(w["images"]):
        raise HTTPException(404, "Unknown set.")
    x = w["images"][n]
    if x["status"] != "waiting" or w["status"] not in WF_ACTIVE + ("paused",):
        raise HTTPException(409, "Only a set that has not started yet can be changed.")
    old = {l["name"]: l.get("keywords") for l in x.get("loras") or [] if l.get("keywords")}
    for l in body.get("loras") or []:
        if isinstance(l, dict) and "keywords" not in l and l.get("name") in old:
            l["keywords"] = old[l["name"]]
    _, images = _wf_clean({"images": [body]})
    it = images[0]
    if w.get("source") == "agent":
        try:
            it["real_person"] = agent.check_set(it["prompt"] + " " + it["album"], [l["name"] for l in it["loras"]])
        except promptai.PromptAIError as e:
            raise HTTPException(400, str(e))
    try:
        promptai.candidates(_wf_ideas(it)[0], it["kind"], CATALOG.listing(), w["mode"])
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    if x["status"] != "waiting":
        raise HTTPException(409, "This set has just started.")
    x.update(it)
    _save_workflows()
    return _wf_view(w)


def _wf_gpu(w):
    """Waits for a ready GPU, starting one if the workflow may."""
    if B.state == "ready":
        return
    if B.state == "off":
        if not w["auto_gpu"]:
            raise RuntimeError("The GPU is off.")
        w["step"] = f"starting a {w['gpu']} GPU"
        B.start(w["gpu"])
        w["started_gpu"] = True
    end = time.time() + 40 * 60
    while time.time() < end and not w["cancel"]:
        if B.state == "ready":
            return
        if B.state in ("off", "error"):
            raise RuntimeError(f"The GPU did not start: {B.message}")
        w["step"] = B.message or "waiting for the GPU"
        time.sleep(5)
    raise RuntimeError("The GPU did not start in time.")


def _wf_story(w, x):
    llms = {m["name"]: m for m in llm_view()}
    pm = prompt_model_for_gpu(w["prompt_model"] if w["prompt_model"] in llms else
                              next((n for n, m in llms.items() if m["role"] == "prompt"), None))
    if not pm:
        raise RuntimeError("There is no prompt model on the server.")
    x["status"] = "planning"
    messages, schema = promptai.story_messages(x["text"], 0)
    cj = _start_chat(pm, messages, {"temperature": 0.8, "num_predict": 1800}, schema,
                     after=lambda t: promptai.check_story(t, story.check))["job"]
    j = _wait(lambda: CHAT_JOBS.get(cj), lambda j: j["status"] in ("done", "error"), 30 * 60)
    if j["status"] == "error":
        raise RuntimeError(j.get("error") or "Prompt AI could not plan the story.")
    r = j["result"]
    while any(s["status"] in ("waiting", "starting", "writing") for s in STORIES.values()) and not w["cancel"]:
        x["status"] = "waiting for another story"
        time.sleep(10)
    if w["cancel"]:
        raise RuntimeError("cancelled")
    s = _create_story(r.get("women", ""), r.get("men", ""), r.get("plot", ""), r.get("notes", ""),
                      {"title": r.get("title"), "length": r.get("length") or w["length"], "model": w["story_model"]})
    x.update(status="writing", story_id=s["id"], title=s["title"])
    while s["status"] in ("waiting", "starting", "writing"):
        time.sleep(5)
    if s["status"] != "done":
        raise RuntimeError(s.get("error") or s["status"])
    extras = []
    for on, what, start, key in ((w.get("story_cover"), "cover", lambda: make_cover(s["id"]), "cover_status"),
                                 (w.get("story_pictures"), "pictures", lambda: illustrate_story(s["id"], {}), "illus_status")):
        if not on or w["cancel"]:
            continue
        while any(b["status"] == "running" for b in BATCHES.values()) and not w["cancel"]:
            time.sleep(5)
        x["status"] = f"making the {what}"
        try:
            start()
            time.sleep(2)
            while (s.get(key) or "").startswith(("making", "choosing")):
                time.sleep(5)
            extras.append(f"{what} failed" if (s.get(key) or "").startswith("failed") else what)
        except HTTPException as e:
            extras.append(f"{what}: {e.detail}")
    x["extras"] = ", ".join(extras) or None


def _wf_images(w, x):
    while any(b["status"] == "running" for b in BATCHES.values()) and not w["cancel"]:
        x["status"] = "waiting for another Multi run"
        time.sleep(10)
    if w["cancel"]:
        raise RuntimeError("cancelled")
    video = x.get("kind") == "video"
    plans = None
    if x.get("exact"):  # the prompt is finished: each picture is made from it as it is (a new seed each)
        plans = [{"prompt": x["prompt"], "negative_prompt": x.get("negative") or None, "model": x["model"],
                  "loras": [{"name": l["name"], "weight": l["weight"]} for l in x["loras"]], "shape": x["shape"],
                  "notes": None} for _ in range(x["count"])]
    b = _new_batch([x["prompt"]] * x["count"] if plans else _wf_ideas(x), w["mode"], 1, False, w["prompt_model"],
                   target="video" if video else "image", seconds=x.get("seconds") if video else None, plans=plans,
                   force={"model": x["model"], "loras": x["loras"], "shape": x["shape"],
                          "real_person": bool(x.get("real_person"))})
    x.update(status="making", batch_id=b["id"])
    have = set()
    al = None
    if x["album"]:  # no album: the pictures stay in none until the owner sorts them
        al = next((a for a in ALBUMS.listing() if a["name"].lower() == x["album"].lower()), None) or ALBUMS.create(x["album"])
        x["album_id"] = al["id"]
    while True:
        new = [n for i in b["items"] for n in i.get("images") or [] if n not in have]
        if new:  # the album fills as the pictures come
            if al:
                ALBUMS.change(al["id"], add=new)
            have.update(new)
            x["made"] = sorted(have)
        x["done"] = sum(i["status"] == "done" for i in b["items"])
        if b["status"] != "running":
            break
        time.sleep(5)
    errors = [i["error"] for i in b["items"] if i["status"] == "error"]
    if not have:
        raise RuntimeError(errors[0] if errors else "no pictures were made")
    if errors:
        x["error"] = f"{len(errors)} failed: {errors[0]}"


def _run_workflow(wid):
    w = WORKFLOWS[wid]
    while w["status"] == "scheduled" and not w["cancel"]:  # a run set for later waits here
        if time.time() >= (w.get("at") or 0):
            w.update(status="queued", queued_at=time.time())
            _save_workflows()
            break
        time.sleep(15)
    while w["status"] == "queued" and not w["cancel"]:  # then waits for the run before it to end
        if _wf_take_turn(w):
            _save_workflows()
            break
        w["step"] = "waiting for the run before it"
        time.sleep(3)
    if w["status"] != "running":
        return
    saver = threading.Thread(target=_wf_autosave, args=(w,), daemon=True)
    saver.start()
    paused = False
    try:
        for kind, run in (("stories", _wf_story), ("images", _wf_images)):
            for n, x in enumerate(w[kind], 1):
                if x["status"] != "waiting":  # done before a pause
                    continue
                if w["cancel"]:
                    x["status"] = "cancelled"
                    continue
                if w.get("pause"):
                    paused = True
                    break
                w["step"] = f"{'story' if kind == 'stories' else 'picture set'} {n} of {len(w[kind])}"
                try:
                    _wf_gpu(w)
                    run(w, x)
                    if x["status"] not in ("error", "cancelled"):
                        x["status"] = "done"
                except HTTPException as e:
                    x.update(status="error", error=str(e.detail))
                except Exception as e:
                    x.update(status="cancelled" if w["cancel"] else "error",
                             error=None if w["cancel"] else str(e)[:300])
                B.last_activity = time.time()
            if paused:
                break
        w["status"] = "cancelled" if w["cancel"] else "paused" if paused else "done"
    except Exception as e:
        traceback.print_exc()
        w.update(status="error", error=str(e)[:300])
    finally:
        if w["status"] == "paused":  # the GPU stays on (auto-stop still applies); the next run may go on
            w.update(pause=False, step="paused")
            _save_workflows()
            event("info", "job", "Workflow paused")
        else:
            _wf_finish(w, wid)


def _wf_finish(w, wid):
    # A workflow stops only a GPU it started itself: a GPU the owner started stays on (the idle auto-stop still applies).
    mine = bool(w.get("started_gpu"))
    nxt = min((x for x in WORKFLOWS.values() if x["status"] == "queued" and x is not w),
              key=lambda x: x.get("queued_at") or x["created"], default=None)
    if nxt is not None:  # the next run goes on on this GPU, and stops it at its end if this run would have
        if w["auto_gpu"] and mine:
            nxt["started_gpu"] = True
            nxt["auto_gpu"] = True
    elif w["auto_gpu"] and mine and B.state in ("ready", "starting") and not _wf_others_busy(wid):
        w["step"] = "stopping the GPU"
        B.stop("The workflow is finished.")
    w["step"] = ""
    _save_workflows()
    try:  # the owner's auto-album rules: this run's new pictures go into their albums
        if AUTO_ALBUMS.get()["enabled"]:
            new = set()
            for x in w["images"]:
                new |= set(x.get("made") or [])
                if x.get("album_id"):
                    try:
                        new |= set(ALBUMS.members(x["album_id"]))
                    except LookupError:
                        pass
            new = [n for n in new if (IMAGES / n).is_file() and (IMAGES / n).stat().st_mtime >= w["created"] - 5]
            if new:
                moved = {}
                added = {k: v for k, v in auto_sort(new, moved=moved).items() if v}
                if added:
                    event("info", "job", "Auto albums: " + ", ".join(f"{k} +{v}" for k, v in added.items())
                          + "".join(f"; {n} out of {k}" for k, n in moved.items()))
    except Exception:
        traceback.print_exc()
    made = sum(x["done"] for x in w["images"])
    event("info", "job", f"Workflow {w['status']}: {sum(x['status'] == 'done' for x in w['stories'])} stories, "
                         f"{made} pictures")


def _wf_autosave(w):
    """Keeps workflows.json up to date while a run goes on (the apps can follow it after a restart too)."""
    while w["status"] == "running":
        time.sleep(30)
        _save_workflows()


def _resume_workflows():
    """Runs set for later or waiting their turn go on after a restart."""
    for w in sorted(WORKFLOWS.values(), key=lambda w: w["created"]):
        if w["status"] in ("scheduled", "queued"):
            threading.Thread(target=_run_workflow, args=(w["id"],), daemon=True).start()


def _wf_others_busy(wid):
    """Anything else still using the GPU: then it is left on."""
    return (any(b["status"] == "running" for b in BATCHES.values())
            or any(s["status"] in ("waiting", "starting", "writing") for s in STORIES.values())
            or any(j["status"] in ("queued", "running") for j in B.jobs.values())
            or bool(AGENT_RUN)  # an agent turn thinks on the GPU
            or any(w["status"] in ("running", "queued") and w["id"] != wid for w in WORKFLOWS.values()))


# ------------------------------------------------------------ agent
# The Agent tab: the owner chats with their own chat model (on the GPU), which works the app with tools: lists
# models and LoRAs, runs workflows (stories, picture and clip sets), searches and rates the gallery, fills albums.
# Its rules are in builtin_agent_rules.py (see agent.py). One turn runs at a time; chats are kept on disk.
AGENT_CHATS = jsonstore.JsonList(DATA / "agent_chats.json")
ONCE_TOOLS = {"run_workflow", "run_saved_workflow", "start_now", "add_to_draft", "cancel_workflow", "add_to_album", "rate",
              "stop_gpu"}  # tools that change something: an identical call is not run again
AGENT_CTX = 32768  # tokens: the tool list, history and results of long workflow requests need the room
AGENT_RUN = {}  # chat id -> {"cancel": bool} while a turn runs
for _c in AGENT_CHATS.list():  # a turn cut off by a restart
    if _c.get("status") == "thinking":
        AGENT_CHATS.upsert(dict(_c, status="error", progress="", error="The server restarted during this answer."))


def _agent_view(c, full=True):
    v = {k: c.get(k) for k in ("id", "title", "created", "updated", "model", "status", "progress", "error")}
    if full:
        v["messages"] = c.get("messages") or []
    return v


def _agent_model(want):
    llms = {m["name"]: m for m in llm_view()}
    if want in llms:
        return want
    return next((n for n, m in llms.items() if m["role"] == "prompt"), None) or next(iter(llms), None)


AGENT_MODE_NOTES = {  # what a mode means, for the agent (its own rules are in builtin_agent_rules.py)
    "hentai": " (adult anime and manga art: only the hentai models and LoRAs listed are used; describe the sets in "
              "anime terms; every character is an adult with an adult body, never young-looking; the server adds "
              "adult tags and youth terms in the negative prompt to every picture)",
}


def _agent_context(mode, tz=None):
    albums = ", ".join(f"{a['name']} ({a.get('count', 0)})" for a in ALBUMS.listing()[:40]) or "none"
    active = sorted((w for w in WORKFLOWS.values() if w["status"] in WF_ACTIVE), key=lambda w: w["created"])
    running = active[0] if active else None
    return (f"- The owner's time now: {agent.owner_time(None, tz, '%Y-%m-%d %H:%M (%A)')}"
            f"{' (' + tz + ')' if agent.zone(tz) else ''}. Work starts now unless the owner asks for a later time.\n"
            f"- Mode: {mode}{AGENT_MODE_NOTES.get(mode, '')}\n"
            f"- GPU: {B.state}{' ' + B.gpu if B.gpu and B.state != 'off' else ''}"
            f"{' (runs you make wait paused until the owner presses Start)' if agent_holds_runs() else ''}\n"
            f"- Image models (use these names exactly): "
            f"{', '.join(m['name'] + ' [' + family_of(m) + ']' for m in _agent_models(mode, False))}\n"
            f"- Video models: {', '.join(m['name'] for m in _agent_models(mode, True)) or 'none'}\n"
            f"- Albums: {albums}\n"
            f"- Workflow: {(running['status'] + ' (' + running.get('step', '') + ')') if running else 'none running'}"
            f"{f'; {len(active) - 1} more waiting (a new run waits its turn)' if len(active) > 1 else ''}")


def _agent_find_model(name, mode):
    m = next((m for m in CATALOG.listing()["models"] if m["name"] == name), None)
    if not m:
        raise ValueError(f"Unknown model {name!r}: use list_models.")
    return m


def _agent_models(mode, video):
    return [m for m in CATALOG.listing()["models"] if (m.get("arch") in VIDEO_ARCHS) == video
            and promptai.model_in_mode(m, mode)]


def _agent_close(name, options, key=lambda x: x):
    """The option that `name` most likely means: exact, case, one inside the other, then the closest spelling."""
    import difflib
    n = str(name or "").strip().lower()
    if not n:
        return None
    keys = {key(o).lower(): o for o in options}
    if n in keys:
        return keys[n]
    inside = [o for k, o in keys.items() if n in k or k in n]
    if inside:
        return min(inside, key=lambda o: abs(len(key(o)) - len(n)))
    near = difflib.get_close_matches(n, list(keys), n=1, cutoff=0.72)
    return keys[near[0]] if near else None


def _agent_norm(name):
    n = re.sub(r"[\s_]+", "-", str(name or "").strip().lower())
    return re.sub(r"-(il|xl|pony|sd15|wan|sdxl)$", "", n)


def _agent_lora_for(word, loras):
    """(the LoRA the agent meant, suggestions): only a sure match (same name give or take spaces, case and the
    -il/-xl/-pony ending, or the one LoRA that starts with it). Never a non-consent one picked for it."""
    import difflib
    ok = [l for l in loras if not promptai.NONCONSENT_RE.search(l["name"].replace("-", " "))]
    w = _agent_norm(word)
    if not w:
        return None, []
    same = [l for l in loras if l["name"].lower() == str(word).strip().lower()]  # the exact name always counts
    if same:
        return same[0], []
    same = [l for l in ok if _agent_norm(l["name"]) == w]
    if len(same) == 1:
        return same[0], []
    start = [l for l in ok if _agent_norm(l["name"]).startswith(w + "-")]
    if len(start) == 1:
        return start[0], []
    near = difflib.get_close_matches(w, [_agent_norm(l["name"]) for l in ok], n=1, cutoff=0.88)
    if near and len([l for l in ok if _agent_norm(l["name"]) == near[0]]) == 1:
        return next(l for l in ok if _agent_norm(l["name"]) == near[0]), []
    words = [x for x in re.split(r"[-\s]+", w) if len(x) > 2]
    sug = [l["name"] for l in ok if any(x in (l["name"] + " " + " ".join(l.get("trigger_words") or [])).lower() for x in words)]
    return None, sug[:6]


def agent_album(x, owner=""):
    """The album an agent set fills: none (the owner sorts the pictures with the Sort button), unless the owner's
    own messages name the album and it is not a catch-all like "Mix" or "Agent"."""
    name = " ".join(str(x.get("album") or "").split())[:80]
    if name and not is_catch_all(name) and name.lower() in " ".join(str(owner or "").split()).lower():
        return name
    return ""


SET_KEYS = ("album", "model", "loras", "count", "shape", "prompt", "kind", "seconds")


def _agent_set_keys(x):
    """A set as the agent wrote it, with misspelled field names put right ("loaras", "lora", "Album" -> loras, album)."""
    import difflib
    out = {}
    for k, v in dict(x).items():
        key = str(k).strip().lower()
        if key not in SET_KEYS:
            key = "loras" if re.fullmatch(r"l[oa]{1,3}r[a]{0,2}s?|loras?_?list", key) else \
                (difflib.get_close_matches(key, SET_KEYS, n=1, cutoff=0.8) or [key])[0]
        if key not in out or k == key:
            out[key] = v
    if isinstance(out.get("loras"), (str, dict)):
        out["loras"] = [out["loras"]]
    return out


PICKED_RE = re.compile(r"([\w.\-]+) [\d.]+ \[keywords: ([^\]]+)\]")


def picked_keywords(texts):
    """{LoRA name: [keywords]} from the + picker's text in the owner's messages (later messages win)."""
    out = {}
    for t in texts:
        for name, kws in PICKED_RE.findall(t or ""):
            out[name] = [w.strip() for w in kws.split(",") if w.strip()]
    return out


def _owner_named_loras(loras, mode, owner):
    """LoRAs of another sexual mode that the owner named in their own messages (the + picker can pick any mode's
    LoRAs): the agent may use them in this sexual mode. Never across sex and gore (check_generate checks them too)."""
    if mode not in promptai.SEXUAL_MODES or not owner:
        return []
    return [l for l in loras if not promptai.lora_in_mode(l, mode)
            and set(categories(l.get("category", "sex")) or ["sex"]) <= set(promptai.SEXUAL_MODES)
            and re.search(r"(?<![\w-])" + re.escape(l["name"]) + r"(?![\w-])", owner, re.I)]


def _agent_fix_sets(sets, mode, drop_missing=False, picked=None, owner=""):
    """Picture/clip sets as the agent wrote them, put right where the meaning is clear (model and LoRA names it
    guessed or misspelled, a family name for a model, a missing model or album); returns (sets, notes)."""
    notes, out, missing = [], [], []
    listing = CATALOG.listing()
    default = listing.get("default_model")
    owner_named = _owner_named_loras(listing["loras"], mode, owner)
    for n, x in enumerate(sets or [], 1):
        if not isinstance(x, dict):
            continue
        x = _agent_set_keys(x)
        video = x.get("kind") == "video"
        models = _agent_models(mode, video)
        all_loras = [l for l in listing["loras"] if promptai.lora_in_mode(l, mode)] + owner_named
        m = _agent_close(x.get("model"), models, key=lambda m: m["name"])
        if not m and x.get("model"):  # a family name ("illustrious", "pony")
            fam = [mm for mm in models if family_of(mm) == str(x["model"]).strip().lower()]
            m = next((mm for mm in fam if mm["name"] == default), fam[0] if fam else None)
        raw = [(l, None) if isinstance(l, str) else (str((l or {}).get("name") or ""), (l or {}).get("weight"))
               for l in x.get("loras") or []]
        kws = {str((l or {}).get("name") or ""): (l or {}).get("keywords") for l in x.get("loras") or [] if isinstance(l, dict)}
        kws.update({hit["name"]: kws.get(name) for name, _ in raw
                    if (hit := _agent_lora_for(name, all_loras)[0]) and hit["name"] != name and kws.get(name)})
        want = []
        for name, weight in raw:  # first among the model's LoRAs, then any (the model may still be picked for them)
            hit, sug = _agent_lora_for(name, [l for l in all_loras if lora_fits(l, m)] if m else all_loras)
            if hit:
                if hit["name"] != name:
                    notes.append(f"set {n}: LoRA {name!r} -> {hit['name']}")
                want.append((hit, weight))
            elif name and m and (other := _agent_lora_for(name, all_loras)[0]):  # there, but for another kind of model
                if drop_missing:
                    notes.append(f"set {n}: {other['name']} is a {family_of(other)} LoRA and does not work with "
                                 f"{m['name']} ({family_of(m)}), left out")
                else:
                    missing.append(f"set {n}: {other['name']} is a {family_of(other)} LoRA and does not work with "
                                   f"{m['name']} ({family_of(m)}): give this set a {family_of(other)} model, or use "
                                   f"LoRAs from list_loras for {m['name']}")
            elif name and (elsewhere := _agent_lora_for(name, listing["loras"])[0]) and elsewhere["name"] == name:
                # it is on the server, but not in this mode (the owner can pick any mode's LoRAs in the + picker)
                where = ", ".join(promptai.modes_label(elsewhere.get("category")))
                (notes if drop_missing else missing).append(
                    f"set {n}: {name} is a {where} LoRA, not one for {promptai.mode_name(mode)} mode" +
                    (", left out" if drop_missing else f": tell the owner to switch the app to {where} mode, or to "
                     f"add {promptai.mode_name(mode)} to this LoRA in Manage; or use LoRAs from list_loras"))
            elif name and drop_missing:
                notes.append(f"set {n}: no LoRA named {name!r} on the server, left out")
            elif name:
                missing.append(f"set {n}: no LoRA named {name!r}" +
                             (f" (did you mean one of: {', '.join(sug)}? use list_loras with search)" if sug else ""))
        if not m:  # none or unknown: one that fits the LoRAs, else the usual one
            fits = [mm for mm in models if all(lora_fits(l, mm) for l, _ in want)] or models
            m = next((mm for mm in fits if mm["name"] == default), fits[0] if fits else None)
        if not m:
            raise ValueError("There is no video model on the server." if video else "There is no image model.")
        if m["name"] != x.get("model"):
            notes.append(f"set {n}: model {x.get('model') or '(none)'!r} -> {m['name']}")
        loras, seen = [], set()
        for l, w in want:
            if l["name"] in seen:
                continue
            if not lora_fits(l, m):
                notes.append(f"set {n}: {l['name']} does not work with {m['name']}, left out")
                continue
            seen.add(l["name"])
            kw = lora_keywords(l, kws.get(l["name"])) or lora_keywords(l, (picked or {}).get(l["name"]))
            loras.append({"name": l["name"], "weight": w if isinstance(w, (int, float)) else l.get("default_weight", 0.8),
                          **({"keywords": kw} if kw else {})})
        if len(loras) > 4:
            notes.append(f"set {n}: only 4 LoRAs per set, kept the first 4")
        x.update(model=m["name"], loras=loras[:4], album=agent_album(x, owner),
                 prompt=str(x.get("prompt") or x.get("description") or x.get("idea") or x.get("scene") or x.get("text") or "").strip())
        if not x["prompt"]:
            raise ValueError(f"Set {n} has no prompt: add \"prompt\": what the pictures show (who, clothes, pose, place, light).")
        out.append(x)
    if missing:  # better to ask again than make the pictures without the LoRAs the owner wanted
        raise ValueError("Nothing started. " + "; ".join(missing) + ". Look the names up with list_loras (model, "
                         "search) and call again with names from that list, or leave those LoRAs out.")
    return out, notes


def _agent_story_ideas(v):
    if isinstance(v, str):
        v = [v]
    return [str(t).strip() for t in (v or []) if str(t).strip()]


STORY_WORDS = re.compile(r"\bstor(?:y|ies)\b|ιστορ", re.I)


def _wf_print(stories, images):
    """What a run will make: its story ideas and sets (prompt, model, album, count), to spot the same run twice."""
    return json.dumps([[str(t.get("text") if isinstance(t, dict) else t) for t in stories or []],
                       [[x.get("prompt"), x.get("model"), x.get("album"), x.get("count")] for x in images or []]])


def _wf_not_twice(body):
    p = _wf_print(body.get("stories"), body.get("images"))
    for w in WORKFLOWS.values():
        if w["status"] in WF_ACTIVE + ("paused",) and _wf_print(w.get("stories"), w.get("images")) == p:
            raise ValueError(f"Nothing started: run {w['id']} ({w['status']}) already has exactly these stories and "
                             "sets. To start it now if it is set for later, call start_now {id}; otherwise reply "
                             "to the owner.")


def _agent_workflow_body(args, mode, ctx, saved=False):
    dropped = ""
    if not saved and _agent_story_ideas(args.get("stories")) and not STORY_WORDS.search(ctx.get("owner_text") or ""):
        if not args.get("sets"):
            raise ValueError("Nothing started. The owner did not ask for stories: \"stories\" writes text stories, not "
                             "pictures. Put each picture set in \"sets\" (model, loras, count, prompt) and leave "
                             "\"stories\" out.")
        args = dict(args, stories=[])  # sets with stories nobody asked for: run the sets, leave the stories out
        dropped = "the stories were left out: the owner asked for pictures"
    # the first time a LoRA name is unknown the agent is asked to look it up; after that the set runs without it
    try:
        sets, notes = _agent_fix_sets(args.get("sets"), mode, drop_missing=ctx.get("lora_misses", 0) >= 1,
                                      picked=picked_keywords(ctx.get("owner_all") or []),
                                      owner=" ".join(ctx.get("owner_all") or []))
    except ValueError as e:
        if "no LoRA named" in str(e) or "LoRA and does not work" in str(e):
            ctx["lora_misses"] = ctx.get("lora_misses", 0) + 1
        raise
    ctx["notes"] = notes + ([dropped] if dropped else [])
    return {"stories": _agent_story_ideas(args.get("stories")), "images": sets,
            "story_cover": bool(args.get("story_cover")), "story_pictures": bool(args.get("story_pictures")),
            "auto_gpu": True, "gpu": ctx["gpu"], "mode": mode, "length": ctx["length"],
            "at": agent.parse_at(args.get("at"), ctx.get("tz"))}


def agent_holds_runs():
    """On a T4 the agent's chat model and the picture models don't fit together: its runs wait paused for Start."""
    return B.state != "off" and str(B.gpu or "").upper() == "T4"


def _agent_started(w, ctx=None):
    if w["status"] == "paused":
        return {"made": w["id"], "status": "paused: waits for the owner to press Start",
                **({"put_right": ctx["notes"]} if ctx and ctx.get("notes") else {}),
                "note": "We are on a T4, so runs are not started: tell the owner it is on the Workflow tab, paused, and "
                        "that they unload the chat model and press Start when all runs are made.",
                "stories": len(w["stories"]),
                "sets": [{"album": x["album"], "count": x["count"], "kind": x["kind"],
                          "real_person_rule": bool(x.get("real_person"))} for x in w["images"]]}
    return {"started": w["id"], **({"put_right": ctx["notes"]} if ctx and ctx.get("notes") else {}), "status": w["status"],
            "at": agent.owner_time(w["at"], (ctx or {}).get("tz")) if w.get("at") else "started now",
            "stories": len(w["stories"]),
            "sets": [{"album": x["album"], "count": x["count"], "kind": x["kind"],
                      "real_person_rule": bool(x.get("real_person"))} for x in w["images"]]}


def _agent_run_status(w, ctx):
    return {"id": w["id"], "status": w["status"], "step": w.get("step"), "error": w.get("error"),
            "at": agent.owner_time(w["at"], ctx.get("tz")) if w.get("at") else None,
            "stories": [{"title": x.get("title") or x["text"][:60], "status": x["status"], "error": x.get("error")}
                        for x in w["stories"]],
            "sets": [{"album": x["album"], "done": x.get("done", 0), "count": x["count"], "status": x["status"],
                      "error": x.get("error")} for x in w["images"]]}


# Words of a reply that says work was started or queued (checked only when no run tool was called).
WORK_TOOLS = ("run_workflow", "run_saved_workflow", "start_now", "add_to_draft")
CLAIMS_RUN = re.compile(r"\b(queu\w*|started|starting|will (?:appear|run|start|be made)|workflow tab|in your gallery|"
                        r"on its way|kicked off|set (?:it )?up)\b", re.I)


def _agent_tool(action, args, ctx):
    """Runs one tool for the agent; returns what the model is told."""
    mode = ctx["mode"]
    listing = CATALOG.listing()
    if action == "list_models":
        video = args.get("kind") == "video"
        return [{"name": m["name"], "family": family_of(m), "about": (m.get("title") or "")[:60]}
                for m in listing["models"] if (m.get("arch") in VIDEO_ARCHS) == video
                and promptai.model_in_mode(m, mode)]
    if action == "list_loras":
        models = _agent_models(mode, False) + _agent_models(mode, True)
        m = _agent_close(args.get("model"), models, key=lambda m: m["name"])
        if not m:
            fam = [mm for mm in models if family_of(mm) == str(args.get("model") or "").strip().lower()]
            m = fam[0] if fam else None
        if not m:
            raise ValueError("Unknown model: give one of " + ", ".join(mm["name"] for mm in models))
        real = set(agent.real_person_loras([l["name"] for l in listing["loras"]]))
        words = [w.lower() for w in re.findall(r"[\w-]+", str(args.get("search") or "")) if len(w) > 2]
        fit = [l for l in listing["loras"] if lora_fits(l, m) and promptai.lora_in_mode(l, mode)]
        if words:
            fit = [l for l in fit if any(w in (l["name"] + " " + " ".join(l.get("trigger_words") or [])).lower() for w in words)]
        if not fit:
            return f"No LoRAs for {m['name']}" + (f" matching {' '.join(words)}" if words else "") + \
                " in this mode. Try other words, or make the set without LoRAs (describe it in the prompt)."
        # one short line each (the whole list must fit); trigger words only for a search
        lines = [l["name"] + (f" (weight {l.get('default_weight', 0.8)}; words: {', '.join((l.get('trigger_words') or [])[:3])})"
                              if words else "") + (" [real person]" if l["name"] in real else "") for l in fit]
        return (f"{len(lines)} LoRAs for model {m['name']}" + (f" matching {' '.join(words)}" if words else "") +
                ". Use these names exactly (weight 0.8 unless you know better):\n" + "\n".join(lines))
    if action == "list_albums":
        return [{"name": a["name"], "count": a.get("count", 0)} for a in ALBUMS.listing()]
    if action == "run_workflow":
        if args.get("id"):
            raise ValueError(f"Nothing started: run_workflow always makes a NEW run and cannot change run "
                             f"{args['id']}. To start a run set for later now, call start_now {{id}}; to stop one, "
                             "cancel_workflow {id}.")
        body = _agent_workflow_body(args, mode, ctx)
        _wf_not_twice(body)
        return _agent_started(_start_workflow(body, source="agent", paused=agent_holds_runs()), ctx)
    if action == "start_now":
        w = WORKFLOWS.get(str(args.get("id") or ""))
        if not w:
            raise LookupError("No run with that id: see workflow_status.")
        if w["status"] != "scheduled":
            return {"id": w["id"], "status": w["status"], "note": "It is not set for later, so nothing changed."}
        w["at"] = time.time()  # its waiting loop starts it within a few seconds
        _save_workflows()
        return {"id": w["id"], "status": "starting now (it waits its turn if another run is going)"}
    if action == "add_to_draft":
        stories = _agent_story_ideas(args.get("stories"))
        fixed, notes = _agent_fix_sets(args.get("sets"), mode, picked=picked_keywords(ctx.get("owner_all") or []),
                                      owner=" ".join(ctx.get("owner_all") or []))
        _, sets = _wf_clean({"images": fixed})
        for t in stories:
            agent.check_story(t)
        for it in sets:
            agent.check_set(it["prompt"] + " " + it["album"], [l["name"] for l in it["loras"]])
        d = workflow_draft()
        d["stories"] = "\n\n".join(x for x in [d.get("stories", "").strip()] + stories if x)
        d["images"] = list(d.get("images") or []) + sets
        save_workflow_draft(d)
        return {"added": {"stories": len(stories), "sets": len(sets)}, "note": "They are on the Workflow tab.",
                **({"put_right": notes} if notes else {})}
    if action == "workflow_status":
        runs = sorted((w for w in WORKFLOWS.values() if w["status"] in WF_ACTIVE), key=lambda w: w["created"]) \
            or sorted(WORKFLOWS.values(), key=lambda w: w["created"])[-1:]
        if not runs:
            return "No workflow has run yet."
        return [_agent_run_status(w, ctx) for w in runs]
    if action == "cancel_workflow":
        active = sorted((w for w in WORKFLOWS.values() if w["status"] in WF_ACTIVE), key=lambda w: w["created"])
        if not active:
            return "Nothing is running, waiting or set for later."
        want = str(args.get("id") or "").strip()
        picked = active if want == "all" else [w for w in active if w["id"] == want] if want else active[:1]
        if not picked:
            raise ValueError("No such run: use workflow_status for the ids.")
        for w in picked:
            cancel_workflow(w["id"])
        return f"Cancelled {len(picked)} run(s): a running one stops after the step it is on."
    if action == "list_saved_workflows":
        return [{"name": x["name"], "stories": len([p for p in (x["draft"].get("stories") or "").split("\n\n") if p.strip()]),
                 "sets": len(x["draft"].get("images") or [])} for x in WF_SAVED.list()]
    if action == "run_saved_workflow":
        name = str(args.get("name") or "").strip().lower()
        x = next((x for x in WF_SAVED.list() if x["name"].lower() == name), None)
        if not x:
            raise ValueError("No saved workflow with that name: use list_saved_workflows.")
        d = x["draft"]
        body = {"stories": [p.strip() for p in re.split(r"\n\s*\n", d.get("stories") or "") if p.strip()]
                if d.get("stories_on", True) else [],
                "sets": d.get("images") or [] if d.get("images_on", True) else [],
                "story_cover": d.get("story_cover"), "story_pictures": d.get("story_pictures"),
                "at": args.get("at")}  # read by _agent_workflow_body (owner's time zone)
        return _agent_started(_start_workflow(_agent_workflow_body(body, mode, ctx, saved=True), source="agent",
                                              paused=agent_holds_runs()), ctx)
    if action == "search_gallery":
        aid = ""
        if args.get("album"):
            a = next((a for a in ALBUMS.listing() if a["name"].lower() == str(args["album"]).lower()), None)
            if not a:
                raise ValueError("No album with that name: use list_albums.")
            aid = a["id"]
        kind = args.get("kind") if args.get("kind") in ("all", "image", "video", "fav") else "all"
        limit = max(1, min(30, int(args.get("limit") or 12)))
        r = images(0, limit, kind, str(args.get("q") or ""), aid, "best" if args.get("sort") == "best" else "new")
        return {"total": r["total"], "items": [{"name": i["name"], "prompt": (i["meta"].get("prompt") or "")[:160],
                                                "stars": i.get("rating") or 0, "fav": i["fav"]} for i in r["images"]]}
    if action == "add_to_album":
        names = [str(n) for n in (args.get("names") or [])][:500]
        for n in names:
            image_path(n)
        album = " ".join(str(args.get("album") or "").split())[:80]
        if not album or not names:
            raise ValueError("Give an album name and the item names.")
        a = next((a for a in ALBUMS.listing() if a["name"].lower() == album.lower()), None) or ALBUMS.create(album)
        ALBUMS.change(a["id"], add=names)
        return {"album": a["name"], "added": len(names)}
    if action == "rate":
        stars = int(args.get("stars") or 0)
        names = [str(n) for n in (args.get("names") or [])][:500]
        for n in names:
            rate_image(n, {"rating": stars})
        return {"rated": len(names), "stars": stars}
    if action == "list_stories":
        limit = max(1, min(30, int(args.get("limit") or 10)))
        return [{"title": x.get("title"), "status": x["status"], "created": time.strftime("%Y-%m-%d", time.localtime(x["created"]))}
                for x in sorted(STORIES.values(), key=lambda x: -x["created"])[:limit]]
    if action == "gpu_status":
        return {"state": B.state, "gpu": B.gpu, "message": B.message,
                "busy": _wf_others_busy(None) or any(w["status"] == "running" for w in WORKFLOWS.values())}
    if action == "stop_gpu":
        ctx["stop_gpu"] = True
        return "The GPU will be stopped after your reply, if nothing else is running."
    raise ValueError(f"Unknown tool {action}.")


def _agent_gpu(c, opts):
    if B.state == "ready":
        return
    if B.state == "off":
        if not opts["auto_gpu"]:
            raise RuntimeError("The GPU is off: start it on the GPU tab, or turn on \"Start the GPU if needed\".")
        B.start(opts["gpu"])
    end = time.time() + 40 * 60
    while time.time() < end:
        if AGENT_RUN.get(c["id"], {}).get("cancel"):
            raise RuntimeError("cancelled")
        if B.state == "ready":
            return
        if B.state in ("off", "error"):
            raise RuntimeError(f"The GPU did not start: {B.message}")
        _agent_save(c, progress=B.message or "starting the GPU")
        time.sleep(5)
    raise RuntimeError("The GPU did not start in time.")


def _agent_save(c, **kw):
    c.update(kw, updated=time.time())
    AGENT_CHATS.upsert(json.loads(json.dumps(c)))  # a copy: the turn goes on changing c


def _run_agent(cid, opts):
    c = AGENT_CHATS.get(cid)
    reply = c["messages"][-1]
    ctx = {"mode": opts["mode"], "gpu": opts["gpu"], "length": opts["length"], "stop_gpu": False, "tz": opts.get("tz"),
           "owner_text": next((m.get("content") or "" for m in reversed(c["messages"]) if m["role"] == "user"), ""),
           "owner_all": [m.get("content") or "" for m in c["messages"] if m["role"] == "user"]}
    try:
        _agent_gpu(c, opts)
        name = _agent_model(c.get("model"))
        if not name:
            raise RuntimeError("There is no chat model on the server.")
        msgs = [{"role": "system", "content": agent.system_prompt(_agent_context(opts["mode"], opts.get("tz")))}]
        for m in c["messages"][:-1][-16:]:
            text = m.get("content") or ""
            if m["role"] == "assistant" and m.get("steps"):
                text += "\n(Tools used: " + ", ".join(f"{s['action']} {'ok' if s.get('ok') else 'failed'}"
                                                      for s in m["steps"]) + ")"
            msgs.append({"role": m["role"], "content": text})
        failed, done_calls, tried, bad = set(), set(), [], 0
        dups = 0
        for _ in range(agent.MAX_STEPS):
            if AGENT_RUN[cid]["cancel"]:
                raise RuntimeError("cancelled")
            _agent_save(c, progress="thinking")
            cj = _start_chat(name, msgs, {"temperature": 0.4, "num_predict": 4096, "num_ctx": AGENT_CTX}, agent.SCHEMA)["job"]
            j = _wait(lambda: CHAT_JOBS.get(cj), lambda j: j["status"] in ("done", "error"), 20 * 60)
            if j["status"] == "error":
                raise RuntimeError(j.get("error") or "The chat model failed.")
            text, action, args = agent.parse(j["text"])
            if action == "_bad":  # cut off or broken JSON: ask again instead of showing it
                bad += 1
                if bad > 2:
                    reply["content"] = ("The chat model's answer was too long and got cut off, so nothing was done. "
                                        "Try asking for fewer sets at a time.")
                    break
                msgs.append({"role": "user", "content": agent.BAD_JSON})
                continue
            if action == "reply":
                reply["content"] = text or "Done."
                break
            step = {"action": action, "args": args, "message": text, "ok": True}
            reply["steps"].append(step)
            _agent_save(c, progress=text or action.replace("_", " "))
            sig = (action, json.dumps(args, sort_keys=True))
            if sig in done_calls and sig not in failed and action in ONCE_TOOLS:  # never start the same thing twice
                step["result"] = "Already done above: not done again."
                msgs.append({"role": "assistant", "content": j["text"]})
                msgs.append({"role": "user", "content": f"Result of {action}: you already did exactly this above and it "
                                                        "was not done again. Reply to the owner now."})
                continue
            try:
                result = _agent_tool(action, args, ctx)
            except HTTPException as e:
                result, step["ok"] = {"error": str(e.detail)}, False
            except (promptai.PromptAIError, ValueError, TypeError, LookupError) as e:
                result, step["ok"] = {"error": str(e)}, False
            if not step["ok"] and "already has exactly these" in str(result.get("error", "")):
                dups += 1
                if dups >= 2 and any(good for good, _ in tried):  # it made the run, then keeps asking again
                    reply["content"] = text or "Done."
                    break
            if not step["ok"]:
                if sig in failed:
                    result["error"] += " You already tried exactly this: change it, or reply to the owner and ask."
                failed.add(sig)
            if step["ok"] and sig in done_calls:
                result = ("You already have this result above: do not ask again. Use it now: call the tool you need "
                          "next (for example run_workflow), or reply to the owner.")
            done_calls.add(sig)
            step["result"] = agent.short(result, 4000)
            msgs.append({"role": "assistant", "content": j["text"]})
            if action in ("run_workflow", "run_saved_workflow"):
                tried.append((step["ok"], result))
            msgs.append({"role": "user", "content": f"Result of {action}: {agent.short(result, 6000)}"})
        else:
            reply["content"] = (reply["steps"][-1]["message"] if reply["steps"] else "") + \
                f"\n\n(I stopped after {agent.MAX_STEPS} steps.)"
        if tried:  # what really happened, whatever the model says
            ok = [r for good, r in tried if good]
            held = any(r.get("made") for r in ok)
            reply["content"] += (("\n\n✔ Server: made (paused, press Start on the Workflow tab after you unload "
                                  "the chat model) " if held else "\n\n✔ Server: started ") + ", ".join(
                f"{sum(x['count'] for x in r['sets'])} pictures/clips in {', '.join(sorted({x['album'] for x in r['sets']}))}"
                if r.get("sets") else f"{r.get('stories', 0)} stories" for r in ok) + ("." if held else " (see the Workflow tab).") if ok else
                "\n\n✘ Server: nothing was started. Last error: " + str(tried[-1][1].get("error", ""))[:300])
        elif CLAIMS_RUN.search(reply["content"] or "") and not any(  # it says it started work, but called no run tool
                st.get("action") in WORK_TOOLS for st in reply["steps"]):
            reply["content"] += ("\n\n✘ Server: nothing was started in this reply: no workflow was made. "
                                 "Ask again (for example \"start it now\").")
        _agent_save(c, status="idle", progress="", error=None)
    except Exception as e:
        if str(e) != "cancelled":
            traceback.print_exc()
        reply["content"] = reply["content"] or ("Stopped." if str(e) == "cancelled" else "")
        _agent_save(c, status="idle" if str(e) == "cancelled" else "error", progress="",
                    error=None if str(e) == "cancelled" else str(e)[:300])
    finally:
        AGENT_RUN.pop(cid, None)
        B.last_activity = time.time()
        if ctx["stop_gpu"] and B.state in ("ready", "starting") and not _wf_others_busy(None) \
                and not any(w["status"] in WF_ACTIVE for w in WORKFLOWS.values()):
            B.stop("Stopped by the agent.")


@app.get("/api/agent", dependencies=[Depends(auth)])
def agent_chats():
    """The agent chats, newest first: {chats: [{id, title, created, updated, model, status, progress, error}]}."""
    return {"chats": [_agent_view(c, False) for c in sorted(AGENT_CHATS.list(), key=lambda c: -c.get("updated", 0))]}


@app.get("/api/agent/rules", dependencies=[Depends(auth)])
def agent_rules():
    """builtin_agent_rules.py: {error} (the last good version is used while it has one), and the tools."""
    return {"error": agent.rules_error(), "tools": [{"name": n, "args": a, "about": d} for n, a, d in agent.TOOLS]}


@app.get("/api/agent/{cid}", dependencies=[Depends(auth)])
def agent_chat(cid: str):
    c = AGENT_CHATS.get(cid)
    if not c:
        raise HTTPException(404, "Unknown agent chat.")
    return _agent_view(c)


@app.post("/api/agent", dependencies=[Depends(auth)])
def agent_say(body: dict = Body(...)):
    """{id?: a chat to go on with, message, model?: a chat model, mode?, auto_gpu?: start the GPU if it is off,
    gpu?, length?: story length} -> the chat (status thinking). Follow it with GET /api/agent/{id}: the answer's
    steps (tools used) and text come as it works. One answer at a time."""
    text = str(body.get("message") or "").strip()[:4000]
    if not text:
        raise HTTPException(400, "Write a message first.")
    try:
        promptai.refuse_minors(text)
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    if AGENT_RUN:
        raise HTTPException(409, "The agent is still answering: wait for it or stop it.")
    now = time.time()
    c = AGENT_CHATS.get(str(body.get("id") or "")) if body.get("id") else None
    if body.get("id") and not c:
        raise HTTPException(404, "Unknown agent chat.")
    c = c or {"title": " ".join(text.split())[:60], "created": now, "messages": []}
    if body.get("model"):
        c["model"] = str(body["model"])
    c["model"] = _agent_model(c.get("model"))
    c["messages"] = (c.get("messages") or []) + [{"role": "user", "content": text, "time": now},
                                                 {"role": "assistant", "content": "", "steps": [], "time": now}]
    c.update(status="thinking", progress="", error=None, updated=now)
    c = AGENT_CHATS.upsert(c)
    gpu = str(body.get("gpu") or B.gpu or "L4").upper()
    opts = {"mode": str(body.get("mode") or "god"), "auto_gpu": bool(body.get("auto_gpu", True)),
            "gpu": gpu if gpu in GPUS else "L4",
            "length": body.get("length") if body.get("length") in story.LENGTHS else "medium",
            "tz": str(body.get("tz"))[:64] if agent.zone(body.get("tz")) else None}
    AGENT_RUN[c["id"]] = {"cancel": False}
    threading.Thread(target=_run_agent, args=(c["id"], opts), daemon=True).start()
    return _agent_view(c)


@app.post("/api/agent/{cid}/cancel", dependencies=[Depends(auth)])
def agent_cancel(cid: str):
    if cid in AGENT_RUN:
        AGENT_RUN[cid]["cancel"] = True
    c = AGENT_CHATS.get(cid)
    if not c:
        raise HTTPException(404, "Unknown agent chat.")
    return _agent_view(c)


@app.delete("/api/agent/{cid}", dependencies=[Depends(auth)])
def agent_delete(cid: str):
    if cid in AGENT_RUN:
        raise HTTPException(409, "The agent is answering in this chat: stop it first.")
    if not AGENT_CHATS.delete(cid):
        raise HTTPException(404, "Unknown agent chat.")
    return {"ok": True}


# ------------------------------------------------------------ LoRA training
# Pictures and captions stay here until Start: they go to the GPU as a zip, remote/train_lora.py trains
# an SDXL LoRA there (the image model is unloaded meanwhile), and the LoRA comes back into the catalog.
TRAINS = train.Store(DATA / "train")
TRAINED = DATA / "trained"


def _train_or_404(tid):
    try:
        return TRAINS.get(tid)
    except LookupError as e:
        raise HTTPException(404, str(e))


def _train_check(j):
    """The same rules as for prompts: nothing about minors; sex never with gore or non-consent."""
    texts = [j.get("name"), j.get("trigger"), j.get("caption"), *(j.get("captions") or {}).values()]
    try:
        for t in texts:
            if t:
                promptai.refuse_minors(t)
                promptai.check_mix(t, [j.get("category", "sex")])
                if j.get("category") in ("sex", "bdsm", "pixg", "presex", "ansex", "hesex") and (m := story.FAMILY_RE.search(t)):
                    raise promptai.PromptAIError(rules.message("story_family", m.group(0)))
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))


def _train_fields(body, j=None):
    taken = set(CATALOG.state_view(everything=True)["loras"]) | {x["name"] for x in TRAINS.jobs.values()
                                                  if x is not j and x["status"] != "error"}
    model = body.get("model")
    if model is not None or j is None:
        e = CATALOG.get("models", model or "")
        if not e or e.get("arch", "sdxl") != "sdxl":
            raise HTTPException(400, "Pick an SDXL, Pony or Illustrious model to train on.")
    return taken


@app.get("/api/train", dependencies=[Depends(auth)])
def list_trains():
    """Every training, newest first, and the choices: strengths (steps per picture, min, max)."""
    return {"trains": TRAINS.listing(), "strengths": train.STRENGTHS, "max_images": train.MAX_IMAGES}


@app.post("/api/train", dependencies=[Depends(auth)])
def new_train(body: dict = Body(...)):
    """{name, trigger, caption?, model, strength?: quick|normal|strong, rank?: 8|16|32, resolution?: 768|1024,
    category?} -> a draft training. Add pictures next, then start it."""
    taken = _train_fields(body)
    try:
        j = TRAINS.create(body, taken)
    except ValueError as e:
        raise HTTPException(400, str(e))
    try:
        _train_check(j)
    except HTTPException:
        TRAINS.delete(j["id"])
        raise
    return TRAINS.view(j)


@app.api_route("/api/train/{tid}", methods=["PATCH", "PUT"], dependencies=[Depends(auth)])
def edit_train(tid: str, body: dict = Body(...)):
    """The same fields as when creating, and captions: {file: text} (empty text: back to the shared caption)."""
    j = _train_or_404(tid)
    taken = _train_fields(body, j)
    before = json.loads(json.dumps(j))
    try:
        TRAINS.update(j, body, taken)
        _train_check(j)
    except ValueError as e:
        j.clear(); j.update(before)
        raise HTTPException(400, str(e))
    except HTTPException:
        j.clear(); j.update(before)
        raise
    if j["status"] in ("error", "cancelled", "done") and not j.get("lora"):
        j["status"] = "draft"
    TRAINS.save()
    return TRAINS.view(j)


@app.post("/api/train/{tid}/images", dependencies=[Depends(auth)])
async def add_train_image(tid: str, request: Request):
    """The body is one picture's bytes (JPEG, PNG, WebP…). -> {file, train}"""
    j = _train_or_404(tid)
    data = await request.body()
    try:
        name = TRAINS.add_image(j, data)
    except ValueError as e:
        raise HTTPException(400, str(e))
    return {"file": name, "train": TRAINS.view(j)}


@app.post("/api/train/{tid}/gallery", dependencies=[Depends(auth)])
def add_train_gallery(tid: str, body: dict = Body(...)):
    """{names: [gallery picture names]} -> the training, with those pictures copied in."""
    j = _train_or_404(tid)
    added, errors = 0, []
    for n in body.get("names") or []:
        try:
            p = image_path(str(n))
            if p.suffix != ".png":
                raise ValueError("videos can't be used")
            TRAINS.add_image(j, p.read_bytes())
            added += 1
        except (HTTPException, ValueError) as e:
            errors.append(f"{n}: {getattr(e, 'detail', None) or e}")
    return {"added": added, "errors": errors, "train": TRAINS.view(j)}


@app.get("/api/train/{tid}/images/{file}", dependencies=[Depends(auth)])
def train_image(tid: str, file: str, size: int = 256):
    """A small preview of one training picture (size: 64-1024 px)."""
    j = _train_or_404(tid)
    try:
        p = TRAINS.image_file(j, file)
    except LookupError as e:
        raise HTTPException(404, str(e))
    with Image.open(p) as im:
        im.thumbnail((max(64, min(1024, size)),) * 2)
        buf = io.BytesIO()
        im.convert("RGB").save(buf, "JPEG", quality=85)
    return Response(buf.getvalue(), media_type="image/jpeg")


@app.delete("/api/train/{tid}/images/{file}", dependencies=[Depends(auth)])
def remove_train_image(tid: str, file: str):
    j = _train_or_404(tid)
    try:
        TRAINS.remove_image(j, file)
    except (LookupError, ValueError) as e:
        raise HTTPException(400, str(e))
    return TRAINS.view(j)


@app.delete("/api/train/{tid}", dependencies=[Depends(auth)])
def delete_train(tid: str):
    """Deletes the training's pictures; a LoRA it made stays in the catalog."""
    try:
        TRAINS.delete(tid)
    except LookupError as e:
        raise HTTPException(404, str(e))
    except ValueError as e:
        raise HTTPException(409, str(e))
    return Response(status_code=204)


@app.post("/api/train/{tid}/start", dependencies=[Depends(auth)])
def start_train(tid: str, request: Request, body: dict = Body(default={})):
    """Trains the LoRA. `gpu`: "main" uses the running session (its image model is unloaded meanwhile: images,
    videos and chat wait); a GPU type (T4, L4, A100, A100-80, the default L4) starts a Colab session of its own,
    which is stopped when the training ends. Follow GET /api/train; when it is done the LoRA is in the catalog."""
    gpu = (body or {}).get("gpu") or "L4"
    if gpu != "main" and gpu not in GPU_ARGS:
        raise HTTPException(400, f"Unknown GPU {gpu}: use main, " + ", ".join(GPU_ARGS) + ".")
    if gpu == "main":
        _need_gpu()
    j = _train_or_404(tid)
    if j["status"] in train.RUNNING:
        raise HTTPException(409, "It is already running.")
    if any(t["status"] in train.RUNNING for t in TRAINS.jobs.values()):
        raise HTTPException(409, "Another LoRA is training: wait for it or stop it.")
    if len(j["images"]) < 5:
        raise HTTPException(400, "Add at least 5 pictures (20-50 is best).")
    if j["name"] in CATALOG.state_view(everything=True)["loras"]:
        raise HTTPException(409, f"A LoRA named '{j['name']}' already exists: rename this training.")
    if gpu == "main" and (any(b["status"] == "running" for b in BATCHES.values()) or
                          any(s["status"] in ("waiting", "starting", "writing") for s in STORIES.values()) or
                          any(x["status"] in ("queued", "running") for x in B.jobs.values())):
        raise HTTPException(409, "The GPU is busy (a picture, video, Multi run or story): wait for it first, "
                                 "or train on a GPU of its own.")
    if gpu == "main" and (B.remote.get("llm") or {}).get("exclusive"):
        raise HTTPException(409, "A chat model is using the whole GPU: stop it in Settings → Models first.")
    _train_check(j)
    proto = request.headers.get("x-forwarded-proto") or request.url.scheme
    host = request.headers.get("x-forwarded-host") or request.headers.get("host") or request.url.netloc
    own = gpu != "main"
    j.update(status="starting" if own else "uploading", gpu=gpu,
             progress=f"starting a {gpu} GPU for the training" if own else "sending the pictures to the GPU", step=0,
             steps=train.steps_for(j["strength"], len(j["images"])), total=None, loss=None, eta_s=None,
             error=None, lora=None, partial=False, started=time.time(), base_url=f"{proto}://{host}", cancel=False)
    TRAINS.save()
    threading.Thread(target=_run_train, args=(tid,), daemon=True).start()
    event("info", "job", f"LoRA training started: {j['name']} ({len(j['images'])} pictures, {j['steps']} steps, "
                         + ("on the main GPU)" if gpu == "main" else f"on a {gpu} of its own)"))
    return TRAINS.view(j)


@app.post("/api/train/{tid}/cancel", dependencies=[Depends(auth)])
def cancel_train(tid: str):
    """Stops a training. What it learned so far is still saved as the LoRA (if it got past the start)."""
    j = _train_or_404(tid)
    if j["status"] in ("starting", "uploading"):
        j["cancel"] = True
        j["progress"] = "stopping"
    elif j["status"] in train.RUNNING:
        if _own_gpu(j):
            background(lambda: _tvm_api("POST", "/train/cancel", {}), "Stop training")
        else:
            background(lambda: send_to_vm("POST", "/train/cancel", {}, "Stopping the training"), "Stop training")
        j["progress"] = "stopping (saving what it learned)"
    return TRAINS.view(j)


@app.get("/api/trained/{file}")
def trained_file(file: str, sig: str = ""):
    """A trained LoRA for the GPU to download. No key: the link carries a signature for this one file."""
    name = file.removesuffix(".safetensors")
    p = TRAINED / f"{name}.safetensors"
    if not train.NAME_RE.match(name) or not train.check_sig(API_KEY, name, sig) or not p.is_file():
        time.sleep(1)
        raise HTTPException(404, "Not found.")
    return FileResponse(p, media_type="application/octet-stream", filename=p.name)


TRAIN_SESSION = f"{DEFAULT_SESSION}-train"  # the Colab session of a training on a GPU of its own


class _Cancelled(Exception):
    pass


def _own_gpu(j):
    return (j.get("gpu") or "main") != "main"


def _main_training():
    return any(t["status"] in train.RUNNING and not _own_gpu(t) for t in TRAINS.jobs.values())


def _tvm(code, timeout=120):
    """Python on the training VM. Its calls skip the shared `colab` queue so they never hold up the main GPU."""
    r = _orig_colab("exec", "-s", TRAIN_SESSION, *imggen.exec_extra(), capture=True, stdin=code, timeout=timeout)
    for line in (r.stdout or "").splitlines():
        if imggen.MARK in line:
            return json.loads(line.split(imggen.MARK, 1)[1])
    raise RuntimeError("No answer from the training GPU: " + ((r.stderr or r.stdout or "").strip()[-200:] or "?"))


def _tvm_api(method, path, body=None, timeout=90):
    code = imggen.API_SNIPPET % {"home": imggen.REMOTE_HOME, "mark": imggen.MARK}
    code += f"\n_ig({method!r}, {path!r}, json.loads({json.dumps(json.dumps(body))}))\n"
    return _tvm(code, timeout)


def _tvm_patient(fn, what, give_up_after=300):
    """fn() again while the training VM's Colab calls hang or fail, for up to give_up_after seconds."""
    t0 = time.time()
    while True:
        try:
            return fn()
        except Exception as e:
            if time.time() - t0 > give_up_after:
                raise RuntimeError(f"{what}: {e}")
            print(f"[train-vm] {what}: {e}; trying again", flush=True)
            time.sleep(10)


def _train_vm_alive():
    try:
        return _orig_colab("status", "-s", TRAIN_SESSION, capture=True, timeout=60).returncode == 0
    except imggen.ColabTimeout:
        return True


def _train_vm_up(j):
    """Starts the training's own Colab GPU (or reuses it) and the trainer on it."""
    def check_cancel():
        if j.get("cancel"):
            raise _Cancelled()
    gpu = j["gpu"]
    if not _train_vm_alive():
        j["progress"] = f"starting a {gpu} GPU for the training"
        TRAINS.save()
        with _cli_lock:  # creating a session writes the CLI's state files
            r = _orig_colab("new", "-s", TRAIN_SESSION, *gpu_args(gpu, bool(B.settings.get("high_mem"))), capture=True,
                            timeout=900)
        if r.returncode != 0:
            msg = (r.stderr or r.stdout or "").strip()[-300:]
            raise RuntimeError(f"Colab did not give a {gpu} for the training ({msg or 'no reason given'}). "
                               + ("Your main GPU is running and Colab may allow one GPU at a time: stop it on "
                                  "GPU → Server and start the training again, or train on the main GPU."
                                  if B.state in ("ready", "starting") else "Try again later or another GPU type."))
        event("info", "session", f"Started a {gpu} GPU for training {j['name']}")
    check_cancel()
    st = _tvm_patient(lambda: _tvm_api("GET", "/status"), "Asking the training GPU")
    if st.get("offline") and st.get("phase") not in ("installing", "running"):
        j["progress"] = "installing the trainer on the GPU (a few minutes)"
        _tvm_patient(lambda: _tvm(imggen.remote_files_code(), 300), "Sending the trainer")
        _tvm_patient(lambda: _tvm(imggen.launch_code({"IMGGEN_TRAIN_ONLY": "1"}), 120), "Starting the trainer")
    t0 = time.time()
    while True:
        check_cancel()
        st = _tvm_patient(lambda: _tvm_api("GET", "/status"), "Asking the training GPU")
        if not st.get("offline"):
            return
        if st.get("phase") in ("install_failed", "stopped"):
            raise RuntimeError("The trainer did not start on the GPU: " + (st.get("log") or "")[-300:])
        if time.time() - t0 > 1800:
            raise RuntimeError("The training GPU took more than 30 minutes to get ready.")
        j["progress"] = "installing the trainer on the GPU (a few minutes)"
        time.sleep(10)


def _stop_train_vm(name, tries=3):
    """Deletes the training's Colab session so it stops billing; tried again, and checked by the watchdog."""
    msg = ""
    for i in range(tries):
        try:
            r = _orig_colab("stop", "-s", TRAIN_SESSION, capture=True, timeout=300)
            if r.returncode == 0 or not _train_vm_alive():
                event("info", "session", f"Deleted the training GPU of {name}")
                return True
            msg = (r.stderr or r.stdout or "").strip()[-200:]
        except Exception as e:
            msg = str(e)
        time.sleep(20)
    event("error", "session", f"Could not delete the training GPU ({msg}): ImageGen tries again in a few minutes; "
                              "you can also delete it on GPU → Server → Colab sessions.")
    return False


def _train_vm_watchdog():
    """Every 5 minutes: a training session with no training on it (after a crash, a failed stop or a restart of
    this server) is deleted, so it never keeps billing."""
    idle_since = None
    while True:
        time.sleep(300)
        try:
            if any(t["status"] in train.RUNNING and _own_gpu(t) for t in TRAINS.jobs.values()):
                idle_since = None
                continue
            if not any(s["training"] for s in list_sessions()):
                idle_since = None
                continue
            idle_since = idle_since or time.time()
            if time.time() - idle_since >= 240:  # seen idle twice: not a training that is just starting
                event("warn", "session", "A training GPU was running with no training on it: deleting it.")
                _stop_train_vm("an earlier training", tries=1)
                idle_since = None
        except Exception as e:
            print(f"[train-vm] watchdog: {e}", flush=True)


def _run_train(tid, resume=False):
    j = TRAINS.jobs[tid]
    own = _own_gpu(j)
    vm = (lambda m, p, b=None: _tvm_patient(lambda: _tvm_api(m, p, b), "Following the training")) if own else \
        (lambda m, p, b=None: send_to_vm(m, p, b, "Following the training"))
    finished = False
    try:
        if own:
            _train_vm_up(j)
        if not resume or j["status"] in ("starting", "uploading"):
            j.update(status="uploading", progress="sending the pictures to the GPU")
            TRAINS.save()
            zp = TRAINS.zip(j)
            remote_zip = f"{imggen.REMOTE_HOME}/train_{tid}.zip"
            up = (lambda: _orig_colab("upload", "-s", TRAIN_SESSION, str(zp), remote_zip, capture=True, timeout=1800)) \
                if own else (lambda: imggen.colab("upload", "-s", imggen.SESSION, str(zp), remote_zip, capture=True,
                                                  timeout=1800))
            r = retry(up, "Sending the training pictures", tries=2)
            if r.returncode != 0:
                raise RuntimeError("Sending the pictures failed: " + (r.stderr or r.stdout or "").strip()[-200:])
            if j.get("cancel"):
                raise _Cancelled()
            r = vm("POST", "/train/start", {"id": tid, "name": j["name"], "model": j["model"], "zip": remote_zip,
                                            "steps": j["steps"], "rank": j["rank"], "resolution": j["resolution"]})
            if r.get("error") or r.get("detail"):
                raise RuntimeError(r.get("error") or r.get("detail"))
            j.update(status="preparing", progress="")
        t, since = {}, time.time()
        while True:
            time.sleep(10)
            if not own and B.state != "ready":
                if resume and time.time() - since < 600:
                    continue  # this server just restarted: the link to the GPU comes back first
                raise RuntimeError("The GPU session stopped during the training.")
            t = vm("GET", "/train/status").get("train") or {}
            if t.get("id") != tid:
                raise RuntimeError("The GPU lost the training (did it restart?).")
            j.update({k: t.get(k) for k in ("status", "step", "total", "loss", "eta_s", "error") if k in t})
            if "progress" in t or j["status"] != "preparing":
                j["progress"] = t.get("progress") or ""
            if not own:
                B.last_activity = time.time()
            TRAINS.save()
            if t.get("status") in ("done", "error", "cancelled"):
                break
        if t["status"] == "error" or not t.get("saved"):
            if t["status"] == "error":
                raise RuntimeError(t.get("error") or "The training failed.")
            raise _Cancelled()
        j.update(status="saving", progress="copying the LoRA from the GPU")
        TRAINED.mkdir(parents=True, exist_ok=True)
        dest = TRAINED / f"{j['name']}.safetensors"
        dl = (lambda: _orig_colab("download", "-s", TRAIN_SESSION, t["out"], str(dest), capture=True, timeout=900)) \
            if own else (lambda: imggen.colab("download", "-s", imggen.SESSION, t["out"], str(dest), capture=True,
                                              timeout=900))
        r = retry(dl, "Copying the LoRA", tries=2)
        if r.returncode != 0 or not dest.is_file():
            raise RuntimeError("Copying the LoRA failed: " + (r.stderr or r.stdout or "").strip()[-200:])
        m = CATALOG.get("models", j["model"]) or {}
        _catalog_add("loras", {
            "name": j["name"], "source": f"{j['base_url']}/api/trained/{j['name']}.safetensors"
                                         f"?sig={train.sign(API_KEY, j['name'])}",
            "arch": "sdxl", "weight": 0.8, "trigger_words": [j["trigger"]], "family": family_of(m),
            "base_model": m.get("base_model"), "category": j["category"],
            "title": f"{j['name']} (trained on {j['model']}, {len(j['images'])} pictures)",
            "size_mb": round(dest.stat().st_size / (1 << 20), 1)})
        j.update(status="done", progress="", lora=j["name"], partial=t["status"] == "cancelled",
                 finished=time.time())
        event("info", "job", f"LoRA trained: {j['name']} is in the catalog (trigger word {j['trigger']})")
        finished = True
    except _Cancelled:
        j.update(status="cancelled", progress="")
        finished = True
    except Exception as e:
        traceback.print_exc()
        msg = str(getattr(e, "detail", None) or e)[:300]
        j.update(status="error", error=msg, progress="")
        event("error", "job", f"LoRA training failed: {msg}")
        finished = True
    finally:
        TRAINS.save()
        if own and finished:
            j["progress"] = ""
            _stop_train_vm(j["name"])


def _resume_trains():
    """After a restart of this server: follow trainings the GPU is still running."""
    for tid, j in list(TRAINS.jobs.items()):
        if j["status"] == "uploading" and not _own_gpu(j):
            j.update(status="error", error="The server restarted while sending the pictures: start it again.")
        elif j["status"] in train.RUNNING:
            threading.Thread(target=_run_train, args=(tid, True), daemon=True).start()
    TRAINS.save()


_resume_trains()
if not os.environ.get("IMGGEN_NO_WATCHDOG"):
    threading.Thread(target=_train_vm_watchdog, daemon=True).start()


# ------------------------------------------------------------ catalog (models + LoRAs)
def push_tokens_to_vm():
    """Give a GPU that has just become ready the download tokens. A GPU gets them in its environment only when
    this backend starts it; one it joins or resumes (after a restart, or started elsewhere) has none, and every
    Civitai download then fails with 403."""
    tokens = {k: SECRETS.get(k) for k in Secrets.KEYS}
    if any(tokens.values()):
        background(lambda: send_to_vm("POST", "/secrets", {k: v for k, v in tokens.items() if v},
                                      "Giving the GPU the download tokens"), "Download tokens")


def _vm_ensure_loras(params):
    """Sends the job's LoRAs to the GPU first: one added while the GPU was starting, or whose update did not
    get there, is otherwise "Unknown LoRA" on the GPU. Adding one the GPU already has changes nothing."""
    loras = {l["name"]: l for l in CATALOG.listing()["loras"]}
    for x in params.get("loras") or []:
        e = loras.get(x.get("name") if isinstance(x, dict) else x)
        if e:
            send_to_vm("POST", "/add", {"kind": "loras", "name": e["name"], "source": e["source"], "arch": e["arch"],
                                        "weight": e.get("default_weight", 1.0),
                                        **{k: e[k] for k in WAN14_FIELDS if e.get(k)}},
                       "Sending the LoRAs")


def push_to_vm(path, body):
    """Apply a catalog change to the running GPU too (best effort)."""
    if B.state == "ready":
        background(lambda: send_to_vm("POST", path, body, "Updating the GPU's catalog"), "Catalog update")


def _catalog_add(kind, body, replace=False):
    try:
        entry = CATALOG.add(kind, body.get("name"), body.get("source", ""), body.get("arch", "sdxl"),
                            body.get("weight", body.get("default_weight", 1.0)), replace=replace,
                            **{k: body.get(k) for k in ("trigger_words", "base_model", "title", "civitai_url",
                                                        "size_mb", "vae", "family", "category") + WAN14_FIELDS})
    except KeyError as e:
        raise HTTPException(409, e.args[0])
    except ValueError as e:
        raise HTTPException(400, str(e))
    push_to_vm("/add", {"kind": kind, "name": entry["name"], "source": entry["source"], "arch": entry["arch"],
                        "weight": entry.get("default_weight", 1.0), **{k: entry[k] for k in WAN14_FIELDS if k in entry}})
    return entry


@app.get("/api/catalog", dependencies=[Depends(auth)])
def catalog():
    """Every model and LoRA, with source, type, trigger words and Civitai link."""
    return CATALOG.listing(everything=True)


STATS_FILE = DATA / "civitai_stats.json"
STATS_MAX_AGE = 24 * 3600
_stats_lock = threading.Lock()


def _civitai_ref(e):
    """(host, model id) of a catalog entry's Civitai page, or None."""
    for t in (e.get("civitai_url"), e.get("source")):
        if t and "civitai" in str(t):
            try:
                mid, _, host = civitai.parse_ref(str(t))
            except civitai.CivitaiError:
                continue
            if mid:
                return host, mid
    return None


def _refresh_stats():
    """Fetches downloads and thumbs up/down from Civitai for every model and LoRA with a Civitai page."""
    if not _stats_lock.acquire(blocking=False):
        return
    try:
        listing = CATALOG.listing(everything=True)
        by_host = {}
        for e in listing["models"] + listing["loras"]:
            if (ref := _civitai_ref(e)):
                by_host.setdefault(ref[0], set()).add(ref[1])
        tokens = {k: SECRETS.get(k) for k in ("civitai_token", "civitai_red_token")}
        got = {}
        for host, ids in by_host.items():
            try:
                for mid, st in civitai.stats(host, ids, civitai.token_for(host, tokens)).items():
                    got[f"{host}:{mid}"] = st
            except civitai.CivitaiError as e:
                event("warn", "catalog", f"Civitai numbers from {host}: {e}")
        if got:
            STATS_FILE.write_text(json.dumps({"updated": time.time(), "by_id": got}))
    except Exception:
        traceback.print_exc()
    finally:
        _stats_lock.release()


@app.get("/api/catalog/stats", dependencies=[Depends(auth)])
def catalog_stats(refresh: int = 0):
    """{stats: {name: {downloads, up, down}}, updated, refreshing}: Civitai's downloads and thumbs up (likes) and
    down for the models and LoRAs, by catalog name. Kept for a day; refresh=1 fetches them again now."""
    try:
        saved = json.loads(STATS_FILE.read_text())
    except (OSError, ValueError):
        saved = {}
    old = time.time() - saved.get("updated", 0) > STATS_MAX_AGE
    if refresh or old:
        threading.Thread(target=_refresh_stats, daemon=True).start()
    by_id, out = saved.get("by_id") or {}, {}
    listing = CATALOG.listing(everything=True)
    for e in listing["models"] + listing["loras"]:
        if (ref := _civitai_ref(e)) and (st := by_id.get(f"{ref[0]}:{ref[1]}")):
            out[e["name"]] = st
    return {"stats": out, "updated": saved.get("updated"), "refreshing": bool(refresh or old) or _stats_lock.locked()}


@app.post("/api/catalog/models", dependencies=[Depends(auth)])
def catalog_add_model(body: dict = Body(...)):
    """{name, source, arch: sdxl|sd15, vae?} source: HF repo owner/name, or a .safetensors link."""
    return _catalog_add("models", body, bool(body.get("replace")))


@app.post("/api/catalog/loras", dependencies=[Depends(auth)])
def catalog_add_lora(body: dict = Body(...)):
    """{name, source, arch, weight, trigger_words?: [..]}"""
    return _catalog_add("loras", body, bool(body.get("replace")))


def _words(body):
    """The keywords the user typed for a LoRA (comma-separated text or a list), replacing the site's."""
    w = body.get("trigger_words")
    if w is None:
        return {}
    if isinstance(w, str):
        w = w.split(",")
    return {"trigger_words": [x.strip() for x in w if str(x).strip()][:20]}


@app.post("/api/catalog/civitai", dependencies=[Depends(auth)])
def catalog_add_civitai(body: dict = Body(...)):
    """{url, name?, weight?, category?, trigger_words?, dry_run?} Looks the link up on Civitai, civitai.com or civitai.red (checkpoint or LoRA, SDXL or SD 1.5)
    and adds it. With dry_run it only returns what it would add."""
    try:
        kind, suggested, entry = civitai.resolve(body.get("url", ""), {k: SECRETS.get(k) for k in ("civitai_token", "civitai_red_token")})
    except civitai.CivitaiError as e:
        raise HTTPException(400, str(e))
    if search.blocked(entry.get("title") or ""):
        raise HTTPException(400, "That model can't be added here (real people, characters, minors or school themes).")
    name = (body.get("name") or suggested).strip()
    result = {"kind": kind, "name": name, **entry, "token_set": SECRETS.status()["civitai_token"] or SECRETS.status()["civitai_red_token"]}
    if kind == "loras":
        result["default_weight"] = float(body.get("weight", 1.0))
    if body.get("dry_run"):
        return result
    added = _catalog_add(kind, {**entry, "name": name, "weight": body.get("weight", 1.0),
                                **({"category": body["category"]} if body.get("category") else {}), **_words(body)},
                         bool(body.get("replace")))
    return {"kind": kind, **added, "token_set": result["token_set"]}


@app.get("/api/search", dependencies=[Depends(auth)])
def search_models(q: str = "", source: str = "civitai_red", kind: str = "loras", cursor: str = "", video: str = ""):
    """Find LoRAs or checkpoints on civitai (civitai.com), civitai_red (civitai.red) or hf (Hugging Face).
    video: video (Wan 2.2) LoRAs only: all (or true), 5b (small) or 14b (big).
    Only what the server can run is listed; real people, minors and characters are left out.
    -> {items: [{source, id, kind, name, suggested_name, creator, nsfw, downloads, likes, tags, thumb, page,
    versions: [{id, name, base_model, family, size_mb, trigger_words, thumb, url}]}], next: cursor?}
    Add one with POST /api/catalog/civitai {url: version url, category} or /api/catalog/hf {repo, kind, category}."""
    if kind not in ("loras", "models"):
        raise HTTPException(400, "kind must be loras or models.")
    try:
        if source == "hf":
            return search.search_hf(q, kind, SECRETS.get("hf_token"), video=video if kind == "loras" else None)
        if source not in ("civitai", "civitai_red"):
            raise HTTPException(400, "source must be civitai, civitai_red or hf.")
        host = "civitai.com" if source == "civitai" else "civitai.red"
        tokens = {k: SECRETS.get(k) for k in ("civitai_token", "civitai_red_token")}
        return search.search_civitai(host, q, kind, civitai.token_for(host, tokens), cursor or None,
                                     video=video if kind == "loras" else None)
    except search.SearchError as e:
        raise HTTPException(400, str(e))


@app.post("/api/catalog/hf", dependencies=[Depends(auth)])
def catalog_add_hf(body: dict = Body(...)):
    """{repo, kind: loras|models, name?, weight?, category?, trigger_words?, dry_run?} Adds a Hugging Face repo: a diffusers
    checkpoint is loaded from the repo, a LoRA or single-file checkpoint from its .safetensors file."""
    kind = body.get("kind", "loras")
    if kind not in ("loras", "models"):
        raise HTTPException(400, "kind must be loras or models.")
    try:
        suggested, entry = search.hf_entry(str(body.get("repo") or "").strip(), kind, SECRETS.get("hf_token"))
    except search.SearchError as e:
        raise HTTPException(400, str(e))
    name = (body.get("name") or suggested).strip()
    if body.get("dry_run"):
        return {"kind": kind, "name": name, **entry}
    return {"kind": kind, **_catalog_add(kind, {**entry, "name": name, "weight": body.get("weight", 1.0),
                                                **({"category": body["category"]} if body.get("category") else {}), **_words(body)},
                                         bool(body.get("replace")))}


@app.patch("/api/catalog/{kind}/{name}", dependencies=[Depends(auth)])
@app.post("/api/catalog/{kind}/{name}", dependencies=[Depends(auth)])  # for clients without PATCH
def catalog_update(kind: str, name: str, body: dict = Body(...)):
    """{default_weight?, trigger_words?, arch?, family?, category?} category: sex, bdsm, hentai, pixg, gore or any. family: sdxl, pony, illustrious, sd15, wan5b, any or auto."""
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
    return CATALOG.listing(everything=True)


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
    if "start_with" in body:
        if body["start_with"] not in START_WITH:
            raise HTTPException(400, "start_with is pictures or agent.")
        B.settings["start_with"] = body["start_with"]
    for k in ("high_mem", "fallback"):  # high-RAM machine; try smaller GPUs when the one asked for isn't free
        if k in body:
            B.settings[k] = bool(body[k])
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


FAVS = favs.Favs(DATA / "favorites.json")
RATINGS = favs.Ratings(DATA / "ratings.json")
ALBUMS = albums.Albums(DATA / "albums.json")
AUTO_ALBUMS = autoalbums.AutoAlbums(DATA / "auto_albums.json")


def auto_sort(names, rules=None, moved=None):
    """Puts gallery pictures into the albums of the owner's auto-album rules (made when first needed), and takes
    the ones it sorted out of catch-all albums (moved, a dict, gets {album: how many left it}).
    -> {album: how many were added}."""
    rules = AUTO_ALBUMS.get()["rules"] if rules is None else rules
    files = [IMAGES / n for n in names if NAME_RE.match(n) and n.endswith(".png") and (IMAGES / n).is_file()]
    found = AUTO_ALBUMS.match(rules, [(p.name, image_meta(p)) for p in files])
    by_name = {a["name"].lower(): a["id"] for a in ALBUMS.listing()}
    added = {}
    for album, items in found.items():
        aid = by_name.get(album.lower())
        if not aid:
            aid = by_name[album.lower()] = ALBUMS.create(album)["id"]
        before = len(ALBUMS.get(aid)["items"])
        added[album] = len(ALBUMS.change(aid, add=items)["items"]) - before
    if moved is not None:
        moved.update(untidy(n for items in found.values() for n in items))
    return added


# Catch-all albums ("Agent", "Mix"...): a picture the rules sort into a real album is taken out of them.
CATCH_ALL = {"agent", "mix", "mixed", "misc", "miscellaneous", "various", "random", "general", "other", "others",
             "all", "new", "workflow", "pictures", "photos", "images", "gallery", "unsorted", "inbox"}


def is_catch_all(name):
    return " ".join(re.sub(r"[^a-z0-9 ]+", " ", str(name or "").lower()).split()) in CATCH_ALL


def untidy(names):
    """Takes these pictures out of the catch-all albums -> {album: how many left it}. An album left empty goes."""
    names, out = set(names), {}
    if not names:
        return out
    for a in ALBUMS.listing():
        if not is_catch_all(a["name"]):
            continue
        items = ALBUMS.get(a["id"])["items"]
        gone = [n for n in items if n in names]
        if gone:
            out[a["name"]] = len(gone)
            if len(gone) == len(items):
                ALBUMS.delete(a["id"])
            else:
                ALBUMS.change(a["id"], remove=gone)
    return out


@app.get("/api/auto-albums", dependencies=[Depends(auth)])
def get_auto_albums():
    """{enabled: sort each workflow's pictures when it ends, rules: [{album, words: [...], not: [...]}]}"""
    return AUTO_ALBUMS.get()


@app.put("/api/auto-albums", dependencies=[Depends(auth)])
def put_auto_albums(body: dict = Body(...)):
    """{enabled, rules} -> the saved rules. A picture goes into a rule's album when one of its words starts a word
    in the prompt or LoRA names (any case) and none of its "not" words does."""
    try:
        return AUTO_ALBUMS.put(body)
    except ValueError as e:
        raise HTTPException(400, str(e))


@app.post("/api/auto-albums/run", dependencies=[Depends(auth)])
def run_auto_albums(body: dict = Body(default={})):
    """{days?: 2 (today and yesterday; 1: today; leave out: the whole gallery), tz?: the viewer's getTimezoneOffset}
    Applies the rules now -> {added: {album: n}, moved: {catch-all album: n taken out}, checked: pictures looked at}."""
    files = list(IMAGES.glob("*.png"))
    days = body.get("days")
    if days:
        try:
            days, tz = max(1, min(int(days), 366)), body.get("tz")
            lo = day_span("today", None if tz is None else int(tz))[0] - (days - 1) * 86400
        except (TypeError, ValueError):
            raise HTTPException(400, "days and tz must be numbers.")
        files = [p for p in files if p.stat().st_mtime >= lo]
    moved = {}
    return {"added": auto_sort([p.name for p in files], moved=moved), "moved": moved, "checked": len(files)}

# Starter prompt templates ({slot}s are filled in the apps; a {character} slot takes one from the Cast).
_LIGHT = ["golden hour", "soft window light", "neon night", "candlelight", "overcast daylight"]
_CAMERA = ["35mm photo", "close-up portrait", "full body shot", "cinematic wide shot"]
TEMPLATE_SEED = [
    {"name": "Portrait", "kind": "image", "mode": "any",
     "prompt": "{character}, {outfit}, in {place}, {light}, {camera}, photorealistic, sharp focus",
     "slots": {"outfit": ["a black evening dress", "a white shirt", "lingerie", "a leather jacket"],
               "place": ["a hotel room", "a rooftop bar", "a beach", "a library"], "light": _LIGHT, "camera": _CAMERA}},
    {"name": "Couple", "kind": "image", "mode": "sex",
     "prompt": "{character} and {partner}, adults, {action}, in {place}, {light}, {camera}, photorealistic",
     "slots": {"partner": ["a tall man in his thirties", "a woman in her thirties"],
               "action": ["embracing", "kissing", "dancing close"],
               "place": ["a candlelit bedroom", "a hotel suite", "a beach at sunset"], "light": _LIGHT, "camera": _CAMERA}},
    {"name": "Leather and lace", "kind": "image", "mode": "bdsm",
     "prompt": "{character}, consenting adult, {outfit}, in {place}, {light}, {camera}, photorealistic",
     "slots": {"outfit": ["black leather harness", "a latex corset", "lace and cuffs"],
               "place": ["a dark studio", "a red-lit room"], "light": ["dramatic rim light", "red neon", "candlelight"],
               "camera": _CAMERA}},
    {"name": "Slow scene", "kind": "video", "mode": "any",
     "prompt": "{character} {action} in {place}, {light}, slow camera {move}",
     "slots": {"action": ["turns and smiles", "walks toward the camera", "lets her hair down"],
               "place": ["a sunlit room", "a city street at night", "a beach"], "light": _LIGHT,
               "move": ["push-in", "orbit", "pan"]}},
]
PRESET_SEED = [
    {"name": "Her point of view", "text": "Write in the first person, from her point of view."},
    {"name": "Slow build", "text": "A slow build: plenty of tension and flirting before anything happens."},
    {"name": "Lots of dialogue", "text": "Lots of dialogue; let the characters talk."},
]
CAST = jsonstore.JsonList(DATA / "characters.json")
TEMPLATES = jsonstore.JsonList(DATA / "templates.json", seed=TEMPLATE_SEED)
PRESETS = jsonstore.JsonList(DATA / "presets.json", seed=PRESET_SEED)
CHATS = jsonstore.JsonList(DATA / "chats.json")


@app.get("/api/chats", dependencies=[Depends(auth)])
def list_chats():
    """Saved chats, newest first: [{id, title, mode, character (its name), model, count, created, updated}]."""
    return {"chats": sorted((chats.summary(c) for c in CHATS.list()), key=lambda c: -(c["updated"] or 0))}


@app.get("/api/chats/{cid}", dependencies=[Depends(auth)])
def get_chat(cid: str):
    """The whole saved chat: {id, title, mode, character, model, messages, created, updated}."""
    c = CHATS.get(cid)
    if not c:
        raise HTTPException(404, "Unknown saved chat.")
    return c


@app.post("/api/chats", dependencies=[Depends(auth)])
def save_chat(body: dict = Body(...)):
    """{id?, title?, mode: roleplay|plain, character?: {name, persona, scenario, greeting, userName}, model?,
    messages: [{role: user|assistant, content}]} -> the summary. With the id of a saved chat it is updated
    (an unknown id saves a new one). Needs no GPU."""
    old = CHATS.get(str(body.get("id") or "")) if body.get("id") else None
    try:
        rec = chats.clean(body, old)
    except ValueError as e:
        raise HTTPException(400, str(e))
    if old and "title" not in body:
        rec["title"] = old["title"]
    return chats.summary(CHATS.upsert(rec))


@app.post("/api/chats/import", dependencies=[Depends(auth)])
def import_chat(body: dict = Body(...)):
    """{text: a chat saved as .txt by ImageGen, title?} -> the summary of a new saved chat. A role play keeps
    its character's name, scenario and first message (the persona is not in the file: add it in Edit)."""
    text = str(body.get("text") or "")
    if len(text) > 3_000_000:
        raise HTTPException(400, "This file is too big.")
    try:
        rec = chats.clean(chats.parse_txt(text, [m["name"] for m in llm_view()], body.get("title")))
    except ValueError as e:
        raise HTTPException(400, str(e))
    return chats.summary(CHATS.upsert(rec))


@app.api_route("/api/chats/{cid}", methods=["PATCH", "POST"], dependencies=[Depends(auth)])  # POST: Android
def rename_chat(cid: str, body: dict = Body(...)):
    """{title} -> the summary."""
    c = CHATS.get(cid)
    if not c:
        raise HTTPException(404, "Unknown saved chat.")
    t = " ".join(str(body.get("title") or "").split())[:80]
    if not t:
        raise HTTPException(400, "Write a title.")
    c["title"] = t
    return chats.summary(CHATS.upsert(c))


@app.delete("/api/chats/{cid}", dependencies=[Depends(auth)])
def delete_chat(cid: str):
    if not CHATS.delete(cid):
        raise HTTPException(404, "Unknown saved chat.")
    return {"ok": True}


def _clean_template(t):
    name = " ".join(str(t.get("name") or "").split())[:60]
    prompt = str(t.get("prompt") or "").strip()[:2000]
    if not name or not prompt:
        raise HTTPException(400, "A template needs a name and a prompt.")
    for txt in [prompt] + [str(v) for vs in (t.get("slots") or {}).values() for v in (vs or [])]:
        if m := story.MINOR_RE.search(txt):
            raise HTTPException(400, f'Templates are for adults only ("{m.group(0)}").')
    slots = {k: [str(v)[:200] for v in ((t.get("slots") or {}).get(k) or [])][:30] for k in story.slots_of(prompt)}
    out = {"name": name, "prompt": prompt, "slots": slots,
           "kind": t.get("kind") if t.get("kind") in ("image", "video") else "image",
           "mode": t.get("mode") if t.get("mode") in promptai.MODES + ("any",) else "any"}
    for k in ("negative", "model", "size", "shape"):
        if t.get(k):
            out[k] = str(t[k])[:1000]
    if isinstance(t.get("loras"), dict):
        out["loras"] = {str(k): float(v) for k, v in t["loras"].items()}
    if t.get("id"):
        out["id"] = str(t["id"])
    return out


def _clean_character(c):
    try:
        c = story.validate_character(c)
        story.check(story.character_text(c), "", "")
    except (ValueError, promptai.PromptAIError) as e:
        raise HTTPException(400, str(e))
    return c


def _clean_preset(p):
    name = " ".join(str(p.get("name") or "").split())[:60]
    text = str(p.get("text") or "").strip()[:2000]
    if not name or not text:
        raise HTTPException(400, "A preset needs a name and its instructions.")
    try:
        story.check(text, "", "")
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    return {"name": name, "text": text, **({"id": str(p["id"])} if p.get("id") else {})}


def _crud(path, store, clean, what):
    """GET /api/<path> -> {<path>: [...]}; POST adds a record (or replaces the one with its id); DELETE /<id>."""
    def _list():
        return {path: store.list()}

    def _save(body: dict = Body(...)):
        item = clean(body)
        if item.get("id") and not store.get(item["id"]):
            raise HTTPException(404, f"Unknown {what}.")
        return store.upsert(item)

    def _delete(iid: str):
        if not store.delete(iid):
            raise HTTPException(404, f"Unknown {what}.")
        return {"ok": True}

    app.add_api_route(f"/api/{path}", _list, methods=["GET"], dependencies=[Depends(auth)], name=f"list_{path}")
    app.add_api_route(f"/api/{path}", _save, methods=["POST"], dependencies=[Depends(auth)], name=f"save_{path}")
    app.add_api_route(f"/api/{path}/{{iid}}", _delete, methods=["DELETE"], dependencies=[Depends(auth)],
                      name=f"delete_{path}")


_crud("characters", CAST, _clean_character, "character")

# Role-play characters for the Chat tab (persona, scenario, greeting), shared by the web app and the phone.
# Ids come from the apps (a saved chat names its character by id), so a new id is kept as given.
ROLEPLAY = jsonstore.JsonList(DATA / "roleplay.json")
_RP_ID = re.compile(r"^[A-Za-z0-9_-]{1,40}$")


def _clean_roleplay(c):
    def txt(k, n):
        return str(c.get(k) or "").strip()[:n]
    out = {"id": str(c.get("id") or ""), "name": " ".join(txt("name", 60).split()), "persona": txt("persona", 8000),
           "scenario": txt("scenario", 4000), "greeting": txt("greeting", 4000),
           "userName": " ".join(txt("userName", 40).split()) or "You", "updated": time.time()}
    if not _RP_ID.match(out["id"]):
        out["id"] = uuid.uuid4().hex[:10]
    if not out["name"]:
        raise HTTPException(400, "The character needs a name.")
    try:
        promptai.refuse_minors(out["name"], out["persona"], out["scenario"], out["greeting"])
    except promptai.PromptAIError as e:
        raise HTTPException(400, str(e))
    return out


@app.get("/api/roleplay", dependencies=[Depends(auth)])
def roleplay_list():
    return {"roleplay": ROLEPLAY.list()}


@app.post("/api/roleplay", dependencies=[Depends(auth)])
def roleplay_save(body: dict = Body(...)):
    """Adds or replaces a role-play character; its id stays as the app made it."""
    return ROLEPLAY.upsert(_clean_roleplay(body), keep_id=True)


@app.delete("/api/roleplay/{iid}", dependencies=[Depends(auth)])
def roleplay_delete(iid: str):
    if not ROLEPLAY.delete(iid):
        raise HTTPException(404, "Unknown character.")
    return {"ok": True}
_crud("templates", TEMPLATES, _clean_template, "template")
_crud("presets", PRESETS, _clean_preset, "preset")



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


def day_span(which, tz=None, now=None):
    """(start, end) epoch seconds of "today" or "yesterday" in the viewer's time zone.
    tz: minutes behind UTC, as JavaScript's getTimezoneOffset gives it (Athens in winter: -120); None: the server's."""
    now = time.time() if now is None else now
    if tz is None:
        lt = time.localtime(now)
        start = time.mktime((lt.tm_year, lt.tm_mon, lt.tm_mday, 0, 0, 0, 0, 0, -1))
    else:
        shift = -int(tz) * 60
        start = (now + shift) // 86400 * 86400 - shift
    if which == "yesterday":
        return start - 86400, start
    return start, start + 86400


@app.get("/api/images", dependencies=[Depends(auth)])
def images(offset: int = 0, limit: int = 100, kind: str = "all", q: str = "", album: str = "", sort: str = "new",
           tz: int | None = None):
    """Newest first (sort=best: most stars first, then newest); kind: all | image | video | fav (favourites);
    q: words that must all be in the prompt; album: an album's id, "none" (in no album), "today" or "yesterday"
    (made that day, any album; tz: the viewer's getTimezoneOffset in minutes) or empty (any)."""
    globs = {"image": ["*.png"], "video": ["*.mp4"]}.get(kind, ["*.png", "*.mp4"])
    files = sorted([p for g in globs for p in IMAGES.glob(g)], key=lambda p: p.stat().st_mtime, reverse=True)
    fav = FAVS.get()
    if kind == "fav":
        files = [p for p in files if p.name in fav]
    if album in ("today", "yesterday"):
        lo, hi = day_span(album, tz)
        files = [p for p in files if lo <= p.stat().st_mtime < hi]
    elif album:
        try:
            keep = ALBUMS.in_any() if album == "none" else ALBUMS.members(album)
        except LookupError:
            raise HTTPException(404, "No such album.")
        files = [p for p in files if (p.name not in keep) == (album == "none")]
    if q.strip():
        files = [p for p in files if favs.matches(image_meta(p), q)]
    stars = RATINGS.get()
    if sort == "best":
        files.sort(key=lambda p: -stars.get(p.name, 0))  # stable: newest first within the same stars
    page = files[offset:offset + limit]
    return {"total": len(files),
            "images": [{"name": p.name, "time": int(p.stat().st_mtime), "meta": image_meta(p), "fav": p.name in fav,
                        "rating": stars.get(p.name)} for p in page]}


@app.api_route("/api/images/{name}/rating", methods=["POST", "PATCH"], dependencies=[Depends(auth)])
def rate_image(name: str, body: dict = Body(default={})):
    """{rating: 1-5, or 0 to clear} -> {name, rating}: stars on a picture or video (ratings.json)."""
    image_path(name)  # 404 for an unknown name
    try:
        r = int(body.get("rating") or 0)
    except (TypeError, ValueError):
        raise HTTPException(400, "rating must be 0 to 5.")
    if not 0 <= r <= 5:
        raise HTTPException(400, "rating must be 0 to 5.")
    RATINGS.set(name, r)
    return {"name": name, "rating": r or None}


@app.post("/api/images/{name}/favorite", dependencies=[Depends(auth)])
def favorite_image(name: str, body: dict = Body(default={})):
    """{on: true|false} -> {name, fav}: a heart on a picture or video (favorites.json)."""
    image_path(name)  # 404 for an unknown name
    on = bool(body.get("on", True))
    FAVS.set(name, on)
    return {"name": name, "fav": on}


@app.get("/api/albums", dependencies=[Depends(auth)])
def list_albums():
    """[{id, name, created, count, cover}] by name; count and cover only include items still in the gallery."""
    out = ALBUMS.listing()
    for a in out:
        names = [n for n in ALBUMS.get(a["id"])["items"] if NAME_RE.match(n) and (IMAGES / n).is_file()]
        a["count"], a["cover"] = len(names), (names[-1] if names else None)
    return {"albums": out}


def _album_view(a):
    return {"id": a["id"], "name": a["name"], "created": a["created"], "count": len(a["items"]),
            "cover": a["items"][-1] if a["items"] else None}


@app.post("/api/albums", dependencies=[Depends(auth)])
def new_album(body: dict = Body(...)):
    """{name, items?: [...]} -> the album (items are gallery names to put in it)."""
    try:
        a = ALBUMS.create(body.get("name"))
    except ValueError as e:
        raise HTTPException(400, str(e))
    items = [str(n) for n in (body.get("items") or [])][:5000]
    if items:
        a = ALBUMS.change(a["id"], add=[n for n in items if NAME_RE.match(n) and (IMAGES / n).is_file()])
    return _album_view(a)


@app.patch("/api/albums/{aid}", dependencies=[Depends(auth)])
def rename_album(aid: str, body: dict = Body(...)):
    """{name} -> the album."""
    try:
        return _album_view(ALBUMS.rename(aid, body.get("name")))
    except LookupError as e:
        raise HTTPException(404, str(e))
    except ValueError as e:
        raise HTTPException(400, str(e))


@app.delete("/api/albums/{aid}", dependencies=[Depends(auth)])
def delete_album(aid: str):
    """Deletes the album only: its pictures and videos stay in the gallery."""
    try:
        ALBUMS.delete(aid)
    except LookupError as e:
        raise HTTPException(404, str(e))
    return Response(status_code=204)


@app.get("/api/albums/{aid}/zip", dependencies=[Depends(auth)])
def album_zip(aid: str):
    """The album's pictures and videos as one zip file (stored, not compressed: they are already PNG/MP4)."""
    try:
        a = ALBUMS.get(aid)
        names = [n for n in ALBUMS.members(aid) if NAME_RE.match(n) and (IMAGES / n).is_file()]
    except LookupError:
        raise HTTPException(404, "No such album.")
    if not names:
        raise HTTPException(404, "The album is empty.")
    tmp = tempfile.NamedTemporaryFile(prefix="album-", suffix=".zip", delete=False, dir=DATA)
    with zipfile.ZipFile(tmp, "w", zipfile.ZIP_STORED, allowZip64=True) as z:
        for n in names:
            z.write(IMAGES / n, n)
    tmp.close()
    safe = re.sub(r"[^A-Za-z0-9 _.-]+", "", a["name"]).strip() or "album"
    return FileResponse(tmp.name, media_type="application/zip", filename=f"{safe}.zip",
                        background=BackgroundTask(os.unlink, tmp.name))


@app.post("/api/albums/{aid}/items", dependencies=[Depends(auth)])
def album_items(aid: str, body: dict = Body(...)):
    """{add?: [...], remove?: [...]} -> the album. Unknown gallery names are skipped when adding."""
    add = [str(n) for n in (body.get("add") or [])][:5000]
    remove = [str(n) for n in (body.get("remove") or [])][:5000]
    try:
        return _album_view(ALBUMS.change(aid, add=[n for n in add if NAME_RE.match(n) and (IMAGES / n).is_file()],
                                         remove=remove))
    except LookupError as e:
        raise HTTPException(404, str(e))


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


@app.post("/api/images/delete", dependencies=[Depends(auth)])
def delete_images(body: dict = Body(...)):
    """{names: [...]} -> {deleted: [...], failed: [...]}: several gallery items at once."""
    deleted, failed = [], []
    for name in [str(n) for n in (body.get("names") or [])][:1000]:
        try:
            _delete_image_files(name)
            deleted.append(name)
        except HTTPException:
            failed.append(name)
    return {"deleted": deleted, "failed": failed}


@app.delete("/api/images/{name}", dependencies=[Depends(auth)])
def delete_image(name: str):
    _delete_image_files(name)
    return Response(status_code=204)


def _delete_image_files(name):
    p = image_path(name)
    FAVS.discard(name)
    RATINGS.discard(name)
    ALBUMS.forget(name)
    covers = [s for s in STORIES.values()
              if s.get("cover") == name or any(i.get("image") == name for i in s.get("illustrations") or [])]
    for s in covers:  # a story whose cover (or illustration) this was shows none
        if s.get("cover") == name:
            s["cover"] = None
        s["illustrations"] = [i for i in s.get("illustrations") or [] if i.get("image") != name] or None
    if covers:
        _save_stories()
    p.unlink()
    (THUMBS / (name[:-4] + ".jpg")).unlink(missing_ok=True)
    if p.suffix == ".mp4":
        p.with_suffix(".jpg").unlink(missing_ok=True)
        p.with_name(p.name + ".json").unlink(missing_ok=True)


# ---- The web app (colabimagegen/web, built with `npm run build`), served at /app/ ----
# Only static files: every call it makes goes to /api/* with the API key, like the Android app.
WEB_DIR = Path(os.environ.get("IMGGEN_WEB_DIR") or Path(__file__).resolve().parent.parent / "web" / "dist").resolve()
WEB_HEADERS = {"Referrer-Policy": "no-referrer", "X-Content-Type-Options": "nosniff", "X-Frame-Options": "DENY"}


@app.get("/", include_in_schema=False)
def root():
    return Response(status_code=307, headers={"Location": "/app/"})


@app.get("/app", include_in_schema=False)
def web_root():
    return Response(status_code=307, headers={"Location": "/app/"})


@app.get("/app/{path:path}", include_in_schema=False)
def web_app(path: str = ""):
    index = WEB_DIR / "index.html"
    if not index.is_file():
        raise HTTPException(404, "The web app is not built: run `npm ci && npm run build` in colabimagegen/web.")
    p = (WEB_DIR / path).resolve() if path else index
    if not p.is_relative_to(WEB_DIR) or not p.is_file():
        if path.startswith("assets/"):
            raise HTTPException(404, "Not found.")
        p = index  # one-page app: any other path opens the app
    cache = "public, max-age=31536000, immutable" if p.parent.name == "assets" else "no-cache"
    return FileResponse(p, headers={**WEB_HEADERS, "Cache-Control": cache})
