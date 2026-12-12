import asyncio
import json

from fastapi.testclient import TestClient

from threatmap_server import feeds as F
from threatmap_server.app import create_app
from threatmap_server.config import Settings
from threatmap_server.engine import Engine
from threatmap_server.models import GeoPoint, Indicator


def test_clean_ip():
    assert F.clean_ip("8.8.8.8") == "8.8.8.8"
    assert F.clean_ip("058.010.001.002") == "58.10.1.2"  # DShield zero padding
    assert F.clean_ip("1.10.16.0/20") == "1.10.16.1"
    assert F.clean_ip("9.9.9.9/32") == "9.9.9.9"
    assert F.clean_ip("192.168.1.1") == ""  # private
    assert F.clean_ip("0.0.0.2") == ""
    assert F.clean_ip("hello") == ""


def test_ip_list_comments_and_scores():
    text = "# header\n1.2.3.4\n5.6.7.8 # note\n10.0.0.1\n2.2.2.2 ; SBL1\n\n"
    assert [i.ip for i in F.ip_list()(text)] == ["1.2.3.4", "5.6.7.8", "2.2.2.2"]
    ipsum = "# IP\tlists\n1.2.3.4\t11\n5.6.7.8\t2\n9.9.9.9\t3\n"
    got = list(F.ip_list(min_score=3)(ipsum))
    assert [i.ip for i in got] == ["1.2.3.4", "9.9.9.9"]
    assert got[0].detail == "Listed on 11 blocklists"


def test_url_list_hosts_and_ips():
    text = "https://evil.example.com/login\n5.182.86.32/auth/login\nhttp://1.2.3.4:8080/x\nlocalhost/x\n"
    got = list(F.url_list("Phishing")(text))
    assert (got[0].host, got[0].ip) == ("evil.example.com", "")
    assert got[1].ip == "5.182.86.32"
    assert (got[2].ip, got[2].port) == ("1.2.3.4", 8080)
    assert len(got) == 3


def test_feed_specific_parsers():
    dshield = json.dumps([{"ip": "104.237.150.123", "attacks": 485, "count": 149523}, {"rank": 1, "source": "13.94.254.200", "reports": 9, "targets": 1}])
    assert [i.ip for i in F.parse_dshield_sources(dshield)] == ["104.237.150.123", "13.94.254.200"]
    block = "Start\tEnd\tNetblock\tAttacks\tName\tCountry\temail\n66.132.172.0\t66.132.172.255\t24\t346\t-\t-\t-\n"
    assert next(iter(F.parse_dshield_block(block))).ip == "66.132.172.0"
    feodo = json.dumps([{"ip_address": "162.243.103.246", "port": 8080, "status": "online", "malware": "Emotet"}])
    f = next(iter(F.parse_feodo(feodo)))
    assert (f.port, f.detail) == (8080, "Emotet C2 (online)")
    bfb = "# IP\t\t# Last Reported\t\tCount\tID\n195.178.110.78\t\t# 2026-12-04 16:37:09\t\t28\t2870956\n"
    b = next(iter(F.parse_bruteforceblocker(bfb)))
    assert (b.ip, b.port, b.detail) == ("195.178.110.78", 22, "28 SSH login attempts")
    tv = '#IP,Date,Host,Protocol,Beacon,Comment\n1.117.74.144,09 December 2026,1.117.74.144,https,"x,/p",c\n'
    assert next(iter(F.parse_threatview_cs(tv))).port == 443
    tf = json.dumps({"data": [{"ioc": "1.2.3.4:443", "ioc_type": "ip:port", "threat_type": "botnet_cc", "malware_printable": "Remcos"},
                              {"ioc": "bad.example.org", "ioc_type": "domain", "threat_type": "payload_delivery"}]})
    got = list(F.parse_threatfox(tf))
    assert (got[0].ip, got[0].port, got[0].category) == ("1.2.3.4", 443, "botnet")
    assert (got[1].host, got[1].category) == ("bad.example.org", "malware")


def test_feed_ids_unique_and_categories_known():
    from threatmap_server.models import CATEGORIES

    ids = [f.id for f in F.FEEDS]
    assert len(ids) == len(set(ids))
    assert all(f.category in CATEGORIES for f in F.FEEDS)


class FakeGeo:
    ready = True
    source = "fake"
    path = None

    def lookup(self, ip):
        return GeoPoint(lat=10.0, lon=20.0, cc="NL", country="Netherlands", city="Amsterdam")


def make_engine(**kw):
    feed = F.Feed(id="t", name="Test", url="", category="scan", interval_min=1, parser=F.ip_list(detail="x"),
                  homepage="", description="")
    return Engine(Settings(**kw), geo=FakeGeo(), feeds=[feed])


def test_new_entries_become_fresh_events():
    e = make_engine()
    st = e.states[0]
    asyncio.run(e.poll(st, text="1.1.1.1\n2.2.2.2\n"))
    assert st.last_new == 0 and not st.fresh  # first load is the baseline, not "new"
    asyncio.run(e.poll(st, text="1.1.1.1\n2.2.2.2\n3.3.3.3\n"))
    assert st.last_new == 1 and [i.ip for i in st.fresh] == ["3.3.3.3"]
    e.rng.seed(1)
    events = [e.next_event() for _ in range(30)]
    fresh = [ev for ev in events if ev["fresh"]]
    assert len(fresh) == 1 and fresh[0]["ip"] == "3.3.3.3"
    ev = events[0]
    assert ev["dst"]["estimated"] is True and ev["src"]["cc"] == "NL" and ev["category"] == "scan"
    assert ev["dst"]["cc"] != "NL"


def test_api_and_token():
    e = make_engine(token="s3cret")
    asyncio.run(e.poll(e.states[0], text="1.1.1.1\n"))
    e.next_event()
    client = TestClient(create_app(e.s, e, start_engine=False))
    assert client.get("/api/feeds").status_code == 401
    assert client.get("/api/feeds?token=bad").status_code == 401
    r = client.get("/api/feeds", headers={"Authorization": "Bearer s3cret"})
    assert r.status_code == 200 and r.json()["feeds"][0]["count"] == 1
    assert client.get("/api/recent?token=s3cret").json()["events"][0]["ip"] == "1.1.1.1"
    assert client.get("/api/stats?token=s3cret").json()["dataset"]["indicators"] == 1
    with client.websocket_connect("/ws?token=s3cret") as ws:
        assert json.loads(ws.receive_text())["type"] == "hello"
        assert json.loads(ws.receive_text())["type"] == "stats"
        backlog = json.loads(ws.receive_text())
        assert backlog["type"] == "events" and backlog["backlog"] is True


def test_open_server_without_token():
    e = make_engine()
    client = TestClient(create_app(e.s, e, start_engine=False))
    assert client.get("/api/health").json()["ok"] is True
    assert client.get("/").status_code == 200
    assert client.get("/world.json").json()["countries"]
