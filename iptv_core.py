"""Pure logic: Xtream Codes API, M3U parsing, settings. No GUI here."""
import base64
import functools
import hashlib
import json
import os
import re
import sys
import time
import unicodedata
import urllib.parse
import urllib.request

USER_AGENT = "VLC/3.0.21 LibVLC/3.0.21"
UNCATEGORIZED = "بدون تصنيف"
_ATTR_RE = re.compile(r'(?<![\w-])([\w-]{1,40})="([^"]{0,4000})"')   # bounded: linear time on hostile lines


# A playlist or server is untrusted: only network streaming schemes may be opened. file:, smb:, UNC paths
# (\\\\host\\share) and the like are refused, so a list cannot make the player read local files or make
# Windows connect to a foreign file share (which would leak the Windows login hash).
STREAM_SCHEMES = ("http", "https", "rtmp", "rtmps", "rtsp", "rtp", "udp", "mms", "mmsh", "srt")


def safe_stream_url(url):
    m = re.match(r"^([a-z][a-z0-9+.-]*)://[^/\\\s]", (url or "").strip(), re.I)
    return bool(m) and m.group(1).lower() in STREAM_SCHEMES


def safe_image_url(url):
    return bool(re.match(r"^https?://[^/\\\s]", (url or "").strip(), re.I))


def mask_secret_url(url):
    """For showing a playlist link on screen: hide the password part."""
    url = re.sub(r"(?i)(password=)[^&]*", r"\1••••", url or "")
    return re.sub(r"(?i)(://[^/:@]+:)[^/@]*@", r"\1••••@", url)


def num(v):
    """Server number field ("12", 12, None, "") -> int, 0 when missing."""
    try:
        return int(float(v))
    except (TypeError, ValueError, OverflowError):
        return 0


def human_error(e):
    """Turn a network/parsing exception into a short Arabic message that says what to do."""
    import socket
    import ssl
    import urllib.error
    if isinstance(e, (ValueError, TooLarge)) and re.search(r"[\u0600-\u06ff]", str(e)):
        return str(e)                                   # already one of our own messages
    if isinstance(e, urllib.error.HTTPError):
        c = e.code
        if c in (401, 403):
            return (f"السيرفر رفض الطلب ({c}). تأكد من اسم المستخدم وكلمة المرور، "
                    "أو إن الاشتراك شغّال وما تجاوزت عدد الأجهزة")
        if c == 404:
            return "العنوان موجود بس الصفحة مو موجودة (404). تأكد من عنوان السيرفر أو رابط القائمة"
        if c in (429, 509):
            return f"السيرفر يقول طلبات كثيرة ({c}). انتظر دقيقة وجرّب"
        if c >= 500:
            return f"السيرفر عنده مشكلة الحين ({c}). جرّب بعد شوي"
        return f"السيرفر رجّع خطأ {c}"
    reason = getattr(e, "reason", e)
    if isinstance(reason, ssl.SSLCertVerificationError) or isinstance(e, ssl.SSLCertVerificationError):
        return "شهادة الأمان للسيرفر غير صالحة، فرفضنا الاتصال لحمايتك. تأكد من العنوان، أو اسأل المزوّد"
    if isinstance(reason, ssl.SSLError):
        return "فشل الاتصال الآمن (https) مع السيرفر. تأكد من العنوان أو جرّب الرابط اللي أعطاك المزوّد"
    if isinstance(reason, socket.gaierror):
        return "ما لقينا السيرفر: العنوان غلط أو النت مقطوع"
    if isinstance(reason, ConnectionRefusedError):
        return "السيرفر رفض الاتصال. تأكد من رقم المنفذ (port) في العنوان"
    if isinstance(reason, (TimeoutError, socket.timeout)):
        return "السيرفر ما رد في الوقت المحدد. النت ضعيف أو السيرفر واقف، جرّب بعد شوي"
    if isinstance(reason, (ConnectionResetError, ConnectionAbortedError, BrokenPipeError)):
        return "انقطع الاتصال مع السيرفر وسط التحميل. جرّب مرة ثانية"
    if isinstance(e, FileNotFoundError):
        return "الملف غير موجود. تأكد من المسار"
    if isinstance(e, PermissionError):
        return "ما عندنا صلاحية نفتح الملف"
    if isinstance(reason, OSError):
        return "تعذر الاتصال بالسيرفر. تأكد من النت والعنوان"
    if isinstance(e, MemoryError):
        return "القائمة أكبر من ذاكرة الجهاز"
    return f"خطأ غير متوقع ({type(e).__name__})"


_AR_FOLD = str.maketrans({"أ": "ا", "إ": "ا", "آ": "ا", "ٱ": "ا", "ة": "ه", "ى": "ي", "ؤ": "و", "ئ": "ي", "ـ": None})
_TASHKEEL = re.compile(r"[\u064b-\u065f\u0670]")


def search_norm(text):
    """Lower-case, fold Arabic letter variants and drop diacritics so "قناة" finds "قناه"."""
    t = unicodedata.normalize("NFKC", text or "").lower().translate(_AR_FOLD)
    return " ".join(_TASHKEEL.sub("", t).split())


def split_xtream_link(text):
    """'http://h:8080/get.php?username=U&password=P&type=m3u' -> ('http://h:8080', 'U', 'P').
    Anything that is not such a link comes back unchanged with empty user/password."""
    t = (text or "").strip()
    m = re.match(r"^(https?://)?([^/?#\s]+)(/[^?#]*)?(\?[^#]*)?", t, re.I)
    if not m or not (m.group(3) or m.group(4)):
        return t, "", ""
    q = urllib.parse.parse_qs((m.group(4) or "")[1:])
    path = m.group(3) or ""
    if not (q.get("username") or path.lower().endswith(".php")):
        return t, "", ""
    server = (m.group(1) or "http://") + m.group(2)
    return server, (q.get("username") or [""])[0], (q.get("password") or [""])[0]


