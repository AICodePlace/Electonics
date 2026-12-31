"""DarkForum: joining with DarkCoin, roles, forums, posts with photos, VIP messages, admin."""
import io
import re
from pathlib import Path

from PIL import Image

from conftest import jpeg


def form(forum, c, path, data, files=None, page=None):
    return c.post(path, data={**data, "csrf": forum.csrf(c, page or "/")}, files=files)


# ---------------------------------------------------------------- joining and payments
def test_join_flow_first_member_is_admin(forum):
    c = forum.client()
    assert "Join with DarkCoin" in c.get("/").text
    ann = forum.join("usr_1", "ann")
    home = ann.get("/").text
    assert "Welcome! Your membership is paid and active." in ann.get("/?n=joined").text
    assert 'href="/admin"' in home                     # the first member runs the forum
    bob = forum.join("usr_2", "bob")
    assert 'href="/admin"' not in bob.get("/").text
    assert bob.get("/admin").status_code == 403


def test_configured_admins(tmp_path):
    from conftest import Forum
    f = Forum(tmp_path, admins=frozenset({"usr_9"}))
    a = f.join("usr_1", "first")                         # first, but not listed: a member
    assert a.get("/admin").status_code == 403
    assert f.join("usr_9", "owner").get("/admin").status_code == 200


def test_not_paid_means_not_a_member(forum):
    c = forum.join("usr_1", "ann", pay=False)
    assert c.get("/").text.count("Finish joining") >= 1
    ref = next(iter(forum.dc.payments.values()))["order_ref"]
    assert c.get(f"/paid?ref={ref}").headers["location"] == "/join?n=pending"
    assert c.get("/messages").headers["location"] == "/join"


def test_payment_must_match(forum):
    """A payment by someone else, of another amount or for another reference does not make you a member."""
    c = forum.join("usr_1", "ann", pay=False)
    pid, p = next(iter(forum.dc.payments.items()))
    forum.dc.pay(pid, "usr_666")                         # paid from another account
    assert c.get(f"/paid?ref={p['order_ref']}").headers["location"] == "/join?n=pending"
    forum.dc.payments[pid].update(payer="usr_1", amount=1)   # wrong amount
    assert c.get(f"/paid?ref={p['order_ref']}").headers["location"] == "/join?n=pending"
    forum.dc.payments[pid].update(amount=100)
    assert c.get(f"/paid?ref={p['order_ref']}").headers["location"] == "/?n=joined"
    # Another user can't use someone else's reference.
    other = forum.sign_in("usr_2")
    assert other.get(f"/paid?ref={p['order_ref']}").status_code == 404


def test_webhook_confirms_and_checks_signature(forum):
    c = forum.join("usr_1", "ann", pay=False)
    pid, p = next(iter(forum.dc.payments.items()))
    event = {"type": "payment.succeeded", "data": {**p, "status": "succeeded", "payer": "usr_1"}}
    assert forum.webhook(forum.client(), event, secret="whsec_wrong").status_code == 400
    assert c.get("/messages").status_code == 303           # still not a member
    assert forum.webhook(forum.client(), event).json() == {"ok": True}
    assert forum.webhook(forum.client(), event).json() == {"ok": True}   # twice: applied once
    assert c.get("/messages").status_code == 200


def test_join_validation(forum):
    c = forum.sign_in("usr_1")
    t = forum.csrf(c, "/join")
    assert "3 to 20" in c.post("/join", data={"username": "a!", "agree": "1", "csrf": t}).text
    assert "reserved" in c.post("/join", data={"username": "Admin", "agree": "1", "csrf": t}).text
    assert "rules" in c.post("/join", data={"username": "fine_name", "csrf": t}).text
    forum.join("usr_2", "taken")
    assert "taken" in c.post("/join", data={"username": "TAKEN", "agree": "1", "csrf": t}).text
    assert c.post("/join", data={"username": "x_y_z", "agree": "1", "csrf": "nope"}).status_code == 400


def test_bad_oauth_state(forum):
    c = forum.client()
    forum.dc.next_user = {"id": "usr_1", "name": "A"}
    c.get("/login")
    assert "cancelled or took too long" in c.get("/callback?code=code0&state=forged").text


# ---------------------------------------------------------------- forums, topics, posts, photos
def make_forum(forum, admin, name="General", vip=False):
    r = form(forum, admin, "/admin/forums", {"name": name, "description": "Talk", **({"vip_only": "1"} if vip else {})}, page="/admin")
    assert r.status_code == 303
    return int(re.findall(r'action="/admin/forums/(\d+)"', admin.get("/admin").text)[-1])


