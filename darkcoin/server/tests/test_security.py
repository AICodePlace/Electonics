"""Account security: changing the password, the list of signed-in devices, signing out remotely."""
import re

from conftest import csrf_of

PW = "correct horse battery"
FIREFOX = {"user-agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:133.0) Gecko/20100101 Firefox/133.0"}
SAFARI = {"user-agent": "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1"}


def web_login(site, email, password=PW, headers=None):
    c = site.client()
    if headers:
        c.headers.update(headers)
    r = c.post("/login", data={"email": email, "password": password, "csrf": csrf_of(c.get("/login").text)})
    return c, r


def app_login(c, email, password=PW, device="Pixel 8"):
    r = c.post("/api/app/login", json={"email": email, "password": password, "device": device})
    assert r.status_code == 200, r.text
    return {"Authorization": "Bearer " + r.json()["token"]}


def device_ids(html):
    return re.findall(r'name="device" value="((?:web|app)_[0-9a-f]{16})"', html)


def test_security_page_lists_devices(site):
    site.user("ann@example.com", "Ann")                       # browser 1 (no user agent)
    ff, _ = web_login(site, "ann@example.com", headers=FIREFOX)
    app_login(site.client(), "ann@example.com", device="Google Pixel 8")
    page = ff.get("/security")
    assert page.status_code == 200
    assert "Firefox on Windows" in page.text and "Google Pixel 8" in page.text and "This browser" in page.text
    assert len(device_ids(page.text)) == 3
    assert site.client().get("/security").status_code == 303   # signed out: to the sign-in page


def test_change_password_signs_out_everywhere_else(site):
    me = site.user("ann@example.com", "Ann")
    other, _ = web_login(site, "ann@example.com", headers=SAFARI)
    c = site.client()
    phone = app_login(c, "ann@example.com")
    csrf = csrf_of(me.get("/security").text)

    def change(cur, new, rep):
        return me.post("/security/password", data={"current_password": cur, "new_password": new, "repeat_password": rep, "csrf": csrf})

    assert "current password is not right" in change("wrong one!!", "a brand new secret", "a brand new secret").text
    assert "at least 10" in change(PW, "short", "short").text
    assert "different from the current" in change(PW, PW, PW).text
    assert "not the same" in change(PW, "a brand new secret", "a brand new secrex").text
    r = change(PW, "a brand new secret", "a brand new secret")
    assert r.status_code == 303 and r.headers["location"] == "/security?done=password&n=2"
    assert "2 other devices were signed out" in me.get(r.headers["location"]).text
    # This browser stays signed in; the other browser and the phone are out.
    assert me.get("/wallet").status_code == 200
    assert other.get("/wallet").status_code == 303
    assert c.get("/api/app/home", headers=phone).json()["error"]["code"] == "signed_out"
    # Old password no longer works, the new one does.
    assert web_login(site, "ann@example.com")[1].status_code == 400
    assert web_login(site, "ann@example.com", "a brand new secret")[1].status_code == 303


def test_wrong_current_password_is_limited(site):
    me = site.user("ann@example.com", "Ann")
    csrf = csrf_of(me.get("/security").text)
    for _ in range(10):
        me.post("/security/password", data={"current_password": "guess guess", "new_password": "a brand new secret",
                                            "repeat_password": "a brand new secret", "csrf": csrf})
    r = me.post("/security/password", data={"current_password": PW, "new_password": "a brand new secret",
                                            "repeat_password": "a brand new secret", "csrf": csrf})
    assert "Too many tries" in r.text


def test_sign_out_one_device_and_everywhere_else(site):
    me = site.user("ann@example.com", "Ann")
    other, _ = web_login(site, "ann@example.com", headers=FIREFOX)
    c = site.client()
    phone = app_login(c, "ann@example.com")
    page = me.get("/security").text
    csrf = csrf_of(page)
    ids = device_ids(page)
    phone_id = next(i for i in ids if i.startswith("app_"))
    assert me.post("/security/signout", data={"device": phone_id, "csrf": csrf}).headers["location"] == "/security?done=one"
    assert c.get("/api/app/home", headers=phone).status_code == 401
    assert other.get("/wallet").status_code == 200
    # Without the form's token nothing happens (CSRF).
    me.post("/security/signout-others", data={"csrf": "x"})
    assert other.get("/wallet").status_code == 200
    r = me.post("/security/signout-others", data={"csrf": csrf})
    assert r.headers["location"] == "/security?done=others&n=1"
    assert other.get("/wallet").status_code == 303 and me.get("/wallet").status_code == 200
    # Signing this browser out from the list works like "Sign out".
    mine = device_ids(me.get("/security").text)[0]
    r = me.post("/security/signout", data={"device": mine, "csrf": csrf})
    assert r.headers["location"] == "/" and me.get("/wallet").status_code == 303


def test_cannot_sign_out_someone_elses_device(site):
    ann = site.user("ann@example.com", "Ann")
    bob = site.user("bob@example.com", "Bob")
    bob_id = device_ids(bob.get("/security").text)[0]
    ann.post("/security/signout", data={"device": bob_id, "csrf": csrf_of(ann.get("/security").text)})
    assert bob.get("/wallet").status_code == 200
    c = site.client()
    h = app_login(c, "ann@example.com")
    assert c.post(f"/api/app/devices/{bob_id}/signout", headers=h).status_code == 404
    assert c.post("/api/app/devices/web_' OR 1=1 --/signout", headers=h).status_code in (404, 405)
    assert bob.get("/wallet").status_code == 200


def test_app_password_and_devices(site):
    web = site.user("ann@example.com", "Ann")
    c = site.client()
    h = app_login(c, "ann@example.com", device="Pixel 8")
    h2 = app_login(c, "ann@example.com", device="Galaxy Tab")
    d = c.get("/api/app/devices", headers=h).json()
    assert [x["name"] for x in d["devices"]][0] == "Pixel 8" and d["devices"][0]["current"]
    assert {x["kind"] for x in d["devices"]} == {"web", "app"} and len(d["devices"]) == 3
    tab = next(x["id"] for x in d["devices"] if x["name"] == "Galaxy Tab")
    assert c.post(f"/api/app/devices/{tab}/signout", headers=h).json()["was_this_phone"] is False
    assert c.get("/api/app/home", headers=h2).status_code == 401
    bad = c.post("/api/app/password", json={"current": "nope nope", "new": "a brand new secret"}, headers=h)
    assert bad.status_code == 400 and bad.json()["error"]["field"] == "current"
    assert c.post("/api/app/password", json={"current": PW, "new": "tiny"}, headers=h).json()["error"]["field"] == "new"
    r = c.post("/api/app/password", json={"current": PW, "new": "a brand new secret"}, headers=h).json()
    assert r == {"ok": True, "signed_out": 1}                    # the web session
    assert web.get("/wallet").status_code == 303
    assert c.get("/api/app/home", headers=h).status_code == 200   # this phone stays in
    assert c.get("/api/app/devices", headers=h).json()["password_changed_at"]
    # Sign out everywhere else from the app.
    web_login(site, "ann@example.com", "a brand new secret")
    assert c.post("/api/app/devices/signout-others", headers=h).json()["signed_out"] == 1
