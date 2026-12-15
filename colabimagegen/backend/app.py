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

API_KEY = os.environ.get("IMGGEN_API_KEY", "")
if len(API_KEY) < 16:
    raise SystemExit("Set IMGGEN_API_KEY (at least 16 characters) in /etc/colabimggen.env")
GPUS = ["L4", "T4", "A100", "H100"]
SCHEDULERS = ["dpmpp_2m_karras", "dpmpp_2m_sde_karras", "euler_a", "euler", "unipc"]
NAME_RE = re.compile(r"^[A-Za-z0-9._-]{1,120}\.png$")
SETTINGS_FILE = DATA / "settings.json"
MONITOR_EVERY = float(os.environ.get("IMGGEN_MONITOR_SECONDS", "15"))
SYNC_EVERY = 120

# One `colab` call at a time: the CLI keeps its own state files.
_cli_lock = threading.RLock()
_orig_colab = imggen.colab


def _locked_colab(*a, **k):
    with _cli_lock:
        return _orig_colab(*a, **k)


imggen.colab = _locked_colab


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
    def set(self, state=None, message=None):
        with self.lock:
            if state:
                self.state = state
            if message is not None:
                self.message = message
        print(f"[{self.state}] {self.message}", flush=True)

    def start(self, gpu):
        with self.lock:
            if self.state in ("starting", "ready", "stopping"):
                raise HTTPException(409, f"Session is already {self.state}.")
            self.state, self.gpu, self.stop_requested = "starting", gpu, False
            self.message = f"Starting a {gpu} session..."
            self.started_at, self.remote = time.time(), {}
        threading.Thread(target=self._bring_up, args=(gpu,), daemon=True).start()

    def _bring_up(self, gpu):
        try:
            if not imggen.session_alive():
                self.set(message=f"Creating Colab session with a {gpu} GPU...")
                r = imggen.colab("new", "-s", imggen.SESSION, "--gpu", gpu, capture=True, timeout=900)
                if r.returncode != 0:
                    err = (r.stderr or r.stdout or "").strip()[-600:]
                    self.set("error", f"Colab refused the session ({gpu}). {err or ''}\n"
                                      "Your plan may not offer this GPU right now: try T4.")
                    return
            if self.stop_requested:
                return
            self.set(message="Uploading the image server...")
            imggen.launch_server()
            t0 = time.time()
            while time.time() - t0 < 1800 and not self.stop_requested:
                st = imggen.server_status()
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
            self.set("error", f"Start failed: {e}")

    def stop(self, reason="Stopped."):
        with self.lock:
            if self.state == "stopping":
                return
            self.stop_requested = True
            was_ready = self.state == "ready"
            self.state = "stopping"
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
            imggen.colab("stop", "-s", imggen.SESSION, capture=True, timeout=300)
        except Exception as e:
            traceback.print_exc()
            reason += f" (stop reported: {e})"
        with self.lock:
            self.remote, self.gpu, self.started_at = {}, None, None
        self.set("off", reason)

    # ------------------------------------------------------------ images
    def sync_images(self):
        res = imggen.api("GET", "/outputs")
        if res.get("offline"):
            return 0
        n = 0
        for f in res["files"]:
            if not (IMAGES / Path(f).name).exists():
                imggen.download(f)
                n += 1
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
        try:
            params = {k: v for k, v in params.items() if v not in (None, "", [])}
            r = imggen.api("POST", "/generate", params)
            if r.get("offline"):
                raise RuntimeError("The image server is not responding.")
            job["status"] = "running"
            while True:
                j = imggen.api("GET", f"/job/{r['job']}")
                job["progress"] = j.get("progress", "")
                if j["status"] in ("done", "error", "unknown"):
                    break
                time.sleep(1.5)
            if j["status"] != "done":
                raise RuntimeError(j.get("error") or "The job was lost (did the GPU restart?).")
            job["progress"] = "downloading"
            job["images"] = [imggen.download(f).name for f in j["files"]]
            job.update(status="done", seed=j.get("seed"), model=j.get("model"))
        except Exception as e:
            traceback.print_exc()
            job.update(status="error", error=str(e))
        finally:
            self.last_activity = time.time()
            for k in [k for k, v in self.jobs.items() if time.time() - v["created"] > 3600]:
                self.jobs.pop(k, None)

    # ------------------------------------------------------------ monitor (auto-stop, health, sync)
    def resume_if_running(self):
        try:
            if imggen.session_alive():
                st = imggen.server_status()
                if not st.get("offline") and st.get("status") == "ready":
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
                    self.stop(f"Stopped automatically after {minutes:g} minutes without use.")
            except Exception as e:
                traceback.print_exc()
                self.set(message=f"Monitor: {e}")

    def idle_seconds(self):
        if any(j["status"] in ("queued", "running") for j in self.jobs.values()):
            return 0
        local = time.time() - self.last_activity
        return min(local, self.remote.get("idle_seconds", local))

    def snapshot(self):
        r = self.remote
        minutes = self.settings["auto_stop_minutes"]
        idle = self.idle_seconds() if self.state == "ready" else 0
        return {
            "state": self.state, "message": self.message, "gpu": self.gpu, "gpus": GPUS,
            "started_at": self.started_at, "auto_stop_minutes": minutes,
            "idle_minutes": round(idle / 60, 1),
            "stops_in_minutes": round(max(0, minutes * 60 - idle) / 60, 1) if minutes > 0 and self.state == "ready"
            else None,
            "model": r.get("model"), "status": r.get("status"), "gpu_info": r.get("gpu"),
            **CATALOG.state_view(), "defaults": r.get("defaults") or CATALOG.vm_config()["defaults"],
            "schedulers": r.get("schedulers") or SCHEDULERS, "ui_url": r.get("ui_url"), "ui_user": r.get("ui_user"),
            "ui_password": r.get("ui_password"),
            "jobs_running": sum(j["status"] in ("queued", "running") for j in self.jobs.values()),
        }


