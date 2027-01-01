"""What the guide's titles mean, the day's matches and the prayer times. Run: python -m pytest tests"""
import datetime
import gzip
import json
import os
import sys

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import iptv_core as core  # noqa: E402
import leagues  # noqa: E402
import today  # noqa: E402


@pytest.mark.parametrize("title, a, b", [
    ("Al Hilal vs Al Nassr - Saudi Pro League", "Al Hilal", "Al Nassr"),
    ("الهلال × النصر", "الهلال", "النصر"),
    ("Baltimore Ravens @ Cicinnati Bengals - NFL -National Football League - 2026/27", "Baltimore Ravens", "Cicinnati Bengals"),
    ("San Francisco 49ers at Kansas City Chiefs - NFL 2026/27", "San Francisco 49ers", "Kansas City Chiefs"),
    ("Al Nassr-Al Hilal", "Al Nassr", "Al Hilal"),
    ("Nogomet - Saudijska liga: Nassr - Hilal", "Nassr", "Hilal"),
    ("Nogomet (M): Ipswich - Chelsea, Premier liga 2026/2027", "Ipswich", "Chelsea"),
    ("Piłka nożna: Liga hiszpańska - mecz: CA Osasuna - Villarreal CF", "CA Osasuna", "Villarreal CF"),
    ("Al Nassr Club (KSA) vs Al Wasl FC (UAE) - AFC Champions League Elite 2026/2027 - MD 3", "Al Nassr Club", "Al Wasl FC"),
])
def test_a_match(title, a, b):
    m = core.match_parts(title)
    assert m and m[:2] == (a, b)


@pytest.mark.parametrize("title", [
    "Dog Park S1 - E2", "FBI S9 - E9", "EPL Netbusters - 2026/2027 EP 17", "Special Interview - 1/01/27",
    "The summary 1 - 1/01/27", "Main Race -MotoGP - Italy 2026", "Kiku at the Home", "NFL Giants @ Lions Highlights",
    "Košarka - Turska liga", "Formula Regional: Race 1 - Zandvoort", "Paris Saint-Germain",
    "Ski skokovi: Svetski kup (4 skakaonice) - Oberstdorf (M): HS137", "Nogomet - Arhiva EP: (1996) Germany - Croatia", "", None,
])
def test_not_a_match(title):
    assert core.match_parts(title or "") is None


@pytest.mark.parametrize("title, key", [
    ("Al Ittihad vs Al Ain - AFC Champions League Elite 2026/2027 - MD 4", "afc"),
    ("Pyramids (EGY) vs MAS De Fes (MAR) - CAF Champions League 2026/27 MD1", "caf"),
    ("Arsenal vs Inter - UEFA Champions League", "ucl"),
    ("Arsenal vs Chelsea - Premier League", "epl"),
    ("Al-Hilal vs Al-Nassr", "sa"), ("Nogomet - Saudijska liga: Nassr - Hilal", "sa"),
])
def test_league(title, key):
    a, b, comp, _ = core.match_parts(title)
    assert leagues.league_of(a, b, comp, title).key == key


@pytest.mark.parametrize("title, key", [
    ("TATA Indian Premier League 2026: M03: Rajasthan Royals vs Chennai Super Kings", "epl"),
    ("Billie Jean King Cup by Gainbridge: France vs Australia", "sa_cup"),
])
def test_not_that_league(title, key):
    a, b, comp, _ = core.match_parts(title)
    assert leagues.league_of(a, b, comp, title).key != key


def test_one_name_for_a_team():
    assert len({core.team_key(n) for n in ("Al-Hilal", "Al Hilal", "al hilal FC", "Hilal")}) == 1
    assert core.team_key("Al Hilal") != core.team_key("Al Ahli")


def test_sport_channels():
    assert core.is_sport("AR | BEIN SPORTS", "beIN SPORTS 1 HD") and core.is_sport("", "قناة ثمانية 1")
    assert not core.is_sport("AR | BEIN", "beIN MOVIES 1 HD") and not core.is_sport("AR | BEIN", "beIN Gourmet")


def test_sports_first():
    names = [("MBC 1", "AR | MBC"), ("Thmanyah 1", "AR | SPORTS"), ("FR: beIN SPORTS 1", "FRANCE"), ("beIN SPORTS 2", "AR | BEIN"),
             ("beIN SPORTS 1", "AR | BEIN"), ("beIN SPORTS MAX 1", "AR | BEIN")]
    items = [core.Item("live", n, f"http://x/{i}.ts", c, id=i) for i, (n, c) in enumerate(names)]
    cats, out = core.sports_first(["AR | MBC", "AR | SPORTS", "FRANCE", "AR | BEIN"], items)
    assert [i.name for i in out] == ["beIN SPORTS 1", "beIN SPORTS 2", "beIN SPORTS MAX 1", "Thmanyah 1", "MBC 1", "FR: beIN SPORTS 1"]
    assert cats == ["AR | BEIN", "AR | SPORTS", "AR | MBC", "FRANCE"]


