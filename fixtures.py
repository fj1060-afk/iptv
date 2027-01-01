"""The real kick-off times and what is being played now, from a public scores table (ESPN's).

The provider's guide cannot tell: it writes a match's repeats as if they were the match, often an hour
off. The only thing sent is the day asked for; nothing about the user or the subscription."""
import datetime
import functools
import re
import time

import leagues
from iptv_core import _json, team_key

URL = "https://site.api.espn.com/apis/site/v2/sports/%s/scoreboard?dates=%s&limit=900"
SPORTS = ("soccer/all", "basketball/nba")

# the table's league numbers -> our leagues; any other number is «مباريات أخرى»
_LEAGUE = {"21231": "sa", "22057": "sa_cup", "775": "ucl", "776": "uel", "20296": "uel", "700": "epl", "740": "laliga",
           "730": "seriea", "720": "bund", "710": "ligue1", "3902": "afc", "2391": "caf", "3908": "intl", "20219": "intl",
           "2395": "intl", "789": "intl", "606": "intl", "781": "intl", "3922": "intl"}

# other names for teams, one line each (the leagues' own lists are added below)
_ALSO = """الأهلي|الأهلي السعودي|al ahli|ahli
الأهلي|الأهلي المصري|al ahly|ahly
نيوم|neom|neom sc
أبها|abha
الدرعية|diriyah|al diriyah
الفيصلي|faisaly|al faisaly
الهلال|hilal riyadh
paris saint-germain|باريس سان جيرمان|باريس|psg|paris sg
bayern munich|bayern münchen|bayern monachium|bayern m
ac milan|ميلان|milan|mediolan
internazionale|inter milan|inter mediolan|inter|إنتر|إنتر ميلان
tottenham hotspur|tottenham|spurs|توتنهام
wolverhampton wanderers|wolves|وولفز
brighton & hove albion|brighton|برايتون
afc bournemouth|bournemouth|بورنموث
nottingham forest|nottm forest|نوتنغهام
newcastle united|newcastle|نيوكاسل
leeds united|leeds|ليدز|ليدز يونايتد
coventry city|coventry|كوفنتري
hull city|hull|هال سيتي
atletico madrid|atl madrid|atletico|أتلتيكو مدريد|أتليتكو مدريد
athletic club|athletic bilbao|أتلتيك بلباو
real betis|betis|ريال بيتيس
as roma|roma|روما
borussia dortmund|dortmund|بوروسيا دورتموند|دورتموند
borussia monchengladbach|gladbach|m'gladbach|غلادباخ
bayer leverkusen|leverkusen|باير ليفركوزن
rb leipzig|leipzig|لايبزيغ
olympique marseille|marseille|om|مارسيليا
olympique lyonnais|lyon|ol|ليون
stade rennais|rennes|رين
sheffield united|sheffield utd
saudi arabia|السعودية
united arab emirates|uae|الإمارات
qatar|قطر
kuwait|الكويت
bahrain|البحرين
oman|عمان
iraq|العراق
jordan|الأردن
yemen|اليمن
syria|سوريا
lebanon|لبنان
palestine|فلسطين
egypt|مصر
morocco|المغرب
algeria|الجزائر
tunisia|تونس
libya|ليبيا
sudan|السودان
iran|إيران
japan|اليابان
south korea|korea republic|كوريا الجنوبية
australia|أستراليا
uzbekistan|أوزبكستان
china|الصين
senegal|السنغال
nigeria|نيجيريا
cameroon|الكاميرون
ghana|غانا
ivory coast|cote d'ivoire|ساحل العاج|كوت ديفوار
mali|مالي
south africa|جنوب أفريقيا
england|إنجلترا
france|فرنسا
spain|إسبانيا
germany|ألمانيا
italy|إيطاليا
portugal|البرتغال
netherlands|هولندا
belgium|بلجيكا
croatia|كرواتيا
turkey|turkiye|تركيا
argentina|الأرجنتين
brazil|البرازيل
uruguay|الأوروغواي
colombia|كولومبيا
mexico|المكسيك
united states|usa|الولايات المتحدة|أمريكا"""

_YOUTH = re.compile(r"\bu-?\s?\d\d\b|\bwom[ea]n|\bladies\b|\byouth\b|\bfemen|\bfémin|سيدات|للسيدات|نسائي|شباب تحت|تحت \d\d|ناشئ|\(w\)|\bii\b", re.I)


def _alias():
    """Every way a team is written -> the numbers of the teams it can be."""
    groups = [line.split("|") for line in _ALSO.splitlines()]
    for row in leagues._LEAGUES:                   # "عربي|english|english|عربي ثاني|…": a new team at each Arabic name
        cur = []
        for n in row[5].split("|") if row[5] else ():
            arabic = not n.isascii() and re.search(r"[\u0600-\u06ff]", n)
            if arabic and cur and any(x.isascii() for x in cur):
                groups.append(cur)
                cur = []
            cur.append(n)
        if cur:
            groups.append(cur)
    out = {}
    for i, g in enumerate(groups):
        for n in g:
            out.setdefault(team_key(n), set()).add(i)
    return out


_ALIAS = _alias()


@functools.lru_cache(maxsize=8192)
def _forms(name):
    k = team_key(name)
    return k, frozenset(_ALIAS.get(k, ())), frozenset(k.split())


@functools.lru_cache(maxsize=32768)
def same_team(a, b):
    """Two ways of writing one team. Called for both sides of a match at once, so a loose half is safe."""
    ka, ia, wa = _forms(a)
    kb, ib, wb = _forms(b)
    if ka == kb or ia & ib:
        return True
    if ia and ib:
        return False                               # both known, and different
    small, big = sorted((wa, wb), key=len)
    return bool(small) and small <= big and max(map(len, small)) >= 4