def url_key(url):
    """Stable id for a stream link that does not contain it. Xtream/M3U links carry the
    username and password, and keys end up in settings.json (favourites, history...)."""
    return "u:" + hashlib.sha256(url.encode("utf-8")).hexdigest()[:24]


class Item:
    """A channel, movie, series or episode."""
    __slots__ = ("kind", "id", "name", "url", "cat", "logo", "num", "rating", "year", "extra", "_ku", "_kv")

    def __init__(self, kind, name, url="", cat="", logo="", id=None, num=0, rating="", year="", extra=None):
        self.kind = kind            # live | vod | series | episode
        self.id = id
        url = _s(url).strip()
        self.name = _clean(name, 300) or url
        self.url = url
        self.cat = _clean(cat, 200) or UNCATEGORIZED
        self.logo = _s(logo).strip()
        self.num = num if isinstance(num, int) and not isinstance(num, bool) and 0 <= num < 10 ** 7 else 0
        self.rating = _s(rating)
        self.year = _s(year)[:4]
        self.extra = extra if isinstance(extra, dict) else {}
        self._ku = self._kv = None

    @property
    def key(self):
        if not self.url:
            return f"{self.kind}:{self.id}"
        if self._ku != self.url:
            self._ku, self._kv = self.url, url_key(self.url)
        return self._kv

    def __repr__(self):
        return f"Item({self.kind}, {self.name!r}, {self.cat!r})"


MAX_DOWNLOAD = 400 * 1024 * 1024      # biggest playlist/JSON we accept (huge providers are ~150 MB)


class TooLarge(Exception):
    pass


def _fetch(url, timeout=30, limit=MAX_DOWNLOAD):
    """Download with a size cap and an overall deadline, so a broken or hostile server
    (or a link that is really a live stream) can't eat all memory or hang forever."""
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    deadline = time.monotonic() + max(120, timeout * 5)
    with urllib.request.urlopen(req, timeout=timeout) as r:
        ctype = (r.headers.get("Content-Type") or "").lower()
        if ctype.startswith(("video/", "audio/")):
            raise TooLarge("الرابط بث مباشر وليس قائمة")
        chunks, size = [], 0
        while True:
            b = r.read(1 << 20)
            if not b:
                break
            size += len(b)
            if size > limit:
                raise TooLarge("الملف أكبر من المسموح")
            if time.monotonic() > deadline:
                raise TooLarge("التحميل أخذ وقت طويل جداً")
            chunks.append(b)
        return b"".join(chunks)


def _json(url, timeout=60):
    data = _fetch(url, timeout)
    try:
        return json.loads(data.decode("utf-8", errors="replace") or "null")
    except ValueError:
        raise ValueError("السيرفر رجّع رد غير مفهوم") from None


def _s(v):
    """Server field -> text. JSON from a provider can hold numbers, lists or null anywhere."""
    if isinstance(v, str):
        return v
    if isinstance(v, (int, float)) and not isinstance(v, bool):
        return str(v)
    return ""


_INVISIBLE = re.compile(r"[\x00-\x1f\x7f-\x9f\u200e\u200f\u061c\u202a-\u202e\u2066-\u2069\ufeff]")


def _clean(v, limit):
    """Display text from a provider: no control or direction-override characters (they can make
    a name look like something else), whitespace collapsed, length capped."""
    return " ".join(_INVISIBLE.sub(" ", _s(v)).split())[:limit]


def _d(v):
    return v if isinstance(v, dict) else {}


def _l(v):
    return v if isinstance(v, list) else []


def _sid(v):
    """Stream/series id as it goes into a link: digits/letters only (no '../' or '?')."""
    v = _s(v).strip()
    return v if re.fullmatch(r"[\w-]{1,32}", v) else None


def _ext(v, default):
    v = _s(v).strip().lower()
    return v if re.fullmatch(r"[a-z0-9]{1,5}", v) else default


def _b64(s):
    s = _s(s)
    if not s:
        return ""
    try:
        return base64.b64decode(s, validate=True).decode("utf-8")
    except Exception:  # noqa: BLE001 - some servers send plain text
        return s


def _rating(v):
    try:
        f = float(v)
        return f"{f:.1f}" if 0 < f <= 10 else ""
    except (TypeError, ValueError):
        return ""


def _int(s):
    try:
        return int(s)
    except (TypeError, ValueError, OverflowError):
        return 10 ** 6


# ---------------------------------------------------------------- quality & merging
_B = r"(?<![a-z0-9])"   # token boundaries (work next to Arabic letters too)
_E = r"(?![a-z0-9])"
_Q_PATTERNS = [
    (2160, rf"{_B}(?:4k|uhd|2160p?|8k){_E}|ᵁᴴᴰ|ᴬᴷ"),
    (1080, rf"{_B}(?:fhd|full\s*hd|1080[pi]?){_E}|ᶠᴴᴰ|ᶠᵘˡˡᴴᴰ"),
    (720, rf"{_B}(?:hd|720p?|hq){_E}|ᴴᴰ"),
    (480, rf"{_B}(?:sd|480p?|576p?|lq){_E}|ˢᴰ"),
]
_Q_RE = [(h, re.compile(p, re.I)) for h, p in _Q_PATTERNS]
_NOISE_RE = re.compile(rf"{_B}(?:hevc|h\.?265|h\.?264|x265|\d{{2,3}}\s*fps|fps|raw|ᴿᴬᵂ|vip|backup|bk|multi[\s-]*audio){_E}", re.I)
_PUNCT_RE = re.compile(r"[|:()\[\]{}\-_.•◉●★☆✦⭐#*/\\+]+")


def claimed_quality(name):
    """Resolution promised by the channel name (0 = not stated)."""
    for h, rx in _Q_RE:
        if rx.search(name or ""):
            return h
    return 0


