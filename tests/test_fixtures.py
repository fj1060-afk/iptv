"""Real kick-off times over the guide's: repeats, an hour off, live, and the channels to pick from."""
import json
import os
import subprocess
import sys
import time

import pytest

import fixtures as F

T0 = 1798830000


def event(i, home, away, start, state="pre", name="STATUS_SCHEDULED", clock="0'", score=("0", "0"), league="21231"):
    iso = time.strftime("%Y-%m-%dT%H:%MZ", time.gmtime(start))
    side = lambda w, n, s: {"homeAway": w, "score": s, "team": {"displayName": n, "shortDisplayName": n, "location": n}}  # noqa: E731
    return {"id": str(i), "uid": f"s:600~l:{league}~e:{i}", "date": iso, "status": {"displayClock": clock, "type": {"state": state, "name": name}},
            "competitions": [{"competitors": [side("home", home, score[0]), side("away", away, score[1])]}]}


def table(*ev, asked=T0):
    return F.Table(F.parse({"events": list(ev)}), asked)


def test_arabic_and_english_names_meet():
    t = table(event(1, "Al Nassr", "Al Hilal", T0), event(2, "Manchester United", "AFC Bournemouth", T0, league="700"))
    for a, b in (("النصر", "الهلال"), ("Al-Nassr", "Al-Hilal SC"), ("Nassr", "Hilal")):
        (f, turned), = t.find(a, b)
        assert f["id"] == "1" and not turned
    assert t.find("الهلال", "النصر")[0][1] is True
    assert t.find("Bournemouth", "Man Utd")[0][0]["id"] == "2"
    assert not t.find("Manchester City", "Bournemouth")
    assert not t.find("Al Nassr", "Al Hilal", "Al Nassr vs Al Hilal U21")
    assert t.rows[0]["league"] == "sa" and t.rows[1]["league"] == "epl"


def test_guide_an_hour_late_is_the_match_and_later_is_a_repeat():
    t = table(event(1, "Al Nassr", "Al Hilal", T0))
    found = t.find("Al Nassr", "Al Hilal")
    assert F.airing(found, T0 + 3600)[0]["start"] == T0
    assert F.airing(found, T0 - 1800)
    assert F.airing(found, T0 + 5 * 3600) is None
    assert F.surely_repeat("Arsenal", "Fulham") and not F.surely_repeat("Arsenal", "Al Hilal")


def test_live_only_while_it_is_played():
    t = table(event(1, "A Team", "B Team", T0, "in", "STATUS_FIRST_HALF", "63'", ("1", "2")), event(2, "C Team", "D Team", T0, "post", "STATUS_FULL_TIME"),
              event(3, "E Team", "F Team", T0, "post", "STATUS_POSTPONED"), event(4, "G Team", "H Team", T0))
    a, b, c, d = t.rows
    assert F.is_live(a, T0 + 60, T0 + 90) and a["clock"] == "63'" and a["score"] == ("1", "2")
    assert not F.is_live(b, T0, T0 + 60) and F.is_over(b, T0, T0 + 60)
    assert c["state"] == "off" and F.is_over(c, T0, T0)
    assert not F.is_live(d, T0 + 50, T0 + 60)            # the table says it has not begun
    assert F.is_live(d, T0 - 3600, T0 + 60)              # no internet since: by its time
    assert F.is_over(a, T0, T0 + 4 * 3600)


def test_a_broken_answer_is_no_matches():
    assert F.parse(None) == F.parse({}) == F.parse({"events": [{}, {"id": 1}, None and {} or {"competitions": []}]}) == []


def test_only_the_day_is_sent(monkeypatch):
    asked = []
    monkeypatch.setattr(F, "_json", lambda url, timeout: asked.append(url) or {"events": []})
    F.fetch(F.days_for(T0, T0 + 86400))
    assert asked and all(u.startswith("https://site.api.espn.com/apis/site/v2/sports/") and u.split("?")[1].startswith("dates=2026") or "dates=2027" in u for u in asked)
    assert all(set(x.split("=")[0] for x in u.split("?")[1].split("&")) == {"dates", "limit"} for u in asked)


