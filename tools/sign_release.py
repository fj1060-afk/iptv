"""Signing a release, on the owner's computer only. The app installs an update only when it carries this
signature, so a stolen GitHub account alone cannot send people a program.

  python tools/sign_release.py new-key            once: makes the key and puts its public half in update.py
  python tools/sign_release.py sign 1.2.0         after GitHub has built the release: signatures/v1.2.0.sig
  python tools/sign_release.py backup FILE        a copy of the key, locked with a password you choose
  python tools/sign_release.py restore FILE

The key is kept outside the project, encrypted for this Windows user. Without it no update can be signed."""
import getpass
import hashlib
import json
import os
import re
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, ROOT)
import iptv_core as core  # noqa: E402
import update  # noqa: E402

FOLDER = os.path.join(os.environ.get("APPDATA") or os.path.expanduser("~"), "LiteIPTV-signing")
KEY = os.path.join(FOLDER, "key.bin")


def openssl(*args, data=b"", **env):
    return subprocess.run(["openssl", *args], input=data, stdout=subprocess.PIPE, check=True, env=dict(os.environ, **env)).stdout


def save(pem):
    os.makedirs(FOLDER, exist_ok=True)
    with open(KEY, "xb") as f:                     # never over a key that exists
        f.write(core._dpapi(pem, True))


def load():
    with open(KEY, "rb") as f:
        return core._dpapi(f.read(), False)


def numbers(pem):
    t = openssl("rsa", "-noout", "-text", data=pem).decode().replace("\r", "")

    def part(name):
        return int(re.sub(r"[\s:]", "", re.search(name + r":\s*\n((?:\s+[0-9a-f:]+\n)+)", t)[1]), 16)
    return part("modulus"), part("privateExponent")


def sign(version, size, sha, pem):
    n, d = numbers(pem)
    return "%x" % pow(update.padded(update.message(version, size, sha), n), d, n)


def main(a):
    if a == ["new-key"]:
        pem = openssl("genrsa", "3072")
        line = "PUBLIC_KEY = 0x%x" % numbers(pem)[0]
        save(pem)
        p = os.path.join(ROOT, "update.py")
        with open(p, encoding="utf-8", newline="") as f:
            s = f.read()
        with open(p, "w", encoding="utf-8", newline="") as f:
            f.write(re.sub(r"(?m)^PUBLIC_KEY = .*$", line, s, count=1))
        print("made; now keep a backup:  python tools/sign_release.py backup FILE")
    elif len(a) == 2 and a[0] == "sign" and update.parse(a[1]):
        v = ".".join(map(str, update.parse(a[1])))
        git = lambda *x: subprocess.run(["git", *x], cwd=ROOT, capture_output=True, text=True, check=True).stdout.split()  # noqa: E731
        there = git("ls-remote", "origin", f"refs/tags/v{v}")
        if not there or there[0] != git("rev-parse", f"refs/tags/v{v}")[0]:
            sys.exit(f"the tag v{v} on GitHub is not the one made here: not signed")
        with update._open(f"https://api.github.com/repos/{update.REPO}/releases/tags/v{v}", 20) as r:
            asset = next(x for x in json.load(r)["assets"] if x["name"] == update.ASSET)
        h, size = hashlib.sha256(), 0
        with update._open(asset["browser_download_url"], 60) as r:
            while b := r.read(1 << 20):
                h.update(b)
                size += len(b)
        if size != asset["size"] or "sha256:" + h.hexdigest() != asset["digest"]:
            sys.exit("the download is not what GitHub describes: not signed")
        sig = sign(v, size, h.hexdigest(), load())
        if not update.signed(v, size, h.hexdigest(), sig):
            sys.exit("this key does not match PUBLIC_KEY in update.py")
        out = os.path.join(ROOT, "signatures", f"v{v}.sig")
        os.makedirs(os.path.dirname(out), exist_ok=True)
        with open(out, "w", newline="\n") as f:
            f.write(sig + "\n")
        print("signed:", out, "- commit and push it, GitHub adds it to the release")
    elif len(a) == 2 and a[0] == "backup":
        pw = getpass.getpass("password for the backup: ")
        if len(pw) < 10 or pw != getpass.getpass("again: "):
            sys.exit("they differ, or it is shorter than 10 letters")
        with open(a[1], "xb") as f:
            f.write(openssl("pkcs8", "-topk8", "-v2", "aes-256-cbc", "-iter", "600000", "-passout", "env:LITE_PW", data=load(), LITE_PW=pw))
    elif len(a) == 2 and a[0] == "restore":
        with open(a[1], "rb") as f:
            save(openssl("rsa", "-passin", "env:LITE_PW", data=f.read(), LITE_PW=getpass.getpass("password: ")))
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main(sys.argv[1:])
