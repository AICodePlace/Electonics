#!/usr/bin/env python3
"""Image generation server. Runs on the Colab GPU VM, started by bootstrap.sh.

Keeps one pipeline in GPU memory: a Stable Diffusion image model, or a Wan 2.2 video model
(text-to-video and image-to-video). Serves it two ways:
  * Gradio web UI on 127.0.0.1:7860, published through a Cloudflare quick tunnel
    (or a Gradio share link), protected by a username and password.
  * A small JSON API on 127.0.0.1:7861, reachable only from inside the VM.
    The laptop script talks to it through `colab exec`.
"""
import gc
import json
import os
import random
import re
import secrets
import shutil
import subprocess
import sys
from urllib.parse import urlparse
import threading
import time
import traceback
import uuid
from pathlib import Path

# Less fragmentation of GPU memory: long videos decode big tensors (must be set before torch loads).
os.environ.setdefault("PYTORCH_CUDA_ALLOC_CONF", "expandable_segments:True")

BASE = Path(os.environ.get("IMGGEN_HOME", "/content/imggen"))
OUT = Path(os.environ.get("IMGGEN_OUTPUTS", "/content/outputs"))
MODELS_DIR = BASE / "models"
LORAS_DIR = BASE / "loras"
for d in (OUT, MODELS_DIR, LORAS_DIR):
    d.mkdir(parents=True, exist_ok=True)
os.environ.setdefault("HF_HOME", str(BASE / "hf"))

import requests  # noqa: E402
import torch  # noqa: E402
import uvicorn  # noqa: E402
import gradio as gr  # noqa: E402
from fastapi import Body, FastAPI  # noqa: E402
from PIL.PngImagePlugin import PngInfo  # noqa: E402
from diffusers import (  # noqa: E402
    AutoencoderKL,
    DPMSolverMultistepScheduler,
    EulerAncestralDiscreteScheduler,
    EulerDiscreteScheduler,
    StableDiffusionPipeline,
    StableDiffusionXLPipeline,
    UniPCMultistepScheduler,
)

DEVICE = os.environ.get("IMGGEN_DEVICE", "cuda")
DTYPE = torch.float16 if DEVICE == "cuda" else torch.float32
VIDEO_DTYPE = torch.bfloat16 if DEVICE == "cuda" else torch.float32
VIDEO_ARCHS = ("wan5b", "wan14b")  # Wan 2.2 TI2V-5B / A14B (diffusers repos); LoRAs of an arch go with it
# Wan 2.2 A14B: two 14B experts (high noise, then low noise). Too big for anything below an A100.
WAN14_MIN_VRAM_GB = 38
WAN14_FILES = ("high", "low", "i2v_high", "i2v_low")  # optional single files for the experts (fp16/bf16)
HF_TOKEN = os.environ.get("HF_TOKEN") or None
CIVITAI_TOKEN = os.environ.get("CIVITAI_TOKEN") or None
CIVITAI_RED_TOKEN = os.environ.get("CIVITAI_RED_TOKEN") or None  # civitai.red (Civitai's adult site)
UI_USER = os.environ.get("IMGGEN_UI_USER") or "admin"
UI_PASS = os.environ.get("IMGGEN_UI_PASSWORD") or secrets.token_urlsafe(9)


# ---------------------------------------------------------------- config
def load_config():
    cfg = json.loads((BASE / "config.json").read_text())
    extra = BASE / "user_additions.json"
    if extra.exists():
        add = json.loads(extra.read_text())
        cfg["models"].update(add.get("models", {}))
        cfg["loras"].update(add.get("loras", {}))
    return cfg


def save_addition(kind, name, entry):
    path = BASE / "user_additions.json"
    add = json.loads(path.read_text()) if path.exists() else {"models": {}, "loras": {}}
    add.setdefault(kind, {})[name] = entry
    path.write_text(json.dumps(add, indent=2))
    CFG[kind][name] = entry


CFG = load_config()

SCHEDULERS = {
    "dpmpp_2m_karras": (DPMSolverMultistepScheduler, {"use_karras_sigmas": True}),
    "dpmpp_2m_sde_karras": (DPMSolverMultistepScheduler,
                            {"use_karras_sigmas": True, "algorithm_type": "sde-dpmsolver++"}),
    "euler_a": (EulerAncestralDiscreteScheduler, {}),
    "euler": (EulerDiscreteScheduler, {}),
    "unipc": (UniPCMultistepScheduler, {}),
}


# ---------------------------------------------------------------- downloads
def _safe(name):
    return re.sub(r"[^A-Za-z0-9_]", "_", name)


_fetch_locks = {}
_fetch_guard = threading.Lock()


def _lock_for(key):
    with _fetch_guard:
        return _fetch_locks.setdefault(key, threading.Lock())


def disk_free_mb():
    return shutil.disk_usage(BASE).free // (1 << 20)


def fetch(source, dest_dir, name, progress=None):
    """Return a local path for `source`: an existing file, an http(s) URL
    (Civitai, Hugging Face resolve links, anything) or 'hf:owner/repo/file'.
    One download per file at a time: a pre-download and a generate asking for it share it.
    progress(done_bytes, total_bytes or None) is called while a link downloads."""
    p = Path(source.removeprefix("file:"))
    if p.is_absolute() and p.exists():
        return p
    with _lock_for(source):
        return _fetch(source, Path(dest_dir) / f"{_safe(name)}.safetensors", progress)


def _fetch(source, dest, progress):
    if dest.exists() and dest.stat().st_size > 0:
        return dest
    if source.startswith("hf:"):
        from huggingface_hub import hf_hub_download
        # hf:owner/repo/path/in/repo.safetensors: the repo is always the first two parts.
        parts = source[3:].strip("/").split("/")
        if len(parts) < 3:
            raise ValueError(f"Bad Hugging Face source {source!r}: use hf:owner/repo/path/to/file")
        return Path(hf_hub_download("/".join(parts[:2]), "/".join(parts[2:]), token=HF_TOKEN))
    headers = {"User-Agent": "imggen"}
    host = urlparse(source).netloc.lower()
    civ = (CIVITAI_RED_TOKEN or CIVITAI_TOKEN) if host.endswith("civitai.red") else \
        (CIVITAI_TOKEN or CIVITAI_RED_TOKEN) if host.endswith("civitai.com") else None
    if civ:
        headers["Authorization"] = f"Bearer {civ}"
    if "huggingface.co" in source and HF_TOKEN:
        headers["Authorization"] = f"Bearer {HF_TOKEN}"
    tmp = dest.with_suffix(".part")
    with requests.get(source, headers=headers, stream=True, timeout=60, allow_redirects=True) as r:
        if r.status_code in (401, 403):
            raise RuntimeError(f"Download refused ({r.status_code}). Set CIVITAI_TOKEN / HF_TOKEN on the laptop.")
        r.raise_for_status()
        total = int(r.headers.get("content-length") or 0) or None
        if total and total // (1 << 20) > disk_free_mb() - 2048:
            raise RuntimeError(f"Not enough disk on the VM: needs {total >> 20} MB, {disk_free_mb()} MB free.")
        done = 0
        with open(tmp, "wb") as f:
            for chunk in r.iter_content(8 << 20):
                f.write(chunk)
                done += len(chunk)
                if progress:
                    progress(done, total)
    tmp.rename(dest)
    return dest


def _wan14_parts(e):
    """The repo folders to download for a Wan A14B model: all but the experts given as single files."""
    skip = {"transformer", "transformer_2"} if e.get("high") and e.get("low") else set()
    return [f"{k}/*" for k in ("text_encoder", "tokenizer", "vae", "scheduler", "transformer", "transformer_2")
            if k not in skip] + ["model_index.json", "transformer/config.json", "transformer_2/config.json"]


def _wan14_download(name, e, progress=None, i2v=False):
    """Text encoder, VAE and configs from the diffusers repo; the two experts as single files when given."""
    from huggingface_hub import snapshot_download
    snapshot_download(e["source"], token=HF_TOKEN, allow_patterns=_wan14_parts(e))
    keys = ("i2v_high", "i2v_low") if i2v else ("high", "low")
    out = {}  # key -> local file (hf: sources stay in the Hugging Face cache)
    for k in keys:
        if e.get(k):
            out[k] = fetch(e[k], MODELS_DIR, f"{name}.{k}", progress)
    if i2v and e.get("i2v_source"):
        snapshot_download(e["i2v_source"], token=HF_TOKEN, allow_patterns=(
            ["model_index.json", "transformer/config.json", "transformer_2/config.json"]
            if e.get("i2v_high") and e.get("i2v_low") else ["model_index.json", "transformer/*", "transformer_2/*"]))
    return out


