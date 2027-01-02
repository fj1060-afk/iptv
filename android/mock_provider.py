"""A made-up IPTV provider for the TV app's tests: no real channel, account or server in it.

    python mock_provider.py 8765 small      the interface tests (UiTest, EnTest)
    python mock_provider.py 8766 big        40k channels, 80k films, 15k series (BigTest, NavTest, MemTest, StressTest)

It answers only on this computer. /espn/… is a small table of real times with the same matches as its guide."""
import base64
import json
import struct
import sys
import time
import zlib
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

PORT, BIG = int(sys.argv[1]), sys.argv[2:] == ["big"]
T0 = int(time.time()) // 3600 * 3600
# (league number in the table, home, away, as the guide writes it, hours from now, state)
GAMES = [(21231, "Al Hilal", "Al Nassr", "دوري روشن: الهلال × النصر", -1, "in"), (21231, "Al Ittihad", "Al Shabab", "دوري روشن: الاتحاد × الشباب", 3, "pre"),
         (700, "Arsenal", "Chelsea", "Premier League: Arsenal v Chelsea", 2, "pre"), (700, "Liverpool", "Everton", "Premier League: Liverpool v Everton", 5, "pre"),
         (740, "Real Madrid", "Barcelona", "الدوري الإسباني: ريال مدريد × برشلونة", 4, "pre"), (730, "Inter", "AC Milan", "Serie A: Inter v Milan", 6, "pre")]


def png(r, g, b, w=120, h=170):
    def chunk(t, d):
        return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
    row = b"\0" + bytes((r, g, b)) * w
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(row * h)) + chunk(b"IEND", b"")


def me(path=""):
    return f"http://127.0.0.1:{PORT}{path}"


def lists():
    live, lcat = [], [("1", "SA | SPORTS رياضة"), ("2", "AR | BEIN"), ("3", "SA | GENERAL ᴴᴰ"), ("4", "SA | GENERAL FHD")]
    n = 0

    def ch(name, cat, epg="", arch=0):
        nonlocal n
        n += 1
        live.append({"num": n, "name": name, "stream_id": n, "stream_icon": me(f"/img/{n % 40}.png"), "epg_channel_id": epg,
                     "category_id": cat, "tv_archive": 1 if arch else 0, "tv_archive_duration": arch})
    for i in range(1, 9):
        for q in ("HD", "FHD", "4K"):
            ch(f"SSC {i} {q}", "1", f"ssc{i}.sa", 3)
    for i in range(1, 9):
        for q in ("HD", "FHD"):
            ch(f"AR: beIN SPORTS {i} {q}", "2", f"bein{i}.ar", 3)
    for i in range(1, 30):
        ch(f"قناة رياضة وأخبار {i}" if i % 5 == 0 else f"قناة عامة {i}", "3" if i % 2 else "4", f"gen{i}.sa")
    if BIG:
        for c in range(200):
            lcat.append((str(100 + c), f"XX | PACK {c} {'SPORTS' if c % 9 == 0 else ''}"))
            for i in range(200):
                ch(f"XX: Channel {c}-{i // 2} {'HD' if i % 2 else 'FHD'} ᴮᴱ", str(100 + c), f"x{c}-{i // 2}")
    films, series = (80_000, 15_000) if BIG else (60, 24)
    vcat = [(str(i), f"أفلام {i}") for i in range(1, 7 if not BIG else 120)]
    scat = [(str(i), f"مسلسلات {i}") for i in range(1, 5 if not BIG else 60)]
    vod = [{"num": i, "name": f"فيلم التجربة {i}", "stream_id": 500_000 + i, "stream_icon": me(f"/img/{i % 40}.png"), "rating": f"{5 + i % 5}.1",
            "year": str(1990 + i % 36), "container_extension": "mkv" if i % 3 else "mp4", "category_id": vcat[i % len(vcat)][0]} for i in range(films)]
    ser = [{"num": i, "name": f"مسلسل التجربة {i}", "series_id": 900_000 + i, "cover": me(f"/img/{i % 40}.png"), "rating": "7", "plot": "قصة قصيرة " * 20,
            "releaseDate": "2024-01-01", "category_id": scat[i % len(scat)][0]} for i in range(series)]
    js = lambda x: json.dumps(x).encode()  # noqa: E731
    cats = lambda c: js([{"category_id": a, "category_name": b} for a, b in c])  # noqa: E731
    return {"get_live_categories": cats(lcat), "get_live_streams": js(live), "get_vod_categories": cats(vcat), "get_vod_streams": js(vod),
            "get_series_categories": cats(scat), "get_series": js(ser)}, {str(c["stream_id"]): c["epg_channel_id"] for c in live}


