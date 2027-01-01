"""What the home page tells you about today: prayer times for your city (worked out on the computer, no
internet needed), the Hijri date, the day's big matches in the competitions you follow, and the scenes
of the Kingdom behind it all. Port of the TV app's Today.kt; no GUI here."""
import datetime
import functools
import math
import sys
import time
from collections import namedtuple

from iptv_core import team_key

# utc: hours ahead of UTC, or "cairo" (the one city here with summer time)
City = namedtuple("City", "key name lat lon utc fajr isha isha_minutes")
Prayer = namedtuple("Prayer", "name at")            # at: epoch seconds


def _sa(key, name, lat, lon):
    """Umm al-Qura (Saudi Arabia): Fajr 18.5 degrees, Isha 90 min after Maghrib (120 in Ramadan)."""
    return City(key, name, lat, lon, 3, 18.5, 0.0, 90)


CITIES = [
    _sa("riyadh", "الرياض", 24.7136, 46.6753), _sa("jeddah", "جدة", 21.4858, 39.1925),
    _sa("makkah", "مكة المكرمة", 21.4225, 39.8262), _sa("madinah", "المدينة المنورة", 24.4672, 39.6111),
    _sa("dammam", "الدمام", 26.4207, 50.0888), _sa("khobar", "الخبر", 26.2172, 50.1971),
    _sa("taif", "الطائف", 21.2703, 40.4158), _sa("abha", "أبها", 18.2164, 42.5053),
    _sa("tabuk", "تبوك", 28.3998, 36.5715), _sa("buraidah", "بريدة", 26.3260, 43.9750),
    _sa("hail", "حائل", 27.5114, 41.7208), _sa("jazan", "جازان", 16.8892, 42.5511),
    _sa("najran", "نجران", 17.5656, 44.2289), _sa("hofuf", "الأحساء", 25.3833, 49.5833),
    _sa("sakaka", "سكاكا", 29.9697, 40.2064), _sa("yanbu", "ينبع", 24.0895, 38.0618),
    _sa("baha", "الباحة", 20.0129, 41.4677), _sa("arar", "عرعر", 30.9753, 41.0381),
    _sa("khamis", "خميس مشيط", 18.3000, 42.7333), _sa("unaizah", "عنيزة", 26.0844, 43.9935),
    _sa("rass", "الرس", 25.8694, 43.4973), _sa("jubail", "الجبيل", 27.0174, 49.6225),
    _sa("qatif", "القطيف", 26.5196, 50.0115), _sa("dhahran", "الظهران", 26.2361, 50.0393),
    _sa("hafar", "حفر الباطن", 28.4328, 45.9708), _sa("kharj", "الخرج", 24.1556, 47.3120),
    _sa("majmaah", "المجمعة", 25.9039, 45.3460), _sa("zulfi", "الزلفي", 26.2994, 44.8154),
    _sa("dawadmi", "الدوادمي", 24.5077, 44.3924), _sa("wadi", "وادي الدواسر", 20.4667, 44.7833),
    _sa("qurayyat", "القريات", 31.3317, 37.3428), _sa("turaif", "طريف", 31.6725, 38.6637),
    _sa("rafha", "رفحاء", 29.6202, 43.4948), _sa("bisha", "بيشة", 20.0005, 42.6052),
    _sa("rabigh", "رابغ", 22.7986, 39.0349), _sa("qunfudhah", "القنفذة", 19.1264, 41.0789),
    _sa("sabya", "صبيا", 17.1495, 42.6254), _sa("sharurah", "شرورة", 17.4667, 47.1167),
    _sa("alula", "العلا", 26.6085, 37.9232), _sa("wajh", "الوجه", 26.2455, 36.4525),
    _sa("aflaj", "الأفلاج", 22.2833, 46.7333),
    City("kuwait", "الكويت", 29.3759, 47.9774, 3, 18.0, 17.5, 0),
    City("doha", "الدوحة", 25.2854, 51.5310, 3, 18.0, 0.0, 90),
    City("dubai", "دبي", 25.2048, 55.2708, 4, 18.2, 18.2, 0),
    City("abudhabi", "أبوظبي", 24.4539, 54.3773, 4, 18.2, 18.2, 0),
    City("manama", "المنامة", 26.2285, 50.5860, 3, 18.5, 0.0, 90),
    City("muscat", "مسقط", 23.5880, 58.3829, 4, 18.0, 18.0, 0),
    City("cairo", "القاهرة", 30.0444, 31.2357, "cairo", 19.5, 17.5, 0),
]


def city(key):
    return next((c for c in CITIES if c.key == key), CITIES[0])


