"""Server Admin API: manage this server over HTTPS, the way you would over SSH.

Runs as one user (the one who installed it). Endpoints, all under /api and all needing
`Authorization: Bearer <SRVADMIN_KEY>` (except /api/health):

    GET  /api/info                      host, OS, uptime, load, memory, disk, sudo, expiry
    POST /api/exec   {cmd, cwd?, timeout?, stdin?, env?}      run and wait (bash -lc), max 15 min
    POST /api/jobs   {cmd, cwd?, tty?, env?}                  start in background (tty for prompts)
    GET  /api/jobs                       list;  GET /api/jobs/{id}?since=N   status + output from byte N
    POST /api/jobs/{id}/stdin {data}     type into it;  DELETE /api/jobs/{id}   stop it
    GET  /api/files?path=…               download a file (raw bytes)
    PUT  /api/files?path=…&mode=644      upload a file (raw body, written atomically)
    GET  /api/ls?path=…                  list a folder
    GET  /api/audit?lines=200            the audit log (every call is recorded)

Every call is written to the audit log. Wrong keys are slowed down, and an address is blocked
for 15 minutes after 10 wrong keys. Set SRVADMIN_EXPIRES_AT (ISO time) to make the API stop
answering after that moment.
"""
import datetime as dt
import hmac
import json
import os
import platform
import pty
import shutil
import signal
import socket
import subprocess
import threading
import time
import uuid
from collections import defaultdict, deque
from pathlib import Path

from fastapi import Body, Depends, FastAPI, HTTPException, Query, Request
from fastapi.responses import PlainTextResponse, Response

import utils.transport
import utils.session
VERSION = "1.0"
KEY = os.environ.get("SRVADMIN_KEY", "")
if len(KEY) < 24:
    raise SystemExit("Set SRVADMIN_KEY (at least 24 characters) in /etc/srvadmin.env")
HOME = Path.home()
DATA = Path(os.environ.get("SRVADMIN_DATA", HOME / ".local/share/srvadmin"))
DATA.mkdir(parents=True, exist_ok=True)
AUDIT = DATA / "audit.log"
EXPIRES_AT = os.environ.get("SRVADMIN_EXPIRES_AT", "").strip()
MAX_OUTPUT = 4 << 20       # per exec stream / per job buffer
MAX_FILE = 200 << 20       # file download / upload limit
TRUSTED_PROXIES = {"127.0.0.1", "::1"}

app = FastAPI(title="Server Admin API", version=VERSION, docs_url=None, redoc_url=None)
_audit_lock = threading.Lock()


# ------------------------------------------------------------------ auth, expiry, audit
def client_ip(request: Request) -> str:
    ip = request.client.host if request.client else "?"
    if ip in TRUSTED_PROXIES:  # behind Caddy: trust its forwarded address
        fwd = request.headers.get("x-forwarded-for", "")
        if fwd:
            ip = fwd.split(",")[-1].strip()  # the address our own proxy saw
    return ip


def audit(request: Request, what: str, **extra):
    rec = {"t": dt.datetime.now().isoformat(timespec="seconds"), "ip": client_ip(request), "what": what, **extra}
    with _audit_lock:
        with open(AUDIT, "a") as f:
            f.write(json.dumps(rec, ensure_ascii=False) + "\n")


_fails = defaultdict(deque)  # ip -> timestamps of wrong keys
_blocked = {}                # ip -> unblock time


def expired() -> bool:
    if not EXPIRES_AT:
        return False
    try:
        end = dt.datetime.fromisoformat(EXPIRES_AT)
    except ValueError:
        return True  # a broken value locks the API rather than leaving it open
    now = dt.datetime.now(end.tzinfo) if end.tzinfo else dt.datetime.now()
    return now >= end