def quality_label(h):
    if not h:
        return ""
    if h >= 2000:
        return "4K"
    if h >= 1000:
        return "FHD"
    if h >= 700:
        return "HD"
    return "SD"


@functools.lru_cache(maxsize=8192)
def _is_tag_char(ch):
    """Superscript / modifier letters providers use for tags: ᴮᴱ ᴿᴬᵂ ⁸ᴷ ⱽᴵᴾ ᶠᴴᴰ ..."""
    if ch < "\x80":
        return False
    return unicodedata.category(ch) in ("Lm", "No") and unicodedata.normalize("NFKC", ch) != ch


def split_tags(name):
    """(name without superscript tags, tags in plain letters) — "THMANYAH ᴮᴱ ⱽᴵᴾ" -> ("THMANYAH  ", ["BE", "VIP"])."""
    out, tags, cur = [], [], ""
    for ch in name or "":
        if _is_tag_char(ch):
            cur += unicodedata.normalize("NFKC", ch)
            continue
        if cur and not ch.isspace():
            tags.append(cur)
            cur = ""
        elif cur:
            tags.append(cur)
            cur = ""
        out.append(ch)
    if cur:
        tags.append(cur)
    return "".join(out), [t.upper() for t in tags]


# plain-text source/quality tags providers append to a name ("SHASHA SPORT F", "... F & RAW")
_TRAIL_TAGS = {"f", "fhd", "hd", "sd", "uhd", "4k", "8k", "raw", "be", "vip", "nm", "tk", "m", "backup", "bk",
               "hevc", "h265", "h.265", "h264", "hq", "lq", "&", "+", "and", "-", "|"}


def _strip_trailing(text):
    """Drop tag words at the end of each part ("A ▸ B" parts), keep at least one word. Returns (text, dropped)."""
    parts, dropped = [], []
    for part in re.split(r"([▸►▶•])", text):
        if part in "▸►▶•":
            parts.append(part)
            continue
        words = part.split()
        while len(words) > 1 and words[-1].lower().strip("()[]") in _TRAIL_TAGS:
            dropped.insert(0, words.pop().strip("()[]"))
        parts.append(" ".join(words))
    return " ".join(p for p in parts if p).strip(), [d.upper() for d in dropped if d not in "&+-|" and d.lower() != "and"]


def _no_symbols(text):
    return "".join(" " if unicodedata.category(ch) in ("So", "Sk", "Cs") or ch in "▸►▶" else ch for ch in text)


@functools.lru_cache(maxsize=200000)
def clean_name(name):
    """Channel name without quality/codec/source tags, for display."""
    out, _ = split_tags(name or "")
    for _, rx in _Q_RE:
        out = rx.sub(" ", out)
    out = _NOISE_RE.sub(" ", out)
    out = re.sub(r"[\(\[]\s*[\)\]]", " ", out)
    out, _ = _strip_trailing(re.sub(r"\s+", " ", out))
    out = re.sub(r"\s*[|\-•◉&+:]+\s*$", "", out).strip(" |-•&+:")
    return out or (name or "").strip()


@functools.lru_cache(maxsize=200000)
def base_key(name):
    """Normalised name used to recognise copies of the same channel."""
    k = _no_symbols(clean_name(name)).strip()
    k = re.sub(r"^[A-Za-z]{2,3}\s*[:|\-]\s*(?=\S)", "", k)   # "AR: ", "AR| ", "KSA - " country prefix
    return re.sub(r"\s+", " ", _PUNCT_RE.sub(" ", k.lower())).strip()


def source_tags(name):
    """Tags that tell copies apart: superscripts plus trailing words ("F", "RAW", "8K", "BE"...)."""
    rest, tags = split_tags(name or "")
    _, dropped = _strip_trailing(rest)
    seen = []
    for t in tags + dropped:
        for x in re.split(r"[\s&+]+", t):
            if x and x not in seen:
                seen.append(x)
    return seen


@functools.lru_cache(maxsize=200000)
def category_display(name):
    rest, _ = split_tags(name or "")
    rest, _ = _strip_trailing(re.sub(r"\s+", " ", rest))
    return re.sub(r"\s*[&+|\-]+\s*$", "", rest).strip() or (name or "").strip()


@functools.lru_cache(maxsize=200000)
def category_key(name):
    """Categories that differ only by source/quality tags share this key ("AR| THMANYAH ᴮᴱ" ~ "◉ AR| THMANYAH F")."""
    rest, _ = split_tags(name or "")
    rest, _ = _strip_trailing(re.sub(r"\s+", " ", _no_symbols(rest)))
    return re.sub(r"\s+", " ", _PUNCT_RE.sub(" ", rest.lower())).strip() or (name or "")


def merge_categories(order):
    """-> (new category order, {original name: shown name}). Only categories with siblings get renamed."""
    groups, keys = {}, []
    for c in order:
        k = category_key(c)
        if k not in groups:
            groups[k] = []
            keys.append(k)
        groups[k].append(c)
    out, cmap = [], {}
    for k in keys:
        cs = groups[k]
        if len(cs) == 1:
            out.append(cs[0])
            continue
        shown = min((category_display(c) for c in cs),
                    key=lambda d: (sum(unicodedata.category(ch) == "So" for ch in d), len(d)))
        if shown in out:
            shown += " "
        out.append(shown)
        for c in cs:
            cmap[c] = shown
    return out, cmap


def claimed_of(item):
    """Resolution a copy promises, from its name or its category's tags (e.g. category "SPORT ⁸ᴷ & ⁴ᴷ")."""
    q = claimed_quality(item.name)
    if not q:
        tags = " ".join(source_tags(item.name) + source_tags(item.cat))
        q = claimed_quality(tags)
    return q


