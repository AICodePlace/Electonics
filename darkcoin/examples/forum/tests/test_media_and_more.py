"""Videos, animated GIFs, profile pictures, albums, likes, reports, blocks, search, the upload size limit."""
import io
import json
import re
import sqlite3
import subprocess
import time
from pathlib import Path

import pytest
from fastapi import FastAPI, Request
from fastapi.testclient import TestClient
from PIL import Image

from conftest import jpeg
from darkforum import content
from darkforum.app import BodyLimit
from test_forum import _uid, buy_vip, form, make_forum, new_topic

needs_ffmpeg = pytest.mark.skipif(not content.video_supported(), reason="ffmpeg is not installed")


def video(tmp_path, kind="mp4", seconds=2, size="640x360") -> bytes:
    out = tmp_path / f"v.{kind}"
    codec = ["-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac"] if kind == "mp4" else ["-c:v", "libvpx-vp9", "-b:v", "200k", "-c:a", "libopus"]
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", f"testsrc=size={size}:rate=25:duration={seconds}", "-f", "lavfi",
                    "-i", f"sine=duration={seconds}", *codec, "-metadata", "location=+37.9838+023.7275/", "-metadata", "title=My street",
                    str(out)], check=True)
    return out.read_bytes()


def gif(frames=8) -> bytes:
    fr = [Image.new("RGB", (400, 300), (i * 30 % 255, 40, 200)) for i in range(frames)]
    buf = io.BytesIO()
    fr[0].save(buf, "GIF", save_all=True, append_images=fr[1:], duration=90, loop=0)
    return buf.getvalue()


def media_ids(html: str) -> list[str]:
    return list(dict.fromkeys(re.findall(r"/photo/([0-9a-f]{24})", html)))


# ---------------------------------------------------------------- videos and GIFs
@needs_ffmpeg
def test_video_in_a_post(forum, tmp_path):
    admin = forum.join("usr_1", "ann")
    fid = make_forum(forum, admin)
    tid = new_topic(forum, admin, fid, files=[("photos", ("clip.mp4", video(tmp_path), "video/mp4")),
                                               ("photos", ("p.jpg", jpeg(300, 200), "image/jpeg"))])
    page = admin.get(f"/t/{tid}").text
    vid = re.search(r'<source src="/photo/([0-9a-f]{24})\.mp4"', page).group(1)
    assert f'poster="/photo/{vid}_t.jpg"' in page and "▶ 0:02" in page
    r = admin.get(f"/photo/{vid}.mp4")
    assert r.status_code == 200 and r.headers["content-type"] == "video/mp4"
    # Seeking in the browser uses Range requests.
    part = admin.get(f"/photo/{vid}.mp4", headers={"Range": "bytes=0-99"})
    assert part.status_code == 206 and len(part.content) == 100
    # The place and the title written by the camera are gone.
    stored = Path(forum.settings.uploads) / f"{vid}.mp4"
    tags = json.loads(subprocess.run(["ffprobe", "-v", "error", "-print_format", "json", "-show_format", str(stored)],
                                     capture_output=True, text=True).stdout)["format"].get("tags", {})
    assert "location" not in tags and "title" not in tags
    assert Image.open(io.BytesIO(admin.get(f"/photo/{vid}_t.jpg").content)).format == "JPEG"
    # Guests and the wrong file extension get nothing.
    assert forum.client().get(f"/photo/{vid}.mp4").status_code == 404
    assert admin.get(f"/photo/{vid}.gif").status_code == 404 and admin.get(f"/photo/{vid}.jpg").status_code == 404


@needs_ffmpeg
def test_webm_is_converted_and_limits(forum, tmp_path):
    admin = forum.join("usr_1", "ann")
    fid = make_forum(forum, admin)
    tid = new_topic(forum, admin, fid, files=[("photos", ("c.webm", video(tmp_path, "webm"), "video/webm"))])
    vid = re.search(r'/photo/([0-9a-f]{24})\.mp4', admin.get(f"/t/{tid}").text).group(1)
    info = json.loads(subprocess.run(["ffprobe", "-v", "error", "-print_format", "json", "-show_streams",
                                      str(Path(forum.settings.uploads) / f"{vid}.mp4")], capture_output=True, text=True).stdout)
    assert {s["codec_name"] for s in info["streams"]} == {"h264", "aac"}
    # Not really a video; three videos; a video in the album: refused, nothing stored.
    before = sorted(Path(forum.settings.uploads).glob("*"))
    fake = b"\x00\x00\x00\x18ftypmp42" + b"\x00" * 2000
    assert "could not be read" in form(forum, admin, f"/t/{tid}/reply", {"body": "x"}, files=[("photos", ("f.mp4", fake, "video/mp4"))]).text
    clip = video(tmp_path)
    three = [("photos", (f"{i}.mp4", clip, "video/mp4")) for i in range(3)]
    assert "at most 2 videos" in form(forum, admin, f"/t/{tid}/reply", {"body": "x"}, files=three).text
    assert "Only photos and GIFs" in form(forum, admin, "/me/album", {}, files=[("photos", ("a.mp4", clip, "video/mp4"))]).text
    assert sorted(Path(forum.settings.uploads).glob("*")) == before


