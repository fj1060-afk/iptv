"""Updating the Windows app from inside it: ask GitHub for the latest release, download it, check it, and
put it in place of this one. No GUI here. Nothing about the user or the subscription is sent."""
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
import zipfile

VERSION = "1.2.0"                     # a release's tag is this with a "v" before it (the build checks)
REPO = "fj1060-afk/iptv"
API = f"https://api.github.com/repos/{REPO}/releases/latest"
FILES = f"https://github.com/{REPO}/releases/download/"       # downloads from nowhere else
PAGE = f"https://github.com/{REPO}/releases/latest"
# The owner's public key (RSA 3072). Its other half is only on the owner's computer: tools/sign_release.py
PUBLIC_KEY = 0xb017db5f83da236f83191d24f93c37b0f691daaa27689706e70b41f285f076777bf9980b8270297d9febcba419fb54e408935cd7b3cc8fa0f67ace5fd48fc97b7a9a4f14d5879331f2c673ddc0c83b17aa8b9b17c6a75bb393c841df90361c7cfd4619901e2e4a1fe65bafa4a47e68c13a6bdd6cc56a9d205816ab834ccdc8c1ba06b43d4b65fab82459f788a6b321e9b8be9571c6347a0596919ad9bd88ea63d3e018f4f88c4a0b032c25b0a0215288db5d23467ead1363d50e14d971bb8948f879f11c6575f272232ee4b5367d5ee2dea023b0ffce7a5665862aac693d121776a19a2b214c16c54fa6826caf560ed4971cb283f68c758d18f55aa912a63c493b3a053a8c5af9c3faa3ccde5ef0629bdcbd6ccbf2e8b531ef3eea2781e7e554d33452fa5c1dcd5402dac8bb58eec9420d00200c48ef816cf252d7647ae4d1956532dbf005617948a16cc06c1824f4996f016b81012402527541bf574729d9acdc309e9563e041389e16b6c134fbeb8a656a858ee45800a7255516a05c858cef
ASSET, EXE = "LiteIPTV-win64.zip", "LiteIPTV.exe"
MAX_ZIP, MAX_FILES = 600 << 20, 2 << 30


_work_lock = threading.Lock()


class UpdateError(Exception):
    """With a message for the user."""


def parse(v):
    m = re.fullmatch(r"v?(\d{1,4})\.(\d{1,4})(?:\.(\d{1,4}))?", str(v or "").strip())
    return tuple(int(x or 0) for x in m.groups()) if m else None


def message(version, size, sha):
    return f"LiteIPTV update\n{version}\n{size}\n{sha}\n".encode()


def padded(msg, n):
    """The SHA-256 of `msg` as RSA signs it (PKCS #1 v1.5), as a number."""
    t = bytes.fromhex("3031300d060960864801650304020105000420") + hashlib.sha256(msg).digest()
    return int.from_bytes(b"\x00\x01" + b"\xff" * ((n.bit_length() + 7) // 8 - len(t) - 3) + b"\x00" + t, "big")


def signed(version, size, sha, sig):
    """Whether `sig` (hex) is the owner's signature of exactly this version and file."""
    if not re.fullmatch(r"[0-9a-f]{1,1024}", sig or "") or PUBLIC_KEY.bit_length() < 2048:
        return False
    s = int(sig, 16)
    return 0 < s < PUBLIC_KEY and pow(s, 65537, PUBLIC_KEY) == padded(message(version, size, sha), PUBLIC_KEY)


def _open(url, timeout):
    return urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "LiteIPTV"}), timeout=timeout)


def check():
    """-> {version, notes, url, size, sha} when a newer release is out, else None."""
    try:
        with _open(API, 20) as r:
            d = json.loads(r.read(1 << 20))
    except urllib.error.HTTPError as e:
        if e.code == 404:                       # nothing released yet
            return None
        raise
    v = parse(d.get("tag_name"))
    if not v or v <= parse(VERSION):
        return None
    version, assets = ".".join(map(str, v)), d.get("assets") or ()
    sig = next((a.get("browser_download_url") or "" for a in assets if a.get("name") == ASSET + ".sig"), "")
    if not sig.startswith(FILES):               # not signed yet: nobody is told about it
        return None
    for a in assets:
        sha = re.fullmatch(r"sha256:([0-9a-f]{64})", a.get("digest") or "")
        url = a.get("browser_download_url") or ""
        if a.get("name") == ASSET and sha and url.startswith(FILES) and 0 < a.get("size", 0) <= MAX_ZIP:
            with _open(sig, 20) as r:
                if not signed(version, a["size"], sha[1], r.read(2000).decode("ascii", "replace").strip()):
                    raise UpdateError("نزل إصدار بدون توقيع صحيح، فما بنركّبه")
            return {"version": version, "notes": (d.get("body") or "").strip()[:1500], "url": url,
                    "size": a["size"], "sha": sha[1]}
    return None


def app_folder():
    """Where the built app lives; None when run from its source."""
    return os.path.dirname(os.path.abspath(sys.executable)) if getattr(sys, "frozen", False) else None


