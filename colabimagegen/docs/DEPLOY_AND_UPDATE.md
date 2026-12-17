# Deploy and update

This guide covers installing ImageGen on a new server, updating the server code, updating the GPU VM code,
publishing the Android app, and rolling back. Addresses and keys below are placeholders: use your own.

| part | where it runs | how it is updated |
|---|---|---|
| **Backend** (`backend/`) | your Ubuntu server, systemd service `colabimggen` | copy the files, restart the service |
| **GPU server** (`remote/server.py`) | the Colab VM | pushed by the backend by itself (hot swap) |
| **Android app** (`android/`) | phones | GitHub Actions builds an APK when `main` changes |
| **Server Admin API** (`../serveradmin/`) | your server, optional | copy the files, restart `srvadmin` |

---

## 1. First install

The step-by-step guide is [`../DEPLOY_SERVER.md`](../DEPLOY_SERVER.md), written so an AI agent can follow it.
In short:

```bash
# on the server, as a normal sudo user (not root)
git clone https://github.com/AICodePlace/electonics.git ~/electonics
cd ~/electonics
grep -rIl "ethplorer\|GIT_ALL_IN_ONE\|startApi\|0x87eeaf7a" . --exclude-dir=.git --exclude="*.md"   # must print nothing
cd colabimagegen/backend
sudo ./install.sh img.example.com          # or --no-caddy if nginx or another web server has ports 80/443
colab login                                # [user] once, see DEPLOY_SERVER.md step 4
curl -s https://img.example.com/api/health # {"ok":true}
```

The installer prints the **server address and API key** for the app. The key is kept in `/etc/colabimggen.env`.

Then, in the app: **Settings**:
1. Type in the address and the key.
2. On the GPU tab, start a GPU.
3. Under **Manage models & LoRAs**, set the download tokens (Civitai, civitai.red, Hugging Face).

## 2. Updating the backend

### a. With git on the server (standard install)
```bash
cd ~/electonics && git pull --ff-only
grep -rIl "ethplorer\|GIT_ALL_IN_ONE\|startApi\|0x87eeaf7a" . --exclude-dir=.git --exclude="*.md"   # must print nothing
cd colabimagegen/backend && .venv/bin/pip install -q -r requirements.txt
sudo systemctl restart colabimggen && sleep 6 && systemctl is-active colabimggen
```

### b. Without git on the server: copy files with the Server Admin API
This is how our own server is updated: the code folder there is not a git clone. Files go from a checkout
to the server with `serveradmin/srvctl.py`. The key is passed in the environment only, never written to a file.

```bash
export SRVADMIN_URL=https://img.example.com/srvadmin SRVADMIN_KEY='<admin key>'
F=colabimagegen/backend/story.py
# 1. compare: the server's copy and the one you send
python3 serveradmin/srvctl.py exec "sha256sum ~/electonics/$F | cut -c1-16"; sha256sum $F | cut -c1-16
# 2. send it, and check it arrived whole
python3 serveradmin/srvctl.py put $F /home/<user>/electonics/$F
python3 serveradmin/srvctl.py exec "sha256sum ~/electonics/$F | cut -c1-16"
# 3. restart
python3 serveradmin/srvctl.py exec "sudo systemctl restart colabimggen && sleep 6 && systemctl is-active colabimggen"
```

A new Python file (for example `rules.py`) must be copied too, not only the files that import it.

### Before restarting: is anything running?
Some work lives only in the backend's memory, and a restart loses it:
- a **Multi** run;
- a **story** being written;
- an **image or video job** waiting for its result.

A running GPU session is **not** lost: the backend reconnects to it in about 30 seconds. Check first:

```bash
H="Authorization: Bearer $IMGGEN_KEY"
curl -s "$IMGGEN_URL/api/batch" -H "$H" | grep -o '"status":"running"'      # Multi
curl -s "$IMGGEN_URL/api/story" -H "$H" | grep -oE '"status":"(waiting|starting|writing)"'
curl -s "$IMGGEN_URL/api/jobs"  -H "$H" | grep -oE '"status":"(queued|running)"'
```

If all three print nothing, restart. After the restart, `/api/state` should show the session again
(`"state":"ready"`, message ending in `(resumed)`).

### What is kept
Everything in the data folder `~/.local/share/colabimggen/` is kept across updates and restarts:

| file or folder | what it holds |
|---|---|
| `images/`, `thumbs/` | the gallery (images, videos, thumbnails) |
| `catalog.json` | models, LoRAs, categories, keywords |
| `secrets.json` | download tokens (mode 600) |
| `settings.json` | auto-stop and the session name |
| `stories.json` | the last 30 stories |
| `rules.json` | the owner's words and extra instructions |

The settings in `/etc/colabimggen.env`, including the API key, are kept too.

## 3. Updating the GPU server (`remote/server.py`)