def new_topic(forum, c, fid, title="Hello", body="First post", files=None):
    r = form(forum, c, f"/f/{fid}/new", {"title": title, "body": body}, files=files, page=f"/f/{fid}/new")
    assert r.status_code == 303, r.text
    return int(r.headers["location"].rsplit("/", 1)[1])


def test_topics_replies_and_guest_view(forum):
    admin = forum.join("usr_1", "ann")
    fid = make_forum(forum, admin)
    bob = forum.join("usr_2", "bob")
    tid = new_topic(forum, bob, fid, "My bike", "Look at it\n\n> a quote\n\nhttps://example.com/x <script>")
    page = bob.get(f"/t/{tid}").text
    assert "<blockquote>a quote</blockquote>" in page and "&lt;script&gt;" in page and "<script>" not in page.split("<main")[1].split("</main>")[0]
    assert 'href="https://example.com/x" rel="nofollow noopener noreferrer"' in page
    r = form(forum, admin, f"/t/{tid}/reply", {"body": "Nice!"}, page=f"/t/{tid}")
    assert r.status_code == 303 and "Nice!" in admin.get(f"/t/{tid}?page=last").text
    # Guests see the title and a teaser only.
    g = forum.client().get(f"/t/{tid}").text
    assert "Members only" in g and "Nice!" not in g
    assert "My bike" in forum.client().get(f"/f/{fid}").text
    # Pending (signed in, not paid) can't post.
    pending = forum.join("usr_3", "carl", pay=False)
    assert pending.post(f"/t/{tid}/reply", data={"body": "x", "csrf": forum.csrf(pending, "/")}).headers["location"] == "/join"


def test_photos_are_cleaned_and_protected(forum):
    admin = forum.join("usr_1", "ann")
    fid = make_forum(forum, admin)
    tid = new_topic(forum, admin, fid, files=[("photos", ("me.jpg", jpeg(3000, 2000, exif_gps=True), "image/jpeg")),
                                               ("photos", ("p.png", _png(), "image/png"))])
    page = admin.get(f"/t/{tid}").text
    ids = re.findall(r'/photo/([0-9a-f]{24})_t\.jpg', page)
    assert len(ids) == 2
    r = admin.get(f"/photo/{ids[0]}.jpg")
    assert r.status_code == 200 and r.headers["content-type"] == "image/jpeg"
    img = Image.open(io.BytesIO(r.content))
    assert max(img.size) == 2000 and not dict(img.getexif())   # resized, camera data gone
    assert forum.client().get(f"/photo/{ids[0]}.jpg").status_code == 404          # guests: no
    assert admin.get("/photo/../../forum.db").status_code == 404
    # Not a picture: refused, nothing stored.
    r = form(forum, admin, f"/f/{fid}/new", {"title": "Bad", "body": "x"}, files=[("photos", ("x.jpg", b"<?php evil(); ?>", "image/jpeg"))],
             page=f"/f/{fid}/new")
    assert r.status_code == 400 and "not a photo" in r.text
    files = sorted(p.name for p in Path(forum.settings.uploads).iterdir())
    assert len(files) == 4                                               # 2 photos + 2 thumbnails
    # Too many photos.
    many = [("photos", (f"{i}.jpg", jpeg(50, 50), "image/jpeg")) for i in range(7)]
    assert "at most 6" in form(forum, admin, f"/t/{tid}/reply", {"body": "x"}, files=many, page=f"/t/{tid}").text
    # Deleting the topic deletes the files.
    form(forum, admin, f"/t/{tid}/mod", {"action": "delete"}, page=f"/t/{tid}")
    assert not list(Path(forum.settings.uploads).iterdir())


def _png():
    buf = io.BytesIO()
    Image.new("RGBA", (300, 200), (0, 100, 200, 120)).save(buf, "PNG")
    return buf.getvalue()


