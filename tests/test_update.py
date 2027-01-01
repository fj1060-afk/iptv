"""The in-app update: what is accepted, and that a failed one leaves the old version in place."""
import hashlib
import io
import json
import os
import sys
import zipfile

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import update  # noqa: E402


def _zip(files):
    b = io.BytesIO()
    with zipfile.ZipFile(b, "w") as z:
        for n, t in files.items():
            z.writestr(n, t)
    return b.getvalue()


GOOD = _zip({"LiteIPTV.exe": "new", "_internal/a.dll": "new a", "vlc/x/y.dll": "new y"})


def _release(tag="v99.1", data=GOOD, **asset):
    a = dict(name=update.ASSET, size=len(data), digest="sha256:" + hashlib.sha256(data).hexdigest(),
             browser_download_url=update.FILES + "v99.1/" + update.ASSET)
    return {"tag_name": tag, "body": "notes", "assets": [dict(a, **asset)]}


def _serve(monkeypatch, rel, data=GOOD):
    monkeypatch.setattr(update, "_open", lambda url, t: io.BytesIO(json.dumps(rel).encode() if url == update.API else data))


def test_versions():
    assert update.parse("v1.10.0") > update.parse("1.9") > update.parse("v1.2.3")
    assert update.parse(update.VERSION) and update.parse("latest") is None and update.parse("v1.2-beta") is None


def test_only_a_newer_checked_file_from_our_page(monkeypatch):
    _serve(monkeypatch, _release())
    assert update.check()["version"] == "99.1.0"
    for rel in (_release("v" + update.VERSION), _release("v0.1"), _release("beta"), _release(digest=None),
                _release(name="other.zip"), _release(browser_download_url="https://github.com/someone/else/a.zip"),
                _release(browser_download_url="http://example.com/a.zip"), {"tag_name": "v99.1", "assets": []}, {}):
        _serve(monkeypatch, rel)
        assert update.check() is None


@pytest.mark.parametrize("got", [GOOD[:-5], GOOD + b"x", GOOD[:-1] + b"?", b""])
def test_damaged_download_is_refused(monkeypatch, tmp_path, got):
    _serve(monkeypatch, _release(), got)
    with pytest.raises(update.UpdateError):
        update.fetch(update.check(), str(tmp_path / "w"))


@pytest.mark.parametrize("files", [{"LiteIPTV.exe": "x", "_internal/a": "x", "../evil.txt": "x"}, {"readme.txt": "x"}])
def test_wrong_zip_is_refused(monkeypatch, tmp_path, files):
    data = _zip(files)
    _serve(monkeypatch, _release(data=data), data)
    with pytest.raises(update.UpdateError):
        update.fetch(update.check(), str(tmp_path / "w"))
    assert not (tmp_path / "evil.txt").exists() and not (tmp_path / "w" / "evil.txt").exists()


def _old(tmp_path):
    d = tmp_path / "app"
    for n, t in {"LiteIPTV.exe": "old", "_internal/a.dll": "old a", "_internal/gone.dll": "old", "vlc/x/y.dll": "old y", "mine.txt": "keep"}.items():
        (d / n).parent.mkdir(parents=True, exist_ok=True)
        (d / n).write_text(t)
    return d


def _files(d):
    return {p.relative_to(d).as_posix(): p.read_text() for p in d.rglob("*") if p.is_file()}


def test_install(monkeypatch, tmp_path):
    _serve(monkeypatch, _release())
    d, parts = _old(tmp_path), []
    new = update.fetch(update.check(), str(tmp_path / "w"), parts.append)
    update.install(new, str(d))
    update.tidy(str(tmp_path / "w"), str(d))
    assert parts[-1] == 1 and not (tmp_path / "w").exists()
    assert _files(d) == {"LiteIPTV.exe": "new", "_internal/a.dll": "new a", "vlc/x/y.dll": "new y", "mine.txt": "keep"}


@pytest.mark.parametrize("at", range(6))
def test_failure_puts_the_old_version_back(monkeypatch, tmp_path, at):
    _serve(monkeypatch, _release())
    d = _old(tmp_path)
    before, new = _files(d), update.fetch(update.check(), str(tmp_path / "w"))
    real, n = update._move, [0]

    def move(a, b, seconds=0):
        n[0] += 1
        if n[0] == at + 1:
            raise OSError("in use")
        return real(a, b, 0)
    monkeypatch.setattr(update, "_move", move)
    with pytest.raises(update.UpdateError):
        update.install(new, str(d))
    assert _files(d) == before
