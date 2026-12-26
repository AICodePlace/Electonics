"""The server's own list of models and LoRAs, plus download tokens.

Kept in IMGGEN_DATA (catalog.json, secrets.json), so it survives GPU sessions and is
available while the GPU is off. It is seeded once from ../config.json. When a session
starts, the backend sends it to the VM as the VM's config.json.
"""
import json
import os
import re
import threading
from pathlib import Path

NAME_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,59}$")
HF_REPO_RE = re.compile(r"^[A-Za-z0-9][\w.-]*/[\w.-]+$")
KINDS = ("models", "loras")
ARCHS = ("sdxl", "sd15", "wan5b", "wan14b")  # wan5b: Wan 2.2 TI2V-5B video; wan14b: Wan 2.2 A14B (diffusers repos)
VIDEO_ARCHS = ("wan5b", "wan14b")
BIG_ARCHS = ("wan14b",)  # only offered while an A100 runs (see Catalog.big_ok)
ARCH_ERROR = "arch must be 'sdxl', 'sd15', 'wan5b' or 'wan14b' (video)."
# wan14b models: the two experts as single files, for text-to-video and image-to-video (diffusers repo "source"
# for the rest); wan14b LoRAs: "low_source" is the low-noise file (else "source" goes on both experts).
WAN14_FIELDS = ("high", "low", "i2v_high", "i2v_low", "i2v_source", "low_source")
EXTRA_FIELDS = ("base_model", "trigger_words", "title", "civitai_url", "size_mb", "vae", "family", "category") + WAN14_FIELDS
CATEGORIES = ("sex", "bdsm", "hentai", "pixg", "presex", "ansex", "hesex", "gore", "any")  # app modes; "any" shows in every mode (God mode shows all)


SEXUAL_CATEGORIES = ("sex", "bdsm", "hentai", "pixg", "presex", "ansex", "hesex")


def categories(c):
    """The modes a model or LoRA shows in: its category, one mode or several ("sex,bdsm")."""
    if isinstance(c, (list, tuple)):
        c = ",".join(str(x) for x in c)
    return [x for x in (p.strip() for p in str(c or "").split(",")) if x]


def clean_category(c):
    """A category to store: one or several modes ("sex,bdsm"), "any" alone; gore never with a sexual mode."""
    cs = list(dict.fromkeys(categories(c)))
    bad = [x for x in cs if x not in CATEGORIES]
    if not cs or bad:
        raise ValueError("category must be one or more of " + ", ".join(CATEGORIES) + ", separated by commas.")
    if "any" in cs and len(cs) > 1:
        raise ValueError("'any' (every mode) can't be combined with other modes.")
    if "gore" in cs and any(x in SEXUAL_CATEGORIES for x in cs):
        raise ValueError("Gore can't be combined with a sexual mode.")
    return ",".join(cs)


def category_of(kind, e):
    return e.get("category") or ("any" if kind == "models" else "sex")
FAMILIES = ("sdxl", "pony", "illustrious", "sd15", "wan5b", "wan14b", "any")  # "any": a LoRA for every model of its arch


def family_of(entry):
    """Which models a LoRA is made for, or which LoRAs suit a model: Pony and Illustrious LoRAs only work
    well on their own kind of SDXL model. Set explicitly with "family", else from Civitai's base model."""
    if entry.get("family") in FAMILIES:
        return entry["family"]
    arch = entry.get("arch", "sdxl")
    if arch != "sdxl":
        return arch
    b = (entry.get("base_model") or "").lower()
    if "pony" in b:
        return "pony"
    if "illustrious" in b or "noobai" in b:
        return "illustrious"
    return "sdxl"


def lora_fits(lora, model):
    """True when a LoRA is made for this model (same arch, and same family unless the LoRA is "any")."""
    if lora.get("arch", "sdxl") != model.get("arch", "sdxl"):
        return False
    f = family_of(lora)
    return f == "any" or f == family_of(model)


def check_source(source):
    s = source.strip()
    if s.startswith(("https://", "http://", "hf:", "/")) or HF_REPO_RE.match(s):
        return s
    raise ValueError("Source must be a download link, a Hugging Face repo (owner/name) or hf:owner/repo/file.")