def test_animated_gif_stays_animated(forum):
    admin = forum.join("usr_1", "ann")
    fid = make_forum(forum, admin)
    tid = new_topic(forum, admin, fid, files=[("photos", ("dance.gif", gif(), "image/gif"))])
    page = admin.get(f"/t/{tid}").text
    gid = re.search(r'<img src="/photo/([0-9a-f]{24})\.gif"', page).group(1)
    assert '<span class="gif-tag">GIF</span>' in page
    r = admin.get(f"/photo/{gid}.gif")
    assert r.headers["content-type"] == "image/gif"
    im = Image.open(io.BytesIO(r.content))
    assert im.n_frames == 8 and im.size == (400, 300)
    assert admin.get(f"/photo/{gid}.jpg").status_code == 404      # only the files that kind has
    # A one-frame GIF is just a photo.
    tid2 = new_topic(forum, admin, fid, "Still", files=[("photos", ("still.gif", gif(1), "image/gif"))])
    assert ".gif" not in admin.get(f"/t/{tid2}").text.split("<main")[1]


def test_is_video_signatures():
    assert content.is_video(b"\x00\x00\x00\x20ftypisom\x00\x00\x02\x00")
    assert content.is_video(b"\x00\x00\x00\x14ftypqt  \x00\x00\x00\x00")
    assert content.is_video(b"\x1a\x45\xdf\xa3\x9f\x42\x86\x81\x01\x42\xf7\x81\x01\x42\xf2\x81")
    assert not content.is_video(b"\x00\x00\x00\x18ftypheic\x00\x00\x00\x00")   # an iPhone photo
    assert not content.is_video(b"\xff\xd8\xff\xe0\x00\x10JFIF\x00\x01\x01\x00\x00\x01")


def test_upload_size_limit():
    app = FastAPI()

    @app.post("/up")
    async def up(request: Request):
        return {"got": len(await request.body())}

    app.add_middleware(BodyLimit, limit=1000)     # as the forum mounts it
    c = TestClient(app)
    assert c.post("/up", content=b"x" * 900).json() == {"got": 900}
    assert c.post("/up", content=b"x" * 1500).status_code == 413
    # Without a Content-Length (chunked), counted while reading.
    assert c.post("/up", content=iter([b"x" * 600, b"x" * 600])).status_code == 413


# ---------------------------------------------------------------- profile picture and album
def test_profile_picture(forum):
    admin = forum.join("usr_1", "ann")
    fid = make_forum(forum, admin)
    r = form(forum, admin, "/me/avatar", {}, files={"picture": ("me.jpg", jpeg(900, 500, exif_gps=True), "image/jpeg")}, page="/u/ann")
    assert r.headers["location"] == "/u/ann?n=saved"
    pic = re.search(r'<img class="av xl" src="/photo/([0-9a-f]{24})\.jpg"', admin.get("/u/ann").text).group(1)
    r = forum.client().get(f"/photo/{pic}.jpg")                         # everyone sees profile pictures
    im = Image.open(io.BytesIO(r.content))
    assert r.status_code == 200 and im.size == (256, 256) and not dict(im.getexif())
    new_topic(forum, admin, fid, "With picture")
    assert f'src="/photo/{pic}.jpg"' in admin.get(f"/f/{fid}").text     # shown next to topics and posts
    # Changing it removes the old file; removing it shows the letter again.
    form(forum, admin, "/me/avatar", {}, files={"picture": ("me2.png", jpeg(300, 300), "image/jpeg")}, page="/u/ann")
    assert not (Path(forum.settings.uploads) / f"{pic}.jpg").exists()
    form(forum, admin, "/me/avatar", {"action": "remove"}, page="/u/ann")
    assert '<img class="av xl"' not in admin.get("/u/ann").text and not list(Path(forum.settings.uploads).glob("*.jpg"))
    assert "not a photo" in form(forum, admin, "/me/avatar", {}, files={"picture": ("x.jpg", b"nope", "image/jpeg")}, page="/u/ann").text


