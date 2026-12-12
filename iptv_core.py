"""Pure logic: Xtream Codes API, M3U parsing, settings. No GUI here."""
import base64
import json
import os
import re
import urllib.parse
import urllib.request

USER_AGENT = "VLC/3.0.21 LibVLC/3.0.21"
UNCATEGORIZED = "بدون تصنيف"
_ATTR_RE = re.compile(r'([\w-]+)="([^"]*)"')


class Item:
    """A channel, movie, series or episode."""
    __slots__ = ("kind", "id", "name", "url", "cat", "logo", "num", "rating", "year", "extra")

    def __init__(self, kind, name, url="", cat="", logo="", id=None, num=0, rating="", year="", extra=None):
        self.kind = kind            # live | vod | series | episode
        self.id = id
        self.name = (name or "").strip() or url
        self.url = url.strip()
        self.cat = (cat or "").strip() or UNCATEGORIZED
        self.logo = logo or ""
        self.num = num
        self.rating = rating or ""
        self.year = year or ""
        self.extra = extra or {}

    @property
    def key(self):
        return self.url or f"{self.kind}:{self.id}"

    def __repr__(self):
        return f"Item({self.kind}, {self.name!r}, {self.cat!r})"


def _fetch(url, timeout=30):
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read()


def _json(url, timeout=60):
    data = _fetch(url, timeout)
    try:
        return json.loads(data.decode("utf-8", errors="replace") or "null")
    except ValueError:
        raise ValueError("السيرفر رجّع رد غير مفهوم") from None


def _b64(s):
    if not s:
        return ""
    try:
        return base64.b64decode(s).decode("utf-8", errors="replace")
    except Exception:  # noqa: BLE001 - some servers send plain text
        return s


def _rating(v):
    try:
        f = float(v)
        return f"{f:.1f}" if f > 0 else ""
    except (TypeError, ValueError):
        return ""


def _int(s):
    try:
        return int(s)
    except (TypeError, ValueError):
        return 10 ** 6


