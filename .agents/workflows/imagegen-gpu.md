---
description: Start, stop or rejoin the ImageGen Colab GPU (T4, L4, A100, A100-80). Start only when the owner asks.
---

Follow the hard rules in `AGENTS.md`. A GPU costs compute units every hour: start one only when the owner asks,
and say which.

## Start
1. `python3 colabimagegen/tools/imggen_status.py` – if a session with `ours: true` is already listed, rejoin instead.
2. `python3 colabimagegen/backend/imggenctl.py start T4` (or L4, A100, A100-80). T4 is the cheapest
   (about 1.2 units an hour); L4 is about twice as fast for pictures; video needs L4 or bigger.
3. Wait: `python3 colabimagegen/tools/imggen_status.py --wait ready --timeout 900`
   (first start installs packages: 3–5 minutes, plus loading the model).
4. If it ends in `error`, check `python3 colabimagegen/tools/imggen_status.py`: a listed session with
   `ours: true, joinable: true` means Colab is up and only the connection broke. Rejoin.

## Rejoin (the backend lost a running session)
1. `curl -s -X POST -H "Authorization: Bearer $IMGGEN_KEY" "$IMGGEN_URL/api/colab/sessions/imggen/join" -o /dev/null -w "%{http_code}\n"`
2. `python3 colabimagegen/tools/imggen_status.py --wait ready --timeout 900`

Rejoining needs no ask: it stops a session that bills while unused from being lost.

## Stop
1. `python3 colabimagegen/tools/imggen_status.py --idle` – if it exits 1, something runs: tell the owner first.
2. `python3 colabimagegen/backend/imggenctl.py stop`. It copies the pictures from the GPU, then deletes the runtime.
3. Check `usage.rate_per_hour` is 0 in the summary.

The backend also stops the GPU by itself after 30 minutes without pictures
(`python3 colabimagegen/backend/imggenctl.py autostop <minutes>`, 0 = never).

## The owner restarts Colab
Sometimes Colab gets slow or hangs and the owner restarts the runtime themselves and "adopts" it in the app.
Then wait for `ready` and carry on; don't restart the runtime yourself.