def utc_offset(c, day):
    """Hours ahead of UTC at noon of `day` (a date)."""
    if c.utc != "cairo":
        return c.utc

    def last(month, weekday):
        d = datetime.date(day.year, month + 1, 1) - datetime.timedelta(days=1)
        return d - datetime.timedelta(days=(d.weekday() - weekday) % 7)
    return 3 if last(4, 4) <= day <= last(10, 3) else 2     # last Friday of April to last Thursday of October


def local_date(c, now=None):
    """The date in the city, whatever the computer's own clock is set to."""
    now = time.time() if now is None else now
    utc = datetime.datetime.fromtimestamp(now, datetime.timezone.utc)
    return (utc + datetime.timedelta(hours=utc_offset(c, utc.date()))).date()


def city_hhmm(c, at):
    d = datetime.datetime.fromtimestamp(at, datetime.timezone.utc)
    return (d + datetime.timedelta(hours=utc_offset(c, d.date()))).strftime("%H:%M")


# ------------------------------------------------------------------ prayer times (the PrayTimes.org method)
def _sin(d): return math.sin(math.radians(d))      # noqa: E704
def _cos(d): return math.cos(math.radians(d))      # noqa: E704
def _tan(d): return math.tan(math.radians(d))      # noqa: E704


def _sun(jd):
    """The sun's declination and the equation of time at a Julian day."""
    d = jd - 2451545.0
    g = (357.529 + 0.98560028 * d) % 360
    q = (280.459 + 0.98564736 * d) % 360
    lng = (q + 1.915 * _sin(g) + 0.020 * _sin(2 * g)) % 360
    e = 23.439 - 0.00000036 * d
    ra = (math.degrees(math.atan2(_cos(e) * _sin(lng), _cos(lng))) / 15) % 24
    return math.degrees(math.asin(_sin(e) * _sin(lng))), q / 15 - ra


def prayers(c, day=None, ramadan=None):
    """The day's prayers in the city: Fajr, sunrise, Dhuhr, Asr (standard), Maghrib, Isha."""
    day = day or local_date(c)
    if ramadan is None:
        h = hijri(day)
        ramadan = bool(h and h[1] == 9)
    jd = day.toordinal() + 1721424.5 - c.lon / 360

    def noon(t):
        return (12 - _sun(jd + t)[1]) % 24

    def angle(a, t, before=False):
        decl = _sun(jd + t)[0]
        x = (-_sin(a) - _sin(decl) * _sin(c.lat)) / (_cos(decl) * _cos(c.lat))
        x = math.degrees(math.acos(max(-1.0, min(1.0, x)))) / 15
        return noon(t) + (-x if before else x)

    decl = _sun(jd + 13 / 24)[0]
    asr = angle(-math.degrees(math.atan(1 / (1 + _tan(abs(c.lat - decl))))), 13 / 24)
    maghrib = angle(0.833, 18 / 24)
    isha = maghrib + (c.isha_minutes + (30 if ramadan else 0)) / 60 if c.isha_minutes else angle(c.isha, 18 / 24)
    utc_midnight = (day - datetime.date(1970, 1, 1)).days * 86400

    def at(h, plus=0):
        return int(utc_midnight + (h - c.lon / 15) * 3600) + plus * 60
    return [Prayer("الفجر", at(angle(c.fajr, 5 / 24, True))), Prayer("الشروق", at(angle(0.833, 6 / 24, True))),
            Prayer("الظهر", at(noon(0.5), 1)), Prayer("العصر", at(asr)),
            Prayer("المغرب", at(maghrib, 1)), Prayer("العشاء", at(isha))]


def next_prayer(c, now=None):
    """The next prayer (sunrise is not one), possibly tomorrow's Fajr."""
    now = time.time() if now is None else now
    day = local_date(c, now)
    for p in prayers(c, day):
        if p.name != "الشروق" and p.at > now:
            return p
    return prayers(c, day + datetime.timedelta(days=1))[0]


# ------------------------------------------------------------------ the date
@functools.lru_cache(maxsize=64)
def hijri(day):
    """(day, month 1-12, year) in the Umm al-Qura calendar, from Windows itself; None elsewhere."""
    if not sys.platform.startswith("win"):
        return None
    try:
        import ctypes
        from ctypes import wintypes

        class SystemTime(ctypes.Structure):
            _fields_ = [(n, wintypes.WORD) for n in ("y", "m", "dow", "d", "h", "mi", "s", "ms")]
        st = SystemTime(day.year, day.month, 0, day.day, 12, 0, 0, 0)
        buf = ctypes.create_unicode_buffer(40)
        # ar-SA's own calendar is Umm al-Qura, written dd/MM/yy; the flag leaves out what the user changed in
        # Windows (many choose the Gregorian one there), and allows no format of our own beside it
        if not ctypes.windll.kernel32.GetDateFormatEx("ar-SA", ctypes.c_uint32(0x80000000), ctypes.byref(st), None, buf, 40, None):
            return None
        d, m, y = (int("".join(ch for ch in x if ch.isdigit())) for x in buf.value.split("/"))
        y += 1400 if y < 100 else 0
        return (d, m, y) if 1300 < y < 1600 and 1 <= m <= 12 else None
    except (OSError, ValueError, AttributeError):
        return None


