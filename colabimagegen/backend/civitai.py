"""Turn a Civitai link into a catalog entry (model or LoRA), using Civitai's public API.

Accepted inputs:
    https://civitai.com/models/133005/juggernaut-xl
    https://civitai.com/models/133005?modelVersionId=1759168
    https://civitai.com/api/download/models/1759168
    133005            (model id)        v:1759168 (version id)
"""
import json
import re
import urllib.error
import urllib.parse
import urllib.request

API = "https://civitai.com/api/v1"

# Civitai "baseModel" -> what the image server can load.
SDXL_BASES = ("sdxl", "pony", "illustrious", "noobai", "playground")
SD15_BASES = ("sd 1.4", "sd 1.5")
MODEL_TYPES = {"checkpoint": "models"}
LORA_TYPES = {"lora": "loras", "locon": "loras", "dora": "loras", "lycoris": "loras"}


class CivitaiError(ValueError):
    pass


def _get(url, token):
    headers = {"User-Agent": "imggen-backend", "Accept": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=30) as r:
            return json.loads(r.read())
    except urllib.error.HTTPError as e:
        if e.code in (400, 404):
            raise CivitaiError("Civitai has no model or version with that id.")
        if e.code in (401, 403):
            raise CivitaiError("Civitai refused the request: set your Civitai token first.")
        raise CivitaiError(f"Civitai API error {e.code}.")
    except urllib.error.URLError as e:
        raise CivitaiError(f"Can't reach Civitai: {e.reason}")


def parse_ref(text):
    """Return (model_id, version_id); either may be None."""
    t = text.strip()
    if re.fullmatch(r"\d+", t):
        return int(t), None
    m = re.fullmatch(r"v:(\d+)", t)
    if m:
        return None, int(m.group(1))
    u = urllib.parse.urlparse(t if "://" in t else "https://" + t)
    if not u.netloc.endswith("civitai.com"):
        raise CivitaiError("Not a Civitai link.")
    q = urllib.parse.parse_qs(u.query)
    version = int(q["modelVersionId"][0]) if q.get("modelVersionId", [""])[0].isdigit() else None
    m = re.search(r"/api/download/models/(\d+)", u.path)
    if m:
        return None, int(m.group(1))
    m = re.search(r"/models/(\d+)", u.path)
    if m:
        return int(m.group(1)), version
    if version:
        return None, version
    raise CivitaiError("Could not find a model id in that link.")


VIDEO_BASES = {"wan video 2.2 ti2v-5b": "wan5b"}  # video LoRAs the server can run


def arch_of(base_model):
    b = (base_model or "").lower()
    if b in VIDEO_BASES:
        return VIDEO_BASES[b]
    if any(b.startswith(x) for x in SD15_BASES):
        return "sd15"
    if any(x in b for x in SDXL_BASES):
        return "sdxl"
    raise CivitaiError(f"Base model '{base_model}' is not supported (only SDXL-family, SD 1.5 and, for LoRAs, "
                       "Wan Video 2.2 TI2V-5B).")


def _supported(base):
    try:
        arch_of(base)
        return True
    except CivitaiError:
        return False


def slug(name):
    s = re.sub(r"[^a-z0-9]+", "-", name.lower()).strip("-")
    return (s[:48].rstrip("-") or "civitai-model")


def resolve(text, token=None):
    """Look the link up on Civitai. Returns (kind, suggested_name, entry)."""
    model_id, version_id = parse_ref(text)
    if version_id:
        v = _get(f"{API}/model-versions/{version_id}", token)
        model_id = v.get("modelId", model_id)
        mtype = (v.get("model") or {}).get("type", "")
        mname = (v.get("model") or {}).get("name", "")
    else:
        m = _get(f"{API}/models/{model_id}", token)
        versions = m.get("modelVersions") or []
        if not versions:
            raise CivitaiError("That model has no downloadable versions.")
        # The newest version this server can run (a model's newest is often for another base model).
        v = next((x for x in versions if _supported(x.get("baseModel"))), versions[0])
        mtype, mname = m.get("type", ""), m.get("name", "")

    kind = MODEL_TYPES.get(mtype.lower()) or LORA_TYPES.get(mtype.lower())
    if not kind:
        raise CivitaiError(f"Civitai type '{mtype}' is not supported (only Checkpoint and LoRA).")
    files = [f for f in v.get("files", []) if (f.get("metadata") or {}).get("format") == "SafeTensor"] \
        or v.get("files", [])
    if not files:
        raise CivitaiError("That version has no files.")
    f = next((x for x in files if x.get("primary")), files[0])
    base = v.get("baseModel", "")
    if kind == "models" and arch_of(base) in VIDEO_BASES.values():
        raise CivitaiError("Video checkpoints can't be added from Civitai: only video LoRAs.")
    entry = {
        "source": f["downloadUrl"],
        "arch": arch_of(base),
        "base_model": base,
        "trigger_words": [w.strip() for w in (v.get("trainedWords") or []) if w and w.strip()],
        "title": f"{mname} ({v.get('name', '')})".strip(),
        "civitai_url": f"https://civitai.com/models/{model_id}?modelVersionId={v.get('id')}",
        "size_mb": round((f.get("sizeKB") or 0) / 1024),
    }
    return kind, slug(mname), entry
