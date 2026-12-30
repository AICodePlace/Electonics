---
description: Make one sample photo per LoRA (sex and bdsm SDXL LoRAs) into an album, resuming across restarts.
---

Follow the hard rules in `AGENTS.md`. The owner gives the base idea; the server's Prompt AI writes each prompt.
The script prints only counts, job ids, statuses and yes/no flags.

1. The GPU must be `ready` (`/imagegen-gpu`). The script never starts one. A T4 makes a photo in about 2–3 minutes
   (Prompt AI is slower there), an L4 in about 1–2.
2. Run it in its own terminal (it can take many hours; it resumes, so stopping it loses nothing):
   ```bash
   IDEA="<the owner's idea, every person an adult>" ALBUM=samplephotos python3 colabimagegen/tools/lora_photo_test.py
   ```
   State is kept in `~/.imggen-loratest/<ALBUM>/` (`done.json`: each LoRA's result; `album.txt`: the album id).
3. Every 15–30 minutes, and when the owner asks, report from its output: how many `done`, `prompt failed`
   (`timeout` or `error`), `refused`, `failed`, and how many are left. Count from `done.json`:
   `python3 -c "import json,collections,os;d=json.load(open(os.path.expanduser('~/.imggen-loratest/samplephotos/done.json')));print(len(d),collections.Counter(d.values()))"`
4. No new photo for over 25 minutes? Run `/imagegen-status`. Usual causes: the server rebooted (the job is lost:
   the script gives up on it after 25 minutes or at once on a 404, and tries it again next run), Colab is slow, or the
   GPU stopped. Rejoin or ask the owner, then start the script again with the same command.
5. To retry the ones that failed: run it again with `RETRY=1`.
6. When the owner says stop, stop the script (Ctrl+C). A photo already sent still finishes in the gallery. The GPU
   stops by itself after 30 minutes without pictures, or stop it with `/imagegen-gpu`.
