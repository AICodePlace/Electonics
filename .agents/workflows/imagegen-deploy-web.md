---
description: Build the ImageGen web app and deploy it to the server (no restart needed).
---

1. `cd colabimagegen/web && npm ci && npx tsc --noEmit -p . && npm run build` (writes `web/dist/`, which is committed).
2. Pack and upload from the repository root:
   `tar czf /tmp/dist.tgz -C colabimagegen/web dist`
   `python3 serveradmin/srvctl.py put /tmp/dist.tgz /tmp/dist.tgz`
3. Unpack on the server:
   `python3 serveradmin/srvctl.py exec "cd /home/sapi/electonics/colabimagegen/web && rm -rf dist && tar xzf /tmp/dist.tgz && chown -R sapi:sapi dist && ls dist/assets | wc -l"`
4. Check `curl -s -o /dev/null -w "%{http_code}\n" "$IMGGEN_URL/app/"` prints 200.
5. Help text changed? Edit `colabimagegen/help/help.json`, run `python3 colabimagegen/help/gen_help.py` (it writes the
   web and Android help files), then do steps 1–4.