def test_album(forum, monkeypatch):
    ann = forum.join("usr_1", "ann")
    bob = forum.join("usr_2", "bob")
    form(forum, ann, "/me/album", {}, files=[("photos", ("a.jpg", jpeg(800, 600), "image/jpeg")), ("photos", ("b.gif", gif(), "image/gif"))],
         page="/u/ann")
    page = bob.get("/u/ann").text
    ids = re.findall(r'/me/album/([0-9a-f]{24})/delete', ann.get("/u/ann").text)
    assert len(ids) == 2 and "/me/album/" not in page                   # Bob sees them, without delete buttons
    assert all(bob.get(f"/photo/{i}_t.jpg").status_code == 200 for i in ids)
    assert "Members can see" in forum.client().get("/u/ann").text
    assert forum.client().get(f"/photo/{ids[0]}_t.jpg").status_code == 404
    # Bob can't delete Ann's photos.
    form(forum, bob, f"/me/album/{ids[0]}/delete", {}, page="/u/bob")
    assert len(re.findall(r'/me/album/([0-9a-f]{24})/delete', ann.get("/u/ann").text)) == 2
    form(forum, ann, f"/me/album/{ids[0]}/delete", {}, page="/u/ann")
    assert len(re.findall(r'/me/album/([0-9a-f]{24})/delete', ann.get("/u/ann").text)) == 1
    monkeypatch.setattr("darkforum.app.MAX_ALBUM", 2)
    two = [("photos", (f"{i}.jpg", jpeg(50, 50), "image/jpeg")) for i in range(2)]
    assert "Album full" in form(forum, ann, "/me/album", {}, files=two, page="/u/ann").text


# ---------------------------------------------------------------- likes, permalinks, search
def test_likes_and_post_links(forum):
    ann = forum.join("usr_1", "ann")
    fid = make_forum(forum, ann)
    bob = forum.join("usr_2", "bob")
    tid = new_topic(forum, ann, fid)
    for i in range(25):                                                  # page 2 exists
        form(forum, bob, f"/t/{tid}/reply", {"body": f"reply {i}"}, page=f"/t/{tid}")
    first = int(re.search(r'id="p(\d+)"', ann.get(f"/t/{tid}").text).group(1))
    last = int(re.findall(r'id="p(\d+)"', ann.get(f"/t/{tid}?page=last").text)[-1])
    assert ann.get(f"/p/{last}").headers["location"] == f"/t/{tid}?page=2#p{last}"
    r = form(forum, bob, f"/p/{first}/like", {}, page=f"/t/{tid}")
    assert r.headers["location"] == f"/p/{first}"
    assert 'class="like on"' in bob.get(f"/t/{tid}").text
    form(forum, ann, f"/p/{first}/like", {}, page=f"/t/{tid}")              # own post: ignored
    assert '♥ 1 like received' in ann.get("/u/ann").text
    form(forum, bob, f"/p/{first}/like", {}, page=f"/t/{tid}")              # again: unlike
    assert '♥ 0 likes received' in ann.get("/u/ann").text


def test_search(forum):
    ann = forum.join("usr_1", "ann")
    open_f = make_forum(forum, ann, "Open")
    vip_f = make_forum(forum, ann, "Lounge", vip=True)
    bob = forum.join("usr_2", "bob")
    new_topic(forum, ann, open_f, "Bicycles", "My red bicycle is 100% steel")
    new_topic(forum, ann, vip_f, "Secret bicycle club", "VIP only bicycle talk")
    page = bob.get("/search?q=bicycle").text
    assert "1 result " in page and "<mark>bicycle</mark>" in page and "Secret" not in page
    assert "2 results" in ann.get("/search?q=BICYCLE").text
    assert "1 result " in bob.get("/search?q=100%").text and "0 results" in bob.get("/search?q=%25%25").text
    assert bob.get("/search?q=<script>").text.count("<script>alert") == 0
    assert forum.client().get("/search?q=bike").status_code == 303


# ---------------------------------------------------------------- reports
def test_report_post(forum):
    ann = forum.join("usr_1", "ann")
    fid = make_forum(forum, ann)
    bob, cleo = forum.join("usr_2", "bob"), forum.join("usr_3", "cleo")
    tid = new_topic(forum, bob, fid, "Fine topic")
    form(forum, cleo, f"/t/{tid}/reply", {"body": "buy cheap stuff at spam.example"}, page=f"/t/{tid}")
    spam = int(re.findall(r'id="p(\d+)"', bob.get(f"/t/{tid}").text)[-1])
    assert "Choose why" in form(forum, bob, f"/p/{spam}/report", {"reason": "nonsense"}).text
    assert form(forum, bob, f"/p/{spam}/report", {"reason": "spam"}).headers["location"] == f"/p/{spam}?n=reported"
    form(forum, ann, f"/p/{spam}/report", {"reason": "spam"})
    page = ann.get("/admin").text
    assert '<b class="count" title="Open reports">2</b>' in page and "spam.example" in page and "2 open reports" in page
    rid = re.search(r'/admin/reports/(\d+)', page).group(1)
    assert form(forum, bob, f"/admin/reports/{rid}", {"action": "delete"}).status_code == 403
    form(forum, ann, f"/admin/reports/{rid}", {"action": "delete"}, page="/admin")
    assert "spam.example" not in bob.get(f"/t/{tid}").text and "No open reports" in ann.get("/admin").text