@pytest.mark.parametrize("city, day, want", [      # the TV app's references
    ("riyadh", (2026, 12, 31), "05:14 06:37 11:56 14:55 17:15 18:45"),
    ("riyadh", (2026, 6, 15), "03:32 05:04 11:54 15:15 18:44 20:14"),
    ("kuwait", (2026, 12, 31), "05:17 06:42 11:51 14:41 17:00 18:22"),
])
def test_prayers(city, day, want):
    def mins(t):
        return int(t[:2]) * 60 + int(t[3:])
    c = today.city(city)
    got = [today.city_hhmm(c, p.at) for p in today.prayers(c, datetime.date(*day), ramadan=False)]
    assert all(abs(mins(g) - mins(w)) <= 2 for g, w in zip(got, want.split())), got


def test_cairo_summer_time():
    c = today.city("cairo")
    assert today.utc_offset(c, datetime.date(2026, 4, 23)) == 2 and today.utc_offset(c, datetime.date(2026, 4, 24)) == 3
    assert today.utc_offset(c, datetime.date(2026, 10, 29)) == 3 and today.utc_offset(c, datetime.date(2026, 10, 30)) == 2


@pytest.mark.skipif(not sys.platform.startswith("win"), reason="the Hijri calendar comes from Windows")
def test_hijri():
    assert today.hijri(datetime.date(2026, 2, 18))[1:] == (9, 1447)        # Ramadan 1447
    assert today.hijri(datetime.date(2027, 1, 1)) == (23, 7, 1448)


def test_big_matches_once():
    sa = leagues.by_key("sa")

    def g(a, b, start, n):
        return {"a": a, "b": b, "league": sa, "start": start, "rows": [1] * n}
    now = 1_000_000
    games = [g("Al Nassr", "Al Hilal", now + 60, 1), g("Al-Hilal", "Al-Nassr", now + 3600, 3), g("Nassr", "Hilal", now + 30000, 1),
             g("Neom", "Al Ahli", now + 50, 1), g("Neom", "Al Ahli", now + 9000, 1)]
    assert [x["start"] - now for x in today.big_matches(games, ["sa"], now)] == [50, 3600]


def test_problem_log_never_keeps_links(tmp_path, monkeypatch):
    monkeypatch.setenv("APPDATA", str(tmp_path))
    core.log_problem("تشغيل", "failed http://host:80/live/me/secret/1.ts and ?username=me&password=secret&x=1")
    text = "".join(core.problems())
    assert "secret" not in text and "host" not in text
    for i in range(60):
        core.log_problem("خطأ", str(i))
    assert len(core.problems()) == core.LOG_MAX and core.problems()[0].endswith("59")
    core.clear_problems()
    assert core.problems() == []


def test_fav_record_has_no_link():
    it = core.Item("vod", "Film", "http://host/movie/me/secret/42.mkv", "C", "http://img/p.jpg", 42)
    rec = core.fav_record(it)
    assert "secret" not in str(rec)
    again = core.XtreamClient("http://host", "me", "secret").film(rec)
    assert again.key == it.key and again.url == it.url


# ---------------------------------------------------------------- long lists: memory and speed
def _pieces(data, n):
    return iter([data[i:i + n] for i in range(0, len(data), n)])


@pytest.mark.parametrize("n", [1, 7, 64, 10 ** 6])
def test_list_is_read_while_it_downloads(n):
    rows = [{"name": "قناة ᴴᴰ \\ \"x\" ]", "id": i, "l": [1, {"a": None}]} for i in range(40)]
    for data in (json.dumps(rows), json.dumps(rows, ensure_ascii=False, indent=1), "\ufeff \n" + json.dumps(rows)):
        assert list(core.json_rows(_pieces(data.encode(), n))) == rows


def test_list_that_is_not_one():
    assert list(core.json_rows(_pieces(b"[]", 1))) == []
    assert list(core.json_rows(_pieces(b'{"user_info": {"auth": 0}}', 5))) == []
    assert list(core.json_rows(_pieces(b"null", 2))) == []
    for bad in (b'[{"a": 1}, {"a"', b"<html>", b"[1, 2"):
        with pytest.raises(ValueError):
            list(core.json_rows(_pieces(bad, 4)))


def test_playlist_lines_across_pieces():
    text = '#EXTM3U\r\n#EXTINF:-1 group-title="رياضة",قناة 1\r\nhttp://h/1.ts\n#EXTINF:-1,B\nhttp://h/movie/2.mkv'
    want = [(i.kind, i.name, i.cat, i.url) for i in core.parse_m3u(text)]
    for n in (1, 5, 1000):
        assert [(i.kind, i.name, i.cat, i.url) for i in core.parse_m3u(core.text_lines(_pieces(text.encode(), n)))] == want


def _client():
    return core.XtreamClient("http://host:80", "myuser", "mysecret")


