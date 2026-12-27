"""Turn a Civitai link into a catalog entry (model or LoRA), using Civitai's public API.

Accepted inputs:
    https://civitai.com/models/133005/juggernaut-xl
    https://civitai.com/models/133005?modelVersionId=1759168
    https://civitai.com/api/download/models/1759168
    the same links on civitai.red (Civitai's site for adult content; same API, same ids)
    133005            (model id)        v:1759168 (version id)
"""
import json
import re
import urllib.error
import urllib.parse
import urllib.request

HOSTS = ("civitai.com", "civitai.red")  # same catalog and ids; adult content is shown on civitai.red


def _api(host):
    return f"https://{host}/api/v1"

# Civitai "baseModel" -> what the image server can load.
SDXL_BASES = ("sdxl", "pony", "illustrious", "noobai", "playground")
SD15_BASES = ("sd 1.4", "sd 1.5")
MODEL_TYPES = {"checkpoint": "models"}
LORA_TYPES = {"lora": "loras", "locon": "loras", "dora": "loras", "lycoris": "loras"}


class CivitaiError(ValueError):
    pass


class NotFound(CivitaiError):
    """Not found or refused on one host: worth trying the other one."""


def _get(url, token):
    headers = {"User-Agent": "imggen-backend", "Accept": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=30) as r:
            return json.loads(r.read())
    except urllib.error.HTTPError as e:
        if e.code in (400, 404):
            raise NotFound("Civitai has no model or version with that id.")
        if e.code in (401, 403):
            raise NotFound("Civitai refused the request: set your Civitai token first.")
        raise CivitaiError(f"Civitai API error {e.code}.")
    except urllib.error.URLError as e:
        raise CivitaiError(f"Can't reach Civitai: {e.reason}")


def host_of(netloc):
    """civitai.com or civitai.red for a link's host, else None."""
    n = netloc.lower().split(":")[0]
    return next((h for h in HOSTS if n == h or n.endswith("." + h)), None)


def stats(host, ids, token=None):
    """Civitai's numbers for many models at once: {model_id: {downloads, up, down}} (thumbs up are the likes).
    Asks 100 ids a call; ids Civitai no longer has are left out."""
    out, ids = {}, sorted({int(i) for i in ids})
    for n in range(0, len(ids), 100):
        part = ids[n:n + 100]
        q = "&".join(f"ids={i}" for i in part)
        d = _get(f"{_api(host)}/models?{q}&nsfw=true&limit=100", token)
        for m in d.get("items") or []:
            st = m.get("stats") or {}
            out[int(m["id"])] = {"downloads": st.get("downloadCount"), "up": st.get("thumbsUpCount"),
                                 "down": st.get("thumbsDownCount")}
    return out


def parse_ref(text):
    """Return (model_id, version_id, host); ids may be None, host is the link's site (civitai.com by default)."""
    t = text.strip()
    if re.fullmatch(r"\d+", t):
        return int(t), None, HOSTS[0]
    m = re.fullmatch(r"v:(\d+)", t)
    if m:
        return None, int(m.group(1)), HOSTS[0]
    u = urllib.parse.urlparse(t if "://" in t else "https://" + t)
    host = host_of(u.netloc)
    if not host:
        raise CivitaiError("Not a Civitai link (civitai.com or civitai.red).")
    q = urllib.parse.parse_qs(u.query)
    version = int(q["modelVersionId"][0]) if q.get("modelVersionId", [""])[0].isdigit() else None
    m = re.search(r"/api/download/models/(\d+)", u.path)
    if m:
        return None, int(m.group(1)), host
    m = re.search(r"/models/(\d+)", u.path)
    if m:
        return int(m.group(1)), version, host
    if version:
        return None, version, host
    raise CivitaiError("Could not find a model id in that link.")


VIDEO_BASES = {"wan video 2.2 ti2v-5b": "wan5b", "wan video 2.2 t2v-a14b": "wan14b",
               "wan video 2.2 i2v-a14b": "wan14b"}  # video LoRAs the server can run (14B: on an A100)


def arch_of(base_model):
    b = (base_model or "").lower()
    if b in VIDEO_BASES:
        return VIDEO_BASES[b]
    if any(b.startswith(x) for x in SD15_BASES):
        return "sd15"
    if any(x in b for x in SDXL_BASES):
        return "sdxl"
    raise CivitaiError(f"Base model '{base_model}' is not supported (only SDXL-family, SD 1.5 and, for LoRAs, "
                       "Wan Video 2.2 TI2V-5B or A14B).")


def _supported(base):
    try:
        arch_of(base)
        return True
    except CivitaiError:
        return False


def slug(name):
    s = re.sub(r"[^a-z0-9]+", "-", name.lower()).strip("-")
    return (s[:48].rstrip("-") or "civitai-model")


def _first_choices(text):
    """Random-choice groups "{a|b|c}" (dynamic prompts) replaced by their first choice, nested ones too."""
    while True:
        out = re.sub(r"\{([^{}]*)\}", lambda m: m.group(1).split("|")[0], text)
        if out == text:
            return re.sub(r"[{}]", "", out).replace("|", ",")
        text = out


def _triggers(words):
    """Trigger words without empties, duplicates and A1111 "<lora:name:1>" tags (meaningless here).

    Some authors paste a whole random-choice prompt ("{red|blue} hair, {a, b|c}"): each group becomes its first
    choice before the split on commas, so no keyword is a cut-off piece of a group."""
    out = []
    for w in words or []:
        for part in _first_choices(re.sub(r"<lora:[^>]*>", ",", w or "")).split(","):
            part = re.sub(r"\s+", " ", part).strip()
            if part and part not in out:
                out.append(part)
    return out


def token_for(host, tokens):
    """The token for a host: its own, else the other site's (one Civitai account works on both)."""
    tokens = tokens or {}
    own = tokens.get("civitai_red_token" if host == "civitai.red" else "civitai_token")
    return own or tokens.get("civitai_token") or tokens.get("civitai_red_token")


def resolve(text, tokens=None):
    """Look the link up on Civitai: first on the link's site, then on the other one
    (some adult models are only shown on civitai.red). Returns (kind, suggested_name, entry).
    tokens: {"civitai_token": ..., "civitai_red_token": ...}; a plain string is the civitai.com token."""
    if isinstance(tokens, str) or tokens is None:
        tokens = {"civitai_token": tokens}
    model_id, version_id, first = parse_ref(text)
    error = None
    for host in (first,) + tuple(h for h in HOSTS if h != first):
        try:
            return _resolve_on(host, model_id, version_id, token_for(host, tokens))
        except NotFound as e:
            error = error or e
    raise error


def refuse_flagged(m):
    """Civitai marks models of real people (poi) and of minors: those are never added."""
    if m.get("poi"):
        raise CivitaiError("That model depicts a real person: it can't be added.")
    if m.get("minor"):
        raise CivitaiError("That model is marked as depicting minors: it can't be added.")


def _resolve_on(host, model_id, version_id, token):
    API = _api(host)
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
        refuse_flagged(m)
    if version_id:
        refuse_flagged(v.get("model") or {})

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
        "trigger_words": _triggers(v.get("trainedWords")),
        "title": f"{mname} ({v.get('name', '')})".strip(),
        "civitai_url": f"https://{host}/models/{model_id}?modelVersionId={v.get('id')}",
        "size_mb": round((f.get("sizeKB") or 0) / 1024),
    }
    return kind, slug(mname), entry