def can_write(folder):
    p = os.path.join(folder, ".update-test")
    try:
        with open(p, "w"):
            pass
        os.remove(p)
        return True
    except OSError:
        return False


def fetch(info, work, progress=lambda part: None, stop=lambda: False):
    """Download and unpack into `work`. -> the folder holding the new version."""
    with _work_lock:
        clean(work)
        os.makedirs(work, exist_ok=True)
        return _fetch(info, work, progress, stop)


def _fetch(info, work, progress, stop):
    if shutil.disk_usage(work).free < info["size"] * 5:
        raise UpdateError("المساحة الفاضية في الجهاز ما تكفي للتحديث")
    z, h, got = os.path.join(work, "new.zip"), hashlib.sha256(), 0
    with _open(info["url"], 30) as r, open(z, "wb") as f:
        while True:
            b = r.read(1 << 18)
            if not b:
                break
            if stop():
                raise UpdateError("أوقفت التحديث")
            got += len(b)
            if got > info["size"]:
                break
            h.update(b)
            f.write(b)
            progress(got / info["size"])
    if got != info["size"] or h.hexdigest() != info["sha"]:
        raise UpdateError("الملف ما وصل كامل أو وصل متغيّر، فما ركّبناه. جرّب مرة ثانية")
    new = os.path.join(work, "new")
    unpack(z, new)
    os.remove(z)
    return new


def unpack(path, to):
    root = os.path.abspath(to)
    with zipfile.ZipFile(path) as z:
        if sum(i.file_size for i in z.infolist()) > MAX_FILES:
            raise UpdateError("ملف التحديث غير سليم")
        for i in z.infolist():
            if not os.path.abspath(os.path.join(root, i.filename.replace("\\", "/"))).startswith(root + os.sep):
                raise UpdateError("ملف التحديث غير سليم")
        z.extractall(root)
    if not os.path.isfile(os.path.join(root, EXE)) or not os.path.isdir(os.path.join(root, "_internal")):
        raise UpdateError("ملف التحديث غير سليم")


def _env():
    return dict(os.environ, PYINSTALLER_RESET_ENVIRONMENT="1")      # a program of its own, not a child of this one


def start_install(new, folder):
    """The new version puts itself in place once this one has closed (a running program can't be replaced)."""
    subprocess.Popen([os.path.join(new, EXE), "--finish-update", folder, str(os.getpid())], cwd=new, env=_env(), close_fds=True)


def _wait_for(pid, seconds):
    import ctypes
    k = ctypes.windll.kernel32
    k.OpenProcess.restype = ctypes.c_void_p
    h = k.OpenProcess(0x00100000, False, pid)
    if h:
        k.WaitForSingleObject(ctypes.c_void_p(h), int(seconds * 1000))
        k.CloseHandle(ctypes.c_void_p(h))


def _move(a, b, seconds=8):
    """Rename, patiently: an antivirus may hold a new file for a moment."""
    end = time.monotonic() + seconds
    while True:
        try:
            return os.rename(a, b)
        except OSError:
            if time.monotonic() > end:
                raise
            time.sleep(0.3)


def install(new, folder, pid=0):
    """Replace the app in `folder`. The copying is done beside the old files, which are only renamed once
    everything is ready; if any step fails the old version is put back."""
    names = sorted(os.listdir(new))
    if EXE not in names or not os.path.isfile(os.path.join(folder, EXE)):
        raise UpdateError("مكان البرنامج غير معروف")
    at = lambda n, end="": os.path.join(folder, n + end)  # noqa: E731
    moved, placed = [], []
    try:
        for n in names:
            clean(at(n, ".new"))
            src = os.path.join(new, n)
            (shutil.copytree if os.path.isdir(src) else shutil.copy2)(src, at(n, ".new"))
        if pid:
            _wait_for(pid, 30)
        for n in names:
            clean(at(n, ".old"))
            if os.path.exists(at(n)):
                _move(at(n), at(n, ".old"))
                moved.append(n)
            _move(at(n, ".new"), at(n))
            placed.append(n)
    except (OSError, shutil.Error) as e:
        for n in placed:
            clean(at(n))
        for n in moved:
            _move(at(n, ".old"), at(n))
        for n in names:
            clean(at(n, ".new"))
        raise UpdateError("ما قدرنا نبدّل ملفات البرنامج، ورجّعنا نسختك السابقة") from e


def start_app(folder):
    subprocess.Popen([os.path.join(folder, EXE)], cwd=folder, env=_env(), close_fds=True)


def clean(path):
    if os.path.isdir(path):
        shutil.rmtree(path, ignore_errors=True)
    elif os.path.exists(path):
        try:
            os.remove(path)
        except OSError:
            pass


def tidy(work, folder):
    """After an update: what it left behind."""
    if not _work_lock.acquire(False):          # one is being downloaded right now
        return
    try:
        clean(work)
    finally:
        _work_lock.release()
    for n in (EXE, "_internal", "vlc"):
        for end in (".old", ".new"):
            clean(os.path.join(folder, n + end))
