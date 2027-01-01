"""LiteIPTV - مشغل IPTV خفيف لويندوز (Xtream Codes / M3U)."""
import datetime
import functools
import hashlib
import html
import math
import re
import os
import subprocess
import sys
import threading
import time
from collections import OrderedDict, deque

# ---- لو مكتبة VLC مرفقة مع البرنامج (النسخة المستقلة) نستخدمها ----
_HERE = os.path.dirname(sys.executable if getattr(sys, "frozen", False) else os.path.abspath(__file__))
_BUNDLED_VLC = os.path.join(_HERE, "vlc")
if os.path.isfile(os.path.join(_BUNDLED_VLC, "libvlc.dll")):
    os.environ["PYTHON_VLC_LIB_PATH"] = os.path.join(_BUNDLED_VLC, "libvlc.dll")
    os.environ["PYTHON_VLC_MODULE_PATH"] = os.path.join(_BUNDLED_VLC, "plugins")
    if hasattr(os, "add_dll_directory"):
        os.add_dll_directory(_BUNDLED_VLC)

try:
    import vlc
except Exception:  # noqa: BLE001
    vlc = None

from PySide6.QtCore import QAbstractListModel, QBuffer, QByteArray, QEvent, QEventLoop, QModelIndex, QObject, QPoint, QPointF, QRect, QRectF, \
    QSize, Qt, QTimer, QUrl, QVariantAnimation, Signal
from PySide6.QtGui import QColor, QCursor, QFont, QFontMetrics, QIcon, QImage, QImageReader, QKeySequence, QLinearGradient, \
    QPainter, QPainterPath, QPen, QPixmap, QRadialGradient, QShortcut, QTransform
from PySide6.QtNetwork import QNetworkAccessManager, QNetworkReply, QNetworkRequest
from PySide6.QtSvg import QSvgRenderer
from PySide6.QtGui import QAction, QActionGroup, QDesktopServices, QFontDatabase
from PySide6.QtWidgets import QWidgetAction
from PySide6.QtWidgets import QApplication, QButtonGroup, QComboBox, QDialog, QFileDialog, QFrame, QGridLayout, \
    QHBoxLayout, QCheckBox, QLabel, QLineEdit, QListView, QMainWindow, QMenu, QMessageBox, QProgressBar, QPushButton, QScrollArea, \
    QSizePolicy, QSlider, QSplitter, QStackedWidget, QStyle, QStyledItemDelegate, QToolButton, QVBoxLayout, QWidget

import iptv_core as core
import fixtures
import leagues
import today
import update

APP_NAME = "LiteIPTV"

# ------------------------------------------------------------------ theme
# "Glass" identity: the picture comes first, the UI is a quiet graphite layer over it.
# White is the main action (dark text on it), one soft blue (HI) marks what is selected or verified,
# red only means live. Radii are large and controls are pills.
# V3 palette (design guide V3): near-black, graphite surfaces, white for the main action with dark
# text on it, red only for live.
BG, SURF, SURF2, LINE = "#09090b", "#16171c", "#22242c", "#34353f"
TXT, MUTED, DIM = "#f5f5f7", "#c6c8d0", "#9a9ca6"
ACC, ON_ACC, HI, BLUE, RED, GOLD = "#ffffff", "#09090b", "#8ad4ff", "#8ad4ff", "#ff545d", "#ffc14d"
GREEN = "#34c38f"
REDF = "#d92d3c"      # recording tag (white text, 4.8:1)
FONT_UI, FONT_NUM = "IBM Plex Sans Arabic", "Inter"

ALL, FAV, RECENT, CONTINUE = "الكل", "المفضلة", "آخر المشاهدات", "متابعة المشاهدة"

_QSS_T = f"""
* {{ color: {TXT}; font-size: 10pt; outline: 0; }}
QMainWindow, #shell, #pages {{ background: {BG}; }}
QToolTip {{ background: {SURF2}; color: {TXT}; border: 1px solid {LINE}; padding: 4px 8px; border-radius: 8px; }}
#nav {{ background: {BG}; }}
#navpill {{ background: {SURF}; border: 1px solid {LINE}; border-radius: 24px; }}
QPushButton#sidebtn {{ background: transparent; border: 0; border-radius: 12px; padding: 9px 14px; text-align: left; font-weight: 600; }}   /* Qt mirrors it: the right side in Arabic */
QPushButton#sidebtn:hover {{ background: {SURF2}; }}
QPushButton#sidebtn:checked {{ background: {ACC}; color: {ON_ACC}; }}
#wordmark {{ font-family: '{FONT_NUM}'; font-size: 15pt; font-weight: 600; color: {TXT}; }}
#navclock {{ font-family: '{FONT_NUM}'; font-size: 14pt; font-weight: 600; color: {TXT}; }}
QToolButton#navbtn {{ border: none; border-radius: 19px; padding: 8px 20px; color: {TXT}; font-size: 10.5pt; font-weight: 500; }}
QToolButton#navbtn:hover {{ background: {SURF2}; }}
QToolButton#navbtn:checked {{ background: {ACC}; color: {ON_ACC}; font-weight: 700; }}
QPushButton#navicon {{ background: transparent; border: none; border-radius: 19px; padding: 0; }}
QPushButton#navicon:hover {{ background: {SURF2}; }}
#panel, #card {{ background: {SURF}; border: 1px solid #1d2029; border-radius: 22px; }}
QLabel#h1 {{ font-size: 20pt; font-weight: 700; color: white; }}
QLabel#hero {{ font-size: 24pt; font-weight: 700; color: white; }}
#praycard {{ background: rgba(22,23,28,0.82); border: 1px solid {LINE}; border-radius: 22px; }}
#praycard:hover, #praycard:focus {{ border-color: {ACC}; }}
#praycell {{ background: rgba(255,255,255,0.06); border-radius: 12px; }}
#praycell[on="true"] {{ background: {ACC}; }}
QLabel#prayname {{ color: {MUTED}; }}
QLabel#praytime {{ font-family: '{FONT_NUM}'; font-weight: 600; }}
QLabel#prayname[on="true"], QLabel#praytime[on="true"] {{ color: {ON_ACC}; font-weight: 700; }}
#setrow {{ background: {SURF2}; border: 1px solid {SURF2}; border-radius: 13px; }}
#setrow:hover, #setrow:focus {{ border-color: {ACC}; }}
QLabel#h2 {{ font-size: 12.5pt; font-weight: 700; color: white; }}
QLabel#h3 {{ font-size: 10.5pt; font-weight: 600; color: white; }}
QLabel#muted {{ color: {MUTED}; }}
QLabel#dim {{ color: {DIM}; font-size: 9pt; }}
QLabel#live {{ background: {RED}; color: {ON_ACC}; border-radius: 9px; padding: 1px 9px; font-size: 8pt; font-weight: 700; }}
QLabel#badge {{ background: {SURF2}; color: {MUTED}; border-radius: 10px; padding: 3px 11px; font-size: 9pt; }}
QLabel#error {{ color: {RED}; }}
QLineEdit {{ background: {SURF2}; border: 1px solid {LINE}; border-radius: 16px; padding: 9px 14px;
    selection-background-color: {HI}; selection-color: {ON_ACC}; }}
QLineEdit:focus {{ border-color: {HI}; }}
QListView {{ background: transparent; border: none; }}
QPushButton {{ background: {SURF2}; border: 1px solid {LINE}; border-radius: 18px; padding: 9px 20px; }}
QPushButton:hover {{ background: #252935; border-color: #3a3f4b; }}
QPushButton:disabled {{ color: {DIM}; }}
QPushButton#primary {{ background: {ACC}; border: none; color: {ON_ACC}; font-weight: 700; padding: 10px 26px; }}
QPushButton#primary:hover {{ background: #e6e8ec; }}
QPushButton#primary:disabled {{ background: {SURF2}; color: {MUTED}; }}
QPushButton#ghost {{ background: transparent; border: none; padding: 7px; border-radius: 18px; }}
QPushButton#ghost:hover {{ background: {SURF2}; }}
QPushButton#playbtn {{ background: {ACC}; border: none; border-radius: 21px; padding: 0; }}
QPushButton#playbtn:hover {{ background: #e6e8ec; }}
QPushButton#chip {{ border-radius: 17px; padding: 7px 18px; background: {SURF2}; }}
QPushButton#chip:checked {{ background: {ACC}; border-color: {ACC}; color: {ON_ACC}; font-weight: 700; }}
QPushButton#seg {{ border-radius: 15px; padding: 8px 16px; background: transparent; border: none; color: {MUTED}; }}
QPushButton#seg:checked {{ background: {ACC}; color: {ON_ACC}; font-weight: 700; }}
#segbox {{ background: {SURF2}; border-radius: 18px; }}
QSlider::groove:horizontal {{ height: 4px; background: {LINE}; border-radius: 2px; }}
QSlider::sub-page:horizontal {{ background: white; border-radius: 2px; }}
QSlider::add-page:horizontal {{ background: {LINE}; border-radius: 2px; }}
QSlider::handle:horizontal {{ background: white; width: 14px; height: 14px; margin: -5px 0; border-radius: 7px; }}
QScrollBar:vertical {{ background: transparent; width: 8px; margin: 4px 1px; }}
QScrollBar::handle:vertical {{ background: #2e323d; border-radius: 3px; min-height: 36px; }}
QScrollBar::handle:vertical:hover {{ background: #464b57; }}
QScrollBar::add-line, QScrollBar::sub-line {{ height: 0; width: 0; }}
QScrollBar::add-page, QScrollBar::sub-page {{ background: none; }}
QScrollBar:horizontal {{ height: 0; }}
QSplitter::handle {{ background: transparent; }}
QSplitter::handle:hover {{ background: rgba(138,212,255,0.30); border-radius: 3px; }}
QProgressBar {{ background: {LINE}; border: none; border-radius: 2px; max-height: 4px; min-height: 4px; }}
QProgressBar::chunk {{ background: white; border-radius: 2px; }}
QComboBox {{ background: {SURF2}; border: 1px solid {LINE}; border-radius: 16px; padding: 7px 14px 7px 30px; }}
QComboBox:hover {{ border-color: {HI}; }}
QComboBox QAbstractItemView {{ background: {SURF2}; border: 1px solid {LINE}; selection-background-color: {HI}; selection-color: {ON_ACC}; }}
QComboBox::drop-down {{ border: none; width: 20px; }}
#controls {{ background: {SURF}; border-bottom-left-radius: 22px; border-bottom-right-radius: 22px; }}
QMenu {{ background: {SURF2}; border: 1px solid {LINE}; border-radius: 14px; padding: 6px; }}
QMenu::item {{ padding: 7px 48px 7px 24px; border-radius: 9px; }}   /* RTL: the 48px side is where the sub-menu arrow sits */
QMenu::item:selected {{ background: {SURF}; color: {HI}; }}
QMenu::item:disabled {{ color: {DIM}; }}
QMenu::separator {{ height: 1px; background: {LINE}; margin: 5px 8px; }}
QMenu::indicator {{ width: 14px; height: 14px; }}
QDialog {{ background: {SURF}; }}
QScrollArea, #scrollinner {{ background: {BG}; border: none; }}
QCheckBox {{ spacing: 10px; }}
QCheckBox::indicator {{ width: 18px; height: 18px; border-radius: 6px; border: 1px solid #3a3f4b; background: {SURF2}; }}
QCheckBox::indicator:checked {{ background: {HI}; border-color: {HI}; }}
QPushButton#qnone, QPushButton#qok, QPushButton#qbad {{ border: none; border-radius: 10px; padding: 3px 11px; font-size: 8.5pt; font-weight: 600; min-height: 20px; background: {SURF2}; }}
QPushButton#qnone {{ color: {MUTED}; }}
QPushButton#qok {{ color: #bfe7ff; background: rgba(138,212,255,0.16); }}
QPushButton#qbad {{ color: {GOLD}; background: rgba(255,193,77,0.14); }}
QPushButton#qnone:hover, QPushButton#qok:hover, QPushButton#qbad:hover {{ background: {LINE}; }}
QPushButton:focus {{ outline: none; }}
QListView:focus {{ border: none; }}
#mvcell {{ background: #000; border: 2px solid {LINE}; border-radius: 16px; }}
#mvcell[active="true"] {{ border-color: white; }}
#mvhead {{ background: {SURF}; border-top-left-radius: 14px; border-top-right-radius: 14px; }}
QLabel#rec {{ background: {REDF}; color: white; border-radius: 9px; padding: 1px 9px; font-size: 8pt; font-weight: 700; }}
#loginbg {{ background: {BG}; }}
#logincard {{ background: {SURF}; border: 1px solid {LINE}; border-radius: 28px; }}
#shelf {{ background: {SURF}; border: 1px solid #1d2029; border-radius: 22px; }}
QFrame#airing {{ background: rgba(255,255,255,0.05); border-radius: 16px; }}
QPushButton#toggle {{ background: transparent; border: none; text-align: right; }}
QLabel#time {{ font-size: 13pt; font-weight: 700; }}
"""


UI = {"scale": 1.0}   # text size chosen in the account page


def px(v):
    """A size in pixels scaled with the chosen text size."""
    return int(round(v * UI["scale"]))


def _svg_file(name, color, path_d):
    """Small icon files for style sheets (they need a file, not a pixmap)."""
    import tempfile
    path = os.path.join(tempfile.gettempdir(), f"LiteIPTV_{name}.svg")
    try:
        with open(path, "w", encoding="utf-8") as f:
            f.write(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="{color}" '
                    f'stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"><path d="{path_d}"/></svg>')
    except OSError:
        return ""
    return path.replace("\\", "/")


def _arrow_file():
    return _svg_file("chevron", MUTED, "M6 9l6 6 6-6")


def make_qss(scale):
    qss = re.sub(r"(\d+(?:\.\d+)?)pt", lambda m: f"{float(m.group(1)) * scale:.1f}pt", _QSS_T)
    check = _svg_file("check", ON_ACC, "M5 12.5l4.5 4.5L19 7.5")
    if check:
        qss += f"\nQCheckBox::indicator:checked {{ image: url({check}); }}"
    qss += (f"\nQPushButton#qnone, QPushButton#qok, QPushButton#qbad {{ font-family: '{FONT_NUM}'; }}"
            f"\nQLabel#num, QLabel#time {{ font-family: '{FONT_NUM}'; }}")
    arrow = _arrow_file()
    if arrow:
        qss += (f"\nQComboBox::down-arrow {{ image: url({arrow}); width: 14px; height: 14px; }}"
                "\nQComboBox::drop-down { subcontrol-origin: padding; subcontrol-position: center left; width: 26px; }")
    return qss


QSS = make_qss(1.0)


def iso(text):
    """Keep Latin names ("beIN SPORTS 1 :") in their own order inside the right-to-left UI."""
    return "\u200f\u2068" + (text or "") + "\u2069" if text else ""   # RLM keeps the line itself right-to-left


def elide(fm, text, width):
    return iso(fm.elidedText(text or "", Qt.ElideRight, width))

# ------------------------------------------------------------------ icons (رسومات بسيطة خاصة بالبرنامج)
ICONS = {
    "live": '<rect x="2.5" y="6.5" width="19" height="13" rx="3"/><path d="M8 2.5l4 4 4-4"/>',
    "movie": '<rect x="3" y="3" width="18" height="18" rx="3"/>'
             '<path d="M7.5 3v18M16.5 3v18M3 8h4.5M3 16h4.5M16.5 8H21M16.5 16H21"/>',
    "series": '<path d="M12 3l9 5-9 5-9-5 9-5z"/><path d="M3 13l9 5 9-5"/>',
    "user": '<circle cx="12" cy="8" r="4"/><path d="M4 21c0-4.2 3.6-6.5 8-6.5s8 2.3 8 6.5"/>',
    "search": '<circle cx="11" cy="11" r="7"/><path d="M20.5 20.5l-4.2-4.2"/>',
    "play": '<path d="M7 4.5v15l12.5-7.5z" fill="currentColor"/>',
    "pause": '<path d="M7 4.5h3.5v15H7zM13.5 4.5H17v15h-3.5z" fill="currentColor" stroke="none"/>',
    "full": '<path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5"/>',
    "star": '<path d="M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1-4.4-4.3 6.1-.9z"/>',
    "starf": '<path d="M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1-4.4-4.3 6.1-.9z" fill="currentColor"/>',
    "up": '<path d="M6 15l6-6 6 6"/>',
    "chevr": '<path d="M9 6l6 6-6 6"/>',
    "chevl": '<path d="M15 6l-6 6 6 6"/>',
    "down": '<path d="M6 9l6 6 6-6"/>',
    "vol": '<path d="M4 9.5h3.5L12 5.5v13l-4.5-4H4z" fill="currentColor"/><path d="M15.5 9a4 4 0 010 6M18 6.5a7.5 7.5 0 010 11"/>',
    "mute": '<path d="M4 9.5h3.5L12 5.5v13l-4.5-4H4z" fill="currentColor"/><path d="M16 9.5l5 5M21 9.5l-5 5"/>',
    "back": '<path d="M5 12h14M13 6l6 6-6 6"/>',
    "refresh": '<path d="M20 11a8 8 0 10-2.3 5.7"/><path d="M20 4v7h-7"/>',
    "clock": '<circle cx="12" cy="12" r="8.5"/><path d="M12 7.5V12l3 2"/>',
    "logout": '<path d="M14 4h4a2 2 0 012 2v12a2 2 0 01-2 2h-4"/><path d="M10 16l-4-4 4-4M6 12h10"/>',
    "tv": '<rect x="3" y="5" width="18" height="12" rx="2"/><path d="M8 21h8"/>',
    "rec": '<circle cx="12" cy="12" r="6" fill="currentColor" stroke="none"/>',
    "gear": '<circle cx="12" cy="12" r="3"/><path d="M12 2.5v3M12 18.5v3M2.5 12h3M18.5 12h3M5.3 5.3l2.1 2.1M16.6 16.6l2.1 2.1M5.3 18.7l2.1-2.1M16.6 7.4l2.1-2.1"/>',
    "close": '<path d="M6 6l12 12M18 6L6 18"/>',
    "list": '<path d="M9 6h11M9 12h11M9 18h11"/><circle cx="4.5" cy="6" r="1" fill="currentColor"/><circle cx="4.5" cy="12" r="1" fill="currentColor"/><circle cx="4.5" cy="18" r="1" fill="currentColor"/>',
    "archive": '<path d="M3.5 12a8.5 8.5 0 108.5-8.5c-2.6 0-4.6 1-6.2 2.7"/><path d="M5 3v4h4"/><path d="M12 8v4l2.5 1.5"/>',
    "multi": '<rect x="2.5" y="4" width="8.5" height="7" rx="1.5"/><rect x="13" y="4" width="8.5" height="7" rx="1.5"/><rect x="2.5" y="13" width="8.5" height="7" rx="1.5"/><rect x="13" y="13" width="8.5" height="7" rx="1.5"/>',
    "plus": '<path d="M12 5v14M5 12h14"/>',
    "more": '<circle cx="5.5" cy="12" r="1.6" fill="currentColor"/><circle cx="12" cy="12" r="1.6" fill="currentColor"/><circle cx="18.5" cy="12" r="1.6" fill="currentColor"/>',
    "grid": '<rect x="4" y="4" width="6.5" height="6.5" rx="1.5"/><rect x="13.5" y="4" width="6.5" height="6.5" rx="1.5"/>'
            '<rect x="4" y="13.5" width="6.5" height="6.5" rx="1.5"/><rect x="13.5" y="13.5" width="6.5" height="6.5" rx="1.5"/>',
}


@functools.lru_cache(maxsize=256)
def svg_pixmap(name, color, size):
    body = ICONS[name].replace("currentColor", color)
    svg = (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="{color}" '
           f'stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">{body}</svg>')
    dpr = QApplication.instance().devicePixelRatio()
    pm = QPixmap(int(size * dpr), int(size * dpr))
    pm.fill(Qt.transparent)
    p = QPainter(pm)
    QSvgRenderer(QByteArray(svg.encode())).render(p)
    p.end()
    pm.setDevicePixelRatio(dpr)
    return pm


def signal_pixmap(bars, color, size=16, off="#3a3f4b"):
    """The identity's mark: four rising bars, `bars` of them lit (quality: 4K=4, 1080=3, 720=2, less=1)."""
    dpr = QApplication.instance().devicePixelRatio()
    w, h = size * 18 / 16, size
    pm = QPixmap(int(w * dpr), int(h * dpr))
    pm.fill(Qt.transparent)
    pm.setDevicePixelRatio(dpr)
    p = QPainter(pm)
    p.setRenderHint(QPainter.Antialiasing)
    p.setPen(Qt.NoPen)
    bw = w / 6
    for i in range(4):
        bh = h * (0.4 + 0.2 * i)
        p.setBrush(QColor(color if i < bars else off))
        p.drawRoundedRect(QRectF(i * (w - bw) / 3, h - bh, bw, bh), bw / 3, bw / 3)
    p.end()
    return pm


def bars_for(height):
    return 4 if height >= 1800 else 3 if height >= 1000 else 2 if height >= 700 else 1


def brand_pixmap(size):
    """App logo: three dark signal bars on a rounded orange square."""
    dpr = QApplication.instance().devicePixelRatio()
    pm = QPixmap(int(size * dpr), int(size * dpr))
    pm.fill(Qt.transparent)
    pm.setDevicePixelRatio(dpr)
    p = QPainter(pm)
    p.setRenderHint(QPainter.Antialiasing)
    p.setPen(Qt.NoPen)
    p.setBrush(QColor(ACC))
    p.drawRoundedRect(QRectF(0, 0, size, size), size * 0.25, size * 0.25)
    p.setBrush(QColor(ON_ACC))
    u = size / 26
    for x, y, hh in ((3, 15, 7), (9.5, 10, 12), (16, 4, 18)):
        p.drawRoundedRect(QRectF((x + 1) * u, (y + 0.5) * u, 4 * u, hh * u), 1.5 * u, 1.5 * u)
    p.end()
    return pm


def icon(name, color=MUTED, active=None, size=22):
    ic = QIcon()
    ic.addPixmap(svg_pixmap(name, color, size), QIcon.Normal, QIcon.Off)
    ic.addPixmap(svg_pixmap(name, active or color, size), QIcon.Normal, QIcon.On)
    return ic


def ghost(name, tip="", size=20, color=TXT):
    b = QPushButton()
    b.setObjectName("ghost")
    b.setIcon(icon(name, color, size=size))
    b.setIconSize(QSize(size, size))
    b.setToolTip(tip)
    b.setCursor(Qt.PointingHandCursor)
    return b


class ElideLabel(QLabel):
    """One-line label that shortens itself with … instead of being cut off; full text in the tooltip."""

    def __init__(self, text=""):
        super().__init__()
        self._full = ""
        self.setTextFormat(Qt.PlainText)
        self.setSizePolicy(QSizePolicy.Ignored, QSizePolicy.Preferred)
        self.setText(text)

    def setText(self, text):
        self._full = text or ""
        self._elide()

    def text(self):
        return self._full

    def sizeHint(self):
        m = self.contentsMargins()
        return QSize(self.fontMetrics().horizontalAdvance(self._full) + m.left() + m.right() + 2,
                     super().sizeHint().height())

    def minimumSizeHint(self):
        return QSize(0, super().minimumSizeHint().height())

    def resizeEvent(self, e):
        super().resizeEvent(e)
        self._elide()

    def changeEvent(self, e):
        super().changeEvent(e)
        if e.type() in (QEvent.FontChange, QEvent.StyleChange):
            self._elide()

    def _elide(self):
        m = self.contentsMargins()
        w = self.width() - m.left() - m.right()
        key = (w, self._full, self.font().key())
        if getattr(self, "_elided_for", None) == key:   # layouts resize labels all the time, mostly to the same width
            return
        self._elided_for = key
        shown = self.fontMetrics().elidedText(self._full, Qt.ElideRight, max(0, w)) if w > 0 else self._full
        QLabel.setText(self, shown)
        tip = self._full if shown != self._full else ""
        self.setToolTip(f"<p>{html.escape(tip)}</p>" if "<" in tip else tip)   # tooltips also guess HTML


def menu_header(menu, text):
    """Section title inside a menu (QMenu.addSection draws no text under style sheets)."""
    if menu.actions():
        menu.addSeparator()
    lb = QLabel(text)
    lb.setTextFormat(Qt.PlainText)
    lb.setStyleSheet(f"color:{HI}; font-weight:700; padding:6px 24px 4px 24px; background:transparent;")
    act = QWidgetAction(menu)
    act.setDefaultWidget(lb)
    act.setEnabled(False)
    menu.addAction(act)


def label(text="", obj=None, wrap=False, elide=False):
    lb = ElideLabel(text) if elide else QLabel(text)
    lb.setTextFormat(Qt.PlainText)      # names and EPG text come from the server: never render them as HTML
    if obj:
        lb.setObjectName(obj)
    lb.setWordWrap(wrap)
    return lb


def fmt_ms(ms):
    s = max(0, int(ms // 1000))
    h, m, s = s // 3600, s % 3600 // 60, s % 60
    return f"{h}:{m:02d}:{s:02d}" if h else f"{m:02d}:{s:02d}"


def hhmm(ts):
    return datetime.datetime.fromtimestamp(ts).strftime("%H:%M")


def recordings_dir():
    d = os.path.join(os.path.expanduser("~"), "Videos", APP_NAME)
    os.makedirs(d, exist_ok=True)
    return d


def safe_name(s):
    return "".join(c if c.isalnum() or c in " -_" else "_" for c in s).strip()[:60] or "channel"


def account_key(acc):
    if acc.get("mode") == "xtream":
        x = acc["xtream"]
        return f"x|{x['server'].lower().rstrip('/')}|{x['username']}"
    return f"m|{acc.get('m3u', '')}"


def account_name(acc):
    if acc.get("mode") == "xtream":
        x = acc["xtream"]
        host = x["server"].split("//")[-1].split("/")[0]
        return f"{x['username']} @ {host}"
    src = acc.get("m3u", "")
    return "M3U · " + (os.path.basename(src) if not src.lower().startswith("http") else src.split("//")[-1][:40])


def repolish(w):
    w.style().unpolish(w)
    w.style().polish(w)


# ------------------------------------------------------------------ background jobs
class _Job(QObject):
    done = Signal(object, object)


class _Batches(QObject):
    """Results that arrive bit by bit from a worker thread, delivered on the GUI thread."""
    batch = Signal(object)
    done = Signal(object)


_jobs = set()


def ar_minutes(n):
    """Arabic counts: دقيقة، دقيقتين، 3 دقائق، 15 دقيقة"""
    return "دقيقة" if n == 1 else "دقيقتين" if n == 2 else f"{n} دقائق" if 3 <= n <= 10 else f"{n} دقيقة"


def settle_gc():
    """Lists and the guide are hundreds of thousands of long-lived objects. Python's full garbage
    collection walks all of them every so often and the window stops for that long (0.1 s here,
    several times that on a laptop). Moving what is loaded out of its reach makes those passes free;
    objects still go away as usual when nothing refers to them."""
    import gc
    gc.freeze()


def run_async(fn, cb):
    """Run fn() in a thread, then cb(result, error) on the GUI thread."""
    job = _Job()
    _jobs.add(job)

    def finish(res, err):
        _jobs.discard(job)
        cb(res, err)

    job.done.connect(finish, Qt.QueuedConnection)

    def work():
        try:
            res, err = fn(), None
        except Exception as e:  # noqa: BLE001
            res, err = None, e
        try:
            job.done.emit(res, err)
        except RuntimeError:                # the window closed meanwhile
            pass

    threading.Thread(target=work, daemon=True).start()


def dark_frame(win):
    """Windows draws the title bar itself, white by default. Ask for a dark one (Windows 10 20H1+)
    and, on Windows 11, for the app's own colors."""
    if not sys.platform.startswith("win"):
        return
    try:
        import ctypes
        hwnd = ctypes.c_void_p(int(win.winId()))
        def put(attr, value):
            v = ctypes.c_int(value)
            return ctypes.windll.dwmapi.DwmSetWindowAttribute(hwnd, attr, ctypes.byref(v), 4) == 0
        bgr = lambda h: QColor(h).red() | (QColor(h).green() << 8) | (QColor(h).blue() << 16)  # noqa: E731
        if not put(20, 1):          # DWMWA_USE_IMMERSIVE_DARK_MODE
            put(19, 1)              # same, older Windows 10 builds
        put(35, bgr(BG))            # caption color (Windows 11)
        put(34, bgr(LINE))          # border color
        put(36, bgr(TXT))           # title text color
    except Exception:  # noqa: BLE001 - cosmetic only
        pass


class DarkDialog(QDialog):
    def showEvent(self, e):
        dark_frame(self)
        super().showEvent(e)


def qtag(h, fps=0):
    """Compact quality tag: 1080p, or 1080p50 when the stream really moves at 48+ frames."""
    return f"{h}p{fps}" if fps >= 48 else f"{h}p"


def no_results(q, sp=None):
    q = q if len(q) <= 40 else q[:40] + "…"
    return f"ما لقينا شي باسم:\n{iso(q)}\n\nجرّب جزء من الاسم، أو اكتبه بالإنجليزي"


class EmptyState(QWidget):
    """Centered message for empty lists, loading and errors, with an optional retry button."""

    def __init__(self):
        super().__init__()
        lay = QVBoxLayout(self)
        lay.addStretch(1)
        self.lbl = label("", "muted", wrap=True)
        self.lbl.setAlignment(Qt.AlignCenter)
        lay.addWidget(self.lbl)
        self.btn = QPushButton("  حاول مرة ثانية")
        self.btn.setIcon(icon("refresh", TXT, size=16))
        self.btn.setCursor(Qt.PointingHandCursor)
        self.btn.hide()
        self.btn.clicked.connect(self._retry)
        lay.addWidget(self.btn, 0, Qt.AlignHCenter)
        lay.addStretch(1)
        self._cb = None

    def setText(self, text):
        self.lbl.setText(text)
        self.btn.hide()
        self._cb = None

    def text(self):
        return self.lbl.text()

    def setAlignment(self, a):
        self.lbl.setAlignment(a)

    def show_retry(self, cb):
        self._cb = cb
        self.btn.setText("  حاول مرة ثانية")
        self.btn.setIcon(icon("refresh", TXT, size=16))
        self.btn.show()

    def show_action(self, text, cb):
        self.show_retry(cb)
        self.btn.setText(text)
        self.btn.setIcon(QIcon())

    def _retry(self):
        cb, self._cb = self._cb, None
        self.btn.hide()
        if cb:
            cb()


# ------------------------------------------------------------------ images (logos / posters)
class ImageCache(QObject):
    """Logos and posters. Painting only ever reads memory: reading the disk, decoding and scaling
    run on worker threads (big provider logos take tens of ms each to decode, which froze
    scrolling when it happened in paint). Downloads go newest-first, so the rows on screen load
    before the ones scrolled past."""
    loaded = Signal(str)
    _ready = Signal(object, object)           # (key, QImage or None), from a worker thread

    ACTIVE = 6                                # downloads at once
    MAX_IMAGE = 8 * 1024 * 1024               # a logo/poster is never this big: stop the download
    MAX_DISK, KEEP_DISK = 400 << 20, 250 << 20

    def __init__(self):
        super().__init__()
        from concurrent.futures import ThreadPoolExecutor
        self.nam = QNetworkAccessManager(self)
        self.mem, self.weight = OrderedDict(), 0
        gb = core.memory_gb()
        self.limit = (40 if gb < 4.5 else 64 if gb < 9 else 96) << 20     # a screen of posters is 10-25 MB
        self.failed = set()
        self.loading = set()                  # keys being read or decoded
        self.waiting = {}                     # url -> keys that want it once it is downloaded
        self.queue = OrderedDict()            # urls to download, newest last
        self.active = 0
        self.pool = ThreadPoolExecutor(max_workers=2, thread_name_prefix="images")
        self.dir = core.app_dir("cache")
        self._ready.connect(self._on_ready, Qt.QueuedConnection)
        threading.Thread(target=self._prune, daemon=True).start()

    def _path(self, url):
        return os.path.join(self.dir, hashlib.md5(url.encode()).hexdigest())

    def get(self, url, w, h, fill=False):
        if not url or not url.lower().startswith("http"):
            return None
        key = (url, w, h, fill)
        pm = self.mem.get(key)
        if pm is not None:
            self.mem.move_to_end(key)
            return pm
        if url in self.failed:
            return None
        if key in self.loading:
            if url in self.queue:
                self.queue.move_to_end(url)   # still wanted: to the front of the line
            return None
        if not core.safe_image_url(url):        # untrusted list: no file:, UNC or other local sources
            self.failed.add(url)
            return None
        self.loading.add(key)
        dpr = QApplication.instance().devicePixelRatio()
        self.pool.submit(self._from_disk, key, dpr)
        return None

    @staticmethod
    def _decode(data_or_path, w, h, fill, dpr):
        """Decode straight to the size it is drawn at (off the GUI thread)."""
        if isinstance(data_or_path, bytes):
            buf = QBuffer(); buf.setData(QByteArray(data_or_path)); buf.open(QBuffer.ReadOnly)
            r = QImageReader(buf)
        else:
            r = QImageReader(data_or_path)
        r.setAutoTransform(True)
        src = r.size()
        if src.isValid() and src.width() > 0 and src.height() > 0:
            tw, th = int(w * dpr), int(h * dpr)
            k = (max if fill else min)(tw / src.width(), th / src.height())
            if k < 1:
                r.setScaledSize(QSize(max(1, round(src.width() * k)), max(1, round(src.height() * k))))
        img = r.read()
        return None if img.isNull() else img

    def _from_disk(self, key, dpr):
        url, w, h, fill = key
        path = self._path(url)
        img = None
        if os.path.exists(path):
            img = self._decode(path, w, h, fill, dpr)
            if img is not None:
                try:
                    os.utime(path)              # recently used: kept when the folder is trimmed
                except OSError:
                    pass
        # a picture's link may not reach the router or another device here: a list could use it to poke them
        self._ready.emit((key, dpr, img is None and core.inside_home(url)), img)

    def _on_ready(self, kdf, img):
        key, dpr, final = kdf
        url = key[0]
        if img is not None or final:
            self.loading.discard(key)
            if img is None:
                self.failed.add(url)            # downloaded, but not a picture we can read
                return
            self._store(key, img, dpr)
            self.loaded.emit(url)
            return
        # not on disk yet: download, newest request first
        self.waiting.setdefault(url, set()).add((key, dpr))
        self.queue[url] = None
        self.queue.move_to_end(url)
        while len(self.queue) > 150:
            old, _ = self.queue.popitem(last=False)
            for k, _d in self.waiting.pop(old, ()):
                self.loading.discard(k)       # asked again if it scrolls back into view
        self._pump()

    def drop_queue(self):
        """Another page: what was waiting to be downloaded for the one before is not wanted now (it is
        asked for again if it comes back into view)."""
        for url in self.queue:
            for k, _d in self.waiting.pop(url, ()):
                self.loading.discard(k)
        self.queue.clear()

    def _pump(self):
        while self.active < self.ACTIVE and self.queue:
            url, _ = self.queue.popitem(last=True)
            self.active += 1
            req = QNetworkRequest(QUrl(url))
            req.setHeader(QNetworkRequest.UserAgentHeader, core.USER_AGENT)
            req.setTransferTimeout(15000)
            req.setAttribute(QNetworkRequest.RedirectPolicyAttribute, QNetworkRequest.UserVerifiedRedirectPolicy)
            reply = self.nam.get(req)
            reply.redirected.connect(lambda to, r=reply: self._redirected(r, to))
            reply.downloadProgress.connect(lambda got, _t, r=reply: got > self.MAX_IMAGE and r.abort())
            reply.finished.connect(lambda r=reply, u=url: self._done(r, u))

    @staticmethod
    def _redirected(reply, to):
        to = reply.url().resolved(to).toString()
        if core.safe_image_url(to) and not core.inside_home(to, look_up=False):
            reply.redirectAllowed.emit()
        else:
            reply.abort()

    def _done(self, reply, url):
        self.active -= 1
        ok = reply.error() == QNetworkReply.NoError
        data = bytes(reply.readAll()) if ok else b""
        reply.deleteLater()
        wanted = self.waiting.pop(url, set())
        if not data:
            self.failed.add(url)
            for k, _d in wanted:
                self.loading.discard(k)
        elif wanted:
            self.pool.submit(self._from_net, url, data, wanted)
        self._pump()

    def _from_net(self, url, data, wanted):
        imgs = [(k, d, self._decode(data, k[1], k[2], k[3], d)) for k, d in wanted]
        if any(i is not None for _k, _d, i in imgs):
            try:
                with open(self._path(url), "wb") as f:
                    f.write(data)
            except OSError:
                pass
        for k, d, img in imgs:
            self._ready.emit((k, d, True), img)

    def _prune(self):
        """Keep the logo/poster folder from growing forever: drop the oldest files past 400 MB."""
        try:
            files = []
            for e in os.scandir(self.dir):
                if e.is_file():
                    st = e.stat()
                    files.append((st.st_mtime, st.st_size, e.path))
            total = sum(f[1] for f in files)
            if total <= self.MAX_DISK:
                return
            for _, size, path in sorted(files):
                os.remove(path)
                total -= size
                if total <= self.KEEP_DISK:
                    break
        except OSError:
            pass

    def _store(self, key, img, dpr):
        _, w, h, fill = key
        tw, th = int(w * dpr), int(h * dpr)
        if img.width() > tw * 1.05 or img.height() > th * 1.05 or (fill and (img.width() < tw or img.height() < th)):
            mode = Qt.KeepAspectRatioByExpanding if fill else Qt.KeepAspectRatio
            img = img.scaled(QSize(tw, th), mode, Qt.SmoothTransformation)
        pm = QPixmap.fromImage(img)
        pm.setDevicePixelRatio(dpr)
        size = lambda x: x.width() * x.height() * 4  # noqa: E731
        old = self.mem.pop(key, None)
        self.weight += size(pm) - (size(old) if old is not None else 0)
        self.mem[key] = pm
        while self.weight > self.limit and len(self.mem) > 1:
            self.weight -= size(self.mem.popitem(last=False)[1])
        return pm


# ------------------------------------------------------------------ models & delegates
class ListModel(QAbstractListModel):
    """A list for a view. With `page`, the view learns of its rows a part at a time as it is scrolled:
    Qt places every row it knows of, and 200,000 posters took a second with the window stopped."""

    def __init__(self, page=0):
        super().__init__()
        self.items, self.page, self.shown = [], page, 0

    def set_items(self, items):
        self.beginResetModel()
        self.items = list(items)
        self.shown = min(len(self.items), self.page or len(self.items))
        self.endResetModel()

    def rowCount(self, parent=QModelIndex()):
        return 0 if parent.isValid() else self.shown

    def canFetchMore(self, parent=QModelIndex()):
        return not parent.isValid() and self.shown < len(self.items)

    def fetchMore(self, parent=QModelIndex(), upto=0):
        n = min(len(self.items), max(upto, self.shown + self.page))
        if n > self.shown:
            self.beginInsertRows(QModelIndex(), self.shown, n - 1)
            self.shown = n
            self.endInsertRows()

    def reach(self, row):
        """The index of a row, made known to the view if it is not yet."""
        if row >= self.shown:
            self.fetchMore(upto=row + 50)
        return self.index(row)

    def data(self, idx, role=Qt.DisplayRole):
        if not idx.isValid():
            return None
        it = self.items[idx.row()]
        if role == Qt.UserRole:
            return it
        if role == Qt.DisplayRole:
            return it[0] if isinstance(it, tuple) else it.name
        return None


def _rounded(p, rect, radius, color):
    path = QPainterPath()
    path.addRoundedRect(QRectF(rect), radius, radius)
    p.fillPath(path, QColor(color))


class _Box:
    """Places boxes measured from the leading edge (the right side in Arabic)."""

    def __init__(self, rect, rtl):
        self.r, self.rtl = rect, rtl

    def __call__(self, x, y, w, h):
        if self.rtl:
            return QRect(self.r.right() - x - w + 1, self.r.top() + y, w, h)
        return QRect(self.r.left() + x, self.r.top() + y, w, h)

    def lead(self):
        return Qt.AlignAbsolute | (Qt.AlignRight if self.rtl else Qt.AlignLeft)


def _font(base, scale=1.0, bold=False):
    f = QFont(base)
    f.setPointSizeF(base.pointSizeF() * scale)
    f.setBold(bold)
    return f


class CategoryDelegate(QStyledItemDelegate):
    ICON = {"FAV": "starf", "RECENT": "clock", "CONTINUE": "play", "ALL": "grid"}

    def sizeHint(self, opt, idx):
        return QSize(100, px(42))

    def paint(self, p, opt, idx):
        name, count, special = idx.data(Qt.UserRole)
        p.save()
        p.setRenderHint(QPainter.Antialiasing)
        r = opt.rect.adjusted(6, 2, -6, -2)
        sel = bool(opt.state & QStyle.State_Selected)
        if sel:
            _rounded(p, r, 11, SURF2)
        elif opt.state & QStyle.State_MouseOver:
            _rounded(p, r, 11, SURF2)
        box = _Box(r, opt.direction == Qt.RightToLeft)
        x = 12
        if special:
            col = GOLD if special == "FAV" else (HI if sel else MUTED)
            p.drawPixmap(box(x, (r.height() - 16) // 2, 16, 16), svg_pixmap(self.ICON[special], col, 16))
            x += 26
        f = _font(opt.font, bold=sel)
        small = _font(opt.font, 0.85, True)
        cw = QFontMetrics(small).horizontalAdvance(str(count)) + 16
        tw = r.width() - x - cw - 18
        p.setFont(f)
        p.setPen(QColor("white" if sel else TXT))
        p.drawText(box(x, 0, tw, r.height()), box.lead() | Qt.AlignVCenter,
                   elide(QFontMetrics(f), name, tw))
        br = box(r.width() - cw - 8, (r.height() - 20) // 2, cw, 20)
        if not sel:
            _rounded(p, br, 10, SURF2)
        p.setFont(small)
        p.setPen(QColor(HI if sel else MUTED))
        p.drawText(br, Qt.AlignCenter, str(count))
        p.restore()


class ChannelDelegate(QStyledItemDelegate):
    def __init__(self, win):
        super().__init__()
        self.win = win

    def sizeHint(self, opt, idx):
        return QSize(100, px(56))

    def paint(self, p, opt, idx):
        it = idx.data(Qt.UserRole)
        p.save()
        p.setRenderHint(QPainter.Antialiasing)
        r = opt.rect.adjusted(6, 2, -6, -2)
        playing = self.win.current is not None and self.win.current.key == it.key
        if playing:
            _rounded(p, r, 14, SURF2)
        elif opt.state & QStyle.State_Selected:
            _rounded(p, r, 14, "#171a21")
        elif opt.state & QStyle.State_MouseOver:
            _rounded(p, r, 12, SURF2)
        box = _Box(r, opt.direction == Qt.RightToLeft)
        if playing:
            _rounded(p, box(0, 14, 3, r.height() - 28), 1.5, HI)

        small = _font(opt.font, 0.88)
        p.setFont(small)
        if playing and self.win.player.playing():
            # animated "sound" bars instead of the number on the channel that is playing
            t = time.time()
            cx = box(6, 0, 36, r.height()).center()
            for k in range(3):
                h = 5 + 9 * abs(math.sin(t * (5.2 + k * 1.7) + k * 1.3))
                _rounded(p, QRectF(cx.x() - 7 + k * 5, cx.y() + 7 - h, 3, h), 1.5, HI)
        else:
            p.setPen(QColor(HI if playing else DIM))
            p.drawText(box(6, 0, 36, r.height()), Qt.AlignCenter, str(it.num or ""))

        lr = box(46, (r.height() - 40) // 2, 40, 40)
        _rounded(p, lr, 12, SURF2 if not playing else "#2b2f39")
        pm = self.win.images.get(it.logo, 34, 34)
        if pm:
            sz = pm.deviceIndependentSize()
            p.drawPixmap(int(lr.center().x() - sz.width() / 2 + 1), int(lr.center().y() - sz.height() / 2 + 1), pm)
        else:
            p.setFont(_font(opt.font, 1.15, True))
            p.setPen(QColor(MUTED))
            p.drawText(lr, Qt.AlignCenter, it.name[:1].upper())

        x = 100
        fav = it.key in self.win.favs
        # trailing side: ★, ⟲, quality pills
        tx = 10
        if fav:
            p.drawPixmap(box(r.width() - tx - 16, (r.height() - 16) // 2, 16, 16), svg_pixmap("starf", GOLD, 16))
            tx += 22
        if it.extra.get("archive"):
            p.drawPixmap(box(r.width() - tx - 15, (r.height() - 15) // 2, 15, 15), svg_pixmap("archive", DIM, 15))
            tx += 21
        pill = _font(opt.font, 0.78, True)
        pill.setFamily(FONT_NUM)
        p.setFont(pill)
        fm = QFontMetrics(pill)
        pills = self.win.quality_pills(it)
        # narrow list: drop badges (quality first) so the name keeps at least ~110px
        while pills and r.width() - x - tx - sum(fm.horizontalAdvance(t) + 17 for t, _, _ in pills) < px(80):
            pills.pop(0)
        for txt, fg, bg in pills:
            pw = fm.horizontalAdvance(txt) + 12
            pr = box(r.width() - tx - pw, (r.height() - px(18)) // 2, pw, px(18))
            _rounded(p, pr, 6, bg)
            p.setPen(QColor(fg))
            p.drawText(pr, Qt.AlignCenter, txt)
            tx += pw + 5
        tw = r.width() - x - tx - 4
        now = self.win.epg_now(it)
        bold = _font(opt.font, bold=True)
        p.setFont(bold)
        p.setPen(QColor("white"))
        p.drawText(box(x, px(7) if now else 0, tw, px(22) if now else r.height()), box.lead() | Qt.AlignVCenter,
                   elide(QFontMetrics(bold), core.clean_name(it.name), tw))
        if now:
            p.setFont(small)
            p.setPen(QColor(MUTED))
            p.drawText(box(x, px(28), tw, px(18)), box.lead() | Qt.AlignVCenter,
                       elide(QFontMetrics(small), now["title"], tw))
        p.restore()


class PosterDelegate(QStyledItemDelegate):
    W, PH, H = 158, 237, 237

    def __init__(self, win):
        super().__init__()
        self.win = win

    def sizeHint(self, opt, idx):
        return QSize(self.W + 18, self.H + 12)

    def paint(self, p, opt, idx):
        it = idx.data(Qt.UserRole)
        p.save()
        p.setRenderHint(QPainter.Antialiasing)
        r = QRect(opt.rect.center().x() - self.W // 2, opt.rect.top() + 6, self.W, self.H)
        pr = QRect(r.left(), r.top(), self.W, self.PH)
        hover = bool(opt.state & (QStyle.State_MouseOver | QStyle.State_Selected))
        path = QPainterPath()
        path.addRoundedRect(QRectF(pr), 12, 12)
        p.fillPath(path, QColor(SURF2))
        pm = self.win.images.get(it.logo, self.W, self.PH, fill=True)
        p.setClipPath(path)
        if pm:
            sz = pm.deviceIndependentSize()
            p.drawPixmap(int(pr.center().x() - sz.width() / 2), int(pr.center().y() - sz.height() / 2), pm)
        else:
            p.fillRect(pr, QColor(SURF2))       # no poster: flat surface, the title carries it
            p.setFont(_font(opt.font, 1.05, True))
            p.setPen(QColor(MUTED))
            p.drawText(pr.adjusted(12, 12, -12, -12), Qt.AlignCenter | Qt.TextWordWrap, it.name)
        g = QLinearGradient(0, pr.bottom() - 96, 0, pr.bottom())
        g.setColorAt(0, QColor(9, 9, 11, 0))
        g.setColorAt(1, QColor(9, 9, 11, 235))
        p.fillRect(pr, g)
        p.setClipping(False)
        if hover:
            pen = p.pen()
            pen.setColor(QColor(ACC))
            pen.setWidthF(2.4)
            p.setPen(pen)
            p.drawPath(path)
        rtl = opt.direction == Qt.RightToLeft
        box = _Box(pr, rtl)
        small = _font(opt.font, 0.85, True)
        if it.rating:
            p.setFont(small)
            txt = f"★ {it.rating}"
            bw = QFontMetrics(small).horizontalAdvance(txt) + 14
            br = box(8, 8, bw, 20)
            _rounded(p, br, 10, "#d907090d")
            p.setPen(QColor(GOLD))
            p.drawText(br, Qt.AlignCenter, txt)
        if it.key in self.win.positions:
            pos, length = self.win.positions[it.key]
            bar = QRect(pr.left() + 12, pr.bottom() - 8, pr.width() - 24, 4)
            _rounded(p, bar, 2, "#b3000000")
            done = QRect(bar)
            done.setWidth(max(4, int(bar.width() * min(1, pos / max(length, 1)))))
            if rtl:
                done.moveRight(bar.right())
            _rounded(p, done, 2, ACC)
        if it.key in self.win.favs:
            p.drawPixmap(box(pr.width() - 26, 8, 18, 18), svg_pixmap("starf", GOLD, 18))
        bold = _font(opt.font, bold=True)
        p.setFont(bold)
        p.setPen(QColor("white" if hover else TXT))
        fm = QFontMetrics(bold)
        small2 = _font(opt.font, 0.85)
        yh = QFontMetrics(small2).height() if it.year else 0
        tb = _Box(QRect(pr.left() + 12, pr.bottom() - 14 - yh - fm.height(), self.W - 24, yh + fm.height()), rtl)
        if pm:                                     # without a picture the name is already in the middle
            p.drawText(tb(0, 0, self.W - 24, fm.height()), tb.lead() | Qt.AlignVCenter, elide(fm, it.name, self.W - 24))
        if yh:
            p.setFont(small2)
            p.setPen(QColor(MUTED))
            p.drawText(tb(0, fm.height(), self.W - 24, yh), tb.lead() | Qt.AlignVCenter, it.year)
        p.restore()


class EpisodeDelegate(QStyledItemDelegate):
    def __init__(self, win):
        super().__init__()
        self.win = win

    def sizeHint(self, opt, idx):
        return QSize(100, px(66))

    def paint(self, p, opt, idx):
        it = idx.data(Qt.UserRole)
        p.save()
        p.setRenderHint(QPainter.Antialiasing)
        r = opt.rect.adjusted(0, 3, -6, -3)
        _rounded(p, r, 14, "#252935" if opt.state & QStyle.State_MouseOver else SURF2)
        box = _Box(r, opt.direction == Qt.RightToLeft)
        nr = box(12, (r.height() - 38) // 2, 38, 38)
        _rounded(p, nr, 19, LINE)
        bold = _font(opt.font, bold=True)
        p.setFont(bold)
        p.setPen(QColor("white"))
        p.drawText(nr, Qt.AlignCenter, str(it.num))
        tw = r.width() - 64 - 60
        p.drawText(box(64, 10, tw, 22), box.lead() | Qt.AlignVCenter,
                   elide(QFontMetrics(bold), it.name, tw))
        p.setFont(_font(opt.font, 0.88))
        p.setPen(QColor(MUTED))
        sub = it.extra.get("duration") or ""
        if it.key in self.win.positions:
            sub = (sub + "  ·  " if sub else "") + f"وصلت إلى {fmt_ms(self.win.positions[it.key][0])}"
        p.drawText(box(64, 33, tw, 18), box.lead() | Qt.AlignVCenter, sub)
        p.drawPixmap(box(r.width() - 42, (r.height() - 22) // 2, 22, 22), svg_pixmap("play", ACC, 22))
        p.restore()


def more_ahead(view, model):
    """Bring the next part of a long list before its end is reached."""
    bar = view.verticalScrollBar()
    bar.valueChanged.connect(lambda v: v > bar.maximum() - 3 * bar.pageStep() and model.canFetchMore() and model.fetchMore())


def make_list(delegate, grid=False):
    v = QListView()
    v.setItemDelegate(delegate)
    v.setMouseTracking(True)
    v.setVerticalScrollMode(QListView.ScrollPerPixel)
    v.verticalScrollBar().setSingleStep(24)
    v.setUniformItemSizes(True)
    v.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
    v.setSelectionMode(QListView.SingleSelection)
    v.setCursor(Qt.PointingHandCursor)
    if grid:
        v.setViewMode(QListView.IconMode)
        v.setResizeMode(QListView.Adjust)
        v.setMovement(QListView.Static)
        v.setWrapping(True)
        v.setSpacing(4)
    return v


# ------------------------------------------------------------------ player
def channel_hue(name):
    """A stable colour per channel, for cards that have no picture yet."""
    return int(hashlib.md5((name or "").encode("utf-8")).hexdigest()[:4], 16) % 360


class ShelfDelegate(QStyledItemDelegate):
    """A channel tile: picture or colour, quality, how far the programme has gone, name and what is on."""

    def __init__(self, win):
        super().__init__()
        self.win = win

    def sizeHint(self, opt, idx):
        return QSize(px(150), px(124))

    def paint(self, p, opt, idx):
        it = idx.data(Qt.UserRole)
        p.save()
        p.setRenderHint(QPainter.Antialiasing)
        r = opt.rect.adjusted(5, 2, -5, -2)
        th = QRectF(r.left(), r.top(), r.width(), px(74))
        path = QPainterPath()
        path.addRoundedRect(th, px(14), px(14))
        hue = channel_hue(it.name)
        g = QLinearGradient(th.topRight(), th.bottomLeft())
        g.setColorAt(0, QColor.fromHsl(hue, 100, 64))
        g.setColorAt(1, QColor.fromHsl(hue, 110, 20))
        p.fillPath(path, g)
        playing = self.win.current is not None and self.win.current.key == it.key
        if playing or opt.state & (QStyle.State_Selected | QStyle.State_MouseOver):
            p.setPen(QPen(QColor("white" if playing else "#a0ffffff"), 2))
            p.drawPath(path)
            p.setPen(Qt.NoPen)
        lg = self.win.images.get(it.logo, px(44), px(44))
        if lg:
            sz = lg.deviceIndependentSize()
            p.drawPixmap(QPointF(th.center().x() - sz.width() / 2, th.center().y() - sz.height() / 2), lg)
        else:
            f = _font(opt.font, 1.2, True)
            p.setFont(f)
            p.setPen(QColor(255, 255, 255, 235))
            p.drawText(th.adjusted(8, 0, -8, 0), Qt.AlignCenter,
                       elide(QFontMetrics(f), core.clean_name(it.name), int(th.width() - 16)))
        pills = self.win.quality_pills(it)
        if pills:
            f = _font(opt.font, 0.72, True)
            f.setFamily(FONT_NUM)
            p.setFont(f)
            txt = pills[-1][0]
            w = QFontMetrics(f).horizontalAdvance(txt) + 12
            pr = QRectF(th.right() - w - 6, th.top() + 6, w, px(17))
            _rounded(p, pr, px(8), "#8c000000")
            p.setPen(QColor("white"))
            p.drawText(pr, Qt.AlignCenter, txt)
        now = self.win.epg_now(it)
        if now:
            frac = max(0.0, min(1.0, (time.time() - now["start"]) / max(1, now["stop"] - now["start"])))
            p.save()
            p.setClipPath(path)
            p.fillRect(QRectF(th.left(), th.bottom() - 3, th.width(), 3), QColor(255, 255, 255, 64))
            w = th.width() * frac
            rtl = opt.direction == Qt.RightToLeft
            p.fillRect(QRectF(th.right() - w if rtl else th.left(), th.bottom() - 3, w, 3), QColor("white"))
            p.restore()
        box = _Box(r, opt.direction == Qt.RightToLeft)
        bold = _font(opt.font, 0.95, True)
        p.setFont(bold)
        p.setPen(QColor(TXT))
        y = int(th.height()) + px(6)
        p.drawText(box(2, y, r.width() - 4, px(20)), box.lead() | Qt.AlignVCenter,
                   elide(QFontMetrics(bold), core.clean_name(it.name), r.width() - 4))
        small = _font(opt.font, 0.82)
        p.setFont(small)
        p.setPen(QColor(MUTED))
        sub = now["title"] if now else (it.num and f"قناة {it.num}") or ""
        p.drawText(box(2, y + px(20), r.width() - 4, px(18)), box.lead() | Qt.AlignVCenter,
                   elide(QFontMetrics(small), str(sub), r.width() - 4))
        p.restore()


class Shelf(QFrame):
    """«قنواتك»: favourites (or the last watched) as tiles under the picture, one click away."""

    def __init__(self, win):
        super().__init__()
        self.win = win
        self.setObjectName("shelf")
        lay = QVBoxLayout(self)
        lay.setContentsMargins(14, 10, 14, 8)
        lay.setSpacing(6)
        top = QHBoxLayout()
        self.heading = label("قنواتك", "h3")
        top.addWidget(self.heading)
        top.addStretch(1)
        more = QPushButton("كل القنوات")
        more.setObjectName("link")
        more.setCursor(Qt.PointingHandCursor)
        more.setStyleSheet(f"QPushButton#link {{ background: transparent; border: none; color: #bfe7ff; padding: 4px 6px; }}"
                           "QPushButton#link:hover { text-decoration: underline; }")
        more.clicked.connect(win.open_switcher)
        top.addWidget(more)
        lay.addLayout(top)
        self.model = ListModel()
        self.view = make_list(ShelfDelegate(win))
        self.view.setFlow(QListView.LeftToRight)
        self.view.setWrapping(False)
        self.view.setHorizontalScrollMode(QListView.ScrollPerPixel)
        self.view.setVerticalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.view.setFixedHeight(px(128))
        self.view.setModel(self.model)
        self.view.clicked.connect(lambda i: win.play(i.data(Qt.UserRole)))
        self.view.activated.connect(lambda i: win.play(i.data(Qt.UserRole)))
        lay.addWidget(self.view)

    def refresh(self, live):
        favs = live.special_items("FAV")
        items = favs or live.special_items("RECENT")
        self.heading.setText("قنواتك" if favs else "شاهدتها مؤخراً")
        self.model.set_items(items[:30])
        self.setVisible(bool(items) and not live.theater)
        for it in items[:8]:          # what is on now, for the first tiles (one small request each, once)
            self.win._load_epg(it)


class VideoWidget(QFrame):
    double_clicked = Signal()
    clicked = Signal()

    def __init__(self):
        super().__init__()
        self.setAttribute(Qt.WA_NativeWindow, True)
        self.setAttribute(Qt.WA_DontCreateNativeAncestors, True)
        self.setStyleSheet("background:#000;")
        self.setMinimumSize(320, 180)
        self.setSizePolicy(QSizePolicy.Expanding, QSizePolicy.Expanding)
        lay = QVBoxLayout(self)
        self.msg = QLabel()
        self.msg.setTextFormat(Qt.PlainText)
        self.msg.setAlignment(Qt.AlignCenter)
        self.msg.setWordWrap(True)
        self.msg.setStyleSheet(f"color:{MUTED}; font-size:{12 * UI['scale']:.1f}pt; background:transparent;")
        lay.addWidget(self.msg)

    def mouseDoubleClickEvent(self, e):
        self.double_clicked.emit()

    def mousePressEvent(self, e):
        self.clicked.emit()


_VLC = {"inst": None, "error": ""}
_vlc_lock = threading.Lock()


def vlc_options(settings):
    """libVLC start options. Video options must go here: per-channel (media) options don't reach the
    video output (measured: ":deinterlace-mode" on a media had no effect, on the instance it did)."""
    opts = ["--no-video-title-show", "--quiet", "--http-reconnect", f"--http-user-agent={core.USER_AGENT}"]
    if settings.get("deinterlace", True):
        # interlaced channels (1080i/576i, common for sports) carry 50 motions a second; the default
        # turns them into 25 frames, yadif2x into 50. Progressive channels are left alone (-1 = auto).
        opts += ["--deinterlace=-1", "--deinterlace-mode=yadif2x"]
    lang = settings.get("audio_lang", "ar")
    if lang:                                   # a stream with several sounds starts with this one
        opts.append("--audio-language=" + {"ar": "ar,ara,arabic", "en": "en,eng,english"}.get(lang, lang))
    if settings.get("subs_on"):
        opts.append("--sub-language=" + {"ar": "ar,ara,arabic", "en": "en,eng,english"}.get(settings.get("subs_lang", "ar"), "ar"))
    if settings.get("upscale") and sys.platform.startswith("win"):
        opts.append("--d3d11-upscale-mode=super")
    return opts


def vlc_instance():
    """One libVLC instance shared by every player (main + multi-view)."""
    with _vlc_lock:
        if _VLC["inst"] is None and not _VLC["error"]:
            if vlc is None:
                _VLC["error"] = "مكتبة VLC غير موجودة.\nثبّت VLC نسخة 64-bit من videolan.org"
            else:
                try:
                    _VLC["opts"] = vlc_options(core.load_settings())
                    _VLC["inst"] = vlc.Instance(_VLC["opts"])
                    if _VLC["inst"] is None:          # an older VLC that doesn't know an option: start plain
                        _VLC["opts"] = vlc_options({"deinterlace": False})
                        _VLC["inst"] = vlc.Instance(_VLC["opts"])
                    if _VLC["inst"] is None:
                        raise RuntimeError("libVLC")
                except Exception as e:  # noqa: BLE001
                    _VLC["inst"] = None
                    _VLC["error"] = f"تعذر تشغيل VLC:\n{e}"
    return _VLC["inst"]


def index_vlc():
    """VLC reads every plugin file to see what it does, unless an index lies beside them; with one it starts
    four times faster and takes 25 MB less. The index goes by the files' times, which unzipping changes, so
    it is made here, once, on the computer it is used on."""
    gen, plug = os.path.join(_BUNDLED_VLC, "vlc-cache-gen.exe"), os.path.join(_BUNDLED_VLC, "plugins")
    mark = os.path.join(_BUNDLED_VLC, "index.txt")
    try:
        if not os.path.isfile(gen):
            return
        now = str(os.stat(os.path.join(plug, "access", "libhttp_plugin.dll")).st_mtime_ns)
        if os.path.isfile(mark) and os.path.isfile(os.path.join(plug, "plugins.dat")):
            with open(mark, encoding="ascii") as f:
                if f.read() == now:
                    return
        with open(mark, "w", encoding="ascii") as f:      # fails where the program may not write: no index then
            f.write("")
        r = subprocess.run([gen, plug], timeout=120, creationflags=0x08000000 | 0x4000,      # no window, low priority
                           stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        if r.returncode == 0:
            with open(mark, "w", encoding="ascii") as f:
                f.write(now)
    except (OSError, ValueError, subprocess.SubprocessError):
        pass


class Player(QObject):
    """One VLC player. Opening VLC takes seconds the first time, and opening or stopping a channel waits
    for the server, which may not answer: so every order goes into a queue that a thread of its own
    carries out in turn. The window never waits, two orders never meet inside VLC, and of several
    channels asked for in a row only the last is opened."""
    state = Signal(str)
    _ev = Signal(int, str)
    ASPECTS = [(None, "تلقائي"), ("16:9", "16:9"), ("4:3", "4:3"), ("21:9", "21:9 سينما"), ("fill", "ملء الشاشة (تمديد)")]

    def __init__(self):
        super().__init__()
        self.mp = self.inst = None
        self.error = _VLC["error"]
        self.widget = None
        self.aspect = None
        self._want = self._run = 0            # the last play/stop asked for, and the one VLC is at
        self._now, self._muted = "", False
        self._frames = deque(maxlen=12)
        self._q, self._cv, self._lk, self._busy = deque(), threading.Condition(), threading.Lock(), False
        self._ev.connect(self._event, Qt.QueuedConnection)
        self._started = False
        # VLC's files load a little after the window is up: together they hold each other back
        QTimer.singleShot(300, self._start)

    def _start(self):
        if not self._started:
            self._started = True
            threading.Thread(target=self._work, daemon=True, name="player").start()

    # the queue ----------------------------------------------------------
    def _work(self):
        inst = vlc_instance()
        try:
            mp = inst.media_player_new() if inst is not None else None
            if mp is not None:
                mp.video_set_mouse_input(False)
                mp.video_set_key_input(False)
                em, ev = mp.event_manager(), vlc.EventType
                for kind, st in ((ev.MediaPlayerPlaying, "playing"), (ev.MediaPlayerPaused, "paused"),
                                 (ev.MediaPlayerEncounteredError, "error"), (ev.MediaPlayerEndReached, "ended")):
                    em.event_attach(kind, lambda e, st=st: self._tell(st))
                em.event_attach(ev.MediaPlayerBuffering, lambda e: self._tell(f"buf:{e.u.new_cache:.0f}"))
        except Exception as e:  # noqa: BLE001
            mp, _VLC["error"] = None, f"تعذر تشغيل VLC:\n{e}"
        if mp is None:
            self.error = _VLC["error"]
            self._tell("novlc")
            return
        self.inst, self.mp = inst, mp
        while True:
            with self._cv:
                self._busy = False
                while not self._q:
                    self._cv.wait()
                _key, fn = self._q.popleft()
                self._busy = True
            with self._lk:
                try:
                    fn()
                except Exception as e:  # noqa: BLE001 - one order failing must not end the others
                    core.log_problem("المشغّل", f"{type(e).__name__}: {e}")

    def _do(self, key, fn):
        """Queue an order. One with the same key waiting is replaced; play and stop (the key "media") also
        cancel what was waiting for the channel before."""
        if self.error:
            return
        if key == "media":
            self._start()
        with self._cv:
            if key == "media":
                keep = [x for x in self._q if x[0] in ("window", "volume", "mute", "aspect")]
            else:
                keep = [x for x in self._q if x[0] != key or not key]
            self._q.clear()
            self._q.extend(keep)
            self._q.append((key, fn))
            self._cv.notify()

    def _read(self, fn, default):
        """Ask VLC something, unless it is busy with an order (then it would make the window wait)."""
        if self.mp is None or self._busy or self._q or not self._lk.acquire(False):
            return default
        try:
            return fn()
        except Exception:  # noqa: BLE001
            return default
        finally:
            self._lk.release()

    def idle(self):
        return self.mp is None or not (self._busy or self._q)

    last_buf = ""

    def _tell(self, st):
        """From VLC's threads."""
        if st.startswith("buf:"):
            if st == self.last_buf:
                return
            self.last_buf = st
        try:
            self._ev.emit(self._run, st)
        except RuntimeError:                  # the window closed meanwhile
            pass

    def _event(self, run, st):
        if st != "novlc" and run != self._want:
            return                            # late news of a channel already left
        if st in ("playing", "paused", "error", "ended"):
            self._now = st
        if st == "playing":
            self._clicks_soon()
        self.state.emit(st)

    def playing(self):
        return self._now == "playing"

    @property
    def ok(self):
        return self.mp is not None

    def attach(self, widget):
        self.widget = widget
        wid = int(widget.winId())

        def go():
            if sys.platform.startswith("win"):
                self.mp.set_hwnd(wid)
            elif sys.platform == "darwin":
                self.mp.set_nsobject(wid)
            else:
                self.mp.set_xwindow(wid)
        self._do("window", go)

    def play(self, url, start_s=0, buffer_ms=1500, record_to=None, opts=()):
        if not core.safe_stream_url(url):     # never let a server-provided link open local files or shares
            return
        self._want += 1
        self._now = ""
        self._frames = deque(maxlen=12)       # (time, shown, dropped) samples for the frame-rate window
        want = self._want
        o = [f":network-caching={buffer_ms}",
             ":adaptive-logic=highest", *opts]    # HLS with several qualities: always take the best one
        if start_s:
            o.append(f":start-time={int(start_s)}")
        if record_to:  # show it and write the same stream to a file (one connection only)
            dst = record_to.replace("\\", "/")
            o += [f':sout=#duplicate{{dst=display,dst=std{{access=file,mux=ts,dst="{dst}"}}}}', ":sout-keep"]

        def go():
            m = self.inst.media_new(url)
            for x in o:
                m.add_option(x)
            self.mp.stop()                    # the last connection is closed before the next one opens
            self._run = want
            self.mp.set_media(m)
            m.release()                       # the player keeps what it needs of it
            self.mp.play()
            self.mp.set_rate(1.0)
        self._do("media", go)

    def _clicks_soon(self):
        if sys.platform.startswith("win") and self.widget is not None:
            for ms in (0, 300, 1000, 2500):
                QTimer.singleShot(ms, self._pass_clicks)

    def _pass_clicks(self):
        """VLC draws in its own child window, which eats mouse clicks on Windows (double-click for full
        screen, moving the mouse to show the controls). A disabled child window lets them through."""
        try:
            import ctypes
            from ctypes import wintypes
            user32 = ctypes.windll.user32
            proc = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
            cb = proc(lambda h, _: (user32.EnableWindow(h, False), True)[1])
            user32.EnumChildWindows(wintypes.HWND(int(self.widget.winId())), cb, 0)
        except Exception:  # noqa: BLE001
            pass

    # tracks / picture --------------------------------------------------
    @staticmethod
    def _tracks(desc):
        out = []
        for t in desc or []:
            tid, name = (t[0], t[1]) if isinstance(t, (tuple, list)) else (t.id, t.name)
            if isinstance(name, bytes):
                name = name.decode("utf-8", "replace")
            out.append((tid, name or f"#{tid}"))
        return out

    def audio_tracks(self):
        return self._read(lambda: self._tracks(self.mp.audio_get_track_description()), [])

    def audio_track(self):
        return self._read(lambda: self.mp.audio_get_track(), -1)

    def set_audio_track(self, tid):
        self._do("audio", lambda: self.mp.audio_set_track(tid))

    def sub_tracks(self):
        return self._read(lambda: self._tracks(self.mp.video_get_spu_description()), [])

    def sub_track(self):
        return self._read(lambda: self.mp.video_get_spu(), -1)

    def set_sub_track(self, tid):
        self._do("subs", lambda: self.mp.video_set_spu(tid))

    def set_aspect(self, aspect):
        self.aspect = aspect
        if aspect == "fill" and self.widget is not None:
            aspect = f"{max(1, self.widget.width())}:{max(1, self.widget.height())}"
        self._do("aspect", lambda: self.mp.video_set_aspect_ratio(aspect))

    def video_info(self):
        """Real resolution / bitrate of what is playing now."""
        info = {"w": 0, "h": 0, "fps": 0.0, "kbps": 0, "out_fps": 0.0, "src_fps": 0.0, "drop": 0.0}
        return self._read(lambda: self._video_info(info), info)

    def _video_info(self, info):
        try:
            size = self.mp.video_get_size(0)
            if size:
                info["w"], info["h"] = int(size[0]), int(size[1])
        except Exception:  # noqa: BLE001 - no video output yet
            pass
        try:
            info["src_fps"] = info["fps"] = float(self.mp.get_fps() or 0)
            media = self.mp.get_media()
            st = vlc.MediaStats()
            got = media is not None and media.get_stats(st)
            if media is not None:
                media.release()                     # get_media() hands out a reference of its own
            if got:
                info["kbps"] = int(max(st.demux_bitrate, st.input_bitrate) * 8000)
                # frames per second really sent to the screen (after deinterlacing: 1080i -> 50),
                # and the share the computer had to drop to keep up
                now = time.monotonic()
                fr = getattr(self, "_frames", None)
                if fr is not None:
                    fr.append((now, st.displayed_pictures, st.lost_pictures))
                    t0, s0, l0 = fr[0]
                    if now - t0 >= 1.5:
                        shown, lost = st.displayed_pictures - s0, st.lost_pictures - l0
                        if shown >= 0 and lost >= 0 and shown + lost > 0:
                            info["out_fps"] = shown / (now - t0)
                            info["drop"] = lost / (shown + lost)
                            stream = (shown + lost) / (now - t0)    # what the stream delivers, drops included
                            info["fps"] = core.snap_fps(stream, info["src_fps"])
        except Exception:  # noqa: BLE001
            pass
        return info

    def rate(self):
        return self._read(lambda: self.mp.get_rate(), 1.0)

    def set_rate(self, r):
        self._do("rate", lambda: self.mp.set_rate(r))

    def set_audio_enabled(self, on):
        """Silence a player by switching its audio track off (multi-view)."""
        def go():
            tracks = [t for t, _ in self._tracks(self.mp.audio_get_track_description()) if t != -1]
            if not on:
                if self.mp.audio_get_track() != -1:
                    self.mp.audio_set_track(-1)
            elif tracks and self.mp.audio_get_track() == -1:
                self.mp.audio_set_track(tracks[0])
        self._do("audio", go)

    def stop(self):
        self._want += 1
        self._now = ""
        want = self._want

        def go():
            self.mp.stop()
            self._run = want
        self._do("media", go)

    def toggle_pause(self):
        self._do("", lambda: self.mp.pause())

    def set_volume(self, v):
        self._do("volume", lambda: self.mp.audio_set_volume(int(v)))

    def toggle_mute(self):
        self._muted = on = not self._muted
        self._do("mute", lambda: self.mp.audio_set_mute(on))
        return on

    def time(self):
        return max(0, self._read(lambda: self.mp.get_time(), 0))

    def length(self):
        return max(0, self._read(lambda: self.mp.get_length(), 0))

    def seek(self, ms):
        self._do("seek", lambda: self.mp.set_time(int(max(0, ms))))


class SectionPage(QWidget):
    """Categories column + content (channel list or poster grid) with search."""
    kind = "live"
    title = ""

    def __init__(self, win):
        super().__init__()
        self.win = win
        self.by_cat = {}
        self.cats = []
        self.cat_map = {}
        self.items = None

        self.cat_panel = QFrame()
        self.cat_panel.setObjectName("panel")
        cl = QVBoxLayout(self.cat_panel)
        cl.setContentsMargins(4, 16, 4, 8)
        cl.setSpacing(8)
        hdr = label(self.title, "h2")
        hdr.setContentsMargins(14, 0, 14, 2)
        cl.addWidget(hdr)
        self.cat_model = ListModel()
        self.cat_view = make_list(CategoryDelegate())
        self.cat_view.setModel(self.cat_model)
        self.cat_view.selectionModel().currentChanged.connect(lambda *a: self.apply_filter())
        cl.addWidget(self.cat_view)

        self.search = QLineEdit()
        self.search.setPlaceholderText("بحث…")
        self.search.addAction(icon("search", DIM, size=18), QLineEdit.LeadingPosition)
        self.search.setClearButtonEnabled(True)
        self._search_timer = QTimer(self, singleShot=True, interval=220, timeout=self.apply_filter)
        self.search.textChanged.connect(lambda *a: self._search_timer.start())

        self.count_lbl = label("", "badge")
        self.model = ListModel(page=600)
        self.index = {}                       # key -> item: every channel; of the films, your own ones

    def specials(self):
        return [(ALL, "ALL"), (FAV, "FAV")]

    _names = _naming = None

    def set_data(self, order, items, cat_map=None, arr=None, keep=False):
        """`arr`: the same already split and indexed (core.arrange), as the loading thread hands it over.
        `keep`: a newer copy of the list on show: stay at the same category and place."""
        idx, bar = self.cat_view.currentIndex(), self.view.verticalScrollBar()
        was = (idx.data(Qt.UserRole)[0], self.model.shown, bar.value()) if keep and idx.isValid() else None
        self.cat_map = cat_map or {}
        self.by_cat = arr.by_cat if arr else core.split_by_cat(items, self.cat_map)
        self.index = arr.index if arr else {i.key: i for i in items}
        self._names, self._naming = arr.names if arr else None, None
        self.items = items
        known = set(order)
        names = [n for n in order if n in self.by_cat] + [n for n in self.by_cat if n not in known]
        self.refresh_cats(names)
        self.cat_view.selectionModel().blockSignals(True)
        row = next((n for n, r in enumerate(self.cat_model.items) if r[0] == was[0]), 0) if was else 0
        self.cat_view.setCurrentIndex(self.cat_model.index(row))
        self.cat_view.selectionModel().blockSignals(False)
        self.apply_filter()
        if was and row:
            self.cat_view.scrollTo(self.cat_model.index(row))
        if was:
            self.model.fetchMore(upto=was[1])
            QTimer.singleShot(0, lambda: bar.setValue(was[2]))

    def find_names(self, q, then):
        """Items whose name contains q. None while a long list is being prepared: then() is called after."""
        items = self.items or []
        if self._names is None or self._names.items is not items:
            if len(items) > 3000:
                if self._naming is not items:
                    self._naming = items

                    def ready(names, err):
                        if names is not None and names.items is self.items:
                            self._names = names
                            then()
                    run_async(lambda: core.NameIndex(items), ready)
                return None
            self._names = core.NameIndex(items)
        return self._names.find(q)

    def refresh_cats(self, names=None):
        if names is not None:
            self.cats = names
        if self.items is None:
            return
        cur = self.cat_view.currentIndex().row()
        rows = [(name, len(self.special_items(sp)), sp) for name, sp in self.specials()]
        rows += [(n, len(self.by_cat[n]), None) for n in self.cats]
        old = self.cat_model.items
        self.cats_changed = None                          # which rows; None: all of them
        if len(old) == len(rows) and all(a[0] == b[0] and a[2] == b[2] for a, b in zip(old, rows)):
            self.cats_changed = [n for n, (a, b) in enumerate(zip(old, rows)) if a != b]
            self.cat_model.items = rows
            for n in self.cats_changed:
                i = self.cat_model.index(n)
                self.cat_model.dataChanged.emit(i, i)
            return
        self.cat_view.selectionModel().blockSignals(True)
        self.cat_model.set_items(rows)
        if cur >= 0:
            self.cat_view.setCurrentIndex(self.cat_model.index(min(cur, len(rows) - 1)))
        self.cat_view.selectionModel().blockSignals(False)

    def special_items(self, sp):
        items = self.items or []
        if sp == "ALL":
            return items
        if sp == "FAV":
            return [self.index[k] for k in self.win.favs if k in self.index]        # in your order
        idx = self.index
        if sp == "RECENT":
            return [idx[k] for k in self.win.recent if k in idx]
        if sp == "CONTINUE":
            return [idx[k] for k in reversed(list(self.win.positions)) if k in idx]
        return []

    def current_special(self):
        idx = self.cat_view.currentIndex()
        return idx.data(Qt.UserRole)[2] if idx.isValid() else "ALL"

    def apply_filter(self):
        idx = self.cat_view.currentIndex()
        row = idx.data(Qt.UserRole) if idx.isValid() else (ALL, 0, "ALL")
        q = core.search_norm(self.search.text())
        if q:
            res = self.find_names(q, self.apply_filter)
            if res is None:
                self.count_lbl.setText("…")
                return
        elif row[2]:
            res = self.special_items(row[2])
        else:
            res = self.by_cat.get(row[0], [])
        self.model.set_items(res)
        self.count_lbl.setText(f"{len(res)}")
        self.set_heading("نتائج البحث" if q else row[0])
        self.on_filtered()

    def set_heading(self, text):
        pass

    def on_filtered(self):
        pass

    def set_loading(self, text):
        self.count_lbl.setText("…")
        self.model.set_items([])


class LivePage(SectionPage):
    kind = "live"
    title = "التصنيفات"

    def __init__(self, win):
        super().__init__(win)
        lay = QHBoxLayout(self)
        lay.setContentsMargins(14, 14, 14, 14)
        self.split = QSplitter(Qt.Horizontal)
        self.split.setHandleWidth(12)
        self.split.setChildrenCollapsible(False)
        lay.addWidget(self.split)

        self.cat_panel.setMinimumWidth(160)
        self.split.addWidget(self.cat_panel)

        self.ch_panel = QFrame()
        self.ch_panel.setObjectName("panel")
        chl = QVBoxLayout(self.ch_panel)
        chl.setContentsMargins(4, 16, 4, 8)
        chl.setSpacing(8)
        top = QHBoxLayout()
        top.setContentsMargins(14, 0, 14, 0)
        self.heading = label(ALL, "h2")
        top.addWidget(self.heading)
        top.addStretch(1)
        top.addWidget(self.count_lbl)
        chl.addLayout(top)
        self.cat_combo = QComboBox()          # replaces the categories column when the window is narrow
        self.cat_combo.setMaxVisibleItems(18)
        self.cat_combo.activated.connect(lambda i: self.cat_view.setCurrentIndex(self.cat_model.index(i)))
        self.cat_combo.hide()
        self.cat_view.selectionModel().currentChanged.connect(
            lambda cur, _prev: self.cat_combo.setCurrentIndex(cur.row()) if cur.isValid() else None)
        cw = QHBoxLayout()
        cw.setContentsMargins(8, 0, 8, 0)
        cw.addWidget(self.cat_combo)
        chl.addLayout(cw)
        sw = QHBoxLayout()
        sw.setContentsMargins(8, 0, 8, 2)
        sw.addWidget(self.search)
        chl.addLayout(sw)
        self.view = make_list(ChannelDelegate(win))
        self.view.setModel(self.model)
        more_ahead(self.view, self.model)
        self.view.clicked.connect(lambda i: win.play(i.data(Qt.UserRole)))
        self.view.doubleClicked.connect(lambda i: win.set_theater(True))
        self.view.activated.connect(lambda i: win.play(i.data(Qt.UserRole)))
        chl.addWidget(self.view)
        self.empty = EmptyState()
        chl.addWidget(self.empty, 1)
        self.empty.hide()
        self.ch_panel.setMinimumWidth(250)
        self.split.addWidget(self.ch_panel)

        self.right = QWidget()
        rl = QVBoxLayout(self.right)
        rl.setContentsMargins(0, 0, 0, 0)
        rl.setSpacing(12)
        self.player_box = QFrame()
        pbl = QVBoxLayout(self.player_box)
        pbl.setContentsMargins(0, 0, 0, 0)
        pbl.setSpacing(0)
        self.video = VideoWidget()
        self.video.double_clicked.connect(win.toggle_theater)
        pbl.addWidget(self.video, 1)
        self.controls = ControlBar(win)
        pbl.addWidget(self.controls)
        rl.addWidget(self.player_box, 0)
        self.under = QWidget()            # under the picture: what is on now, and «قنواتك» beside it
        bottom = QHBoxLayout(self.under)
        bottom.setContentsMargins(0, 0, 0, 0)
        bottom.setSpacing(12)
        self.info = InfoCard(win)
        bottom.addWidget(self.info, 1)
        self.shelf = Shelf(win)
        self.shelf.hide()
        bottom.addWidget(self.shelf, 1)
        rl.addWidget(self.under, 1)
        self.right.installEventFilter(self)
        self.right.setMinimumWidth(380)
        self.split.addWidget(self.right)
        self.split.setStretchFactor(0, 0)
        self.split.setStretchFactor(1, 0)
        self.split.setStretchFactor(2, 1)
        self.split.splitterMoved.connect(self._split_moved)
        self.lists_hidden = bool(win.settings.get("lists_hidden", False))
        self._eq = QTimer(self)               # repaints only the playing row, for the sound bars
        self._eq.setInterval(140)
        self._eq.timeout.connect(self._eq_tick)
        self._eq.start()
        self.theater = False
        self._apply_lists()

    def restore_split(self):
        """Whenever the window gets another size: the lists keep the widths they were dragged to (by default
        categories 16%, channels 26%) and the picture has the rest, never less than half."""
        if self.theater or not self.ch_panel.isVisibleTo(self):
            return
        sizes = self.win.settings.get("live_split")
        w = self.split.width() - 2 * self.split.handleWidth()
        if isinstance(sizes, list) and len(sizes) == 3 and min(sizes) > 0:
            a, b = sizes[:2]
        else:
            a, b = int(w * 0.16), int(w * 0.26)
        if not self.cat_panel.isVisibleTo(self):
            a = 0
        k = min(1, w * 0.5 / max(1, a + b))
        a, b = max(160, int(a * k)) if a else 0, max(250, int(b * k))
        self.split.setSizes([a, b, max(380, w - a - b)])
        self._fit_video()

    def eventFilter(self, obj, ev):
        if obj is self.right and ev.type() == QEvent.Resize:
            self._fit_video()
        return False

    def resizeEvent(self, e):
        super().resizeEvent(e)
        self._apply_lists()
        if e.size().width() != e.oldSize().width():
            QTimer.singleShot(0, self.restore_split)      # once the splitter itself has the new width

    def _fit_video(self):
        """Video area keeps the 16:9 shape of TV; the info card takes what is left."""
        if self.theater:
            self.video.setMinimumHeight(0)
            self.video.setMaximumHeight(16777215)
            return
        w = self.right.width()
        lay = self.right.layout()
        gaps = lay.spacing() * 2 + lay.contentsMargins().top() + lay.contentsMargins().bottom() if lay else 12
        card = max(px(150), self.info.minimumSizeHint().height()) if self.info.isVisibleTo(self.under) else 0
        if self.shelf.isVisibleTo(self.under):
            card = max(card, self.shelf.sizeHint().height())
        avail = self.right.height() - self.controls.height() - gaps - card
        # the lists were hidden for a bigger picture: where the cards hold it back they give way too
        big = self.lists_hidden and w * 9 // 16 > avail
        self.under.setVisible(not big)
        if big:
            avail = self.right.height() - self.controls.height()
        self.video.setFixedHeight(max(px(160), min(w * 9 // 16, avail)))

    def refresh_cats(self, names=None):
        super().refresh_cats(names)
        if not hasattr(self, "cat_combo"):
            return
        if self.items is not None:
            was = self.shelf.isVisible()
            self.shelf.refresh(self)
            if was != self.shelf.isVisible():
                QTimer.singleShot(0, self._fit_video)
        if self.cats_changed is not None and self.cat_combo.count() == len(self.cat_model.items):
            for n in self.cats_changed:
                name, count, _ = self.cat_model.items[n]
                self.cat_combo.setItemText(n, f"{name}   ({count})")
            return
        self.cat_combo.blockSignals(True)
        self.cat_combo.clear()
        for r in range(self.cat_model.rowCount()):
            name, count, _ = self.cat_model.index(r).data(Qt.UserRole)
            self.cat_combo.addItem(f"{name}   ({count})")
        self.cat_combo.setCurrentIndex(max(0, self.cat_view.currentIndex().row()))
        self.cat_combo.blockSignals(False)

    def _eq_tick(self):
        cur = self.win.current
        if cur is None or not self.win.player.playing() or not self.view.isVisible() or self.win.isMinimized():
            return
        items = self.model.items
        at, row = getattr(self, "_eq_row", (None, -1))
        if at != (id(items), cur.key):        # looked for once, also when this list does not have it
            row = next((i for i, x in enumerate(items) if x.key == cur.key), -1)
            self._eq_row = (id(items), cur.key), row
        if 0 <= row < self.model.rowCount():
            self.view.update(self.model.index(row))

    def _split_moved(self, *_):
        if not self.lists_hidden and not self.theater:
            self.win.settings["live_split"] = self.split.sizes()

    def toggle_lists(self):
        self.lists_hidden = not self.lists_hidden
        self.win.settings["lists_hidden"] = self.lists_hidden
        self.win.save()
        self._apply_lists()
        QTimer.singleShot(0, self._fit_video)

    def _apply_lists(self):
        show = not self.lists_hidden and not self.theater
        narrow = self.width() < 1100          # small window: categories become a dropdown above the channels
        self.cat_panel.setVisible(show and not narrow)
        self.cat_combo.setVisible(show and narrow)
        if narrow:
            self.cat_combo.setCurrentIndex(max(0, self.cat_view.currentIndex().row()))
        was = self.ch_panel.isVisible()
        self.ch_panel.setVisible(show)
        if show and not was and self.isVisible():
            self.restore_split()     # give the lists their width back right away
        self.controls.btn_lists.setIcon(icon("list", HI if self.lists_hidden else TXT, size=20))
        self.controls.btn_lists.setToolTip("إظهار القوائم (L)" if self.lists_hidden else "إخفاء القوائم وتكبير الشاشة (L)")

    def specials(self):
        return [(ALL, "ALL"), (FAV, "FAV"), (RECENT, "RECENT")]

    def set_heading(self, text):
        self.heading.setText(iso(text))

    def on_filtered(self):
        n = self.model.rowCount()
        self.view.setVisible(n > 0)
        self.empty.setVisible(n == 0)
        sp = self.current_special()
        q = self.search.text().strip()
        self.empty.setText("ما أضفت قنوات للمفضلة بعد.\nشغّل قناة واضغط ☆" if sp == "FAV" and not q
                           else no_results(q, sp) if q else "القنوات اللي تشوفها تطلع هنا" if sp == "RECENT"
                           else "ما فيه قنوات في هذا التصنيف")

    def set_loading(self, text):
        super().set_loading(text)
        self.view.hide()
        self.empty.setText(text)
        self.empty.show()

    def set_theater(self, on):
        self.theater = on
        self.info.setVisible(not on)
        self.under.setVisible(not on)
        col = self.right.layout()                # full screen: all the height is the picture's, not the card's
        col.setStretch(0, int(on))
        col.setStretch(1, int(not on))
        if self.items is not None:
            self.shelf.refresh(self)
        self._apply_lists()
        self._fit_video()
        QTimer.singleShot(0, self._fit_video)
        QTimer.singleShot(60, self._fit_video)
        self.layout().setContentsMargins(*((0, 0, 0, 0) if on else (14, 14, 14, 14)))
        self.split.setHandleWidth(0 if on else 12)
        QTimer.singleShot(0, self.restore_split)


class GridPage(SectionPage):
    def __init__(self, win, kind, title):
        self.kind, self.title = kind, title
        super().__init__(win)
        lay = QHBoxLayout(self)
        lay.setContentsMargins(14, 14, 14, 14)
        split = QSplitter(Qt.Horizontal)
        split.setHandleWidth(12)
        split.setChildrenCollapsible(False)
        lay.addWidget(split)
        self.cat_panel.setMinimumWidth(220)
        split.addWidget(self.cat_panel)

        content = QFrame()
        content.setObjectName("panel")
        cl = QVBoxLayout(content)
        cl.setContentsMargins(16, 16, 8, 8)
        cl.setSpacing(12)
        row = QHBoxLayout()
        row.setSpacing(10)
        row.addWidget(label(title, "h1"))
        self.heading = label(ALL, "muted", elide=True)
        row.addWidget(self.heading, 1)
        row.addWidget(self.count_lbl)
        self.search.setFixedWidth(280)
        row.addWidget(self.search)
        cl.addLayout(row)
        self.view = make_list(PosterDelegate(win), grid=True)
        self.view.setModel(self.model)
        more_ahead(self.view, self.model)
        self.view.setSpacing(0)
        self.view.viewport().installEventFilter(self)     # spread the posters over the full width
        self.view.clicked.connect(lambda i: win.open_detail(i.data(Qt.UserRole)))
        self.view.activated.connect(lambda i: win.open_detail(i.data(Qt.UserRole)))
        cl.addWidget(self.view)
        self.empty = EmptyState()
        cl.addWidget(self.empty, 1)
        self.empty.hide()
        split.addWidget(content)
        split.setStretchFactor(1, 1)
        split.setSizes([240, 1000])

    def specials(self):
        sp = [(ALL, "ALL"), (FAV, "FAV")]
        if self.kind == "vod":
            sp.append((CONTINUE, "CONTINUE"))
        return sp

    def set_heading(self, text):
        self.heading.setText(iso(text))

    def on_filtered(self):
        n = self.model.rowCount()
        self.empty.setVisible(n == 0)
        self.view.setVisible(n > 0)
        sp = self.current_special()
        q = self.search.text().strip()
        self.empty.setText(no_results(q, sp) if q else {
            "FAV": "المفضلة فاضية.\nافتح أي عنوان واضغط ☆ عشان يطلع هنا",
            "CONTINUE": "ما فيه شي بديت تشوفه.\nاللي توقفه في النص يطلع هنا وتكمّله من نفس المكان"}.get(sp, "ما فيه شي في هذا التصنيف"))

    def set_loading(self, text):
        super().set_loading(text)
        self.empty.setText(text)
        self.empty.show()
        self.view.hide()

    def eventFilter(self, obj, ev):
        if obj is self.view.viewport() and ev.type() == QEvent.Resize:
            cw, ch = PosterDelegate.W + 18, PosterDelegate.H + 12
            avail = ev.size().width() - 6          # with less to spare Qt drops the last column
            cols = max(1, avail // cw)
            self.view.setGridSize(QSize(max(cw, avail // cols), ch))
        return super().eventFilter(obj, ev)


class ControlBar(QFrame):
    """Player controls in three sizes: wide (everything), medium (secondary controls move to ⋯),
    compact (play, sound, full screen and ⋯ only)."""

    def __init__(self, win):
        super().__init__()
        self.win = win
        self.item = None
        self.mode = "wide"
        self._rec_ok = False
        self.setObjectName("controls")
        self.setFixedHeight(px(66))
        lay = QHBoxLayout(self)
        lay.setContentsMargins(12, 6, 12, 6)
        lay.setSpacing(4)

        # right (start): playback
        self.btn_play = ghost("play", "تشغيل / إيقاف مؤقت (مسافة)", 20, ON_ACC)
        self.btn_play.setObjectName("playbtn")
        self.btn_play.setFixedSize(px(42), px(42))
        self.btn_play.clicked.connect(win.toggle_pause)
        self.btn_up = ghost("up", "القناة السابقة (Page Up)")
        self.btn_up.clicked.connect(lambda: win.step(-1))
        self.btn_down = ghost("down", "القناة التالية (Page Down)")
        self.btn_down.clicked.connect(lambda: win.step(1))
        for b in (self.btn_play, self.btn_up, self.btn_down):
            lay.addWidget(b)
        lay.addSpacing(8)

        # middle: channel and stream state
        info = QVBoxLayout()
        info.setSpacing(2)
        trow = QHBoxLayout()
        trow.setSpacing(8)
        self.live_tag = label("مباشر", "live")
        self.live_tag.setSizePolicy(QSizePolicy.Fixed, QSizePolicy.Fixed)
        trow.addWidget(self.live_tag)
        self.title = label("", "h3", elide=True)
        trow.addWidget(self.title, 1)
        info.addLayout(trow)
        srow = QHBoxLayout()
        srow.setSpacing(6)
        self.q_lbl = QPushButton("")          # quality badge: short text, details + copies on click
        self.q_lbl.setObjectName("qnone")
        self.q_lbl.setCursor(Qt.PointingHandCursor)
        self.q_lbl.setSizePolicy(QSizePolicy.Fixed, QSizePolicy.Fixed)
        self.q_lbl.setStyleSheet("QPushButton::menu-indicator { image: none; width: 0; }")
        self.q_menu = QMenu(self)
        self.q_menu.aboutToShow.connect(lambda: win.build_quality_menu(self.q_menu))
        self.q_lbl.setMenu(self.q_menu)
        self.q_lbl.hide()
        srow.addWidget(self.q_lbl)
        self.sub = label("", "dim", elide=True)
        srow.addWidget(self.sub, 1)
        info.addLayout(srow)
        self.seek_row = QWidget()
        sr = QHBoxLayout(self.seek_row)
        sr.setContentsMargins(0, 2, 0, 0)
        self.t_cur = label("00:00", "dim")
        self.seek = QSlider(Qt.Horizontal)
        self.seek.setRange(0, 1000)
        self.seek.sliderReleased.connect(self._seek)
        self.t_len = label("00:00", "dim")
        sr.addWidget(self.t_cur)
        sr.addWidget(self.seek, 1)
        sr.addWidget(self.t_len)
        info.addWidget(self.seek_row)
        lay.addLayout(info, 1)
        lay.addSpacing(10)

        # left (end): sound, settings, size
        self.rec_tag = label("● تسجيل", "rec")
        self.rec_tag.hide()
        lay.addWidget(self.rec_tag)
        self.btn_rec = ghost("rec", "تسجيل القناة (R)", 18, RED)
        self.btn_rec.clicked.connect(win.toggle_record)
        lay.addWidget(self.btn_rec)
        self.btn_gear = ghost("gear", "الصوت، الترجمة، أبعاد الصورة، السرعة، مؤقت النوم")
        self.menu = QMenu(self)
        self.menu.aboutToShow.connect(lambda: win.build_player_menu(self.menu))
        self.btn_gear.setMenu(self.menu)
        self.btn_gear.setStyleSheet("QPushButton::menu-indicator { image: none; width: 0; }")
        lay.addWidget(self.btn_gear)
        volbox = QWidget()   # volume reads left (quiet) to right (loud) like every player, even in the RTL UI
        volbox.setLayoutDirection(Qt.LeftToRight)
        vl = QHBoxLayout(volbox)
        vl.setContentsMargins(0, 0, 0, 0)
        vl.setSpacing(4)
        self.btn_mute = ghost("vol", "كتم الصوت (M)")
        self.btn_mute.clicked.connect(win.toggle_mute)
        vl.addWidget(self.btn_mute)
        self.vol = QSlider(Qt.Horizontal)
        self.vol.setRange(0, 100)
        self.vol.setFixedWidth(76)
        self.vol.setValue(int(win.settings.get("volume", 80)))
        self.vol.valueChanged.connect(win.player_volume)
        vl.addWidget(self.vol)
        lay.addWidget(volbox)
        self.btn_lists = ghost("list", "إخفاء القوائم وتكبير الشاشة (L)")
        self.btn_lists.clicked.connect(lambda: win.live.toggle_lists())
        lay.addWidget(self.btn_lists)
        self.btn_full = ghost("full", "ملء الشاشة (F11 أو دبل كلك)")
        self.btn_full.clicked.connect(win.toggle_theater)
        lay.addWidget(self.btn_full)
        self.btn_more = ghost("more", "المزيد")
        self.more = QMenu(self)
        self.more.aboutToShow.connect(self._build_more)
        self.btn_more.setMenu(self.more)
        self.btn_more.setStyleSheet("QPushButton::menu-indicator { image: none; width: 0; }")
        lay.addWidget(self.btn_more)
        self.set_mode(None)

    # ---- sizes
    def resizeEvent(self, e):
        super().resizeEvent(e)
        self._fit()

    def _fit(self):
        w = self.width()
        self.mode = "wide" if w >= px(640) else "medium" if w >= px(470) else "compact"
        live = self.item is not None and self.item.kind == "live"
        compact = self.mode == "compact"
        recording = getattr(self.win, "recording", None) is not None
        self.vol.setVisible(self.mode == "wide")
        self.btn_rec.setVisible(self._rec_ok and (self.mode == "wide" or recording))
        self.btn_up.setVisible(live and not compact)
        self.btn_down.setVisible(live and not compact)
        self.btn_gear.setVisible(self.item is not None and not compact)
        self.btn_lists.setVisible(not compact)
        self.q_lbl.setVisible(live and not compact and bool(self.q_lbl.text()))
        self.rec_tag.setVisible(recording and not compact)
        self._badge_text()

    def _build_more(self):
        m, win, it = self.more, self.win, self.item
        m.clear()
        if it is not None and it.kind in ("live", "vod", "series", "episode"):
            on = it.key in win.favs
            m.addAction(icon("starf" if on else "star", GOLD if on else TXT, size=16),
                        "إزالة من المفضلة" if on else "إضافة للمفضلة", lambda: win.toggle_fav())
        live = it is not None and it.kind == "live"
        if live and not self.btn_up.isVisible():
            m.addAction(icon("up", TXT, size=16), "القناة السابقة", lambda: win.step(-1))
            m.addAction(icon("down", TXT, size=16), "القناة التالية", lambda: win.step(1))
        if self._rec_ok and not self.btn_rec.isVisible():
            m.addAction(icon("rec", RED, size=16), "إيقاف التسجيل" if win.recording else "تسجيل القناة",
                        win.toggle_record)
        if live and not self.q_lbl.isVisible():
            win.build_quality_menu(m.addMenu("الجودة والنسخ"))
        if it is not None and not self.btn_gear.isVisible():
            win.build_player_menu(m.addMenu("الصوت والترجمة والصورة"))
        if not self.btn_lists.isVisible():
            m.addAction(icon("list", TXT, size=16), "إظهار القوائم" if win.live.lists_hidden else "إخفاء القوائم",
                        lambda: win.live.toggle_lists())
        if m.isEmpty():
            m.addAction("لا يوجد تشغيل").setEnabled(False)

    # ---- quality badge
    def set_quality(self, short, long_="", state="none", tip=""):
        """state: none (label from the name), ok (measured), bad (measured below what the name says)."""
        self._q = (short, long_ or short)
        self.q_lbl.setObjectName({"ok": "qok", "bad": "qbad"}.get(state, "qnone"))
        repolish(self.q_lbl)
        m = re.search(r"(\d{3,4})p", short or "")
        h = int(m.group(1)) if m else {"8K": 4320, "4K": 2160, "FHD": 1080, "HD": 720, "SD": 480}.get((short or "").strip(), 0)
        if h:      # the identity's signal bars: how many = real quality, blue = as promised, orange = less
            col = {"ok": BLUE, "bad": GOLD}.get(state, DIM)
            self.q_lbl.setIcon(QIcon(signal_pixmap(bars_for(h), col, px(13))))
            self.q_lbl.setIconSize(QSize(int(px(13) * 18 / 16), px(13)))
        else:
            self.q_lbl.setIcon(QIcon())
        self.q_lbl.setToolTip((tip + "\n" if tip else "") + "اضغط لمعلومات البث واختيار النسخة")
        self._badge_text()
        self.q_lbl.setVisible(self.item is not None and self.item.kind == "live" and self.mode != "compact"
                              and bool(short))

    def _badge_text(self):
        short, long_ = getattr(self, "_q", ("", ""))
        t = long_ if self.mode == "wide" else short
        self.q_lbl.setText(("  " + t) if t and not self.q_lbl.icon().isNull() else t)   # room between bars and text

    # ---- state
    def set_mode(self, item):
        self.item = item
        live = item is not None and item.kind == "live"
        vod = item is not None and not live
        self.live_tag.setVisible(live)
        self.seek_row.setVisible(vod)
        self.sub.setVisible(not vod)
        self._rec_ok = bool(live)
        self.set_quality("")
        self.title.setText(iso(item.name if not live else core.clean_name(item.name)) if item else "لا يوجد تشغيل")
        self.sub.setText("" if item else "اختر قناة للمشاهدة")
        if vod:
            self.update_time(0, 0)
        self._fit()

    def update_fav(self, item):
        self.win.live.info.update_fav(item)

    def set_playing(self, playing):
        self.btn_play.setIcon(icon("pause" if playing else "play", ON_ACC, size=20))

    def update_time(self, cur, length):
        if not self.seek.isSliderDown():
            self.seek.setValue(int(cur * 1000 / length) if length > 0 else 0)
        self.t_cur.setText(fmt_ms(cur))
        self.t_len.setText(fmt_ms(length))

    def _seek(self):
        length = self.win.player.length()
        if length > 0:
            self.win.player.seek(self.seek.value() * length / 1000)


class InfoCard(QFrame):
    """What is on now: channel, current programme with time left, short description, next, schedule."""

    def __init__(self, win):
        super().__init__()
        self.win = win
        self.item = None
        self.setObjectName("card")
        lay = QVBoxLayout(self)
        lay.setContentsMargins(16, 14, 16, 14)
        lay.setSpacing(6)
        top = QHBoxLayout()
        top.setSpacing(12)
        self.logo = QLabel()
        self.logo.setFixedSize(px(44), px(44))
        self.logo.setAlignment(Qt.AlignCenter)
        self.logo.setStyleSheet(f"background:{SURF2}; border-radius:12px;")
        top.addWidget(self.logo)
        tv = QVBoxLayout()
        tv.setSpacing(0)
        self.name = label("", "h2", elide=True)
        self.cat = label("", "dim", elide=True)
        tv.addWidget(self.name)
        tv.addWidget(self.cat)
        top.addLayout(tv, 1)
        self.btn_fav = ghost("star", "المفضلة")
        self.btn_fav.clicked.connect(lambda: win.toggle_fav())
        top.addWidget(self.btn_fav, 0, Qt.AlignVCenter)
        self.btn_sched = QPushButton("  البرامج")
        self.btn_sched.setIcon(icon("list", TXT, size=16))
        self.btn_sched.setCursor(Qt.PointingHandCursor)
        self.btn_sched.setToolTip("برامج اليوم، ومشاهدة البرامج اللي فاتت لو القناة تدعم الأرشيف")
        self.btn_sched.clicked.connect(lambda: self.item and win.open_schedule(self.item))
        top.addWidget(self.btn_sched, 0, Qt.AlignVCenter)
        lay.addLayout(top)
        lay.addSpacing(4)

        nrow = QHBoxLayout()
        nrow.setSpacing(8)
        self.now_title = label("", "h3", elide=True)
        self.now_time = label("", "muted")
        nrow.addWidget(self.now_title, 1)
        nrow.addWidget(self.now_time)
        lay.addLayout(nrow)
        prow = QHBoxLayout()
        prow.setSpacing(10)
        self.progress = QProgressBar()
        self.progress.setTextVisible(False)
        self.progress.setRange(0, 1000)
        self.left = label("", "muted")
        prow.addWidget(self.progress, 1)
        prow.addWidget(self.left)
        lay.addLayout(prow)
        self.now_desc = label("", "muted", wrap=True)
        self.now_desc.setAlignment(Qt.AlignTop | Qt.AlignLeading)
        lay.addWidget(self.now_desc)
        lay.addSpacing(4)
        self.next = label("", "muted")             # coming up: as many lines as the card has room for
        self.next.setSizePolicy(QSizePolicy.Ignored, QSizePolicy.Ignored)
        self.next.setAlignment(Qt.AlignTop | Qt.AlignLeading)
        self.next.setTextFormat(Qt.RichText)
        lay.addWidget(self.next, 1)
        self._upcoming = []
        self.show_item(None)

    def resizeEvent(self, e):
        super().resizeEvent(e)
        self._sched_label()
        self._fill_next()

    def _sched_label(self):
        """Beside «قنواتك» the card is narrow: the schedule button keeps only its icon there."""
        full = "البرامج والأرشيف" if self.item is not None and self.item.extra.get("archive") else "البرامج"
        narrow = self.width() < px(470)
        self.btn_sched.setText("" if narrow else "  " + full)
        self.btn_sched.setAccessibleName(full)
        self.btn_sched.setToolTip((full + " — " if narrow else "") + "برامج اليوم، ومشاهدة البرامج اللي فاتت لو القناة تدعم الأرشيف")

    def _fill_next(self):
        ups = self._upcoming
        if not ups:
            self.next.setText("")
            return
        fh = QFontMetrics(self.next.font()).height()
        n = min(len(ups), (self.next.height() - fh - 8) // (fh + 12))
        if n < 1:      # no room for even one line: show nothing rather than a clipped header
            self.next.setText("")
            return
        rows = "".join(f"<tr><td style='padding:3px 0; color:{DIM};'>{hhmm(e['start'])}</td><td width='18'></td>"
                       f"<td style='padding:3px 0; color:{MUTED if i else TXT};'>{html.escape(e['title'])}</td></tr>"
                       for i, e in enumerate(ups[:n]))
        self.next.setText(f"<div dir='rtl' style='color:{DIM}; margin-bottom:4px;'>التالي</div>"
                          f"<table dir='rtl' align='right'>{rows}</table>")

    def update_fav(self, item):
        on = item is not None and item.key in self.win.favs
        self.btn_fav.setIcon(icon("starf" if on else "star", GOLD if on else TXT, size=20))
        self.btn_fav.setVisible(item is not None)

    def show_item(self, it):
        self.item = it
        xt = it is not None and self.win.client_kind() == "xtream"
        self.btn_sched.setVisible(xt)
        self._sched_label()
        self.name.setText(iso(core.clean_name(it.name)) if it else "المعاينة")
        if it is None:
            self.cat.setText("اختر قناة من القائمة وتبدأ المعاينة هنا")
        else:
            cat = getattr(self.win.live, "cat_map", {}).get(it.cat, it.cat)
            n = len(it.extra.get("variants", []))
            self.cat.setText(iso(cat) + (f"   ·   {n} نسخ" if n > 1 else ""))
        pm = self.win.images.get(it.logo, 36, 36) if it else None
        self.logo.setPixmap(pm if pm else svg_pixmap("tv", MUTED, 22))
        self.update_fav(it)
        self.show_epg(it)

    def show_epg(self, it):
        lst = self.win.epg.get(it.key) if it else None
        now = self.win.epg_now(it) if it else None
        for w in (self.now_time, self.progress, self.left, self.now_desc, self.next):
            w.setVisible(now is not None)
        if now is None:
            if it is None:
                txt = ""
            elif lst is not None or self.win.client_kind() != "xtream":
                txt = "لا يوجد دليل برامج لهذي القناة"
            else:
                txt = "جاري تحميل دليل البرامج…"
            self.now_title.setText(txt)
            self.now_title.setStyleSheet(f"color:{MUTED}; font-weight:400;")
            self._upcoming = []
            return
        self.now_title.setStyleSheet("")
        self.now_title.setText(iso(now["title"]))
        self.now_time.setText(f"\u200f{hhmm(now['start'])} – {hhmm(now['stop'])}")   # RLM: same order as the bar
        span = max(1, now["stop"] - now["start"])
        self.progress.setValue(int(1000 * min(1, max(0, (time.time() - now["start"]) / span))))
        mins = max(0, int((now["stop"] - time.time()) // 60))
        self.left.setText("ينتهي الآن" if mins < 1 else f"باقي {mins} د" if mins < 60 else f"باقي {mins // 60} س {mins % 60} د")
        desc = " ".join((now.get("desc") or "").split())
        self.now_desc.setText(desc if len(desc) <= 160 else desc[:157].rsplit(" ", 1)[0] + "…")
        self.now_desc.setVisible(bool(desc))
        if lst is None:                       # "now" came from the full guide: take what follows from there too
            lst = [{"title": t, "start": a, "stop": b} for eid in self.win._epg_ids(it)
                   for a, b, t in self.win.guide.get(eid, ()) if a >= now["stop"]][:8]
        self._upcoming = [e for e in lst if e["start"] >= now["stop"]][:8]
        self.next.setVisible(bool(self._upcoming))
        self._fill_next()


class DetailPage(QWidget):
    def __init__(self, win):
        super().__init__()
        self.win = win
        self.item = None
        self.info = {}
        outer = QVBoxLayout(self)
        outer.setContentsMargins(30, 22, 30, 22)
        outer.setSpacing(16)
        top = QHBoxLayout()
        back = QPushButton("  رجوع")
        back.setIcon(icon("back", TXT, size=18))
        back.setCursor(Qt.PointingHandCursor)
        back.clicked.connect(win.go_back)
        top.addWidget(back)
        top.addStretch(1)
        outer.addLayout(top)

        body = QHBoxLayout()
        body.setSpacing(32)
        self.poster = QLabel()
        self.poster.setFixedSize(250, 370)
        self.poster.setAlignment(Qt.AlignCenter)
        self.poster.setStyleSheet(f"background:{SURF2}; border-radius:16px;")
        pc = QVBoxLayout()
        pc.addWidget(self.poster)
        pc.addStretch(1)
        body.addLayout(pc)

        col = QVBoxLayout()
        col.setSpacing(12)
        self.title = label("", "hero", wrap=True)
        col.addWidget(self.title)
        self.meta = QHBoxLayout()
        self.meta.setSpacing(8)
        col.addLayout(self.meta)
        self.plot = label("", wrap=True)
        self.plot.setStyleSheet(f"color:#c9ccd1; font-size:{10.5 * UI['scale']:.1f}pt;")
        self.plot.setMaximumWidth(860)
        col.addWidget(self.plot)
        self.credits = label("", "muted", wrap=True)
        self.credits.setMaximumWidth(860)
        col.addWidget(self.credits)
        btns = QHBoxLayout()
        btns.setSpacing(10)
        self.btn_resume = QPushButton()
        self.btn_resume.setObjectName("primary")
        self.btn_resume.setIcon(icon("play", ON_ACC, size=18))
        self.btn_resume.clicked.connect(lambda: self._play(resume=True))
        self.btn_play = QPushButton()
        self.btn_play.setIcon(icon("play", "#ffffff", size=18))
        self.btn_play.clicked.connect(lambda: self._play(resume=False))
        self.btn_fav = QPushButton()
        self.btn_fav.clicked.connect(self._fav)
        for b in (self.btn_resume, self.btn_play, self.btn_fav):
            b.setCursor(Qt.PointingHandCursor)
            btns.addWidget(b)
        btns.addStretch(1)
        col.addSpacing(4)
        col.addLayout(btns)

        self.series_box = QWidget()
        sb = QVBoxLayout(self.series_box)
        sb.setContentsMargins(0, 10, 0, 0)
        sb.setSpacing(10)
        self.season_row = QHBoxLayout()
        self.season_row.setSpacing(8)
        sb.addLayout(self.season_row)
        self.season_group = QButtonGroup(self)
        self.ep_model = ListModel()
        self.ep_view = make_list(EpisodeDelegate(win))
        self.ep_view.setModel(self.ep_model)
        self.ep_view.clicked.connect(lambda i: self._play_episode(i.data(Qt.UserRole)))
        self.ep_view.activated.connect(lambda i: self._play_episode(i.data(Qt.UserRole)))
        sb.addWidget(self.ep_view, 1)
        col.addWidget(self.series_box, 1)
        self.status = label("", "muted")
        col.addWidget(self.status)
        col.addStretch(0)
        body.addLayout(col, 1)
        outer.addLayout(body, 1)

    def paintEvent(self, e):
        p = QPainter(self)
        p.fillRect(self.rect(), QColor(BG))
        url = self.info.get("backdrop") or (self.item.logo if self.item else "")
        pm = self.win.images.get(url, self.width(), self.height(), fill=True) if url else None
        if pm:
            sz = pm.deviceIndependentSize()
            p.drawPixmap(int((self.width() - sz.width()) / 2), int((self.height() - sz.height()) / 2), pm)
            p.fillRect(self.rect(), QColor(9, 9, 11, 150 if self.info.get("backdrop") else 195))   # a stretched poster is rough
            for g, stops in ((QLinearGradient(self.width(), 0, self.width() * 0.15, 0), ((0, 235), (0.55, 200), (1, 0))),
                             (QLinearGradient(0, self.height(), 0, self.height() * 0.3), ((0, 255), (1, 0)))):
                for at, al in stops:
                    g.setColorAt(at, QColor(9, 9, 11, al))
                p.fillRect(self.rect(), g)

    def open(self, item):
        self.item = item
        self.info = {}
        self.title.setText(iso(item.name))
        self.plot.setText(item.extra.get("plot", ""))
        self.credits.setText("")
        self._meta(item.year, item.rating, item.extra.get("genre", ""), "")
        self._poster()
        is_series = item.kind == "series" and not item.url
        self.series_box.setVisible(is_series)
        self.btn_play.setVisible(not is_series)
        self.ep_model.set_items([])
        self._clear_seasons()
        self.refresh_buttons()
        self.update()
        if self.win.client_kind() != "xtream" or not (is_series or item.kind == "vod"):
            self.status.setText("")
            return
        self.status.setText("جاري تحميل التفاصيل…")
        fn = self.win.client.series_info if is_series else self.win.client.vod_info
        run_async(lambda: fn(item), lambda res, err, it=item: self._loaded(it, res, err))

    def _loaded(self, item, info, err):
        if item is not self.item:
            return
        if err:
            self.status.setText(f"تعذر تحميل التفاصيل: {core.human_error(err)}")
            return
        self.status.setText("")
        self.info = info
        if info.get("plot"):
            self.plot.setText(info["plot"])
        cr = []
        if info.get("director"):
            cr.append(f"إخراج: {info['director']}")
        if info.get("cast"):
            cr.append(f"بطولة: {info['cast']}")
        self.credits.setText("\n".join(cr))
        self._meta(info.get("year"), info.get("rating"), info.get("genre"), info.get("duration"))
        self._poster()
        if "seasons" in info:
            self._seasons(info["seasons"])
        self.update()

    def _meta(self, year, rating, genre, duration):
        while self.meta.count():
            w = self.meta.takeAt(0).widget()
            if w:
                w.deleteLater()
        if rating:
            b = label(f"★ {rating}", "badge")
            b.setStyleSheet(f"color:{GOLD}; font-weight:700;")
            self.meta.addWidget(b)
        for v in (year, duration, genre):
            if v:
                self.meta.addWidget(label(str(v), "badge"))
        self.meta.addStretch(1)

    def _poster(self):
        url = self.info.get("poster") or (self.item.logo if self.item else "")
        pm = self.win.images.get(url, 250, 370, fill=True)
        if not pm:
            self.poster.setPixmap(svg_pixmap("movie", DIM, 56))
            return
        out = QPixmap(pm.size())
        out.setDevicePixelRatio(pm.devicePixelRatio())
        out.fill(Qt.transparent)
        p = QPainter(out)
        p.setRenderHint(QPainter.Antialiasing)
        path = QPainterPath()
        path.addRoundedRect(QRectF(0, 0, 250, 370), 16, 16)
        p.setClipPath(path)
        sz = pm.deviceIndependentSize()
        p.drawPixmap(int((250 - sz.width()) / 2), int((370 - sz.height()) / 2), pm)
        p.end()
        self.poster.setPixmap(out)

    def images_loaded(self, urls):
        if self.item and urls & {self.info.get("poster"), self.info.get("backdrop"), self.item.logo}:
            self._poster()
            self.update()

    def _clear_seasons(self):
        for b in self.season_group.buttons():
            self.season_group.removeButton(b)
            b.deleteLater()
        while self.season_row.count():
            self.season_row.takeAt(0)

    def _seasons(self, seasons):
        self._clear_seasons()
        if not seasons:
            self.status.setText("لا توجد حلقات")
            return
        for i, (s, eps) in enumerate(seasons.items()):
            b = QPushButton(f"الموسم {s}")
            b.setObjectName("chip")
            b.setCheckable(True)
            b.setCursor(Qt.PointingHandCursor)
            b.setMinimumWidth(QFontMetrics(_font(b.font(), bold=True)).horizontalAdvance(b.text()) + 44)
            b.clicked.connect(lambda _=False, e=eps: self.ep_model.set_items(e))
            self.season_group.addButton(b)
            self.season_row.addWidget(b)
            if i == 0:
                b.setChecked(True)
                self.ep_model.set_items(eps)
        self.season_row.addStretch(1)

    def refresh_buttons(self):
        it = self.item
        if not it:
            return
        pos = self.win.positions.get(it.key) if it.url else None
        self.btn_resume.setVisible(bool(pos))
        if pos:
            self.btn_resume.setText(f"  استكمال من {fmt_ms(pos[0])}")
            self.btn_play.setObjectName("")
            self.btn_play.setText("  من البداية")
            self.btn_play.setIcon(icon("play", TXT, size=18))
        else:
            self.btn_play.setObjectName("primary")
            self.btn_play.setText("  تشغيل")
            self.btn_play.setIcon(icon("play", ON_ACC, size=18))
        repolish(self.btn_play)
        fav = it.key in self.win.favs
        self.btn_fav.setIcon(icon("starf" if fav else "star", GOLD if fav else TXT, size=18))
        self.btn_fav.setText("  في المفضلة" if fav else "  أضف للمفضلة")
        self.ep_view.viewport().update()

    def _play(self, resume):
        pos = self.win.positions.get(self.item.key) if resume else None
        self.win.play(self.item, start_ms=pos[0] if pos else 0)

    def _episode_item(self, ep):
        s = ep.extra.get("season", "")
        return core.Item("episode", f"{self.item.name} — م{s} ح{ep.num}  {ep.name}", ep.url,
                         self.item.name, ep.logo or self.item.logo, ep.id, ep.num)

    def _play_episode(self, ep):
        pos = self.win.positions.get(ep.key)
        eps = self.ep_model.items
        after = eps[eps.index(ep) + 1:] if ep in eps else []
        self.win.play(self._episode_item(ep), start_ms=pos[0] if pos else 0)
        self.win.next_episodes = [self._episode_item(e) for e in after]

    def _fav(self):
        self.win.toggle_fav(self.item)
        self.refresh_buttons()



WEEKDAYS = ["الاثنين", "الثلاثاء", "الأربعاء", "الخميس", "الجمعة", "السبت", "الأحد"]


def day_name(ts):
    d = datetime.date.fromtimestamp(ts)
    diff = (d - datetime.date.today()).days
    return {0: "اليوم", -1: "أمس", 1: "بكرة"}.get(diff, f"{WEEKDAYS[d.weekday()]}  {d:%d/%m}")


class ScheduleDelegate(QStyledItemDelegate):
    def __init__(self, can_archive):
        super().__init__()
        self.can_archive = can_archive

    def sizeHint(self, opt, idx):
        return QSize(100, px(40) if isinstance(idx.data(Qt.UserRole), str) else px(58))

    def paint(self, p, opt, idx):
        row = idx.data(Qt.UserRole)
        p.save()
        p.setRenderHint(QPainter.Antialiasing)
        box = _Box(opt.rect.adjusted(8, 0, -8, 0), opt.direction == Qt.RightToLeft)
        if isinstance(row, str):  # day header
            p.setFont(_font(opt.font, 1.05, True))
            p.setPen(QColor(HI))
            p.drawText(box(4, 10, opt.rect.width() - 24, 26), box.lead() | Qt.AlignVCenter, row)
            p.restore()
            return
        r = opt.rect.adjusted(8, 2, -8, -2)
        now = time.time()
        live = row["start"] <= now < row["stop"]
        past = row["stop"] <= now
        playable = past and row.get("archive") and self.can_archive
        if live:
            _rounded(p, r, 14, "#2a1619")
        elif playable and opt.state & QStyle.State_MouseOver:
            _rounded(p, r, 14, "#252935")
        elif opt.state & QStyle.State_MouseOver:
            _rounded(p, r, 11, SURF2)
        b = _Box(r, opt.direction == Qt.RightToLeft)
        tf = _font(opt.font, 0.92)
        p.setFont(tf)
        p.setPen(QColor(MUTED if not past or playable else DIM))
        times = f"\u200f{hhmm(row['start'])} – {hhmm(row['stop'])}"
        tcol = QFontMetrics(tf).horizontalAdvance(times) + 6          # time column follows the font size
        p.drawText(b(12, 0, tcol, r.height()), b.lead() | Qt.AlignVCenter, times)
        tag, col = (("مباشر الآن", RED) if live else ("▶  إعادة", SURF2) if playable else ("", None))
        tagw = QFontMetrics(_font(opt.font, 0.85, True)).horizontalAdvance(tag) + 18 if tag else 0
        bold = _font(opt.font, bold=True)
        x0 = 12 + tcol + 16
        tw = r.width() - x0 - tagw - 24
        p.setFont(bold)
        p.setPen(QColor("white" if (not past or playable) else DIM))
        p.drawText(b(x0, 0, tw, r.height()), b.lead() | Qt.AlignVCenter,
                   elide(QFontMetrics(bold), row["title"], tw))
        if tag:
            small = _font(opt.font, 0.85, True)
            p.setFont(small)
            tw2 = QFontMetrics(small).horizontalAdvance(tag) + 18
            tr = b(r.width() - tw2 - 10, (r.height() - 22) // 2, tw2, 22)
            _rounded(p, tr, 11, col)
            p.setPen(QColor(ON_ACC if live else TXT))
            p.drawText(tr, Qt.AlignCenter, tag)
        p.restore()


class ScheduleDialog(DarkDialog):
    def __init__(self, win, channel):
        super().__init__(win)
        self.win, self.channel = win, channel
        self.setWindowTitle(f"جدول البرامج — {core.clean_name(channel.name)}")
        self.resize(min(620, win.width() - 40), min(680, win.height() - 60))
        lay = QVBoxLayout(self)
        lay.setContentsMargins(18, 18, 18, 18)
        lay.setSpacing(10)
        head = QHBoxLayout()
        head.addWidget(label(iso(core.clean_name(channel.name)), "h2", elide=True), 1)
        arch = channel.extra.get("archive")
        tag = label(f"أرشيف {channel.extra.get('archive_days') or ''} أيام" if arch else "بدون أرشيف", "badge")
        if arch:
            tag.setStyleSheet(f"color:{HI}; font-weight:700;")
        head.addWidget(tag)
        lay.addLayout(head)
        lay.addWidget(label("اضغط على أي برنامج فات وعليه \"إعادة\" عشان تشوفه من الأرشيف." if arch else
                            "هذي القناة ما تدعم مشاهدة البرامج اللي فاتت.", "muted", wrap=True))
        self.model = ListModel()
        self.view = make_list(ScheduleDelegate(bool(arch)))
        self.view.setUniformItemSizes(False)
        self.view.setModel(self.model)
        self.view.clicked.connect(self._clicked)
        self.view.activated.connect(self._clicked)
        lay.addWidget(self.view, 1)
        self.status = label("جاري تحميل الجدول…", "muted")
        self.status.setAlignment(Qt.AlignCenter)
        lay.addWidget(self.status)
        client = win.client
        run_async(lambda: client.epg_table(channel), self._loaded)

    def _loaded(self, rows, err):
        if err or not rows:
            self.status.setText(f"تعذر تحميل الجدول: {core.human_error(err)}" if err else "ما فيه جدول برامج لهذي القناة")
            return
        self.status.hide()
        out, last, now_row = [], None, 0
        for r in rows:
            d = day_name(r["start"])
            if d != last:
                out.append(d)
                last = d
            if r["start"] <= time.time() < r["stop"]:
                now_row = len(out)
            out.append(r)
        self.model.set_items(out)
        self.view.scrollTo(self.model.index(now_row), QListView.PositionAtCenter)

    def _clicked(self, idx):
        row = idx.data(Qt.UserRole)
        if isinstance(row, dict) and row["stop"] <= time.time() and row.get("archive") \
                and self.channel.extra.get("archive"):
            self.accept()
            self.win.play_catchup(self.channel, row)


class ChannelPicker(DarkDialog):
    def __init__(self, win, title="اختر قناة"):
        super().__init__(win)
        self.win = win
        self.choice = None
        self.setWindowTitle(title)
        self.resize(520, 680)
        lay = QVBoxLayout(self)
        lay.setContentsMargins(16, 16, 16, 16)
        lay.setSpacing(10)
        lay.addWidget(label(title, "h2"))
        row = QHBoxLayout()
        self.search = QLineEdit()
        self.search.setPlaceholderText("بحث…")
        self.search.addAction(icon("search", DIM, size=18), QLineEdit.LeadingPosition)
        self.search.textChanged.connect(self._filter)
        self.cat = QComboBox()
        self.cat.currentIndexChanged.connect(self._filter)
        row.addWidget(self.search, 2)
        row.addWidget(self.cat, 1)
        lay.addLayout(row)
        self.model = ListModel()
        self.view = make_list(ChannelDelegate(win))
        self.view.setModel(self.model)
        self.view.clicked.connect(self._pick)
        self.view.activated.connect(self._pick)
        lay.addWidget(self.view, 1)
        self.items = win.live.items or []
        self.cat.addItem(ALL, None)
        if win.favs:
            self.cat.addItem(FAV, "FAV")
        for c in win.live.cats:
            self.cat.addItem(c, c)
        self._filter()
        self.search.setFocus()

    def _filter(self):
        q = core.search_norm(self.search.text())
        c = self.cat.currentData()
        res = [i for i in self.items if (not q or q in core.search_norm(i.name)) and
               (c is None or (c == "FAV" and i.key in self.win.favs) or i.cat == c)]
        self.model.set_items(res)

    def _pick(self, idx):
        self.choice = idx.data(Qt.UserRole)
        self.accept()


class MVCell(QFrame):
    def __init__(self, page, index):
        super().__init__()
        self.page, self.index = page, index
        self.win = page.win
        self.item = None
        self.player = None
        self.retries = 0
        self.setObjectName("mvcell")
        lay = QVBoxLayout(self)
        lay.setContentsMargins(2, 2, 2, 2)
        lay.setSpacing(0)
        head = QFrame()
        head.setObjectName("mvhead")
        head.setFixedHeight(38)
        hl = QHBoxLayout(head)
        hl.setContentsMargins(10, 2, 6, 2)
        hl.setSpacing(2)
        self.title = label(f"شاشة {index + 1}", "h3")
        self.title.setSizePolicy(QSizePolicy.Ignored, QSizePolicy.Preferred)
        hl.addWidget(self.title, 1)
        self.b_audio = ghost("mute", "اسمع صوت هذي الشاشة", 18)
        self.b_audio.clicked.connect(lambda: page.set_active(self.index))
        self.b_pick = ghost("list", "تغيير القناة", 18)
        self.b_pick.clicked.connect(self.pick)
        self.b_full = ghost("full", "تكبير هذي الشاشة (دبل كلك)", 18)
        self.b_full.clicked.connect(lambda: page.toggle_expand(self.index))
        self.b_close = ghost("close", "إيقاف", 18)
        self.b_close.clicked.connect(self.clear)
        for b in (self.b_audio, self.b_pick, self.b_full, self.b_close):
            hl.addWidget(b)
        lay.addWidget(head)
        self.video = VideoWidget()
        self.video.setStyleSheet("background:#000;")
        self.video.msg.setText("＋\nاضغط لاختيار قناة")
        self.video.clicked.connect(self._clicked)
        self.video.double_clicked.connect(lambda: self.item and page.toggle_expand(self.index))
        lay.addWidget(self.video, 1)
        self._update_buttons()

    def mousePressEvent(self, e):
        self._clicked()

    def _clicked(self):
        if self.item is None:
            self.pick()
        else:
            self.page.set_active(self.index)

    def pick(self):
        if "live" not in self.win.data:
            self.win.load_section("live")
            box = QMessageBox(QMessageBox.Information, APP_NAME, "جاري تحميل القنوات، جرّب بعد ثواني.", QMessageBox.Ok, self)
            dark_frame(box)
            box.exec()
            return
        dlg = ChannelPicker(self.win, f"قناة للشاشة {self.index + 1}")
        if dlg.exec() and dlg.choice:
            self.set_channel(dlg.choice)
            self.page.set_active(self.index)

    def _ensure_player(self):
        if self.player is None:
            self.player = Player()
            self.player.attach(self.video)
            self.player.state.connect(self._state)
        return not self.player.error

    def set_channel(self, item):
        self.item = item
        self.retries = 0
        self.title.setText(f"{item.num}  {iso(item.name)}" if item.num else iso(item.name))
        if not self._ensure_player():
            self.video.msg.setText(self.player.error)
            return
        self.video.msg.setText("جاري الاتصال…")
        self.player.play(self.win.resolve(item).url, 0, int(self.win.settings.get("buffer", 1500)),
                         opts=self.win.play_opts())
        self.player.set_volume(self.win.live.controls.vol.value())
        self._update_buttons()

    def resume(self):
        if self.item is not None:
            self.set_channel(self.item)

    def stop(self):
        if self.player is not None:
            self.player.stop()

    def clear(self):
        self.stop()
        self.item = None
        self.title.setText(f"شاشة {self.index + 1}")
        self.video.msg.setText("＋\nاضغط لاختيار قناة")
        if self.page.expanded == self.index:
            self.page.toggle_expand(self.index)
        self._update_buttons()

    def apply_audio(self):
        if self.player is not None and self.item is not None:
            self.player.set_audio_enabled(self.page.active == self.index)

    def set_active(self, on):
        self.setProperty("active", "true" if on else "false")
        repolish(self)
        self.apply_audio()
        self.b_audio.setIcon(icon("vol" if on else "mute", HI if on else MUTED, size=18))

    def _update_buttons(self):
        has = self.item is not None
        for b in (self.b_audio, self.b_full, self.b_close):
            b.setVisible(has)

    def _state(self, st):
        if st == "novlc":
            self.video.msg.setText(self.player.error)
        elif st == "playing":
            self.retries = 0
            self.video.msg.setText("")
            for ms in (300, 1000, 2500):   # audio tracks appear a moment after playback starts
                QTimer.singleShot(ms, self.apply_audio)
        elif st in ("error", "ended") and self.item is not None and self.page.isVisible():
            if self.retries < 3:
                self.retries += 1
                self.video.msg.setText(f"انقطع البث — إعادة الاتصال ({self.retries}/3)…")
                QTimer.singleShot(2000, lambda it=self.item: self.item is it and self.player.play(
                    self.win.resolve(it).url, 0, int(self.win.settings.get("buffer", 1500)),
                    opts=self.win.play_opts()))
            else:
                self.video.msg.setText("القناة لا تعمل — ممكن اشتراكك ما يسمح بعدد اتصالات أكثر")


class MultiViewPage(QWidget):
    def __init__(self, win):
        super().__init__()
        self.win = win
        self.mode = int(win.settings.get("mv_mode", 2))
        self.active = 0
        self.expanded = None
        lay = QVBoxLayout(self)
        lay.setContentsMargins(14, 14, 14, 14)
        lay.setSpacing(12)
        self.top = QFrame()
        self.top.setObjectName("panel")
        tl = QHBoxLayout(self.top)
        tl.setContentsMargins(18, 10, 14, 10)
        tl.setSpacing(10)
        tl.addWidget(label("مشاهدة متعددة", "h2"))
        tl.addSpacing(10)
        grp = QButtonGroup(self)
        self.mode_btns = {}
        for n, t in ((2, "شاشتين"), (4, "4 شاشات")):
            b = QPushButton(t)
            b.setObjectName("chip")
            b.setCheckable(True)
            b.setCursor(Qt.PointingHandCursor)
            b.clicked.connect(lambda _=False, n=n: self.set_mode(n))
            grp.addButton(b)
            tl.addWidget(b)
            self.mode_btns[n] = b
        tl.addSpacing(10)
        self.hint = label("", "muted", wrap=True)
        tl.addWidget(self.hint, 1)
        stop = QPushButton("  إيقاف الكل")
        stop.setIcon(icon("close", TXT, size=16))
        stop.setCursor(Qt.PointingHandCursor)
        stop.clicked.connect(self.stop_all)
        tl.addWidget(stop)
        lay.addWidget(self.top)
        self.grid = QGridLayout()
        self.grid.setSpacing(10)
        self.cells = [MVCell(self, i) for i in range(4)]
        for i, c in enumerate(self.cells):
            self.grid.addWidget(c, i // 2, i % 2)
        lay.addLayout(self.grid, 1)
        self.set_mode(self.mode, initial=True)
        self.set_active(0)

    def update_hint(self):
        ui = (self.win.account_info or {}).get("user_info", {})
        mx = str(ui.get("max_connections") or "")
        if mx.isdigit():
            n = int(mx)
            if n >= self.mode:
                txt = f"كل شاشة تستهلك اتصال، واشتراكك يسمح بـ {n}"
            elif n == 1:
                txt = "اشتراكك يسمح باتصال واحد، فبتشتغل شاشة وحدة بس"
            else:
                txt = f"اشتراكك يسمح بـ {n} اتصال، فبتشتغل أول {n} شاشات بس"
            self.hint.setText(txt)
            self.hint.setStyleSheet(f"color:{GOLD};" if n < self.mode else "")
        else:
            self.hint.setText("كل شاشة تستهلك اتصال من اشتراكك. الصوت من الشاشة المحددة بس.")

    def set_mode(self, n, initial=False):
        self.mode = n
        self.mode_btns[n].setChecked(True)
        self.win.settings["mv_mode"] = n
        if self.expanded is not None:
            self.toggle_expand(self.expanded)
        for i, c in enumerate(self.cells):
            show = i < n
            c.setVisible(show)
            if not show:
                c.clear()
        self.grid.setRowStretch(0, 1)
        self.grid.setRowStretch(1, 1 if n == 4 else 0)
        if self.active >= n:
            self.set_active(0)
        self.update_hint()

    def set_active(self, i):
        self.active = i
        for k, c in enumerate(self.cells):
            c.set_active(k == i)

    def toggle_expand(self, i):
        if self.expanded == i:
            self.expanded = None
            for k, c in enumerate(self.cells):
                c.setVisible(k < self.mode)
            self.top.show()
            self.win.nav.show()
        else:
            self.expanded = i
            for k, c in enumerate(self.cells):
                c.setVisible(k == i)
            self.top.hide()
            self.win.nav.hide()
            self.set_active(i)

    def enter(self):
        self.update_hint()
        for c in self.cells[:self.mode]:
            c.resume()

    def leave(self):
        if self.expanded is not None:
            self.toggle_expand(self.expanded)
        for c in self.cells:
            c.stop()

    def stop_all(self):
        for c in self.cells:
            c.clear()

    def set_volume(self, v):
        for c in self.cells:
            if c.player is not None:
                c.player.set_volume(v)


class AccountPage(QWidget):
    BUFFERS = [(800, "قليل — تبديل أسرع"), (1500, "متوسط (افتراضي)"), (3000, "كبير"),
               (6000, "كبير جداً — للنت الضعيف")]

    def __init__(self, win):
        super().__init__()
        self.win = win
        # V3: the sections down the start side, the chosen one beside them
        outer = QVBoxLayout(self)
        outer.setContentsMargins(30, 22, 30, 22)
        outer.setSpacing(14)
        outer.addWidget(label("الإعدادات", "h1"))
        body = QHBoxLayout()
        body.setSpacing(18)
        side = QFrame()
        side.setObjectName("panel")
        side.setFixedWidth(px(230))
        self._side = QVBoxLayout(side)
        self._side.setContentsMargins(10, 12, 10, 12)
        self._side.setSpacing(4)
        self._side_group = QButtonGroup(self)
        self._stack = QStackedWidget()
        body.addWidget(side)
        body.addWidget(self._stack, 1)
        outer.addLayout(body, 1)
        lay_app = self._page("المظهر")
        lay_home = self._page("الرئيسية")
        lay_play = self._page("التشغيل")
        lay_sound = self._page("الصوت والترجمة")
        lay_net = self._page("الاتصال")
        lay = self._page("الحساب")
        lay_upd = self._page("التحديثات")
        self.lay_log = self._page("سجل المشاكل")
        self._update_card(lay_upd)
        self._home_card(lay_home)
        self._sound_card(lay_sound)
        self._net_card(lay_net)
        self._log_card(self.lay_log)

        card = QFrame()
        card.setObjectName("card")
        cl = QVBoxLayout(card)
        cl.setContentsMargins(24, 20, 24, 20)
        cl.setSpacing(10)
        cl.addWidget(label("الاشتراك", "h2"))
        self.rows = QVBoxLayout()
        self.rows.setSpacing(9)
        cl.addLayout(self.rows)
        row = QHBoxLayout()
        b1 = QPushButton("  تحديث القوائم")
        b1.setIcon(icon("refresh", TXT, size=18))
        b1.clicked.connect(win.reload_all)
        b2 = QPushButton("  تسجيل الخروج")
        b2.setIcon(icon("logout", TXT, size=18))
        b2.clicked.connect(lambda: ask(win, "تسجّل خروج؟", "بنرجع لشاشة الدخول، واشتراكك يبقى محفوظ فيها.", "سجّل خروج", "رجوع")
                           and win.logout())
        for b in (b1, b2):
            b.setCursor(Qt.PointingHandCursor)
            row.addWidget(b)
        b3 = QPushButton("  مجلد التسجيلات")
        b3.setIcon(icon("rec", RED, size=14))
        b3.setCursor(Qt.PointingHandCursor)
        b3.clicked.connect(lambda: QDesktopServices.openUrl(QUrl.fromLocalFile(recordings_dir())))
        row.addWidget(b3)
        row.addStretch(1)
        cl.addSpacing(8)
        cl.addLayout(row)
        lay.addWidget(card)

        self.acc_card = QFrame()
        self.acc_card.setObjectName("card")
        ac = QVBoxLayout(self.acc_card)
        ac.setContentsMargins(24, 20, 24, 20)
        ac.setSpacing(10)
        ac.addWidget(label("إدارة الاشتراكات", "h2"))
        self.acc_rows = QVBoxLayout()
        self.acc_rows.setSpacing(8)
        ac.addLayout(self.acc_rows)
        add = QPushButton("  إضافة اشتراك")
        add.setIcon(icon("plus", TXT, size=16))
        add.setCursor(Qt.PointingHandCursor)
        add.clicked.connect(win.logout)
        ar = QHBoxLayout()
        ar.addWidget(add)
        ar.addStretch(1)
        ac.addLayout(ar)
        lay.addWidget(self.acc_card)

        lay = lay_play
        card2 = QFrame()
        card2.setObjectName("card")
        c2 = QVBoxLayout(card2)
        c2.setContentsMargins(24, 20, 24, 20)
        c2.setSpacing(12)
        c2.addWidget(label("التشغيل", "h2"))
        card_app = QFrame()
        card_app.setObjectName("card")
        ca = QVBoxLayout(card_app)
        ca.setContentsMargins(24, 20, 24, 20)
        ca.setSpacing(12)
        ca.addWidget(label("المظهر", "h2"))
        lay_app.addWidget(card_app)
        r0 = QHBoxLayout()
        r0.addWidget(label("حجم الخط:"))
        self.fsize = QComboBox()
        for v, t in ((1.0, "صغير"), (1.15, "متوسط"), (1.3, "كبير"), (1.5, "كبير جداً")):
            self.fsize.addItem(t, v)
        cur = float(win.settings.get("ui_scale", 1.15))
        self.fsize.setCurrentIndex(min(range(4), key=lambda i: abs(self.fsize.itemData(i) - cur)))
        self.fsize.currentIndexChanged.connect(self._fsize)
        r0.addWidget(self.fsize)
        r0.addStretch(1)
        ca.addLayout(r0)
        self.cb_motion = self._check(ca, "تقليل الحركة: الصور والقوائم تتبدّل بدون حركة", "reduce_motion", False)
        c2.addWidget(self._row("يفتح التطبيق على", lambda: dict(self.STARTS).get(win.start_page()),
                               lambda: self._pick_one("يفتح التطبيق على", self.STARTS, "start_page", win.start_page())))
        c2.addWidget(self._row("ترتيب القنوات", lambda: "الرياضية العربية أولاً" if win.settings.get("sports_first") else "مثل الاشتراك",
                               self._flip_order))
        r = QHBoxLayout()
        r.addWidget(label("التخزين المؤقت (لو القنوات تقطّع كبّره):"))
        self.buffer = QComboBox()
        for ms, t in self.BUFFERS:
            self.buffer.addItem(f"{t}  ({ms / 1000:g} ث)", ms)
        values = [b[0] for b in self.BUFFERS]
        cur = int(win.settings.get("buffer", 1500))
        self.buffer.setCurrentIndex(values.index(cur) if cur in values else 1)
        self.buffer.currentIndexChanged.connect(self._buffer)
        r.addWidget(self.buffer)
        r.addStretch(1)
        c2.addLayout(r)
        r2 = QHBoxLayout()
        r2.addWidget(label("صيغة البث المباشر:"))
        self.fmt = QComboBox()
        self.fmt.addItem("MPEG-TS (افتراضي)", "ts")
        self.fmt.addItem("HLS (m3u8)", "m3u8")
        self.fmt.setCurrentIndex(1 if win.settings.get("live_format") == "m3u8" else 0)
        self.fmt.currentIndexChanged.connect(self._format)
        r2.addWidget(self.fmt)
        r2.addWidget(label("جرّب الثنتين: بعض المزودين يعطون جودة أعلى بوحدة منهم", "dim"))
        r2.addStretch(1)
        c2.addLayout(r2)
        self.cb_merge = QCheckBox("دمج نسخ القناة الوحدة (SD / HD / FHD / 4K) في قناة وحدة وتشغيل الأعلى جودة")
        self.cb_merge.setChecked(win.settings.get("merge", True))
        self.cb_merge.toggled.connect(self._merge)
        c2.addWidget(self.cb_merge)
        self.cb_mcat = QCheckBox("دمج التصنيفات المتكررة (مثل THMANYAH ᴮᴱ و THMANYAH F و THMANYAH ⁸ᴷ) في تصنيف واحد")
        self.cb_mcat.setChecked(win.settings.get("merge_cats", True))
        self.cb_mcat.toggled.connect(self._merge_cats)
        c2.addWidget(self.cb_mcat)
        self.cb_deint = QCheckBox("حركة أنعم للقنوات المتداخلة 1080i — 50 فريم بدل 25 (مستحسن للرياضة)")
        self.cb_deint.setChecked(win.settings.get("deinterlace", True))
        self.cb_deint.toggled.connect(lambda on: self._restart_opt("deinterlace", on))
        c2.addWidget(self.cb_deint)
        self.cb_up = QCheckBox("تحسين الصورة بكرت الشاشة — Super Resolution (تجريبي: NVIDIA RTX و Intel)")
        self.cb_up.setChecked(win.settings.get("upscale", False))
        self.cb_up.toggled.connect(self._upscale)
        c2.addWidget(self.cb_up)
        c2.addWidget(label("ملاحظة: التحسين يخلي الصورة أنعم بس ما يحوّل 480 إلى 1080 حقيقي.", "dim"))
        self.restart_note = label("يطبّق التغيير بعد ما تقفل البرنامج وتفتحه.", "dim")
        self.restart_note.setStyleSheet(f"color:{HI};")
        self.restart_note.hide()
        c2.addWidget(self.restart_note)
        c2.addWidget(label("الاختصارات", "h3"))
        keys = [("F11 / دبل كلك", "ملء الشاشة"), ("Esc", "رجوع"), ("↑ ↓  أو  Page Up/Down", "تغيير القناة"),
                ("أرقام", "الانتقال لرقم القناة"), ("Backspace", "القناة السابقة"), ("R", "تسجيل القناة"),
                ("مسافة", "إيقاف مؤقت"), ("← →", "تقديم وترجيع 10 ثواني"), ("N", "الحلقة التالية"),
                ("M", "كتم الصوت"), ("L", "إخفاء القوائم وتكبير الشاشة"), ("Ctrl + F", "بحث")]
        grid = QHBoxLayout()
        grid.setSpacing(24)
        for chunk in (keys[:6], keys[6:]):
            col = QVBoxLayout()
            col.setSpacing(6)
            for k, v in chunk:
                rr = QHBoxLayout()
                kl = label(k, "badge")
                kl.setStyleSheet("color:white;")
                rr.addWidget(kl)
                rr.addWidget(label(v, "muted"))
                rr.addStretch(1)
                col.addLayout(rr)
            grid.addLayout(col)
        grid.addStretch(1)
        c2.addLayout(grid)
        lay.addWidget(card2)
        for l in self._layouts:
            l.addStretch(1)
        self._side.addStretch(1)
        self._side_group.buttons()[0].setChecked(True)
        self._stack.setCurrentIndex(0)

    def _page(self, name):
        """A section: its button in the sidebar, its own scrolling page."""
        if not hasattr(self, "_layouts"):
            self._layouts = []
        b = QPushButton(name)
        b.setObjectName("sidebtn")
        b.setCheckable(True)
        b.setCursor(Qt.PointingHandCursor)
        i = len(self._layouts)
        b.clicked.connect(lambda: self._stack.setCurrentIndex(i))
        self._side_group.addButton(b)
        self._side.addWidget(b)
        scroll = QScrollArea()
        scroll.setWidgetResizable(True)
        scroll.setFrameShape(QFrame.NoFrame)
        inner = QWidget()
        inner.setObjectName("scrollinner")
        scroll.setWidget(inner)
        l = QVBoxLayout(inner)
        l.setContentsMargins(0, 0, 0, 0)
        l.setSpacing(16)
        self._stack.addWidget(scroll)
        self._layouts.append(l)
        return l

    STARTS = [("home", "الرئيسية"), ("live", "مباشر"), ("follow", "تابِع")]
    LANGS = [("ar", "العربية"), ("en", "English")]

    # ---- V3 rows: the name, what it is set to, a click changes it
    def _row(self, name, value, run=None):
        b = QPushButton()
        b.setObjectName("setrow")
        b.setMinimumHeight(px(46))
        h = QHBoxLayout(b)
        h.setContentsMargins(16, 6, 16, 6)
        n, v = label(name), label("", "muted", elide=True)
        v.setAlignment(Qt.AlignLeft | Qt.AlignAbsolute | Qt.AlignVCenter)
        for w in (n, v):
            w.setAttribute(Qt.WA_TransparentForMouseEvents)
        h.addWidget(n)
        h.addWidget(v, 1)
        b.setAccessibleName(name)

        def show():
            v.setText(str(value() or "—"))
        show()
        self.__dict__.setdefault("_shows", []).append(show)
        if run:
            b.setCursor(Qt.PointingHandCursor)
            b.clicked.connect(lambda: (run(), self.show_rows()))
        else:
            b.setFocusPolicy(Qt.NoFocus)
        return b

    def show_rows(self):
        for f in self._shows:
            f()

    def _card(self, lay, title, note=""):
        f = QFrame()
        f.setObjectName("card")
        c = QVBoxLayout(f)
        c.setContentsMargins(24, 20, 24, 20)
        c.setSpacing(8)
        c.addWidget(label(title, "h2"))
        lay.addWidget(f)
        return c

    def _check(self, lay, text, key, default, then=None):
        cb = QCheckBox(text)
        cb.setChecked(bool(self.win.settings.get(key, default)))

        def go(on):
            self.win.settings[key] = bool(on)
            self.win.save()
            if then:
                then()
        cb.toggled.connect(go)
        lay.addWidget(cb)
        return cb

    def _pick_one(self, title, options, key, cur, then=None):
        d = PickerDialog(self.win, title, options, [cur])
        if d.exec() == QDialog.Accepted:
            self.win.settings[key] = next(iter(d.chosen))
            self.win.save()
            if then:
                then()

    def _home_card(self, lay):
        w = self.win
        c = self._card(lay, "الرئيسية")
        c.addWidget(self._row("مدينة مواقيت الصلاة", lambda: today.city(w.settings.get("prayer_city", "riyadh")).name,
                              lambda: w.home.prayers.choose()))
        c.addWidget(self._row("البطولات اللي تتابعها",
                              lambda: f"{len(w.settings.get('follow_picks', today.DEFAULT_PICKS))} من {len(today.PICKS)}", self._picks))
        self.cb_scenes = self._check(c, "صور معالم المملكة خلف الرئيسية", "scenes", True, lambda: w.home.show_today() or w.home.update())
        self._check(c, "توقيت المباريات الحقيقي ونتائجها", "real_times", True, self._times_changed)
        c.addWidget(label("دليل المزوّد يكتب الإعادات كأنها مباريات جديدة، فنجيب الوقت الحقيقي و«مباشر» من جدول ESPN العام. "
                          "نرسل له التاريخ بس، بدون أي شي عن اشتراكك.", "dim", wrap=True))
        c.addWidget(label("مواقيت الصلاة بتقويم أم القرى، تنحسب في جهازك بدون إنترنت. «أهم مباريات اليوم» تعرض البطولات اللي تختارها، "
                          "السعودية أول.", "dim", wrap=True))

    def _times_changed(self):
        w = self.win
        w.fixtures = None
        w._games_cache = (None,)
        w.refresh_fixtures()

    def _update_card(self, lay):
        w = self.win
        c = self._card(lay, "التحديثات")
        c.addWidget(self._row("نسختك", lambda: update.VERSION))
        c.addWidget(self._row("ابحث عن تحديث", lambda: w.update_state, lambda: w.check_update(asked=True)))
        self._check(c, "نبّهني إذا نزلت نسخة جديدة", "update_check", True)
        c.addWidget(label("التحديث ينزل من صفحة البرنامج في GitHub، ونتأكد من سلامته قبل التركيب. "
                          "اشتراكك ومفضلتك وإعداداتك تبقى مثل ما هي.", "dim", wrap=True))

    def _picks(self):
        w = self.win
        d = PickerDialog(w, "البطولات اللي تتابعها", [(k, n) for k, n, _l in today.PICKS],
                         w.settings.get("follow_picks", today.DEFAULT_PICKS), multi=True)
        if d.exec() == QDialog.Accepted:
            w.settings["follow_picks"] = [k for k, _n, _l in today.PICKS if k in d.chosen]
            w.save()

    def refresh_home(self):
        self.show_rows()

    def _flip_order(self):
        w = self.win
        w.settings["sports_first"] = not w.settings.get("sports_first", False)
        w.save()
        w.rebuild_live()

    def _sound_card(self, lay):
        s = self.win.settings
        c = self._card(lay, "الصوت")
        langs = self.LANGS + [("", "لغة البث الأصلية")]
        c.addWidget(self._row("اللغة المفضّلة", lambda: dict(langs).get(s.get("audio_lang", "ar")),
                              lambda: self._pick_one("لغة الصوت المفضّلة", langs, "audio_lang", s.get("audio_lang", "ar"), self._restart_check)))
        c.addWidget(label("لو البث فيه أكثر من صوت يختار هذي اللغة أول. وتقدر تغيّرها من المشغّل.", "dim", wrap=True))
        c = self._card(lay, "الترجمة")
        self.cb_subs = self._check(c, "إظهار الترجمة إذا كانت موجودة", "subs_on", False, self._restart_check)
        c.addWidget(self._row("لغة الترجمة", lambda: dict(self.LANGS).get(s.get("subs_lang", "ar")),
                              lambda: self._pick_one("لغة الترجمة", self.LANGS, "subs_lang", s.get("subs_lang", "ar"), self._restart_check)))
        c.addWidget(label("أغلب القنوات المباشرة ما فيها ترجمة.", "dim"))
        self.restart_note2 = label("يطبّق التغيير بعد ما تقفل البرنامج وتفتحه.", "dim")
        self.restart_note2.setStyleSheet(f"color:{HI};")
        self.restart_note2.hide()
        lay.addWidget(self.restart_note2)

    def _restart_check(self):
        on = vlc_options(self.win.settings) != _VLC.get("opts")
        self.restart_note.setVisible(on)
        self.restart_note2.setVisible(on)

    def _net_card(self, lay):
        w = self.win
        self._probe = "اضغط للفحص"
        c = self._card(lay, "الاتصال")
        c.addWidget(self._row("حالة الاتصال بالسيرفر", lambda: "متصل" if w.client else "غير متصل"))
        c.addWidget(self._row("آخر تحديث للقوائم", lambda: self._when(w.settings.get("lists_at"))))
        c.addWidget(self._row("فحص الاتصال", lambda: self._probe, self._check_net))
        c.addWidget(self._row("حدّث القوائم الحين", lambda: "نحدّث…" if w.loading else "اضغط للتحديث", w.reload_all))

    @staticmethod
    def _when(ts):
        return f"{day_label(ts)} {hhmm(ts)}" if ts else "—"

    def _check_net(self):
        client = self.win.client
        if client is None or self._probe == "نفحص…":
            return
        self._probe, t0 = "نفحص…", time.monotonic()

        def done(_info, err):
            self._probe = f"ما ردّ: {core.human_error(err)}" if err else f"متصل  ·  {int((time.monotonic() - t0) * 1000)} ms"
            self.show_rows()
        run_async(client.auth, done)

    def _log_card(self, lay):
        c = self._card(lay, "سجل المشاكل")
        c.addWidget(label(f"يحفظ آخر {core.LOG_MAX} مشكلة في جهازك: الأخطاء، والقنوات والقوائم اللي ما اشتغلت، بدون روابط ولا بيانات اشتراكك.", "dim", wrap=True))
        self.log_rows = QVBoxLayout()
        self.log_rows.setSpacing(6)
        c.addLayout(self.log_rows)
        h = QHBoxLayout()
        self.b_copy, self.b_clear = QPushButton("نسخ السجل"), QPushButton("مسح السجل")
        self.b_copy.clicked.connect(lambda: (QApplication.clipboard().setText("\n\n".join(core.problems())), self.b_copy.setText("تم النسخ")))
        self.b_clear.clicked.connect(lambda: ask(self.win, "تمسح السجل؟", "تنشال كل المشاكل المحفوظة من هذا الجهاز.", "مسح", "رجوع")
                                     and (core.clear_problems(), self._show_log()))
        for b in (self.b_copy, self.b_clear):
            b.setCursor(Qt.PointingHandCursor)
            h.addWidget(b)
        h.addStretch(1)
        c.addLayout(h)

    def _show_log(self):
        while self.log_rows.count():
            x = self.log_rows.takeAt(0).widget()
            if x:
                x.hide()
                x.deleteLater()
        l = core.problems()
        for e in l:
            t = label(e, wrap=True)
            t.setTextInteractionFlags(Qt.TextSelectableByMouse)
            self.log_rows.addWidget(t)
        if not l:
            self.log_rows.addWidget(label("ما فيه مشاكل محفوظة.", "muted"))
        self.b_copy.setText("نسخ السجل")
        for b in (self.b_copy, self.b_clear):
            b.setVisible(bool(l))

    def enter(self):
        self.show_rows()
        self._show_log()

    def _fsize(self):
        self.win.settings["ui_scale"] = self.fsize.currentData()
        self.win.save()
        self.win.apply_scale(self.fsize.currentData())

    def _buffer(self):
        self.win.settings["buffer"] = self.buffer.currentData()
        self.win.save()

    def _format(self):
        self.win.settings["live_format"] = self.fmt.currentData()
        self.win.save()
        self.win.apply_live_format()

    def _merge(self, on):
        self.win.settings["merge"] = bool(on)
        self.win.save()
        self.win.rebuild_live()

    def _merge_cats(self, on):
        self.win.settings["merge_cats"] = bool(on)
        self.win.save()
        self.win.rebuild_live()

    def _upscale(self, on):
        self._restart_opt("upscale", on)

    def _restart_opt(self, key, on):
        self.win.settings[key] = bool(on)
        self.win.save()
        self.restart_note.setVisible(vlc_options(self.win.settings) != _VLC.get("opts"))

    def refresh_accounts(self):
        def clear(lay):
            while lay.count():
                it = lay.takeAt(0)
                if it.widget():
                    it.widget().deleteLater()
                elif it.layout():
                    clear(it.layout())
        clear(self.acc_rows)
        cur = account_key(self.win.settings) if self.win.settings.get("mode") else None
        for acc in self.win.settings.get("accounts", []):
            on = account_key(acc) == cur
            name = acc.get("name") or account_name(acc)
            r = QHBoxLayout()
            r.setSpacing(10)
            col = QVBoxLayout()
            col.setSpacing(0)
            col.addWidget(label(iso(name), elide=True))
            exp, seen = core.num(acc.get("exp")), core.num(acc.get("seen"))
            bits = ["رابط M3U" if acc.get("mode") == "m3u" else
                    f"{'انتهى' if exp < time.time() else 'ينتهي'} في {time.strftime('%Y-%m-%d', time.localtime(exp))}" if exp else
                    "تاريخ الانتهاء غير معروف"]
            if seen:
                bits.append(f"آخر دخول {time.strftime('%Y-%m-%d', time.localtime(seen))}")
            col.addWidget(label("   ·   ".join(bits), "dim", elide=True))
            r.addLayout(col, 1)
            t = label("نشط  ✓" if on else "غير نشط", "badge")
            if on:
                t.setStyleSheet(f"color:{HI}; font-weight:700;")
            r.addWidget(t)
            acts = [("تعديل البيانات", lambda a=acc: self.win.edit_account(a)), ("إزالة", lambda a=acc, o=on, n=name: self._remove(a, o, n))]
            if not on:
                acts.insert(0, ("تفعيل", lambda a=acc, n=name: ask(self.win, "تبدّل الاشتراك؟", f"بنشغّل «{iso(n)}» بدل الحالي.", "تفعيل")
                                and self.win.switch_account(a)))
            for text, fn in acts:
                b = QPushButton(text)
                b.setCursor(Qt.PointingHandCursor)
                b.clicked.connect(lambda _=False, fn=fn: fn())
                r.addWidget(b)
            self.acc_rows.addLayout(r)

    def _remove(self, acc, on, name):
        if on:
            if ask(self.win, "تزيل الاشتراك النشط؟", "بنرجع لشاشة الدخول، وتقدر تضيفه مرة ثانية.", "إزالة"):
                for k in ("mode", "xtream", "m3u"):
                    self.win.settings.pop(k, None)
                self.win.forget_account(acc)
                self.win.logout()
        elif ask(self.win, f"تزيل «{iso(name)}»؟", "ينشال من القائمة، وتقدر تضيفه مرة ثانية.", "إزالة"):
            self.win.forget_account(acc)

    def refresh(self, info):
        while self.rows.count():
            it = self.rows.takeAt(0)
            lay = it.layout()
            while lay and lay.count():
                w = lay.takeAt(0).widget()
                if w:
                    w.deleteLater()
        s = self.win.settings
        rows = []
        if s.get("mode") == "xtream":
            ui = (info or {}).get("user_info", {})
            exp = ui.get("exp_date")
            exp_s = "غير محدود"
            if exp and str(exp).isdigit():
                d = datetime.datetime.fromtimestamp(int(exp))
                exp_s = f"{d:%Y-%m-%d}   (باقي {max((d - datetime.datetime.now()).days, 0)} يوم)"
            status = {"Active": "فعّال ✓", "Expired": "منتهي", "Banned": "محظور", "Disabled": "موقوف"}.get(
                ui.get("status"), ui.get("status") or "—")
            rows = [("النوع", "Xtream Codes"), ("السيرفر", s["xtream"]["server"]),
                    ("اسم المستخدم", s["xtream"]["username"]), ("الحالة", status), ("ينتهي في", exp_s),
                    ("الاتصالات", f"{ui.get('active_cons', '0')} من {ui.get('max_connections', '—')}")]
        elif s.get("mode") == "m3u":
            rows = [("النوع", "قائمة M3U"), ("المصدر", core.mask_secret_url(s.get("m3u", "")))]
        for k, v in rows:
            r = QHBoxLayout()
            kl = label(k, "muted")
            kl.setFixedWidth(130)
            r.addWidget(kl)
            vl = label(str(v))
            vl.setTextInteractionFlags(Qt.TextSelectableByMouse)
            r.addWidget(vl)
            r.addStretch(1)
            self.rows.addLayout(r)


class LoginPage(QWidget):
    def __init__(self, win):
        super().__init__()
        self.win = win
        self.setObjectName("loginbg")
        self.setAttribute(Qt.WA_StyledBackground, True)
        outer = QVBoxLayout(self)
        outer.addStretch(1)
        h = QHBoxLayout()
        h.addStretch(1)
        card = QFrame()
        card.setObjectName("logincard")
        card.setFixedWidth(460)
        cl = QVBoxLayout(card)
        cl.setContentsMargins(36, 32, 36, 32)
        cl.setSpacing(12)
        logo = QLabel()
        logo.setPixmap(brand_pixmap(56))
        logo.setAlignment(Qt.AlignCenter)
        cl.addWidget(logo)
        t = label(APP_NAME, "h1")
        t.setAlignment(Qt.AlignCenter)
        cl.addWidget(t)
        st = label("قنوات مباشرة، أفلام ومسلسلات — في برنامج واحد خفيف", "muted", wrap=True)
        st.setAlignment(Qt.AlignCenter)
        cl.addWidget(st)
        cl.addSpacing(10)

        seg = QFrame()
        seg.setObjectName("segbox")
        sl = QHBoxLayout(seg)
        sl.setContentsMargins(4, 4, 4, 4)
        sl.setSpacing(4)
        self.b_xt = QPushButton("Xtream Codes")
        self.b_m3 = QPushButton("رابط M3U")
        grp = QButtonGroup(self)
        for b in (self.b_xt, self.b_m3):
            b.setObjectName("seg")
            b.setCheckable(True)
            b.setCursor(Qt.PointingHandCursor)
            grp.addButton(b)
            sl.addWidget(b)
        cl.addWidget(seg)

        self.stack = QStackedWidget()
        xt = QWidget()
        xl = QVBoxLayout(xt)
        xl.setContentsMargins(0, 6, 0, 0)
        xl.setSpacing(8)
        s = win.settings.get("xtream", {})
        self.server = self._field(xl, "السيرفر", "http://example.com:8080", s.get("server", ""))
        self.user = self._field(xl, "اسم المستخدم", "", s.get("username", ""))
        self.pwd = self._field(xl, "كلمة المرور", "", s.get("password", ""))
        self.pwd.setEchoMode(QLineEdit.Password)
        self.stack.addWidget(xt)
        m3 = QWidget()
        ml = QVBoxLayout(m3)
        ml.setContentsMargins(0, 6, 0, 0)
        ml.setSpacing(8)
        self.m3u = self._field(ml, "رابط القائمة أو ملف", "http://…/get.php?…", win.settings.get("m3u", ""))
        br = QPushButton("اختيار ملف من الجهاز…")
        br.setCursor(Qt.PointingHandCursor)
        br.clicked.connect(self._browse)
        ml.addWidget(br)
        ml.addStretch(1)
        self.stack.addWidget(m3)
        cl.addWidget(self.stack)
        self.b_xt.clicked.connect(lambda: self.stack.setCurrentIndex(0))
        self.b_m3.clicked.connect(lambda: self.stack.setCurrentIndex(1))
        if win.settings.get("mode") == "m3u":
            self.b_m3.setChecked(True)
            self.stack.setCurrentIndex(1)
        else:
            self.b_xt.setChecked(True)

        self.error = label("", "error", wrap=True)
        self.error.hide()
        cl.addWidget(self.error)
        cl.addSpacing(4)
        self.go = QPushButton("دخول")
        self.go.setObjectName("primary")
        self.go.setCursor(Qt.PointingHandCursor)
        self.go.setMinimumHeight(46)
        self.go.clicked.connect(self.submit)
        cl.addWidget(self.go)
        for f in (self.server, self.user, self.pwd, self.m3u):
            f.returnPressed.connect(self.submit)
        self.saved_box = QWidget()
        sv = QVBoxLayout(self.saved_box)
        sv.setContentsMargins(0, 8, 0, 0)
        sv.setSpacing(8)
        sv.addWidget(label("أو ادخل بحساب محفوظ:", "muted"))
        self.saved_rows = QVBoxLayout()
        self.saved_rows.setSpacing(6)
        sv.addLayout(self.saved_rows)
        cl.addWidget(self.saved_box)
        h.addWidget(card)
        h.addStretch(1)
        outer.addLayout(h)
        outer.addStretch(1)
        self.refresh_saved()

    editing = None

    def edit(self, acc):
        """«تعديل البيانات»: the saved details, ready to change."""
        m3u = acc.get("mode") == "m3u"
        (self.b_m3 if m3u else self.b_xt).setChecked(True)
        self.stack.setCurrentIndex(1 if m3u else 0)
        if m3u:
            self.m3u.setText(acc.get("m3u", ""))
        else:
            x = acc.get("xtream") or {}
            for f, k in ((self.server, "server"), (self.user, "username"), (self.pwd, "password")):
                f.setText(x.get(k, ""))
        self.editing = acc

    def refresh_saved(self):
        while self.saved_rows.count():
            w = self.saved_rows.takeAt(0).widget()
            if w:
                w.deleteLater()
        accs = self.win.settings.get("accounts", [])
        for acc in accs[:5]:
            b = QPushButton(acc.get("name") or account_name(acc))
            b.setIcon(icon("user", MUTED, size=16))
            b.setCursor(Qt.PointingHandCursor)
            b.clicked.connect(lambda _=False, a=acc: (setattr(self, "editing", None), self.win.login(a)))
            self.saved_rows.addWidget(b)
        self.saved_box.setVisible(bool(accs))

    @staticmethod
    def _field(lay, title, ph, val):
        lay.addWidget(label(title, "muted"))
        e = QLineEdit(val)
        e.setPlaceholderText(ph)
        lay.addWidget(e)
        return e

    def _browse(self):
        f, _ = QFileDialog.getOpenFileName(self, "اختيار قائمة", "", "M3U (*.m3u *.m3u8);;الكل (*.*)")
        if f:
            self.m3u.setText(f)

    def set_busy(self, busy, error=""):
        self.go.setEnabled(not busy)
        self.go.setText("جاري الاتصال…" if busy else "دخول")
        self.error.setText(error)
        self.error.setVisible(bool(error))

    def submit(self):
        if self.stack.currentIndex() == 0:
            s, u, p = self.server.text().strip(), self.user.text().strip(), self.pwd.text().strip()
            srv, lu, lp = core.split_xtream_link(s)      # a pasted get.php?username=..&password=.. link
            if srv != s:
                s, u, p = srv, u or lu, p or lp
                self.server.setText(s)
                self.user.setText(u)
                self.pwd.setText(p)
            for val, field, name in ((s, self.server, "عنوان السيرفر"), (u, self.user, "اسم المستخدم"),
                                     (p, self.pwd, "كلمة المرور")):
                if not val:
                    self.set_busy(False, f"اكتب {name}")
                    field.setFocus()
                    return
            acc = {"mode": "xtream", "xtream": {"server": s, "username": u, "password": p}}
        else:
            m = self.m3u.text().strip()
            if not m:
                self.set_busy(False, "حط الرابط أو اختر ملف")
                return
            acc = {"mode": "m3u", "m3u": m}
        self.win.login(acc)


# ------------------------------------------------------------------ main window
def day_label(ts):
    return day_name(ts)


class Toggle(QPushButton):
    """A labelled switch: the text, then a pill with a knob that slides when it is on."""

    def __init__(self, text):
        super().__init__(text)
        self.setCheckable(True)
        self.setCursor(Qt.PointingHandCursor)
        self.setObjectName("toggle")
        self.setMinimumHeight(px(40))

    def sizeHint(self):
        return QSize(self.fontMetrics().horizontalAdvance(self.text()) + px(64), px(40))

    def paintEvent(self, e):
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        w, h = px(42), px(24)
        rtl = self.layoutDirection() == Qt.RightToLeft
        x = 0 if rtl else self.width() - w      # the switch sits at the end of the text
        r = QRectF(x + 1, (self.height() - h) / 2, w, h)
        _rounded(p, r, h / 2, GREEN if self.isChecked() else "#3a3f4b")
        k = h - 6
        if rtl:                                  # the knob slides toward the end of the reading direction
            kx = r.left() + 3 if self.isChecked() else r.right() - k - 3
        else:
            kx = r.right() - k - 3 if self.isChecked() else r.left() + 3
        p.setBrush(QColor("white"))
        p.setPen(Qt.NoPen)
        p.drawEllipse(QRectF(kx, r.top() + 3, k, k))
        p.setPen(QColor(TXT))
        p.setFont(self.font())
        tr = QRect(0, 0, self.width(), self.height())
        if rtl:
            tr.setLeft(w + px(10))
        else:
            tr.setRight(self.width() - w - px(10))
        p.drawText(tr, (Qt.AlignRight if rtl else Qt.AlignLeft) | Qt.AlignVCenter, self.text())
        if self.hasFocus():
            p.setPen(QPen(QColor(HI), 2))
            p.setBrush(Qt.NoBrush)
            p.drawRoundedRect(r.adjusted(-3, -3, 3, 3), h / 2 + 3, h / 2 + 3)


def paint_badge(p, r, lg, font):
    """A competition's badge, drawn: its colour and a short name (no logos are shipped)."""
    g = QLinearGradient(r.topLeft(), r.bottomLeft())
    c = QColor(lg.color)
    g.setColorAt(0, c.lighter(125)); g.setColorAt(1, c)
    path = QPainterPath(); path.addRoundedRect(r, r.width() * 0.28, r.width() * 0.28)
    p.fillPath(path, g)
    p.setPen(QColor(255, 255, 255, 70)); p.drawPath(path)
    text = lg.badge
    if not text:                                   # «other matches»: a plain ball
        p.setPen(QPen(QColor(255, 255, 255, 220), max(1.5, r.width() * 0.06)))
        p.drawEllipse(r.center(), r.width() * 0.26, r.width() * 0.26)
        return
    f = QFont(font)
    f.setBold(True)
    size = r.height() * (0.42 if len(text) <= 3 else 0.30 if len(text) <= 5 else 0.22)
    f.setPixelSize(max(7, int(size)))
    p.setFont(f)
    p.setPen(QColor("#FFFFFF"))
    p.drawText(r, Qt.AlignCenter, text)


class LeagueBadge(QWidget):
    """A competition's badge, drawn: its colour and a short name (no logos are shipped)."""

    def __init__(self, lg, size=30):
        super().__init__()
        self.lg = lg
        self.setFixedSize(px(size), px(size))

    def paintEvent(self, _e):
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        paint_badge(p, QRectF(self.rect()).adjusted(0.5, 0.5, -0.5, -0.5), self.lg, self.font())


class LeagueHead(QWidget):
    def __init__(self, lg, count):
        super().__init__()
        lay = QHBoxLayout(self)
        lay.setContentsMargins(2, px(10), 2, 2)
        lay.setSpacing(10)
        lay.addWidget(LeagueBadge(lg, 30))
        t = label(lg.name, "h3")
        lay.addWidget(t)
        lay.addWidget(label(f"{count} {'مباراة' if count == 1 or count > 10 else 'مباريات'}", "dim"))
        lay.addStretch(1)


def _arabic(it):
    return bool(re.search(r"[\u0600-\u06FF]|\b(?:AR|SA|KSA|ARAB)\b", f"{it.cat} {it.name}", re.I))


def game_score(g):
    """"1 - 0", the first team's first; empty before kick-off."""
    f = g["fx"]
    return " - ".join(reversed(f["score"]) if g["turned"] else f["score"]) if f and f["state"] == "in" else ""


def game_clock(g):
    return g["fx"]["clock"] if g["fx"] and g["live"] and g["fx"]["state"] == "in" else ""


class AiringRow(QFrame):
    def __init__(self, page, ch_item, e, epg_id, game=None):
        super().__init__()
        self.game, self.page = game, page
        self.setObjectName("airing")
        win = page.win
        start, stop, title = e[:3]
        repeat = len(e) > 3 and e[3] == "repeat"
        self.rid = f"{epg_id}|{start}"
        lay = QHBoxLayout(self)
        lay.setContentsMargins(14, 8, 14, 8)
        lay.setSpacing(14)
        live = game["live"] if game else start <= time.time() < stop
        tcol = QVBoxLayout()
        tcol.setSpacing(0)
        t = label(hhmm(start), "time")
        t.setAlignment(Qt.AlignCenter)
        sure = not repeat and not (game and game["real"] is False)
        sub = label(("مباشر" if game and game["fx"] else "الآن" if sure else "إعادة" if repeat else "الدليل") if live else "" if day_label(start) == "اليوم" else day_label(start), "dim")
        sub.setAlignment(Qt.AlignCenter)
        if live and sure:
            sub.setStyleSheet(f"color: {RED}; font-weight: 700;")
        tcol.addWidget(t)
        tcol.addWidget(sub)
        tw = QWidget()
        tw.setLayout(tcol)
        tw.setFixedWidth(px(76))
        lay.addWidget(tw)
        bar = QFrame()
        bar.setFixedSize(4, px(38))
        bar.setAutoFillBackground(True)
        pal = bar.palette()
        pal.setColor(bar.backgroundRole(), QColor(RED if live and sure else HI))
        bar.setPalette(pal)
        lay.addWidget(bar)
        mid = QVBoxLayout()
        mid.setSpacing(0)
        q = [x[0] for x in (win.quality_pills(ch_item) if ch_item else ()) if not x[0].startswith("×")]   # a copy count reads like «×» here
        chl = (iso(core.clean_name(ch_item.name)) + (f"  ·  {q[0]}" if q else "")) if ch_item else "دليل قنواتك ما يذكر القناة الناقلة"
        if game:
            self.teams = label("", "h3", elide=True)
            mid.addWidget(self.teams)
            self.show_score(game)
            more = max(0, len(game["rows"]) - 1)
            bits = [iso(game["comp"])] if game["comp"] else []
            bits.append(chl + ("" if not more else "  ·  وقناة ثانية" if more == 1 else "  ·  وقناتين ثانيتين" if more == 2
                               else f"  ·  و{more} {'قنوات' if more <= 10 else 'قناة'} ثانية"))
            sub = label("  ·  ".join(bits), "muted", elide=True)
            if more:
                sub.setToolTip("على: " + "، ".join(core.clean_name(r[0].name) for r in game["rows"]))
            mid.addWidget(sub)
        else:
            mid.addWidget(label(iso(title), "h3", elide=True))
            mid.addWidget(label(("إعادة  ·  " if repeat else "") + chl, "muted", elide=True))
        lay.addLayout(mid, 1)
        many = bool(game and len(game["rows"]) > 1)
        if game:
            self.setCursor(Qt.PointingHandCursor)
            self.setToolTip("اضغط تشوف القنوات الناقلة")
            self.mark()
        if ch_item is None:
            pass
        elif live:
            b = QPushButton("  شاهد الآن")
            b.setObjectName("primary")
            b.setIcon(icon("play", ON_ACC, size=14))
            b.setCursor(Qt.PointingHandCursor)
            b.clicked.connect(lambda: page.pick_game(game) if many else win.watch(ch_item))
            lay.addWidget(b)
        else:
            rem = win.reminders.get(self.rid)
            self.t_alert = Toggle("نبّهني")
            self.t_alert.setChecked(rem is not None)
            self.t_auto = Toggle("شغّل تلقائياً")
            self.t_auto.setChecked(bool(rem and rem.get("auto")))
            self.t_alert.toggled.connect(lambda on: self._set(win, ch_item, e, on, self.t_auto.isChecked() and on))
            self.t_auto.toggled.connect(lambda on: self._set(win, ch_item, e, on or self.t_alert.isChecked(), on))
            lay.addWidget(self.t_alert)
            lay.addWidget(self.t_auto)
        if game:
            b = ghost("more", "تابِع فريق، أو شاهد على قناة ثانية", 18)
            b.setAccessibleName(f"خيارات {game['a']} ضد {game['b']}")
            b.clicked.connect(lambda: self._menu(b, win, game, live))
            lay.addWidget(b)

    def show_score(self, game):
        """The teams, and once it is on the score and the minute: changed in place, every minute."""
        self.game = game
        s, c = game_score(game), game_clock(game)
        self.teams.setText(f"{iso(game['a'])}   {s or '×'}   {iso(game['b'])}" + (f"   ·   {iso(c)}" if c else ""))

    def mark(self):
        on = self.game is not None and self.page.picked == self.game["id"]
        if on != getattr(self, "_marked", False):      # a style change lays the whole row out again
            self._marked = on
            self.setStyleSheet(f"QFrame#airing {{ border: 1px solid {HI}; }}" if on else "")

    def mouseReleaseEvent(self, e):
        if self.game and e.button() == Qt.LeftButton and self.rect().contains(e.position().toPoint()):
            self.page.pick_game(self.game)
        super().mouseReleaseEvent(e)

    def _menu(self, btn, win, game, live):
        m = QMenu(self)
        for team in (game["a"], game["b"]):
            if win.find_follow(team):
                a = m.addAction(f"تتابع {team}")
                a.setEnabled(False)
            else:
                m.addAction(icon("plus", TXT, size=16), f"تابِع {team}",
                            lambda t=team: win.add_follow(t))
        if live and len(game["rows"]) > 1:
            m.addSeparator()
            for it, _e, _eid in game["rows"]:
                m.addAction(icon("play", TXT, size=14), "شاهد على " + core.clean_name(it.name),
                            lambda it=it: win.watch(it))
        m.exec(btn.mapToGlobal(QPoint(0, btn.height())))

    def _set(self, win, ch_item, e, alert, auto):
        win.set_reminder(self.rid, ch_item, e, alert, auto)
        for t, v in ((self.t_alert, alert), (self.t_auto, auto)):
            t.blockSignals(True)
            t.setChecked(v)
            t.blockSignals(False)
            t.update()


class GameChannels(QWidget):
    """Beside the matches: every channel of yours that carries the one picked; a click opens it."""

    def __init__(self, page):
        super().__init__()
        self.page = page
        lay = QVBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)
        lay.setSpacing(8)
        back = QPushButton("  رجوع للدوريات")
        back.setObjectName("sidebtn")
        back.setIcon(icon("back", TXT, size=16))
        back.setCursor(Qt.PointingHandCursor)
        back.clicked.connect(lambda: page.pick_game(None))
        lay.addWidget(back)
        self.league = label("", "dim", elide=True)
        self.teams = label("", "h2", wrap=True)
        self.when = label("", "muted", wrap=True)
        self.head = label("", "h3", wrap=True)
        for x in (self.league, self.teams, self.when):
            lay.addWidget(x)
        lay.addSpacing(6)
        lay.addWidget(self.head)
        sc = QScrollArea()
        sc.setWidgetResizable(True)
        sc.setFrameShape(QFrame.NoFrame)
        sc.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        sc.setStyleSheet("QScrollArea { background: transparent; }")
        box = QWidget()
        box.setObjectName("followside")
        box.setStyleSheet("QWidget#followside { background: transparent; }")
        self.list = QVBoxLayout(box)
        self.list.setContentsMargins(0, 0, 4, 0)
        self.list.setSpacing(6)
        self.list.addStretch(1)
        sc.setWidget(box)
        lay.addWidget(sc, 1)
        self._drawn = None

    def show_for(self, g):
        win = self.page.win
        s, c = game_score(g), game_clock(g)
        self.league.setText(g["league"].name)
        self.teams.setText(f"{iso(g['a'])}  {s or '×'}  {iso(g['b'])}")
        day = day_label(g["start"])
        self.when.setText(("● مباشر الآن" if g["fx"] else "● على الهواء حسب الدليل") + (f"  ·  {iso(c)}" if c else "") if g["live"]
                          else f"تبدأ {hhmm(g['start'])}  ·  {day}" + ("  ·  حسب الدليل" if g["real"] is False else ""))
        self.when.setStyleSheet(f"color: {RED}; font-weight: 700;" if g["live"] else "")
        chans = win.game_channels(g)
        sig = (g["id"], [x.key for x in chans])
        if sig == self._drawn:
            return                                 # only the score moved: the list stays where it was scrolled to
        self._drawn = sig
        self.head.setText("اختر القناة الناقلة" + (f"  ({len(chans)})" if len(chans) > 1 else "") if chans
                          else "دليل مزوّدك ما يذكر قناة لهذي المباراة. جرّب قنوات الدوري من صفحة «مباشر».")
        while self.list.count() > 1:
            w = self.list.takeAt(0).widget()
            if w:
                w.hide()
                w.deleteLater()
        for it in chans:
            q = [x[0] for x in win.quality_pills(it) if not x[0].startswith("×")]
            b = QPushButton()
            b.setObjectName("gamech")
            b.setCursor(Qt.PointingHandCursor)
            b.setAccessibleName("شاهد على " + core.clean_name(it.name))
            b.setMinimumHeight(px(58))
            b.setStyleSheet(f"QPushButton#gamech {{ background: {SURF2}; border: 1px solid transparent; border-radius: {px(14)}px; }}"
                            f"QPushButton#gamech:hover, QPushButton#gamech:focus {{ border-color: {HI}; }}")
            bl = QHBoxLayout(b)
            bl.setContentsMargins(12, 6, 12, 6)
            bl.setSpacing(8)
            col = QVBoxLayout()
            col.setSpacing(0)
            for x in (label(("★ " if it.key in win.favs else "") + iso(core.clean_name(it.name)), "h3", elide=True),
                      label(iso(core.category_display(it.cat)), "dim", elide=True)):
                x.setAttribute(Qt.WA_TransparentForMouseEvents)
                col.addWidget(x)
            bl.addLayout(col, 1)
            if q:
                ql = label(q[0], "muted")
                ql.setAttribute(Qt.WA_TransparentForMouseEvents)
                bl.addWidget(ql)
            b.clicked.connect(lambda _=False, it=it: win.watch(it))
            self.list.insertWidget(self.list.count() - 1, b)


class FollowPage(QWidget):
    """«تابِع»: type a team or a show, see every coming airing on all your channels, get reminded."""

    MAX_ROWS = 50
    MAX_GAMES = 400            # every match of today and tomorrow, not a sample
    PER_LEAGUE = 8             # shown per league before «اعرض الكل»

    def __init__(self, win):
        super().__init__()
        self.win = win
        outer = QHBoxLayout(self)
        outer.setContentsMargins(18, 14, 18, 14)
        outer.setSpacing(16)

        main = QFrame()
        main.setObjectName("panel")
        ml = QVBoxLayout(main)
        ml.setContentsMargins(26, 22, 26, 18)
        ml.setSpacing(12)
        ml.addWidget(label("تابِع", "h1"))
        ml.addWidget(label("تحت مباريات اليوم وبكرة على قنواتك. وإذا تبي فريق أو برنامج معيّن اكتبه، "
                           "ونجمع لك كل موعد قادم له. تقدر تكتب أكثر من اسم بينها / مثل: الهلال / Al Hilal",
                           "muted", wrap=True))
        row = QHBoxLayout()
        row.setSpacing(10)
        self.query = QLineEdit()
        self.query.setPlaceholderText("مثلاً: الهلال / Al Hilal")
        self.query.setAccessibleName("ماذا تريد أن تتابع")
        self.query.addAction(icon("search", MUTED, size=18), QLineEdit.LeadingPosition)
        self.query.setMinimumHeight(px(48))
        self.query.setClearButtonEnabled(True)
        self._timer = QTimer(self, singleShot=True, interval=250, timeout=self.show_results)
        self.query.textChanged.connect(lambda *_: self._timer.start())
        self.query.returnPressed.connect(self.save_follow)
        row.addWidget(self.query, 1)
        self.b_follow = QPushButton("  تابِع")
        self.b_follow.setObjectName("primary")
        self.b_follow.setIcon(icon("plus", ON_ACC, size=16))
        self.b_follow.setMinimumHeight(px(48))
        self.b_follow.setCursor(Qt.PointingHandCursor)
        self.b_follow.setToolTip("احفظ هذا البحث في «متابعاتك»")
        self.b_follow.clicked.connect(self.save_follow)
        row.addWidget(self.b_follow)
        ml.addLayout(row)

        srow = QHBoxLayout()
        self.status = label("", "dim", elide=True)
        srow.addWidget(self.status, 1)
        self.b_all = QPushButton("نبّهني بكل موعد")
        self.b_all.setObjectName("link")
        self.b_all.setCursor(Qt.PointingHandCursor)
        self.b_all.setToolTip("ينبهك قبل كل موعد يطلع لهذا البحث، حتى المواعيد الجديدة لما يتحدث الدليل")
        self.b_all.setStyleSheet("QPushButton#link { background: transparent; border: none; color: #bfe7ff; padding: 6px; }"
                                 "QPushButton#link:hover { text-decoration: underline; }")
        self.b_all.clicked.connect(self.alert_all)
        srow.addWidget(self.b_all)
        self.b_refresh = ghost("refresh", "حدّث دليل البرامج من المزوّد", 18)
        self.b_refresh.clicked.connect(lambda: win.refresh_sports(force=True) if not self.terms()
                                       else win.refresh_guide(force=True))
        srow.addWidget(self.b_refresh)
        ml.addLayout(srow)

        self.scroll = QScrollArea()
        self.scroll.setWidgetResizable(True)
        self.scroll.setFrameShape(QFrame.NoFrame)
        self.scroll.setStyleSheet("QScrollArea { background: transparent; }")
        self.inner = QWidget()
        self.inner.setObjectName("followinner")
        self.inner.setStyleSheet("QWidget#followinner { background: transparent; }")
        self.rows = QVBoxLayout(self.inner)
        self._pending, self._filling, self._trash = [], False, []
        self.picked, self._game_rows = None, {}
        self.rows.setContentsMargins(0, 0, 6, 0)
        self.rows.setSpacing(8)
        self.rows.addStretch(1)
        self.scroll.setWidget(self.inner)
        ml.addWidget(self.scroll, 1)
        self.empty = EmptyState()
        ml.addWidget(self.empty, 1)
        outer.addWidget(main, 1)

        side = QFrame()
        side.setObjectName("panel")
        side.setFixedWidth(px(290))
        self.side = side
        sl = QVBoxLayout(side)
        sl.setContentsMargins(18, 20, 18, 18)
        sl.setSpacing(10)
        # V3: today's leagues first; one picks its matches, «كل الدوريات» shows them all again
        tall, lists = QScrollArea(), QWidget()
        tall.setWidgetResizable(True)
        tall.setFrameShape(QFrame.NoFrame)
        tall.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        tall.setStyleSheet("QScrollArea { background: transparent; }")
        lists.setObjectName("followside")
        lists.setStyleSheet("QWidget#followside { background: transparent; }")
        tall.setWidget(lists)
        sl.addWidget(tall, 1)
        box, sl = sl, QVBoxLayout(lists)
        sl.setContentsMargins(0, 0, 4, 0)
        sl.setSpacing(10)
        sl.addWidget(label("دوريات اليوم", "h2"))
        self.league_box = QVBoxLayout()
        self.league_box.setSpacing(4)
        sl.addLayout(self.league_box)
        self._only_league = None
        sl.addSpacing(10)
        sl.addWidget(label("متابعاتك", "h2"))
        self.follow_box = QVBoxLayout()
        self.follow_box.setSpacing(4)
        sl.addLayout(self.follow_box)
        self.no_follows = label("ابحث عن شي واضغط «تابِع» عشان يطلع هنا.", "dim", wrap=True)
        sl.addWidget(self.no_follows)
        sl.addStretch(1)
        info = QFrame()
        info.setObjectName("tip")
        info.setStyleSheet(f"QFrame#tip {{ background: rgba(138,212,255,0.10); border-radius: {px(16)}px; }}")
        il = QVBoxLayout(info)
        il.setContentsMargins(14, 12, 14, 12)
        t = label("كيف يشتغل «شغّل تلقائياً»؟", "h3")
        t.setStyleSheet("color: #bfe7ff;")
        il.addWidget(t)
        il.addWidget(label("قبل الموعد بخمس دقائق تطلع لك بطاقة صغيرة. إذا ما ألغيتها، ينقلك البرنامج للقناة "
                           "أول ما يبدأ. وإذا كنت تسجّل، ما ينقلك عشان ما يوقف التسجيل.", "muted", wrap=True))
        box.addWidget(info)
        self.tip, self.lists = info, tall
        self.channels = GameChannels(self)
        self.channels.hide()
        box.addWidget(self.channels, 1)
        outer.addWidget(side)
        self.refresh_follows()

    def resizeEvent(self, e):
        self._fit_side()
        super().resizeEvent(e)

    def _fit_side(self):
        small = self.width() < px(1050)            # a small window: the matches need the room
        game = self.picked is not None
        self.side.setFixedWidth(px((270 if small else 340) if game else 228 if small else 290))
        self.tip.setVisible(not small and not game)
        self.lists.setVisible(not game)
        self.channels.setVisible(game)

    def pick_game(self, g):
        """Show the channels of this match at the side; None: the leagues again."""
        self.picked = g["id"] if g else None
        if g:
            self.channels.show_for(g)
        self._fit_side()
        for row in self._game_rows.values():
            row.mark()

    def live_changed(self):
        """Real times and scores came in: new rows only when a match started, ended or moved."""
        self.set_status()
        if self.terms():
            if self.win.guide:
                self._redraw()
            return
        if self._sig() != getattr(self, "_drawn", None):
            self._redraw()
            return
        for g in self.win.todays_games():
            row = self._game_rows.get(g["id"])
            if row is not None and g["fx"]:
                row.show_score(g)
            if g["id"] == self.picked:
                self.channels.show_for(g)

    def _redraw(self):
        bar = self.scroll.verticalScrollBar()
        keep = bar.value()
        self.show_results()
        QTimer.singleShot(60, lambda: bar.setValue(keep))

    # ---- state
    def enter(self):
        self.win.refresh_sports()
        QTimer.singleShot(0, self.win.refresh_fixtures)
        if self.terms() or self._pending or self._sig() != getattr(self, "_drawn", None):
            self.show_results()
        else:
            self.set_status()                    # the same table is still there

    def _sig(self):
        """What the day's table is made of."""
        soon = time.time() + 3600
        return ([(g["id"], g["start"], g["live"], g["real"], g["real"] and g["start"] < soon, len(g["rows"])) for g in self.win.todays_games()],
                [(k, v.get("auto")) for k, v in self.win.reminders.items()], self._only_league,
                set(getattr(self, "_expanded", ())), self.win.sport_loading, UI["scale"])

    def games_changed(self, final=False):
        """New sports schedules came in: redraw the table, at most every 2 s while they arrive."""
        self.set_status()
        if self.terms():
            return
        now = time.monotonic()
        shown = getattr(self, "_games_shown", 0)
        # the first matches at once, then at most every 8 s while the rest arrive, and once at the end
        if final or (shown == 0 and self.win.todays_games()) or now - getattr(self, "_games_drawn", 0) > 8.0:
            self._games_drawn = now
            bar = self.scroll.verticalScrollBar()
            keep = bar.value()
            self.show_results()
            QTimer.singleShot(0, lambda: bar.setValue(keep))

    def terms(self):
        return core.follow_terms(self.query.text())

    def set_status(self):
        w = self.win
        if w.client_kind() != "xtream":
            self.status.setText("«تابِع» يحتاج اشتراك Xtream: روابط M3U ما فيها دليل برامج نقدر نقرأه.")
        elif self.terms() and w.guide_loading:
            self.status.setText("نحمّل دليل البرامج الكامل للبحث… عند المزوّدين الكبار ياخذ دقيقة أو أكثر، والمرات الجاية يفتح فوراً.")
        elif self.terms() and w.guide_error:
            self.status.setText("تعذّر تحميل دليل البرامج: " + w.guide_error)
        elif w.sport_loading:
            d, t = w.sport_progress
            self.status.setText(f"نجيب جداول القنوات الرياضية… {d} من {t}  ·  {len(w.todays_games())} مباراة لين الحين")
        elif w.sport_at:
            games = w.todays_games()
            if w.fixtures:
                live = sum(g["live"] and g["real"] is True for g in games)
                self.status.setText(f"{'الحين ' + str(live) + ' مباشر' if live else 'ما فيه مباراة مباشرة الحين'}"
                                    f"  ·  {sum(g['real'] is True for g in games)} مباراة اليوم وبكرة بتوقيتها الحقيقي"
                                    f"  ·  تحدّثت {hhmm(w.fixtures.asked)}")
            else:
                self.status.setText(f"{len(games)} مباراة اليوم وبكرة  ·  الأوقات من دليل مزوّدك، وممكن تكون إعادة أو متأخرة"
                                    + ("" if w.settings.get("real_times", True) else "  ·  التوقيت الحقيقي موقّف من الإعدادات"))
        else:
            self.status.setText("")
        self.b_refresh.setEnabled(not w.sport_loading and not w.guide_loading and w.client_kind() == "xtream")

    def _later(self, make):
        """Rows are real widgets (buttons and all); hundreds built in one go froze the window for a
        second. The first screenful is built now, the rest a batch per turn of the event loop."""
        self._pending.append(make)
        if len(self._pending) == 1 and not self._filling:
            self._filling = True
            QTimer.singleShot(0, self._fill_some)

    def _empty_trash(self):
        """Old rows go a few at a time: hundreds deleted in one go stalled the window."""
        for w in self._trash[:40]:
            w.deleteLater()
        del self._trash[:40]
        if self._trash:
            QTimer.singleShot(15, self._empty_trash)

    def _fill_some(self):
        t = time.perf_counter()
        self.inner.setUpdatesEnabled(False)          # one layout pass per batch, not one per row
        while self._pending and time.perf_counter() - t < 0.03:
            w = self._pending.pop(0)()
            self.rows.insertWidget(self.rows.count() - 1, w)
        self.inner.setUpdatesEnabled(True)
        if self._pending:
            QTimer.singleShot(0, self._fill_some)
        else:
            self._filling = False

    def show_results(self):
        self.set_status()
        self._pending = []
        self._drawn = None if self.terms() else self._sig()
        self._game_rows = {}
        self.inner.setUpdatesEnabled(False)
        while self.rows.count() > 1:
            it = self.rows.takeAt(0)
            if it.widget():
                it.widget().hide()
                self._trash.append(it.widget())
        self.inner.setUpdatesEnabled(True)
        if self._trash:
            QTimer.singleShot(0, self._empty_trash)
        terms = self.terms()
        if not terms:
            self.show_games()
            return
        if not self.win.guide and not self.win.guide_loading:
            self.win.refresh_guide()             # a search needs every channel's programmes
            self.set_status()
        hits = self.win.guide_hits(terms)
        self.b_all.setVisible(bool(hits))
        follow = self.win.find_follow(self.query.text())
        self.b_all.setText("تنبيه كل موعد: مفعّل" if follow and follow.get("all") else "نبّهني بكل موعد")
        self.b_follow.setEnabled(bool(terms) and follow is None)
        n = 0
        day = None
        for ch_item, e, epg_id in hits[:self.MAX_ROWS]:
            d = day_label(e[0])
            if d != day:
                day = d
                self._day_head(d)
            self._later(lambda a=ch_item, b=e, c=epg_id: AiringRow(self, a, b, c))
            n += 1
        self.scroll.setVisible(n > 0)
        self.empty.setVisible(n == 0)
        if n == 0:
            q = self.query.text().strip()
            self.empty.setText("اكتب اسم فريق أو برنامج تبي تتابعه" if not q
                               else "ننتظر دليل البرامج…" if self.win.guide_loading
                               else f"ما لقينا مواعيد قادمة لـ\n{iso(q)}\nجرّب الاسم بالإنجليزي كمان، مثل: Al Hilal")
        elif len(hits) > self.MAX_ROWS:
            self._later(lambda k=len(hits) - self.MAX_ROWS: label(f"وفيه {k} موعد ثاني أبعد. خصّص البحث أكثر لو تبيها.", "dim"))

    def _fill_leagues(self, by, loose=0):
        """The sidebar's leagues: badge, name, how many matches; the one picked is marked."""
        while self.league_box.count():
            w = self.league_box.takeAt(0).widget()
            if w:
                w.deleteLater()
        if not by and not loose:
            self.league_box.addWidget(label("تطلع هنا الدوريات اللي تنقل قنواتك مبارياتها اليوم.", "dim", wrap=True))
            return
        def btn(text, key, lg=None, count=0):
            b = QPushButton(f"{text}   {count}" if count else text)
            b.setObjectName("sidebtn")
            b.setCheckable(True)
            b.setChecked(self._only_league == key)
            b.setCursor(Qt.PointingHandCursor)
            if lg is not None:
                badge = LeagueBadge(lg, 26)
                pm = QPixmap(badge.size()); pm.fill(Qt.transparent)
                badge.render(pm, QPoint(0, 0), renderFlags=QWidget.DrawChildren)
                b.setIcon(QIcon(pm)); b.setIconSize(badge.size())
            b.clicked.connect(lambda: self._pick_league(key))
            self.league_box.addWidget(b)
        btn("كل الدوريات", None, count=sum(len(v) for v in by.values()))
        for key in sorted(by, key=lambda k: leagues.by_key(k).order):
            btn(leagues.by_key(key).name, key, leagues.by_key(key), len(by[key]))
        if loose:
            btn("من الدليل فقط", "guide", count=loose)

    def _pick_league(self, key):
        self._only_league = key
        if self.query.text():
            self.query.clear()                 # clearing shows the results again by itself
        else:
            self.show_results()

    def _day_head(self, text):
        def make():
            h = label(text, "dim")
            h.setStyleSheet("font-weight: 600; padding-top: 6px;")
            return h
        self._later(make)

    def show_games(self):
        """Nothing typed: the day's matches on your channels, straight from the guide."""
        self.b_all.setVisible(False)
        self.b_follow.setEnabled(False)
        games = self.win.todays_games()
        self._games_shown = len(games)
        by, loose = {}, []
        for g in games:
            if g["real"] is False:
                loose.append(g)                # only the guide has it: kept apart, its time may be a repeat's
            else:
                by.setdefault(g["league"].key, []).append(g)
        self._fill_leagues(by, len(loose))
        now = next((g for g in games if g["id"] == self.picked), None)
        if self.picked is not None and now is None:
            self.pick_game(None)               # it ended
        elif now:
            self.channels.show_for(now)
        n = 0
        expanded = getattr(self, "_expanded", set())
        if self._only_league == "guide" and loose:
            by = {}
        if self._only_league is None:          # what is on, or about to be, before everything
            soon = [g for g in games if g["real"] and (g["live"] or g["start"] < time.time() + 3600)]
            if soon:
                self._later(lambda k=any(g["live"] for g in soon): self._soon_head(k))
                for g in soon:
                    self._later(lambda gg=g: self._game_row(gg))
                    n += 1
                ids = {g["id"] for g in soon}
                by = {k: rest for k, lst in by.items() if (rest := [g for g in lst if g["id"] not in ids])}
        if self._only_league in by:
            expanded = expanded | {self._only_league}
        for key in sorted(by, key=lambda k: leagues.by_key(k).order):
            if self._only_league in by and key != self._only_league:
                continue
            lst = by[key]
            lg = leagues.by_key(key)
            self._later(lambda lg=lg, k=len(lst): LeagueHead(lg, k))
            # each league: what is on now and next; the rest one click away (hundreds of rows at once
            # made a long, slow list)
            show = lst if key in expanded else lst[:self.PER_LEAGUE]
            for g in show:
                self._later(lambda gg=g: self._game_row(gg))
                n += 1
            if len(lst) > len(show):
                self._later(lambda lg=lg, k=len(lst) - len(show): self._more_button(lg, k))
        if loose and self._only_league in (None, "guide"):
            self._later(lambda: label("رياضات ومباريات ثانية من دليل مزوّدك: الوقت وقت الدليل، وممكن تكون إعادة", "dim", wrap=True))
            n += 1
            if self._only_league == "guide":
                for g in loose[:self.MAX_ROWS]:
                    self._later(lambda gg=g: self._game_row(gg))
            else:
                self._later(lambda k=len(loose): self._loose_button(k))
        self.scroll.setVisible(n > 0)
        self.empty.setVisible(n == 0)
        if n == 0:
            w = self.win
            self.empty.setText("نجيب جداول القنوات الرياضية… المباريات تطلع هنا أول ما توصل" if w.sport_loading
                               else self._why_no_games() if (w.sport_guide or w.guide)
                               else "ما لقينا قنوات رياضية لها جدول عند المزوّد.\nاكتب اسم فريق فوق عشان تبحث في كل البرامج."
                               if w.sport_at else "اكتب اسم فريق أو برنامج تبي تتابعه")

    def _soon_head(self, live):
        h = label("مباشر الآن" if live else "تبدأ خلال ساعة", "h2")
        if live:
            h.setStyleSheet(f"color: {RED};")
        return h

    def _game_row(self, g):
        it, e, eid = g["rows"][0] if g["rows"] else (None, (g["start"], g["stop"], g["title"]), "")
        row = self._game_rows[g["id"]] = AiringRow(self, it, e, eid, game=g)
        return row

    def _loose_button(self, k):
        b = QPushButton(f"اعرضها  ({k})")
        b.setObjectName("sidebtn")
        b.setCursor(Qt.PointingHandCursor)
        b.clicked.connect(lambda: self._pick_league("guide"))
        return b

    def _more_button(self, lg, k):
        b = QPushButton(f"اعرض كل مباريات {lg.name}  ({k} {'مباراة' if k == 1 or k > 10 else 'مباريات'} ثانية)")
        b.setObjectName("ghostText")
        b.setCursor(Qt.PointingHandCursor)
        b.setStyleSheet(f"QPushButton {{ color: {HI}; background: transparent; border: none; text-align: right;"
                        f" padding: 2px 8px 8px 8px; font-weight: 600; }} QPushButton:hover {{ text-decoration: underline; }}")

        def go():
            self._expanded = getattr(self, "_expanded", set()) | {lg.key}
            bar = self.scroll.verticalScrollBar(); keep = bar.value()
            self.show_results()
            QTimer.singleShot(50, lambda: bar.setValue(keep))
        b.clicked.connect(go)
        return b

    def _why_no_games(self):
        """An empty table says why, with what the provider's guide actually calls things."""
        w = self.win
        src = w.sport_guide or w.guide
        cmap = w.sport_map or w.guide_map
        sport = {eid for eid, it in cmap.items() if core.is_sport(it.cat, it.name)}
        with_guide = [eid for eid in sport if src.get(eid)]
        if not sport:
            return ("ما لقينا قنوات رياضية في قائمتك.\n"
                    "اكتب اسم فريق فوق عشان تبحث في كل البرامج.")
        if not with_guide:
            return (f"عندك {len(sport)} قناة رياضية، بس المزوّد ما عطاها دليل برامج،\n"
                    "فما نقدر نعرف مواعيد المباريات منها.")
        now, seen = time.time(), []
        for eid in with_guide:
            for st, sp, title in src[eid]:
                if sp > now and title not in seen:
                    seen.append(title)
                    break
            if len(seen) >= 4:
                break
        ex = "\n".join(f"• {iso(t[:70])}" for t in seen)
        return ("المزوّد ما يكتب أسماء الفرق في عناوين برامج قنواتك الرياضية،\n"
                "فما نقدر نطلع المباريات منها. ابحث باسم الفريق فوق.\n\n"
                f"أمثلة من عناوين دليله الحين:\n{ex}")

    def refresh_follows(self):
        while self.follow_box.count():
            it = self.follow_box.takeAt(0)
            if it.widget():
                it.widget().deleteLater()
        fl = self.win.settings.get("follows") or []
        self.no_follows.setVisible(not fl)
        for f in fl:
            roww = QWidget()
            rl = QHBoxLayout(roww)
            rl.setContentsMargins(0, 0, 0, 0)
            rl.setSpacing(2)
            n = len(self.win.guide_hits(core.follow_terms(f["q"]))) if self.win.guide else 0
            b = QPushButton(iso(f["q"]) + (f"   ({n})" if self.win.guide else ""))
            b.setObjectName("followitem")
            b.setCursor(Qt.PointingHandCursor)
            b.setStyleSheet(f"QPushButton#followitem {{ text-align: right; border: none; border-radius: {px(12)}px;"
                            " padding: 9px 12px; background: transparent; }"
                            f"QPushButton#followitem:hover {{ background: {SURF2}; }}")
            b.clicked.connect(lambda _=False, q=f["q"]: self.query.setText(q))
            rl.addWidget(b, 1)
            x = ghost("close", "إلغاء المتابعة", 14, MUTED)
            x.setAccessibleName(f"إلغاء متابعة {f['q']}")
            x.clicked.connect(lambda _=False, q=f["q"]: self.win.remove_follow(q))
            rl.addWidget(x)
            self.follow_box.addWidget(roww)

    def save_follow(self):
        if self.terms():
            self.win.add_follow(self.query.text().strip())

    def alert_all(self):
        if self.terms():
            self.win.add_follow(self.query.text().strip(), alert_all=True)


class MomentCard(QWidget):
    """«مباراتك تبدأ بعد 5 دقائق»: floats in the corner over the picture until you act on it."""

    def __init__(self, win):
        super().__init__(win, Qt.Tool | Qt.FramelessWindowHint | Qt.WindowDoesNotAcceptFocus)
        self.win = win
        self.rid = None
        self.setAttribute(Qt.WA_TranslucentBackground)
        self.setAttribute(Qt.WA_ShowWithoutActivating)
        self.setLayoutDirection(Qt.RightToLeft)
        lay = QHBoxLayout(self)
        lay.setContentsMargins(20, 16, 20, 16)
        lay.setSpacing(16)
        self.ring = QWidget()
        self.ring.setFixedSize(px(54), px(54))
        self.ring.paintEvent = self._paint_ring
        lay.addWidget(self.ring, 0, Qt.AlignTop)
        col = QVBoxLayout()
        col.setSpacing(2)
        self.title = label("", "h3")
        self.sub = label("", "muted", elide=True)
        col.addWidget(self.title)
        col.addWidget(self.sub)
        btns = QHBoxLayout()
        btns.setSpacing(8)
        self.b_watch = QPushButton("شاهد الآن")
        self.b_watch.setObjectName("primary")
        self.b_watch.setCursor(Qt.PointingHandCursor)
        self.b_watch.clicked.connect(self.watch)
        self.b_auto = QPushButton()
        self.b_auto.setCheckable(True)
        self.b_auto.setCursor(Qt.PointingHandCursor)
        self.b_auto.toggled.connect(self._auto)
        self.b_later = QPushButton("تجاهل")
        self.b_later.setCursor(Qt.PointingHandCursor)
        self.b_later.clicked.connect(self.dismiss)
        for b in (self.b_watch, self.b_auto, self.b_later):
            btns.addWidget(b)
        btns.addStretch(1)
        col.addSpacing(8)
        col.addLayout(btns)
        lay.addLayout(col, 1)
        self.setFixedWidth(px(540))

    def show_for(self, rid, rem):
        new = rid != self.rid
        self.rid, self.rem = rid, rem
        self.b_auto.blockSignals(True)
        self.b_auto.setChecked(bool(rem.get("auto")))
        self.b_auto.blockSignals(False)
        self._auto_label()
        self.tick()
        self.place()
        if new or not self.isVisible():
            self.show()
            self.raise_()
            QApplication.alert(self.win, 0)

    def _auto_label(self):
        self.b_auto.setText("سيُشغَّل تلقائياً" if self.b_auto.isChecked() else "شغّل تلقائياً")
        self.b_auto.setObjectName("chip")
        repolish(self.b_auto)
        # Qt measures the bold text without the final tanween: give the longer label its room
        f = QFont(self.b_auto.font())
        f.setBold(True)
        self.b_auto.setMinimumWidth(QFontMetrics(f).horizontalAdvance("سيُشغَّل تلقائياً") + px(44))

    def _auto(self, on):
        if self.rid in self.win.reminders:
            self.win.reminders[self.rid]["auto"] = on
            self.win.save_reminders()
        self._auto_label()

    def tick(self):
        if not self.rid:
            return
        left = self.rem["start"] - time.time()
        mins = max(0, math.ceil(left / 60))
        self.title.setText("بدأت الآن" if left <= 0 else f"تبدأ بعد {ar_minutes(mins)}" if mins > 1 else "تبدأ خلال دقيقة")
        it = self.win.find_live(self.rem["ch"])
        self.sub.setText(iso(self.rem["title"]) + ("  ·  " + iso(core.clean_name(it.name)) if it else ""))
        self.ring.update()

    def _paint_ring(self, e):
        p = QPainter(self.ring)
        p.setRenderHint(QPainter.Antialiasing)
        r = QRectF(3, 3, self.ring.width() - 6, self.ring.height() - 6)
        left = max(0.0, self.rem["start"] - time.time()) if self.rid else 0
        frac = 1 - min(1.0, left / 300)
        p.setPen(QPen(QColor(255, 255, 255, 40), 4))
        p.drawEllipse(r)
        p.setPen(QPen(QColor(HI), 4, Qt.SolidLine, Qt.RoundCap))
        p.drawArc(r, 90 * 16, -int(360 * 16 * frac))
        f = QFont(self.font())
        f.setFamilies([FONT_NUM, FONT_UI])
        f.setPixelSize(px(17))
        f.setWeight(QFont.Bold)
        p.setFont(f)
        p.setPen(QColor(TXT))
        p.drawText(r, Qt.AlignCenter, str(max(0, math.ceil(left / 60))))
        p.end()

    def place(self):
        g = self.win.geometry()
        self.adjustSize()
        x = g.left() + px(28) if self.win.layoutDirection() == Qt.RightToLeft else g.right() - self.width() - px(28)
        self.move(x, g.bottom() - self.height() - px(28))

    def watch(self):
        rem = self.win.reminders.pop(self.rid, None)
        self.win.save_reminders()
        self.hide()
        self.rid = None
        if rem:
            it = self.win.find_live(rem["ch"])
            if it:
                self.win.watch(it)

    def dismiss(self):
        if self.rid in self.win.reminders:
            self.win.reminders[self.rid]["done"] = True
            self.win.save_reminders()
        self.hide()
        self.rid = None

    def paintEvent(self, e):
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        r = QRectF(self.rect()).adjusted(1, 1, -1, -1)
        _rounded(p, r, px(24), "#f01a1d26")
        p.setPen(QPen(QColor(255, 255, 255, 34), 1))
        p.setBrush(Qt.NoBrush)
        p.drawRoundedRect(r, px(24), px(24))
        p.end()


class Carousel(QWidget):
    """Channels as cards in depth: the chosen one in front, its neighbours turned away on each side."""
    picked = Signal(int)          # a side card was clicked
    chosen = Signal()             # the front card was clicked

    def __init__(self, win):
        super().__init__()
        self.win = win
        self.items = []
        self.index = 0
        self.pos = 0.0            # drawn position, follows index smoothly
        self._anim = QTimer(self, interval=16, timeout=self._step)
        self.setMinimumHeight(px(300))
        self.setCursor(Qt.PointingHandCursor)
        self.setFocusPolicy(Qt.NoFocus)

    def set_items(self, items, index=0):
        self.items = items
        self.index = max(0, min(index, len(items) - 1)) if items else 0
        self.pos = float(self.index)
        self.update()

    def go(self, index):
        if not self.items:
            return
        self.index = max(0, min(index, len(self.items) - 1))
        if self.win.settings.get("reduce_motion"):
            self.pos = float(self.index)
        self._anim.start()

    def _step(self):
        d = self.index - self.pos
        if abs(d) < 0.004:
            self.pos = float(self.index)
            self._anim.stop()
        else:
            self.pos += d * 0.22           # eases out: fast at first, settles softly
        self.update()

    def _card_size(self):
        h = min(self.height() - px(30), px(330))
        return h * 16 / 9, h

    def _geom(self, k):
        """Where card k sits: (center x offset, scale, angle, opacity)."""
        d = k - self.pos
        cw, _ = self._card_size()
        a = abs(d)
        rtl = self.layoutDirection() == Qt.RightToLeft
        x = (-1 if rtl else 1) * d * cw * 0.62 / (1 + a * 0.18)
        return x, max(0.5, 1 - a * 0.14), (1 if rtl else -1) * max(-38, min(38, d * 24)), max(0.0, 1 - a * 0.33)

    def paintEvent(self, e):
        if not self.items:
            return
        p = QPainter(self)
        p.setRenderHints(QPainter.Antialiasing | QPainter.SmoothPixmapTransform)
        cw, ch = self._card_size()
        lo, hi = max(0, int(self.pos) - 3), min(len(self.items), int(self.pos) + 4)
        order = sorted(range(lo, hi), key=lambda k: -abs(k - self.pos))     # far cards first
        self._hits = []
        for k in order:
            x, sc, ang, op = self._geom(k)
            if op <= 0.02:
                continue
            t = QTransform()
            t.translate(self.width() / 2 + x, self.height() / 2)
            t.rotate(ang, Qt.YAxis)
            t.scale(sc, sc)
            p.setTransform(t)
            p.setOpacity(op)
            self._draw_card(p, self.items[k], QRectF(-cw / 2, -ch / 2, cw, ch), k == self.index)
            self._hits.append((k, t.mapRect(QRectF(-cw / 2, -ch / 2, cw, ch))))
        p.end()

    def _draw_card(self, p, it, r, front):
        hue = channel_hue(it.name)
        g = QLinearGradient(r.topRight(), r.bottomLeft())
        g.setColorAt(0, QColor.fromHsl(hue, 110, 72))
        g.setColorAt(1, QColor.fromHsl(hue, 120, 20))
        path = QPainterPath()
        path.addRoundedRect(r, px(26), px(26))
        p.fillPath(path, g)
        if front:
            p.setPen(QColor(255, 255, 255, 230))
            p.drawPath(path)
        p.setPen(Qt.NoPen)
        lg = self.win.images.get(it.logo, int(r.height() * 0.42), int(r.height() * 0.42))
        if lg:
            sz = lg.deviceIndependentSize()
            p.drawPixmap(QPointF(r.center().x() - sz.width() / 2, r.center().y() - sz.height() / 2 - r.height() * 0.06), lg)
        else:
            f = QFont(self.font())
            f.setFamilies([FONT_NUM, FONT_UI])
            f.setPixelSize(int(r.height() * 0.2))
            f.setWeight(QFont.Bold)
            p.setFont(f)
            p.setPen(QColor(255, 255, 255, 235))
            p.drawText(r.adjusted(24, 0, -24, -r.height() * 0.1), Qt.AlignCenter,
                       elide(QFontMetrics(f), core.clean_name(it.name), int(r.width() - 48)))
        pills = self.win.quality_pills(it)
        if pills:
            f = QFont(self.font())
            f.setFamilies([FONT_NUM, FONT_UI])
            f.setPixelSize(px(13))
            f.setWeight(QFont.DemiBold)
            p.setFont(f)
            txt = pills[-1][0]
            w = QFontMetrics(f).horizontalAdvance(txt) + 18
            pr = QRectF(r.right() - w - 16, r.top() + 16, w, px(24))
            _rounded(p, pr, px(12), "#99000000")
            p.setPen(QColor("white"))
            p.drawText(pr, Qt.AlignCenter, txt)
        now = self.win.epg_now(it)
        if now:
            span = max(1, now["stop"] - now["start"])
            frac = max(0.0, min(1.0, (time.time() - now["start"]) / span))
            p.save()
            p.setClipPath(path)
            p.fillRect(QRectF(r.left(), r.bottom() - 5, r.width(), 5), QColor(255, 255, 255, 70))
            rtl = self.layoutDirection() == Qt.RightToLeft
            w = r.width() * frac
            p.fillRect(QRectF(r.right() - w if rtl else r.left(), r.bottom() - 5, w, 5), QColor("white"))
            p.restore()

    def mousePressEvent(self, e):
        for k, rect in reversed(getattr(self, "_hits", [])):     # front-most first
            if rect.contains(e.position()):
                if k == self.index:
                    self.chosen.emit()
                else:
                    self.picked.emit(k)
                return

    def wheelEvent(self, e):
        self.picked.emit(self.index + (1 if e.angleDelta().y() < 0 else -1))


class Switcher(QWidget):
    """Ctrl+K: search and flip through channels over the picture, which keeps playing behind."""

    def __init__(self, win):
        super().__init__(win, Qt.Tool | Qt.FramelessWindowHint)
        self.win = win
        self.setAttribute(Qt.WA_TranslucentBackground)
        self.setLayoutDirection(Qt.RightToLeft)
        self.source = "ALL"
        self.items = []
        lay = QVBoxLayout(self)
        lay.setContentsMargins(40, 34, 40, 26)
        lay.setSpacing(14)

        top = QHBoxLayout()
        top.addStretch(1)
        self.search = QLineEdit()
        self.search.setObjectName("switchsearch")
        self.search.setPlaceholderText("اسم القناة أو رقمها")
        self.search.setAccessibleName("ابحث عن قناة")
        self.search.addAction(icon("search", MUTED, size=18), QLineEdit.LeadingPosition)
        self.search.setFixedWidth(px(560))
        self.search.setMinimumHeight(px(50))
        self.search.textChanged.connect(lambda *_: self._timer.start())
        self.search.installEventFilter(self)
        top.addWidget(self.search)
        top.addStretch(1)
        lay.addLayout(top)
        self._timer = QTimer(self, singleShot=True, interval=160, timeout=self.refilter)
        self._epg_timer = QTimer(self, singleShot=True, interval=300, timeout=self._load_epg)

        chips = QHBoxLayout()
        chips.setSpacing(8)
        chips.addStretch(1)
        self.chip_group = QButtonGroup(self)
        self.chips = {}
        for key, text in (("FAV", FAV), ("RECENT", RECENT), ("ALL", ALL)):
            b = QPushButton(text)
            b.setObjectName("chip")
            b.setCheckable(True)
            b.setCursor(Qt.PointingHandCursor)
            b.setFocusPolicy(Qt.NoFocus)
            b.clicked.connect(lambda _=False, k=key: self.set_source(k))
            self.chip_group.addButton(b)
            self.chips[key] = b
            chips.addWidget(b)
        chips.addStretch(1)
        lay.addLayout(chips)
        lay.addStretch(1)

        self.carousel = Carousel(win)
        self.carousel.picked.connect(self.go)
        self.carousel.chosen.connect(self.choose)
        lay.addWidget(self.carousel, 6)

        self.meta = label("", "muted")
        self.meta.setAlignment(Qt.AlignCenter)
        self.title = label("", "h1")
        self.title.setAlignment(Qt.AlignCenter)
        self.next = label("", "muted")
        self.next.setAlignment(Qt.AlignCenter)
        self.empty = label("", "muted")
        self.empty.setAlignment(Qt.AlignCenter)
        for w in (self.meta, self.title, self.next, self.empty):
            lay.addWidget(w)

        btns = QHBoxLayout()
        btns.setSpacing(14)
        btns.addStretch(1)
        self.b_prev = self._round("chevr", "القناة السابقة", -1)
        self.b_play = QPushButton("  شاهد الآن")
        self.b_play.setObjectName("primary")
        self.b_play.setIcon(icon("play", ON_ACC, size=16))
        self.b_play.setMinimumHeight(px(48))
        self.b_play.setCursor(Qt.PointingHandCursor)
        self.b_play.setFocusPolicy(Qt.NoFocus)
        self.b_play.clicked.connect(self.choose)
        self.b_next = self._round("chevl", "القناة التالية", 1)
        for b in (self.b_prev, self.b_play, self.b_next):
            btns.addWidget(b)
        btns.addStretch(1)
        lay.addLayout(btns)
        hint = label("الأسهم أو عجلة الماوس للتقليب · Enter للمشاهدة · Esc للرجوع", "dim")
        hint.setAlignment(Qt.AlignCenter)
        lay.addWidget(hint)

    def _round(self, ic, tip, d):
        b = QPushButton()
        b.setObjectName("roundbtn")
        b.setIcon(icon(ic, TXT, size=20))
        b.setIconSize(QSize(20, 20))
        b.setFixedSize(px(48), px(48))
        b.setToolTip(tip)
        b.setAccessibleName(tip)
        b.setCursor(Qt.PointingHandCursor)
        b.setFocusPolicy(Qt.NoFocus)
        b.setStyleSheet(f"QPushButton#roundbtn {{ border-radius: {px(24)}px; background: {SURF2}; }}"
                        "QPushButton#roundbtn:hover { background: #2b2f39; }")
        b.clicked.connect(lambda: self.go(self.carousel.index + d))
        return b

    # ---- data
    def open(self):
        live = self.win.live
        if live.items is None:
            if "live" not in self.win.data:
                self.win.load_section("live")
            return
        self.search.blockSignals(True)
        self.search.clear()
        self.search.blockSignals(False)
        favs = live.special_items("FAV")
        self.set_source("FAV" if favs else "ALL", keep_current=True)
        self.setGeometry(QRect(self.win.mapToGlobal(QPoint(0, 0)), self.win.size()))
        self.show()
        self.raise_()
        self.activateWindow()
        self.search.setFocus()

    def set_source(self, key, keep_current=False):
        self.source = key
        self.chips[key].setChecked(True)
        self.refilter(keep_current=keep_current)

    def refilter(self, keep_current=True):
        live = self.win.live
        q = core.search_norm(self.search.text())
        if q:
            res = live.find_names(q, self.refilter)
            if res is None:
                return
            if q.isdigit():                    # the channel with exactly that number comes first
                n = int(q)
                res = [i for i in live.items or () if n and i.num == n] + [i for i in res if i.num != n]
        else:
            res = live.special_items(self.source)
        self.items = res
        cur = self.win.current
        idx = 0
        if keep_current and cur is not None:
            idx = next((k for k, i in enumerate(res) if i.key == cur.key), 0)
        self.carousel.set_items(res, idx)
        self._show_meta()

    def _show_meta(self):
        has = bool(self.items)
        for w in (self.meta, self.title, self.next, self.b_play, self.b_prev, self.b_next):
            w.setVisible(has)
        self.empty.setVisible(not has)
        if not has:
            q = self.search.text().strip()
            self.empty.setText(no_results(q) if q else "ما أضفت قنوات للمفضلة بعد" if self.source == "FAV"
                               else "القنوات اللي تشوفها تطلع هنا" if self.source == "RECENT" else "ما فيه قنوات")
            return
        it = self.items[self.carousel.index]
        self._epg_timer.start()               # ask for the programme only once the flipping stops
        num = f"{it.num}  ·  " if it.num else ""
        self.meta.setText(iso(f"{num}{core.clean_name(it.name)}"))
        now = self.win.epg_now(it)
        self.title.setText(iso(now["title"]) if now else iso(self.win.live.cat_map.get(it.cat, it.cat) or ""))
        nxt = ""
        if now:
            later = [e for e in self.win.epg.get(it.key) or () if e["start"] >= now["stop"]]
            if later:
                nxt = f"التالي {hhmm(later[0]['start'])}  ·  {later[0]['title']}"
        self.next.setText(iso(nxt))
        self.next.setVisible(bool(nxt))

    def _load_epg(self):
        if self.isVisible() and self.items:
            self.win._load_epg(self.items[self.carousel.index])

    def go(self, k):
        if not self.items:
            return
        self.carousel.go(k)
        self._show_meta()

    def choose(self):
        if not self.items:
            return
        it = self.items[self.carousel.index]
        self.hide()
        if self.win.pages.currentWidget() is not self.win.live:
            self.win.show_section("live")
        self.win.play(it)

    def epg_loaded(self, it):
        if self.isVisible() and self.items and self.items[self.carousel.index] is it:
            self._show_meta()
            self.carousel.update()

    # ---- keys and painting
    def eventFilter(self, obj, ev):
        if ev.type() == QEvent.KeyPress:
            k = ev.key()
            back = Qt.Key_Right if self.layoutDirection() == Qt.RightToLeft else Qt.Key_Left
            if k in (Qt.Key_Up, back, Qt.Key_PageUp):
                self.go(self.carousel.index - 1)
                return True
            if k in (Qt.Key_Down, Qt.Key_Left, Qt.Key_Right, Qt.Key_PageDown):
                self.go(self.carousel.index + 1)
                return True
            if k in (Qt.Key_Return, Qt.Key_Enter):
                self.choose()
                return True
            if k == Qt.Key_Escape:
                self.hide()
                return True
        return super().eventFilter(obj, ev)

    def keyPressEvent(self, e):
        if e.key() == Qt.Key_Escape:
            self.hide()
        else:
            super().keyPressEvent(e)

    def changeEvent(self, e):
        super().changeEvent(e)
        if e.type() == QEvent.ActivationChange and not self.isActiveWindow() and self.isVisible():
            QTimer.singleShot(0, lambda: None if self.isActiveWindow() else self.hide())

    def paintEvent(self, e):
        p = QPainter(self)
        p.fillRect(self.rect(), QColor(5, 7, 11, 222))
        if self.items:                         # the chosen channel's colour seeps into the room
            hue = channel_hue(self.items[self.carousel.index].name)
            g = QRadialGradient(QPointF(self.width() / 2, self.height() * 0.45), self.width() * 0.55)
            c = QColor.fromHsl(hue, 120, 60)
            c.setAlpha(70)
            g.setColorAt(0, c)
            g.setColorAt(1, QColor(0, 0, 0, 0))
            p.fillRect(self.rect(), g)
        p.end()


# ------------------------------------------------------------------ V3: home, favourites, programme guide
class Favs(dict):
    """Favourite keys in your order, used like a set."""

    def __init__(self, keys=()):
        super().__init__(dict.fromkeys(keys))

    def add(self, k):
        self.setdefault(k)

    def discard(self, k):
        self.pop(k, None)


def asset_dir():
    """The scenes of the Kingdom: beside the built program, or shared with the TV app in the source tree."""
    here = os.path.dirname(os.path.abspath(__file__))
    for d in (os.path.join(here, "ksa"), os.path.join(here, "android", "app", "src", "main", "assets", "ksa")):
        if os.path.isdir(d):
            return d
    return ""


class AskDialog(DarkDialog):
    """V3 question over the window: a title, a line, what to do and the way back."""

    def __init__(self, win, title, text, yes, no="إلغاء"):
        super().__init__(win)
        self.setWindowTitle(APP_NAME)
        self.setMinimumWidth(px(400))
        lay = QVBoxLayout(self)
        lay.setContentsMargins(28, 24, 28, 22)
        lay.setSpacing(10)
        lay.addWidget(label("\u200f" + title, "h2", wrap=True))
        lay.addWidget(label("\u200f" + text, "muted", wrap=True))      # right-to-left even when a Latin name comes first
        lay.addSpacing(8)
        row = QHBoxLayout()
        b = QPushButton(yes)
        b.setObjectName("primary")
        b.clicked.connect(self.accept)
        c = QPushButton(no)
        c.clicked.connect(self.reject)
        for x in (b, c):
            x.setCursor(Qt.PointingHandCursor)
            row.addWidget(x)
        row.addStretch(1)
        lay.addLayout(row)


def ask(win, title, text, yes, no="إلغاء"):
    return AskDialog(win, title, text, yes, no).exec() == QDialog.Accepted


class UpdateDialog(DarkDialog):
    """A new version: what is in it, then the download, then the app closes and opens again updated."""
    _part = Signal(float)

    def __init__(self, win, info):
        super().__init__(win)
        self.win, self.info, self._stop = win, info, False
        self.setWindowTitle(APP_NAME)
        self.setMinimumWidth(px(460))
        lay = QVBoxLayout(self)
        lay.setContentsMargins(28, 24, 28, 22)
        lay.setSpacing(10)
        lay.addWidget(label(f"نزل تحديث جديد {iso(info['version'])}", "h2"))
        lay.addWidget(label(f"نسختك الحين {iso(update.VERSION)}  ·  حجم التحديث {info['size'] / 1e6:.0f} ميجا", "muted"))
        if info["notes"]:
            notes = label("", wrap=True)
            notes.setTextFormat(Qt.PlainText)
            notes.setText(info["notes"])
            sc = QScrollArea()
            sc.setWidgetResizable(True)
            sc.setFrameShape(QFrame.NoFrame)
            sc.setWidget(notes)
            sc.setStyleSheet("QScrollArea, QLabel { background: transparent; }")
            sc.viewport().setAutoFillBackground(False)
            notes.setAutoFillBackground(False)
            sc.setMaximumHeight(px(200))
            lay.addWidget(sc)
        self.line = label("", "muted", wrap=True)
        self.bar = QProgressBar()
        self.bar.setRange(0, 100)
        self.bar.setTextVisible(False)
        for x in (self.line, self.bar):
            x.hide()
            lay.addWidget(x)
        lay.addSpacing(8)
        row = QHBoxLayout()
        self.b_go, self.b_no = QPushButton("حدّث الحين"), QPushButton("لاحقاً")
        self.b_go.setObjectName("primary")
        self.b_go.clicked.connect(self.go)
        self.b_no.clicked.connect(self.reject)
        for b in (self.b_go, self.b_no):
            b.setCursor(Qt.PointingHandCursor)
            row.addWidget(b)
        row.addStretch(1)
        lay.addLayout(row)
        self._part.connect(self._show_part, Qt.QueuedConnection)

    def _say(self, text):
        self.line.setText(text)
        self.line.show()

    def _show_part(self, p):
        self.bar.setValue(int(p * 100))
        self._say(f"ننزّل التحديث… {p * 100:.0f}%" if p < 1 else "نتأكد من الملف ونجهّزه…")

    def go(self):
        folder = update.app_folder()
        if folder is None or not update.can_write(folder):     # run from its source, or in a protected folder
            QDesktopServices.openUrl(QUrl(update.PAGE))
            self._say("ما نقدر نبدّل الملفات في مكان البرنامج الحالي، ففتحنا لك صفحة التحميل.")
            return
        if self.win.recording:
            self._say("فيه تسجيل شغّال. أوقفه أول ثم حدّث.")
            return
        self.b_go.hide()
        self.b_no.setText("إلغاء")
        self.bar.show()
        self._show_part(0)
        last = [0.0]

        def part(p):
            if p - last[0] >= 0.01 or p >= 1:
                last[0] = p
                try:
                    self._part.emit(p)
                except RuntimeError:
                    pass
        run_async(lambda: update.fetch(self.info, core.app_dir("update"), part, lambda: self._stop),
                  lambda new, err: self._ready(folder, new, err))

    def _ready(self, folder, new, err):
        if self._stop:
            return
        if err is None:
            try:
                update.start_install(new, folder)
                self.accept()
                self.win.close()
                return
            except OSError as e:
                err = e
        text = str(err) if isinstance(err, update.UpdateError) else core.human_error(err)
        core.log_problem("التحديث", text)
        self.bar.hide()
        self._say(text)
        self.b_go.setText("حاول مرة ثانية")
        self.b_go.show()
        self.b_no.setText("لاحقاً")

    def reject(self):
        self._stop = True
        super().reject()


class PickerDialog(DarkDialog):
    """A list to choose from: one (a click chooses), or several with a check each."""

    def __init__(self, win, title, options, chosen, multi=False):
        super().__init__(win)
        self.setWindowTitle(title)
        self.resize(px(430), px(560))
        self.chosen, self.multi = set(chosen), multi
        lay = QVBoxLayout(self)
        lay.setContentsMargins(22, 20, 22, 18)
        lay.setSpacing(10)
        lay.addWidget(label(title, "h2"))
        self.find = QLineEdit()
        self.find.setPlaceholderText("بحث…")
        self.find.setVisible(len(options) > 15)
        self.find.textChanged.connect(self._filter)
        lay.addWidget(self.find)
        scroll = QScrollArea()
        scroll.setWidgetResizable(True)
        scroll.setFrameShape(QFrame.NoFrame)
        scroll.setStyleSheet("QScrollArea { background: transparent; }")
        inner = QWidget()
        inner.setObjectName("pickinner")
        inner.setStyleSheet("QWidget#pickinner { background: transparent; }"
                            f"QPushButton#sidebtn:checked {{ background: {SURF2}; color: {TXT}; border: 1px solid {HI}; }}")
        scroll.setWidget(inner)
        col = QVBoxLayout(inner)
        col.setContentsMargins(0, 0, 6, 0)
        col.setSpacing(6)
        self.btns = []
        for key, name in options:
            b = QPushButton(name)
            b.setObjectName("sidebtn")
            b.setCheckable(True)
            b.setChecked(key in self.chosen)
            b.setCursor(Qt.PointingHandCursor)
            b.clicked.connect(lambda on, k=key: self._pick(k, on))
            col.addWidget(b)
            self.btns.append(b)
        col.addStretch(1)
        lay.addWidget(scroll, 1)
        if multi:
            ok = QPushButton("تم")
            ok.setObjectName("primary")
            ok.setCursor(Qt.PointingHandCursor)
            ok.clicked.connect(self.accept)
            lay.addWidget(ok)
        at = next((b for b in self.btns if b.isChecked()), None)
        if at:
            QTimer.singleShot(0, lambda: scroll.ensureWidgetVisible(at))

    def _filter(self, text):
        q = core.search_norm(text)
        for b in self.btns:
            b.setVisible(q in core.search_norm(b.text()))

    def _pick(self, key, on):
        if self.multi:
            (self.chosen.add if on else self.chosen.discard)(key)
        else:
            self.chosen = {key}
            self.accept()


class CardDelegate(QStyledItemDelegate):
    """A 16:9 card: a channel's logo in the middle or a film's picture across, the name inside at the bottom."""

    def __init__(self, win, w=184, h=104):
        super().__init__()
        self.win, self.w, self.h = win, w, h
        self.moving = False

    def sizeHint(self, opt, idx):
        return QSize(px(self.w) + 14, px(self.h) + 14)

    def paint(self, p, opt, idx):
        it = idx.data(Qt.UserRole)
        p.save()
        p.setRenderHint(QPainter.Antialiasing)
        w, h = px(self.w), px(self.h)
        r = QRect(opt.rect.center().x() - w // 2, opt.rect.center().y() - h // 2, w, h)
        path = QPainterPath()
        path.addRoundedRect(QRectF(r), 14, 14)
        p.fillPath(path, QColor(SURF2))
        p.setClipPath(path)
        live = it.kind == "live"
        box = r.adjusted(w // 4, h // 8, -w // 4, -h // 3) if live else r
        pm = self.win.images.get(it.logo, box.width(), box.height(), fill=not live)
        if pm:
            sz = pm.deviceIndependentSize()
            # a poster is taller than the card: keep its upper part, where the faces are
            p.drawPixmap(int(box.center().x() - sz.width() / 2), int(box.top() - (sz.height() - box.height()) * (0.5 if live else 0.2)), pm)
        elif live:
            n = px(34)
            p.drawPixmap(box.center().x() - n // 2, box.center().y() - n // 2, svg_pixmap("tv", DIM, n))
        g = QLinearGradient(0, r.bottom() - h * 0.55, 0, r.bottom())
        g.setColorAt(0, QColor(9, 9, 11, 0))
        g.setColorAt(1, QColor(9, 9, 11, 217))
        p.fillRect(r, g)
        f = _font(opt.font, bold=True)
        p.setFont(f)
        p.setPen(QColor(TXT))
        name = core.clean_name(it.name) if live else it.name
        p.drawText(r.adjusted(12, 0, -12, -9), Qt.AlignBottom | Qt.AlignRight | Qt.AlignAbsolute if opt.direction == Qt.RightToLeft
                   else Qt.AlignBottom | Qt.AlignLeft, elide(QFontMetrics(f), name, w - 24))
        pos = self.win.positions.get(it.key)
        if pos:
            done = QRect(r.left(), r.bottom() - 3, max(4, int(w * min(1, pos[0] / max(pos[1], 1)))), 4)
            if opt.direction == Qt.RightToLeft:
                done.moveRight(r.right())
            p.fillRect(done, QColor(ACC))
        p.setClipping(False)
        chosen = self.moving and bool(opt.state & QStyle.State_Selected)
        if chosen or opt.state & (QStyle.State_MouseOver | (QStyle.State_Selected if opt.state & QStyle.State_HasFocus else QStyle.State_None)):
            p.setPen(QPen(QColor(HI if chosen else ACC), 2.6))
            p.drawPath(path)
        p.restore()


class MatchDelegate(QStyledItemDelegate):
    """«أهم مباريات اليوم»: the competition's badge, the two sides, when and where, and what a click does."""

    def __init__(self, win):
        super().__init__()
        self.win = win

    def sizeHint(self, opt, idx):
        return QSize(px(330) + 12, px(92) + 10)

    def paint(self, p, opt, idx):
        g = idx.data(Qt.UserRole)
        p.save()
        p.setRenderHint(QPainter.Antialiasing)
        r = opt.rect.adjusted(6, 5, -6, -5)
        hot = bool(opt.state & QStyle.State_MouseOver) or bool(opt.state & QStyle.State_Selected and opt.state & QStyle.State_HasFocus)
        _rounded(p, r, 16, ACC if hot else "#e016171c")
        fg, sub = (ON_ACC, "#45474f") if hot else (TXT, MUTED)
        box = _Box(r, opt.direction == Qt.RightToLeft)
        b = px(44)
        paint_badge(p, QRectF(box(14, (r.height() - b) // 2, b, b)), g["league"], opt.font)
        live = g["live"]
        it, e, eid = g["rows"][0]
        small = _font(opt.font, 0.85, True)
        act = "شاهد الآن" if live else "✓ محفوظ" if f"{eid}|{e[0]}" in self.win.reminders else "ذكّرني"
        aw = QFontMetrics(small).horizontalAdvance(act) + 24
        ar = box(r.width() - aw - 12, (r.height() - px(28)) // 2, aw, px(28))
        _rounded(p, ar, px(14), ON_ACC if hot else ACC)
        p.setFont(small)
        p.setPen(QColor(ACC if hot else ON_ACC))
        p.drawText(ar, Qt.AlignCenter, act)
        x = 14 + b + 12
        tw = r.width() - x - aw - 22
        bold = _font(opt.font, 1.02, True)
        p.setFont(bold)
        p.setPen(QColor(fg))
        mid = r.height() // 2
        fm = QFontMetrics(bold)
        both = f"{g['a']}  ×  {g['b']}"
        if fm.horizontalAdvance(both) > tw:         # two long names: each on its own line
            lines = [elide(fm, g["a"], tw), elide(fm, g["b"], tw)]
        else:
            lines = [f"{iso(g['a'])}  ×  {iso(g['b'])}"]
        lh = fm.height()
        top = mid - (len(lines) * lh + QFontMetrics(small).height()) // 2
        for i, t in enumerate(lines):
            p.drawText(box(x, top + i * lh, tw, lh), box.lead() | Qt.AlignVCenter, t)
        f2 = _font(opt.font, 0.85)
        p.setFont(f2)
        p.setPen(QColor("#b3202a" if live and hot else RED if live else sub))
        when = ("● مباشر" + (f"  {iso(game_score(g))}" if g["fx"] else "")) if live else f"{hhmm(g['start'])}" + ("" if day_label(g["start"]) == "اليوم" else f" {day_label(g['start'])}")
        when += "  ·  "
        p.drawText(box(x, top + len(lines) * lh, tw, QFontMetrics(f2).height() + 2), box.lead() | Qt.AlignVCenter,
                   when + elide(QFontMetrics(f2), core.clean_name(it.name), max(20, tw - QFontMetrics(f2).horizontalAdvance(when) - 12)))
        p.restore()


class RowView(QListView):
    """A row that moves sideways with its arrows or a sideways wheel; the ordinary wheel moves the page."""

    def wheelEvent(self, e):
        d = e.angleDelta()
        if abs(d.x()) > abs(d.y()) or e.modifiers() & Qt.ShiftModifier:
            self.slide(-(d.x() or d.y()) * (-1 if self.layoutDirection() == Qt.RightToLeft else 1))
            e.accept()
        else:
            e.ignore()

    def slide(self, dx):
        b = self.horizontalScrollBar()
        b.setValue(b.value() + dx)


class HomeRow(QWidget):
    """A titled row of cards on the home page."""

    def __init__(self, title, delegate, items, opened, rested):
        super().__init__()
        lay = QVBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)
        lay.setSpacing(2)
        head = QHBoxLayout()
        head.addWidget(label(title, "h2"))
        head.addStretch(1)
        self.prev, self.next = ghost("chevr", "السابق", 18), ghost("chevl", "التالي", 18)
        head.addWidget(self.prev)
        head.addWidget(self.next)
        lay.addLayout(head)
        v = self.view = RowView()
        v.setItemDelegate(delegate)
        v.setMouseTracking(True)
        v.setFlow(QListView.LeftToRight)
        v.setWrapping(False)
        v.setHorizontalScrollMode(QListView.ScrollPerPixel)
        v.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        v.setVerticalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        v.setSelectionMode(QListView.SingleSelection)
        v.setCursor(Qt.PointingHandCursor)
        v.setAccessibleName(title)
        self.model = ListModel()
        v.setModel(self.model)
        self.model.set_items(items)
        v.setFixedHeight(delegate.sizeHint(None, None).height() + 4)
        v.clicked.connect(lambda i: opened(i.data(Qt.UserRole)))
        v.activated.connect(lambda i: opened(i.data(Qt.UserRole)) if v.hasFocus() and not v.underMouse() else None)
        v.entered.connect(lambda i: rested(i.data(Qt.UserRole)))
        v.viewport().installEventFilter(self)
        self._rested = rested
        lay.addWidget(v)
        step = lambda d: v.slide(d * int(v.viewport().width() * 0.8))  # noqa: E731
        self.prev.clicked.connect(lambda: step(-1))
        self.next.clicked.connect(lambda: step(1))
        v.horizontalScrollBar().rangeChanged.connect(lambda *_: self._arrows())
        v.horizontalScrollBar().valueChanged.connect(lambda *_: self._arrows())
        self._arrows()

    def _arrows(self):
        b = self.view.horizontalScrollBar()
        for w, on in ((self.prev, b.value() > b.minimum()), (self.next, b.value() < b.maximum())):
            w.setVisible(b.maximum() > b.minimum())
            w.setEnabled(on)

    def eventFilter(self, obj, ev):
        if ev.type() == QEvent.Leave:
            self._rested(None)
        return False


class PrayerCard(QFrame):
    """The city's prayers, the next one marked with how long until it. A click chooses the city."""

    def __init__(self, win):
        super().__init__()
        self.win = win
        self.setObjectName("praycard")
        self.setCursor(Qt.PointingHandCursor)
        self.setFixedWidth(px(330))
        self.setFocusPolicy(Qt.TabFocus)
        self.setAccessibleName("مواقيت الصلاة")
        lay = QVBoxLayout(self)
        lay.setContentsMargins(16, 13, 16, 13)
        lay.setSpacing(5)
        self.title = label("", "muted")
        self.next = label("", "h2")
        self.hint = label("", "dim")
        lay.addWidget(self.title)
        lay.addWidget(self.next)
        grid = QGridLayout()
        grid.setSpacing(6)
        self.cells = []
        for i in range(6):
            f = QFrame()
            f.setObjectName("praycell")
            h = QHBoxLayout(f)
            h.setContentsMargins(10, 4, 10, 4)
            n, t = label("", "prayname"), label("", "praytime")
            h.addWidget(n)
            h.addStretch(1)
            h.addWidget(t)
            grid.addWidget(f, i // 2, i % 2)
            self.cells.append((f, n, t))
        lay.addLayout(grid)
        lay.addWidget(self.hint)
        self.refresh()

    def refresh(self):
        c = today.city(self.win.settings.get("prayer_city", "riyadh"))
        now = time.time()
        nx = today.next_prayer(c, now)
        mins = max(0, int((nx.at - now) // 60))
        h, m = divmod(mins, 60)
        left = " و".join(x for x in ({1: "ساعة", 2: "ساعتين"}.get(h, f"{h} {'ساعات' if h <= 10 else 'ساعة'}") if h else "",
                                     ar_minutes(m) if m else "") if x)
        self.title.setText(f"مواقيت الصلاة  ·  {c.name}")
        self.next.setText(f"{nx.name} بعد {left}" if mins else f"{nx.name} الآن")
        self.hint.setText("" if self.win.settings.get("prayer_city") else "اضغط هنا لاختيار مدينتك")
        self.hint.setVisible(bool(self.hint.text()))
        for (f, n, t), p in zip(self.cells, today.prayers(c)):
            on = p.name == nx.name and p.at == nx.at
            n.setText(p.name)
            t.setText(today.city_hhmm(c, p.at))
            for w in (f, n, t):
                if w.property("on") != on:
                    w.setProperty("on", on)
                    repolish(w)

    def choose(self):
        s = self.win.settings
        d = PickerDialog(self.win, "مدينة مواقيت الصلاة", [(c.key, c.name) for c in today.CITIES], [s.get("prayer_city", "riyadh")])
        if d.exec() == QDialog.Accepted:
            s["prayer_city"] = next(iter(d.chosen))
            self.win.save()
            self.refresh()
            self.win.account.refresh_home()

    def mouseReleaseEvent(self, e):
        if e.button() == Qt.LeftButton and self.rect().contains(e.position().toPoint()):
            self.choose()

    def keyPressEvent(self, e):
        if e.key() in (Qt.Key_Return, Qt.Key_Enter, Qt.Key_Space):
            self.choose()
        else:
            super().keyPressEvent(e)


class HomePage(QWidget):
    """«الرئيسية» (V3): today over a scene of the Kingdom — the date, a greeting, the prayer times — then the
    day's big matches and rows to pick up from. Resting on a card shows it large; a click opens it."""

    def __init__(self, win):
        super().__init__()
        self.win = win
        self.scene = int(time.time() // 86400) % len(today.SCENES)
        self._scene_pic, self._scene_wait = ((None, None), None), False    # ((file, size), picture ready to draw)
        self._dark = (None, None)           # the same for a film's picture
        self._film = None                   # the film the mouse rests on: its picture behind
        self._from, self._fade = None, 1.0
        self._anim = QVariantAnimation(self, startValue=0.0, endValue=1.0, duration=250)
        self._anim.valueChanged.connect(self._fading)
        outer = QVBoxLayout(self)
        outer.setContentsMargins(34, 20, 34, 10)
        outer.setSpacing(10)
        top = QHBoxLayout()
        top.setSpacing(24)
        col = QVBoxLayout()
        col.setSpacing(6)
        self.kicker = label("", "muted")
        self.title = label("", "hero", elide=True)
        self.meta = label("", "muted", elide=True)
        col.addWidget(self.kicker)
        col.addWidget(self.title)
        col.addWidget(self.meta)
        btns = QHBoxLayout()
        btns.setSpacing(10)
        for text, ic, key in (("مباشر", "live", "live"), ("المفضلة", "star", "fav"), ("دليل البرامج", "list", "guide")):
            b = QPushButton("  " + text)
            b.setObjectName("primary" if key == "live" else "")
            b.setIcon(icon(ic, ON_ACC if key == "live" else TXT, size=17))
            b.setCursor(Qt.PointingHandCursor)
            b.clicked.connect(lambda _=False, k=key: win.show_section(k))
            btns.addWidget(b)
        btns.addStretch(1)
        col.addSpacing(8)
        col.addLayout(btns)
        self.status = label("", "muted", wrap=True)
        col.addWidget(self.status)
        self.retry = QPushButton("حاول مرة ثانية")
        self.retry.setCursor(Qt.PointingHandCursor)
        self.retry.clicked.connect(lambda: (win.load_section("live"), self.refresh()))
        self.retry.hide()
        col.addWidget(self.retry, 0, Qt.AlignLeft)
        col.addStretch(1)
        top.addLayout(col, 1)
        self.prayers = PrayerCard(win)
        top.addWidget(self.prayers, 0, Qt.AlignTop)
        outer.addLayout(top)
        self.scroll = QScrollArea()
        self.scroll.setWidgetResizable(True)
        self.scroll.setFrameShape(QFrame.NoFrame)
        self.scroll.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.scroll.setStyleSheet("QScrollArea { background: transparent; }")
        inner = QWidget()
        inner.setObjectName("homeinner")
        inner.setStyleSheet("QWidget#homeinner { background: transparent; }")
        self.rows = QVBoxLayout(inner)
        self.rows.setContentsMargins(0, 0, 6, 0)
        self.rows.setSpacing(12)
        self.rows.addStretch(1)
        self.scroll.setWidget(inner)
        outer.addWidget(self.scroll, 1)
        self._sig = None
        self._resting = None
        self._rest = QTimer(self, singleShot=True, interval=350, timeout=self._rested)
        self._scene_t = QTimer(self, interval=20000, timeout=self._next_scene)
        self._pray_t = QTimer(self, interval=30000, timeout=self._minute)
        self._games_t = QTimer(self, singleShot=True, interval=1500, timeout=self.refresh)
        self.show_today()

    # ---- the large part
    def show_today(self):
        self.kicker.setText(today.date_line())
        self.title.setText(today.greeting())
        sc = today.SCENES[self.scene]
        self.meta.setText(f"{sc[1]}  ·  {sc[2]}" if self.win.settings.get("scenes", True) else "")
        self._picture(None)

    def _rest_on(self, x):
        self._resting = x
        self._rest.start()

    def _rested(self):
        x = self._resting
        if x is None:
            self.show_today()
        elif isinstance(x, dict):
            live = x["live"]
            self.kicker.setText(x["league"].name)
            self.title.setText(f"{iso(x['a'])}  ×  {iso(x['b'])}")
            n = len(x["rows"])
            self.meta.setText(("● مباشر الحين" if live else f"يبدأ {hhmm(x['start'])}") + "   ·   " + iso(core.clean_name(x["rows"][0][0].name))
                              + (f"   ·   {n} {'قنوات' if n <= 10 else 'قناة'}" if n > 1 else ""))
            self._picture(None)
        else:
            live = x.kind == "live"
            e = self.win.epg_now(x) if live else None
            pos = self.win.positions.get(x.key)
            self.kicker.setText(iso(core.category_display(x.cat)))
            self.title.setText(iso(core.clean_name(x.name) if live else x.name))
            self.meta.setText(f"الحين: {iso(e['title'])}" if e else "قناة مباشرة" if live else
                              "   ·   ".join(t for t in (x.year, f"وقفت عند {fmt_ms(pos[0])}" if pos else "") if t))
            self._picture(None if live else x.logo)

    def _minute(self):
        if self.isVisible():
            self.prayers.refresh()
            if self._resting is None:
                self.show_today()

    def _next_scene(self):
        s = self.win.settings
        if self.isVisible() and self._resting is None and s.get("scenes", True) and not s.get("reduce_motion") and not self.win.isMinimized():
            self.scene = (self.scene + 1) % len(today.SCENES)
            self.show_today()
            self.update()                          # asks for the new one; it fades in when it is ready

    def _picture(self, url):
        if url != self._film:
            before = self._current()
            self._film = url
            self._cross(before)

    def _cross(self, before):
        self._from = before
        self._anim.stop()
        if before is None or self.win.settings.get("reduce_motion") or not self.isVisible():
            self._from, self._fade = None, 1.0
            self.update()
        else:
            self._anim.start()

    def _fading(self, v):
        self._fade = float(v)
        if v >= 1.0:
            self._from = None
        self.update()

    @staticmethod
    def _darken(img, w, h):
        """Dark under the rows, on the text's side and at the top."""
        p = QPainter(img)
        for g, stops in ((QLinearGradient(0, h, 0, h * 0.25), ((0, 255), (0.55, 215), (1, 60))),
                         (QLinearGradient(w, 0, w * 0.3, 0), ((0, 215), (1, 0))),
                         (QLinearGradient(0, 0, 0, h * 0.25), ((0, 150), (1, 0)))):
            for at, al in stops:
                g.setColorAt(at, QColor(9, 9, 11, al))
            p.fillRect(QRect(0, 0, w, h), g)
        p.end()

    def _current(self):
        size = (self.width(), self.height())
        if self._film:
            pm = self.win.images.get(self._film, *size, fill=True)
            if pm:
                if self._dark[0] != (self._film, size):
                    out = QPixmap(pm.size())
                    out.setDevicePixelRatio(pm.devicePixelRatio())
                    out.fill(QColor(BG))
                    p = QPainter(out); p.drawPixmap(0, 0, pm); p.end()
                    self._darken(out, *size)
                    self._dark = (self._film, size), out
                return self._dark[1]
        if not self.win.settings.get("scenes", True):
            return None
        f = today.SCENES[self.scene][0]
        if (f, size) != self._scene_pic[0] and not self._scene_wait and min(size) > 0:
            self._scene_wait = True
            dpr, d = self.devicePixelRatioF(), asset_dir()

            def work():
                r = QImageReader(os.path.join(d or "", f))
                tw, th, src = int(size[0] * dpr), int(size[1] * dpr), r.size()
                if not d or not src.isValid():
                    return None
                k = max(tw / src.width(), th / src.height())
                sw, sh = max(tw, round(src.width() * k)), max(th, round(src.height() * k))
                if k < 1:
                    r.setScaledSize(QSize(sw, sh))
                img = r.read()
                if img.isNull():
                    return None
                if k >= 1:
                    img = img.scaled(sw, sh, Qt.IgnoreAspectRatio, Qt.SmoothTransformation)
                img = img.copy((sw - tw) // 2, (sh - th) // 2, tw, th).convertToFormat(QImage.Format_RGB32)
                img.setDevicePixelRatio(dpr)
                self._darken(img, *size)
                return img

            def ready(img, _err):
                self._scene_wait = False
                before, was = self._scene_pic[1], self._scene_pic[0]
                self._scene_pic = (f, size), QPixmap.fromImage(img) if img is not None else None
                if self._film is None and before is not None and was[1] == size:
                    self._cross(before)
                else:
                    self.update()
            run_async(work, ready)
        return self._scene_pic[1]                  # the one before, until the new one is ready

    def paintEvent(self, _e):
        p = QPainter(self)
        w, h = self.width(), self.height()
        p.fillRect(self.rect(), QColor(BG))
        for x, o in ((self._from, 1.0), (self._current(), self._fade)):
            if x is not None:
                sz = x.deviceIndependentSize()
                p.setOpacity(o)
                p.drawPixmap(int((w - sz.width()) / 2), int((h - sz.height()) / 2), x)

    # ---- the rows
    def enter(self):
        w = self.win
        self._resting = None
        self.prayers.refresh()
        self.show_today()
        self._scene_t.start()
        self._pray_t.start()
        self.refresh()
        if w.client is None:                        # still signing in: filled when the channels arrive
            return
        if "live" not in w.data:
            w.load_section("live")
        elif w.client_kind() == "xtream":
            w.refresh_sports()
            QTimer.singleShot(0, w.refresh_fixtures)
            if w.positions and "vod" not in w.data:
                w.load_section("vod")               # only when there is a film half watched to show

    def later(self):
        """Something it shows has changed: redraw soon, once however many changes arrive."""
        if self.isVisible() and not self._games_t.isActive():
            self._games_t.start()

    def refresh(self):
        w = self.win
        err = w.load_errors.get("live")
        loading = "live" in w.loading or ("live" not in w.data and not err)
        self.status.setText("نحمّل قائمة القنوات من مزوّدك…" if loading else f"ما قدرنا نحمّل القنوات: {err}" if err else "")
        self.status.setVisible(bool(self.status.text()))
        self.retry.setVisible(bool(err) and not loading)
        idx = w.live_index()
        picks = w.settings.get("follow_picks", today.DEFAULT_PICKS)
        games = today.big_matches(w.todays_games(), picks)
        cont = []
        if "vod" in w.data and w.positions:
            films = w.vod.index
            cont = [films[k] for k in reversed(list(w.positions)) if k in films][:20]
        favs = w.fav_list("live")[:30]
        seen = {i.key for i in favs}
        recent = [idx[k] for k in w.recent if k in idx and k not in seen][:20]
        rows = [("أهم مباريات اليوم", games), ("أكمل المشاهدة", cont), ("قنواتك المفضلة", favs),
                ("آخر القنوات" if favs else "شاهدتها مؤخراً", recent), ("أفلامك المفضلة", w.fav_list("vod")[:30]),
                ("مسلسلاتك المفضلة", w.fav_list("series")[:30])]
        sig = [(t, [(x["a"], x["b"], x["start"], x["live"], game_score(x), len(x["rows"])) if isinstance(x, dict) else x.key for x in l]) for t, l in rows]
        if sig == self._sig:
            for r in self.findChildren(HomeRow):
                r.view.viewport().update()
            return
        self._sig = sig
        bar = self.scroll.verticalScrollBar()
        keep = bar.value()
        while self.rows.count() > 1:
            x = self.rows.takeAt(1).widget()
            if x:
                x.hide()
                x.deleteLater()
        for t, l in rows:
            if l:
                d = MatchDelegate(w) if isinstance(l[0], dict) else CardDelegate(w)
                r = HomeRow(t, d, l, self.open, self._rest_on)
                d.setParent(r)
                self.rows.addWidget(r)
        QTimer.singleShot(0, lambda: bar.setValue(keep))

    def open(self, x):
        w = self.win
        if not isinstance(x, dict):
            w.watch(x) if x.kind == "live" else w.open_detail(x)
            return
        it, e, eid = x["rows"][0]
        if x["live"]:
            if len(x["rows"]) == 1:
                w.watch(it)
                return
            m = QMenu(self)                        # V3: a match on several channels asks which
            menu_header(m, "اختر القناة الناقلة")
            for c, _e, _id in x["rows"][:20]:
                m.addAction(icon("play", TXT, size=14), core.clean_name(c.name), lambda c=c: w.watch(c))
            m.exec(QCursor.pos())
        else:
            rid = f"{eid}|{e[0]}"
            w.set_reminder(rid, it, e, rid not in w.reminders, False)
            self.status.setText("✓  بننبهك قبلها بخمس دقائق" if rid in w.reminders else "شلناها من تنبيهاتك")
            self.status.show()
            for r in self.findChildren(HomeRow):
                r.view.viewport().update()


class FavPage(QWidget):
    """«المفضلة» (V3): channels, films and series you starred, in your order."""
    TABS = (("live", "القنوات"), ("vod", "الأفلام"), ("series", "المسلسلات"))

    def __init__(self, win):
        super().__init__()
        self.win = win
        self.kind, self.mode = "live", ""          # mode: "" opens, "move" reorders, "remove" takes out
        lay = QVBoxLayout(self)
        lay.setContentsMargins(30, 22, 30, 18)
        lay.setSpacing(12)
        lay.addWidget(label("المفضلة", "h1"))
        row = QHBoxLayout()
        row.setSpacing(8)
        self.tabs = QButtonGroup(self)
        for k, t in self.TABS:
            b = QPushButton(t)
            b.setObjectName("chip")
            b.setCheckable(True)
            b.setChecked(k == self.kind)
            b.setCursor(Qt.PointingHandCursor)
            b.clicked.connect(lambda _=False, k=k: self.show_kind(k))
            self.tabs.addButton(b)
            row.addWidget(b)
        row.addStretch(1)
        lay.addLayout(row)
        self.delegate, self.posters = CardDelegate(win, 232, 132), PosterDelegate(win)
        self.view = make_list(self.delegate, grid=True)
        self.view.setSpacing(0)
        self.model = ListModel()
        self.view.setModel(self.model)
        self.view.clicked.connect(lambda i: self._click(i.row()))
        self.view.setContextMenuPolicy(Qt.CustomContextMenu)
        self.view.customContextMenuRequested.connect(self._menu)
        self.view.installEventFilter(self)
        lay.addWidget(self.view, 1)
        self.empty = EmptyState()
        lay.addWidget(self.empty, 1)
        self.note = label("", "muted")
        lay.addWidget(self.note)
        self.actions = QWidget()
        al = QHBoxLayout(self.actions)
        al.setContentsMargins(0, 0, 0, 0)
        al.setSpacing(10)
        self.b_remove = QPushButton("إزالة من المفضلة")
        self.b_move = QPushButton("تغيير الترتيب")
        self.b_before, self.b_after = QPushButton("قدّمها"), QPushButton("أخّرها")
        for b, fn in ((self.b_remove, lambda: self.set_mode("" if self.mode == "remove" else "remove")),
                      (self.b_move, lambda: self.set_mode("" if self.mode == "move" else "move")),
                      (self.b_before, lambda: self.move(-1)), (self.b_after, lambda: self.move(1))):
            b.setCursor(Qt.PointingHandCursor)
            b.clicked.connect(fn)
            al.addWidget(b)
        al.addStretch(1)
        lay.addWidget(self.actions)

    def enter(self):
        if "live" not in self.win.data:
            self.win.load_section("live")
        self.set_mode("")
        self.refresh()

    def show_kind(self, k):
        self.kind = k
        self.tabs.buttons()[[t[0] for t in self.TABS].index(k)].setChecked(True)
        self.view.setItemDelegate(self.delegate if k == "live" else self.posters)
        self.set_mode("")
        self.refresh()

    def set_mode(self, mode):
        self.mode = mode
        self.delegate.moving = mode == "move"
        self.b_remove.setVisible(mode != "move")
        self.b_move.setVisible(mode != "remove")
        self.b_remove.setText("تم" if mode == "remove" else "إزالة من المفضلة")
        self.b_move.setText("تم" if mode == "move" else "تغيير الترتيب")
        self.b_before.setVisible(mode == "move")
        self.b_after.setVisible(mode == "move")
        self.note.setText({"move": "اختر بطاقة، وانقلها بالأسهم أو بالأزرار", "remove": "اضغط على اللي تبي تشيله"}.get(mode, ""))
        if mode == "move" and self.model.rowCount() and not self.view.currentIndex().isValid():
            self.view.setCurrentIndex(self.model.index(0))
        if mode == "move":
            self.view.setFocus()
        self.view.viewport().update()

    def refresh(self):
        items = self.win.fav_list(self.kind)
        cur = self.view.currentIndex().row()
        self.model.set_items(items)
        if 0 <= cur < len(items):
            self.view.setCurrentIndex(self.model.index(cur))
        self.view.setVisible(bool(items))
        self.empty.setVisible(not items)
        self.actions.setVisible(bool(items))
        self.b_move.setEnabled(len(items) > 1)
        if items:
            return
        if self.kind == "live" and "live" in self.win.loading:
            self.empty.setText("جاري التحميل…")
            return
        what, where = {"live": ("شغّل أي قناة واضغط نجمة المفضلة تحت الصورة عشان تلقاها هنا.", "تصفّح القنوات"),
                       "vod": ("افتح أي فيلم واضغط «أضف للمفضلة» عشان يطلع هنا.", "تصفّح الأفلام"),
                       "series": ("افتح أي مسلسل واضغط «أضف للمفضلة» عشان يطلع هنا.", "تصفّح المسلسلات")}[self.kind]
        self.empty.setText("المفضلة فارغة\n\n" + what)
        self.empty.show_action(where, lambda k=self.kind: self.win.show_section(k))

    def _click(self, row):
        it = self.model.items[row]
        if self.mode == "remove":
            self.remove(it)
        elif not self.mode:
            self.win.watch(it) if it.kind == "live" else self.win.open_detail(it)

    def _menu(self, pos):
        i = self.view.indexAt(pos)
        if not i.isValid():
            return
        it = i.data(Qt.UserRole)
        m = QMenu(self)
        m.addAction("إزالة من المفضلة", lambda: self.remove(it))
        m.addAction("تغيير الترتيب", lambda: (self.view.setCurrentIndex(i), self.set_mode("move")))
        m.exec(self.view.viewport().mapToGlobal(pos))

    def remove(self, it):
        what = {"live": "القناة", "vod": "الفيلم"}.get(it.kind, "المسلسل")
        name = core.clean_name(it.name) if it.kind == "live" else it.name
        if ask(self.win, f"إزالة {what} من المفضلة؟", f"«{iso(name)}» بيبقى موجود في {'كل القنوات' if it.kind == 'live' else 'المكتبة'}.", "إزالة"):
            self.win.toggle_fav(it)
            self.refresh()
            if not self.model.rowCount():
                self.set_mode("")

    def move(self, d):
        i = self.view.currentIndex().row()
        items = self.model.items
        d = max(-i, min(d, len(items) - 1 - i))
        if self.mode != "move" or i < 0 or not d:
            return
        items = list(items)
        items.insert(i + d, items.pop(i))
        self.win.reorder_favs([x.key for x in items])
        self.model.set_items(items)
        self.view.setCurrentIndex(self.model.index(i + d))

    def eventFilter(self, obj, ev):
        if obj is self.view and ev.type() == QEvent.KeyPress:
            k = ev.key()
            if self.mode == "move":
                cols = max(1, self.view.viewport().width() // self.view.itemDelegate().sizeHint(None, None).width())
                d = {Qt.Key_Right: -1, Qt.Key_Left: 1, Qt.Key_Up: -cols, Qt.Key_Down: cols}.get(k)
                if d:
                    self.move(d)
                    return True
                if k in (Qt.Key_Return, Qt.Key_Enter, Qt.Key_Escape):
                    self.set_mode("")
                    return True
            elif k in (Qt.Key_Return, Qt.Key_Enter) and self.view.currentIndex().isValid():
                self._click(self.view.currentIndex().row())
                return True
        return False


class GuideDelegate(QStyledItemDelegate):
    """A channel's line in the programme guide: its name, then each programme as wide as it is long."""
    GAP = 6

    def __init__(self, page):
        super().__init__()
        self.page = page

    @staticmethod
    def name_w():
        return px(210)

    def sizeHint(self, opt, idx):
        return QSize(200, px(50) + self.GAP)

    def cells(self, rect, it, rtl):
        """[(rect, programme)] of the shown hours; also used to know what a click is on."""
        pg = self.page
        x0 = self.name_w() + self.GAP
        box, room = _Box(rect, rtl), rect.width() - x0
        out = []
        for e in pg.progs.get(it.key) or ():
            a, b = max(e[0], pg.start), min(e[1], pg.start + pg.SPAN)
            if b > a:
                x = x0 + int((a - pg.start) * room / pg.SPAN)
                w = int((b - a) * room / pg.SPAN) - self.GAP
                if w > 3:
                    out.append((box(x, 0, w, rect.height() - self.GAP), e))
        return out

    def paint(self, p, opt, idx):
        it = idx.data(Qt.UserRole)
        pg = self.page
        p.save()
        p.setRenderHint(QPainter.Antialiasing)
        rtl = opt.direction == Qt.RightToLeft
        box = _Box(opt.rect, rtl)
        h = opt.rect.height() - self.GAP
        nr = box(0, 0, self.name_w(), h)
        _rounded(p, nr, 12, SURF2 if pg.hover == (idx.row(), None) else SURF)
        f = _font(opt.font, bold=True)
        p.setFont(f)
        p.setPen(QColor(TXT))
        p.drawText(nr.adjusted(14, 0, -14, 0), box.lead() | Qt.AlignVCenter, elide(QFontMetrics(f), core.clean_name(it.name), nr.width() - 28))
        cells = self.cells(opt.rect, it, rtl)
        now = time.time()
        fm = QFontMetrics(opt.font)
        p.setFont(opt.font)
        for r, e in cells:
            on = e[0] <= now < e[1]
            hot = pg.hover == (idx.row(), e[0])
            _rounded(p, r, 12, ACC if hot else "#2b2e38" if on else SURF2)
            p.setPen(QColor(ON_ACC if hot else TXT if on else MUTED))
            saved = pg.rid(it, e) in pg.win.reminders
            if r.width() > 30:
                p.drawText(r.adjusted(11, 0, -11, 0), box.lead() | Qt.AlignVCenter, elide(fm, ("✓ " if saved else "") + e[2], r.width() - 22))
        if not cells:
            r = box(self.name_w() + self.GAP, 0, opt.rect.width() - self.name_w() - self.GAP, h)
            _rounded(p, r, 12, SURF)
            p.setPen(QColor(DIM))
            p.drawText(r.adjusted(14, 0, -14, 0), box.lead() | Qt.AlignVCenter, "لا يوجد جدول" if it.key in pg.progs else "…")
        p.restore()


class GuideTimes(QWidget):
    def __init__(self, page):
        super().__init__()
        self.page = page
        self.setFixedHeight(px(28))

    def paintEvent(self, _e):
        p = QPainter(self)
        pg = self.page
        box = _Box(pg.view.viewport().rect() if pg.view.isVisible() else self.rect(), self.layoutDirection() == Qt.RightToLeft)
        x0 = GuideDelegate.name_w() + GuideDelegate.GAP
        room = box.r.width() - x0
        p.setPen(QColor(MUTED))
        p.setFont(_font(self.font(), bold=True))
        p.drawText(box(14, 0, x0, self.height()), box.lead() | Qt.AlignVCenter, day_name(pg.start))
        n = pg.SPAN // 1800
        for i in range(n):
            p.drawText(box(x0 + room * i // n + 11, 0, room // n - 11, self.height()), box.lead() | Qt.AlignVCenter, hhmm(pg.start + i * 1800))


class GuidePage(QWidget):
    """«دليل البرامج» (V3): channels down the side, two and a half hours across. A click on what is on plays it,
    on a later programme saves a reminder. Schedules are fetched only for the rows on screen."""
    SPAN = 9000
    AHEAD = 36 * 3600
    _got = Signal(object, object, object)

    def __init__(self, win):
        super().__init__()
        self.win = win
        self.progs, self.hover = {}, None
        self.start = 0
        self.asked, self.queue, self.active, self.gen = {}, [], 0, 0
        lay = QVBoxLayout(self)
        lay.setContentsMargins(30, 22, 30, 16)
        lay.setSpacing(10)
        row = QHBoxLayout()
        row.setSpacing(8)
        row.addWidget(label("دليل البرامج", "h1"))
        row.addStretch(1)
        self.find = QLineEdit()
        self.find.setPlaceholderText("ابحث عن قناة…")
        self.find.addAction(icon("search", DIM, size=18), QLineEdit.LeadingPosition)
        self.find.setClearButtonEnabled(True)
        self.find.setFixedWidth(px(260))
        self._find_t = QTimer(self, singleShot=True, interval=220, timeout=self.fill)
        self.find.textChanged.connect(lambda *_: self._find_t.start())
        row.addWidget(self.find)
        self.b_back, self.b_now, self.b_fwd = ghost("chevr", "أقدم", 18), QPushButton("الآن"), ghost("chevl", "بعدها", 18)
        self.b_now.setCursor(Qt.PointingHandCursor)
        self.b_back.clicked.connect(lambda: self.shift(-3600))
        self.b_now.clicked.connect(lambda: self.shift(0))
        self.b_fwd.clicked.connect(lambda: self.shift(3600))
        for b in (self.b_back, self.b_now, self.b_fwd):
            row.addWidget(b)
        lay.addLayout(row)
        self.times = GuideTimes(self)
        lay.addWidget(self.times)
        self.delegate = GuideDelegate(self)
        self.view = make_list(self.delegate)
        self.model = ListModel(page=600)
        self.view.setModel(self.model)
        more_ahead(self.view, self.model)
        self.view.viewport().installEventFilter(self)
        self._want_t = QTimer(self, singleShot=True, interval=90, timeout=self.want)
        self.view.verticalScrollBar().valueChanged.connect(lambda *_: self._want_t.start())
        self.view.activated.connect(lambda i: win.watch(i.data(Qt.UserRole)) if self.view.hasFocus() and not self.view.underMouse() else None)
        lay.addWidget(self.view, 1)
        self.empty = EmptyState()
        lay.addWidget(self.empty, 1)
        self.line = label("", "muted", elide=True)
        lay.addWidget(self.line)
        self._got.connect(self._arrived, Qt.QueuedConnection)

    @staticmethod
    def rid(it, e):
        return f"{MainWindow._epg_ids(it)[0] if MainWindow._epg_ids(it) else it.key}|{e[0]}"

    def reset(self):
        """Another account: its channels have schedules of their own."""
        self.gen += 1
        self.progs, self.asked, self.queue, self.active = {}, {}, [], 0
        self.model.set_items([])

    def enter(self):
        if "live" not in self.win.data and self.win.client:
            self.win.load_section("live")
        self.shift(0)
        self.fill()

    def shift(self, d):
        base = int(time.time()) // 1800 * 1800
        self.start = min(base + self.AHEAD - self.SPAN, max(base, self.start + d)) if d else base
        self.b_back.setEnabled(self.start > base)
        self.b_fwd.setEnabled(self.start < base + self.AHEAD - self.SPAN)
        self.times.update()
        self.view.viewport().update()

    def fill(self):
        w = self.win
        text = ""
        if w.client_kind() != "xtream":
            items, text = [], "دليل البرامج يحتاج اشتراك Xtream"
        elif "live" not in w.data:
            err = w.load_errors.get("live")
            items, text = [], f"ما قدرنا نحمّل القنوات: {err}" if err else "جاري تحميل القنوات…"
        else:
            q = core.search_norm(self.find.text())
            favs = w.fav_list("live")                      # your channels first, then the usual order
            seen = {id(i) for i in favs}
            items = favs + [i for i in w.with_epg if id(i) not in seen]
            if q:
                items = [i for i in items if q in core.search_norm(i.name)]
            if not items:
                text = no_results(self.find.text().strip()) if q else "قنواتك ما فيها جداول برامج"
        self.model.set_items(items)
        self.view.setVisible(bool(items))
        self.times.setVisible(bool(items))
        self.empty.setVisible(not items)
        self.empty.setText(text)
        self._want_t.start()

    def want(self):
        """Ask for the rows on screen; rows scrolled past before their turn are left out."""
        if not self.isVisible() or not self.model.rowCount():
            return
        vp = self.view.viewport().rect()
        a, b = self.view.indexAt(QPoint(vp.center().x(), 2)), self.view.indexAt(QPoint(vp.center().x(), vp.bottom() - 2))
        rows = range(max(0, a.row()), (b.row() if b.isValid() else self.model.rowCount() - 1) + 1)
        now = time.time()
        self.queue = [it for it in (self.model.items[r] for r in rows) if now - self.asked.get(it.key, 0) > 3600]
        self._pump()

    def _pump(self):
        client, gen = self.win.client, self.gen
        while self.active < 3 and self.queue:
            it = self.queue.pop(0)
            self.asked[it.key] = time.time()
            self.active += 1
            target = next((v for v in it.extra.get("variants") or [it] if v.extra.get("epg")), None) or self.win.resolve(it)

            def work(it=it, target=target):
                try:
                    now = time.time()
                    l = [(e["start"], e["stop"], e["title"]) for e in client.epg_table(target) if now < e["stop"] and e["start"] < now + self.AHEAD]
                except Exception:  # noqa: BLE001 - a channel without an answer shows «لا يوجد جدول», asked again later
                    l = None
                try:
                    self._got.emit(gen, it, l)
                except RuntimeError:                # the window closed meanwhile
                    pass
            threading.Thread(target=work, daemon=True).start()

    def _arrived(self, gen, it, l):
        if gen != self.gen:
            return
        self.active -= 1
        self.progs[it.key] = l or []
        while len(self.progs) > 400:                       # far behind: asked again when scrolled back to
            k = next(iter(self.progs))
            del self.progs[k]
            self.asked.pop(k, None)
        if l is None:
            self.asked[it.key] = time.time() - 3540        # a minute from now, not an hour
        self.view.viewport().update()
        self._pump()

    def _at(self, pos):
        i = self.view.indexAt(pos)
        if not i.isValid():
            return None, None
        it = i.data(Qt.UserRole)
        r = self.view.visualRect(i)
        rtl = self.view.layoutDirection() == Qt.RightToLeft
        for c, e in self.delegate.cells(r, it, rtl):
            if c.contains(pos):
                return i, e
        name = _Box(r, rtl)(0, 0, GuideDelegate.name_w(), r.height()).contains(pos)
        return (i, None) if name else (None, None)

    def eventFilter(self, obj, ev):
        t = ev.type()
        if t == QEvent.MouseMove:
            i, e = self._at(ev.position().toPoint())
            hover = (i.row(), e[0] if e else None) if i else None
            if hover != self.hover:
                self.hover = hover
                self.line.setText(self.describe(i.data(Qt.UserRole), e) if i else "")
                self.view.viewport().update()
        elif t == QEvent.Leave:
            self.hover = None
            self.line.setText("")
            self.view.viewport().update()
        elif t == QEvent.MouseButtonRelease and ev.button() == Qt.LeftButton:
            i, e = self._at(ev.position().toPoint())
            if i:
                self.pick(i.data(Qt.UserRole), e)
        elif t == QEvent.Resize:
            self.times.update()
            self._want_t.start()
        return False

    def describe(self, it, e):
        name = iso(core.clean_name(it.name))
        if e is None:
            return f"{name}   ·   اضغط للمشاهدة"
        on = e[0] <= time.time() < e[1]
        return f"{iso(e[2])}   ·   {name}   ·   " + ("يُعرض الآن، اضغط للمشاهدة" if on else f"{hhmm(e[0])} – {hhmm(e[1])}، اضغط للتنبيه")

    def pick(self, it, e):
        if e is None or e[0] <= time.time() < e[1]:
            self.win.watch(it)
        elif e[0] > time.time():
            rid = self.rid(it, e)
            self.win.set_reminder(rid, it, e, rid not in self.win.reminders, False)
            self.line.setText(f"✓  بننبهك قبل «{iso(e[2])}» بخمس دقائق" if rid in self.win.reminders else "شلنا التنبيه")
            self.view.viewport().update()


class MainWindow(QMainWindow):
    def __init__(self):
        super().__init__()
        self.setWindowTitle(APP_NAME)
        self.resize(1360, 820)
        self.setMinimumSize(1000, 620)
        self.settings = core.load_settings()
        if "reduce_motion" not in self.settings and (core.memory_gb() < 4.5 or (os.cpu_count() or 4) <= 2):
            self.settings["reduce_motion"] = True     # a small computer: no moving pictures, until asked for
        self.favs = Favs(self.settings.get("favorites", []))
        self.recent = list(self.settings.get("recent", []))
        self.positions = OrderedDict((k, tuple(v)) for k, v in self.settings.get("positions", {}).items())
        self.client = None
        self.account_info = {}
        self.data = {}
        self.load_errors = {}
        self.loading = set()
        self._login_gen = 0
        self.update_info, self.update_state, self._update_busy = None, "اضغط للبحث", False
        self._arranging, self._list_gen, self._early = False, {}, None
        self._live_gen = self._sport_gen = 0         # counts the requests: late answers to older ones are dropped
        self.recording = None
        self.rec_started = 0
        self.retries = 0
        self.next_episodes = []
        self.resume_live = None
        self.sleep_end = 0
        self.quality = dict(self.settings.get("quality", {}))           # measured height per stream
        self.variant_choice = dict(self.settings.get("variant_choice", {}))
        self.variant = None          # the copy of the channel that is actually playing
        self.tried = set()
        self.group_of = {}
        self._q_seen = 0
        self.last_q = None
        self.buf_events = []
        self.epg = {}
        self.current = None
        self.prev_live = None
        self.paused_live = None
        self.theater = False
        self.back_page = None      # where "رجوع" in the detail page goes
        self.vod_return = None     # where to go after a movie/episode stops
        self._was_max = False
        self._num_buf = ""
        self._last_cursor = QPoint()
        self.guide, self.guide_map, self.guide_index = {}, {}, {}   # full programme guide, for «تابِع»
        self.guide_games = {}                                         # guide titles that read as «A × B»
        # the sports channels' own schedules, asked channel by channel: the matches table fills in
        # seconds, without the provider's full guide (hundreds of MB, only fetched for a search)
        self.sport_guide, self.sport_games, self.sport_map = {}, {}, {}
        self.sports, self.with_epg = [], []           # channels worth asking for matches; those with a schedule
        self._by_epg = (None,)
        self.sport_loading, self.sport_at, self.sport_progress = False, 0, (0, 0)
        self.guide_at, self.guide_loading, self.guide_error = 0, False, ""
        self.reminders = {k: v for k, v in (self.settings.get("reminders") or {}).items()
                          if isinstance(v, dict) and v.get("stop", 0) > time.time()}
        self.moment = None
        self.images = ImageCache()
        self.player = Player()
        self.player.state.connect(self._player_state)

        self.root = QStackedWidget()
        self.setCentralWidget(self.root)
        self.login_page = LoginPage(self)
        self.root.addWidget(self.login_page)

        self.shell = QWidget()
        self.shell.setObjectName("shell")
        sl = QVBoxLayout(self.shell)
        sl.setContentsMargins(0, 0, 0, 0)
        sl.setSpacing(0)
        # top bar: logo at the start, the sections as one floating pill in the middle, search and account at the end
        self.nav = QFrame()
        self.nav.setObjectName("nav")
        nl = QHBoxLayout(self.nav)
        nl.setContentsMargins(18, 12, 18, 0)
        nl.setSpacing(10)
        # V3: the mark and the word on the start side, every section in the one pill, the clock at the end
        brand = QLabel()
        brand.setPixmap(brand_pixmap(28))
        brand.setToolTip(APP_NAME)
        nl.addWidget(brand)
        word = QLabel(APP_NAME)
        word.setObjectName("wordmark")
        nl.addWidget(word)
        nl.addStretch(1)
        pill = QFrame()
        pill.setObjectName("navpill")
        pl = QHBoxLayout(pill)
        pl.setContentsMargins(5, 5, 5, 5)
        pl.setSpacing(2)
        self.nav_group = QButtonGroup(self)
        self.nav_btns = {}
        for key, ic, text in (("home", "grid", "الرئيسية"), ("live", "live", "مباشر"), ("vod", "movie", "أفلام"), ("series", "series", "مسلسلات"),
                              ("follow", "clock", "تابِع"), ("multi", "multi", "متعدد")):
            pl.addWidget(self._nav_btn(key, ic, text))
        self.btn_switch = QToolButton()
        self.btn_switch.setObjectName("navbtn")
        self.btn_switch.setText("بحث")
        self.btn_switch.setToolTip("تبديل القناة والبحث (Ctrl+K)")
        self.btn_switch.setCursor(Qt.PointingHandCursor)
        self.btn_switch.clicked.connect(lambda: self.open_switcher())
        pl.addWidget(self.btn_switch)
        pl.addWidget(self._nav_btn("account", "user", "الحساب"))
        nl.addWidget(pill)
        nl.addStretch(1)
        self.b_update = QPushButton("تحديث جديد")       # shown while a newer version waits
        self.b_update.setObjectName("primary")
        self.b_update.setCursor(Qt.PointingHandCursor)
        self.b_update.clicked.connect(lambda: UpdateDialog(self, self.update_info).exec())
        self.b_update.hide()
        nl.addWidget(self.b_update)
        self.clock = QLabel()
        self.clock.setObjectName("navclock")
        nl.addWidget(self.clock)
        self._clock_t = QTimer(self, interval=15000, timeout=lambda: self.clock.setText(time.strftime("%H:%M")))
        self._clock_t.start(); self.clock.setText(time.strftime("%H:%M"))
        sl.addWidget(self.nav)

        self.pages = QStackedWidget()
        self.pages.setObjectName("pages")
        self.live = LivePage(self)
        self.vod = GridPage(self, "vod", "الأفلام")
        self.series = GridPage(self, "series", "المسلسلات")
        self.detail = DetailPage(self)
        self.account = AccountPage(self)
        self.multi = MultiViewPage(self)
        self.follow = FollowPage(self)
        self.home = HomePage(self)
        self.fav = FavPage(self)
        self.progs = GuidePage(self)
        for p in (self.live, self.vod, self.series, self.detail, self.account, self.multi, self.follow,
                  self.home, self.fav, self.progs):
            self.pages.addWidget(p)
        sl.addWidget(self.pages, 1)
        self.root.addWidget(self.shell)
        self.switcher = None

        self._save_t = QTimer(self, singleShot=True, interval=1500, timeout=self.save)
        self._new_pics = set()               # pictures come in bursts: one repaint for those of a moment
        self._pics_t = QTimer(self, singleShot=True, interval=60, timeout=self._images_loaded)
        self.images.loaded.connect(lambda u: (self._new_pics.add(u), self._pics_t.isActive() or self._pics_t.start()))
        self.live.video.msg.setText(self.player.error or "اختر قناة من القائمة")

        self._tick = QTimer(self, interval=500, timeout=self._on_tick)
        self._tick.start()
        self._hide_timer = QTimer(self, singleShot=True, interval=3000, timeout=self._autohide)
        self._num_timer = QTimer(self, singleShot=True, interval=1400, timeout=self._jump_number)
        # zapping: the first press plays at once; quick repeats only move the selection and the channel
        # opens when the presses stop, so ten presses don't open ten connections to the provider
        self._step_target = None
        self._step_timer = QTimer(self, singleShot=True, interval=350, timeout=self._step_fire)
        self._sleep_timer = QTimer(self, singleShot=True, timeout=self._sleep_now)
        self._remind_timer = QTimer(self, interval=1000, timeout=self._check_reminders)
        self.fixtures, self._fx_bus, self._fx_full, self._fx_tried = None, None, 0, 0
        self._fx_timer = QTimer(self, interval=20000, timeout=self.refresh_fixtures)
        self._fx_timer.start()
        self._remind_timer.start()
        self._update_t = QTimer(self, interval=6 * 3600 * 1000, timeout=self.check_update)
        self._update_t.start()
        self.account.refresh_accounts()
        self._shortcuts()
        # the app-wide key filter is installed only in full screen (set_theater): a Python filter on
        # every event of the whole app (paints, moves, resizes) cost millions of calls a minute

        if self.settings.get("mode"):
            self.login(self.settings, startup=True)
        else:
            self.root.setCurrentWidget(self.login_page)

    # -------------------------------------------------- helpers
    def _nav_btn(self, key, ic, text, pill=True):
        b = QToolButton()
        b.setObjectName("navbtn")
        b.setText(text)
        if not pill:                        # account: an icon with its name, outside the pill
            b.setIcon(icon(ic, TXT, ON_ACC, 18))
            b.setIconSize(QSize(18, 18))
            b.setToolButtonStyle(Qt.ToolButtonTextBesideIcon)
        b.setCheckable(True)
        b.setCursor(Qt.PointingHandCursor)
        b.clicked.connect(lambda: self.show_section(key))
        self.nav_group.addButton(b)
        self.nav_btns[key] = b
        return b

    def _nav_icon(self, ic, tip):
        b = QPushButton()
        b.setObjectName("navicon")
        b.setIcon(icon(ic, TXT, size=19))
        b.setIconSize(QSize(19, 19))
        b.setFixedSize(px(38), px(38))
        b.setToolTip(tip)
        b.setAccessibleName(tip)
        b.setCursor(Qt.PointingHandCursor)
        return b

    def save(self):
        self.settings["favorites"] = list(self.favs)
        self.settings["recent"] = self.recent[:40]
        while len(self.positions) > 300:
            self.positions.popitem(last=False)
        self.settings["positions"] = {k: list(v) for k, v in self.positions.items()}
        if len(self.quality) > 5000:
            self.quality = dict(list(self.quality.items())[-4000:])
        self.settings["quality"] = self.quality
        self.settings["variant_choice"] = self.variant_choice
        try:
            core.save_settings(self.settings)
        except OSError:
            pass

    def client_kind(self):
        return self.client.kind if self.client else None

    def epg_now(self, it):
        now = time.time()
        for e in self.epg.get(it.key) or ():
            if e["start"] <= now < e["stop"]:
                return e
        if self.guide or self.sport_guide:   # the full guide, or the sports channels' schedules
            for eid in self._epg_ids(it):
                for st, sp, title in self.guide.get(eid) or self.sport_guide.get(eid, ()):
                    if st <= now < sp:
                        return {"title": title, "start": st, "stop": sp, "desc": ""}
                    if st > now:
                        break
        return None

    def _shortcuts(self):
        def sc(keys, fn):
            for k in keys:
                QShortcut(QKeySequence(k), self, activated=fn)
        sc(["F11", "F"], self.toggle_theater)
        sc(["Esc"], self.escape)
        sc(["PgUp"], lambda: self.step(-1))
        sc(["PgDown"], lambda: self.step(1))
        sc(["Backspace"], self.previous_channel)
        sc(["M"], self.toggle_mute)
        sc(["L"], lambda: self.live.toggle_lists())
        sc(["R"], self.toggle_record)
        sc(["N"], self.next_episode)
        sc(["Ctrl+F"], self.focus_search)
        sc(["Ctrl+K"], self.open_switcher)
        for d in "0123456789":
            sc([d], lambda d=d: self._type_number(d))

    def eventFilter(self, obj, ev):
        # In full screen the arrows and space control the player instead of the lists.
        if self.theater and ev.type() == QEvent.KeyPress and self.isActiveWindow():
            k = ev.key()
            live = self.current is not None and self.current.kind == "live"
            if k in (Qt.Key_Up, Qt.Key_Down) and live:
                self.step(-1 if k == Qt.Key_Up else 1)
                return True
            if k in (Qt.Key_Left, Qt.Key_Right) and self.current and not live:
                self.player.seek(self.player.time() + (10000 if k == Qt.Key_Right else -10000))
                self._show_controls()
                return True
            if k == Qt.Key_Space:
                self.toggle_pause()
                return True
        return super().eventFilter(obj, ev)

    # -------------------------------------------------- account
    def login(self, acc, startup=False):
        x = acc.get("xtream") or {}
        core.provider_host = core.host_of(x.get("server") or acc.get("m3u") or "")
        core.keep_private(core.provider_host, x.get("username"), x.get("password"))
        if acc["mode"] == "xtream":
            client = core.XtreamClient(x["server"], x["username"], x["password"],
                                       self.settings.get("live_format", "ts"))
        else:
            client = core.M3UClient(acc["m3u"])
        if startup:
            self.root.setCurrentWidget(self.shell)
            self.show_section(self.start_page(), load=False)
            self.live.set_loading("جاري الاتصال بالسيرفر…")
            if client.kind == "xtream":            # the saved channels are read while the server answers
                path, got = self._acct_path("list-live", client), []

                def read():
                    with core._NoGC():
                        got.append(core.load_list(path, "live", client))
                th = threading.Thread(target=read, daemon=True)
                th.start()
                self._early = path, lambda: (th.join(), got.pop() if got else None)[1]
        else:
            self.login_page.set_busy(True)
        self._login_gen += 1
        gen = self._login_gen                      # only the last account asked for counts, whichever answers first
        run_async(client.auth, lambda info, err: self._logged_in(acc, client, info, err) if gen == self._login_gen else None)

    def _logged_in(self, acc, client, info, err):
        if err:
            text = core.human_error(err)
            core.log_problem("الاتصال", text)
            self.login_page.set_busy(False, text if "منتهي" in text else f"تعذر الدخول: {text}")
            self.root.setCurrentWidget(self.login_page)
            return
        self.login_page.set_busy(False)
        self.settings.update({k: v for k, v in acc.items() if k in ("mode", "xtream", "m3u")})
        self.save()
        edited, self.login_page.editing = self.login_page.editing, None
        if edited:                                # «تعديل البيانات»: the new details take the old ones' place
            self.settings["accounts"] = [a for a in self.settings.get("accounts", []) if account_key(a) != account_key(edited)]
        self.client = client
        self.account_info = info or {}
        self._list_gen.clear()
        self.loading.clear()                 # what the account before was still loading is dropped when it comes
        self._sport_gen += 1
        self.sport_loading = self.guide_loading = False
        self.data.clear()
        self.load_errors.clear()
        self.progs.reset()
        self.epg.clear()
        self.guide, self.guide_map, self.guide_index, self.guide_at, self.guide_error = {}, {}, {}, 0, ""
        self.guide_games = {}
        self.sport_guide, self.sport_games, self.sport_map = {}, {}, {}
        self.sport_at, self.sport_progress = 0, (0, 0)
        saved = {k: v for k, v in acc.items() if k in ("mode", "xtream", "m3u")}
        saved["name"] = account_name(saved)
        saved["exp"] = core.num((self.account_info.get("user_info") or {}).get("exp_date"))
        saved["seen"] = int(time.time())
        accs = [a for a in self.settings.get("accounts", []) if account_key(a) != account_key(saved)]
        self.settings["accounts"] = [saved] + accs
        self.save()
        self.account.refresh(self.account_info)
        self.account.refresh_accounts()
        self.multi.stop_all()
        self.root.setCurrentWidget(self.shell)
        self.show_section(self.start_page())
        if "live" not in self.data:
            self.load_section("live")

    def start_page(self):
        k = self.settings.get("start_page", "home")
        return k if k in ("home", "live", "follow") else "home"

    def edit_account(self, acc):
        self.logout()
        self.login_page.edit(acc)

    def logout(self):
        self._login_gen += 1
        self.login_page.editing = None
        self.stop_playback()
        self.multi.stop_all()
        self.client = None
        self.data.clear()
        for p in (self.live, self.vod, self.series):
            p.items = None
        self.login_page.refresh_saved()
        self.login_page.set_busy(False)
        self.root.setCurrentWidget(self.login_page)

    def switch_account(self, acc):
        self.stop_playback()
        self.multi.stop_all()
        for p in (self.live, self.vod, self.series):
            p.items = None
        self.data.clear()
        self.login(acc, startup=True)

    def forget_account(self, acc):
        self.settings["accounts"] = [a for a in self.settings.get("accounts", []) if account_key(a) != account_key(acc)]
        self.save()
        self.account.refresh_accounts()
        self.login_page.refresh_saved()

    def reload_all(self):
        """The channels again, and the film lists that are in use (the others load when they are opened)."""
        if not self.client:
            return
        if self.client.kind == "m3u":
            self.client._items = None
        kinds = ["live"] + [k for k in ("vod", "series") if k in self.data or self._page(k).isVisible()]
        self.data.clear()
        self.epg.clear()
        self.progs.reset()
        for k in kinds:
            self.loading.discard(k)
            self.load_section(k, fresh=True)
        client = self.client
        run_async(client.auth, lambda info, err: self.account.refresh(info) if not err and client is self.client else None)

    def _arrange_args(self, kind):
        """What core.arrange needs, copied: it runs in another thread."""
        s = self.settings
        opts = (s.get("merge", True), s.get("merge_cats", True), s.get("sports_first", False))
        return opts, dict(self.quality), set(self.favs), set(self.favs) | set(self.positions)

    LIST_TTL = 12 * 3600         # a saved list older than this is still shown at once, and a new one fetched behind it

    def load_section(self, kind, fresh=False, behind=False):
        """`fresh`: from the provider, not the copy on disk. `behind`: while the saved one is on show."""
        if not self.client or kind in self.loading:
            return
        if not behind:
            self.loading.add(kind)
            self.load_errors.pop(kind, None)
            self._page(kind).set_loading("جاري تحميل القائمة…")
        client, args = self.client, self._arrange_args(kind)
        path = self._acct_path(f"list-{kind}") if client.kind == "xtream" else None
        gen = self._list_gen[kind] = self._list_gen.get(kind, 0) + 1

        early, self._early = self._early, None
        early = early[1] if early and kind == "live" and early[0] == path and not fresh else None

        def work():
            (order, items), arr, at, saved = core.load_section(client, kind, path, fresh, args, early)
            if path and not saved and items:
                threading.Thread(target=core.save_list, args=(path, kind, order, items, (client.username, client.password)),
                                 daemon=True).start()
            return (order, items), arr, at
        run_async(work, lambda res, err: self._section_loaded(client, kind, res, err, gen, behind))

    def _page(self, kind):
        return {"live": self.live, "vod": self.vod, "series": self.series}[kind]

    def _section_loaded(self, client, kind, res, err, gen, behind):
        if client is not self.client or gen != self._list_gen.get(kind):
            return
        if behind and err:                          # the saved list stays
            return
        self.loading.discard(kind)
        page = self._page(kind)
        if err:
            self.load_errors[kind] = core.human_error(err)
            core.log_problem("تحميل القوائم", f"{kind}: {self.load_errors[kind]}")
            self._list_changed(kind)
            page.set_loading(f"تعذر تحميل القائمة\n{core.human_error(err)}")
            page.empty.show_retry(lambda k=kind: self.load_section(k))
            return
        self.data[kind], arr, at = res
        self.settings["lists_at"] = int(at)
        if time.time() - at > self.LIST_TTL:
            QTimer.singleShot(4000, lambda: self.load_section(kind, fresh=True, behind=True)
                              if client is self.client and gen == self._list_gen.get(kind) else None)
        settle_gc()
        if kind == "live":
            self._live_gen += 1
            self._show_live(arr, behind)
            if arr.opts != self._arrange_args("live")[0]:      # a choice changed while it was loading
                self.rebuild_live()
            # «تابِع» with "remind me of every airing": refresh the guide twice a day in the background
            if any(f.get("all") for f in self.settings.get("follows") or ()) and \
                    time.time() - float(self.settings.get("guide_at") or 0) > 12 * 3600:
                self.refresh_guide()
            else:
                # «تابِع» is ready when you open it: today's matches without asking
                QTimer.singleShot(0 if self.pages.currentWidget() in (self.follow, self.home) else 6000,
                                  lambda c=client: c is self.client and self.refresh_sports())
        else:
            for it in (self.detail.item, self.current):        # starred or half watched while the list was loading
                if it is not None and it.kind == kind:
                    arr.index.setdefault(it.key, it)
            page.set_data(arr.order, arr.items, arr.cat_map, arr, behind)
            self._keep_films(kind)
        self._list_changed(kind)

    def _list_changed(self, kind):
        """Pages made of several lists: fill them in as each one arrives."""
        cur = self.pages.currentWidget()
        if cur is self.home:
            self.home.refresh()
        elif cur is self.fav:
            self.fav.refresh()
        elif cur is self.progs and kind == "live":
            self.progs.fill()

    # -------------------------------------------------- favourites in your order
    def live_index(self):
        return self.live.index if self.live.items is not None else {}

    def _acct(self):
        return hashlib.sha256(account_key(self.settings).encode()).hexdigest()[:16] if self.settings.get("mode") else ""

    def _keep_films(self, kind):
        """A small record of each starred film, so the favourites show without loading the library."""
        recs = self.settings.setdefault("fav_films", {})
        acct, changed = self._acct(), False
        for k, i in self._page(kind).index.items():
            if k in self.favs and k not in recs:
                recs[k] = dict(core.fav_record(i), acct=acct)
                changed = True
        if changed:
            self.save()

    def fav_list(self, kind):
        if kind == "live":
            idx = self.live_index()
            return [idx[k] for k in self.favs if k in idx]
        if kind in self.data:
            idx = self._page(kind).index
            return [idx[k] for k in self.favs if k in idx]
        if self.client_kind() != "xtream":
            return []
        recs, acct = self.settings.get("fav_films") or {}, self._acct()
        out = [self.client.film(recs[k]) for k in self.favs if k in recs and recs[k].get("kind") == kind and recs[k].get("acct") == acct]
        return [i for i in out if i is not None]

    def reorder_favs(self, keys):
        """These favourites in this order; the others keep their places."""
        want, mine = iter(keys), set(keys)
        self.favs = Favs(next(want) if k in mine else k for k in self.favs)
        self.save()
        self.live.refresh_cats()
        if self.live.current_special() == "FAV":
            self.live.apply_filter()

    # -------------------------------------------------- quality / channel copies
    def rebuild_live(self):
        """Arrange the channels again after a choice in the settings (the work is done in the background)."""
        if "live" not in self.data:
            return
        order, items = self.data["live"]
        self._live_gen += 1
        if self._arranging:                    # one at a time: this choice is looked at when it ends
            return
        self._arranging = True
        gen, args = self._live_gen, self._arrange_args("live")

        def done(arr, err):
            self._arranging = False
            if gen != self._live_gen:
                self.rebuild_live()
            elif arr is not None:
                self._show_live(arr)
        run_async(lambda: core.arrange("live", order, items, *args), done)

    def _show_live(self, arr, keep=False):
        for k in arr.new_favs:
            self.favs.add(k)
        self.group_of, self.sports, self.with_epg = arr.group_of, arr.sports, arr.epg
        self.live.set_data(arr.order, arr.items, arr.cat_map, arr, keep)

    def apply_live_format(self):
        if isinstance(self.client, core.XtreamClient):
            self.client.live_ext = self.settings.get("live_format", "ts")
            self.stop_playback()
            self.loading.clear()
            self.client = core.XtreamClient(self.client.server, self.client.username, self.client.password, self.settings.get("live_format", "ts"))
            self.data.pop("live", None)
            self.load_section("live")

    def resolve(self, item, skip=()):
        """The stream to actually play for a channel (best copy, or the one the user picked)."""
        vs = item.extra.get("variants")
        if not vs:
            return item
        choice = self.variant_choice.get(item.key)
        if choice and choice not in skip:
            for v in vs:
                if v.key == choice:
                    return v
        for v in core.sort_variants(vs, self.quality):
            if v.key not in skip:
                return v
        return vs[0]

    def play_opts(self):
        opts = []
        return opts

    def quality_pills(self, it):
        """(text, fg, bg) badges for the channel list."""
        out = []
        vs = it.extra.get("variants") or [it]
        best = core.sort_variants(vs, self.quality)[0] if len(vs) > 1 else it
        real, fps = core.measured_q(self.quality.get(best.key))
        claimed = core.claimed_of(best)
        if real:
            bad = claimed and real < claimed * 0.8
            out.append((qtag(real, fps), GOLD if bad else BLUE, "#2e2512" if bad else "#15232f"))
        elif claimed:
            out.append((core.quality_label(claimed), MUTED, SURF2))
        if len(vs) > 1:
            out.append((f"×{len(vs)}", MUTED, SURF2))
        return out

    def stability(self):
        n = len([t for t in getattr(self, "buf_events", []) if time.time() - t < 120])
        return ("ممتاز", BLUE) if n == 0 else ("متوسط", GOLD) if n <= 2 else ("ضعيف", RED)

    def build_quality_menu(self, menu):
        menu.clear()
        it = self.current
        if it is None or it.kind != "live":
            menu.addAction("لا يوجد بث مباشر").setEnabled(False)
            return
        menu_header(menu, "معلومات البث")
        q = getattr(self, "last_q", None)
        claimed = core.claimed_of(self.variant) if self.variant is not None else 0
        rows = [("الجودة المعلنة", core.quality_label(claimed) or core.variant_label(self.variant) or "غير مذكورة")]
        if q:
            rows += [("الجودة الفعلية", f"{q['h']}p" + ("   ⚠ أقل من المعلن" if q["bad"] else "   ✓")),
                     ("الدقة", f"{q['w']}×{q['h']}")]
            if q["out_fps"]:
                src = q["src_fps"]
                note = f"   (البث {src:.0f} متداخل، مفكوك لـ {q['fps']:.0f})" if src and q["fps"] >= src * 1.8 else ""
                rows.append(("معدل الإطارات", f"{q['fps']:.0f} FPS{note}"))
                rows.append(("فريمات ضايعة", f"{q['drop'] * 100:.1f}%" +
                             ("   ⚠ الجهاز ما يلحق" if q["drop"] > 0.05 else "   ✓")))
            elif q["fps"]:
                rows.append(("معدل الإطارات", f"{q['fps']:.0f} FPS"))
            if q["kbps"]:
                rows.append(("معدل البث", f"{q['kbps'] / 1000:.1f} Mbps"))
            rows.append(("استقرار البث", self.stability()[0]))
        else:
            rows.append(("الجودة الفعلية", "جاري القياس…"))
        for k, v in rows:
            menu.addAction(f"{k}:   {v}").setEnabled(False)
        vs = it.extra.get("variants", [])
        if len(vs) < 2:
            return
        menu_header(menu, f"نسخ القناة ({len(vs)})")
        grp = QActionGroup(menu)
        choice = self.variant_choice.get(it.key)
        best = core.sort_variants(vs, self.quality)[0]
        a = QAction("تلقائي — شغّل أفضل نسخة متاحة", menu, checkable=True)
        a.setChecked(not choice)
        a.triggered.connect(lambda: self.choose_variant(None))
        grp.addAction(a)
        menu.addAction(a)
        if q and q["bad"] and self.variant is not None and best.key != self.variant.key:
            menu.addAction(f"↑  جرّب النسخة الأفضل الآن ({core.variant_label(best) or best.name})",
                           lambda k=best.key: self.choose_variant(k))
        ordered = core.sort_variants(vs, self.quality)
        # keep the menu inside small screens: the first copies inline, the rest in a sub-menu
        scr = (self.screen() or QApplication.primaryScreen()).availableGeometry().height()
        room = max(3, (scr - menu.fontMetrics().height() * 2 * (len(rows) + 4)) // (menu.fontMetrics().height() * 2) - 1)
        target = menu
        for i, v in enumerate(ordered):
            if i == room and len(ordered) > room + 1:
                target = menu.addMenu(f"نسخ أخرى ({len(ordered) - room})")
            claimed = core.claimed_of(v)
            real, rfps = core.measured_q(self.quality.get(v.key))
            tag = core.variant_label(v)
            nm = core.clean_name(v.name)
            nm = nm if len(nm) <= 40 else nm[:39] + "…"
            txt = f"\u200f{tag or core.quality_label(claimed) or 'نسخة'}   ·   {iso(nm)}"
            if real:
                txt += f"   —   الحقيقي {qtag(real, rfps)}" + ("  ⚠" if claimed and real < claimed * 0.8 else "  ✓")
            if self.variant is not None and v.key == self.variant.key:
                txt += "   ●  يشتغل الآن"
            act = QAction(txt, menu, checkable=True)
            act.setChecked(choice == v.key)
            act.triggered.connect(lambda _=False, k=v.key: self.choose_variant(k))
            grp.addAction(act)
            target.addAction(act)

    def choose_variant(self, key):
        if not self.current:
            return
        if key:
            self.variant_choice[self.current.key] = key
        else:
            self.variant_choice.pop(self.current.key, None)
        self.save()
        self.play(self.current, record=False, record_to=self.recording)

    def _measure(self):
        if not (self.current and self.current.kind == "live" and self.variant and self.player.ok):
            return
        if not self.player.playing():
            return
        q = self.player.video_info()
        if not q["h"]:
            return
        claimed = core.claimed_of(self.variant)
        bad = bool(claimed and q["h"] < claimed * 0.8)
        self.last_q = dict(q, claimed=claimed, bad=bad)
        fps = int(q["fps"]) if q["out_fps"] else 0          # only once the frame window is filled
        tag = qtag(q["h"], fps)
        rate = f" · {q['kbps'] / 1000:.1f} Mb" if q["kbps"] else ""
        fps_txt = f" · {fps} فريم" if fps else ""
        drops = (f"\n⚠ الجهاز يتخطى {q['drop'] * 100:.0f}% من الفريمات عشان يلحق — "
                 "سكّر البرامج الثقيلة، أو خفف الجودة") if q["drop"] > 0.05 else ""
        if bad:
            self.live.controls.set_quality(tag, f"{tag} · أقل من المعلن", "bad",
                                           f"مكتوب {core.quality_label(claimed)} والبث الحقيقي {q['h']}p{drops}")
        else:
            self.live.controls.set_quality(tag, f"{q['h']}p{fps_txt}{rate}", "ok", f"الجودة الحقيقية للبث{drops}")
        self._q_seen += 1
        # remember per copy: height once stable (~2 s), frame rate once its window is full
        if self._q_seen in (4, 14):
            old = core.measured_q(self.quality.get(self.variant.key))
            new = (q["h"], fps or old[1])
            if new != old:
                self.quality[self.variant.key] = list(new)
                self.save()
                self.live.view.viewport().update()

    # -------------------------------------------------- navigation
    def show_section(self, key, load=True):
        if self.theater:
            self.toggle_theater()
        page = {"live": self.live, "vod": self.vod, "series": self.series, "account": self.account,
                "multi": self.multi, "follow": self.follow, "home": self.home, "fav": self.fav, "guide": self.progs}[key]
        cur_page = self.pages.currentWidget()
        if page is not cur_page:
            self.images.drop_queue()
        leaving_live = cur_page is self.live and page is not self.live
        if cur_page is self.multi and page is not self.multi:
            self.multi.leave()
        self.pages.setCurrentWidget(page)
        self.nav_btns["home" if key in ("fav", "guide") else key].setChecked(True)      # opened from the home page
        if leaving_live and self.current and self.current.kind == "live":
            if self.recording:
                self.stop_record()
            self.player.stop()   # no sound (and no connection) from a hidden preview
            self.paused_live = self.current
        if page is self.multi and cur_page is not self.multi:
            if "live" not in self.data:
                self.load_section("live")
            self.multi.enter()
        if page is self.live and self.paused_live is not None and self.current is self.paused_live:
            self.paused_live = None
            self.play(self.current, record=False)
        if load and key in ("live", "vod", "series") and key not in self.data:
            self.load_section(key)
        if page is self.follow:
            if "live" not in self.data:
                self.load_section("live")
            self.follow.enter()
        elif page in (self.home, self.fav, self.progs):
            page.enter()
        elif page is self.account:
            self.account.enter()

    def open_detail(self, item):
        self.back_page = self.pages.currentWidget()
        self.images.drop_queue()
        self.detail.open(item)
        self.pages.setCurrentWidget(self.detail)

    def go_back(self):
        if self.pages.currentWidget() is self.detail:
            self.pages.setCurrentWidget(self.back_page or self.vod)
            if self.back_page in (self.home, self.fav):
                self.back_page.refresh()

    def escape(self):
        if self.pages.currentWidget() is self.multi and self.multi.expanded is not None:
            self.multi.toggle_expand(self.multi.expanded)
        elif self.theater:
            self.toggle_theater()
        elif self.pages.currentWidget() is self.detail:
            self.go_back()
        elif self.pages.currentWidget() is self.fav and self.fav.mode:
            self.fav.set_mode("")
        elif self.pages.currentWidget() in (self.fav, self.progs):
            self.show_section("home")
        elif isinstance(self.focusWidget(), QLineEdit):
            self.focusWidget().clear()

    # -------------------------------------------------- «تابِع»: full guide, follows, reminders
    @staticmethod
    def _epg_ids(it):
        ids = [it.extra.get("epg")] + [v.extra.get("epg") for v in it.extra.get("variants") or ()]
        return [i for i in dict.fromkeys(ids) if i]

    SPORT_MAX = 600              # sports channel schedules asked for, at most (one request each)
    SPORT_TTL = 3600             # kept on disk this long

    def _acct_path(self, name, client=None):
        client = client or self.client
        acct = hashlib.sha256(f"{getattr(client, 'server', '')}|{getattr(client, 'username', '')}".encode()).hexdigest()[:16]
        return os.path.join(core.app_dir("cache"), f"{name}-{acct}.bin")

    def refresh_sports(self, force=False):
        """Today's and tomorrow's matches, fast: the schedule of each sports channel (one small
        request per channel, six at a time, favourites and Arabic channels first)."""
        if self.client_kind() != "xtream" or self.sport_loading or self.live.items is None:
            return
        if self.sport_guide and not force and time.time() - self.sport_at < self.SPORT_TTL:
            return
        client, path, items = self.client, self._acct_path("sports2"), self.sports
        favs, recent = set(self.favs), set(self.recent[:40])
        self._sport_gen += 1
        gen = self._sport_gen
        mine = lambda: gen == self._sport_gen  # noqa: E731 - still the account and the request we work for
        self.sport_loading, self.sport_progress = True, (0, 0)
        self.follow.set_status()
        bus = _Batches()
        self._sport_bus = bus
        bus.batch.connect(lambda b: self._sports_batch(b) if mine() else None, Qt.QueuedConnection)
        bus.done.connect(lambda at: self._sports_done(at) if mine() else None, Qt.QueuedConnection)

        def choose():
            picks, smap = [], {}
            for it in items:
                arabic = None
                for v in it.extra.get("variants") or [it]:
                    eid = v.extra.get("epg")
                    if eid and eid not in smap:
                        smap[eid] = it
                        if arabic is None:
                            arabic = bool(re.search(r"[\u0600-\u06FF]|\b(?:AR|SA|KSA|ARAB)\b", f"{it.cat} {it.name}", re.I))
                        rank = 0 if it.key in favs else 1 if it.key in recent else 2 if arabic else 3
                        picks.append((rank, it.num or 0, eid, v))
            picks.sort(key=lambda p: (p[0], p[1]))
            return picks[:self.SPORT_MAX], smap

        had = [0, 0]                       # channels that told (more than four came back, or the day had more); those cut
        had_lock = threading.Lock()

        def one(eid, v):
            # many providers answer the short schedule with what is on and next only, whatever was asked:
            # then the channel's whole day. Once every channel turns out so, the short one is not asked for.
            with had_lock:
                capped = had[1] >= 5 and had[0] == had[1]
            lst = []
            if not capped:
                try:
                    lst = client.short_epg(v, limit=48)
                except Exception:  # noqa: BLE001 - one channel failing is not the table failing
                    pass
            cut = False
            if len(lst) <= 4:
                try:
                    now = time.time()
                    full = [e for e in client.epg_table(v) if e["stop"] > now and e["start"] < now + 3 * 86400]
                    if len(full) > len(lst):
                        lst, cut = full, True
                except Exception:  # noqa: BLE001
                    pass
            if cut or len(lst) > 4:
                with had_lock:
                    had[0] += 1
                    had[1] += cut
            out = []
            for e in lst:
                t = core.match_in_desc(e["title"], e.get("desc") or "") or e["title"]
                out.append((e["start"], e["stop"], t))
            out.sort()
            return eid, out

        def parts(guide, known={}):
            """The titles of these schedules that read as matches."""
            out = {}
            for lst in guide.values():
                for _a, _b, t in lst:
                    if t not in known:
                        m = known[t] = out[t] = core.match_parts(t)
                        if m:                         # remembered: the window only finds the answers
                            leagues.league_of(m[0], m[1], m[2], t)
                            core.team_key(m[0]); core.team_key(m[1])
            return out

        def work():
            from concurrent.futures import ThreadPoolExecutor, as_completed
            picks, smap = choose()
            hit = None if force else core.load_guide(path)
            if hit and time.time() - float(hit[1].get("at") or 0) < self.SPORT_TTL:
                g = {eid: list(p) for eid, p in hit[0].items()}
                bus.batch.emit({"map": smap, "guide": g, "games": parts(g, {}), "n": 0, "of": 0})
                bus.done.emit(float(hit[1]["at"]))
                return
            bus.batch.emit({"map": smap, "guide": {}, "games": {}, "n": 0, "of": len(picks)})
            allg, part, n, last, known = {}, {}, 0, time.monotonic(), {}

            def send():
                bus.batch.emit({"guide": part, "games": parts(part, known), "n": n})
            with ThreadPoolExecutor(max_workers=6) as ex:
                futs = [ex.submit(lambda e=eid, c=v: one(e, c) if mine() else (e, [])) for _r, _n, eid, v in picks]
                for f in as_completed(futs):
                    eid, out = f.result()
                    n += 1
                    if out:
                        allg[eid] = part[eid] = out
                    if time.monotonic() - last > 1.0:
                        send()
                        part, n, last = {}, 0, time.monotonic()
            if not mine():
                return
            send()
            at = time.time()
            if allg:
                self._keep_sports(path, allg, at)
            bus.done.emit(at)

        def run():
            try:
                work()
            except RuntimeError:               # the window closed meanwhile
                pass
            except Exception as e:  # noqa: BLE001
                core.log_problem("المباريات", f"{type(e).__name__}: {e}")
                bus.done.emit(time.time())
        threading.Thread(target=run, daemon=True).start()

    def _sports_batch(self, b):
        if "map" in b:                          # the first one: a new table
            self.sport_map, self.sport_guide, self.sport_games = b["map"], {}, {}
            self.sport_progress = (0, b["of"])
        d, t = self.sport_progress
        self.sport_progress = (d + b["n"], t)
        self.sport_guide.update(b["guide"])
        self.sport_games.update(b["games"])
        self._games_cache = (None,)
        self._sports_changed(False)

    def _sports_changed(self, final):
        if self.pages.currentWidget() is self.follow:
            self.follow.games_changed(final=final)
        elif self.pages.currentWidget() is self.home:
            self.home.later()
        else:
            self.follow.set_status()

    @staticmethod
    def _keep_sports(path, allg, at):
        tlist, idx, packed = [], {}, {}
        from array import array
        for eid, lst in allg.items():
            ti = array("I")
            for _a, _b, t in lst:
                n = idx.get(t)
                if n is None:
                    n = idx[t] = len(tlist)
                    tlist.append(t)
                ti.append(n)
            packed[eid] = core.Progs(array("q", (e[0] for e in lst)), array("q", (e[1] for e in lst)), ti, tlist)
        try:
            core.save_guide(path, packed, {"at": at})
        except OSError:
            pass

    def _sports_done(self, at):
        self.sport_loading, self.sport_at = False, at
        settle_gc()
        self._games_cache = (None,)
        self._sports_changed(True)

    def refresh_guide(self, force=False):
        if self.client_kind() != "xtream" or self.guide_loading:
            return
        if self.live.items is None:
            return                                   # comes back here once the channels are loaded
        if self.guide and not force and time.time() - self.guide_at < 6 * 3600:
            return
        gmap = {}
        for it in self.live.items:
            for eid in self._epg_ids(it):
                gmap.setdefault(eid, it)
        if not gmap:
            self.guide_error = "المزوّد ما ربط قنواته بدليل برامج"
            self.follow.set_status()
            return
        self.guide_loading, self.guide_error = True, ""
        self.follow.set_status()
        client = self.client
        sport = {eid for eid, it in gmap.items() if core.is_sport(it.cat, it.name)}
        # the parsed guide is kept on disk for 6 hours: opening the app again does not download it again
        acct = hashlib.sha256(f"{getattr(client, 'server', '')}|{getattr(client, 'username', '')}".encode()).hexdigest()[:16]
        path = os.path.join(core.app_dir("cache"), f"guide-{acct}.bin")
        def work():
            g, at = None, 0
            if not force:
                hit = core.load_guide(path)
                if hit and time.time() - float(hit[1].get("at") or 0) < 6 * 3600:
                    g, at = hit[0], float(hit[1]["at"])
            if g is None:
                # read in a separate process: a Python thread chewing through hundreds of MB of XML
                # competes with the window for the interpreter and everything stutters meanwhile
                import multiprocessing
                ctx = multiprocessing.get_context("spawn")
                err_path = path + ".err"
                try:
                    os.remove(err_path)
                except OSError:
                    pass
                proc = ctx.Process(target=core.guide_to_file, daemon=True,
                                   args=(client.guide_url(), sorted(gmap), sorted(sport), path))
                proc.start()
                proc.join(20 * 60)
                if proc.is_alive():
                    proc.terminate()
                    raise core.TooLarge("تحميل دليل البرامج أخذ وقت طويل جداً")
                if os.path.exists(err_path):
                    with open(err_path, encoding="utf-8") as f:
                        raise ValueError(f.read()[:300] or "تعذّر تحميل دليل البرامج")
                hit = core.load_guide(path)
                if not hit:
                    raise ValueError("تعذّر قراءة دليل البرامج")
                g, at = hit[0], float(hit[1].get("at") or time.time())
            idx = core.guide_index(g)
            return g, idx, core.match_index(idx), at
        run_async(work, lambda res, err: self._guide_loaded(client, gmap, res, err))

    def _guide_loaded(self, client, gmap, res, err):
        if client is not self.client:
            return
        self.guide_loading = False
        if err:
            self.guide_error = core.human_error(err)
        else:
            self.guide, self.guide_index, self.guide_games, at = res
            self.guide_map, self.guide_at = gmap, at
            settle_gc()
            self.settings["guide_at"] = self.guide_at
            for f in self.settings.get("follows") or ():
                if f.get("all"):
                    self._remind_all(f["q"], save=False)
            self.save_reminders()
            self.live.view.viewport().update()
            self.live.shelf.view.viewport().update()
        if self.pages.currentWidget() is self.follow:
            self.follow.show_results()
        self.follow.refresh_follows()

    def guide_hits(self, terms):
        out = []
        now = time.time()
        for eid, e in core.guide_matches(self.guide, terms, index=self.guide_index):
            it = self.guide_map.get(eid)
            if it is None:
                continue
            m = core.match_parts(e[2]) if self.fixtures else None
            if m:                                   # a match: at its real time, or marked as a repeat
                found = self.fixtures.find(m[0], m[1], e[2])
                x = fixtures.airing(found, e[0])
                if x:
                    f = x[0]
                    if fixtures.is_over(f, self.fixtures.asked, now):
                        continue
                    e = (f["start"], max(e[1], f["start"] + 7200), e[2], "real")
                elif found or fixtures.surely_repeat(m[0], m[1]):
                    e = (*e[:3], "repeat")
            out.append((it, e, eid))
        if self.fixtures:
            out.sort(key=lambda h: h[1][0])
        # the same programme on several copies of one channel shows once
        seen, uniq = set(), []
        for it, e, eid in out:
            k = (it.key, e[0])
            if k not in seen:
                seen.add(k)
                uniq.append((it, e, eid))
        return uniq

    MATCH_LEN = 150 * 60         # a football match is over two and a half hours after kick-off

    def todays_games(self, days=2):
        """Matches from now to the end of tomorrow: one entry per match, however many of your
        channels carry it; finished ones left out.
        [{id, a, b, comp, league, start, stop, live, real, fx, turned, rows: [(item, e, epg id)]}]
        real: True, the time is the real kick-off (fx: its fixture); False, only the guide has it; None, no
        table of real times to ask."""
        if not self.guide_games and not self.sport_games:
            return []
        now = time.time()
        table = self.fixtures
        ck = (id(self.guide_games), len(self.sport_guide), days, int(now // 60), id(table))
        if getattr(self, "_games_cache", (None,))[0] == ck:
            return self._games_cache[1]
        end = datetime.datetime.combine(datetime.date.today() + datetime.timedelta(days=days),
                                        datetime.time()).timestamp()
        sport = {}
        found, real = [], {}
        self._moved = []

        def sources():
            for eid, lst in self.guide.items():
                yield eid, lst, self.guide_map.get(eid), self.guide_games
            for eid, lst in self.sport_guide.items():
                if eid not in self.guide:
                    yield eid, lst, self.sport_map.get(eid) or self.guide_map.get(eid), self.sport_games

        for eid, lst, it, games in sources():
            if it is None:
                continue
            for e in lst:
                if e[0] >= end:
                    break
                m = games.get(e[2])
                if m is None or e[1] - e[0] > 5 * 3600:
                    continue
                if table:
                    fx = table.find(m[0], m[1], e[2])
                    x = fixtures.airing(fx, e[0])
                    if x:
                        self._real_row(real, x, it, e, eid, m)
                        continue
                    if fx or fixtures.surely_repeat(m[0], m[1]):
                        continue                          # its repeat
                if now >= min(e[1], e[0] + self.MATCH_LEN):   # over (the slot may run on with the studio)
                    continue
                if not m[3]:                               # «A - B» counts only on a sports channel
                    s = sport.get(it.key)
                    if s is None:
                        s = sport[it.key] = core.is_sport(it.cat, it.name)
                    if not s:
                        continue
                found.append((e[0], it, e, eid, m))
        found.sort(key=lambda f: (f[0], f[1].num, f[1].name))
        out, open_, keys = [], {}, {}
        for start, it, e, eid, m in found:
            k = keys.get(m)
            if k is None:
                k = keys[m] = tuple(sorted((core.team_key(m[0]), core.team_key(m[1]))))
            g = open_.get(k)
            if g is None or start - g["start"] > 1800:     # the same pairing hours later is another match
                g = open_[k] = {"a": m[0], "b": m[1], "comp": m[2], "start": start, "stop": e[1], "rows": [],
                                "keys": set(), "title": e[2]}
                out.append(g)
            if it.key not in g["keys"]:
                g["keys"].add(it.key)
                g["rows"].append((it, e, eid))
                g["comp"] = g["comp"] or m[2]
        for g in out:
            g["league"] = leagues.league_of(g["a"], g["b"], g["comp"], g["title"])
            g.update(id=f"{g['a']}|{g['b']}|{g['start']}", live=g["start"] <= now, fx=None, turned=False, real=False if table else None)
        if table:
            for f in table.rows:                          # a big match no guide of yours names: still worth knowing
                if f["league"] != "other" and f["id"] not in real:
                    real[f["id"]] = {"a": f["home"][0], "b": f["away"][0], "comp": "", "rows": [], "keys": set(),
                                     "title": " × ".join((f["home"][0], f["away"][0])), "fx": f, "turned": False}
            for g in real.values():
                f = g["fx"]
                if fixtures.is_over(f, table.asked, now) or not now - 6 * 3600 < f["start"] < end:
                    continue
                g.update(id=f["id"], start=f["start"], stop=f["start"] + 7200, real=True, league=leagues.by_key(f["league"]),
                         live=fixtures.is_live(f, table.asked, now))
                g["rows"].sort(key=lambda r: (r[0].key not in self.favs, not _arabic(r[0]), r[0].num or 0))
                out.append(g)
        out.sort(key=lambda g: (not (g["live"] and g["real"]), g["start"]))
        self._games_cache = (ck, out)
        return out

    def _real_row(self, real, x, it, e, eid, m):
        """One more channel of a match in the table of real times."""
        f, turned = x
        g = real.get(f["id"])
        if g is None:
            g = real[f["id"]] = {"a": m[0], "b": m[1], "comp": m[2], "title": e[2], "fx": f, "turned": turned, "rows": [], "keys": set()}
        elif not re.search(r"[\u0600-\u06FF]", g["a"]) and re.search(r"[\u0600-\u06FF]", m[0]):
            g.update(a=m[0], b=m[1], comp=m[2], turned=turned)          # a channel that writes them in Arabic
        if it.key not in g["keys"]:
            g["keys"].add(it.key)
            g["rows"].append((it, (f["start"], max(e[1], f["start"] + 7200), e[2]), eid))
        if e[0] != f["start"]:
            self._moved.append((f"{eid}|{e[0]}", f"{eid}|{f['start']}", f["start"]))

    def game_channels(self, g):
        """Every channel of yours that carries this match: those the guide names, and the others that share
        their schedule (the same channel in another package)."""
        ids = {eid for _it, _e, eid in g["rows"]}
        out = {it.key: it for it, _e, _eid in g["rows"]}
        items = self.live.items or ()
        if getattr(self, "_by_epg", (None,))[0] is not items:         # looked through once, not at every click
            at = {}
            for it in items:
                for eid in self._epg_ids(it):
                    at.setdefault(eid, []).append(it)
            self._by_epg = items, at
        for eid in ids:
            for it in self._by_epg[1].get(eid, ()):
                out.setdefault(it.key, it)
        return sorted(out.values(), key=lambda i: (i.key not in self.favs, not _arabic(i), -(core.claimed_of(i) or 0), i.num or 0))[:80]

    def refresh_fixtures(self):
        """The table of real times: all of it every ten minutes, the day being played every minute, and only
        while a page that shows matches is open."""
        now = time.time()
        if not self.settings.get("real_times", True) or self._fx_bus is not None or self.client_kind() != "xtream":
            return
        if self.pages.currentWidget() not in (self.follow, self.home) or self.isMinimized() or now - self._fx_tried < 50:
            return
        t = self.fixtures
        days = None
        if t is None or now - self._fx_full > 600:
            days, full = fixtures.days_for(now - 5 * 3600, datetime.datetime.combine(
                datetime.date.today() + datetime.timedelta(days=2), datetime.time()).timestamp()), True
        else:
            busy = t.busy(now)
            if not busy:
                return
            days, full = sorted({d for f in busy for d in fixtures.days_for(f["start"], f["start"])}), False
        self._fx_tried = now
        bus = self._fx_bus = _Batches()

        def got(b):
            self._fx_bus = None
            if not self.settings.get("real_times", True) or b.get("rows") is None:
                return
            self.fixtures = fixtures.Table(b["rows"], b["at"]) if full or self.fixtures is None else self.fixtures.with_new(b["rows"], b["at"])
            if full:
                self._fx_full = b["at"]
            self._games_cache = (None,)
            self.todays_games()
            self._move_reminders()
            if self.pages.currentWidget() is self.follow:
                self.follow.live_changed()
            elif self.pages.currentWidget() is self.home:
                self.home.later()
        bus.batch.connect(got, Qt.QueuedConnection)

        def run():
            try:
                out = {"rows": fixtures.fetch(days), "at": time.time()}
            except Exception as e:  # noqa: BLE001
                core.log_problem("توقيت المباريات", f"{type(e).__name__}: {e}")
                out = {}
            try:
                bus.batch.emit(out)
            except RuntimeError:                   # the window closed meanwhile
                pass
        threading.Thread(target=run, daemon=True).start()

    def _move_reminders(self):
        """Reminders made from the guide's time go to the real kick-off."""
        n = 0
        for old, new, start in getattr(self, "_moved", ()):
            r = self.reminders.pop(old, None)
            if r is not None:
                n += 1
                if not r.get("done"):
                    self.reminders.setdefault(new, dict(r, start=start, stop=max(r["stop"], start + 7200)))
        if n:
            self.save_reminders()

    def find_follow(self, text):
        n = core.search_norm(text)
        return next((f for f in self.settings.get("follows") or () if core.search_norm(f["q"]) == n), None) if n else None

    def add_follow(self, text, alert_all=False):
        f = self.find_follow(text)
        if f is None:
            f = {"q": text, "all": False}
            self.settings.setdefault("follows", []).insert(0, f)
        if alert_all:
            f["all"] = True
            if self.guide:
                self._remind_all(text, save=False)
            else:
                self.refresh_guide()             # every airing needs the full guide; done when it is in
        self.save_reminders()
        self.follow.refresh_follows()
        self.follow.show_results()

    def remove_follow(self, q):
        self.settings["follows"] = [f for f in self.settings.get("follows") or () if f["q"] != q]
        self.save()
        self.follow.refresh_follows()
        self.follow.show_results()

    def _remind_all(self, q, save=True):
        now = time.time()
        for it, e, eid in self.guide_hits(core.follow_terms(q)):
            rid = f"{eid}|{e[0]}"
            if e[0] > now and rid not in self.reminders and e[3:] != ("repeat",):
                self.reminders[rid] = {"ch": it.key, "title": e[2], "start": e[0], "stop": e[1], "auto": False}
        if save:
            self.save_reminders()

    def set_reminder(self, rid, it, e, alert, auto):
        if alert:
            self.reminders[rid] = {"ch": it.key, "title": e[2], "start": e[0], "stop": e[1], "auto": bool(auto)}
        else:
            self.reminders.pop(rid, None)
        self.save_reminders()

    def save_reminders(self):
        now = time.time()
        self.reminders = {k: v for k, v in self.reminders.items() if v.get("stop", 0) > now}
        if len(self.reminders) > 500:                       # a follow on a common word could add thousands
            keep = sorted(self.reminders.items(), key=lambda kv: kv[1]["start"])[:500]
            self.reminders = dict(keep)
        self.settings["reminders"] = self.reminders
        self.save()

    def find_live(self, key):
        return self.live_index().get(key) or self.group_of.get(key)

    def watch(self, it):
        if self.pages.currentWidget() is not self.live:
            self.show_section("live")
        self.play(it)

    def _check_reminders(self):
        if not self.reminders and not (self.moment is not None and self.moment.isVisible()):
            return
        now = time.time()
        due = [(v["start"], k) for k, v in self.reminders.items()
               if not v.get("done") and v["start"] - 300 <= now < v["stop"] and now < v["start"] + 600]
        if self.moment is not None and self.moment.isVisible():
            rem = self.reminders.get(self.moment.rid)
            if rem is not None and now > rem["start"] + 600:
                rem["done"] = True                        # ten minutes in: the card has done its job
            if rem is None or rem.get("done"):          # turned off in «تابِع» meanwhile
                self.moment.hide()
                self.moment.rid = None
            else:
                self.moment.tick()
                self.moment.place()
            if rem and rem.get("auto") and now >= rem["start"]:
                if self.recording is None and self.root.currentWidget() is self.shell:
                    self.moment.watch()                   # «شغّل تلقائياً»: it starts now, go there
                return
            if rem is not None and not rem.get("done"):
                return
        if not due or self.root.currentWidget() is not self.shell or self.isMinimized():
            return
        _, rid = min(due)
        if self.moment is None:
            self.moment = MomentCard(self)
        self.moment.show_for(rid, self.reminders[rid])

    def moveEvent(self, e):
        super().moveEvent(e)
        if self.moment is not None and self.moment.isVisible():
            self.moment.place()

    def resizeEvent(self, e):
        super().resizeEvent(e)
        if self.moment is not None and self.moment.isVisible():
            self.moment.place()

    def changeEvent(self, e):
        super().changeEvent(e)
        if e.type() == QEvent.WindowStateChange and self.isMinimized() and self.moment is not None:
            self.moment.hide()               # comes back on the next check once the window is restored

    def check_update(self, asked=False):
        """Ask whether a newer version is out: shortly after opening and every six hours, or when asked."""
        if self._update_busy or not (asked or self.settings.get("update_check", True)):
            return
        self._update_busy, self.update_state = True, "نبحث…"
        self.account.show_rows()

        def done(info, err):
            self._update_busy = False
            self.update_info = info or (self.update_info if err else None)
            self.update_state = (f"تعذّر البحث: {core.human_error(err)}" if err else
                                 f"نزلت نسخة {iso(info['version'])}" if info else "عندك آخر نسخة")
            self.b_update.setVisible(self.update_info is not None)
            self.account.show_rows()
            if info and (asked or self.settings.get("update_told") != info["version"]):
                self._tell_update(asked)
        run_async(update.check, done)

    def _tell_update(self, asked=False):
        """The notice itself, once for each version, and never over something being watched."""
        info = self.update_info
        if info is None:
            return
        if not asked and (self.theater or self.current is not None or self.isMinimized() or QApplication.activeModalWidget()):
            QTimer.singleShot(60000, lambda: self._tell_update() if self.settings.get("update_told") != info["version"] else None)
            return
        self.settings["update_told"] = info["version"]
        self.save()
        UpdateDialog(self, info).exec()

    def open_switcher(self):
        if self.root.currentWidget() is not self.shell:
            return
        if self.switcher is None:
            self.switcher = Switcher(self)
        self.switcher.open()

    def focus_search(self):
        page = self.pages.currentWidget()
        if isinstance(page, SectionPage):
            page.search.setFocus()
            page.search.selectAll()
        elif page is self.progs:
            page.find.setFocus()
            page.find.selectAll()

    # -------------------------------------------------- playback
    def play(self, item, start_ms=0, record=True, record_to=None, reconnect=False, variant=None):
        if self.current and self.current.kind in ("vod", "episode") and self.current is not item:
            self._save_position()
        if not reconnect:
            self.retries = 0
            self.tried = set()
        self._q_seen = 0
        if item.kind == "live" and not item.extra.get("variants") and item.key in self.group_of:
            item = self.group_of[item.key]      # e.g. typed channel number of one copy -> its group
        if self.recording and not record_to:
            self._recording_saved()
        self.recording = record_to
        if record_to and not reconnect:
            self.rec_started = time.time()
        self.live.controls.rec_tag.setVisible(bool(record_to))
        self.live.controls._fit()
        if item.kind != "episode":
            self.next_episodes = []
        if item.kind == "live" and self.current and self.current.kind == "live" and self.current.key != item.key:
            self.prev_live = self.current
        self.current = item
        self.live.shelf.view.viewport().update()
        self.live.video.msg.setText(self.player.error or "جاري الاتصال…")
        self.live.controls.set_mode(item)
        self.live.controls.set_playing(True)
        self.setWindowTitle(f"{item.name} — {APP_NAME}")
        if item.kind == "live":
            self.live.info.show_item(item)
            if record:
                if item.key in self.recent:
                    self.recent.remove(item.key)
                self.recent.insert(0, item.key)
                self._save_t.start()                 # written a moment later: changing channels is instant
                self.live.refresh_cats()
            self._load_epg(item)
            self.live.view.viewport().update()
        else:
            if self.pages.currentWidget() is not self.live:
                self.vod_return = self.pages.currentWidget()
            self.pages.setCurrentWidget(self.live)
            self.set_theater(True)
        self.variant = variant or (self.resolve(item, self.tried) if item.kind == "live" else item)
        self.last_q = None
        self.buf_events = []
        if item.kind == "live":
            cl = core.quality_label(core.claimed_of(self.variant)) or core.variant_label(self.variant)
            self.live.controls.set_quality(cl or ("الجودة" if item.extra.get("variants") else ""),
                                           tip="الجودة المكتوبة في اسم القناة، تنقاس الحقيقية بعد ثواني")
        self.player.play(self.variant.url, start_ms / 1000, int(self.settings.get("buffer", 1500)), record_to,
                         self.play_opts())
        if self.player.aspect:
            QTimer.singleShot(800, lambda: self.player.set_aspect(self.player.aspect))
        if self.theater:
            self._show_controls()

    # -------------------------------------------------- recording
    def toggle_record(self):
        if self.recording:
            self.stop_record()
        elif self.current and self.current.kind == "live" and self.player.ok:
            path = os.path.join(recordings_dir(),
                                f"{safe_name(self.current.name)}_{datetime.datetime.now():%Y-%m-%d_%H-%M}.ts")
            self.play(self.current, record=False, record_to=path)

    def stop_record(self):
        if self.recording and self.current:
            self.play(self.current, record=False)

    def _recording_saved(self):
        path = self.recording
        self.recording = None
        self.live.controls.rec_tag.hide()
        self.live.controls._fit()
        if path and os.path.exists(path):
            self.live.controls.sub.setText(f"تم حفظ التسجيل: {os.path.basename(path)}")

    # -------------------------------------------------- catch-up & episodes
    def open_schedule(self, channel):
        v = self.variant if channel is self.current and self.variant is not None else self.resolve(channel)
        ScheduleDialog(self, v).exec()

    def play_catchup(self, channel, prog):
        self.resume_live = channel
        self.vod_return = self.live
        src = channel
        if channel.extra.get("variants"):  # a merged group has no stream id of its own
            src = self.variant if channel is self.current and self.variant is not None else self.resolve(channel)
            if not src.extra.get("archive"):
                src = next((v for v in channel.extra["variants"] if v.extra.get("archive")), src)
        self.play(self.client.catchup_item(src, prog))

    def next_episode(self):
        if self.current and self.current.kind == "episode" and self.next_episodes:
            self._save_position()
            self.play(self.next_episodes.pop(0))

    # -------------------------------------------------- player menu (audio / subtitles / picture / speed / sleep)
    def build_player_menu(self, menu):
        menu.clear()
        p = self.player

        def section(title, options, current, setter):
            sub = menu.addMenu(title)
            grp = QActionGroup(sub)
            for value, text in options:
                a = QAction(text, sub, checkable=True)
                a.setChecked(value == current)
                a.triggered.connect(lambda _=False, v=value: setter(v))
                grp.addAction(a)
                sub.addAction(a)
            if not options:
                a = sub.addAction("غير متوفر")
                a.setEnabled(False)
            return sub

        def nice(name):
            return "بدون" if name.lower() in ("disable", "disabled") else name

        audio = [(t, nice(n)) for t, n in p.audio_tracks() if t != -1]
        section(f"الصوت ({len(audio)})" if audio else "الصوت", audio, p.audio_track(), p.set_audio_track)
        subs = [(t, nice(n)) for t, n in p.sub_tracks()]
        section("الترجمة", subs, p.sub_track(), p.set_sub_track)
        section("أبعاد الصورة", Player.ASPECTS, p.aspect, p.set_aspect)
        if self.current and self.current.kind != "live":
            rates = [(r, f"{r:g}x" if r != 1 else "عادي") for r in (0.5, 0.75, 1.0, 1.25, 1.5, 2.0)]
            section("سرعة التشغيل", rates, round(p.rate(), 2), p.set_rate)
        menu.addSeparator()
        left = max(0, int((self.sleep_end - time.time()) / 60)) if self._sleep_timer.isActive() else 0
        sleeps = [(0, "إيقاف")] + [(m, f"بعد {m} دقيقة") for m in (15, 30, 60, 90, 120)]
        section(f"مؤقت النوم (باقي {left} د)" if left else "مؤقت النوم", sleeps,
                None if left else 0, self.set_sleep)
        if self.current and self.current.kind == "episode" and self.next_episodes:
            menu.addSeparator()
            menu.addAction(f"الحلقة التالية: {self.next_episodes[0].name.split('  ')[-1]}   (N)", self.next_episode)

    def set_sleep(self, minutes):
        if minutes:
            self.sleep_end = time.time() + minutes * 60
            self._sleep_timer.start(minutes * 60 * 1000)
        else:
            self._sleep_timer.stop()

    def _sleep_now(self):
        if self.theater:
            self.toggle_theater()
        self.stop_playback()
        self.multi.stop_all()

    def stop_playback(self):
        if self.current and self.current.kind in ("vod", "episode"):
            self._save_position()
        self.player.stop()
        if self.recording:
            self._recording_saved()
        self.current = None
        self.live.controls.set_mode(None)
        self.live.controls.set_playing(False)
        self.live.info.show_item(None)
        self.live.video.msg.setText(self.player.error or "اختر قناة من القائمة")
        self.setWindowTitle(APP_NAME)

    def _save_position(self):
        it = self.current
        t, length = self.player.time(), self.player.length()
        if not it or it.kind not in ("vod", "episode") or length <= 0:
            return
        self.positions.pop(it.key, None)
        if 60000 < t < length - 90000:
            self.positions[it.key] = (t, length)
            if it.kind == "vod":
                self.vod.index[it.key] = it
        self.save()

    def _load_epg(self, item):
        wait = self.__dict__.setdefault("_epg_wait", set())
        if self.client_kind() != "xtream" or item.key in self.epg or item.key in wait:
            return
        wait.add(item.key)
        client = self.client
        target = self.resolve(item)

        def done(res, err, it=item):
            wait.discard(it.key)
            self.epg[it.key] = res or []
            while len(self.epg) > 300:
                del self.epg[next(iter(self.epg))]
            if self.current is it:
                self.live.info.show_epg(it)
                self._update_sub()
            self.live.view.viewport().update()
            self.live.shelf.view.viewport().update()
            if self.switcher is not None:
                self.switcher.epg_loaded(it)
        run_async(lambda: client.short_epg(target), done)

    def _update_sub(self):
        it = self.current
        if it and it.kind == "live":
            now = self.epg_now(it)
            self.live.controls.sub.setText(
                f"\u200f{hhmm(now['start'])} – {hhmm(now['stop'])}   ·   {now['title']}" if now else it.cat)   # time first: the title is what gets shortened

    def step(self, d):
        page = self.live
        n = len(page.model.items)
        if not n or (self.current and self.current.kind != "live"):
            return
        items = page.model.items
        base = self._step_target or self.current
        i = next((k for k, it in enumerate(items) if base and it.key == base.key), -1)
        i = (i + d) % n if i >= 0 else 0
        at = page.model.reach(i)
        page.view.setCurrentIndex(at)
        page.view.scrollTo(at)
        if self._step_timer.isActive() or self._step_target is not None:
            self._step_target = items[i]
            self.live.controls.title.setText(iso(core.clean_name(items[i].name)))
            self.live.controls.sub.setText("…")
        else:
            self.play(items[i])
        self._step_timer.start()

    def _step_fire(self):
        t, self._step_target = self._step_target, None
        if t is not None and (self.current is None or t.key != self.current.key):
            self.play(t)

    def previous_channel(self):
        if self.prev_live and (not self.current or self.current.kind == "live"):
            self.play(self.prev_live)

    def _type_number(self, d):
        if self.pages.currentWidget() is not self.live or "live" not in self.data:
            return
        self._num_buf = (self._num_buf + d)[-5:]
        self.live.controls.sub.setText(f"الانتقال للقناة رقم  {self._num_buf}…")
        self._show_controls()
        self._num_timer.start()

    def _jump_number(self):
        num, self._num_buf = self._num_buf, ""
        for it in self.data.get("live", ([], []))[1]:
            if str(it.num) == num:
                self.play(it)
                return
        self.live.controls.sub.setText(f"ما فيه قناة رقم {num}")

    def toggle_pause(self):
        if self.current:
            self.player.toggle_pause()

    def toggle_mute(self):
        muted = self.player.toggle_mute()
        self.live.controls.btn_mute.setIcon(icon("mute" if muted else "vol", TXT, size=20))

    def player_volume(self, v):
        self.player.set_volume(v)
        self.multi.set_volume(v)
        self.settings["volume"] = int(v)

    def toggle_fav(self, item=None):
        item = item or self.current
        if not item:
            return
        recs = self.settings.setdefault("fav_films", {})
        if item.key in self.favs:
            self.favs.discard(item.key)
            recs.pop(item.key, None)
        else:
            self.favs.add(item.key)
            if item.kind in ("vod", "series"):
                self._page(item.kind).index[item.key] = item
                recs[item.key] = dict(core.fav_record(item), acct=self._acct())
        self.save()
        self.live.controls.update_fav(self.current)
        for page in (self.live, self.vod, self.series):
            page.refresh_cats()
            if page.current_special() == "FAV":
                page.apply_filter()
            page.view.viewport().update()

    def _explain_failure(self):
        """Playback failed for good: ask the server why (expired account, all connections in use)."""
        client, cur = self.client, self.current
        if client is None or client.kind != "xtream":
            return

        def done(info, err):
            if client is not self.client or self.current is not cur or (self.player.playing()):
                return
            if err:
                text = core.human_error(err)
            else:
                ui = info.get("user_info", {})
                act, mx = core.num(ui.get("active_cons")), core.num(ui.get("max_connections"))
                if not (mx and act >= mx):
                    return
                text = (f"اشتراكك يسمح بـ {mx} اتصال وكلها مستخدمة الحين. "
                        "سكّر البث في الجهاز الثاني أو الشاشات المتعددة وجرّب")
            self.live.video.msg.setText(f"تعذر التشغيل — {text}")

        run_async(client.auth, done)

    def _player_state(self, st):
        msg = self.live.video.msg
        if st == "novlc":
            msg.setText(self.player.error)
        elif st == "playing":
            self.retries = 0
            msg.setText("")
            self.live.controls.set_playing(True)
            self._update_sub()
        elif st == "paused":
            self.live.controls.set_playing(False)
        elif st in ("error", "ended") and self.current and self.current.kind == "live":
            vs = self.current.extra.get("variants", [])
            if self.variant is not None:
                self.tried.add(self.variant.key)
            nxt = self.resolve(self.current, self.tried) if vs else None
            if nxt is not None and nxt.key not in self.tried:   # this copy failed: switch to the next one
                lbl = core.quality_label(core.claimed_of(nxt)) or core.variant_label(nxt) or nxt.name
                msg.setText(f"النسخة ما اشتغلت — جاري تجربة نسخة {lbl}…")
                self.live.controls.sub.setText(f"تجربة نسخة {lbl}…")
                cur = self.current
                QTimer.singleShot(600, lambda: self.current is cur and self.play(
                    cur, record=False, record_to=self.recording, reconnect=True, variant=nxt))
            elif self.retries < 3:  # the stream dropped: reconnect automatically
                self.retries += 1
                msg.setText(f"انقطع البث — إعادة الاتصال ({self.retries}/3)…")
                self.live.controls.sub.setText(f"إعادة الاتصال ({self.retries}/3)…")
                cur = self.current
                self.tried = set()
                QTimer.singleShot(2000, lambda: self.current is cur and self.play(
                    cur, record=False, record_to=self.recording, reconnect=True))
            else:
                core.log_problem("تشغيل", core.clean_name(self.current.name))
                msg.setText("تعذر التشغيل — جرّب قناة ثانية أو كبّر التخزين المؤقت من صفحة الحساب")
                self.live.controls.sub.setText("تعذر التشغيل")
                self.live.controls.set_playing(False)
                self._explain_failure()
        elif st == "error":
            core.log_problem("تشغيل", self.current.name if self.current else "")
            msg.setText("تعذر التشغيل — الملف غير متوفر حالياً")
            self.live.controls.sub.setText("تعذر التشغيل")
            self.live.controls.set_playing(False)
            self._explain_failure()
        elif st == "ended":
            if self.current and self.current.kind != "live":
                self.positions.pop(self.current.key, None)
                self.save()
                if self.current.kind == "episode" and self.next_episodes:
                    self.play(self.next_episodes.pop(0))   # auto-play the next episode
                else:
                    self._finish_vod()
        elif st.startswith("buf:") and self.current:
            pct = float(st[4:])
            if pct < 100 and self._q_seen >= 4:   # buffering after the stream had started = a stall
                now = time.time()
                if not self.buf_events or now - self.buf_events[-1] > 3:
                    self.buf_events = [t for t in self.buf_events if now - t < 120] + [now]
            if pct < 100:
                self.live.controls.sub.setText(f"تحميل {pct:.0f}%")
            else:
                self._update_sub()

    def _on_tick(self):
        self._measure()
        if self.recording:
            self.live.controls.rec_tag.setText(f"● تسجيل {fmt_ms((time.time() - self.rec_started) * 1000)}")
        if self.current and self.current.kind != "live" and self.player.ok:
            self.live.controls.update_time(self.player.time(), self.player.length())
        if self.theater:
            pos = QCursor.pos()
            if pos != self._last_cursor:
                self._last_cursor = pos
                self._show_controls()
        if self.current and self.current.kind == "live":
            now = self.epg_now(self.current)
            if now and self.live.info.now_title.text() != now["title"]:
                self.live.info.show_epg(self.current)
                self._update_sub()

    # -------------------------------------------------- full screen
    def toggle_theater(self):
        if self.theater and self.current and self.current.kind != "live":
            self._save_position()
            self._finish_vod()
            return
        if self.pages.currentWidget() is not self.live or (not self.current and not self.theater):
            return
        self.set_theater(not self.theater)

    def _finish_vod(self):
        self.player.stop()
        self.set_theater(False)
        self.current = None
        self.live.controls.set_mode(None)
        self.live.video.msg.setText("")
        self.setWindowTitle(APP_NAME)
        target = self.vod_return or self.vod
        self.pages.setCurrentWidget(target)
        self.detail.refresh_buttons()
        if target is self.live and self.resume_live is not None:
            ch, self.resume_live = self.resume_live, None
            self.play(ch, record=False)
        for p in (self.vod, self.series):
            p.refresh_cats()
            p.view.viewport().update()

    def set_theater(self, on):
        if on == self.theater:
            return
        self.theater = on
        if on:
            QApplication.instance().installEventFilter(self)
        else:
            QApplication.instance().removeEventFilter(self)
        self.nav.setVisible(not on)
        self.live.set_theater(on)
        if on:
            self._was_max = self.isMaximized()
            self.showFullScreen()
            self._show_controls()
        else:
            self._hide_timer.stop()
            self.live.controls.show()
            if self._was_max:
                self.showMaximized()
            else:
                self.showNormal()

    def _show_controls(self):
        self.live.controls.show()
        if self.theater:
            self._hide_timer.start()

    def _autohide(self):
        if self.theater and not self.live.controls.underMouse():
            self.live.controls.hide()

    def _images_loaded(self):
        urls, self._new_pics = self._new_pics, set()
        for v in (self.live.view, self.vod.view, self.series.view, self.detail.ep_view, self.live.shelf.view):
            v.viewport().update()
        if self.switcher is not None and self.switcher.isVisible():
            self.switcher.carousel.update()
        if self.current and self.current.logo in urls and self.current.kind == "live":
            self.live.info.show_item(self.current)
        cur = self.pages.currentWidget()
        if cur is self.detail:
            self.detail.images_loaded(urls)
        elif cur is self.fav:
            self.fav.view.viewport().update()
        elif cur is self.home:
            for h in self.home.findChildren(HomeRow):
                h.view.viewport().update()
            if self.home._film in urls:
                self.home.update()

    def apply_scale(self, scale):
        apply_scale(QApplication.instance(), scale)
        self.live.cat_panel.setMinimumWidth(160)
        self.live.ch_panel.setMinimumWidth(250)
        self.live.right.setMinimumWidth(380)
        self.live.controls.setFixedHeight(px(66))
        for v in self.findChildren(QListView):     # rows are measured once: measure again with the new size
            v.doItemsLayout()
            v.viewport().update()

    def init_player(self):
        self.live.restore_split()
        self.player.attach(self.live.video)
        self.player.set_volume(self.live.controls.vol.value())

    def closeEvent(self, e):
        self._save_position()
        self.save()
        self.client = None                     # background work still out stops here
        self._sport_gen += 1
        self.hide()
        self.player.stop()
        self.multi.stop_all()
        # let VLC close the connection (the provider counts it), but not for longer than a server that
        # does not answer deserves
        players = [self.player] + [c.player for c in self.multi.cells if c.player is not None]
        end = time.monotonic() + 3
        while time.monotonic() < end and not all(p.idle() for p in players):
            QApplication.processEvents(QEventLoop.ExcludeUserInputEvents, 30)
            time.sleep(0.01)
        super().closeEvent(e)


def load_fonts():
    """The identity's typefaces (IBM Plex Sans Arabic for words, Inter for Latin and numbers, both OFL) ship in fonts/."""
    d = os.path.join(os.path.dirname(os.path.abspath(__file__)), "fonts")
    if os.path.isdir(d):
        for fn in sorted(os.listdir(d)):
            if fn.lower().endswith((".ttf", ".otf")):
                QFontDatabase.addApplicationFont(os.path.join(d, fn))


def apply_scale(app, scale):
    try:
        scale = min(1.8, max(0.8, float(scale)))
    except (TypeError, ValueError):
        scale = 1.15
    UI["scale"] = scale
    f = QFont()
    f.setFamilies([FONT_UI, FONT_NUM, "Segoe UI", "Noto Sans", "Tahoma"])
    f.setPointSizeF(10 * scale)
    app.setFont(f)
    app.setStyleSheet(make_qss(scale))


def log_errors():
    """Errors nobody caught go to «سجل المشاكل» (and to the console as before)."""
    import traceback
    shown = sys.excepthook

    def note(tp, e, tb):
        try:
            where = "\n".join(f"{os.path.basename(f.filename)}:{f.lineno} {f.name}" for f in traceback.extract_tb(tb)[-6:])
            core.log_problem("خطأ", f"{tp.__name__}: {e}\n{where}")
        except Exception:  # noqa: BLE001
            pass

    def hook(tp, e, tb):
        note(tp, e, tb)
        shown(tp, e, tb)
    sys.excepthook = hook
    threaded = threading.excepthook

    def thook(a):
        note(a.exc_type, a.exc_value, a.exc_traceback)
        threaded(a)
    threading.excepthook = thook


def finish_update(app, folder, pid):
    """Run by the downloaded version: a small window while it takes the old one's place, then the app opens."""
    box = QLabel("نركّب التحديث… البرنامج بيفتح بعد ثواني")
    box.setWindowFlags(Qt.Window | Qt.CustomizeWindowHint | Qt.WindowTitleHint)
    box.setWindowTitle(APP_NAME)
    box.setAlignment(Qt.AlignCenter)
    box.setStyleSheet(f"background:{BG}; color:{TXT}; padding: 30px 50px;")
    dark_frame(box)
    box.show()

    def done(_res, err):
        if err:
            text = str(err) if isinstance(err, update.UpdateError) else f"{type(err).__name__}"
            core.log_problem("التحديث", text)
            QMessageBox.warning(box, APP_NAME, text)
        try:
            update.start_app(folder)
        except OSError as e:
            core.log_problem("التحديث", type(e).__name__)
        app.exit(1 if err else 0)
    run_async(lambda: update.install(update.app_folder(), folder, pid), done)
    code = app.exec()
    os._exit(code)


def main():
    log_errors()
    if sys.platform.startswith("win"):
        try:
            import ctypes
            ctypes.windll.shell32.SetCurrentProcessExplicitAppUserModelID("LiteIPTV.Player")
        except Exception:  # noqa: BLE001
            pass
    app = QApplication(sys.argv)
    app.setApplicationName(APP_NAME)
    app.setLayoutDirection(Qt.RightToLeft)
    app.setStyle("Fusion")
    load_fonts()
    app.setWindowIcon(QIcon(brand_pixmap(64)))
    apply_scale(app, core.load_settings().get("ui_scale", 1.15))
    if len(sys.argv) == 4 and sys.argv[1] == "--finish-update" and sys.argv[3].isdigit() and update.app_folder():
        finish_update(app, sys.argv[2], int(sys.argv[3]))
    w = MainWindow()
    dark_frame(w)
    w.show()
    QTimer.singleShot(0, w.init_player)
    QTimer.singleShot(12000, w.check_update)
    if update.app_folder():
        QTimer.singleShot(6000, lambda: threading.Thread(
            target=update.tidy, args=(core.app_dir("update"), update.app_folder()), daemon=True).start())
    QTimer.singleShot(15000, lambda: threading.Thread(target=index_vlc, daemon=True).start())
    code = app.exec()
    import multiprocessing
    for p in multiprocessing.active_children():       # the guide reader, if it is at work
        p.terminate()
    # everything is saved by now. Ending here, not through Python's and Qt's own clean-up, which can meet
    # a thread still inside VLC and crash or hang on the way out
    sys.stdout and sys.stdout.flush()
    os._exit(code)


if __name__ == "__main__":
    import multiprocessing
    multiprocessing.freeze_support()      # the guide reader runs in its own process (see refresh_guide)
    main()
