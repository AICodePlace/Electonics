"""Search Civitai, civitai.red and Hugging Face for LoRAs and checkpoints the image server can run.

Results leave out what is never added here: models Civitai marks as real people or minors, and models
whose name or tags are about minors, real or famous people, characters, leaks or looking younger.
"""
import json
import re
import urllib.error
import urllib.parse
import urllib.request

import civitai
import rules
from promptai import MINOR_RE, NONCONSENT_RE

# The words and tags are in builtin_rules.py ("search" and SEARCH_TAGS).
BLOCK_RE = rules.rule("search")


class SearchError(ValueError):
    pass


def blocked(name, tags=()):
    text = " ".join([name or "", *tags])
    return bool(MINOR_RE.search(text) or BLOCK_RE.search(text) or NONCONSENT_RE.search(text) or
                {t.lower() for t in tags} & rules.search_tags())


def _thumb(url):
    """A small version of a Civitai image (their links take a width in the path)."""
    if not url:
        return None
    return re.sub(r"/(original=true|width=\d+)(,[^/]*)?/", "/width=320/", url) if "image.civitai.com" in url else url


def search_civitai(host, query, kind, token=None, cursor=None, limit=20, video=None):
    """kind: loras or models. video: only video (Wan 2.2) LoRAs: "all", "5b" (small) or "14b" (big).
    Returns {items: [...], next: cursor or None}."""
    archs = video_archs(video)
    params = {"query": query, "types": "LORA" if kind == "loras" else "Checkpoint", "limit": limit,
              "nsfw": "true", "sort": "Most Downloaded"}
    if cursor:
        params["cursor"] = cursor
    if not query.strip():
        params.pop("query")
    pairs = list(params.items()) + [("baseModels", b) for b in VIDEO_BASE_NAMES if civitai.arch_of(b) in archs]
    try:
        d = civitai._get(f"https://{host}/api/v1/models?" + urllib.parse.urlencode(pairs), token)
    except civitai.CivitaiError as e:
        raise SearchError(str(e))
    items = []
    for m in d.get("items") or []:
        if m.get("poi") or m.get("minor") or blocked(m.get("name"), m.get("tags") or []):
            continue
        versions = []
        for v in m.get("modelVersions") or []:
            base = v.get("baseModel") or ""
            if not civitai._supported(base):
                continue
            if kind == "models" and civitai.arch_of(base) == "wan5b":
                continue
            if archs and civitai.arch_of(base) not in archs:
                continue
            files = [f for f in v.get("files") or [] if f.get("type") == "Model"] or v.get("files") or []
            f = next((x for x in files if x.get("primary")), files[0] if files else {})
            img = next((i.get("url") for i in v.get("images") or [] if i.get("type", "image") == "image"), None)
            versions.append({
                "id": v.get("id"), "name": v.get("name"), "base_model": base,
                "family": _family(base), "size_mb": round((f.get("sizeKB") or 0) / 1024),
                "trigger_words": civitai._triggers(v.get("trainedWords"))[:12], "thumb": _thumb(img),
                "url": f"https://{host}/models/{m['id']}?modelVersionId={v.get('id')}",
            })
        if not versions:
            continue
        st = m.get("stats") or {}
        items.append({
            "source": "civitai" if host == "civitai.com" else "civitai_red", "id": str(m["id"]),
            "kind": kind, "name": m.get("name"), "suggested_name": civitai.slug(m.get("name") or ""),
            "creator": (m.get("creator") or {}).get("username"), "nsfw": bool(m.get("nsfw")),
            "downloads": st.get("downloadCount"), "likes": st.get("thumbsUpCount"),
            "tags": (m.get("tags") or [])[:8], "thumb": next((v["thumb"] for v in versions if v["thumb"]), None),
            "versions": versions, "page": f"https://{host}/models/{m['id']}",
        })
    nxt = (d.get("metadata") or {}).get("nextCursor")
    return {"items": items, "next": str(nxt) if nxt else None}


# Civitai's names of the video base models the server runs (its baseModels filter)
VIDEO_BASE_NAMES = ("Wan Video 2.2 TI2V-5B", "Wan Video 2.2 T2V-A14B", "Wan Video 2.2 I2V-A14B")


def video_archs(video):
    """The video archs a search keeps: () for no video filter, else wan5b and/or wan14b."""
    v = str(video or "").lower()
    if v in ("", "0", "false", "none"):
        return ()
    return {"5b": ("wan5b",), "small": ("wan5b",), "14b": ("wan14b",), "big": ("wan14b",)}.get(v, ("wan5b", "wan14b"))


def _family(base):
    b = (base or "").lower()
    try:
        arch = civitai.arch_of(base)
    except civitai.CivitaiError:
        return None
    if arch != "sdxl":
        return arch
    if "pony" in b:
        return "pony"
    if "illustrious" in b or "noobai" in b:
        return "illustrious"
    return "sdxl"


# ---------------------------------------------------------------- Hugging Face
HF_API = "https://huggingface.co/api"


