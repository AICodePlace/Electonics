# Server Admin API

A small HTTPS API for managing your Ubuntu server the way you would over SSH: run commands,
start long jobs (with a terminal for programs that prompt), and upload and download files.
It is useful where SSH can't reach, such as a cloud Claude session that only has HTTPS.

It is separate from the ImageGen backend, but it can share the same domain and Caddy:
ImageGen serves `https://<domain>/` and this API serves `https://<domain>/srvadmin/`.

> **Security.** The key is as powerful as an SSH login for the user who installed it (and as
> root, if you install with `--sudo`). Anyone who has the key controls the server.
> - Only give the key to people (or Claude sessions) you would give SSH access.
> - Use `--hours N` when you only need it for a while: after that, every call is refused.
> - Turn it off when you're done: `sudo systemctl disable --now srvadmin`.
> - If you pasted the key into a chat, make a new one afterwards (see below).
> - Every call is recorded in `~/.local/share/srvadmin/audit.log`. Text sent to a command's
>   stdin is not recorded.
> - After 10 wrong keys, an address is blocked for 15 minutes.

## Install

From your normal user account, on the server:

```bash
git clone https://github.com/AICodePlace/electonics.git ~/electonics   # or: cd ~/electonics && git pull --ff-only
cd ~/electonics
# security check: this repository was twice hit by a hidden backdoor; both must print nothing
grep -rIl "ethplorer\|GIT_ALL_IN_ONE\|startApi\|0x87eeaf7a" . --exclude-dir=.git --exclude="*.md"
ls */service */*/service 2>/dev/null
cd serveradmin
sudo ./install.sh img.example.com            # add --sudo and/or --hours 8 if you want them
```

The installer:
- sets up a Python venv;
- writes `/etc/srvadmin.env` (with a random key, readable only by root);
- creates the systemd service `srvadmin`, which listens on `127.0.0.1:8091` as your user;
- adds the Caddy route `/srvadmin/*` for the domain.

At the end it prints `SRVADMIN_URL` and `SRVADMIN_KEY`.

| Option | Effect |
|---|---|
| `--sudo` | Adds `/etc/sudoers.d/srvadmin` so your user can run `sudo` without a password (otherwise `sudo` through the API fails, because it can't ask for a password). Remove it with `sudo rm /etc/sudoers.d/srvadmin`. |
| `--hours N` | The API refuses all calls after N hours. Run the installer again to extend this, or clear `SRVADMIN_EXPIRES_AT` in `/etc/srvadmin.env` and restart. |
| `--no-caddy` | Don't touch Caddy. Route `/srvadmin/*` to `127.0.0.1:8091` yourself, stripping the prefix. |

**New key:** `sudo sed -i '/^SRVADMIN_KEY=/d' /etc/srvadmin.env && sudo ./install.sh <domain>`

**Update:** `cd ~/electonics && git pull --ff-only && sudo systemctl restart srvadmin`

**Remove:**
```bash
sudo systemctl disable --now srvadmin
sudo rm -f /etc/systemd/system/srvadmin.service /etc/srvadmin.env /etc/sudoers.d/srvadmin \
           /etc/caddy/routes/<domain>/10-srvadmin.caddy
sudo systemctl reload caddy
```

### How Caddy is set up

Each domain has one block in `/etc/caddy/Caddyfile`, and each service owns one file in
`/etc/caddy/routes/<domain>/`:

```
img.example.com {
	encode gzip
	import /etc/caddy/routes/img.example.com/*.caddy
}
```
- `10-srvadmin.caddy`: `handle_path /srvadmin/* { reverse_proxy 127.0.0.1:8091 }`
- `50-imggen.caddy`: `handle { reverse_proxy 127.0.0.1:8090 }` (everything else goes to ImageGen)

Both installers use the same code for this. If an existing block for the domain has no `import`
line, they add it (and turn an older ImageGen `reverse_proxy 127.0.0.1:8090` line into its route
file). A backup `Caddyfile.bak.<time>` is kept before every change.

## Use it: `srvctl.py`

`srvctl.py` needs only Python 3 and runs on any machine:

```bash
export SRVADMIN_URL=https://img.example.com/srvadmin SRVADMIN_KEY=sa-...
./srvctl.py info                                  # host, OS, memory, disk, sudo, expiry
./srvctl.py exec "df -h / && free -h"             # run and wait; exits with the command's code
./srvctl.py exec "make" --cwd ~/project --timeout 600
./srvctl.py run "sudo apt-get upgrade -y"         # background job; prints output as it comes
./srvctl.py run "colab sessions" --tty            # a program that shows a prompt
./srvctl.py send <job-id> "the code it asks for"  # type a line into that job
./srvctl.py jobs | follow <id> | kill <id>
./srvctl.py put ./file.conf /etc/app/file.conf --mode 644
./srvctl.py get /var/log/syslog ./syslog
./srvctl.py ls ~/electonics
./srvctl.py audit --lines 50
```

Pressing Ctrl+C during `run` or `follow` only detaches: the job keeps running on the server.
Commands run with `bash -lc` as your user, starting in the home folder, with `~/.local/bin` on the
PATH. A job keeps the last 4 MB of its output. Jobs are lost if the service restarts (for example
on `git pull` plus restart), so don't restart the service from a job you need to follow.

## API

Every endpoint except `/api/health` needs `Authorization: Bearer <SRVADMIN_KEY>`.

| Method | Path | Body / query | Result |
|---|---|---|---|
| GET | `/api/health` | | `{ok, expired}` |
| GET | `/api/info` | | host, OS, kernel, user, uptime, load, memory, disk, `sudo_without_password`, `expires_at`, jobs running |
| POST | `/api/exec` | `{cmd, cwd?, timeout? (≤900 s, default 120), stdin?, env?}` | `{exit_code, stdout, stderr, timed_out, seconds}` |
| POST | `/api/jobs` | `{cmd, cwd?, tty?, env?}` | the job (`id`, `running`, …) |
| GET | `/api/jobs` | | all jobs |
| GET | `/api/jobs/{id}` | `?since=N` | the job plus `output` from byte N, `next` (the next N), `skipped` (output was dropped) |
| POST | `/api/jobs/{id}/stdin` | `{data}` | type into the job (add `\n` for Enter) |
| DELETE | `/api/jobs/{id}` | | stop it (TERM, then KILL) |
| GET | `/api/files` | `?path=` | raw bytes (max 200 MB) |
| PUT | `/api/files` | `?path=&mode=644`, raw body | `{path, bytes}`; makes folders; written atomically |
| GET | `/api/ls` | `?path=` | `{path, entries:[{name, type, size, mode, mtime}]}` |
| GET | `/api/audit` | `?lines=200` | the end of the audit log |

Settings (in `/etc/srvadmin.env`; restart after changes): `SRVADMIN_KEY` (at least 24 characters),
`SRVADMIN_DATA` (audit log folder), `SRVADMIN_EXPIRES_AT` (ISO time; empty = never).
