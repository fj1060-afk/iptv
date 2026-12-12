"""Pure logic: M3U parsing, Xtream Codes API, settings. No GUI here."""
import json
import os
import re
import urllib.parse
import urllib.request

USER_AGENT = "VLC/3.0.20 LibVLC/3.0.20"
_ATTR_RE = re.compile(r'([\w-]+)="([^"]*)"')


class Channel:
    __slots__ = ("name", "url", "group", "logo")

    def __init__(self, name, url, group="", logo=""):
        self.name = name.strip() or url
        self.url = url.strip()
        self.group = group.strip() or "بدون تصنيف"
        self.logo = logo

    def __repr__(self):
        return f"Channel({self.name!r}, {self.group!r})"


def _fetch(url, timeout=30):
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read()


def parse_m3u(text):
    channels = []
    info = None
    for raw in text.splitlines():
        line = raw.strip()
        if not line:
            continue
        if line.startswith("#EXTINF"):
            attrs = dict(_ATTR_RE.findall(line))
            # name = text after the first comma that follows the last attribute
            last_q = line.rfind('"')
            comma = line.find(",", last_q + 1 if last_q >= 0 else 0)
            name = line[comma + 1:].strip() if comma >= 0 else ""
            info = {
                "name": name or attrs.get("tvg-name", ""),
                "group": attrs.get("group-title", ""),
                "logo": attrs.get("tvg-logo", ""),
            }
        elif line.startswith("#EXTGRP:") and info is not None:
            info["group"] = info["group"] or line[8:]
        elif line.startswith("#"):
            continue
        else:
            info = info or {"name": line, "group": "", "logo": ""}
            channels.append(Channel(info["name"], line, info["group"], info["logo"]))
            info = None
    return channels


def load_m3u(source):
    """source: http(s) URL or local file path."""
    if re.match(r"^https?://", source, re.I):
        data = _fetch(source, timeout=60)
    else:
        with open(source, "rb") as f:
            data = f.read()
    return parse_m3u(data.decode("utf-8", errors="replace"))


def _norm_server(server):
    server = server.strip().rstrip("/")
    if not re.match(r"^https?://", server, re.I):
        server = "http://" + server
    return server


def load_xtream(server, username, password):
    server = _norm_server(server)
    q = urllib.parse.urlencode({"username": username, "password": password})
    base = f"{server}/player_api.php?{q}"

    auth = json.loads(_fetch(base))
    if not isinstance(auth, dict) or str(auth.get("user_info", {}).get("auth", "0")) != "1":
        raise ValueError("بيانات الدخول غير صحيحة أو الاشتراك منتهي")

    cats = json.loads(_fetch(base + "&action=get_live_categories")) or []
    cat_names = {str(c.get("category_id")): c.get("category_name", "") for c in cats}
    streams = json.loads(_fetch(base + "&action=get_live_streams", timeout=90)) or []

    u, p = urllib.parse.quote(username), urllib.parse.quote(password)
    channels = []
    for s in streams:
        sid = s.get("stream_id")
        if sid is None:
            continue
        url = f"{server}/live/{u}/{p}/{sid}.ts"
        channels.append(Channel(s.get("name", ""), url,
                                cat_names.get(str(s.get("category_id")), ""),
                                s.get("stream_icon", "")))
    return channels, auth.get("user_info", {})


# ---------- settings ----------
def _settings_path():
    base = os.environ.get("APPDATA") or os.path.expanduser("~")
    d = os.path.join(base, "LiteIPTV")
    os.makedirs(d, exist_ok=True)
    return os.path.join(d, "settings.json")


def load_settings():
    try:
        with open(_settings_path(), encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return {}


def save_settings(data):
    with open(_settings_path(), "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
