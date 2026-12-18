#!/usr/bin/env python3
"""Trains an SDXL LoRA (SDXL, Pony or Illustrious checkpoints) on the Colab GPU.

Run by server.py in its own process, so the GPU memory is free again when it ends:

    python3 train_lora.py job.json

job.json: {"model_path": a .safetensors checkpoint or a Hugging Face repo, "vae": optional repo,
           "data": folder of images with a .txt caption each, "out": the LoRA file to write,
           "status": the status file to write, "steps", "rank", "lr", "resolution", "seed", "save_every"}

Writes the status file as it goes: {"status": loading|caching|training|saving|done|error|cancelled,
"step", "total", "loss", "eta_s", "error"}. A file named "cancel" next to the status file stops it (the
LoRA trained so far is saved). The LoRA is written in the diffusers format that load_lora_weights reads.

The images and captions are encoded once (latents and text embeddings), then the VAE and the text
encoders leave the GPU: only the UNet trains, with gradient checkpointing, so an L4 (24 GB) is enough.
"""
import json
import math
import os
import random
import sys
import time
import traceback
from pathlib import Path

import numpy as np
import torch
import torch.nn.functional as F
from PIL import Image, ImageOps

IMAGE_EXTS = (".png", ".jpg", ".jpeg", ".webp")
# SDXL sizes around one megapixel; each image is cropped to the one closest to its shape.
BUCKETS = [(1024, 1024), (896, 1152), (1152, 896), (832, 1216), (1216, 832), (768, 1344), (1344, 768)]


def write_status(path, **kw):
    tmp = Path(str(path) + ".tmp")
    tmp.write_text(json.dumps(kw))
    tmp.replace(path)