def variant_label(item):
    """Short label for one copy in the quality menu: its tags, else its category."""
    tags = []
    for t in source_tags(item.name) + source_tags(item.cat):
        if t not in tags:
            tags.append(t)
    return " · ".join(tags)


def merge_variants(items, measured=None):
    """Group copies of the same channel (SD/HD/FHD/4K, or the same channel in "X ᴮᴱ" and "X F" categories).
    Copies are matched by (category family, channel name). One copy is returned as it is; several become one
    group Item whose extra["variants"] lists them best-first."""
    measured = measured or {}
    groups, order = {}, []
    for it in items:
        k = base_key(it.name)
        k = category_key(it.cat) + "/" + k if k else it.key
        if k not in groups:
            groups[k] = []
            order.append(k)
        groups[k].append(it)
    out = []
    for k in order:
        vs = groups[k]
        if len(vs) == 1:
            out.append(vs[0])
            continue
        vs = sort_variants(vs, measured)
        best = vs[0]
        g = Item("live", clean_name(best.name), "", best.cat, next((v.logo for v in vs if v.logo), ""),
                 id="grp:" + k, num=min((v.num for v in vs if v.num), default=0),
                 extra={"variants": vs, "archive": any(v.extra.get("archive") for v in vs),
                        "cats": sorted({v.cat for v in vs})})
        out.append(g)
    return out


def snap_fps(f, src=0):
    """Measured rates wobble (49.4, 24.5): snap to the stream's own rate, or twice it after
    deinterlacing, else to the nearest standard rate."""
    if src > 0:
        for c in (src, src * 2):
            if abs(f - c) <= c * 0.1:
                return round(c)
    std = min((24, 25, 30, 50, 60, 100, 120), key=lambda c: abs(f - c))
    return std if abs(f - std) <= std * 0.06 else round(f)


def measured_q(value):
    """Stored measurement -> (height, fps). Older versions stored the height alone."""
    if isinstance(value, (list, tuple)) and value:
        return num(value[0]), num(value[1]) if len(value) > 1 else 0
    return num(value), 0


def sort_variants(vs, measured=None):
    """Best copy first: real height (or the claimed one until measured), then real frame rate."""
    measured = measured or {}

    def score(v):
        claimed = claimed_of(v)
        h, fps = measured_q(measured.get(v.key))
        return (h or claimed, fps, claimed)
    return sorted(vs, key=score, reverse=True)