def test_edit_and_delete_rules(forum):
    admin = forum.join("usr_1", "ann")
    fid = make_forum(forum, admin)
    bob = forum.join("usr_2", "bob")
    carl = forum.join("usr_3", "carl")
    tid = new_topic(forum, bob, fid, "Bob's topic", "text", files=[("photos", ("a.jpg", jpeg(100, 100), "image/jpeg"))])
    first = int(re.search(r'id="p(\d+)"', bob.get(f"/t/{tid}").text).group(1))
    # Carl can't edit Bob's post.
    assert carl.get(f"/p/{first}/edit").status_code == 403
    assert form(forum, carl, f"/p/{first}/edit", {"body": "hacked", "title": "x"}).status_code == 403
    # Bob edits title and body, and removes his photo.
    ph = re.search(r'name="remove" value="([0-9a-f]+)"', bob.get(f"/p/{first}/edit").text).group(1)
    form(forum, bob, f"/p/{first}/edit", {"body": "better text", "title": "Bob's better topic", "remove": ph})
    page = bob.get(f"/t/{tid}").text
    assert "better topic" in page and "better text" in page and "/photo/" not in page
    # Carl replies; now Bob can't delete the whole topic, but an admin can.
    form(forum, carl, f"/t/{tid}/reply", {"body": "reply"}, page=f"/t/{tid}")
    assert "Others have replied" in form(forum, bob, f"/p/{first}/delete", {}).text
    carl_post = int(re.findall(r'id="p(\d+)"', bob.get(f"/t/{tid}").text)[-1])
    assert form(forum, carl, f"/p/{carl_post}/delete", {}).headers["location"] == f"/t/{tid}?n=deleted"
    assert form(forum, admin, f"/p/{first}/delete", {}).headers["location"] == f"/f/{fid}?n=deleted"
    assert bob.get(f"/t/{tid}").status_code == 404


def test_admin_moderation_and_bans(forum):
    admin = forum.join("usr_1", "ann")
    fid = make_forum(forum, admin)
    bob = forum.join("usr_2", "bob")
    tid = new_topic(forum, bob, fid)
    # Members can't moderate.
    assert form(forum, bob, f"/t/{tid}/mod", {"action": "lock"}).status_code == 403
    form(forum, admin, f"/t/{tid}/mod", {"action": "lock"})
    assert form(forum, bob, f"/t/{tid}/reply", {"body": "x"}).status_code == 403
    form(forum, admin, f"/t/{tid}/mod", {"action": "pin"})
    assert "Pinned" in bob.get(f"/f/{fid}").text
    # Suspend Bob: signed out; after signing in again he can read but not post.
    uid = _uid(forum, "bob")
    form(forum, admin, f"/admin/members/{uid}", {"action": "ban"}, page="/admin")
    assert bob.get("/messages").status_code == 303
    bob = forum.sign_in("usr_2")
    assert "suspended" in bob.get("/").text
    assert form(forum, bob, f"/f/{fid}/new", {"title": "Hello", "body": "x"}).status_code == 403
    form(forum, admin, f"/admin/members/{uid}", {"action": "unban"}, page="/admin")
    new_topic(forum, bob, fid, "I'm back")
    # The last admin can't remove their own rights.
    assert "at least one admin" in form(forum, admin, f"/admin/members/{_uid(forum, 'ann')}", {"action": "make_member"}, page="/admin").text
    form(forum, admin, f"/admin/members/{uid}", {"action": "make_admin"}, page="/admin")
    assert bob.get("/admin").status_code == 200


def _uid(forum, username):
    from darkforum import db
    c = db.connect(forum.settings.db_path)
    try:
        return c.execute("SELECT id FROM users WHERE username = ?", (username,)).fetchone()["id"]
    finally:
        c.close()


def test_admin_forums_order_edit_delete(forum):
    admin = forum.join("usr_1", "ann")
    a = make_forum(forum, admin, "Alpha")
    b = make_forum(forum, admin, "Beta")
    page = admin.get("/").text
    assert page.index("Alpha") < page.index("Beta")
    form(forum, admin, f"/admin/forums/{b}", {"action": "up"}, page="/admin")
    page = admin.get("/").text
    assert page.index("Beta") < page.index("Alpha")
    form(forum, admin, f"/admin/forums/{a}", {"action": "save", "name": "Alpha 2", "description": "new"}, page="/admin")
    assert "Alpha 2" in admin.get("/").text
    new_topic(forum, admin, a)
    form(forum, admin, f"/admin/forums/{a}", {"action": "delete"}, page="/admin")
    assert "Alpha 2" not in admin.get("/").text and admin.get(f"/f/{a}").status_code == 404
    assert "2 to 60" in form(forum, admin, "/admin/forums", {"name": "x"}, page="/admin").text


# ---------------------------------------------------------------- VIP: forums and private messages
def buy_vip(forum, c, dc_user):
    r = form(forum, c, "/vip", {}, page="/vip")
    pid = r.headers["location"].rsplit("/", 1)[1]
    assert forum.dc.payments[pid]["amount"] == 500
    forum.dc.pay(pid, dc_user)
    assert c.get(f"/paid?ref={forum.dc.payments[pid]['order_ref']}").headers["location"] == "/vip?n=vip"