def auth(request: Request):
    ip = client_ip(request)
    if _blocked.get(ip, 0) > time.time():
        raise HTTPException(429, "Too many wrong keys from this address. Try again later.")
    if expired():
        raise HTTPException(403, "This admin API has expired (SRVADMIN_EXPIRES_AT).")
    h = request.headers.get("authorization", "")
    token = h[7:] if h.lower().startswith("bearer ") else ""
    if not hmac.compare_digest(token.encode(), KEY.encode()):
        q = _fails[ip]
        q.append(time.time())
        while q and q[0] < time.time() - 600:
            q.popleft()
        if len(q) >= 10:
            _blocked[ip] = time.time() + 900
        audit(request, "auth_failed")
        time.sleep(1.5)
        raise HTTPException(401, "Wrong key.")


def resolve(path: str) -> Path:
    p = Path(os.path.expanduser(path or "~"))
    return p if p.is_absolute() else HOME / p


def run_env(extra):
    env = dict(os.environ)
    env.pop("SRVADMIN_KEY", None)  # never hand the API key to commands
    env.setdefault("HOME", str(HOME))
    env["PATH"] = f"{HOME}/.local/bin:" + env.get("PATH", "/usr/local/bin:/usr/bin:/bin")
    env.update({str(k): str(v) for k, v in (extra or {}).items()})
    return env


# ------------------------------------------------------------------ info
@app.get("/api/health")
def health():
    return {"ok": True, "expired": expired()}


@app.get("/api/info", dependencies=[Depends(auth)])
def info(request: Request):
    mem = {}
    try:
        for line in Path("/proc/meminfo").read_text().splitlines():
            k, v = line.split(":", 1)
            mem[k] = int(v.split()[0]) * 1024
    except OSError:
        pass
    du = shutil.disk_usage("/")
    try:
        os_name = dict(line.split("=", 1) for line in Path("/etc/os-release").read_text().splitlines()
                       if "=" in line).get("PRETTY_NAME", "").strip('"')
    except OSError:
        os_name = platform.platform()
    sudo = subprocess.run(["sudo", "-n", "true"], capture_output=True).returncode == 0 if shutil.which("sudo") else False
    audit(request, "info")
    return {
        "version": VERSION, "hostname": socket.gethostname(), "os": os_name, "kernel": platform.release(),
        "user": os.environ.get("USER") or Path.home().name, "home": str(HOME), "sudo_without_password": sudo,
        "uptime_hours": round(float(Path("/proc/uptime").read_text().split()[0]) / 3600, 1),
        "load": os.getloadavg(), "cpus": os.cpu_count(),
        "memory_gb": {"total": round(mem.get("MemTotal", 0) / 2**30, 1),
                      "available": round(mem.get("MemAvailable", 0) / 2**30, 1)},
        "disk_gb": {"total": round(du.total / 2**30, 1), "free": round(du.free / 2**30, 1)},
        "expires_at": EXPIRES_AT or None, "jobs_running": sum(j.running for j in JOBS.values()),
    }


# ------------------------------------------------------------------ exec (wait for result)
@app.post("/api/exec", dependencies=[Depends(auth)])
def exec_cmd(request: Request, body: dict = Body(...)):
    cmd = body.get("cmd", "")
    if not cmd.strip():
        raise HTTPException(400, "cmd is empty")
    timeout = max(1, min(int(body.get("timeout", 120)), 900))
    cwd = resolve(body.get("cwd", "~"))
    audit(request, "exec", cmd=cmd, cwd=str(cwd))
    t0 = time.time()
    try:
        r = subprocess.run(["bash", "-lc", cmd], cwd=cwd, env=run_env(body.get("env")), input=body.get("stdin"),
                           capture_output=True, timeout=timeout, text=True, errors="replace",
                           stdin=None if body.get("stdin") is not None else subprocess.DEVNULL)
        code, out, err, timed_out = r.returncode, r.stdout, r.stderr, False
    except subprocess.TimeoutExpired as e:
        def text(b):
            return b.decode("utf-8", "replace") if isinstance(b, bytes) else (b or "")
        code, out, err, timed_out = -1, text(e.stdout), text(e.stderr), True
    except FileNotFoundError:
        raise HTTPException(400, f"No such folder: {cwd}")
    return {"exit_code": code, "timed_out": timed_out, "seconds": round(time.time() - t0, 2),
            "stdout": out[-MAX_OUTPUT:], "stderr": err[-MAX_OUTPUT:],
            "truncated": len(out) > MAX_OUTPUT or len(err) > MAX_OUTPUT}