class Catalog:
    def __init__(self, data_dir: Path, seed_config: Path):
        self.path = data_dir / "catalog.json"
        self.seed_config = seed_config
        self.lock = threading.RLock()
        if self.path.exists():
            self.data = json.loads(self.path.read_text())
        else:
            cfg = json.loads(seed_config.read_text())
            self.data = {"default_model": cfg["default_model"], "models": cfg["models"], "loras": cfg["loras"]}
            self._save()

    def _save(self):
        tmp = self.path.with_suffix(".tmp")
        tmp.write_text(json.dumps(self.data, indent=2))
        tmp.replace(self.path)

    # -- views
    big_ok = staticmethod(lambda: True)  # the app sets it: True while a GPU that runs BIG_ARCHS is on

    def _items(self, kind, everything):
        show = everything or self.big_ok()
        return sorted((n, e) for n, e in self.data[kind].items() if show or e.get("arch", "sdxl") not in BIG_ARCHS)

    def listing(self, everything=False):
        """Models and LoRAs to pick from (Wan 14B only while an A100 runs); everything=True: all of them."""
        with self.lock:
            out = {"default_model": self.data["default_model"]}
            for kind in KINDS:
                out[kind] = [{"name": n, **e, "family": family_of(e), "category": category_of(kind, e)}
                             for n, e in self._items(kind, everything)]
            return out

    def state_view(self, everything=False):
        """The compact form /api/state has always returned."""
        with self.lock:
            models = self._items("models", everything)
            return {
                "models": {n: e.get("arch", "sdxl") for n, e in models},
                "model_families": {n: family_of(e) for n, e in models},
                # models default to every mode; LoRAs to sex
                "model_categories": {n: e.get("category", "any") for n, e in models},
                # download sizes (MB) where known: "models/name" or "loras/name"
                "sizes": {f"{k}/{n}": e["size_mb"] for k in KINDS for n, e in self.data[k].items()
                          if e.get("size_mb")},
                "loras": {n: {"arch": e.get("arch", "sdxl"), "default_weight": e.get("default_weight", 1.0),
                              "trigger_words": e.get("trigger_words", []), "family": family_of(e),
                              "category": e.get("category", "sex")}
                          for n, e in self._items("loras", everything)},
                "default_model": self.data["default_model"],
            }

    def vm_config(self):
        """config.json for the VM: the repo's settings with this catalog's models and LoRAs."""
        with self.lock:
            cfg = json.loads(self.seed_config.read_text())
            cfg["default_model"] = self.data["default_model"]
            cfg["models"] = {n: {k: v for k, v in e.items() if k in ("source", "arch", "vae") + WAN14_FIELDS}
                             for n, e in self.data["models"].items()}
            cfg["loras"] = {n: {k: v for k, v in e.items() if k in ("source", "arch", "default_weight", "low_source")}
                            for n, e in self.data["loras"].items()}
            return cfg

    # -- changes
    def add(self, kind, name, source, arch="sdxl", weight=1.0, replace=False, **extra):
        if kind not in KINDS:
            raise ValueError("kind must be 'models' or 'loras'.")
        name = (name or "").strip()
        if not NAME_RE.match(name):
            raise ValueError("Name: letters, digits, '.', '_' or '-', up to 60 characters.")
        if arch not in ARCHS:
            raise ValueError(ARCH_ERROR)
        entry = {"source": check_source(source), "arch": arch}
        if kind == "loras":
            entry["default_weight"] = max(-2.0, min(2.0, float(weight)))
        if extra.get("category") not in (None, "", []):
            extra = {**extra, "category": clean_category(extra["category"])}
        for k in EXTRA_FIELDS:
            if extra.get(k) not in (None, "", []):
                entry[k] = extra[k]
        with self.lock:
            if name in self.data[kind] and not replace:
                raise KeyError(f"'{name}' already exists. Pick another name or remove it first.")
            self.data[kind][name] = entry
            self._save()
        return {"name": name, **entry}

    def update(self, kind, name, **changes):
        with self.lock:
            e = self.data.get(kind, {}).get(name)
            if e is None:
                raise LookupError(f"No {kind[:-1]} named '{name}'.")
            if "default_weight" in changes and kind == "loras":
                e["default_weight"] = max(-2.0, min(2.0, float(changes["default_weight"])))
            if "trigger_words" in changes:
                e["trigger_words"] = [w.strip() for w in changes["trigger_words"] if w.strip()]
            if "family" in changes:
                if changes["family"] in (None, "", "auto"):
                    e.pop("family", None)
                elif changes["family"] not in FAMILIES:
                    raise ValueError("family must be one of " + ", ".join(FAMILIES) + " (or 'auto').")
                else:
                    e["family"] = changes["family"]
            if "category" in changes:
                e["category"] = clean_category(changes["category"])
            if "arch" in changes:
                if changes["arch"] not in ARCHS:
                    raise ValueError(ARCH_ERROR)
                e["arch"] = changes["arch"]
            self._save()
            return {"name": name, **e}

    def remove(self, kind, name):
        with self.lock:
            if name not in self.data.get(kind, {}):
                raise LookupError(f"No {kind[:-1]} named '{name}'.")
            if kind == "models" and name == self.data["default_model"]:
                raise ValueError("That is the default model: choose another default first.")
            del self.data[kind][name]
            self._save()

    def is_video_model(self, name):
        with self.lock:
            e = self.data["models"].get(name or "")
            return bool(e) and e.get("arch") in VIDEO_ARCHS

    def set_default(self, name):
        with self.lock:
            if name not in self.data["models"]:
                raise LookupError(f"No model named '{name}'.")
            if self.data["models"][name].get("arch") in VIDEO_ARCHS:
                raise ValueError("The default must be an image model: it is loaded when the GPU starts.")
            self.data["default_model"] = name
            self._save()

    def get(self, kind, name):
        with self.lock:
            e = self.data.get(kind, {}).get(name)
            return None if e is None else {"name": name, **e}


class Secrets:
    """Download tokens, kept in secrets.json (mode 600) and exported to the environment,
    which is where imggen.py picks them up when it starts a VM. Never returned by the API."""
    KEYS = {"civitai_token": "CIVITAI_TOKEN", "civitai_red_token": "CIVITAI_RED_TOKEN", "hf_token": "HF_TOKEN"}

    def __init__(self, data_dir: Path):
        self.path = data_dir / "secrets.json"
        self.values = json.loads(self.path.read_text()) if self.path.exists() else {}
        for k, env in self.KEYS.items():
            if self.values.get(k):
                os.environ[env] = self.values[k]

    def set(self, key, value):
        if key not in self.KEYS:
            raise ValueError(f"Unknown token '{key}'.")
        value = (value or "").strip()
        if value:
            self.values[key] = value
            os.environ[self.KEYS[key]] = value
        else:
            self.values.pop(key, None)
            os.environ.pop(self.KEYS[key], None)
        self.path.touch(mode=0o600, exist_ok=True)
        os.chmod(self.path, 0o600)
        self.path.write_text(json.dumps(self.values))

    def get(self, key):
        return os.environ.get(self.KEYS[key]) or None

    def status(self):
        return {k: bool(os.environ.get(env)) for k, env in self.KEYS.items()}