def _items():
    c = _client()
    live = (f"{c.server}/live/myuser/mysecret/", ".ts")
    film = (f"{c.server}/movie/myuser/mysecret/", ".mkv")
    return {"live": [core.Item("live", n, live, cat, "http://img/a.png", str(i), i, extra={"archive": i == 2, "archive_days": 3 if i == 2 else 0, "epg": f"e{i}"})
                     for i, (n, cat) in enumerate([("beIN 1 HD", "AR"), ("beIN 1 FHD", "AR"), ("News", "AR"), ("MBC", "B")], 1)],
            "vod": [core.Item("vod", "Film", film, "C", "http://img/mysecret/p.jpg", "42", rating="7.1", year="2020"),
                    core.Item("vod", "فيلم", film, "C", "http://img/q.jpg", "43")],
            "series": [core.Item("series", "S", "", "D", "", "7", extra={"genre": "Drama"})]}


def test_shared_link_gives_the_same_item():
    a = _items()["vod"][0]
    b = core.Item("vod", "Film", "http://host:80/movie/myuser/mysecret/42.mkv", "C", id="42")
    assert a.url == b.url and a.key == b.key == core.url_key(b.url)


@pytest.mark.parametrize("kind", ["live", "vod", "series"])
def test_list_on_disk(kind, tmp_path):
    c, items, p = _client(), _items()[kind], str(tmp_path / "l.bin")
    core.save_list(p, kind, ["AR", "B", "C", "D"], items, (c.username, c.password))
    raw = gzip.open(p).read()
    assert b"myuser" not in raw and b"mysecret" not in raw
    order, back, _at = core.load_list(p, kind, c)
    show = lambda l: [(i.key, i.url, i.name, i.cat, i.num, i.rating, i.year, dict(i.extra)) for i in l]  # noqa: E731
    assert order == ["AR", "B", "C", "D"] and show(back) == show(items)
    assert core.load_list(p, "live" if kind != "live" else "vod", c) is None       # another list's file
    data = open(p, "rb").read()
    for bad in (data[:len(data) // 2], b"", b"junk", gzip.compress(b'{"v": 1}\n')):
        open(p, "wb").write(bad)
        assert core.load_list(p, kind, c) is None


def test_arrange_and_search():
    items = _items()["live"]
    old = items[0].key
    a = core.arrange("live", ["AR", "B"], items, (True, True, False), {}, {old}, set())
    assert [len(a.by_cat[c]) for c in ("AR", "B")] == [2, 1] and len(a.items) == 3
    group = a.items[0]
    assert a.new_favs == [group.key] and a.group_of[old] is group and a.index[group.key] is group
    assert a.sports == [group] and a.epg == a.items
    for q in ("bein", "n", "e", "mbc", "zzz", "1"):
        assert a.names.find(q) == [i for i in a.items if q in core.search_norm(i.name)]
    films = _items()["vod"]
    assert list(core.arrange("vod", ["C"], films, (1, 1, 0), {}, set(), {films[1].key}).index.values()) == [films[1]]


@pytest.mark.parametrize("u", ["http://127.0.0.1/a", "http://192.168.1.1/reset", "http://[::1]/a", "http://169.254.1.1/", "http://2130706433/",
                               "http://0x7f.1/", "http://localhost./", "http://10.0.0.1:8080/a", "http://router/", "http://tv.local/a",
                               "http://[::ffff:192.168.1.1]/", "http://x@192.168.1.1/", "http:///a", "http://0.0.0.0/"])
def test_pictures_cannot_reach_into_the_home(u, monkeypatch):
    monkeypatch.setattr(core, "provider_host", "")
    assert core.inside_home(u, look_up=False)


def test_pictures_from_outside_or_a_home_provider(monkeypatch):
    monkeypatch.setattr(core, "provider_host", "192.168.1.50")
    monkeypatch.setattr(core, "_home", {})
    assert not core.inside_home("http://192.168.1.50:8000/a.png") and core.inside_home("http://192.168.1.51/a.png")
    monkeypatch.setattr(core.socket, "getaddrinfo", lambda h, *a, **k: [(0, 0, 0, "", ({"evil.tv": "192.168.1.1"}.get(h, "8.8.8.8"), 80))])
    assert core.inside_home("http://evil.tv/a.png") and not core.inside_home("http://ok.tv/a.png")


def test_log_keeps_no_subscription(monkeypatch):
    monkeypatch.setattr(core, "_private", ())
    for t in ("http://h:80/live/USERX/PASSX/1.ts", "GET /live/USERX/PASSX/1.ts 404", "/player_api.php?username=USERX&password=PASSX",
              "{'username': 'USERX', 'password': 'PASSX'}", '{"password":"PASSX", "username":"USERX"}', "password: PASSX user=USERX"):
        assert "PASSX" not in core.clean_private(t) and "USERX" not in core.clean_private(t), t
    core.keep_private("my.host.tv", "USERX", "P@SSX", None, "ab")
    assert core.clean_private("cannot reach my.host.tv as USERX with P@SSX or P%40SSX") == "cannot reach … as … with … or …"
    assert core.clean_private("KeyError: 'name'\napp.py:12 login") == "KeyError: 'name'\napp.py:12 login"