# ---------------------------------------------------------------- Xtream
class XtreamClient:
    kind = "xtream"

    def __init__(self, server, username, password):
        server = server.strip().rstrip("/")
        if not re.match(r"^https?://", server, re.I):
            server = "http://" + server
        self.server = server
        self.username = username
        self.password = password
        self._q = urllib.parse.urlencode({"username": username, "password": password})
        self._u = urllib.parse.quote(username, safe="")
        self._p = urllib.parse.quote(password, safe="")

    def _api(self, timeout=60, **params):
        url = f"{self.server}/player_api.php?{self._q}"
        if params:
            url += "&" + urllib.parse.urlencode(params)
        return _json(url, timeout)

    def auth(self):
        info = self._api(timeout=30)
        if not isinstance(info, dict) or str(info.get("user_info", {}).get("auth", "0")) != "1":
            raise ValueError("بيانات الدخول غير صحيحة أو الاشتراك منتهي")
        return info

    def _cats(self, action):
        cats = self._api(action=action) or []
        return [(str(c.get("category_id")), c.get("category_name", "")) for c in cats if isinstance(c, dict)]

    def section(self, kind):
        """Return (category names in order, items) for live / vod / series."""
        actions = {
            "live": ("get_live_categories", "get_live_streams"),
            "vod": ("get_vod_categories", "get_vod_streams"),
            "series": ("get_series_categories", "get_series"),
        }
        cat_action, list_action = actions[kind]
        cats = self._cats(cat_action)
        names = dict(cats)
        rows = self._api(timeout=120, action=list_action) or []
        items = []
        for i, s in enumerate(rows):
            if not isinstance(s, dict):
                continue
            cat = names.get(str(s.get("category_id")), "")
            if kind == "live":
                sid = s.get("stream_id")
                if sid is None:
                    continue
                archive = str(s.get("tv_archive") or "0") == "1"
                items.append(Item("live", s.get("name"), f"{self.server}/live/{self._u}/{self._p}/{sid}.ts",
                                  cat, s.get("stream_icon"), sid, s.get("num") or i + 1,
                                  extra={"archive": archive, "archive_days": _int(s.get("tv_archive_duration"))
                                         if archive else 0}))
            elif kind == "vod":
                sid = s.get("stream_id")
                if sid is None:
                    continue
                ext = s.get("container_extension") or "mp4"
                items.append(Item("vod", s.get("name"), f"{self.server}/movie/{self._u}/{self._p}/{sid}.{ext}",
                                  cat, s.get("stream_icon"), sid, rating=_rating(s.get("rating")),
                                  year=str(s.get("year") or "")))
            else:
                sid = s.get("series_id")
                if sid is None:
                    continue
                year = (s.get("releaseDate") or s.get("release_date") or "")[:4]
                items.append(Item("series", s.get("name"), "", cat, s.get("cover"), sid,
                                  rating=_rating(s.get("rating")), year=year,
                                  extra={"plot": s.get("plot", ""), "genre": s.get("genre", "")}))
        order = [n for _, n in cats]
        return order, items

    @staticmethod
    def _backdrop(info):
        bd = info.get("backdrop_path") or []
        if isinstance(bd, list):
            return bd[0] if bd else ""
        return bd if isinstance(bd, str) else ""

    def vod_info(self, item):
        d = self._api(action="get_vod_info", vod_id=item.id) or {}
        info = d.get("info") or {}
        if not isinstance(info, dict):
            info = {}
        return {
            "plot": info.get("plot") or info.get("description") or "",
            "genre": info.get("genre") or "",
            "cast": info.get("cast") or info.get("actors") or "",
            "director": info.get("director") or "",
            "duration": info.get("duration") or "",
            "year": (info.get("releasedate") or info.get("release_date") or item.year or "")[:4],
            "rating": _rating(info.get("rating")) or item.rating,
            "poster": info.get("movie_image") or info.get("cover_big") or item.logo,
            "backdrop": self._backdrop(info),
        }

    def series_info(self, item):
        d = self._api(action="get_series_info", series_id=item.id) or {}
        info = d.get("info") or {}
        if not isinstance(info, dict):
            info = {}
        eps = d.get("episodes") or {}
        if isinstance(eps, list):  # some servers send a list of seasons
            eps = {str(i + 1): s for i, s in enumerate(eps)}
        seasons = {}
        for season, lst in eps.items():
            out = []
            for e in lst or []:
                if not isinstance(e, dict) or e.get("id") is None:
                    continue
                eid = e["id"]
                ext = e.get("container_extension") or "mp4"
                ei = e.get("info") or {}
                if not isinstance(ei, dict):
                    ei = {}
                num = e.get("episode_num") or len(out) + 1
                out.append(Item("episode", e.get("title") or f"الحلقة {num}",
                                f"{self.server}/series/{self._u}/{self._p}/{eid}.{ext}",
                                item.name, ei.get("movie_image") or item.logo, eid, num,
                                extra={"duration": ei.get("duration", ""), "plot": ei.get("plot", ""),
                                       "season": str(season)}))
            if out:
                seasons[str(season)] = out
        return {
            "plot": info.get("plot") or item.extra.get("plot", ""),
            "genre": info.get("genre") or item.extra.get("genre", ""),
            "cast": info.get("cast") or "",
            "director": info.get("director") or "",
            "duration": "",
            "year": (info.get("releaseDate") or info.get("release_date") or item.year or "")[:4],
            "rating": _rating(info.get("rating")) or item.rating,
            "poster": info.get("cover") or item.logo,
            "backdrop": self._backdrop(info),
            "seasons": dict(sorted(seasons.items(), key=lambda kv: _int(kv[0]))),
        }

    def short_epg(self, item, limit=4):
        d = self._api(timeout=15, action="get_short_epg", stream_id=item.id, limit=limit) or {}
        out = []
        for e in (d.get("epg_listings") or []) if isinstance(d, dict) else []:
            try:
                start = int(e.get("start_timestamp") or 0)
                stop = int(e.get("stop_timestamp") or 0)
            except (TypeError, ValueError):
                continue
            out.append({"title": _b64(e.get("title")), "desc": _b64(e.get("description")),
                        "start": start, "stop": stop})
        return out


    def epg_table(self, item):
        """Full schedule for a channel (past and coming), with catch-up availability."""
        d = self._api(timeout=30, action="get_simple_data_table", stream_id=item.id) or {}
        out = []
        for e in (d.get("epg_listings") or []) if isinstance(d, dict) else []:
            try:
                start = int(e.get("start_timestamp") or 0)
                stop = int(e.get("stop_timestamp") or 0)
            except (TypeError, ValueError):
                continue
            out.append({"title": _b64(e.get("title")), "desc": _b64(e.get("description")),
                        "start": start, "stop": stop, "start_str": str(e.get("start") or ""),
                        "archive": str(e.get("has_archive") or "0") == "1"})
        out.sort(key=lambda e: e["start"])
        return out

    def catchup_item(self, channel, prog):
        """An Item that plays a past program from the provider's archive (timeshift)."""
        minutes = max(1, (prog["stop"] - prog["start"]) // 60)
        st = prog.get("start_str") or ""
        if len(st) >= 16:  # server local time "YYYY-MM-DD HH:MM:SS" -> "YYYY-MM-DD:HH-MM"
            start = st[:10] + ":" + st[11:16].replace(":", "-")
        else:
            import datetime
            start = datetime.datetime.fromtimestamp(prog["start"]).strftime("%Y-%m-%d:%H-%M")
        url = f"{self.server}/timeshift/{self._u}/{self._p}/{minutes}/{start}/{channel.id}.ts"
        return Item("catchup", f"{channel.name} — {prog['title']}", url, channel.name, channel.logo, channel.id)


# ---------------------------------------------------------------- M3U
def parse_m3u(text):
    """Return a list of Items. Movie/series links (Xtream m3u_plus style) are classified by URL."""
    items = []
    info = None
    for raw in text.splitlines():
        line = raw.strip()
        if not line:
            continue
        if line.startswith("#EXTINF"):
            attrs = dict(_ATTR_RE.findall(line))
            last_q = line.rfind('"')
            comma = line.find(",", last_q + 1 if last_q >= 0 else 0)
            name = line[comma + 1:].strip() if comma >= 0 else ""
            info = {"name": name or attrs.get("tvg-name", ""), "group": attrs.get("group-title", ""),
                    "logo": attrs.get("tvg-logo", "")}
        elif line.startswith("#EXTGRP:") and info is not None:
            info["group"] = info["group"] or line[8:]
        elif line.startswith("#"):
            continue
        else:
            info = info or {"name": line, "group": "", "logo": ""}
            low = line.lower()
            kind = "vod" if "/movie/" in low else "series" if "/series/" in low else "live"
            items.append(Item(kind, info["name"], line, info["group"], info["logo"]))
            info = None
    return items


class M3UClient:
    kind = "m3u"

    def __init__(self, source):
        self.source = source
        self._items = None

    def _load(self):
        if self._items is None:
            if re.match(r"^https?://", self.source, re.I):
                data = _fetch(self.source, timeout=120)
            else:
                with open(self.source, "rb") as f:
                    data = f.read()
            self._items = parse_m3u(data.decode("utf-8", errors="replace"))
        return self._items

    def auth(self):
        if not self._load():
            raise ValueError("القائمة فاضية أو الرابط غير صحيح")
        return {}

    def section(self, kind):
        items = [i for i in self._load() if i.kind == kind]
        order, seen = [], set()
        for n, i in enumerate(items, 1):
            i.num = n
            if i.cat not in seen:
                seen.add(i.cat)
                order.append(i.cat)
        return order, items


# ---------------------------------------------------------------- storage
def app_dir(*sub):
    base = os.environ.get("APPDATA") or os.path.expanduser("~")
    d = os.path.join(base, "LiteIPTV", *sub)
    os.makedirs(d, exist_ok=True)
    return d


def _settings_path():
    return os.path.join(app_dir(), "settings.json")


def load_settings():
    try:
        with open(_settings_path(), encoding="utf-8") as f:
            return json.load(f)
    except Exception:  # noqa: BLE001
        return {}


def save_settings(data):
    tmp = _settings_path() + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    os.replace(tmp, _settings_path())