def _hf_get(url, token):
    headers = {"User-Agent": "imggen-backend", "Accept": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=30) as r:
            return json.loads(r.read())
    except urllib.error.HTTPError as e:
        if e.code == 404:
            raise SearchError("Hugging Face has no such repo.")
        if e.code in (401, 403):
            raise SearchError("Hugging Face refused: the repo is private or gated (set your HF token).")
        raise SearchError(f"Hugging Face API error {e.code}.")
    except urllib.error.URLError as e:
        raise SearchError(f"Can't reach Hugging Face: {e.reason}")


def hf_family(repo_id, tags):
    """sdxl, pony, illustrious, sd15 or wan5b from a repo's base_model tags and name; None if unsupported."""
    text = " ".join([repo_id, *tags]).lower()
    if re.search(r"flux|sd3|stable-diffusion-3|qwen|hunyuan|ltx|cogvideo|kolors|auraflow|lumina|sana", text):
        return None
    if re.search(r"wan2\.?2.*ti2v|ti2v-5b", text):
        return "wan5b"
    if re.search(r"wan", text) and "base_model" in text:
        return None
    if "pony" in text:
        return "pony"
    if "illustrious" in text or "noobai" in text:
        return "illustrious"
    if re.search(r"stable-diffusion-xl|sdxl|\bxl\b|playground-v2", text):
        return "sdxl"
    if re.search(r"stable-diffusion-v1-[45]|sd-?1\.?5|sd15", text):
        return "sd15"
    return None


def search_hf(query, kind, token=None, limit=30, video=None):
    archs = video_archs(video)
    params = [("search", query), ("limit", limit), ("sort", "downloads"), ("direction", "-1"), ("full", "true")]
    if kind == "loras":
        params.append(("filter", "lora"))
    else:
        params += [("filter", "diffusers"), ("filter", "text-to-image")]
    d = _hf_get(f"{HF_API}/models?" + urllib.parse.urlencode(params), token)
    items = []
    for m in d or []:
        rid, tags = m.get("id") or m.get("modelId"), m.get("tags") or []
        fam = hf_family(rid, tags)
        if not fam or (kind == "models" and fam == "wan5b") or (archs and fam not in archs) or blocked(rid.replace("/", " ").replace("-", " "), tags):
            continue
        items.append({
            "source": "hf", "id": rid, "kind": kind, "name": rid, "suggested_name": civitai.slug(rid.split("/")[-1]),
            "creator": rid.split("/")[0], "nsfw": "not-for-all-audiences" in tags,
            "downloads": m.get("downloads"), "likes": m.get("likes"),
            "tags": [t for t in tags if ":" not in t][:8], "thumb": None,
            "versions": [{"id": rid, "name": "main", "base_model": fam, "family": fam, "size_mb": None,
                          "trigger_words": [], "thumb": None, "url": f"https://huggingface.co/{rid}"}],
            "page": f"https://huggingface.co/{rid}",
        })
    return {"items": items, "next": None}


def hf_entry(repo, kind, token=None):
    """(suggested_name, entry) to add a Hugging Face repo: a diffusers checkpoint is loaded from the repo,
    a single-file checkpoint or LoRA from its .safetensors file."""
    m = _hf_get(f"{HF_API}/models/{urllib.parse.quote(repo, safe='/')}?blobs=true", token)
    tags = m.get("tags") or []
    fam = hf_family(repo, tags)
    if not fam:
        raise SearchError("That repo's base model is not supported (SDXL, Pony, Illustrious, SD 1.5 or Wan 2.2 5B).")
    if blocked(repo.replace("/", " ").replace("-", " "), tags):
        raise SearchError("That model can't be added here.")
    files = {s["rfilename"]: s.get("size") or 0 for s in m.get("siblings") or []}
    arch = "sdxl" if fam in ("sdxl", "pony", "illustrious") else fam
    card = m.get("cardData") or {}
    words = card.get("instance_prompt") or ""
    entry = {"arch": arch, "family": fam, "base_model": fam, "title": repo,
             "trigger_words": [w.strip() for w in re.split(r",", words) if w.strip()][:8] if isinstance(words, str) else [],
             "civitai_url": f"https://huggingface.co/{repo}"}
    if kind == "models" and "model_index.json" in files:
        entry["source"] = repo
        entry["size_mb"] = round(sum(v for k, v in files.items() if k.endswith(".safetensors")) / (1 << 20))
    else:
        cands = [(k, v) for k, v in files.items() if k.endswith(".safetensors") and "/" not in k] or \
                [(k, v) for k, v in files.items() if k.endswith(".safetensors")]
        if not cands:
            raise SearchError("That repo has no .safetensors file.")
        f, size = max(cands, key=lambda kv: kv[1])
        if kind == "loras" and size > 2 << 30:
            raise SearchError("That file is too big for a LoRA: is it a checkpoint?")
        entry["source"] = f"hf:{repo}/{f}"
        entry["size_mb"] = round(size / (1 << 20))
    return civitai.slug(repo.split("/")[-1]), entry
