"""Runs the DarkCoin server and DarkForum as real programs: members join for 1 DC, an admin creates a forum, a member
posts a photo, buys VIP and sends a private message. The money must land in the forum owner's DarkCoin account.

    cd darkcoin && python3 -m pytest -q tests/test_forum_e2e.py
"""
import io
import os
import re
import subprocess
import sys
import tempfile
import time
from pathlib import Path
from urllib.parse import urlsplit

import httpx
import pytest
from PIL import Image

from test_end_to_end import ROOT, csrf, free_port, wait_port


def balance(dc_db, email):
    import sqlite3
    c = sqlite3.connect(dc_db)
    return c.execute("SELECT a.balance FROM accounts a JOIN users u ON u.id = a.user_id WHERE u.email = ?", (email,)).fetchone()[0]


@pytest.fixture(scope="module")
def world(tmp_path_factory):
    tmp = tmp_path_factory.mktemp("forum")
    dc_port, f_port = free_port(), free_port()
    dc, forum = f"http://127.0.0.1:{dc_port}", f"http://localhost:{f_port}"
    procs = []
    p = subprocess.Popen([sys.executable, "-m", "uvicorn", "--factory", "darkcoin_server.app:create_app", "--port", str(dc_port)], cwd=ROOT / "server",
                         env={**os.environ, "DC_DEV": "1", "DC_DB": str(tmp / "dc.db"), "DC_BASE_URL": dc}, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    procs.append(p)
    wait_port(dc_port, p)
    # The forum's owner registers the forum on DarkCoin.
    owner = httpx.Client(base_url=dc)
    owner.post("/signup", data={"email": "owner@example.com", "name": "Forum Owner", "password": "owner password 1", "csrf": csrf(owner.get("/signup").text)})
    r = owner.post("/developers/apps", data={"name": "DarkForum", "redirect_uris": f"{forum}/callback", "webhook_url": f"{forum}/webhook",
                                             "csrf": csrf(owner.get("/developers").text)})
    k = {x: re.search(rf"({x}[\w-]+)", r.text).group(1) for x in ("dc_sk_", "dc_app_", "whsec_")}
    p = subprocess.Popen([sys.executable, "-m", "uvicorn", "--factory", "darkforum.app:create_app", "--port", str(f_port)],
                         cwd=ROOT / "examples" / "forum", stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                         env={**os.environ, "DARKCOIN_URL": dc, "DARKCOIN_SECRET_KEY": k["dc_sk_"], "DARKCOIN_CLIENT_ID": k["dc_app_"],
                              "DARKCOIN_WEBHOOK_SECRET": k["whsec_"], "FORUM_URL": forum, "FORUM_DB": str(tmp / "forum.db"),
                              "FORUM_UPLOADS": str(tmp / "uploads")})
    procs.append(p)
    wait_port(f_port, p)
    yield {"dc": dc, "forum": forum, "dc_db": str(tmp / "dc.db")}
    for p in procs:
        p.terminate()


def person(world, email, name):
    """Opens a DarkCoin account and tops up 20 DC (test mode)."""
    c = httpx.Client(follow_redirects=True, timeout=20)
    c.post(f"{world['dc']}/signup", data={"email": email, "name": name, "password": "a good password", "csrf": csrf(c.get(f"{world['dc']}/signup").text)})
    c.post(f"{world['dc']}/topup", data={"amount": "20", "csrf": csrf(c.get(f"{world['dc']}/wallet").text)})
    return c


def join(world, c, username):
    f, dc = world["forum"], world["dc"]
    consent = c.get(f"{f}/login?next=/join")                         # Log in with DarkCoin
    assert urlsplit(str(consent.url)).path == "/oauth/authorize" and "DarkForum" in consent.text
    page = c.post(f"{dc}/oauth/authorize", data={**dict(re.findall(r'name="(\w+)" value="([^"]*)"', consent.text)), "action": "allow"})
    assert str(page.url) == f"{f}/join" and "Pick a username" in page.text
    pay = c.post(f"{f}/join", data={"username": username, "agree": "1", "csrf": csrf(page.text)})
    assert "/pay/pay_" in str(pay.url) and "1.00" in pay.text and "DarkForum membership" in pay.text
    done = c.post(str(pay.url), data={"action": "pay", "csrf": csrf(pay.text)})
    assert str(done.url) == f"{f}/?n=joined" and "Your membership is paid and active" in done.text
    return done


def test_forum_with_real_darkcoin(world):
    f = world["forum"]
    ann, bob = person(world, "ann@example.com", "Ann Example"), person(world, "bob@example.com", "Bob Builder")
    home = join(world, ann, "ann")
    assert 'href="/admin"' in home.text                              # the first member is the admin
    join(world, bob, "bob")
    assert balance(world["dc_db"], "owner@example.com") == 200       # two joining fees of 1 DC

    # The admin creates a forum; Bob posts a photo in it.
    admin = ann.get(f"{f}/admin")
    ann.post(f"{f}/admin/forums", data={"name": "General", "description": "Anything", "csrf": csrf(admin.text)})
    fid = re.search(r'href="/f/(\d+)"', ann.get(f"{f}/").text).group(1)
    buf = io.BytesIO()
    Image.new("RGB", (800, 600), (40, 120, 200)).save(buf, "JPEG")
    new = bob.get(f"{f}/f/{fid}/new")
    topic = bob.post(f"{f}/f/{fid}/new", data={"title": "My first photo", "body": "Hello everyone", "csrf": csrf(new.text)},
                     files=[("photos", ("pic.jpg", buf.getvalue(), "image/jpeg"))])
    assert "My first photo" in topic.text and "/photo/" in topic.text
    ph = re.search(r'/photo/([0-9a-f]{24})_t\.jpg', topic.text).group(1)
    assert ann.get(f"{f}/photo/{ph}.jpg").headers["content-type"] == "image/jpeg"
    assert httpx.get(f"{f}/photo/{ph}.jpg").status_code == 404       # not for guests

    # A reply with a video and an animated GIF, and a profile picture.
    clip = Path(tempfile.mkdtemp()) / "clip.mp4"
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc=size=640x360:rate=25:duration=2", "-c:v", "libx264",
                    "-pix_fmt", "yuv420p", str(clip)], check=True)
    frames = [Image.new("RGB", (120, 90), (i * 40, 80, 160)) for i in range(5)]
    anim = io.BytesIO()
    frames[0].save(anim, "GIF", save_all=True, append_images=frames[1:], duration=100, loop=0)
    page = ann.get(f"{f}/t/{re.search(r'/t/(\d+)', str(topic.url)).group(1)}")
    reply = ann.post(str(page.url).split("?")[0] + "/reply", data={"body": "A video and a GIF", "csrf": csrf(page.text)},
                     files=[("photos", ("clip.mp4", clip.read_bytes(), "video/mp4")), ("photos", ("a.gif", anim.getvalue(), "image/gif"))])
    vid = re.search(r'<source src="/photo/([0-9a-f]{24})\.mp4"', reply.text).group(1)
    r = bob.get(f"{f}/photo/{vid}.mp4", headers={"Range": "bytes=0-1023"})
    assert r.status_code == 206 and r.headers["content-type"] == "video/mp4" and len(r.content) == 1024
    assert re.search(r'<img src="/photo/[0-9a-f]{24}\.gif"', reply.text)
    prof = bob.get(f"{f}/u/bob")
    bob.post(f"{f}/me/avatar", data={"csrf": csrf(prof.text)}, files={"picture": ("me.jpg", buf.getvalue(), "image/jpeg")})
    assert '<img class="av xl"' in bob.get(f"{f}/u/bob").text

    # Bob buys VIP (5 DC) and writes to Ann.
    vip = bob.get(f"{f}/vip")
    pay = bob.post(f"{f}/vip", data={"csrf": csrf(vip.text)})
    assert "/pay/pay_" in str(pay.url) and "5.00" in pay.text
    done = bob.post(str(pay.url), data={"action": "pay", "csrf": csrf(pay.text)})
    assert "VIP is active" in done.text and "VIP until" in done.text
    assert balance(world["dc_db"], "owner@example.com") == 700 and balance(world["dc_db"], "bob@example.com") == 1400
    form = bob.get(f"{f}/messages/new?to=ann")
    sent = bob.post(f"{f}/messages/new", data={"to": "ann", "body": "Hi Ann, thanks for the forum!", "csrf": csrf(form.text)})
    assert "thanks for the forum" in sent.text
    assert '<b class="count">1</b>' in ann.get(f"{f}/").text

    # The webhook for the VIP payment reaches the forum too (it is applied only once).
    import sqlite3
    c = sqlite3.connect(world["dc_db"])
    for _ in range(40):
        if c.execute("SELECT COUNT(*) FROM webhook_events WHERE type = 'payment.succeeded' AND delivered_at IS NOT NULL").fetchone()[0] >= 3:
            break
        time.sleep(0.5)
    else:
        pytest.fail("webhooks not delivered: " + str(c.execute("SELECT last_error FROM webhook_events").fetchall()))

    sys.path.insert(0, str(ROOT / "server"))
    from darkcoin_server import db, ledger
    ledger.check_books(db.connect(world["dc_db"]))