def buckets_for(resolution):
    s = resolution / 1024
    return [(int(w * s) // 64 * 64, int(h * s) // 64 * 64) for w, h in BUCKETS]


def fit(img, w, h):
    """Scale to cover w x h, then crop the centre."""
    img = ImageOps.exif_transpose(img).convert("RGB")
    scale = max(w / img.width, h / img.height)
    img = img.resize((max(w, round(img.width * scale)), max(h, round(img.height * scale))), Image.LANCZOS)
    left, top = (img.width - w) // 2, (img.height - h) // 2
    return img.crop((left, top, left + w, top + h))


def dataset(folder):
    """[(image path, caption)]: every image with its .txt caption (empty when there is none)."""
    out = []
    for p in sorted(Path(folder).iterdir()):
        if p.suffix.lower() in IMAGE_EXTS:
            cap = p.with_suffix(".txt")
            out.append((p, cap.read_text().strip() if cap.exists() else ""))
    return out


def load_pipeline(job, dtype):
    from diffusers import AutoencoderKL, StableDiffusionXLPipeline
    kw = {"torch_dtype": dtype}
    if job.get("vae"):
        kw["vae"] = AutoencoderKL.from_pretrained(job["vae"], torch_dtype=dtype, token=os.environ.get("HF_TOKEN") or None)
    src = job["model_path"]
    if os.path.exists(src) or src.endswith(".safetensors"):
        return StableDiffusionXLPipeline.from_single_file(src, **kw)
    token = os.environ.get("HF_TOKEN") or None
    try:  # many SDXL repos (Juggernaut XL among them) ship only the fp16 weights, like the image server loads them
        return StableDiffusionXLPipeline.from_pretrained(src, variant="fp16", token=token, **kw)
    except Exception as e:
        print(f"no fp16 variant ({e}); loading the full weights", flush=True)
        return StableDiffusionXLPipeline.from_pretrained(src, token=token, **kw)


def train(job):
    status = job["status"]
    cancel = Path(status).parent / "cancel"
    cuda = torch.cuda.is_available()
    device = "cuda" if cuda else "cpu"
    bf16 = cuda and torch.cuda.is_bf16_supported()
    wdtype = torch.bfloat16 if bf16 else (torch.float16 if cuda else torch.float32)  # frozen weights
    seed = int(job.get("seed") or 42)
    random.seed(seed)
    torch.manual_seed(seed)
    steps, rank = int(job["steps"]), int(job.get("rank", 16))
    items = dataset(job["data"])
    if not items:
        raise RuntimeError("No images to train on.")

    write_status(status, status="loading", step=0, total=steps)
    pipe = load_pipeline(job, wdtype)
    from diffusers import DDPMScheduler
    noise_sched = DDPMScheduler.from_config(pipe.scheduler.config)
    pred_type = noise_sched.config.prediction_type

    # -- encode the images and captions once
    write_status(status, status="caching", step=0, total=steps)
    vae = pipe.vae.to(device, dtype=torch.float32)  # fp32: the SDXL VAE overflows in fp16
    pipe.text_encoder.to(device)
    pipe.text_encoder_2.to(device)
    sizes = buckets_for(int(job.get("resolution", 1024)))
    cache = []
    with torch.no_grad():
        for path, caption in items:
            with Image.open(path) as im:
                w, h = min(sizes, key=lambda b: abs(math.log((b[0] / b[1]) / (im.width / im.height))))
                img = fit(im, w, h)
            px = torch.from_numpy(np.array(img)).float().div(127.5).sub(1)
            px = px.permute(2, 0, 1).unsqueeze(0).to(device)
            lat = vae.encode(px).latent_dist.sample() * vae.config.scaling_factor
            emb, _, pooled, _ = pipe.encode_prompt(caption, device=device, num_images_per_prompt=1,
                                                   do_classifier_free_guidance=False)
            time_ids = torch.tensor([[h, w, 0, 0, h, w]], dtype=torch.float32)
            cache.append((lat.cpu(), emb.cpu(), pooled.cpu(), time_ids))
    unet = pipe.unet
    del pipe.vae, pipe.text_encoder, pipe.text_encoder_2, vae
    pipe = None
    if cuda:
        torch.cuda.empty_cache()

    # -- the LoRA on the UNet's attention layers
    from peft import LoraConfig
    from peft.utils import get_peft_model_state_dict
    from diffusers.utils import convert_state_dict_to_diffusers
    unet.requires_grad_(False)
    unet.to(device, dtype=wdtype)
    unet.add_adapter(LoraConfig(r=rank, lora_alpha=rank, init_lora_weights="gaussian",
                                target_modules=["to_k", "to_q", "to_v", "to_out.0"]))
    params = [p for p in unet.parameters() if p.requires_grad]
    for p in params:
        p.data = p.data.float()  # the LoRA itself trains in fp32
    unet.enable_gradient_checkpointing()
    unet.train()
    opt = torch.optim.AdamW(params, lr=float(job.get("lr", 1e-4)), weight_decay=1e-2)
    sched = torch.optim.lr_scheduler.LambdaLR(opt, lambda s: min(1.0, (s + 1) / max(1, steps // 20)))
    amp = torch.autocast("cuda", dtype=wdtype) if cuda else torch.autocast("cpu", enabled=False)
    scaler = torch.cuda.amp.GradScaler() if cuda and not bf16 else None

    def save(final=True):
        sd = convert_state_dict_to_diffusers(get_peft_model_state_dict(unet))
        sd = {k: v.detach().to("cpu", torch.float16).contiguous() for k, v in sd.items()}
        from diffusers import StableDiffusionXLPipeline
        out = Path(job["out"])
        out.parent.mkdir(parents=True, exist_ok=True)
        tmp_dir = out.parent / (out.stem + ".tmpdir")
        StableDiffusionXLPipeline.save_lora_weights(str(tmp_dir), unet_lora_layers=sd, safe_serialization=True)
        (tmp_dir / "pytorch_lora_weights.safetensors").replace(out)
        tmp_dir.rmdir()

    t0, loss_avg = time.time(), None
    done = 0
    for step in range(1, steps + 1):
        if cancel.exists():
            break
        lat, emb, pooled, time_ids = (x.to(device) for x in random.choice(cache))
        noise = torch.randn_like(lat)
        t = torch.randint(0, noise_sched.config.num_train_timesteps, (1,), device=device).long()
        noisy = noise_sched.add_noise(lat, noise, t)
        with amp:
            pred = unet(noisy.to(wdtype), t, encoder_hidden_states=emb.to(wdtype),
                        added_cond_kwargs={"text_embeds": pooled.to(wdtype), "time_ids": time_ids.to(wdtype)}).sample
        target = noise_sched.get_velocity(lat, noise, t) if pred_type == "v_prediction" else noise
        loss = F.mse_loss(pred.float(), target.float())
        if scaler:
            scaler.scale(loss).backward()
            scaler.unscale_(opt)
            torch.nn.utils.clip_grad_norm_(params, 1.0)
            scaler.step(opt)
            scaler.update()
        else:
            loss.backward()
            torch.nn.utils.clip_grad_norm_(params, 1.0)
            opt.step()
        opt.zero_grad(set_to_none=True)
        sched.step()
        done = step
        loss_avg = loss.item() if loss_avg is None else 0.95 * loss_avg + 0.05 * loss.item()
        if step % 5 == 0 or step == steps:
            rate = (time.time() - t0) / step
            write_status(status, status="training", step=step, total=steps, loss=round(loss_avg, 4),
                         eta_s=round(rate * (steps - step)))
        every = int(job.get("save_every") or 0)
        if every and step % every == 0 and step < steps:
            save()
    write_status(status, status="saving", step=done, total=steps, loss=loss_avg and round(loss_avg, 4))
    if done:
        save()
    cancelled = cancel.exists()
    write_status(status, status="cancelled" if cancelled else "done", step=done, total=steps,
                 loss=loss_avg and round(loss_avg, 4), saved=bool(done))


def main():
    job = json.loads(Path(sys.argv[1]).read_text())
    try:
        train(job)
    except Exception as e:
        traceback.print_exc()
        msg = str(e)
        if "out of memory" in msg.lower():
            msg = "The GPU ran out of memory: use a lower resolution or rank, or a bigger GPU."
        write_status(job["status"], status="error", error=msg[:500])
        sys.exit(1)


if __name__ == "__main__":
    main()