B = Backend()
app = FastAPI(title="Colab ImageGen backend")


def auth(request: Request):
    h = request.headers.get("authorization", "")
    token = h[7:] if h.lower().startswith("bearer ") else ""
    if not hmac.compare_digest(token.encode(), API_KEY.encode()):
        time.sleep(1)  # slows down guessing
        raise HTTPException(401, "Wrong API key.")


@app.on_event("startup")
def _startup():
    threading.Thread(target=B.monitor, daemon=True).start()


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
    """{url, name?, weight?, dry_run?} Looks the link up on Civitai (checkpoint or LoRA, SDXL or SD 1.5)
    and adds it. With dry_run it only returns what it would add."""
    try:
        kind, suggested, entry = civitai.resolve(body.get("url", ""), SECRETS.get("civitai_token"))
    except civitai.CivitaiError as e:
        raise HTTPException(400, str(e))
    name = (body.get("name") or suggested).strip()
    result = {"kind": kind, "name": name, **entry, "token_set": SECRETS.status()["civitai_token"]}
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
    """{default_weight?, trigger_words?, arch?}"""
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
    """{civitai_token?, hf_token?} An empty string removes a token."""
    changed = {}
    for k in ("civitai_token", "hf_token"):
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
    files = sorted(IMAGES.glob("*.png"), key=lambda p: p.stat().st_mtime, reverse=True)
    page = files[offset:offset + limit]
    return {"total": len(files),
            "images": [{"name": p.name, "time": int(p.stat().st_mtime), "meta": image_meta(p)} for p in page]}


@app.get("/api/images/{name}", dependencies=[Depends(auth)])
def image_file(name: str):
    return FileResponse(image_path(name), media_type="image/png")


@app.get("/api/images/{name}/thumb", dependencies=[Depends(auth)])
def image_thumb(name: str):
    src = image_path(name)
    t = THUMBS / (name[:-4] + ".jpg")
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
    return Response(status_code=204)