def test_report_and_block_messages(forum):
    ann = forum.join("usr_1", "ann")
    bob, cleo = forum.join("usr_2", "bob"), forum.join("usr_3", "cleo")
    buy_vip(forum, bob, "usr_2")
    r = form(forum, bob, "/messages/new", {"to": "cleo", "body": "unwanted"}, files=[("photos", ("x.jpg", jpeg(100, 100), "image/jpeg"))])
    cid = int(re.search(r"/messages/(\d+)", r.headers["location"]).group(1))
    page = cleo.get(f"/messages/{cid}").text
    mid = re.search(r'/m/(\d+)/report', page).group(1)
    ph = media_ids(page.split("<main")[1])[0]
    assert ann.get(f"/photo/{ph}.jpg").status_code == 404                # admins can't read private messages…
    assert form(forum, bob, f"/m/{mid}/report", {"reason": "abuse"}).headers["location"] == "/messages"   # …you can't report your own
    form(forum, cleo, f"/m/{mid}/report", {"reason": "abuse"})
    assert "unwanted" in ann.get("/admin").text
    assert ann.get(f"/photo/{ph}.jpg").status_code == 200                # …until it is reported to them
    # Cleo blocks Bob: he can't write to her, in the old conversation or a new one.
    r = form(forum, cleo, "/u/bob/block", {"action": "block"})
    assert r.headers["location"] == f"/messages/{cid}?n=blocked"
    assert form(forum, bob, f"/messages/{cid}", {"body": "hello?"}).status_code == 403
    assert "accept private messages from you" in form(forum, bob, "/messages/new", {"to": "cleo", "body": "hi"}).text
    assert "doesn't accept private messages" in bob.get(f"/messages/{cid}").text
    form(forum, cleo, "/u/bob/block", {"action": "unblock"})
    assert form(forum, bob, f"/messages/{cid}", {"body": "sorry"}).status_code == 303
    rid = re.search(r'/admin/reports/(\d+)', ann.get("/admin").text).group(1)
    form(forum, ann, f"/admin/reports/{rid}", {"action": "delete"}, page="/admin")
    assert "unwanted" not in cleo.get(f"/messages/{cid}").text and "sorry" in cleo.get(f"/messages/{cid}").text
    assert not (Path(forum.settings.uploads) / f"{ph}.jpg").exists()


# ---------------------------------------------------------------- VIP reminder, upgrading an old database
def test_vip_ending_reminder(forum):
    ann = forum.join("usr_1", "ann")
    bob = forum.join("usr_2", "bob")
    form(forum, ann, f"/admin/members/{_uid(forum, 'bob')}", {"action": "give_vip", "days": "2"}, page="/admin")
    assert "Your VIP ends in 1 days" in bob.get("/").text or "Your VIP ends in 2 days" in bob.get("/").text
    form(forum, ann, f"/admin/members/{_uid(forum, 'bob')}", {"action": "give_vip", "days": "30"}, page="/admin")
    assert "Your VIP ends" not in bob.get("/").text


def test_old_database_is_upgraded(tmp_path):
    db_path = tmp_path / "old.db"
    old = sqlite3.connect(db_path)
    old.executescript("""CREATE TABLE users (id INTEGER PRIMARY KEY, dc_user TEXT NOT NULL UNIQUE, dc_name TEXT NOT NULL,
        username TEXT UNIQUE COLLATE NOCASE, role TEXT NOT NULL DEFAULT 'pending', vip_until INTEGER NOT NULL DEFAULT 0,
        banned INTEGER NOT NULL DEFAULT 0, bio TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL, joined_at INTEGER,
        last_seen INTEGER NOT NULL DEFAULT 0);
        CREATE TABLE photos (id TEXT PRIMARY KEY, user_id INTEGER NOT NULL, post_id INTEGER, message_id INTEGER,
        width INTEGER NOT NULL, height INTEGER NOT NULL, created_at INTEGER NOT NULL);
        INSERT INTO photos VALUES ('aaaaaaaaaaaaaaaaaaaaaaaa', 1, 1, NULL, 10, 10, 0);""")
    old.close()
    from darkforum import db
    db.init(str(db_path))
    c = db.connect(str(db_path))
    assert dict(c.execute("SELECT kind, album, duration FROM photos").fetchone()) == {"kind": "photo", "album": 0, "duration": 0}
    assert "avatar" in {r["name"] for r in c.execute("PRAGMA table_info(users)")}
