"""LoRA training jobs: the pictures and captions kept on this server, until the GPU trains on them.

A job starts as a draft (name, trigger word, base model, pictures with captions). Start packs it into a
zip that goes to the GPU, where remote/train_lora.py trains it; the finished LoRA comes back here and joins
the catalog. Kept in IMGGEN_DATA/train: one folder per job, and jobs.json.
"""
import hashlib
import hmac
import io
import json
import re
import shutil
import threading
import time
import uuid
import zipfile
from pathlib import Path

from PIL import Image, ImageOps

NAME_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,59}$")
TRIGGER_RE = re.compile(r"^[A-Za-z0-9_]{2,40}$")
FILE_RE = re.compile(r"^img_\d{3}\.(jpg|png)$")
MAX_IMAGES = 150
MAX_BYTES = 30 << 20
MAX_SIDE = 2048
RUNNING = ("starting", "uploading", "preparing", "loading", "caching", "training", "saving")
# How hard to train: total steps for a set of pictures. More pictures need more steps, up to a cap.
STRENGTHS = {"quick": (60, 800, 1500), "normal": (100, 1500, 3000), "strong": (150, 2500, 4500)}
CATEGORIES = ("sex", "bdsm", "pixg", "presex", "ansex", "hesex", "gore", "any")


def steps_for(strength, n_images):
    per, low, high = STRENGTHS.get(strength, STRENGTHS["normal"])
    return max(low, min(high, per * max(1, n_images)))


def caption_for(job, file):
    """The caption an image trains with: its own text, else the job's; the trigger word always first."""
    text = (job.get("captions") or {}).get(file) or job.get("caption") or ""
    text = text.strip().strip(",").strip()
    trig = job["trigger"]
    if re.search(r"(?<![\w])" + re.escape(trig) + r"(?![\w])", text):
        return text
    return f"{trig}, {text}" if text else trig


def sign(key, name):
    """The signature in a trained LoRA's download link: only that file, only with this server's key."""
    return hmac.new(key.encode(), f"lora:{name}".encode(), hashlib.sha256).hexdigest()[:32]


def check_sig(key, name, sig):
    return hmac.compare_digest(sign(key, name), sig or "")