def _day(t):
    """The table's days are New York's."""
    return (datetime.datetime.fromtimestamp(t, datetime.timezone.utc) - datetime.timedelta(hours=5)).date()


def days_for(start, end):
    a, b = _day(start), _day(end)
    return [a + datetime.timedelta(days=i) for i in range((b - a).days + 1)]


def parse(data):
    """[{id, home: [names], away: [names], start, state: pre|in|post, clock, score, league}]"""
    out = []
    for e in (data or {}).get("events") or ():
        try:
            comp = e["competitions"][0]
            sides = {c["homeAway"]: c for c in comp["competitors"]}
            names = []
            for s in ("home", "away"):
                t = sides[s]["team"]
                names.append(tuple(dict.fromkeys(str(t[k])[:60] for k in ("displayName", "shortDisplayName", "location") if t.get(k))))
            st = e.get("status") or comp["status"]
            kind = st["type"]
            start = int(datetime.datetime.fromisoformat(e["date"].replace("Z", "+00:00")).timestamp())
            lid = re.search(r"~l:(\d+)", e.get("uid") or "")
            state = kind.get("state")
            if kind.get("name") in ("STATUS_POSTPONED", "STATUS_CANCELED", "STATUS_ABANDONED"):
                state = "off"
            if not all(names) or state not in ("pre", "in", "post", "off"):
                continue
            out.append({"id": str(e["id"])[:20], "home": names[0], "away": names[1], "start": start, "state": state,
                        "clock": "بين الشوطين" if kind.get("name") == "STATUS_HALFTIME" else str(st.get("displayClock") or "")[:8],
                        "score": tuple(str(sides[s].get("score") or "0")[:3] for s in ("home", "away")),
                        "league": _LEAGUE.get(lid.group(1) if lid else "", "other"), "soccer": str(e.get("uid")).startswith("s:600")})
        except (KeyError, IndexError, TypeError, ValueError, AttributeError):
            continue                               # one odd row is not the whole table
    return out


def fetch(days):
    """The matches of these days. Football must answer; the other sport is a bonus."""
    out = {}
    for sport in SPORTS:
        for d in days:
            try:
                for f in parse(_json(URL % (sport, d.strftime("%Y%m%d")), 15)):
                    out[f["id"]] = f
            except Exception:  # noqa: BLE001
                if sport == SPORTS[0]:
                    raise
    return list(out.values())


BEFORE, AFTER = 150 * 60, 100 * 60     # a slot starting this near kick-off is the match: its repeat cannot start before it ends


class Table:
    """The fixtures and when they were asked for; finds a match by its two teams."""

    def __init__(self, rows, asked):
        self.rows, self.asked = rows, asked
        self._at, self._known = {}, {}
        for i, f in enumerate(rows):
            for n in f["home"] + f["away"]:
                _k, ids, words = _forms(n)
                for x in (*ids, *words):
                    self._at.setdefault(x, set()).add(i)

    def _near(self, name):
        _k, ids, words = _forms(name)
        return set().union(*(self._at.get(x, ()) for x in (*ids, *words)))

    def find(self, a, b, title=""):
        """The matches between these two, as [(fixture, turned)]; turned: the guide writes the guest first."""
        if _YOUTH.search(title) or _YOUTH.search(a) or _YOUTH.search(b):
            return ()
        k = (a, b)
        out = self._known.get(k)
        if out is None:
            out = []
            for i in sorted(self._near(a) & self._near(b)):
                f = self.rows[i]
                for turned, (x, y) in enumerate(((a, b), (b, a))):
                    if any(same_team(x, n) for n in f["home"]) and any(same_team(y, n) for n in f["away"]):
                        out.append((f, bool(turned)))
                        break
            self._known[k] = out
        return out

    def with_new(self, rows, asked):
        """This table with some of its matches asked for again."""
        both = {f["id"]: f for f in self.rows}
        both.update((f["id"], f) for f in rows)
        return Table(list(both.values()), asked)

    def busy(self, now):
        """Something is being played or about to start: worth asking every minute."""
        return [f for f in self.rows if f["state"] == "in" or (f["state"] == "pre" and f["start"] - 600 < now < f["start"] + 3 * 3600)]


_COVERED = {"sa", "epl", "laliga", "seriea", "bund", "ligue1"}


def surely_repeat(a, b):
    """Two teams of one league the table covers, and the table has no such match: an old one."""
    la, lb = ({lg.key for lg in leagues._team_leagues(x)} for x in (a, b))
    return bool(la & lb & _COVERED)


def airing(found, start):
    """Which of `find`'s matches a slot starting at `start` carries; None when it is a repeat."""
    near = [x for x in found if x[0]["state"] != "off" and -BEFORE <= start - x[0]["start"] <= AFTER]
    return min(near, key=lambda x: abs(start - x[0]["start"])) if near else None


def is_live(f, asked, now=None):
    """Being played now. An answer that got old (no internet) is not taken for more than it says."""
    now = time.time() if now is None else now
    if f["state"] == "in":
        return now - asked < 900 or now < f["start"] + 115 * 60
    return f["state"] == "pre" and now - asked > 300 and f["start"] <= now < f["start"] + 115 * 60


def is_over(f, asked, now=None):
    now = time.time() if now is None else now
    return f["state"] in ("post", "off") or (now - asked > 900 and now >= f["start"] + 130 * 60)


