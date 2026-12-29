---
description: Deploy one or more changed ImageGen backend files (or remote/server.py) to the server and restart it.
---

Follow the hard rules in `AGENTS.md`. **Never deploy `builtin_rules.py`, `builtin_agent_rules.py`,
`builtin_hentai_rules.py` or `rules.py`**, and never read them. The server's copies differ from the repository on
purpose.

1. Run the tests: `cd colabimagegen && python3 -m unittest discover -s backend -p 'test_*.py'` (all must pass).
2. Check nothing runs: `python3 colabimagegen/tools/imggen_status.py --idle` (exit 0). If it exits 1, tell the
   owner and wait unless they say to go ahead.
3. For each file (path relative to `colabimagegen/`, for example `backend/app.py`):
   `python3 serveradmin/srvctl.py put colabimagegen/<file> /home/sapi/electonics/colabimagegen/<file>`
4. Check and restart:
   `python3 serveradmin/srvctl.py exec "cd /home/sapi/electonics/colabimagegen; chown sapi:sapi <file>; sha256sum <file> | cut -c1-16; sudo systemctl restart colabimggen; sleep 25; systemctl is-active colabimggen"`
   Compare the hash with `sha256sum colabimagegen/<file> | cut -c1-16` locally; it must match, and the service must
   be `active`.
5. `python3 colabimagegen/tools/imggen_status.py`: if `state` is `off` but a session with `ours: true` is listed,
   rejoin it (`/imagegen-gpu`, "Rejoin").
6. For `remote/server.py` (the GPU VM's code): raise `SERVER_VERSION` in it before step 3. After the restart the
   backend uploads it to the VM and restarts the VM's server process as soon as nothing runs
   (`link.updating` is true meanwhile).
7. If the service is not active: `python3 serveradmin/srvctl.py exec "journalctl -u colabimggen -n 40 --no-pager | grep -E 'Error|error' | cut -c1-200"`
   and put the previous version of the file back (from git) if it doesn't start.
