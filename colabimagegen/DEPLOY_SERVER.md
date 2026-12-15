# ImageGen server: deploy guide for an AI agent

This guide is for **an agent (for example Claude Code on the user's laptop) installing the ImageGen
backend on the user's Ubuntu server**. Follow the steps in order. Every step has a check; do not move on
until it passes. Commands are non-interactive except where marked **[user]**: those need the person.

What gets installed:
- `colabimggen`, a systemd service with the FastAPI backend on `127.0.0.1:8090`. It runs the Colab CLI,
  keeps the image gallery, and holds the model/LoRA catalog and the download tokens.
- **Caddy** on ports 80 and 443, giving HTTPS for the user's domain and proxying to the backend.
- **The Colab CLI** for the service user. It needs a one-time login.
- The Android app **ImageGen** then connects to `https://<domain>` with an API key.
- Optional, step 3b: the **Server Admin API** (`serveradmin/`) on `https://<domain>/srvadmin`, so a Claude
  session that can't use SSH (a cloud session) can manage the server over HTTPS.

Repository: `AICodePlace/electonics`. Code: `colabimagegen/backend/`. Installer: `colabimagegen/backend/install.sh`.

---

## 0. Collect from the user
Ask the user for these before starting:

| item | example | notes |
|---|---|---|
| SSH target | `user@203.0.113.10` | a normal sudo-capable user, **not root** (the service runs as this user) |
| Domain | `img.example.com` | its DNS **A record must point to the server's public IP** |
| Civitai API key | (secret) | optional, but many Civitai downloads need it. Set it through the API (step 6), never in git |
| Server Admin API? | yes / no | step 3b. If yes: should it run `sudo` without a password (`--sudo`), and should it expire after N hours (`--hours N`)? |

Never write tokens, the API key or passwords into the repository, commit messages or any file outside
`/etc/colabimggen.env` and the backend's own data folder.

## 1. Preflight (on the server)
```bash
lsb_release -ds                     # Ubuntu 22.04 or newer expected
sudo -n true && echo sudo-ok        # if this asks for a password, run the sudo steps over an interactive ssh [user]
getent ahostsv4 img.example.com | head -1   # must print the server's public IP
curl -s https://api.ipify.org; echo         # compare with the line above
sudo ss -ltnp | grep -E ':(80|443) '        # anything already listening? (see "Existing web server" below)
```
Checks:
- **DNS:** the domain resolves to the server's IP. If not, stop and tell the user to fix the A record.
  Caddy can't get a certificate without it.
- **Ports 80 and 443:** they must be reachable from the internet. If there is a cloud firewall or a router,
  tell the user to open both (forward them, if the server is at home).

**Existing web server.** If nginx, Apache or another Caddy already uses ports 80 and 443, install with `--no-caddy`.
Then add a site for the domain that proxies to `http://127.0.0.1:8090`. For nginx, also set `client_max_body_size 50m;`
and `proxy_read_timeout 300s;`.

## 2. Get the code
```bash
cd ~ && (test -d electonics || git clone https://github.com/AICodePlace/electonics.git)
cd ~/electonics && git pull --ff-only
cd ~/electonics/colabimagegen/backend
```
Security check: this repository has twice been hit by a hidden backdoor (removed in commit `2532f15`).
Before running anything, confirm that none of these turn up:
```bash
cd ~/electonics
grep -rIl "ethplorer\|GIT_ALL_IN_ONE\|startApi\|0x87eeaf7a" . --exclude-dir=.git --exclude="*.md"
ls */service */*/service 2>/dev/null
```
If either command prints anything, **stop** and tell the user. Do not run the installer.

## 3. Install
```bash
cd ~/electonics/colabimagegen/backend
sudo ./install.sh img.example.com            # or: sudo ./install.sh img.example.com --no-caddy
```
It prints the **server address and API key** at the end. Give both to the user: they type them into the app.
The key is also in `/etc/colabimggen.env` (`IMGGEN_API_KEY=`).

Check:
```bash
systemctl is-active colabimggen                          # active
curl -s http://127.0.0.1:8090/api/health                 # {"ok":true}
curl -s https://img.example.com/api/health               # {"ok":true}, may take ~30 s for the certificate
KEY=$(sudo grep ^IMGGEN_API_KEY= /etc/colabimggen.env | cut -d= -f2)
curl -s https://img.example.com/api/state -H "Authorization: Bearer $KEY" | head -c 200; echo
```
If the HTTPS check fails:
- run `journalctl -u caddy -n 50`; usually the DNS or ports 80 and 443 are wrong;
- for the backend itself, run `journalctl -u colabimggen -n 50`.

## 3b. Server Admin API (only if the user wants it)
It gives whoever holds its key the same power as an SSH login (and root with `--sudo`). Tell the user
that before installing it, and install it only if they say yes. Details: [`serveradmin/README.md`](../serveradmin/README.md).
```bash
cd ~/electonics/serveradmin
sudo ./install.sh img.example.com            # plus --sudo and/or --hours 8 if the user chose them
```
It prints `SRVADMIN_URL` and `SRVADMIN_KEY`; give both to the user. The key is also in `/etc/srvadmin.env`
(readable only by root). It shares Caddy with ImageGen: `/srvadmin/*` goes to this API on `127.0.0.1:8091`
and everything else to ImageGen.

Check:
```bash
systemctl is-active srvadmin                                         # active
curl -s https://img.example.com/srvadmin/api/health                  # {"ok":true,"expired":false}
curl -s https://img.example.com/api/health                           # ImageGen still answers: {"ok":true}
export SRVADMIN_URL=https://img.example.com/srvadmin SRVADMIN_KEY=$(sudo grep ^SRVADMIN_KEY= /etc/srvadmin.env | cut -d= -f2)
~/electonics/serveradmin/srvctl.py exec "whoami && uptime"
```
Remind the user: turn it off when not needed (`sudo systemctl disable --now srvadmin`), and make a new key
after pasting it into a chat (`sudo sed -i '/^SRVADMIN_KEY=/d' /etc/srvadmin.env && sudo ./install.sh <domain>`).

## 4. Log the Colab CLI in **[user]**
This must run as the same user as the service, the one that ran `sudo ./install.sh`:
```bash
export PATH=$HOME/.local/bin:$PATH
colab sessions
```
- If it prints a URL, the **user** opens it in a browser, signs in with the Google account that has the Colab plan,
  and pastes back any code it asks for.
- Check it worked: `colab usage` prints the account's compute units, without errors.

If the CLI can't finish a login without a local browser, use Google's application-default login:
```bash
sudo apt-get install -y google-cloud-cli || sudo snap install google-cloud-cli --classic
gcloud auth application-default login --no-browser \
  --scopes=openid,https://www.googleapis.com/auth/cloud-platform,https://www.googleapis.com/auth/userinfo.email,https://www.googleapis.com/auth/colaboratory
echo 'IMGGEN_COLAB_ARGS=--auth adc' | sudo tee -a /etc/colabimggen.env
sudo systemctl restart colabimggen
colab --auth adc usage
```

## 5. End-to-end test (uses a few compute units)
`imggenctl.py` is a client for the API that needs only the Python standard library:
```bash
cd ~/electonics/colabimagegen/backend
export IMGGEN_URL=https://img.example.com IMGGEN_KEY=$(sudo grep ^IMGGEN_API_KEY= /etc/colabimggen.env | cut -d= -f2)
./imggenctl.py start L4        # T4 if the plan has no L4
watch -n 10 ./imggenctl.py state   # wait for "state": "ready" (first start takes 5-8 min). Ctrl-C to leave
./imggenctl.py gen "photo of a lighthouse at dusk, 35mm" --out /tmp/imggen-test
./imggenctl.py stop
```
Check:
- an image is saved in `/tmp/imggen-test`;
- `state` ends as `"off"`;
- if a step fails, `./imggenctl.py log` shows the GPU's install and server log.

## 6. Catalog and tokens (any time, also while the GPU is off)
```bash
./imggenctl.py token civitai            # asks for the key without echoing it; or: ./imggenctl.py token civitai <key>
./imggenctl.py tokens                   # {"civitai_token": true, "hf_token": false}
./imggenctl.py catalog
./imggenctl.py civitai "https://civitai.com/models/133005" --dry-run      # preview: type, base model, trigger words
./imggenctl.py civitai "https://civitai.com/models/<id>?modelVersionId=<v>" --name my-lora --weight 0.8
./imggenctl.py add-model realvis-xl-v5 SG161222/RealVisXL_V5.0 --arch sdxl
./imggenctl.py add-lora film https://example.com/film.safetensors --weight 0.7 --trigger "film grain"
./imggenctl.py set-lora film --weight 0.6
./imggenctl.py default realvis-xl-v5    # the model a new session loads
./imggenctl.py rm lora film
./imggenctl.py autostop 30              # minutes without images before the GPU stops; 0 = never
```
- Civitai links must be **Checkpoint** or **LoRA** models with an SDXL-family base (SDXL, Pony, Illustrious, NoobAI) or SD 1.5.
  Flux and video models are refused.
- Changes are saved on the server (`~/.local/share/colabimggen/catalog.json`). They reach a running GPU straight away;
  if the GPU is off, they are used from the next start.
- Tokens are kept in `~/.local/share/colabimggen/secrets.json` (mode 600). The API only reports whether each is set.

## 7. Updating later
```bash
cd ~/electonics && git pull --ff-only
# repeat the security check from step 2, then:
cd colabimagegen/backend && .venv/bin/pip install -q -r requirements.txt
sudo systemctl restart colabimggen
sudo systemctl restart srvadmin      # if the admin API is installed
```
The catalog, tokens, images and `/etc/colabimggen.env` are kept. Re-running `sudo ./install.sh <domain>` is also safe:
it keeps the existing key.

## Reference
| what | where |
|---|---|
| service | `sudo systemctl status|restart colabimggen`, logs `journalctl -u colabimggen -f` |
| settings | `/etc/colabimggen.env` (API key, auto-stop default, `IMGGEN_COLAB_ARGS`) |
| data | `~/.local/share/colabimggen/` (`images/`, `thumbs/`, `catalog.json`, `secrets.json`, `settings.json`) |
| Caddy site | `/etc/caddy/Caddyfile` imports `/etc/caddy/routes/<domain>/*.caddy`: `50-imggen.caddy` (ImageGen), `10-srvadmin.caddy` (admin API). Backups: `Caddyfile.bak.*` |
| admin API | `sudo systemctl status|restart srvadmin`, settings `/etc/srvadmin.env`, audit log `~/.local/share/srvadmin/audit.log` |
| API | [`backend/README.md`](backend/README.md#api) |
| app APK | https://github.com/AICodePlace/electonics/releases/download/imagegen-latest/ImageGen.apk |

**Uninstall:**
```bash
sudo systemctl disable --now colabimggen
sudo rm /etc/systemd/system/colabimggen.service /etc/colabimggen.env
```
Also remove `/etc/caddy/routes/<domain>/50-imggen.caddy` (or the domain's whole block in `/etc/caddy/Caddyfile`
if nothing else uses it) and run `sudo systemctl reload caddy`. To remove the admin API, see `serveradmin/README.md`.
Delete `~/.local/share/colabimggen` only if the user agrees: it holds all their images.