def _hf_repo_dir(repo):
    return Path(os.environ["HF_HOME"]) / "hub" / ("models--" + repo.replace("/", "--"))


def on_disk(kind, name):
    """Whether this model or LoRA's files are already on the VM (downloaded, maybe not loaded)."""
    e = CFG.get(kind, {}).get(name)
    if not e:
        return False
    src = e["source"]
    if kind == "models" and e.get("arch") == "wan14b":
        def have(k):
            s = e[k]
            if s.startswith("hf:"):
                from huggingface_hub import try_to_load_from_cache
                parts = s[3:].strip("/").split("/")
                return isinstance(try_to_load_from_cache("/".join(parts[:2]), "/".join(parts[2:])), str)
            return (MODELS_DIR / f"{_safe(f'{name}.{k}')}.safetensors").exists()
        repo = _hf_repo_dir(src)
        return all(have(k) for k in ("high", "low") if e.get(k)) and any(repo.glob("snapshots/*/model_index.json")) \
            and not any(repo.glob("blobs/*.incomplete"))
    p = Path(src.removeprefix("file:"))
    if p.is_absolute():
        return p.exists()
    d = MODELS_DIR if kind == "models" else LORAS_DIR
    f = d / f"{_safe(name)}.safetensors"
    if f.exists() and f.stat().st_size > 0:
        return True
    if src.startswith("hf:"):
        from huggingface_hub import try_to_load_from_cache
        parts = src[3:].strip("/").split("/")
        hit = try_to_load_from_cache("/".join(parts[:2]), "/".join(parts[2:]))
        return isinstance(hit, str)
    if not _is_file_source(src):  # a diffusers repo: complete once a snapshot has model_index.json
        repo = _hf_repo_dir(src)
        return any(repo.glob("snapshots/*/model_index.json")) and not any(repo.glob("blobs/*.incomplete"))
    return False


def download(kind, name, progress=None):
    """Put a model's or LoRA's files on the VM's disk without loading them on the GPU."""
    e = CFG[kind][name]
    src = e["source"]
    if kind == "loras" or _is_file_source(src):
        fetch(src, MODELS_DIR if kind == "models" else LORAS_DIR, name, progress)
    else:
        from huggingface_hub import snapshot_download
        with _lock_for(src):
            if e.get("arch") == "wan14b":
                _wan14_download(name, e, progress)
            elif is_video_arch(e.get("arch", "sdxl")):
                snapshot_download(src, token=HF_TOKEN)
            else:
                from diffusers import DiffusionPipeline
                try:
                    DiffusionPipeline.download(src, variant="fp16", token=HF_TOKEN)
                except Exception:
                    DiffusionPipeline.download(src, token=HF_TOKEN)
    if kind == "models" and e.get("arch", "sdxl") == "sdxl":
        vae = e.get("vae") or ("madebyollin/sdxl-vae-fp16-fix" if CFG.get("sdxl_fp16_vae_fix", True) else None)
        if vae:
            from huggingface_hub import snapshot_download
            with _lock_for(vae):
                snapshot_download(vae, token=HF_TOKEN)