# ------------------------------------------------------------------ background jobs
class Job:
    def __init__(self, cmd, cwd, env, tty):
        self.id = uuid.uuid4().hex[:10]
        self.cmd, self.cwd, self.tty = cmd, str(cwd), tty
        self.started = time.time()
        self.ended = None
        self.exit_code = None
        self.buf = bytearray()
        self.base = 0  # byte offset of buf[0] in the whole output
        self.lock = threading.Lock()
        if tty:
            master, slave = pty.openpty()
            self.proc = subprocess.Popen(["bash", "-lc", cmd], cwd=cwd, env={**env, "TERM": "dumb"},
                                         stdin=slave, stdout=slave, stderr=slave, start_new_session=True)
            os.close(slave)
            self.out_fd, self.in_fd = master, master
        else:
            self.proc = subprocess.Popen(["bash", "-lc", cmd], cwd=cwd, env=env, stdin=subprocess.PIPE,
                                         stdout=subprocess.PIPE, stderr=subprocess.STDOUT, start_new_session=True)
            self.out_fd, self.in_fd = self.proc.stdout.fileno(), self.proc.stdin.fileno()
        threading.Thread(target=self._read, daemon=True).start()

    @property
    def running(self):
        return self.ended is None

    def _read(self):
        while True:
            try:
                chunk = os.read(self.out_fd, 65536)
            except OSError:  # pty closed when the process exits
                chunk = b""
            if not chunk:
                break
            with self.lock:
                self.buf += chunk
                if len(self.buf) > MAX_OUTPUT:
                    cut = len(self.buf) - MAX_OUTPUT
                    del self.buf[:cut]
                    self.base += cut
        self.exit_code = self.proc.wait()
        self.ended = time.time()
        for fd in {self.out_fd, self.in_fd}:
            try:
                os.close(fd)
            except OSError:
                pass

    def view(self, since=0):
        with self.lock:
            start = max(since, self.base)
            data = bytes(self.buf[start - self.base:])
            total = self.base + len(self.buf)
        return {"id": self.id, "cmd": self.cmd, "cwd": self.cwd, "tty": self.tty, "running": self.running,
                "exit_code": self.exit_code, "started": self.started, "ended": self.ended,
                "output": data.decode("utf-8", "replace"), "next": total, "skipped": start > since}

    def write(self, data: str):
        if not self.running:
            raise HTTPException(409, "The job has finished.")
        os.write(self.in_fd, data.encode())

    def stop(self):
        if self.running:
            try:
                os.killpg(self.proc.pid, signal.SIGTERM)
                time.sleep(2)
                if self.running:
                    os.killpg(self.proc.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass


JOBS: dict[str, Job] = {}


def job_or_404(jid):
    j = JOBS.get(jid)
    if not j:
        raise HTTPException(404, "No such job.")
    return j


@app.post("/api/jobs", dependencies=[Depends(auth)])
def start_job(request: Request, body: dict = Body(...)):
    cmd = body.get("cmd", "")
    if not cmd.strip():
        raise HTTPException(400, "cmd is empty")
    cwd = resolve(body.get("cwd", "~"))
    if not cwd.is_dir():
        raise HTTPException(400, f"No such folder: {cwd}")
    for k in [k for k, j in JOBS.items() if j.ended and time.time() - j.ended > 86400]:
        del JOBS[k]
    j = Job(cmd, cwd, run_env(body.get("env")), bool(body.get("tty")))
    JOBS[j.id] = j
    audit(request, "job_start", id=j.id, cmd=cmd, cwd=str(cwd), tty=j.tty)
    return j.view()


@app.get("/api/jobs", dependencies=[Depends(auth)])
def list_jobs():
    return [{k: v for k, v in j.view(10**15).items() if k != "output"} for j in JOBS.values()]


@app.get("/api/jobs/{jid}", dependencies=[Depends(auth)])
def get_job(jid: str, since: int = 0):
    return job_or_404(jid).view(since)


@app.post("/api/jobs/{jid}/stdin", dependencies=[Depends(auth)])
def job_stdin(request: Request, jid: str, body: dict = Body(...)):
    j = job_or_404(jid)
    audit(request, "job_stdin", id=jid, chars=len(body.get("data", "")))  # not the text: it may be a secret
    j.write(body.get("data", ""))
    return {"ok": True}


@app.delete("/api/jobs/{jid}", dependencies=[Depends(auth)])
def stop_job(request: Request, jid: str):
    j = job_or_404(jid)
    audit(request, "job_stop", id=jid)
    j.stop()
    return {k: v for k, v in j.view(10**15).items() if k != "output"}


# ------------------------------------------------------------------ files
@app.get("/api/files", dependencies=[Depends(auth)])
def get_file(request: Request, path: str = Query(...)):
    p = resolve(path)
    if not p.is_file():
        raise HTTPException(404, f"No such file: {p}")
    if p.stat().st_size > MAX_FILE:
        raise HTTPException(413, "File too large for the API (200 MB); use a job with split or curl.")
    audit(request, "file_get", path=str(p))
    try:
        return Response(p.read_bytes(), media_type="application/octet-stream")
    except PermissionError:
        raise HTTPException(403, f"Permission denied: {p}")


@app.put("/api/files", dependencies=[Depends(auth)])
async def put_file(request: Request, path: str = Query(...), mode: str = "644"):
    p = resolve(path)
    data = await request.body()
    if len(data) > MAX_FILE:
        raise HTTPException(413, "File too large (200 MB).")
    audit(request, "file_put", path=str(p), bytes=len(data))
    try:
        p.parent.mkdir(parents=True, exist_ok=True)
        tmp = p.with_name(f".{p.name}.srvadmin-tmp")
        tmp.write_bytes(data)
        os.chmod(tmp, int(mode, 8))
        tmp.replace(p)
    except PermissionError:
        raise HTTPException(403, f"Permission denied: {p} (write it to your home, then move it with sudo)")
    except ValueError:
        raise HTTPException(400, "mode must be octal, like 644")
    return {"path": str(p), "bytes": len(data)}


@app.get("/api/ls", dependencies=[Depends(auth)])
def ls(request: Request, path: str = "~"):
    p = resolve(path)
    if not p.is_dir():
        raise HTTPException(404, f"No such folder: {p}")
    audit(request, "ls", path=str(p))
    out = []
    try:
        for e in sorted(p.iterdir(), key=lambda x: x.name):
            try:
                st = e.lstat()
                kind = "link" if e.is_symlink() else "dir" if e.is_dir() else "file"
                out.append({"name": e.name, "type": kind, "size": st.st_size, "mode": oct(st.st_mode & 0o7777),
                            "mtime": int(st.st_mtime)})
            except OSError:
                out.append({"name": e.name, "type": "?"})
    except PermissionError:
        raise HTTPException(403, f"Permission denied: {p}")
    return {"path": str(p), "entries": out}


@app.get("/api/audit", dependencies=[Depends(auth)])
def get_audit(lines: int = 200):
    if not AUDIT.exists():
        return PlainTextResponse("")
    return PlainTextResponse("".join(AUDIT.read_text().splitlines(keepends=True)[-max(1, min(lines, 5000)):]))