def test_vip_forums_and_messages(forum):
    admin = forum.join("usr_1", "ann")
    vf = make_forum(forum, admin, "Lounge", vip=True)
    bob = forum.join("usr_2", "bob")
    carl = forum.join("usr_3", "carl")
    # Not VIP: the VIP forum and new messages are closed.
    assert bob.get(f"/f/{vf}").status_code == 403 and "for VIPs" in bob.get(f"/f/{vf}").text
    assert bob.get("/messages/new").headers["location"] == "/vip"
    assert form(forum, bob, "/messages/new", {"to": "carl", "body": "hi"}).headers["location"] == "/vip"
    buy_vip(forum, bob, "usr_2")
    assert "VIP until" in bob.get("/vip").text
    assert bob.get(f"/f/{vf}").status_code == 200
    tid = new_topic(forum, bob, vf, "VIP chat")
    assert carl.get(f"/t/{tid}").status_code == 403                      # topic in a VIP forum: closed to non-VIPs too
    # Bob (VIP) writes to Carl (member) with a photo; Carl can answer; Carl's unread count shows.
    r = form(forum, bob, "/messages/new", {"to": "carl", "body": "Hi Carl"}, files=[("photos", ("a.jpg", jpeg(200, 200), "image/jpeg"))])
    cid = int(re.search(r"/messages/(\d+)", r.headers["location"]).group(1))
    assert '<b class="count">1</b>' in carl.get("/").text
    page = carl.get(f"/messages/{cid}").text
    assert "Hi Carl" in page and 'name="body"' in page
    ph = re.search(r"/photo/([0-9a-f]{24})_t\.jpg", page).group(1)
    assert carl.get(f"/photo/{ph}.jpg").status_code == 200
    assert admin.get(f"/photo/{ph}.jpg").status_code == 404              # not even an admin reads others' messages
    assert admin.get(f"/messages/{cid}").status_code == 404
    form(forum, carl, f"/messages/{cid}", {"body": "Hi Bob"})
    assert "Hi Bob" in bob.get(f"/messages/{cid}").text
    assert '<b class="count">' not in carl.get("/").text                 # read
    # Can't message yourself or nobody.
    assert "yourself" in form(forum, bob, "/messages/new", {"to": "bob", "body": "x"}).text
    assert "no member" in form(forum, bob, "/messages/new", {"to": "ghost", "body": "x"}).text
    # VIP ends: neither can write any more (Carl isn't VIP either).
    form(forum, admin, f"/admin/members/{_uid(forum, 'bob')}", {"action": "end_vip"}, page="/admin")
    assert "no longer VIP" in carl.get(f"/messages/{cid}").text
    assert form(forum, carl, f"/messages/{cid}", {"body": "x"}).headers["location"] == "/vip"
    # The admin can give VIP days.
    form(forum, admin, f"/admin/members/{_uid(forum, 'carl')}", {"action": "give_vip", "days": "7"}, page="/admin")
    assert carl.get("/messages/new").status_code == 200


def test_vip_price_setting_and_stacking(forum):
    admin = forum.join("usr_1", "ann")
    bob = forum.join("usr_2", "bob")
    assert "0.50 to 1,000" in form(forum, admin, "/admin/settings", {"vip_price": "0.1", "vip_days": "30"}, page="/admin").text
    form(forum, admin, "/admin/settings", {"vip_price": "5", "vip_days": "10"}, page="/admin")
    assert "5.00 DC" in bob.get("/vip").text and "10 days" in bob.get("/vip").text
    buy_vip(forum, bob, "usr_2")
    buy_vip(forum, bob, "usr_2")
    from darkforum import db
    c = db.connect(forum.settings.db_path)
    until = c.execute("SELECT vip_until FROM users WHERE username = 'bob'").fetchone()[0]
    import time
    assert 19.9 * 86400 < until - time.time() <= 20 * 86400               # two purchases stack
    page = admin.get("/admin").text
    assert "10.00 DC" in page and "2.00 DC" in page                       # VIP income; joining fees from ann and bob


def test_csrf_and_headers(forum):
    admin = forum.join("usr_1", "ann")
    r = admin.post("/admin/forums", data={"name": "Sneaky", "csrf": "wrong"})
    assert r.status_code == 400 and "Sneaky" not in admin.get("/").text
    h = admin.get("/").headers
    assert h["x-frame-options"] == "DENY" and "frame-ancestors 'none'" in h["content-security-policy"]
    assert "form-action 'self' http://127.0.0.1:8000" in h["content-security-policy"]


def test_sign_out(forum):
    c = forum.join("usr_1", "ann")
    r = c.post("/logout", data={"csrf": forum.csrf(c)})
    assert r.headers["location"] == "/?n=signedout"
    assert c.get("/messages").status_code == 303