_DAYS = ["الاثنين", "الثلاثاء", "الأربعاء", "الخميس", "الجمعة", "السبت", "الأحد"]
_MONTHS = ["يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو", "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"]
_HIJRI = ["محرم", "صفر", "ربيع الأول", "ربيع الآخر", "جمادى الأولى", "جمادى الآخرة", "رجب", "شعبان", "رمضان", "شوال",
          "ذو القعدة", "ذو الحجة"]


def date_line(day=None):
    """«الأربعاء 31 ديسمبر  ·  11 رجب 1448» (Western digits, as everywhere in the app)."""
    day = day or datetime.date.today()
    g = f"{_DAYS[day.weekday()]} {day.day} {_MONTHS[day.month - 1]}"
    h = hijri(day)
    return f"{g}   ·   {h[0]} {_HIJRI[h[1] - 1]} {h[2]}" if h else g


def greeting(hour=None):
    hour = datetime.datetime.now().hour if hour is None else hour
    return "صباح الخير" if 4 <= hour <= 11 else "مساء الخير"


# ------------------------------------------------------------------ competitions you follow
# key, name, the league keys (leagues.py) it covers
PICKS = [
    ("sa", "السعودية: دوري روشن وكأس الملك", ("sa", "sa_cup",)),
    ("europe", "البطولات الأوروبية: الأبطال والدوري الأوروبي", ("ucl", "uel",)),
    ("eng", "إنجلترا", ("epl",)),
    ("esp", "إسبانيا", ("laliga",)),
    ("ita", "إيطاليا", ("seriea",)),
    ("ger", "ألمانيا", ("bund",)),
    ("fra", "فرنسا", ("ligue1",)),
    ("intl", "المنتخبات والبطولات الدولية", ("intl",)),
    ("asia", "آسيا: دوري أبطال آسيا", ("afc",)),
    ("africa", "أفريقيا: دوري أبطال أفريقيا", ("caf",)),
    ("qa", "قطر", ("qa",)),
    ("ae", "الإمارات", ("ae",)),
    ("eg", "مصر", ("eg",)),
]
DEFAULT_PICKS = ["sa", "europe", "eng", "esp", "ita", "ger", "fra", "intl", "asia", "africa"]

# Saudi first, then Europe, then the rest of what you follow
_RANK = ["sa", "sa_cup", "ucl", "epl", "laliga", "seriea", "bund", "ligue1", "uel", "intl", "afc", "caf", "qa", "ae", "eg"]


def big_matches(games, chosen, now=None, limit=10):
    """The games (MainWindow.todays_games) of the chosen competitions in the coming 30 hours, in the order
    above; in each, what is on now and then by time."""
    now = time.time() if now is None else now
    keys = {k for key, _n, ks in PICKS if key in chosen for k in ks}
    best = {}
    for g in games:
        if g.get("real") is False:
            continue                       # only the guide says so, and it writes repeats as matches
        if g["league"].key in keys and g["rows"] and g["start"] < now + 30 * 3600:
            # channels show a match again through the night: the real one is on the most channels, else the first
            k = tuple(sorted((team_key(g["a"]), team_key(g["b"]))))
            if k not in best or (-len(g["rows"]), g["start"]) < (-len(best[k]["rows"]), best[k]["start"]):
                best[k] = g
    out = list(best.values())
    out.sort(key=lambda g: (_RANK.index(g["league"].key) // 2 if g["league"].key in _RANK else 99, g["start"] > now, g["start"]))
    return out[:limit]


# ------------------------------------------------------------------ the scenes: file, place, sight
SCENES = [
    ("jeddah.jpg", "جدة", "نافورة الملك فهد"),
    ("makkah.jpg", "مكة المكرمة", "المسجد الحرام"),
    ("madinah.jpg", "المدينة المنورة", "المسجد النبوي"),
    ("riyadh.jpg", "الرياض", "برج المملكة"),
    ("albalad.jpg", "جدة التاريخية", "رواشين البلد"),
    ("alula.jpg", "العُلا", "قصر الفريد في الحِجر"),
    ("asir.jpg", "عسير", "قرية رجال ألمع"),
    ("redsea.jpg", "البحر الأحمر", "الشعاب المرجانية"),
]