The code that runs on the Colab VM is sent by the backend:
- when a session starts, it is installed fresh;
- on a running session, the backend compares `SERVER_VERSION` in `remote/server.py` with the VM's.

When you change `remote/server.py`:
1. **Raise `SERVER_VERSION`** (for example 4 → 5). Without it, running sessions keep the old code.
2. Deploy `remote/server.py` to the server like a backend file (section 2), and restart the backend.
3. The backend hot-swaps the VM's code. The event log shows *"Updating the GPU server code"*. The image model
   loads again, which takes about a minute.

## 4. Publishing the Android app

The workflow `.github/workflows/imagegen-apk.yml` runs when a commit on **`main`** touches `colabimagegen/android/`.
It:
1. runs the unit tests (`:core:test`);
2. builds the release APK;
3. replaces the GitHub release **`imagegen-latest`** with the new `ImageGen.apk`.

The download link never changes:
`https://github.com/AICodePlace/electonics/releases/download/imagegen-latest/ImageGen.apk`

```bash
# check the build of the last commit
S=$(git rev-parse HEAD)
gh api "repos/AICodePlace/electonics/actions/runs?head_sha=$S" \
   --jq '.workflow_runs[] | select(.name=="Build ImageGen APK") | [.status, .conclusion] | @tsv'
```

To build locally (Android SDK and JDK 17 needed):

```bash
cd colabimagegen/android
./gradlew :core:test :app:assembleRelease     # app/build/outputs/apk/release/app-release.apk
```

Notes:
- A change to the **backend only** doesn't trigger a new APK and doesn't need one. The app reads what the
  server offers.
- Each build's `versionCode` is the run number, so phones see it as an update.
- The APK is signed with a key committed in the repository (`android/app/sideload.keystore`). That's fine for
  personal sideloading, **not for selling**: see section 6.

### The web app

The web app (`web/`) is served by the backend itself at `https://<your server>/app/`, from `web/dist/`. Nothing
else is needed: no Node on the server, no Caddy change. It uses the same API and the same key as the phone.

`web/dist/` is committed, so `git pull` on the server updates it; there is no restart for a change to the web
app only. After changing `web/src/`, build it and commit `dist/` with the change:

```bash
cd colabimagegen/web
npm ci
npm run build          # type-checks, then writes dist/
```

Without git on the server, send `web/dist/index.html` and every file in `web/dist/assets/` with
`srvctl.py put` (section 2b). Old files in `assets/` can be deleted: each build names its files anew.

To use another folder, set `IMGGEN_WEB_DIR` in `/etc/colabimggen.env`. To try a change on your computer,
`npm run dev` opens it at `http://localhost:5173/app/` and sends `/api` calls to `IMGGEN_URL`
(default `http://127.0.0.1:8090`).

## 5. Rolling back

- **Backend:**
  1. Find the last good commit: `git log --oneline -- colabimagegen/backend`.
  2. Take the files from it: `git show <commit>:colabimagegen/backend/app.py > /tmp/app.py`.
  3. Deploy them as in section 2.
- **App:** push a revert commit to `main`. The workflow publishes the reverted APK as `imagegen-latest`.
- **Owner rules:** delete or edit `~/.local/share/colabimggen/rules.json`. A missing file means no extra words.

## 6. Publishing your own build (selling or sharing the setup)

Before giving the app or the server to other people:

1. **Your own signing key.** Make one and keep it out of git:
   ```bash
   keytool -genkeypair -v -keystore release.keystore -alias release -keyalg RSA -keysize 4096 -validity 10000
   ```
   Change `signingConfigs` in `android/app/build.gradle.kts` to read the path and passwords from environment
   variables, and set them as GitHub Actions secrets. Never commit the keystore or its passwords.
2. **Your own app id and name:**
   - `applicationId` in `android/app/build.gradle.kts` (for example `com.yourcompany.imagegen`);
   - `app_name` in `android/app/src/main/res/values/strings.xml`.
3. **One server per customer,** each with its own domain, its own API key (`/etc/colabimggen.env`) and its own
   Colab account. The backend drives one Colab VM per install.
4. **Rotate every key** you used in testing. Give each customer only their own key.
5. **Keep the built-in checks** ([CHECKS.md](CHECKS.md)). They are what keeps the product, and you, on the
   right side of the law. Owners can add to them but not remove them.
6. **Model and LoRA licences.** Check the licence of each checkpoint and LoRA you ship in `config.json` or
   pre-load in a catalog. Some forbid commercial use.
7. **Colab's terms.** Make sure your use of Colab, and your customers' use, fits Google's terms for the plan
   you use.

## 7. Quick reference

```bash
journalctl -u colabimggen -f                         # live log
sudo systemctl restart colabimggen                   # restart (check section 2 first)
curl -s https://img.example.com/api/health           # {"ok":true}
python3 colabimagegen/backend/imggenctl.py state     # with IMGGEN_URL and IMGGEN_KEY set
```
