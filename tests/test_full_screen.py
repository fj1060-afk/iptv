"""The picture really fills the window in full screen, and comes back to its size after it."""
import json
import os
import subprocess
import sys

import pytest

pytest.importorskip("PySide6")
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SCRIPT = """
import json, sys
import app as A
from PySide6.QtCore import QEventLoop, Qt, QTimer
def wait(ms):
    l = QEventLoop(); QTimer.singleShot(ms, l.quit); l.exec()
q = A.QApplication([]); q.setLayoutDirection(Qt.RightToLeft); q.setStyle("Fusion"); A.apply_scale(q, 1.15)
w = A.MainWindow(); w.resize(1360, 820); w.root.setCurrentWidget(w.shell); w.show(); w.pages.setCurrentWidget(w.live); wait(300)
w.current = A.core.Item("live", "a", "http://127.0.0.1/a.ts", "c")
def size():
    wait(250); v = w.live.video; return [v.width(), v.height(), w.width(), w.height(), w.live.controls.height()]
out = {"start": size()}
w.live.controls.btn_full.click(); out["full"] = size()
w.live.controls.btn_full.click(); out["back"] = size()
w.live.toggle_lists(); out["no lists"] = size(); w.live.toggle_lists(); out["lists"] = size()
w.set_theater(True); wait(100); w.set_theater(False); w.pages.setCurrentWidget(w.vod); wait(100); w.pages.setCurrentWidget(w.live); out["after a film"] = size()
w.resize(1800, 900); wait(100); w.resize(1360, 820); out["resized"] = size()
print("SIZES" + json.dumps(out)); sys.stdout.flush()
import os; os._exit(0)
"""


def test_picture_fills_the_screen_and_comes_back(tmp_path):
    r = subprocess.run([sys.executable, "-B", "-c", SCRIPT], cwd=ROOT, capture_output=True, text=True, encoding="utf-8", timeout=60,
                       env=dict(os.environ, APPDATA=str(tmp_path), QT_QPA_PLATFORM="offscreen", PYTHONPATH=ROOT, PYTHONIOENCODING="utf-8"))
    line = next((x for x in r.stdout.splitlines() if x.startswith("SIZES")), None)
    assert line, r.stderr[-1500:]
    s = json.loads(line[5:])
    vw, vh, ww, wh, bar = s["full"]
    assert vw >= ww - 2 and vh >= wh - bar - 2, s
    assert s["start"] == s["back"] == s["lists"] == s["after a film"] == s["resized"], s
    assert s["no lists"][0] > s["start"][0] and s["no lists"][1] > s["start"][1] * 1.2, s
