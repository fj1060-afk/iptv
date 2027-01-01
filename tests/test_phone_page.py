"""The phone page's own encryption (android/.../Secure.kt), run by a real JavaScript engine and opened here
with Python's library. PHONE_SEALED=FILE also writes samples for SecureTest.kt to open."""
import base64
import hashlib
import hmac
import json
import os
import re
import shutil
import subprocess

import pytest

SRC = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "android/app/src/main/java/com/liteiptv/tv")


def _mac(k, m):
    return hmac.new(k, m, hashlib.sha256).digest()


def _open(key, sealed):
    b = base64.b64decode(sealed)
    n, body, seal = b[:16], b[16:-32], b[-32:]
    assert hmac.compare_digest(seal, _mac(_mac(key, b"seal"), n + body))
    k = _mac(key, b"text")
    return bytes(c ^ _mac(k, n + (i // 32).to_bytes(4, "big"))[i % 32] for i, c in enumerate(body)).decode()


@pytest.mark.skipif(not shutil.which("node"), reason="needs node")
def test_page_seals_what_the_tv_opens():
    with open(os.path.join(SRC, "Secure.kt"), encoding="utf-8") as f:
        js = re.search(r'const val JS = """(.*?)"""', f.read(), re.S)[1]
    texts = ["", "a", "mode=xtream&server=h.tv&user=u&pass=p", "x" * 31, "x" * 32, "x" * 33, "كلمة-سر✓", "y" * 5000]
    js += f"""
var out=[],T={json.dumps(texts)};
T.forEach(function(t,i){{var k=("0"+(i*17+3).toString(16)).slice(-2).repeat(16);out.push([k,seal(k,t),seal(k,t)])}});
console.log(JSON.stringify({{out:out,sha:[0,1,55,56,63,64,65,1000].map(function(n){{return Array.from(sha(new Uint8Array(n).fill(97)))}})}}))"""
    r = json.loads(subprocess.run(["node", "-e", js], capture_output=True, check=True).stdout)
    for n, h in zip((0, 1, 55, 56, 63, 64, 65, 1000), r["sha"]):
        assert bytes(h) == hashlib.sha256(b"a" * n).digest(), n
    for t, (k, a, b) in zip(texts, r["out"]):
        assert _open(bytes.fromhex(k), a) == t == _open(bytes.fromhex(k), b) and a != b
    if os.environ.get("PHONE_SEALED"):
        with open(os.environ["PHONE_SEALED"], "w", encoding="utf-8") as f:
            f.writelines(f"{k} {a} {t}\n" for t, (k, a, _b) in zip(texts, r["out"]) if t and " " not in t)


def test_page_sends_nothing_in_the_open():
    with open(os.path.join(SRC, "Phone.kt"), encoding="utf-8") as f:
        page = f.read()
    assert re.findall(r"body:(\w+\([^)]*)", page) == ["seal(k,d.toString("] and "location.hash" in page