SCRIPT = r"""
import json, sys, time
import app as A, fixtures as F
from PySide6.QtCore import QEventLoop, Qt, QTimer
def wait(ms):
    l = QEventLoop(); QTimer.singleShot(ms, l.quit); l.exec()
q = A.QApplication([]); q.setLayoutDirection(Qt.RightToLeft); q.setStyle("Fusion"); A.apply_scale(q, 1.15)
w = A.MainWindow(); w.client_kind = lambda: "xtream"; w.refresh_sports = w.refresh_fixtures = lambda *a, **k: None
w._fx_timer.stop(); w.resize(1360, 820); w.root.setCurrentWidget(w.shell); w.show()
I = lambda n, e, **k: A.core.Item("live", n, "http://127.0.0.1/%s.ts" % n.replace(" ", ""), "AR SPORT", extra={"epg": e})
its = [I("beIN 1", "b1"), I("beIN 1 backup", "b1"), I("SSC 1", "s1"), I("News", "n")]
w.live.items = its; now = time.time(); ko = int(now) - 1800; T = "Al Nassr vs Al Hilal"; O = "Arsenal vs Fulham"; B = "Volley Town vs Ball City"
w.sport_map = {"b1": its[0], "s1": its[2]}
w.sport_guide = {"b1": [(ko + 3600, ko + 10800, T), (ko + 9 * 3600, ko + 11 * 3600, T)], "s1": [(ko, ko + 7200, T), (ko, ko + 7200, O), (ko, ko + 7200, B)]}
w.sport_games = {t: A.core.match_parts(t) for t in (T, O, B)}; w.sport_at = now
out = {"before": [[g["a"], g["live"], g["real"]] for g in w.todays_games()]}
w.reminders = {"b1|%d" % (ko + 3600): {"ch": its[0].key, "title": T, "start": ko + 3600, "stop": ko + 10800, "auto": False}}
def tab(clock, score):
    f = {"id": "1", "home": ("Al Nassr",), "away": ("Al Hilal",), "start": ko, "state": "in", "clock": clock, "score": score, "league": "sa", "soccer": True}
    w.fixtures = F.Table([f], time.time()); w._games_cache = (None,)
tab("30'", ("1", "0")); gs = w.todays_games(); w._move_reminders()
out["after"] = [[g["a"], g["live"], g["real"], g["start"] - ko, len(g["rows"])] for g in gs]
out["reminder"] = [v["start"] - ko for v in w.reminders.values()]
w.pages.setCurrentWidget(w.follow); w.follow.show_results(); wait(300)
row = w.follow._game_rows["1"]; out["row"] = row.teams._full if hasattr(row.teams, "_full") else row.teams.text()
w.follow.pick_game(gs[0]); wait(100); c = w.follow.channels
out["panel"] = [c.isVisible(), c.list.count() - 1, w.follow.lists.isVisible()]
played = []; w.watch = lambda it: played.append(it.name); c.list.itemAt(0).widget().click(); out["played"] = played
tab("31'", ("2", "0")); w.follow.live_changed(); out["same row"] = w.follow._game_rows["1"] is row; out["score"] = A.game_score(row.game)
w.fixtures.rows[0]["state"] = "post"; w._games_cache = (None,); w.follow.live_changed(); wait(150)
out["ended"] = [w.follow.picked, [g["a"] for g in w.todays_games()]]
print("OUT" + json.dumps(out)); sys.stdout.flush()
import os; os._exit(0)
"""


def test_the_page(tmp_path):
    pytest.importorskip("PySide6")
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    r = subprocess.run([sys.executable, "-B", "-c", SCRIPT], cwd=root, capture_output=True, text=True, encoding="utf-8", timeout=60,
                       env=dict(os.environ, APPDATA=str(tmp_path), QT_QPA_PLATFORM="offscreen", PYTHONPATH=root, PYTHONIOENCODING="utf-8"))
    line = next((x for x in r.stdout.splitlines() if x.startswith("OUT")), None)
    assert line, r.stderr[-2000:]
    o = json.loads(line[3:])
    assert all(real is None for _a, _l, real in o["before"])
    assert o["after"] == [["Al Nassr", True, True, 0, 2], ["Volley Town", True, False, 0, 1]], o      # the repeat and the old match are gone
    assert o["reminder"] == [0]
    assert "1 - 0" in o["row"] and "30'" in o["row"]
    assert o["panel"] == [True, 3, False] and len(o["played"]) == 1
    assert o["same row"] and o["score"] == "2 - 0"
    assert o["ended"] == [None, ["Volley Town"]]