class Store:
    def __init__(self, folder: Path):
        self.dir = folder
        self.dir.mkdir(parents=True, exist_ok=True)
        self.file = self.dir / "jobs.json"
        self.lock = threading.RLock()
        try:
            self.jobs = json.loads(self.file.read_text())
        except (OSError, ValueError):
            self.jobs = {}

    def save(self):
        with self.lock:
            tmp = self.file.with_suffix(".tmp")
            tmp.write_text(json.dumps(self.jobs))
            tmp.replace(self.file)

    def folder(self, jid):
        return self.dir / jid

    def get(self, jid):
        j = self.jobs.get(jid)
        if j is None:
            raise LookupError("No such training.")
        return j

    def view(self, j):
        v = {k: x for k, x in j.items() if k not in ("cancel",)}
        v["image_count"] = len(j.get("images") or [])
        v["steps"] = j.get("steps") or steps_for(j.get("strength"), v["image_count"])
        return v

    def listing(self):
        return [self.view(j) for j in sorted(self.jobs.values(), key=lambda j: -j["created"])]

    def create(self, fields, taken_names):
        jid = uuid.uuid4().hex[:10]
        j = {"id": jid, "created": time.time(), "status": "draft", "images": [], "captions": {}}
        self.update(j, fields, taken_names, new=True)
        with self.lock:
            self.jobs[jid] = j
            self.folder(jid).mkdir(parents=True, exist_ok=True)
            self.save()
        return j

    def update(self, j, fields, taken_names, new=False):
        """Validates and applies name, trigger, caption, model, strength, rank, resolution, category, captions."""
        if not new and j["status"] != "draft" and j["status"] not in ("error", "cancelled", "done"):
            raise ValueError("This training is running: stop it first.")
        if "name" in fields or new:
            name = str(fields.get("name") or "").strip()
            if not NAME_RE.match(name):
                raise ValueError("Name: letters, digits, '.', '_' or '-', up to 60 characters.")
            if name in taken_names and name != j.get("name"):
                raise ValueError(f"A LoRA named '{name}' already exists: pick another name.")
            j["name"] = name
        if "trigger" in fields or new:
            trig = str(fields.get("trigger") or "").strip()
            if not TRIGGER_RE.match(trig):
                raise ValueError("Trigger word: one made-up word of letters, digits or _, e.g. r3dl4tex.")
            j["trigger"] = trig
        if "caption" in fields or new:
            j["caption"] = str(fields.get("caption") or "").strip()[:500]
        if "model" in fields or new:
            j["model"] = str(fields.get("model") or "")
        for k, allowed, default in (("strength", tuple(STRENGTHS), "normal"), ("category", CATEGORIES, "sex")):
            if k in fields or new:
                v = fields.get(k) or default
                if v not in allowed:
                    raise ValueError(f"{k} must be one of {', '.join(allowed)}.")
                j[k] = v
        if "rank" in fields or new:
            r = int(fields.get("rank") or 16)
            if r not in (8, 16, 32):
                raise ValueError("rank must be 8, 16 or 32.")
            j["rank"] = r
        if "resolution" in fields or new:
            r = int(fields.get("resolution") or 1024)
            if r not in (768, 1024):
                raise ValueError("resolution must be 768 or 1024.")
            j["resolution"] = r
        if "captions" in fields:
            caps = fields.get("captions") or {}
            if not isinstance(caps, dict):
                raise ValueError("captions must be {file: text}.")
            for f, t in caps.items():
                if f in j["images"]:
                    t = str(t or "").strip()[:500]
                    if t:
                        j["captions"][f] = t
                    else:
                        j["captions"].pop(f, None)
        return j

    def add_image(self, j, data: bytes):
        """Saves one picture (any common format, up to 30 MB), turned upright, at most 2048 px."""
        if j["status"] in RUNNING:
            raise ValueError("This training is running: stop it first.")
        if len(j["images"]) >= MAX_IMAGES:
            raise ValueError(f"Up to {MAX_IMAGES} pictures.")
        if len(data) > MAX_BYTES:
            raise ValueError("That picture is too big (over 30 MB).")
        try:
            with Image.open(io.BytesIO(data)) as im:
                im = ImageOps.exif_transpose(im).convert("RGB")
        except Exception:
            raise ValueError("That file is not a picture.")
        if min(im.size) < 256:
            raise ValueError("That picture is too small (under 256 px).")
        im.thumbnail((MAX_SIDE, MAX_SIDE), Image.LANCZOS)
        with self.lock:
            n = 1 + max([int(f[4:7]) for f in j["images"]] or [0])
            name = f"img_{n:03d}.jpg"
            im.save(self.folder(j["id"]) / name, quality=95)
            j["images"].append(name)
            self.save()
        return name

    def remove_image(self, j, file):
        if j["status"] in RUNNING:
            raise ValueError("This training is running: stop it first.")
        if file not in j["images"]:
            raise LookupError("No such picture.")
        with self.lock:
            j["images"].remove(file)
            j["captions"].pop(file, None)
            (self.folder(j["id"]) / file).unlink(missing_ok=True)
            self.save()

    def image_file(self, j, file):
        if not FILE_RE.match(file or "") or file not in j["images"]:
            raise LookupError("No such picture.")
        return self.folder(j["id"]) / file

    def zip(self, j):
        """The dataset for the GPU: every picture with its caption in a .txt next to it."""
        path = self.folder(j["id"]) / "dataset.zip"
        with zipfile.ZipFile(path, "w", zipfile.ZIP_STORED) as z:
            for f in j["images"]:
                z.write(self.folder(j["id"]) / f, f)
                z.writestr(Path(f).stem + ".txt", caption_for(j, f))
        return path

    def delete(self, jid):
        with self.lock:
            j = self.get(jid)
            if j["status"] in RUNNING:
                raise ValueError("This training is running: stop it first.")
            shutil.rmtree(self.folder(jid), ignore_errors=True)
            self.jobs.pop(jid, None)
            self.save()