class Prefetcher:
    """Downloads models and LoRAs one after another in the background (the GPU is not touched), so a
    later generate only has to load them. items: "kind/name" -> {state, done_mb, total_mb, error}."""

    def __init__(self):
        self.items = {}
        self.queue = []
        self.lock = threading.Lock()
        self.wake = threading.Event()
        self._disk = (0, [])
        threading.Thread(target=self._run, daemon=True).start()

    def add(self, items):
        added = 0
        with self.lock:
            for it in items:
                kind, name = it.get("kind"), it.get("name")
                if kind not in ("models", "loras") or name not in CFG.get(kind, {}):
                    continue
                key = f"{kind}/{name}"
                if (self.items.get(key) or {}).get("state") in ("queued", "downloading", "done"):
                    continue
                self.items[key] = {"state": "queued"}
                self.queue.append((kind, name))
                added += 1
        self.wake.set()
        return added

    def cancel(self):
        """Drop what has not started (the running download finishes)."""
        with self.lock:
            for kind, name in self.queue:
                self.items.pop(f"{kind}/{name}", None)
            self.queue = []

    def _run(self):
        while True:
            self.wake.wait(10)
            with self.lock:
                if not self.queue:
                    self.wake.clear()
                    continue
                kind, name = self.queue.pop(0)
                it = self.items[f"{kind}/{name}"] = {"state": "downloading", "done_mb": 0, "total_mb": None}

            def progress(done, total, it=it):
                it["done_mb"] = done >> 20
                it["total_mb"] = total >> 20 if total else None
            try:
                if not on_disk(kind, name):
                    download(kind, name, progress)
                it.update(state="done", error=None)
            except Exception as e:
                it.update(state="error", error=str(e)[:300])
                traceback.print_exc()
            self._disk = (0, [])

    def on_disk_list(self):
        """Keys of everything already on disk; checked at most every 15 s."""
        t, keys = self._disk
        if time.time() - t > 15:
            keys = [f"{k}/{n}" for k in ("models", "loras") for n in list(CFG.get(k, {})) if _safe_on_disk(k, n)]
            self._disk = (time.time(), keys)
        return keys

    def view(self):
        # Progress in 64 MB steps: every small change would wake the backend's long-poll.
        return {k: {**v, "done_mb": (v.get("done_mb") or 0) // 64 * 64} if v.get("state") == "downloading" else v
                for k, v in list(self.items.items())}


def _safe_on_disk(kind, name):
    try:
        return on_disk(kind, name)
    except Exception:
        return False


def is_video_arch(arch):
    return arch in VIDEO_ARCHS


def image_models():
    return [k for k, v in CFG["models"].items() if not is_video_arch(v.get("arch", "sdxl"))]


def _is_file_source(src):
    return src.startswith(("http://", "https://", "hf:", "file:", "/")) or src.endswith((".safetensors", ".ckpt"))


# ---------------------------------------------------------------- engine
# Changes when this file changes in a way the backend relies on (it updates an older VM in place).
SERVER_VERSION = 12


class Engine:
    def __init__(self):
        self.lock = threading.RLock()
        self.pipe = None
        self.i2v = None  # image-to-video pipeline sharing the video model's parts
        self.inpaint = None  # inpainting pipeline sharing the image model's parts (made on first use)
        self.model = None
        self.arch = None
        self.base_sched = None
        self.loaded_loras = {}  # config name -> adapter name
        self.status = "starting"
        self.error = None
        self.jobs = {}
        self.order = []      # job ids, oldest first
        self.pending = {}    # job id -> params, until it runs
        self.qlock = threading.Lock()
        self.wake = threading.Event()
        self.worker = None
        self.last_activity = time.time()  # used by the backend's auto-stop

    # -- model
    def unload(self):
        """Free the GPU (for a chat model that needs all of it); the next generate loads the model again."""
        with self.lock:
            self.pipe = self.i2v = self.inpaint = None
            self.model = self.arch = self.base_sched = None
            self.loaded_loras = {}
            gc.collect()
            if torch.cuda.is_available():
                torch.cuda.empty_cache()
            self.status = "ready"

    def load(self, name):
        with self.lock:
            if name not in CFG["models"]:
                raise ValueError(f"Unknown model '{name}'. Known: {', '.join(CFG['models'])}")
            self.status = f"loading model {name}"
            self.error = None
            try:
                self.pipe = self.i2v = self.inpaint = None
                gc.collect()
                if torch.cuda.is_available():
                    torch.cuda.empty_cache()
                m = CFG["models"][name]
                arch = m.get("arch", "sdxl")
                if arch == "wan14b":
                    self._load_wan14(name, m)
                    return
                if is_video_arch(arch):
                    self._load_video(name, m, arch)
                    return
                cls = StableDiffusionXLPipeline if arch == "sdxl" else StableDiffusionPipeline
                kw = {"torch_dtype": DTYPE}
                if arch != "sdxl":
                    kw.update(safety_checker=None, requires_safety_checker=False)
                vae = m.get("vae")
                if vae is None and arch == "sdxl" and CFG.get("sdxl_fp16_vae_fix", True):
                    vae = "madebyollin/sdxl-vae-fp16-fix"
                if vae:
                    kw["vae"] = AutoencoderKL.from_pretrained(vae, torch_dtype=DTYPE, token=HF_TOKEN)
                src = m["source"]
                if _is_file_source(src):
                    path = fetch(src, MODELS_DIR, name)
                    pipe = cls.from_single_file(str(path), **kw)
                else:
                    try:
                        if DTYPE != torch.float16:
                            raise ValueError
                        pipe = cls.from_pretrained(src, variant="fp16", token=HF_TOKEN, **kw)
                    except Exception:
                        pipe = cls.from_pretrained(src, token=HF_TOKEN, **kw)
                pipe.to(DEVICE)
                pipe.vae.enable_slicing()
                self.pipe, self.model, self.arch = pipe, name, arch
                self.base_sched = pipe.scheduler.config
                self.loaded_loras = {}
                self.status = "ready"
            except Exception as e:
                self.status = "error"
                self.error = f"Loading {name} failed: {e}"
                traceback.print_exc()
                raise

    def _load_wan14(self, name, m, i2v=False):
        """Wan 2.2 A14B: text-to-video, or image-to-video (other experts, same text encoder and VAE). Only one
        pair of experts is kept: switching between the two loads the other pair (about 57 GB)."""
        _ensure_video_packages()
        if DEVICE == "cuda":
            vram = torch.cuda.get_device_properties(0).total_memory / 1e9
            if vram < WAN14_MIN_VRAM_GB:
                raise RuntimeError(f"{name} (Wan 2.2 14B) needs an A100: this GPU has {vram:.0f} GB.")
        from diffusers import AutoencoderKLWan, WanImageToVideoPipeline, WanPipeline, WanTransformer3DModel
        from huggingface_hub import hf_hub_download
        self.status = f"downloading {name}" if not on_disk("models", name) else f"loading {name}"

        def shown(done, total):
            self.status = f"downloading {name}: {done >> 30} of {total >> 30 if total else '?'} GB"
            self.last_activity = time.time()
        paths = _wan14_download(name, m, shown, i2v=i2v)
        src = m["source"]
        repo = (m.get("i2v_source") or "Wan-AI/Wan2.2-I2V-A14B-Diffusers") if i2v else src
        hi, lo = ("i2v_high", "i2v_low") if i2v else ("high", "low")
        old = self.pipe
        self.pipe = self.i2v = None
        shared = {}
        if old is not None and getattr(old, "wan14_name", None) == name:  # keep the text encoder and VAE
            shared = {"text_encoder": old.text_encoder, "tokenizer": old.tokenizer, "vae": old.vae,
                      "scheduler": old.scheduler}
            if hasattr(old, "remove_all_hooks"):
                old.remove_all_hooks()
        del old
        gc.collect()
        if torch.cuda.is_available():
            torch.cuda.empty_cache()
        self.status = f"loading {name} ({'image' if i2v else 'text'} to video)"
        experts = {}
        for key, sub in ((hi, "transformer"), (lo, "transformer_2")):
            if m.get(key):
                path = paths[key]
                experts[sub] = WanTransformer3DModel.from_single_file(str(path), config=repo, subfolder=sub,
                                                                      torch_dtype=VIDEO_DTYPE, token=HF_TOKEN)
            else:
                experts[sub] = WanTransformer3DModel.from_pretrained(repo, subfolder=sub, torch_dtype=VIDEO_DTYPE,
                                                                     token=HF_TOKEN)
        if not shared:
            vae = AutoencoderKLWan.from_pretrained(src, subfolder="vae", torch_dtype=torch.float32, token=HF_TOKEN)
            base = WanPipeline.from_pretrained(src, vae=vae, torch_dtype=VIDEO_DTYPE, token=HF_TOKEN, **experts)
            shared = {"text_encoder": base.text_encoder, "tokenizer": base.tokenizer, "vae": vae,
                      "scheduler": base.scheduler}
            del base
        ratio = json.loads(Path(hf_hub_download(repo, "model_index.json", token=HF_TOKEN)).read_text()).get(
            "boundary_ratio") or (0.9 if i2v else 0.875)
        cls = WanImageToVideoPipeline if i2v else WanPipeline
        pipe = cls(boundary_ratio=ratio, **shared, **experts)
        pipe.wan14_name, pipe.wan14_i2v = name, i2v
        pipe.vae.enable_tiling()
        if DEVICE == "cuda":
            pipe.enable_model_cpu_offload()
        else:
            pipe.to(DEVICE)
        self.pipe, self.model, self.arch = pipe, name, "wan14b"
        self.i2v = pipe if i2v else None
        self.base_sched = None
        self.loaded_loras = {}
        self.status = "ready"

    def wan14_mode(self, i2v):
        """Loads the image-to-video experts for a start image (or the text-to-video ones without)."""
        if self.arch == "wan14b" and self.pipe is not None and bool(getattr(self.pipe, "wan14_i2v", False)) != bool(i2v):
            self._load_wan14(self.model, CFG["models"][self.model], i2v=bool(i2v))

    def _load_video(self, name, m, arch):
        """Wan 2.2 TI2V-5B: one model for text-to-video and image-to-video. The parts take turns on the
        GPU (model CPU offload): the text encoder alone is about as big as the video model."""
        _ensure_video_packages()
        from diffusers import AutoencoderKLWan, WanImageToVideoPipeline, WanPipeline
        src = m["source"]
        vae = AutoencoderKLWan.from_pretrained(src, subfolder="vae", torch_dtype=torch.float32, token=HF_TOKEN)
        pipe = WanPipeline.from_pretrained(src, vae=vae, torch_dtype=VIDEO_DTYPE, token=HF_TOKEN)
        # TI2V-5B puts the start image into the first latent frame (expand_timesteps), not in extra channels.
        i2v = WanImageToVideoPipeline(**pipe.components,
                                      expand_timesteps=bool(pipe.config.get("expand_timesteps", False)))
        # Decode the video in tiles: a whole 720p clip at once does not fit next to the model on an L4.
        vae.enable_tiling()
        if DEVICE == "cuda":
            pipe.enable_model_cpu_offload()
            i2v.enable_model_cpu_offload()
        else:
            pipe.to(DEVICE)
        self.pipe, self.i2v, self.model, self.arch = pipe, i2v, name, arch
        self.base_sched = None
        self.loaded_loras = {}
        self.status = "ready"

    # -- loras
    def apply_loras(self, loras):
        names, weights = [], []
        for name, weight in loras:
            if name not in CFG["loras"]:
                raise ValueError(f"Unknown LoRA '{name}'. Known: {', '.join(CFG['loras']) or 'none'}")
            entry = CFG["loras"][name]
            if entry.get("arch", self.arch) != self.arch:
                raise ValueError(f"LoRA '{name}' is for {entry.get('arch')}, the model is {self.arch}")
            if name not in self.loaded_loras:
                self.status = f"loading LoRA {name}"
                path = fetch(entry["source"], LORAS_DIR, name)
                adapter = _safe(name)
                self.pipe.load_lora_weights(str(path.parent), weight_name=path.name, adapter_name=adapter)
                if self.arch == "wan14b":
                    # Wan A14B LoRAs come as a high-noise and a low-noise file; one file goes on both experts.
                    low = fetch(entry["low_source"], LORAS_DIR, f"{name}.low") if entry.get("low_source") else path
                    self.pipe.load_lora_weights(str(low.parent), weight_name=low.name, adapter_name=adapter,
                                                load_into_transformer_2=True)
                self.loaded_loras[name] = adapter
            names.append(self.loaded_loras[name])
            weights.append(float(weight))
        if names:
            self.pipe.enable_lora()
            self.pipe.set_adapters(names, adapter_weights=weights)
        elif self.loaded_loras:
            self.pipe.disable_lora()

    # -- generation
    def generate(self, params, on_image=None):
        self.last_activity = time.time()
        if LLM.exclusive:
            raise RuntimeError(f"The chat model {LLM.exclusive} is using the whole GPU: stop it in the Chat tab "
                               "to make images or videos.")
        if TRAIN.busy():
            raise RuntimeError("A LoRA is training on the GPU: wait for it or stop it (GPU tab → Train).")
        with self.lock:
            try:
                want = params.get("model") or self.model or CFG["default_model"]
                if self.pipe is None or want != self.model:
                    self.load(want)
                arch_defaults = CFG.get("arch_defaults", {}).get(self.arch, {})
                d = {**CFG["defaults"], **arch_defaults,
                     **{k: v for k, v in params.items() if v not in (None, "")}}
                loras = d.get("loras") or []
                loras = [(x["name"], x.get("weight", CFG["loras"].get(x["name"], {}).get("default_weight", 1.0)))
                         if isinstance(x, dict) else (x[0], x[1]) for x in loras]
                if self.arch == "wan14b":
                    self.wan14_mode(bool(d.get("image")))
                self.apply_loras(loras)
                if is_video_arch(self.arch):
                    return self._video(d, loras)
                sched_cls, sched_kw = SCHEDULERS.get(d.get("scheduler"), SCHEDULERS["dpmpp_2m_karras"])
                self.pipe.scheduler = sched_cls.from_config(self.base_sched, **sched_kw)
                if d.get("init_image") and d.get("mask"):
                    return self._inpaint(d, loras, on_image)

                seed = int(d.get("seed", -1))
                if seed < 0:
                    seed = random.randint(0, 2**32 - 1)
                width = int(d["width"]) // 8 * 8
                height = int(d["height"]) // 8 * 8
                count = max(1, min(int(d.get("count", 1)), 8))
                files = []
                for i in range(count):
                    self.status = f"generating {i + 1}/{count}"
                    s = (seed + i) % 2**32
                    gen = torch.Generator(DEVICE).manual_seed(s)
                    img = self.pipe(
                        prompt=d["prompt"],
                        negative_prompt=d.get("negative_prompt") or None,
                        num_inference_steps=int(d["steps"]),
                        guidance_scale=float(d["cfg"]),
                        width=width,
                        height=height,
                        generator=gen,
                    ).images[0]
                    meta = {"prompt": d["prompt"], "negative_prompt": d.get("negative_prompt"),
                            "model": self.model, "loras": loras, "seed": s, "steps": int(d["steps"]),
                            "cfg": float(d["cfg"]), "width": width, "height": height,
                            "scheduler": d.get("scheduler")}
                    info = PngInfo()
                    info.add_text("parameters", json.dumps(meta))
                    fn = OUT / f"{time.strftime('%Y%m%d-%H%M%S')}_{s}.png"
                    img.save(fn, pnginfo=info)
                    files.append(str(fn))
                    if on_image:
                        on_image(fn)
                self.status = "ready"
                self.last_activity = time.time()
                return {"files": files, "seed": seed, "model": self.model}
            except Exception:
                self.status = "ready" if self.pipe is not None else "error"
                raise

    def _inpaint(self, d, loras, on_image=None):
        """Redraws the masked part of a picture (white in the mask) with the same model. only_masked: the part
        and `padding` pixels round it are cut out, drawn at full resolution, and blended back (crop and stitch)."""
        from diffusers import AutoPipelineForInpainting
        from PIL import Image
        src_p, mask_p = Path(d["init_image"]), Path(d["mask"])
        if not src_p.is_file() or not mask_p.is_file():
            raise ValueError("The picture or its mask did not reach the GPU.")
        src = Image.open(src_p).convert("RGB")
        mask = Image.open(mask_p).convert("L").resize(src.size)
        if self.inpaint is None:
            self.inpaint = AutoPipelineForInpainting.from_pipe(self.pipe)
        pipe = self.inpaint
        pipe.scheduler = self.pipe.scheduler
        res = 1024 if self.arch == "sdxl" else 768
        only = str(d.get("only_masked", True)).lower() not in ("false", "0", "no")
        box = inpaint_box(mask, int(d.get("padding", 64)), only)
        if box is None:
            raise ValueError("The mask is empty: paint the part to redraw first.")
        crop, mcrop = src.crop(box), mask.crop(box)
        size = inpaint_size(crop.size, res)
        strength = max(0.05, min(1.0, float(d.get("strength", 0.7))))
        seed = int(d.get("seed", -1))
        if seed < 0:
            seed = random.randint(0, 2**32 - 1)
        count = max(1, min(int(d.get("count", 1)), 4))
        steps = int(d["steps"])
        files = []
        for i in range(count):
            self.status = f"inpainting {i + 1}/{count}"
            s = (seed + i) % 2**32
            out = pipe(prompt=d["prompt"], negative_prompt=d.get("negative_prompt") or None,
                       image=crop.resize(size, Image.LANCZOS), mask_image=mcrop.resize(size, Image.LANCZOS),
                       strength=strength, num_inference_steps=max(steps, int(round(10 / strength))),
                       guidance_scale=float(d["cfg"]), width=size[0], height=size[1],
                       generator=torch.Generator(DEVICE).manual_seed(s)).images[0]
            img = inpaint_stitch(src, mask, out, box)
            meta = {"prompt": d["prompt"], "negative_prompt": d.get("negative_prompt"), "model": self.model,
                    "loras": loras, "seed": s, "steps": steps, "cfg": float(d["cfg"]), "width": src.width,
                    "height": src.height, "scheduler": d.get("scheduler"), "inpainted_from": d.get("source_name"),
                    "strength": strength, "only_masked": only}
            info = PngInfo()
            info.add_text("parameters", json.dumps(meta))
            fn = OUT / f"{time.strftime('%Y%m%d-%H%M%S')}_{s}_inp.png"
            img.save(fn, pnginfo=info)
            files.append(str(fn))
            if on_image:
                on_image(fn)
        self.status = "ready"
        self.last_activity = time.time()
        return {"files": files, "seed": seed, "model": self.model}

    def _video(self, d, loras):
        """One clip: text-to-video, or image-to-video when d['image'] is a picture on this VM."""
        from diffusers.utils import export_to_video
        from PIL import Image
        import numpy as np
        vd = d  # config defaults < arch_defaults['wan5b'] < request
        seed = int(vd.get("seed", -1))
        if seed < 0:
            seed = random.randint(0, 2**32 - 1)
        width, height = int(vd["width"]) // 32 * 32, int(vd["height"]) // 32 * 32
        frames = max(5, min(int(vd.get("frames", 49)), 241))
        fps = int(vd.get("fps", 24))
        native = int(CFG.get("arch_defaults", {}).get(self.arch, {}).get("fps") or fps)
        if self.arch == "wan14b" and fps != native:  # the apps ask at 24 fps; A14B is made for 16 fps
            frames, fps = round(frames / fps * native), native
        if self.arch == "wan14b":
            frames = min(frames, 121)
        frames = (frames - 1) // 4 * 4 + 1  # Wan wants 4k+1 frames
        steps = int(vd["steps"])
        kw = dict(prompt=vd["prompt"], negative_prompt=vd.get("negative_prompt") or None, width=width,
                  height=height, num_frames=frames, num_inference_steps=steps,
                  guidance_scale=float(vd["cfg"]), generator=torch.Generator("cpu").manual_seed(seed))
        if self.arch == "wan14b":  # the low-noise expert's guidance
            kw["guidance_scale_2"] = float(vd.get("cfg2") or max(1.0, float(vd["cfg"]) * 0.75))
        pipe = self.pipe
        start = vd.get("image")
        if start:
            p = Path(start)
            if not p.is_file():
                raise ValueError("The start image did not reach the GPU.")
            kw["image"] = _fit(Image.open(p).convert("RGB"), width, height)
            pipe = self.i2v or self.pipe

        def step(_pipe, i, _t, cb_kwargs):
            self.status = f"video step {i + 1}/{steps}"
            self.last_activity = time.time()
            return cb_kwargs

        self.status = f"video step 0/{steps}"
        t0 = time.time()
        try:
            out = pipe(**kw, callback_on_step_end=step).frames[0]
        except torch.cuda.OutOfMemoryError:
            gc.collect()
            torch.cuda.empty_cache()
            self.status = "ready"
            raise RuntimeError(f"Out of GPU memory for a {width}x{height}, {frames}-frame video: "
                               "choose a smaller shape or a shorter length.")
        self.status = "saving video"
        stem = f"vid_{time.strftime('%Y%m%d-%H%M%S')}_{seed}"
        fn = OUT / f"{stem}.mp4"
        export_to_video(out, str(fn), fps=fps)
        first = np.asarray(out[0])
        if first.dtype != np.uint8:
            first = (np.clip(first, 0, 1) * 255).astype("uint8")
        Image.fromarray(first).save(OUT / f"{stem}.jpg", quality=88)
        meta = {"type": "video", "prompt": vd["prompt"], "negative_prompt": vd.get("negative_prompt"),
                "model": self.model, "loras": loras, "seed": seed, "steps": steps, "cfg": float(vd["cfg"]),
                "width": width, "height": height, "frames": frames, "fps": fps,
                "seconds": round(frames / fps, 1), "start_image": Path(start).name.removeprefix("input_") if start else None,
                "render_seconds": round(time.time() - t0)}
        (OUT / f"{stem}.mp4.json").write_text(json.dumps(meta))
        self.status = "ready"
        self.last_activity = time.time()
        return {"files": [str(fn)], "seed": seed, "model": self.model}

    def submit(self, params, client_id=None):
        """Queue a job; they run one at a time, in order. Sending the same client_id again returns the job
        that is already queued (the backend resends when a Colab call hangs)."""
        job = str(client_id or uuid.uuid4().hex[:10])[:40]
        with self.qlock:
            if job in self.jobs:
                return job
            self.jobs[job] = {"status": "queued", "files": [], "error": None, "created": time.time()}
            self.order.append(job)
            for old in [k for k, v in self.jobs.items()
                        if v["status"] in ("done", "error") and time.time() - v["created"] > 7200]:
                self.jobs.pop(old, None)
            self.order = [k for k in self.order if k in self.jobs]
            if self.worker is None or not self.worker.is_alive():
                self.worker = threading.Thread(target=self._work, daemon=True)
                self.worker.start()
        self.pending[job] = params
        self.wake.set()
        return job

    def _work(self):
        while True:
            nxt = next((k for k in list(self.order) if self.jobs.get(k, {}).get("status") == "queued"
                        and k in self.pending), None)
            if nxt is None:
                self.wake.wait(5)
                self.wake.clear()
                continue
            params = self.pending.pop(nxt)
            j = self.jobs[nxt]
            j["status"] = "running"
            try:
                j.update(self.generate(params), status="done")
            except Exception as e:
                traceback.print_exc()
                j.update(status="error", error=str(e))

    def queue_view(self):
        waiting = [k for k in self.order if self.jobs.get(k, {}).get("status") == "queued"]
        return {k: {**{f: v for f, v in self.jobs[k].items() if f != "created"},
                    "position": waiting.index(k) + 1 if k in waiting else 0}
                for k in self.order if k in self.jobs}


def inpaint_box(mask, padding, only_masked=True):
    """The part of the picture to redraw: the mask's bounds and `padding` pixels round them (whole picture when
    not only_masked); None for an empty mask."""
    bbox = mask.point(lambda v: 255 if v > 127 else 0).getbbox()
    if bbox is None:
        return None
    if not only_masked:
        return (0, 0) + mask.size
    p = max(0, int(padding))
    x0, y0, x1, y1 = bbox
    return (max(0, x0 - p), max(0, y0 - p), min(mask.width, x1 + p), min(mask.height, y1 + p))


def inpaint_size(size, res):
    """The size the cut-out part is drawn at: its longer side `res`, both sides multiples of 8."""
    w, h = size
    k = res / max(w, h)
    return (max(64, int(round(w * k / 8)) * 8), max(64, int(round(h * k / 8)) * 8))


def inpaint_stitch(src, mask, out, box):
    """Puts the redrawn part back: scaled to its place, blended in through the mask with a soft edge."""
    from PIL import Image, ImageFilter
    w, h = box[2] - box[0], box[3] - box[1]
    part = out.resize((w, h), Image.LANCZOS)
    soft = mask.crop(box).filter(ImageFilter.GaussianBlur(max(2, min(w, h) // 64)))
    img = src.copy()
    img.paste(Image.composite(part, src.crop(box), soft), box[:2])
    return img


def _fit(img, width, height):
    """Crop the start image to the video's shape (centre), then scale it."""
    from PIL import ImageOps
    return ImageOps.fit(img, (width, height))


def _ensure_video_packages():
    missing = [p for p, mod in (("ftfy", "ftfy"), ("imageio", "imageio"), ("imageio-ffmpeg", "imageio_ffmpeg"))
               if __import__("importlib").util.find_spec(mod) is None]
    if missing:
        subprocess.run([sys.executable, "-m", "pip", "install", "-q", *missing], check=True)


ENGINE = Engine()


# ---------------------------------------------------------------- LoRA training
class Trainer:
    """One LoRA training at a time, in its own process (train_lora.py), with the image model unloaded."""

    def __init__(self):
        self.job = None  # {id, name, state, ...}
        self.proc = None
        self.lock = threading.Lock()

    def busy(self):
        return bool(self.job) and self.job.get("status") in ("preparing", "loading", "caching", "training", "saving")

    def view(self):
        if not self.job:
            return None
        j = dict(self.job)
        st = Path(j.pop("status_file", ""))
        if j.get("status") not in ("preparing",) and st.is_file():
            try:
                j.update(json.loads(st.read_text()))
            except ValueError:
                pass
        if self.proc is not None and self.proc.poll() is not None and j.get("status") not in (
                "done", "error", "cancelled"):
            j.update(status="error", error=j.get("error") or "The trainer stopped: " + _tail(self.job["log"]))
        if j.get("status") in ("done", "error", "cancelled"):
            self.job["status"] = j["status"]  # settled: GPU free again
        j.pop("log", None)
        return j

    def start(self, body):
        with self.lock:
            if self.busy():
                raise RuntimeError("A LoRA is already training.")
            if LLM.exclusive:
                raise RuntimeError(f"{LLM.exclusive} is using the whole GPU: stop it in the Chat tab first.")
            model = body["model"]
            m = CFG["models"].get(model)
            if not m or m.get("arch", "sdxl") != "sdxl":
                raise ValueError("Train on an SDXL, Pony or Illustrious model.")
            tid = _safe(body["id"])
            home = BASE / "train" / tid
            if home.exists():
                shutil.rmtree(home)
            (home / "data").mkdir(parents=True)
            shutil.unpack_archive(body["zip"], home / "data")
            out = LORAS_DIR / f"{_safe(body['name'])}.safetensors"
            self.job = {"id": body["id"], "name": body["name"], "status": "preparing", "step": 0,
                        "total": int(body["steps"]), "out": str(out), "status_file": str(home / "status.json"),
                        "log": str(home / "train.log"), "started": time.time()}
            threading.Thread(target=self._run, args=(body, m, home, out), daemon=True).start()
            return self.view()

    def _run(self, body, m, home, out):
        try:
            self.job["progress"] = "downloading the model"
            src = m["source"]
            path = str(fetch(src, MODELS_DIR, body["model"])) if _is_file_source(src) else src
            with ENGINE.lock:  # wait for an image in progress, then free the GPU
                ENGINE.unload()
            self.job.pop("progress", None)
            job = {"model_path": path, "vae": m.get("vae"), "data": str(home / "data"), "out": str(out),
                   "status": self.job["status_file"], "steps": int(body["steps"]), "rank": int(body.get("rank", 16)),
                   "lr": float(body.get("lr", 1e-4)), "resolution": int(body.get("resolution", 1024)),
                   "save_every": int(body.get("save_every") or 0)}
            (home / "job.json").write_text(json.dumps(job))
            if out.exists():
                out.unlink()
            self.job["status"] = "loading"
            self.proc = subprocess.Popen([sys.executable, str(BASE / "train_lora.py"), str(home / "job.json")],
                                         cwd=str(BASE), stdout=open(self.job["log"], "a"), stderr=subprocess.STDOUT,
                                         stdin=subprocess.DEVNULL, env=self._env())
            self.proc.wait()
        except Exception as e:
            traceback.print_exc()
            self.job.update(status="error", error=str(e)[:300])
        finally:
            ENGINE.last_activity = time.time()

    @staticmethod
    def _env():
        env = {k: v for k, v in os.environ.items() if k != "HF_TOKEN"}
        if HF_TOKEN:  # the newest token (the backend can change it while running)
            env["HF_TOKEN"] = HF_TOKEN
        return env

    def cancel(self):
        if self.job and self.busy():
            Path(self.job["status_file"]).parent.joinpath("cancel").touch()
        return self.view()


def _tail(path, n=600):
    try:
        return Path(path).read_text()[-n:]
    except OSError:
        return "no log"


TRAIN = Trainer()
TUNNEL = {"url": None}


# ---------------------------------------------------------------- chat models (Ollama)
OLLAMA_URL = "http://127.0.0.1:11434"
OLLAMA_TGZ = "https://ollama.com/download/ollama-linux-amd64.tar.zst"


def gpu_memory_rule():
    """config.json "gpu_memory": what pictures and each chat model need besides the model file (GB)."""
    g = CFG.get("gpu_memory") or {}
    return float(g.get("image_gb", 12)), float(g.get("video_gb", 30)), float(g.get("chat_extra_gb", 2))


def chat_model_gb(m):
    return float(m.get("size_gb") or 0) + float(m.get("extra_gb", gpu_memory_rule()[2]))


class ChatModels:
    """Chat models run by Ollama beside the image server. A big ("exclusive") model gets the GPU to itself
    only when it does not fit beside the image model and the chat models already loaded (an L4); on a big
    GPU (an A100) it stays loaded beside them. When it takes the whole GPU, the image/video model is unloaded
    and other chat models are stopped while it runs."""

    def __init__(self):
        self.lock = threading.Lock()
        self.proc = None
        self.models = {}  # name -> {"state": off|starting|downloading|loading|ready|error, "progress", "error"}
        self.jobs = {}
        self.exclusive = None

    @staticmethod
    def spec(name):
        m = CFG.get("llms", {}).get(name)
        if not m:
            raise ValueError(f"Unknown chat model '{name}'. Known: {', '.join(CFG.get('llms', {}))}")
        return m

    def state(self, name):
        return self.models.setdefault(name, {"state": "off", "progress": "", "error": None})

    def view(self):
        return {"models": {n: self.state(n) for n in CFG.get("llms", {})}, "exclusive": self.exclusive,
                "vram_gb": self.vram(), "on_disk": self.on_disk()}

    def on_disk(self):
        """Names of the chat models already downloaded (Ollama's list, checked at most every 15 s)."""
        t, names = getattr(self, "_disk", (0, []))
        if time.time() - t > 15:
            if self._ollama_up():  # no runtime yet (a new session): nothing has been downloaded
                try:
                    have = {x["name"] for x in requests.get(OLLAMA_URL + "/api/tags", timeout=5).json().get("models", [])}
                    have |= {h.removesuffix(":latest") for h in have}
                    names = [n for n, m in CFG.get("llms", {}).items() if m["source"] in have]
                except Exception:
                    pass  # keep the last list
            else:
                names = []
            self._disk = (time.time(), names)
        return names

    def download(self, name):
        """Puts a chat model on the VM's disk without loading it (the state goes back to off when done)."""
        m = self.spec(name)
        st = self.state(name)
        if st["state"] in ("starting", "downloading", "loading", "ready"):
            return st
        st.update(state="downloading", progress="checking the download", error=None)

        def go():
            try:
                self.ensure_server(st)
                self._pull(m, st)
                st.update(state="off", progress="", error=None)
            except Exception as e:
                traceback.print_exc()
                st.update(state="error", progress="", error=str(e)[:300])
            self._disk = (0, [])
        threading.Thread(target=go, daemon=True).start()
        return st

    def _pull(self, m, st):
        with self._req("POST", "/api/pull", {"model": m["source"], "stream": True}, stream=True, timeout=None) as r:
            for line in r.iter_lines():
                if not line:
                    continue
                ev = json.loads(line)
                if ev.get("error"):
                    raise RuntimeError(ev["error"])
                if ev.get("total"):
                    st["progress"] = (f"downloading {int(ev.get('completed', 0) * 100 / ev['total'])}% "
                                      f"of {ev['total'] / 1e9:.1f} GB")
                else:
                    st["progress"] = ev.get("status", "")

    @staticmethod
    def vram():
        try:
            return round(torch.cuda.get_device_properties(0).total_memory / 1024 ** 3, 1)
        except Exception:
            return 0.0

    def fits(self, name):
        """True when `name` fits beside the image model and the other chat models that are loaded."""
        llms = CFG.get("llms", {})
        m = llms.get(name) or {}
        if not m.get("exclusive"):
            return True
        used = sum(chat_model_gb(x) for n, x in llms.items() if n != name and
                   self.state(n)["state"] in ("starting", "downloading", "loading", "ready"))
        return used + chat_model_gb(m) + gpu_memory_rule()[0] <= self.vram()

    def _req(self, method, path, body=None, stream=False, timeout=60):
        r = requests.request(method, OLLAMA_URL + path, json=body, stream=stream, timeout=timeout)
        if r.status_code >= 400 and not stream:
            raise RuntimeError(f"Ollama: {r.text[:300]}")
        return r

    @staticmethod
    def _ollama_up():
        try:
            requests.get(OLLAMA_URL + "/api/version", timeout=2)
            return True
        except Exception:
            return False

    def adopt(self):
        """After this server restarts, Ollama keeps its models loaded: mark them ready again."""
        if not self._ollama_up():
            return
        try:
            running = {m["name"] for m in requests.get(OLLAMA_URL + "/api/ps", timeout=5).json().get("models", [])}
        except Exception:
            return
        for name, m in CFG.get("llms", {}).items():
            if m["source"] in running:
                self.state(name).update(state="ready", progress="", error=None)
        for name, m in CFG.get("llms", {}).items():
            if m["source"] in running and not self.fits(name):
                self.exclusive = name

    def ensure_server(self, st):
        with self.lock:
            if (self.proc and self.proc.poll() is None) or self._ollama_up():
                return
            if not shutil.which("ollama"):
                st["progress"] = "installing the chat runtime (about 1.7 GB, once per session)"
                cmd = ("command -v zstd >/dev/null || (apt-get -qq update && apt-get -qq install -y zstd) && "
                       f"curl -fsSL {OLLAMA_TGZ} | zstd -d | tar -x -C /usr")
                r = subprocess.run(["bash", "-c", cmd], capture_output=True, text=True)
                if r.returncode != 0 or not shutil.which("ollama"):
                    raise RuntimeError("Installing Ollama failed: " + (r.stderr or r.stdout)[-300:])
            env = {**os.environ, "OLLAMA_HOST": "127.0.0.1:11434", "OLLAMA_MODELS": "/content/ollama-models",
                   "OLLAMA_FLASH_ATTENTION": "1", "OLLAMA_KV_CACHE_TYPE": "q8_0",
                   "OLLAMA_MAX_LOADED_MODELS": "3", "OLLAMA_KEEP_ALIVE": "-1"}
            self.proc = subprocess.Popen(["ollama", "serve"], env=env, stdout=open(BASE / "ollama.log", "a"),
                                         stderr=subprocess.STDOUT)
            for _ in range(90):
                try:
                    requests.get(OLLAMA_URL + "/api/version", timeout=2)
                    return
                except Exception:
                    time.sleep(1)
            raise RuntimeError("The chat runtime did not start (see ollama.log on the VM).")

    def _options(self, m, extra=None):
        o = {"num_ctx": int(m.get("ctx", 8192)), **(extra or {})}
        vram = self.vram()
        if m.get("role") == "prompt" and 0 < vram < 20:  # a T4: a long context does not fit beside the pictures
            o["num_ctx"] = min(int(o["num_ctx"]), 8192)
        return o

    def start(self, name, wait=False):
        m = self.spec(name)
        st = self.state(name)
        if st["state"] in ("starting", "downloading", "loading", "ready") and not wait:
            return st
        others = [n for n, x in self.models.items() if n != name and x["state"] == "ready"]
        if self.exclusive and self.exclusive != name:
            raise RuntimeError(f"{self.exclusive} is using the whole GPU: stop it in the Chat tab first.")
        st.update(state="starting", progress="", error=None)
        if wait:
            self._start(name, m, others)
        else:
            threading.Thread(target=self._start, args=(name, m, others), daemon=True).start()
        return st

    def _start(self, name, m, others):
        st = self.state(name)
        try:
            self.ensure_server(st)
            if not self.fits(name):
                self.exclusive = name
                st["progress"] = "freeing the GPU"
                for n in others:
                    self.stop(n)
                ENGINE.unload()
            st.update(state="downloading", progress="checking the download")
            self._pull(m, st)
            self._disk = (0, [])
            st.update(state="loading", progress="loading into the GPU")
            self._req("POST", "/api/generate", {"model": m["source"], "keep_alive": -1,
                                                "options": self._options(m)}, timeout=1200)
            st.update(state="ready", progress="")
        except Exception as e:
            traceback.print_exc()
            st.update(state="error", progress="", error=str(e)[:300])
            if self.exclusive == name:
                self.exclusive = None

    def stop(self, name):
        m = self.spec(name)
        try:
            self._req("POST", "/api/generate", {"model": m["source"], "keep_alive": 0}, timeout=120)
        except Exception:
            pass
        self.state(name).update(state="off", progress="", error=None)
        if self.exclusive == name:
            self.exclusive = None
        return self.state(name)

    def chat(self, name, messages, options=None, fmt=None, client_id=None):
        m = self.spec(name)
        job = str(client_id or uuid.uuid4().hex[:10])[:40]
        if job in self.jobs:
            return job
        self.jobs[job] = {"status": "queued", "text": "", "error": None}
        for old in list(self.jobs)[:-40]:
            self.jobs.pop(old, None)

        def run():
            j = self.jobs[job]
            try:
                if self.state(name)["state"] != "ready":
                    if not self.fits(name):
                        raise RuntimeError(f"Start {name} first.")
                    j["status"] = "loading model"
                    self.start(name, wait=True)
                    if self.state(name)["state"] != "ready":
                        raise RuntimeError(self.state(name)["error"] or f"{name} did not start.")
                j["status"] = "running"
                body = {"model": m["source"], "messages": messages, "stream": True, "keep_alive": -1,
                        "options": self._options(m, options)}
                if fmt:
                    body["format"] = fmt
                if "think" in m:
                    body["think"] = bool(m["think"])
                with self._req("POST", "/api/chat", body, stream=True, timeout=None) as r:
                    for line in r.iter_lines():
                        if not line:
                            continue
                        ev = json.loads(line)
                        if ev.get("error"):
                            raise RuntimeError(ev["error"])
                        j["text"] += (ev.get("message") or {}).get("content", "")
                        ENGINE.last_activity = time.time()
                        if ev.get("done"):
                            break
                j["status"] = "done"
            except Exception as e:
                traceback.print_exc()
                j.update(status="error", error=str(e)[:300])
            ENGINE.last_activity = time.time()

        threading.Thread(target=run, daemon=True).start()
        return job


LLM = ChatModels()
PREFETCH = Prefetcher()


def gpu_info():
    if not torch.cuda.is_available():
        return "no GPU"
    free, total = torch.cuda.mem_get_info()
    return f"{torch.cuda.get_device_name(0)}, {(total - free) / 2**30:.1f}/{total / 2**30:.1f} GB used"


def list_outputs(limit=60):
    """Newest images (.png) and videos (.mp4; their .jpg poster and .mp4.json details sit beside them)."""
    files = sorted([*OUT.glob("*.png"), *OUT.glob("*.mp4")], key=lambda p: p.stat().st_mtime, reverse=True)
    return [str(p) for p in files[:limit]]


# ---------------------------------------------------------------- JSON API (VM-local only)
api = FastAPI()


@api.get("/status")
def api_status():
    return {"status": ENGINE.status, "error": ENGINE.error, "model": ENGINE.model, "arch": ENGINE.arch,
            "loaded_loras": list(ENGINE.loaded_loras), "gpu": gpu_info(),
            "ui_url": TUNNEL["url"], "ui_user": UI_USER, "ui_password": UI_PASS,
            "models": {k: v.get("arch", "sdxl") for k, v in CFG["models"].items()},
            "loras": {k: {"arch": v.get("arch", "sdxl"), "default_weight": v.get("default_weight", 1.0)}
                      for k, v in CFG["loras"].items()},
            "default_model": CFG["default_model"], "defaults": CFG["defaults"],
            "train": TRAIN.view(),
            "idle_seconds": 0 if ENGINE.status.startswith(("generating", "loading")) or TRAIN.busy() else
            int(time.time() - ENGINE.last_activity),
            "schedulers": list(SCHEDULERS), "llm": LLM.view(), "server_version": SERVER_VERSION,
            "downloads": PREFETCH.view(), "on_disk": PREFETCH.on_disk_list(),
            "disk": {"free_gb": round(disk_free_mb() / 1024, 1),
                     "total_gb": round(shutil.disk_usage(BASE).total / (1 << 30), 1)}}


@api.post("/generate")
def api_generate(params: dict = Body(...)):
    cid = params.pop("client_id", None)
    return {"job": ENGINE.submit(params, cid)}


def _snapshot():
    st = api_status()
    llm_jobs = {k: v for k, v in list(LLM.jobs.items())[-20:]}
    return {"status": st, "jobs": ENGINE.queue_view(), "llm_jobs": llm_jobs}


@api.get("/snapshot")
def api_snapshot(since: str = "", wait: float = 0):
    """Everything the backend needs in one call. With wait, holds the answer until something changes
    (compared with the `sig` the caller already has), at most 20 s: one Colab call covers many updates."""
    import hashlib
    end = time.time() + min(max(wait, 0), 20)
    while True:
        snap = _snapshot()
        # GPU memory and idle time change all the time: they do not count as a change.
        key = {**snap, "status": {k: v for k, v in snap["status"].items() if k not in ("gpu", "idle_seconds", "disk")}}
        sig = hashlib.md5(json.dumps(key, sort_keys=True, default=str).encode()).hexdigest()[:12]
        if sig != since or time.time() >= end:
            return {**snap, "sig": sig}
        time.sleep(0.3)


@api.get("/job/{job}")
def api_job(job: str, wait: float = 0):
    """With wait, holds the answer until the job ends (at most 20 s)."""
    end = time.time() + min(max(wait, 0), 20)
    while True:
        j = ENGINE.jobs.get(job, {"status": "unknown"})
        if time.time() >= end or j.get("status") in ("done", "error", "unknown"):
            return {**j, "progress": ENGINE.status}
        time.sleep(0.25)


@api.post("/train/start")
def api_train_start(body: dict = Body(...)):
    """{id, name, model, zip: the dataset on this VM, steps, rank?, lr?, resolution?} -> the training."""
    try:
        return {"train": TRAIN.start(body)}
    except (ValueError, RuntimeError, KeyError) as e:
        return {"error": str(e)}


@api.get("/train/status")
def api_train_status():
    return {"train": TRAIN.view()}


@api.post("/train/cancel")
def api_train_cancel():
    return {"train": TRAIN.cancel()}


@api.post("/llm/start")
def api_llm_start(body: dict = Body(...)):
    if TRAIN.busy():
        return {"state": "error", "error": "A LoRA is training on the GPU: wait for it or stop it first."}
    try:
        return LLM.start(body["name"])
    except (ValueError, RuntimeError) as e:
        return {"state": "error", "error": str(e)}


@api.post("/llm/pull")
def api_llm_pull(body: dict = Body(...)):
    try:
        return LLM.download(body["name"])
    except (ValueError, RuntimeError) as e:
        return {"state": "error", "error": str(e)}


@api.get("/llm/status")
def api_llm_status():
    return LLM.view()


@api.post("/llm/stop")
def api_llm_stop(body: dict = Body(...)):
    return LLM.stop(body["name"])


@api.post("/llm/chat")
def api_llm_chat(body: dict = Body(...)):
    ENGINE.last_activity = time.time()
    return {"job": LLM.chat(body["name"], body["messages"], body.get("options"), body.get("format"),
                            body.get("client_id"))}


@api.get("/llm/job/{job}")
def api_llm_job(job: str, since: int = -1, wait: float = 0):
    """With wait, holds the answer until the text is longer than `since` or the job ends (at most 20 s)."""
    end = time.time() + min(max(wait, 0), 20)
    while True:
        j = LLM.jobs.get(job, {"status": "unknown", "text": "", "error": "Unknown chat job."})
        if time.time() >= end or len(j["text"]) > since or j["status"] in ("done", "error", "unknown"):
            return j
        time.sleep(0.25)


@api.post("/prefetch")
def api_prefetch(body: dict = Body(...)):
    """{items: [{kind, name}]}: download these to the VM's disk without loading them."""
    return {"queued": PREFETCH.add(body.get("items") or [])}


@api.post("/prefetch/cancel")
def api_prefetch_cancel():
    PREFETCH.cancel()
    return {"ok": True}


@api.post("/unload")
def api_unload():
    ENGINE.unload()
    return {"ok": True}


@api.post("/load")
def api_load(body: dict = Body(...)):
    def run():
        try:
            ENGINE.load(body["model"])
        except Exception:
            pass
    threading.Thread(target=run, daemon=True).start()
    return {"ok": True}


@api.post("/add")
def api_add(body: dict = Body(...)):
    kind = body["kind"]  # "models" or "loras"
    entry = {"source": body["source"], "arch": body.get("arch", "sdxl")}
    if kind == "loras":
        entry["default_weight"] = float(body.get("weight", 1.0))
    entry.update({k: body[k] for k in ("high", "low", "i2v_high", "i2v_low", "i2v_source", "low_source") if body.get(k)})
    save_addition(kind, body["name"], entry)
    return {"ok": True}


@api.post("/remove")
def api_remove(body: dict = Body(...)):
    kind, name = body["kind"], body["name"]
    path = BASE / "user_additions.json"
    add = json.loads(path.read_text()) if path.exists() else {"models": {}, "loras": {}}
    add.get(kind, {}).pop(name, None)
    path.write_text(json.dumps(add, indent=2))
    CFG[kind].pop(name, None)
    return {"ok": True}


@api.post("/secrets")
def api_secrets(body: dict = Body(...)):
    """Update download tokens without restarting (the backend pushes them here)."""
    global HF_TOKEN, CIVITAI_TOKEN, CIVITAI_RED_TOKEN
    if "civitai_token" in body:
        CIVITAI_TOKEN = body["civitai_token"] or None
    if "civitai_red_token" in body:
        CIVITAI_RED_TOKEN = body["civitai_red_token"] or None
    if "hf_token" in body:
        HF_TOKEN = body["hf_token"] or None
    return {"ok": True}


@api.get("/outputs")
def api_outputs():
    return {"files": list_outputs(500)}


# ---------------------------------------------------------------- Gradio UI
def parse_lora_text(selected, text):
    weights = {}
    for part in re.split(r"[,\n]", text or ""):
        if ":" in part:
            n, w = part.rsplit(":", 1)
            try:
                weights[n.strip()] = float(w)
            except ValueError:
                pass
    names = list(dict.fromkeys(list(selected or []) + list(weights)))
    return [(n, weights.get(n, CFG["loras"].get(n, {}).get("default_weight", 1.0))) for n in names]


def build_ui():
    dfl = CFG["defaults"]

    def ui_generate(prompt, neg, model, lora_sel, lora_text, steps, cfg, w, h, sched, seed, count):
        if not prompt.strip():
            raise gr.Error("Write a prompt first.")
        params = {"prompt": prompt, "negative_prompt": neg, "model": model,
                  "loras": [list(x) for x in parse_lora_text(lora_sel, lora_text)],
                  "steps": steps, "cfg": cfg, "width": w, "height": h, "scheduler": sched,
                  "seed": int(seed), "count": int(count)}
        try:
            res = ENGINE.generate(params)
        except Exception as e:
            raise gr.Error(str(e))
        return res["files"], f"Seed {res['seed']} · {res['model']} · saved to {OUT}", res["seed"]

    def refresh():
        return (gr.update(choices=image_models(), value=ENGINE.model if ENGINE.model in image_models()
                          else CFG["default_model"]),
                gr.update(choices=list(CFG["loras"])),
                f"Status: {ENGINE.status} · model: {ENGINE.model} · {gpu_info()}"
                + (f"\n\nError: {ENGINE.error}" if ENGINE.error else ""))

    def add_model(name, source, arch):
        if not name or not source:
            raise gr.Error("Name and source are required.")
        save_addition("models", name.strip(), {"source": source.strip(), "arch": arch})
        return refresh()

    def add_lora(name, source, arch, weight, upload):
        if not name:
            raise gr.Error("Name is required.")
        if upload is not None:
            dest = LORAS_DIR / f"{_safe(name)}.safetensors"
            src_path = upload if isinstance(upload, str) else upload.name
            Path(dest).write_bytes(Path(src_path).read_bytes())
            source = str(dest)
        if not source:
            raise gr.Error("Give a URL or upload a .safetensors file.")
        save_addition("loras", name.strip(),
                      {"source": source.strip(), "arch": arch, "default_weight": float(weight)})
        return refresh()

    with gr.Blocks(title="Colab ImageGen") as demo:
        gr.Markdown("## Colab ImageGen")
        with gr.Tab("Generate"):
            with gr.Row():
                with gr.Column(scale=2):
                    prompt = gr.Textbox(label="Prompt", lines=4)
                    neg = gr.Textbox(label="Negative prompt", lines=2, value=dfl.get("negative_prompt", ""))
                    with gr.Row():
                        model = gr.Dropdown(image_models(), value=CFG["default_model"], label="Model")
                        sched = gr.Dropdown(list(SCHEDULERS), value=dfl["scheduler"], label="Sampler")
                    lora_sel = gr.CheckboxGroup(list(CFG["loras"]), label="LoRAs (default weight)")
                    lora_text = gr.Textbox(label="LoRA weights, optional (name:weight, ...)",
                                           placeholder="detail-tweaker-xl:0.8")
                    with gr.Row():
                        steps = gr.Slider(1, 80, value=dfl["steps"], step=1, label="Steps")
                        cfg = gr.Slider(1, 15, value=dfl["cfg"], step=0.5, label="CFG")
                    with gr.Row():
                        w = gr.Slider(512, 1536, value=dfl["width"], step=64, label="Width")
                        h = gr.Slider(512, 1536, value=dfl["height"], step=64, label="Height")
                    with gr.Row():
                        seed = gr.Number(value=-1, precision=0, label="Seed (-1 = random)")
                        count = gr.Slider(1, 8, value=1, step=1, label="Images")
                    go = gr.Button("Generate", variant="primary")
                with gr.Column(scale=3):
                    gallery = gr.Gallery(label="Result", height=720, columns=2)
                    info = gr.Markdown()
                    last_seed = gr.Number(visible=False)
            go.click(ui_generate, [prompt, neg, model, lora_sel, lora_text, steps, cfg, w, h, sched, seed, count],
                     [gallery, info, last_seed])
            prompt.submit(ui_generate, [prompt, neg, model, lora_sel, lora_text, steps, cfg, w, h, sched, seed,
                                        count], [gallery, info, last_seed])
        with gr.Tab("History"):
            hist = gr.Gallery(columns=4, height=800)
            gr.Button("Refresh").click(lambda: list_outputs(), None, hist)
        with gr.Tab("Models & LoRAs"):
            status_md = gr.Markdown()
            gr.Button("Refresh status").click(refresh, None, [model, lora_sel, status_md])
            gr.Markdown("### Add a model\nSource: a Hugging Face repo in diffusers format "
                        "(`owner/repo`), or a direct link to a `.safetensors` checkpoint "
                        "(Civitai and civitai.red download links work when CIVITAI_TOKEN is set).")
            with gr.Row():
                m_name = gr.Textbox(label="Name")
                m_src = gr.Textbox(label="Source")
                m_arch = gr.Radio(["sdxl", "sd15"], value="sdxl", label="Type")
            gr.Button("Add model").click(add_model, [m_name, m_src, m_arch], [model, lora_sel, status_md])
            gr.Markdown("### Add a LoRA\nA URL or an uploaded `.safetensors` file.")
            with gr.Row():
                l_name = gr.Textbox(label="Name")
                l_src = gr.Textbox(label="URL")
                l_arch = gr.Radio(["sdxl", "sd15"], value="sdxl", label="Type")
                l_w = gr.Slider(-2, 2, value=1.0, step=0.05, label="Default weight")
            l_up = gr.File(label="or upload .safetensors", file_types=[".safetensors"])
            gr.Button("Add LoRA").click(add_lora, [l_name, l_src, l_arch, l_w, l_up], [model, lora_sel, status_md])
        demo.load(refresh, None, [model, lora_sel, status_md])
    return demo


# ---------------------------------------------------------------- tunnel
def start_cloudflared(port):
    binary = BASE / "cloudflared"
    if not binary.exists():
        print("cloudflared missing; no public URL")
        return
    proc = subprocess.Popen([str(binary), "tunnel", "--no-autoupdate", "--url", f"http://127.0.0.1:{port}"],
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)

    def reader():
        for line in proc.stdout:
            m = re.search(r"https://[-a-z0-9]+\.trycloudflare\.com", line)
            if m and not TUNNEL["url"]:
                TUNNEL["url"] = m.group(0)
                print("UI URL:", TUNNEL["url"], flush=True)
    threading.Thread(target=reader, daemon=True).start()


def main():
    (BASE / "server.pid").write_text(str(os.getpid()))
    server = uvicorn.Server(uvicorn.Config(api, host="127.0.0.1", port=7861, log_level="warning"))
    threading.Thread(target=server.run, daemon=True).start()

    if os.environ.get("IMGGEN_TRAIN_ONLY"):
        # A VM of its own for LoRA training: no image model, web UI or tunnel, just the API for /train.
        ENGINE.status = "ready"
        print("server ready (training only)", flush=True)
        while True:
            time.sleep(3600)

    LLM.adopt()  # before the preload: a running exclusive chat model keeps the GPU

    def preload():
        if LLM.exclusive or not CFG.get("preload", True):
            ENGINE.status = "ready"  # the big chat model has the GPU, or the owner started it for the agent
            return
        try:
            ENGINE.load(CFG["default_model"])
        except Exception:
            pass
    threading.Thread(target=preload, daemon=True).start()

    demo = build_ui()
    demo.queue(default_concurrency_limit=1)
    use_gradio_share = CFG.get("tunnel", "cloudflared") == "gradio"
    demo.launch(server_name="127.0.0.1", server_port=7860, auth=(UI_USER, UI_PASS),
                share=use_gradio_share, prevent_thread_lock=True, show_error=True,
                allowed_paths=[str(OUT)])
    if use_gradio_share:
        TUNNEL["url"] = demo.share_url
    else:
        start_cloudflared(7860)
    print("server ready", flush=True)
    while True:
        time.sleep(3600)


if __name__ == "__main__":
    main()
