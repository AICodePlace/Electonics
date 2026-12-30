---
description: Check the ImageGen server - GPU state, Colab sessions and cost, what is running, backend health.
---

Follow the hard rules in `AGENTS.md`. Run from the repository root with `IMGGEN_URL`/`IMGGEN_KEY` (and for steps 3–4
`SRVADMIN_URL`/`SRVADMIN_KEY`) set in the environment.

1. Summary (safe to show: no names or prompts):
   `python3 colabimagegen/tools/imggen_status.py`
2. Read it:
   - `state` off / starting / ready / stopping / error, and `gpu`.
   - `colab_sessions` with `ours: true` while `state` is `off` means the backend lost a running GPU that is still
     billing: run `/imagegen-gpu` step "Rejoin".
   - `usage.rate_per_hour` > 0 means a Colab runtime is billing; `balance` is the compute units left.
   - `link.seconds_since_answer` above 90 means Colab is slow; jobs wait and carry on.
   - `running` counts workflows, agent chats, jobs, Multi runs and stories.
3. Backend service:
   `python3 serveradmin/srvctl.py exec "systemctl is-active colabimggen; systemctl show colabimggen -p ActiveEnterTimestamp; uptime -s"`
   A recent `uptime -s` means the server rebooted: jobs that were running then are lost.
4. Recent backend problems, as counts only (log lines can contain prompts, so don't print them):
   `python3 serveradmin/srvctl.py exec "journalctl -u colabimggen --since -30min --no-pager | grep -ciE 'error|traceback'"`
   Lines that come from the backend itself (state changes, "No answer from the VM", "Joining the running session",
   "Stopped automatically") are safe to read with
   `journalctl -u colabimggen --since -30min --no-pager | grep -E 'state:|session:' | cut -c1-200 | tail -15`.
5. Tell the owner the state in a few lines.
