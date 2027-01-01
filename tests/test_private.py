"""Nothing personal in the project's files. On the owner's computer it also looks for the real subscription,
computer and user names. It names the file and the kind of thing found, never the value."""
import getpass
import os
import re
import socket
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, ROOT)
import iptv_core as core  # noqa: E402

GENERAL = {
    "email address": rb"[\w.+-]+@(?!example\.)[\w-]+\.(?:com|net|org|sa|me|io)\b",
    "home network address": rb"\b192\.168\.(?!0\.0\b|1\.(?:1|50|51)\b)\d{1,3}\.\d{1,3}\b",
    "user folder": rb"[A-Za-z]:[\\/]+Users[\\/]+\w+",
    "key": rb"ghp_\w{20}|github_pat_\w{20}|BEGIN [A-Z ]*PRIVATE KEY",
}


def _mine():
    out = {"computer name": socket.gethostname()}
    if len(getpass.getuser()) > 5:                     # shorter ones are ordinary words
        out["windows user"] = getpass.getuser()
    s = core.load_settings()                           # through the app: the password is stored encrypted
    for a in [s, *(s.get("accounts") or [])]:
        x = a.get("xtream") or {}
        out.setdefault("server", re.sub(r"^\w+://", "", x.get("server") or "").split("/")[0].split(":")[0])
        for k in ("username", "password"):
            out[f"{k} {len(out)}"] = x.get(k) or ""
        out[f"list link {len(out)}"] = a.get("m3u") if isinstance(a.get("m3u"), str) else ""
        out[f"server {len(out)}"] = re.sub(r"^\w+://", "", x.get("server") or "").split("/")[0].split(":")[0]
    return {k: v.lower().encode() for k, v in out.items() if len(v) > 4 and v not in ("127.0.0.1", "localhost")}


def _found(data, mine):
    low = data.lower()
    return [k for k, v in mine.items() if v in low] + [k for k, r in GENERAL.items() if b"\0" not in data[:4000] and re.search(r, data)]


def test_it_would_notice():
    assert _found(b"x http://my.server.tv:80/ y", {"server": b"my.server.tv"}) == ["server"]
    assert _found(b"someone" + b"@" + b"mail.com", {}) == ["email address"]


def test_nothing_personal_in_the_files():
    names = subprocess.run(["git", "ls-files", "-z", "--cached", "--others", "--exclude-standard"], cwd=ROOT, capture_output=True,
                           check=True).stdout.decode("utf-8").split("\0")
    mine, bad = _mine(), []
    for n in filter(None, names):
        p = os.path.join(ROOT, n)
        if os.path.isfile(p):
            with open(p, "rb") as f:
                bad += [f"{n}: {k}" for k in _found(f.read(), mine)]
    assert not bad, bad
