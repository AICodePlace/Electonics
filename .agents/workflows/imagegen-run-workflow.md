---
description: Start a task on the ImageGen server - a workflow of picture or video sets (and stories) that runs on the server with the app closed.
---

Follow the hard rules in `AGENTS.md`. The server's Prompt AI writes the prompts; you give it the owner's idea.

1. Check the GPU: `python3 colabimagegen/tools/imggen_status.py`. If it is off, either ask the owner to start it,
   or set `"auto_gpu": true, "gpu": "T4"` in step 3 **only if the owner asked for the GPU to be started** (the run then
   stops the GPU at the end).
2. Pick model and LoRA names from the catalog with a script, never by printing it:
   `curl -s -H "Authorization: Bearer $IMGGEN_KEY" "$IMGGEN_URL/api/catalog" > /tmp/cat.json` then read it in Python
   (models: name, arch, family, category; loras: name, arch, family, category, trigger_words, default_weight).
   An image model with arch `sdxl` takes LoRAs of the same arch and family (sdxl, pony, illustrious).
3. Start the run:
   ```bash
   curl -s -X POST -H "Authorization: Bearer $IMGGEN_KEY" -H "Content-Type: application/json" "$IMGGEN_URL/api/workflow" \
     -d '{"images":[{"kind":"image","album":"<album>","model":"<model>","loras":[{"name":"<lora>","weight":0.8}],
                     "count":10,"shape":"portrait","prompt":"<the owner idea>"}]}' | python3 -c "import json,sys;d=json.load(sys.stdin);print(d.get('id'),d.get('status'),'refused' if 'detail' in d else '')"
   ```
   - `kind: "video"` needs a video model and an L4 or bigger; add `"seconds": 2..5`.
   - Up to 4 LoRAs per set, 1–50 pictures per set, up to 50 sets.
   - To let the owner check the sets first, add them to the Workflow tab instead:
     `POST /api/workflow/draft/sets {"sets":[...]}`; they press Run in the app.
   - A 400 answer is a refusal by the server's checks: report it as a yes/no flag, don't print the text, and don't
     reword the idea to get past it.
4. Follow it: `GET /api/workflow` → the run's `status` and progress counts. Print only status and counts.
5. Cancel: `POST /api/workflow/<id>/cancel` (stops after the step it is on).
6. A single picture without a workflow: `python3 colabimagegen/backend/imggenctl.py gen "<prompt>" -n 1 --model <m>`.