LISTS, EPG = lists()


def schedule(sid, short):
    eid, now = EPG.get(sid, ""), int(time.time())
    b = lambda s: base64.b64encode(s.encode()).decode()  # noqa: E731
    out = []

    def add(title, start, stop):
        past = stop <= now
        out.append({"title": b(title), "description": b(""), "start_timestamp": str(start), "stop_timestamp": str(stop), "has_archive": int(past),
                    "start": datetime.fromtimestamp(start, timezone.utc).strftime("%Y-%m-%d %H:%M:%S")})
    sport = eid.startswith(("ssc", "bein"))
    slots = {}
    if sport:
        for i, g in enumerate(GAMES):
            if i % 4 == int(eid.strip("abcdefghijklmnopqrstuvwxyz.")) % 4:
                slots[T0 + g[4] * 3600] = g[3]
                slots[T0 + (g[4] + 9) * 3600] = g[3]              # shown again tonight
        if eid == "ssc8.sa":
            slots[T0 + 3600] = "العين × الوصل"
    t = T0 - 24 * 3600
    while t < T0 + 30 * 3600:
        if t in slots:
            add(slots[t], t, t + 2 * 3600)
            t += 2 * 3600
        else:
            add("نشرة الأخبار" if t % 7200 else "برنامج الساعة", t, t + 3600)
            t += 3600
    if short:
        out = [p for p in out if int(p["stop_timestamp"]) > now][:4]
    return {"epg_listings": out}


def table(day):
    ev = []
    for i, (lg, h, a, _t, hours, state) in enumerate(GAMES):
        st = datetime.fromtimestamp(T0 + hours * 3600, timezone.utc)
        if (st - timedelta(hours=5)).strftime("%Y%m%d") != day:
            continue
        ev.append({"id": str(i), "uid": f"s:600~l:{lg}~e:{i}", "date": st.strftime("%Y-%m-%dT%H:%MZ"),
                   "competitions": [{"competitors": [{"homeAway": "home", "score": "2", "team": {"displayName": h}}, {"homeAway": "away", "score": "1", "team": {"displayName": a}}]}],
                   "status": {"displayClock": "67'", "type": {"name": "X", "state": state}}})
    return {"events": ev}


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def send(self, body, kind="application/json", code=200):
        if not isinstance(body, bytes):
            body = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        u = urlsplit(self.path)
        q = {k: v[0] for k, v in parse_qs(u.query).items()}
        if u.path.startswith("/img/"):
            i = int(u.path[5:-4])
            return self.send(png(40 + i * 5, 90, 200 - i * 4), "image/png")
        if u.path.startswith("/espn/"):
            return self.send(table(q.get("dates", "")) if "soccer" in u.path else {"events": []})
        if u.path != "/player_api.php":
            return self.send(b"", "text/plain", 404)
        a = q.get("action")
        if a is None:
            return self.send({"user_info": {"auth": 1, "status": "Active", "exp_date": str(T0 + 90 * 86400), "max_connections": "2", "active_cons": "0"}})
        if a in LISTS:
            return self.send(LISTS[a])
        if a in ("get_short_epg", "get_simple_data_table"):
            return self.send(schedule(q.get("stream_id", ""), a == "get_short_epg"))
        if a == "get_vod_info":
            return self.send({"info": {"plot": "قصة الفيلم", "genre": "دراما", "duration": "01:40:00"}})
        if a == "get_series_info":
            return self.send({"info": {"plot": "قصة المسلسل"}, "episodes": {str(s): [
                {"id": f"{s}{e:03}", "episode_num": e, "title": f"الحلقة {e}", "container_extension": "mkv", "info": {"duration": "00:45:00"}} for e in range(1, 13)] for s in (1, 2)}})
        return self.send([])


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", PORT), H).serve_forever()