# ---------------------------------------------------------------- Xtream
class XtreamClient:
    kind = "xtream"

    def __init__(self, server, username, password, live_format="ts"):
        server = server.strip().rstrip("/")
        if not re.match(r"^https?://", server, re.I):
            server = "http://" + server
        self.server = server
        self.username = username
        self.password = password
        self._q = urllib.parse.urlencode({"username": username, "password": password})
        self._u = urllib.parse.quote(username, safe="")
        self._p = urllib.parse.quote(password, safe="")
        self.live_ext = "m3u8" if live_format == "m3u8" else "ts"

    def _api(self, timeout=60, **params):
        url = f"{self.server}/player_api.php?{self._q}"
        if params:
            url += "&" + urllib.parse.urlencode(params)
        return _json(url, timeout)

    def auth(self):
        info = self._api(timeout=30)
        if not isinstance(info, dict) or not isinstance(info.get("user_info"), dict):
            raise ValueError("هذا العنوان ما يرد كسيرفر IPTV (Xtream). تأكد من عنوان السيرفر ورقم المنفذ")
        ui = info["user_info"]
        status = str(ui.get("status") or "").lower()
        exp = num(ui.get("exp_date"))
        if str(ui.get("auth", "0")) != "1":
            raise ValueError("اسم المستخدم أو كلمة المرور غلط")
        if status == "expired" or (exp and exp < time.time()):
            day = time.strftime("%Y-%m-%d", time.localtime(exp)) if exp else ""
            raise ValueError(f"الاشتراك منتهي{' بتاريخ ' + day if day else ''}. جدّده عند المزوّد")
        if status in ("banned", "disabled"):
            raise ValueError("المزوّد أوقف هذا الحساب. تواصل معه")
        return info

    def _cats(self, action):
        cats = _l(self._api(action=action))
        return [(_s(c.get("category_id")), _s(c.get("category_name"))) for c in cats if isinstance(c, dict)]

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
        rows = _l(self._api(timeout=120, action=list_action))
        items = []
        for i, s in enumerate(rows):
            if not isinstance(s, dict):
                continue
            cat = names.get(_s(s.get("category_id")), "")
            if kind == "live":
                sid = _sid(s.get("stream_id"))
                if sid is None:
                    continue
                archive = str(s.get("tv_archive") or "0") == "1"
                items.append(Item("live", s.get("name"), f"{self.server}/live/{self._u}/{self._p}/{sid}.{self.live_ext}",
                                  cat, s.get("stream_icon"), sid, num(s.get("num")) or i + 1,
                                  extra={"archive": archive, "archive_days": _int(s.get("tv_archive_duration"))
                                         if archive else 0, "epg": _clean(s.get("epg_channel_id"), 120)}))
            elif kind == "vod":
                sid = _sid(s.get("stream_id"))
                if sid is None:
                    continue
                ext = _ext(s.get("container_extension"), "mp4")
                items.append(Item("vod", s.get("name"), f"{self.server}/movie/{self._u}/{self._p}/{sid}.{ext}",
                                  cat, s.get("stream_icon"), sid, rating=_rating(s.get("rating")),
                                  year=_s(s.get("year"))))
            else:
                sid = _sid(s.get("series_id"))
                if sid is None:
                    continue
                year = (_s(s.get("releaseDate")) or _s(s.get("release_date")))[:4]
                items.append(Item("series", s.get("name"), "", cat, s.get("cover"), sid,
                                  rating=_rating(s.get("rating")), year=year,
                                  extra={"plot": _s(s.get("plot")), "genre": _s(s.get("genre"))}))
        order = [n for _, n in cats]
        return order, items

    @staticmethod
    def _backdrop(info):
        bd = info.get("backdrop_path") or []
        if isinstance(bd, list):
            return _s(bd[0]) if bd else ""
        return _s(bd)

    def vod_info(self, item):
        d = _d(self._api(action="get_vod_info", vod_id=item.id))
        info = _d(d.get("info"))
        g = lambda *ks: next((_s(info.get(k)) for k in ks if _s(info.get(k))), "")  # noqa: E731
        return {
            "plot": _clean(g("plot", "description"), 4000),
            "genre": g("genre"),
            "cast": g("cast", "actors"),
            "director": g("director"),
            "duration": g("duration"),
            "year": (g("releasedate", "release_date") or item.year)[:4],
            "rating": _rating(info.get("rating")) or item.rating,
            "poster": g("movie_image", "cover_big") or item.logo,
            "backdrop": self._backdrop(info),
        }

    def series_info(self, item):
        d = _d(self._api(action="get_series_info", series_id=item.id))
        info = _d(d.get("info"))
        eps = d.get("episodes") or {}
        if isinstance(eps, list):  # some servers send a list of seasons
            eps = {str(i + 1): s for i, s in enumerate(eps)}
        seasons = {}
        for season, lst in _d(eps).items():
            out = []
            for e in _l(lst):
                eid = _sid(e.get("id")) if isinstance(e, dict) else None
                if eid is None:
                    continue
                ext = _ext(e.get("container_extension"), "mp4")
                ei = _d(e.get("info"))
                n = num(e.get("episode_num")) or len(out) + 1
                out.append(Item("episode", _s(e.get("title")) or f"الحلقة {n}",
                                f"{self.server}/series/{self._u}/{self._p}/{eid}.{ext}",
                                item.name, _s(ei.get("movie_image")) or item.logo, eid, n,
                                extra={"duration": _s(ei.get("duration")), "plot": _s(ei.get("plot")),
                                       "season": str(season)}))
            if out:
                seasons[str(season)] = out
        return {
            "plot": _clean(info.get("plot"), 4000) or item.extra.get("plot", ""),
            "genre": _s(info.get("genre")) or item.extra.get("genre", ""),
            "cast": _s(info.get("cast")),
            "director": _s(info.get("director")),
            "duration": "",
            "year": (_s(info.get("releaseDate")) or _s(info.get("release_date")) or item.year)[:4],
            "rating": _rating(info.get("rating")) or item.rating,
            "poster": _s(info.get("cover")) or item.logo,
            "backdrop": self._backdrop(info),
            "seasons": dict(sorted(seasons.items(), key=lambda kv: _int(kv[0]))),
        }

    def short_epg(self, item, limit=4):
        d = self._api(timeout=15, action="get_short_epg", stream_id=item.id, limit=limit) or {}
        out = []
        for e in _l(_d(d).get("epg_listings")):
            if not isinstance(e, dict):
                continue
            try:
                start = int(e.get("start_timestamp") or 0)
                stop = int(e.get("stop_timestamp") or 0)
            except (TypeError, ValueError, OverflowError):
                continue
            if not (946684800 <= start < stop <= start + 2 * 86400 and stop < 4102444800):
                continue                                # nonsense times would break date formatting
            out.append({"title": _clean(_b64(e.get("title")), 300), "desc": _clean(_b64(e.get("description")), 4000),
                        "start": start, "stop": stop})
        return out


    def guide_url(self):
        return f"{self.server}/xmltv.php?username={self._u}&password={self._p}"

    def guide(self, ids, days=2, sport_ids=()):
        """Every channel's programmes for the coming days, from the provider's XMLTV file."""
        return read_guide(self.guide_url(), ids, days, sport_ids=sport_ids)

    def epg_table(self, item):
        """Full schedule for a channel (past and coming), with catch-up availability."""
        d = self._api(timeout=30, action="get_simple_data_table", stream_id=item.id) or {}
        out = []
        for e in _l(_d(d).get("epg_listings")):
            if not isinstance(e, dict):
                continue
            try:
                start = int(e.get("start_timestamp") or 0)
                stop = int(e.get("stop_timestamp") or 0)
            except (TypeError, ValueError, OverflowError):
                continue
            if not (946684800 <= start < stop <= start + 2 * 86400 and stop < 4102444800):
                continue                                # nonsense times would break date formatting
            out.append({"title": _clean(_b64(e.get("title")), 300), "desc": _clean(_b64(e.get("description")), 4000),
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


# ---------------------------------------------------------------- full programme guide (XMLTV)
GUIDE_MAX_BYTES = 900 * 1024 * 1024    # big providers send 100-700 MB of XML; past this we keep what was read
GUIDE_MAX_PROGRAMMES = 1500000         # two days of 30k channels; ~24 bytes each in Progs
GUIDE_PER_CHANNEL = 80                 # two days of half-hour slots: channels late in the file still get theirs


class _Capped:
    """File-like wrapper that stops a download past a size or a time limit."""

    def __init__(self, f, limit, deadline):
        self.f, self.limit, self.deadline, self.size = f, limit, deadline, 0

    def read(self, n=-1):
        b = self.f.read(1 << 16 if n is None or n < 0 else min(n, 1 << 20))
        self.size += len(b)
        if self.size > self.limit:
            raise TooLarge("دليل البرامج أكبر من المسموح")
        if time.monotonic() > self.deadline:
            raise TooLarge("تحميل دليل البرامج أخذ وقت طويل جداً")
        return b


_XT_RE = re.compile(r"^\s*(\d{4})(\d\d)(\d\d)(\d\d)(\d\d)(\d\d)?\s*([+-]\d{4})?")


def xmltv_time(v):
    """'20261213200000 +0300' -> epoch seconds, or 0."""
    m = _XT_RE.match(v or "")
    if not m:
        return 0
    import calendar
    y, mo, d, h, mi = (int(x) for x in m.groups()[:5])
    sec = int(m.group(6) or 0)
    try:
        t = calendar.timegm((y, mo, d, h, mi, sec, 0, 0, 0))
    except (ValueError, OverflowError):
        return 0
    tz = m.group(7)
    if tz:
        off = (int(tz[1:3]) * 60 + int(tz[3:5])) * 60
        t -= off if tz[0] == "+" else -off
    return t if 946684800 <= t < 4102444800 else 0


class Progs:
    """One channel's programmes, (start, stop, title) when iterated. Kept as number arrays plus
    the index of the title in one shared table: about 20 bytes a programme instead of ~130 as
    tuples (a big provider's two days are well over a million programmes)."""
    __slots__ = ("st", "sp", "ti", "titles")

    def __init__(self, st, sp, ti, titles):
        self.st, self.sp, self.ti, self.titles = st, sp, ti, titles

    def __len__(self):
        return len(self.ti)

    def __iter__(self):
        return zip(self.st, self.sp, map(self.titles.__getitem__, self.ti))

    def __getitem__(self, i):
        if isinstance(i, slice):
            return list(zip(self.st[i], self.sp[i], map(self.titles.__getitem__, self.ti[i])))
        return self.st[i], self.sp[i], self.titles[self.ti[i]]

    def __bool__(self):
        return bool(self.ti)


_COMPETITION_RE = re.compile(r"(دوري|كأس|بطولة|نهائي|مباراة|league|liga|cup|serie a|bundesliga|ligue|champions|"
                             r"premier|copa|derby|ديربي|match|football|soccer|كرة)", re.I)


_SENTENCE_RE = re.compile(r"(?:^|\s)(?:of|the|from|at|in|on|live|coverage|between|في|من|على|بين|مباشرة)(?:\s|$)", re.I)


def match_in_desc(title, desc):
    """A sports programme titled only by its competition, with the teams in the description:
    "الدوري السعودي" + "الهلال × النصر …" -> "الهلال × النصر — الدوري السعودي". None otherwise."""
    if not desc or match_parts(title) or not _COMPETITION_RE.search(title):
        return None
    for line in re.split(r"[\n.!؟?]+", desc[:400])[:3]:
        m = match_parts(line.strip())
        # only the clear «A × B» / «A vs B» forms, and team-sized names (a sentence is not a team)
        if m and m[3] and all(len(x.split()) <= 3 and not _SENTENCE_RE.search(x) for x in m[:2]):
            return f"{m[0]} × {m[1]} — {title}"
    return None


def parse_guide(stream, ids, days=2, now=None, sport_ids=()):
    """Read XMLTV from a file-like object. Keeps only channels in `ids` and programmes that
    have not ended and start within `days`. Returns {channel id: Progs}, each iterating as
    (start, stop, title) in order. Compact arrays and shared titles keep a big provider's two days
    (over a million programmes) near 50 MB.
    Fed in small blocks so the window stays responsive while a few hundred MB go through, and a
    file that is cut off (size or time limit, dropped connection) still gives what came before."""
    import xml.etree.ElementTree as ET
    now = time.time() if now is None else now
    end = now + days * 86400
    out, kept, titles, tlist = {}, 0, {}, []
    ids = set(ids)
    sport_ids = set(sport_ids)
    parser = ET.XMLPullParser(events=("start", "end"))
    stopped = None
    root = []

    def take():
        nonlocal kept
        for ev, el in parser.read_events():
            if ev == "start":
                if not root:
                    root.append(el)
                continue
            tag = el.tag
            if tag != "programme":
                if tag in ("channel", "tv"):
                    el.clear()
                continue
            ch = el.get("channel") or ""
            if ch in ids and kept < GUIDE_MAX_PROGRAMMES:
                lst = out.get(ch)
                if lst is None or len(lst[2]) < GUIDE_PER_CHANNEL:
                    start, stop = xmltv_time(el.get("start")), xmltv_time(el.get("stop"))
                    if start and stop > now and start < end and start < stop <= start + 2 * 86400:
                        title = _clean(el.findtext("title") or "", 300)
                        if title and ch in sport_ids:
                            title = match_in_desc(title, el.findtext("desc") or "") or title
                        if title:
                            if lst is None:
                                lst = out[ch] = (array("q"), array("q"), array("I"))
                            n = titles.get(title)
                            if n is None:
                                n = titles[title] = len(tlist)
                                tlist.append(title)
                            lst[0].append(start); lst[1].append(stop); lst[2].append(n)
                            kept += 1
            el.clear()

    import gc
    from array import array
    gc_was = gc.isenabled()
    gc.disable()          # a full collection over a million new objects stalls every thread for half a second
    try:
        try:
            while True:
                try:
                    b = stream.read(1 << 15)
                except (TooLarge, OSError, EOFError) as e:   # limit reached or connection dropped: keep what we have
                    stopped = e
                    break
                if not b:
                    break
                parser.feed(b)
                take()
                if root:
                    root[0].clear()                   # done with everything read so far: the tree stays empty
                time.sleep(0)                         # let the window have the interpreter between blocks
            if stopped is None:
                parser.close()
                take()
        except ET.ParseError:
            if not out:
                raise ValueError("دليل البرامج من المزوّد غير مفهوم") from None
            # a file cut off at the end still gives everything before the break
    finally:
        if gc_was:
            gc.enable()
    if stopped is not None and not out:
        raise stopped
    res = {}
    for ch, (st, sp, ti) in out.items():
        if any(st[i] > st[i + 1] for i in range(len(st) - 1)):
            order = sorted(range(len(ti)), key=st.__getitem__)
            st = array("q", (st[i] for i in order)); sp = array("q", (sp[i] for i in order))
            ti = array("I", (ti[i] for i in order))
        res[ch] = Progs(st, sp, ti, tlist)
    return res


# ---------------------------------------------------------------- guide kept on disk
_GUIDE_MAGIC = b"LIPGUIDE1\n"


def save_guide(path, guide, meta):
    """The parsed guide in a small binary file (no pickle): a JSON header, then the raw arrays.
    Opening it takes a fraction of a second; downloading it again takes minutes."""
    import struct
    tlist = next((p.titles for p in guide.values()), [])
    chans = [(cid, len(p)) for cid, p in guide.items()]
    head = json.dumps({"meta": meta, "titles": tlist, "chans": chans}, ensure_ascii=False).encode()
    tmp = path + ".tmp"
    with open(tmp, "wb") as f:
        f.write(_GUIDE_MAGIC + struct.pack("<I", len(head)) + head)
        for cid, p in guide.items():
            f.write(p.st.tobytes()); f.write(p.sp.tobytes()); f.write(p.ti.tobytes())
    os.replace(tmp, path)


def load_guide(path):
    """-> (guide, meta), or None when the file is missing or not ours."""
    import struct
    from array import array
    try:
        with open(path, "rb") as f:
            data = f.read()
    except OSError:
        return None
    if not data.startswith(_GUIDE_MAGIC):
        return None
    try:
        o = len(_GUIDE_MAGIC)
        (hl,) = struct.unpack_from("<I", data, o); o += 4
        head = json.loads(data[o:o + hl].decode()); o += hl
        tlist = [str(t) for t in head["titles"]]
        mv = memoryview(data)
        guide = {}
        for cid, n in head["chans"]:
            n = int(n)
            st = array("q"); st.frombytes(mv[o:o + 8 * n]); o += 8 * n
            sp = array("q"); sp.frombytes(mv[o:o + 8 * n]); o += 8 * n
            ti = array("I"); ti.frombytes(mv[o:o + 4 * n]); o += 4 * n
            if any(i >= len(tlist) for i in ti):
                return None
            guide[str(cid)] = Progs(st, sp, ti, tlist)
        if o != len(data):
            return None
        return guide, head.get("meta") or {}
    except (ValueError, KeyError, TypeError, struct.error):
        return None


def read_guide(url, ids, days=2, timeout=60, sport_ids=()):
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept-Encoding": "identity"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        f = _Capped(r, GUIDE_MAX_BYTES, time.monotonic() + 600)
        if url.lower().split("?")[0].endswith(".gz") or (r.headers.get("Content-Type") or "").endswith("gzip"):
            import gzip
            f = _Capped(gzip.GzipFile(fileobj=f), GUIDE_MAX_BYTES * 4, time.monotonic() + 600)
        return parse_guide(f, ids, days, sport_ids=sport_ids)


def guide_to_file(url, ids, sport_ids, path, days=2):
    """Entry of the guide reader process: download, parse, write the compact file (or path.err)."""
    try:
        g = read_guide(url, set(ids), days, sport_ids=set(sport_ids))
        save_guide(path, g, {"at": time.time()})
    except BaseException as e:  # noqa: BLE001 - the parent reads the reason from the file
        try:
            msg = human_error(e)
            with open(path + ".err", "w", encoding="utf-8") as f:
                f.write(msg or type(e).__name__)
        except OSError:
            pass


def guide_index(guide):
    """Each distinct title in its search form, computed once (titles repeat a lot)."""
    idx = {}
    first = next(iter(guide.values()), None)
    if isinstance(first, Progs):                     # every channel shares one titles table
        return {t: search_norm(t) for t in first.titles}
    for lst in guide.values():
        for e in lst:
            if e[2] not in idx:
                idx[e[2]] = search_norm(e[2])
    return idx


def guide_matches(guide, terms, now=None, index=None):
    """Upcoming programmes whose title contains any of the terms (Arabic letter forms folded)."""
    now = time.time() if now is None else now
    qs = [search_norm(t) for t in terms if search_norm(t)]
    if not qs:
        return []
    hits, seen = [], index if index is not None else {}
    ok = {t for t, n in seen.items() if any(q in n for q in qs)} if index is not None else None
    for ch, lst in guide.items():
        if ok is not None:
            hits.extend((ch, e) for e in lst if e[1] > now and e[2] in ok)
            continue
        for e in lst:
            if e[1] > now:
                n = seen.get(e[2])
                if n is None:
                    n = seen[e[2]] = search_norm(e[2])
                if any(q in n for q in qs):
                    hits.append((ch, e))
    hits.sort(key=lambda h: (h[1][0], h[0]))
    return hits


# ---------------------------------------------------------------- matches in the guide
_REPLAY_RE = re.compile(r"(إعاد[ةه]|مسجل[ةه]?|ملخص|مقتطفات|أهداف|highlights?|replay|rerun|repeat|classic|delayed|"
                        r"\(r\)|\bre-?air|recorded|best of|goals)", re.I)
_LIVE_RE = re.compile(r"^\s*(?:\(?\s*(?:live(?![a-z])|مباشر|بث مباشر|ᴸᴵⱽᴱ)\s*\)?\s*[:|\-–—]?\s*)+|"
                      r"\s*[\(\[]\s*(?:live|مباشر|hd|fhd|4k)\s*[\)\]]\s*$", re.I)
_STRONG_SEP = re.compile(r"\s+(?:vs\.?|v\.?|x|×|ضد)\s+", re.I)
_WEAK_SEP = re.compile(r"\s+[-–—]\s+")
_CUT_RE = re.compile(r"\s+[-–—|]\s+|\s*[\(\[]|\s*[:|]\s*")
_NOT_TEAM = re.compile(r"(دوري|كأس|بطولة|استوديو|ستوديو|تحليل|برنامج|أخبار|نشرة|موجز|league|cup|studio|"
                       r"show|news|magazine|preview|review|round|week|jornada|journée)", re.I)


def _side(t, keep_end):
    """'Premier League - Arsenal' -> 'Arsenal' (keep_end) / 'Chelsea (HD)' -> 'Chelsea'."""
    parts = [x for x in _CUT_RE.split(t) if x and x.strip()]
    if not parts:
        return ""
    t = (parts[-1] if keep_end else parts[0]).strip(" .-–—:|")
    return t if 2 <= len(t) <= 40 and len(t.split()) <= 5 and not t.isdigit() else ""


def match_parts(title):
    """'دوري روشن: الهلال × النصر (مباشر)' -> ('الهلال', 'النصر', 'دوري روشن', strong).
    None when the title is not a live match between two sides. `strong` is False for the
    ambiguous 'A - B' form, which the caller should trust only on sports channels."""
    if not title or len(title) > 160 or _REPLAY_RE.search(title):
        return None
    t = _LIVE_RE.sub("", title).strip()
    t = _LIVE_RE.sub("", t).strip()
    m = _STRONG_SEP.search(t)
    strong = m is not None
    if not strong:
        ms = list(_WEAK_SEP.finditer(t))
        if len(ms) != 1:
            return None
        m = ms[0]
    left, right = t[:m.start()], t[m.end():]
    a, b = _side(left, True), _side(right, False)
    if not a or not b or search_norm(a) == search_norm(b):
        return None
    if not strong and (_NOT_TEAM.search(a) or _NOT_TEAM.search(b) or len(a.split()) > 3 or len(b.split()) > 3):
        return None
    # what is left around the two names is usually the competition
    comp = ""
    i = left.rfind(a)
    rest = (left[:i] if i > 0 else "").strip(" .-–—:|")
    j = right.find(b)
    after = right[j + len(b):].strip(" .-–—:|()[]") if j >= 0 else ""
    for c in (rest, after):
        c = _LIVE_RE.sub("", c).strip(" .-–—:|()[]")
        if 2 <= len(c) <= 50 and not c.isdigit():
            comp = c
            break
    return a, b, comp, strong


def match_index(index):
    """{title: match_parts(title)} for the titles that look like matches (from guide_index's keys)."""
    out = {}
    for t in index:
        m = match_parts(t)
        if m:
            out[t] = m
    return out


def follow_terms(text):
    """'الهلال / Al Hilal، Hilal' -> ['الهلال', 'Al Hilal', 'Hilal']"""
    return [t.strip() for t in re.split(r"[/|،,]+", text or "") if t.strip()][:8]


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
            line = line[:16000]                     # a real #EXTINF line is a few hundred characters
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
            if not safe_stream_url(line):      # local files, shares, odd schemes: skip
                info = None
                continue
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


# Passwords and playlist links (which usually carry the password) are stored encrypted with Windows DPAPI:
# only this Windows user on this computer can read them back. Other systems keep them as before.
_SECRET_KEYS = ("password", "m3u")
_DP = "dpapi:"


def _dpapi(data, protect):
    import ctypes
    from ctypes import wintypes

    class Blob(ctypes.Structure):
        _fields_ = [("cbData", wintypes.DWORD), ("pbData", ctypes.POINTER(ctypes.c_char))]

    buf = ctypes.create_string_buffer(data, len(data))
    src = Blob(len(data), ctypes.cast(buf, ctypes.POINTER(ctypes.c_char)))
    out = Blob()
    crypt = ctypes.windll.crypt32
    fn = crypt.CryptProtectData if protect else crypt.CryptUnprotectData
    if not fn(ctypes.byref(src), None, None, None, None, 0x1, ctypes.byref(out)):   # 0x1: never show UI
        raise OSError("DPAPI failed")
    try:
        return ctypes.string_at(out.pbData, out.cbData)
    finally:
        ctypes.windll.kernel32.LocalFree(ctypes.cast(out.pbData, ctypes.c_void_p))


def _protect(v):
    if not sys.platform.startswith("win") or not v or v.startswith(_DP):
        return v
    try:
        return _DP + base64.b64encode(_dpapi(v.encode("utf-8"), True)).decode("ascii")
    except Exception:  # noqa: BLE001 - never lose the setting
        return v


def _unprotect(v):
    if not isinstance(v, str) or not v.startswith(_DP):
        return v
    try:
        return _dpapi(base64.b64decode(v[len(_DP):]), False).decode("utf-8")
    except Exception:  # noqa: BLE001 - another user/computer: ask to log in again
        return ""


def _walk(obj, fn):
    if isinstance(obj, dict):
        return {k: (fn(v) if k in _SECRET_KEYS and isinstance(v, str) else _walk(v, fn)) for k, v in obj.items()}
    if isinstance(obj, list):
        return [_walk(v, fn) for v in obj]
    return obj


def migrate_keys(s):
    """Older versions keyed favourites/history by the full link (with the password in it)."""
    fix = lambda k: url_key(k) if isinstance(k, str) and "://" in k else k  # noqa: E731
    for name in ("favorites", "recent"):
        if isinstance(s.get(name), list):
            s[name] = list(dict.fromkeys(fix(k) for k in s[name]))
    for name in ("positions", "quality"):
        if isinstance(s.get(name), dict):
            s[name] = {fix(k): v for k, v in s[name].items()}
    if isinstance(s.get("variant_choice"), dict):
        s["variant_choice"] = {fix(k): fix(v) for k, v in s["variant_choice"].items()}
    return s


def load_settings():
    try:
        with open(_settings_path(), encoding="utf-8") as f:
            data = _walk(json.load(f), _unprotect)
        return migrate_keys(data) if isinstance(data, dict) else {}
    except Exception:  # noqa: BLE001
        return {}


def save_settings(data):
    tmp = _settings_path() + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(_walk(data, _protect), f, ensure_ascii=False, indent=2)
    os.replace(tmp, _settings_path())
