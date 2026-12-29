#!/usr/bin/env python3
"""
Split 7z Studio - extract, rescue and create split 7-Zip archives (name.7z.001, .002, ... or
name_7z.001, ...) on Linux and Windows, in four simple steps:

  1 Choose   pick or drop a folder with archives, or any part of one
  2 Check    see every archive found, its parts, what is missing and what can still be saved
  3 Extract  one progress bar for everything, with the time left and Cancel
  4 Done     what worked, what did not and why, and which parts to download again

Needs Python 3.9+, PySide6 and 7-Zip:
  Linux:   sudo apt install 7zip ;  pip install PySide6-Essentials
  Windows: Python from python.org, 7-Zip from 7-zip.org, then
           pip install PySide6-Essentials ; double-click this file

The parts of this file: colours and icons, finding archives, reading and running 7-Zip, small
widgets, the background worker, the pages, the window.
"""
import atexit
import codecs
import errno
import hashlib
import html
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import threading
import time
import traceback
import zlib
from collections import Counter, deque
from contextlib import contextmanager
from dataclasses import dataclass, field
from datetime import datetime
from functools import lru_cache
from pathlib import Path
from string import Template

try:
    from PySide6.QtCore import (QEasingCurve, QEvent, QObject, QPointF, QRectF, QSize, QStandardPaths,
                                Qt, QTimer, QUrl, QVariantAnimation, Signal)
    from PySide6.QtGui import (QColor, QDesktopServices, QFont, QFontDatabase, QIcon, QKeySequence,
                               QPainter, QPainterPath, QPalette, QPen, QPixmap, QPolygonF, QShortcut,
                               QTransform)
    from PySide6.QtSvg import QSvgRenderer
    from PySide6.QtWidgets import (
        QApplication, QCheckBox, QComboBox, QDialog, QFileDialog, QFrame, QGridLayout, QHBoxLayout,
        QHeaderView, QLabel, QLayout, QLineEdit, QMainWindow, QMenu, QPushButton, QScrollArea,
        QSizePolicy, QSpacerItem, QSpinBox, QStackedWidget, QTreeWidget,
        QTreeWidgetItem, QVBoxLayout, QWidget,
    )
except ImportError as e:  # show the problem even when started without a terminal
    if isinstance(e, ModuleNotFoundError):
        MSG = ("This app needs PySide6.\n\nInstall it with:\n    pip install PySide6-Essentials\n"
               "then start the app again.")
    else:
        MSG = f"This computer lacks something that the app needs:\n\n    {e}\n\n" + (
            "On Ubuntu and Debian this installs it:\n    sudo apt install libegl1 libgl1"
            if sys.platform == "linux" else "The app needs Windows 10 or newer.")
    try:
        import tkinter
        from tkinter import messagebox
        tkinter.Tk().withdraw()
        messagebox.showerror("Split 7z Studio", MSG)
    except Exception:
        print(MSG, file=sys.stderr)
    sys.exit(1)

APP_NAME = "Split 7z Studio"
VERSION = "1.2.0"               # the same as in android/app/build.gradle.kts
HOMEPAGE = "https://github.com/atanucsejgec/split-7z-studio"
MB, GB = 1024 ** 2, 1024 ** 3
SIGNATURE = b"7z\xbc\xaf\x27\x1c"
AES = b"\x06\xf1\x07\x01"      # how a 7z archive says "encrypted"
ZIP_SIGNATURES = (b"PK\x03\x04", b"PK\x05\x06", b"PK\x07\x08")
NUMBERED = re.compile(r"^(?P<base>.+)\.(?P<number>\d+)$")
ARCHIVE_NAME = re.compile(r"[._](7z|zip)$", re.IGNORECASE)
MAX_GAP = 1000       # a bigger jump in the numbers is another file (data.7z.20241208), not a part
SEARCH_DEPTH = 3     # how many folder levels below the chosen one are searched
PROGRESS = re.compile(r"\s*(\d{1,3})%(?:\s+\d+)?(?:\s+[-+=.TUDRA]\s+(.*))?\s*$")
BROKEN_FILE = re.compile(r"ERROR: (?:CRC Failed|Data Error|Unavailable data|Unexpected end|"
                         r"Headers Error)[^:]*? : (.+)$")
REFUSED_LINK = re.compile(r"ERROR: Dangerous (?:symbolic )?link path was ignored : (.+) : (.+)$")
NEEDS_PASSWORD = re.compile(r"(?:^|: )Can ?not open encrypted archive", re.MULTILINE | re.IGNORECASE)
TELLING = re.compile(r"\b(LZMA2?|BZip2)\b", re.IGNORECASE)   # methods that notice a wrong password at once
CHECKSUM_LINES = {     # file type: (method, how its lines look)
    ".sfv": ("crc32", re.compile(r"^(?P<name>[^;\n].*?)[ \t]+(?P<value>[0-9a-fA-F]{8})[ \t\r]*$", re.M)),
    ".md5": ("md5", re.compile(r"^(?P<value>[0-9a-fA-F]{32}) [ *]?(?P<name>.+)$", re.M)),
    ".sha1": ("sha1", re.compile(r"^(?P<value>[0-9a-fA-F]{40}) [ *]?(?P<name>.+)$", re.M)),
    ".sha256": ("sha256", re.compile(r"^(?P<value>[0-9a-fA-F]{64}) [ *]?(?P<name>.+)$", re.M)),
}
DAMAGED = "A part is damaged. Download it again."
INCOMPLETE = "A part is missing or not fully downloaded"
NO_ARCHIVE = "This is not an archive that 7-Zip can open"
REASONS = (
    (r"errno=28|no space|disk full|not enough space", "Not enough free disk space"),
    (r"errno=27|file too large", "A file is too big for this disk: FAT32 disks (many USB sticks) "
                                 "only take files up to 4 GB"),
    (r"errno=30|read-only file system", "This disk can only be read, not written to"),
    (r"errno=13|permission denied|access is denied", "No permission to write to this folder"),
    (r"allocate required memory|outofmemory|not enough memory", "Not enough memory (RAM). Close "
                                                                "some programs and try again"),
    (r"wrong password|can ?not open encrypted", "Wrong or missing password"),
    (r"crc failed|data error|headers error", DAMAGED),
    (r"unexpected end|missing volume|unavailable data", INCOMPLETE),
    (r"is not archive|can ?not open the file as", NO_ARCHIVE),
    (r"unsupported method", "It was packed with a method this 7-Zip does not know"),
)
NO_WINDOW = 0x08000000 if os.name == "nt" else 0  # no console window for 7z on Windows

# ---------------------------------------------------------------- look
# Plain greys and one blue, taken from the app's icon. The parts of an archive carry the colour.
THEMES = {
    "dark": {
        "side": "#0f0f10", "bg": "#141415", "card": "#1b1b1d", "raised": "#262629",
        "hover": "#303034", "active": "#262629", "line": "#2b2b2f", "edge": "#707078",
        "text": "#ededed",
        "soft": "#b1b1b7", "muted": "#97979e", "primary": "#ededed", "primary_hover": "#ffffff",
        "on_primary": "#161618", "accent": "#79adf2", "fill": "#4e87d9", "selected": "#1f2c40",
        "part": "#6f6f77", "ok": "#4cc38a", "warn": "#e2ab45", "bad": "#f47f82"},
    "light": {
        "side": "#f1f1f2", "bg": "#fafafa", "card": "#ffffff", "raised": "#f0f0f2",
        "hover": "#e5e5e9", "active": "#ffffff", "line": "#e1e1e5", "edge": "#8c8c94",
        "text": "#18181a",
        "soft": "#4c4c52", "muted": "#65656c", "primary": "#1d1d20", "primary_hover": "#37373c",
        "on_primary": "#ffffff", "accent": "#2461bd", "fill": "#3f7ad0", "selected": "#e4edfb",
        "part": "#8a8a92", "ok": "#17703d", "warn": "#855600", "bad": "#bb262b"},
}
C = dict(THEMES["dark"])        # the colours in use
TONES = ("soft", "muted", "accent", "ok", "warn", "bad")
ICONS = {                       # line drawings on a grid of 24
    "open": "M4 11v7a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-7 M12 15V4 M7.5 8.5L12 4l4.5 4.5",
    "pack": "M4 11v7a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-7 M12 4v11 M7.5 10.5L12 15l4.5-4.5",
    "folder": "M3 7a2 2 0 0 1 2-2h4l2.5 3H19a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z",
    "file": "M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z M14 3v5h5",
    "lock": "M6 11h12a1 1 0 0 1 1 1v7a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1v-7a1 1 0 0 1 1-1z "
            "M8 11V8a4 4 0 0 1 8 0v3",
    "check": "M5 12.5l4.5 4.5L19 7.5",
    "alert": "M12 4.5L21 19.5H3z M12 10.5v4 M12 17v.01",
    "cross": "M6.5 6.5l11 11 M17.5 6.5l-11 11",
    "down": "M6.5 9.5L12 15l5.5-5.5",
    "up": "M6.5 14.5L12 9l5.5 5.5",
    "dash": "M7 12h10",
    "theme": "M12 3.5a8.5 8.5 0 1 0 0 17a8.5 8.5 0 1 0 0-17z M12 3.5v17 M16 5v14 M19 8v8",
}
STYLE = """
* { outline: none; }
QMainWindow, QDialog, QWidget#page { background: $bg; }
QWidget#side { background: $side; border-right: 1px solid $line; }
QFrame#card { background: $card; border: 1px solid $line; border-radius: 12px; }
QFrame#drop { background: $card; border: 1px dashed $edge; border-radius: 16px; }
QFrame#drop[hot="true"] { background: $selected; border: 1px solid $accent; }
QLabel, QCheckBox { color: $text; background: transparent; }
QLabel[tone="soft"] { color: $soft; }
QLabel[tone="muted"] { color: $muted; }
QLabel[tone="accent"] { color: $accent; }
QLabel[tone="ok"] { color: $ok; }
QLabel[tone="warn"] { color: $warn; }
QLabel[tone="bad"] { color: $bad; }
QPushButton { background: $raised; color: $text; border: 1px solid $line; border-radius: 8px;
    padding: 7px 15px; min-height: 20px; }
QPushButton:hover { background: $hover; }
QPushButton:pressed { background: $line; }
QPushButton:disabled { background: $card; color: $edge; }
QPushButton[ring="true"] { border: 2px solid $accent; padding: 6px 14px; }
QPushButton#primary { background: $primary; color: $on_primary; border-color: $primary; font-weight: 600; }
QPushButton#primary:hover, QPushButton#primary:pressed { background: $primary_hover; }
QPushButton#primary:disabled { background: $raised; color: $edge; border-color: $line; }
QPushButton#primary[ring="true"] { border-color: $accent; }
QPushButton#link { background: transparent; border: 1px solid transparent; color: $accent;
    padding: 1px 0; }
QPushButton#link:hover { text-decoration: underline; }
QPushButton#link:disabled { color: $edge; }
QPushButton#link[ring="true"] { border: 2px solid $accent; border-radius: 4px; padding: 0; }
QPushButton#tab, QPushButton#row { background: transparent; border: 1px solid transparent;
    color: $soft; text-align: left; padding: 7px 11px; }
QPushButton#tab:hover, QPushButton#row:hover { background: $hover; color: $text; }
QPushButton#tab:checked { background: $active; border-color: $line; color: $text; }
QPushButton::menu-indicator { image: none; width: 0; }
QPushButton#tab[ring="true"], QPushButton#row[ring="true"] { border: 2px solid $accent;
    padding: 6px 10px; }
QLineEdit, QComboBox, QSpinBox { background: $bg; color: $text; border: 1px solid $edge;
    border-radius: 8px; padding: 7px 11px; min-height: 20px;
    selection-background-color: $fill; selection-color: #ffffff; }
QLineEdit:focus, QComboBox:focus, QSpinBox:focus { border: 2px solid $accent; padding: 6px 10px; }
QLineEdit:disabled, QComboBox:disabled, QSpinBox:disabled { color: $edge; border-color: $line; }
QComboBox::drop-down { border: none; width: 32px; }
QComboBox::down-arrow { image: url("$down"); width: 16px; height: 16px; }
QComboBox QAbstractItemView { background: $card; color: $text; border: 1px solid $line;
    padding: 4px; selection-background-color: $hover; selection-color: $text; }
QComboBox QAbstractItemView::item { min-height: 32px; padding: 0 8px; }
QSpinBox::up-button, QSpinBox::down-button { border: none; background: transparent; width: 24px; }
QSpinBox::up-arrow { image: url("$up"); width: 12px; height: 12px; }
QSpinBox::down-arrow { image: url("$down"); width: 12px; height: 12px; }
QCheckBox { spacing: 10px; min-height: 24px; }
QCheckBox:disabled { color: $edge; }
QCheckBox::indicator, QTreeView::indicator { width: 16px; height: 16px; background: $bg;
    border: 1px solid $edge; border-radius: 5px; }
QCheckBox::indicator:hover, QTreeView::indicator:hover { border-color: $text; }
QCheckBox::indicator:focus { border-color: $accent; }
QCheckBox::indicator:checked, QTreeView::indicator:checked { background: $fill;
    border-color: $fill; image: url("$check"); }
QTreeView::indicator:indeterminate { background: $fill; border-color: $fill; image: url("$dash"); }
QCheckBox::indicator:disabled { border-color: $line; background: $card; }
QTreeView { background: $card; alternate-background-color: $card; color: $text;
    border: 1px solid $line; border-radius: 12px; padding: 8px; }
QTreeView::item:hover { background: $raised; }
QTreeView::item:selected { background: $selected; color: $text; }
QTreeView::branch { background: transparent; }
QTreeView::branch:has-children:closed { image: url("$right"); }
QTreeView::branch:has-children:open { image: url("$down"); }
QScrollArea, QScrollArea > QWidget > QWidget { background: transparent; border: none; }
QScrollBar:vertical { background: transparent; width: 10px; margin: 0; }
QScrollBar::handle:vertical { background: $line; border-radius: 5px; min-height: 32px; }
QScrollBar::handle:vertical:hover { background: $edge; }
QScrollBar::add-line, QScrollBar::sub-line { height: 0; }
QScrollBar::add-page, QScrollBar::sub-page { background: transparent; }
QMenu { background: $card; color: $text; border: 1px solid $line; padding: 4px; }
QMenu::item { padding: 8px 24px 8px 12px; border-radius: 6px; }
QMenu::item:selected { background: $hover; }
QMenu::indicator { width: 16px; height: 16px; margin-left: 8px; }
QMenu::indicator:checked { image: url("$tick"); }
QToolTip { background: $raised; color: $text; border: 1px solid $line; padding: 6px 8px; }
"""


def draw_icon(p, name, colour, rect, turn=0):
    svg = (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" '
           f'stroke="{colour}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">'
           f'<path transform="rotate({turn} 12 12)" d="{ICONS[name]}"/></svg>')
    QSvgRenderer(svg.encode()).render(p, QRectF(rect))


def icon_image(name, colour, size, turn=0):
    image = QPixmap(size, size)
    image.fill(Qt.GlobalColor.transparent)
    p = QPainter(image)
    draw_icon(p, name, colour, image.rect(), turn)
    p.end()
    return image


@lru_cache(maxsize=None)
def picture(name, colour, turn=0):
    """An icon as a file: a style sheet can only show pictures that are files."""
    file = picture_folder() / f"{name}-{colour[1:]}-{turn}.png"
    for end, scale in (("", 1), ("@2x", 2), ("@3x", 3)):       # for sharper screens
        icon_image(name, colour, 16 * scale, turn).save(str(file.with_stem(file.stem + end)))
    return file.as_posix()


@lru_cache(maxsize=None)
def picture_folder():
    folder = Path(tempfile.mkdtemp(prefix="split7z-look-"))
    atexit.register(shutil.rmtree, folder, ignore_errors=True)
    return folder


def system_theme():
    scheme = getattr(QApplication.styleHints(), "colorScheme", None)       # since Qt 6.5
    return "light" if scheme and scheme() == Qt.ColorScheme.Light else "dark"


def use_theme(name):
    """Dress the whole app."""
    C.update(THEMES[name])
    app, pal = QApplication.instance(), QPalette()
    for role, key in (("Window", "bg"), ("WindowText", "text"), ("Base", "card"), ("Text", "text"),
                      ("Button", "raised"), ("ButtonText", "text"), ("Highlight", "fill"),
                      ("HighlightedText", "on_primary"), ("ToolTipBase", "raised"),
                      ("ToolTipText", "text"), ("PlaceholderText", "muted"), ("Link", "accent")):
        pal.setColor(getattr(QPalette.ColorRole, role), QColor(C[key]))
    app.setPalette(pal)
    app.setStyleSheet(Template(STYLE).substitute(
        C, check=picture("check", "#ffffff"), dash=picture("dash", "#ffffff"),
        tick=picture("check", C["text"]), down=picture("down", C["soft"]),
        up=picture("up", C["soft"]), right=picture("down", C["soft"], -90)))


# ---------------------------------------------------------------- finding archives
def app_file(names, folders=("",)):
    """The first of these files that came with the app, or None."""
    roots = [Path(__file__).resolve().parent]         # running as a plain script
    if getattr(sys, "frozen", False):                 # built with PyInstaller
        roots.insert(0, Path(sys.executable).parent)
        if hasattr(sys, "_MEIPASS"):                  # first: next to the .deb's app is /usr/bin
            roots.insert(0, Path(sys._MEIPASS))
    for root in roots:
        for folder in folders:
            for name in names:
                if (root / folder / name).is_file():
                    return str(root / folder / name)
    return None


def bundled_7z():
    """The 7-Zip packaged with the app (so a built one-file app needs nothing installed)."""
    names = ("7z.exe", "7za.exe", "7zz.exe") if os.name == "nt" else ("7zz", "7za", "7z")
    return app_file(names, ("", "bin", "7zip"))


def app_icon_path():
    return app_file(("app_icon.png", "app.ico"))


def find_7z():
    got = bundled_7z()
    if got:
        return got
    for name in ("7zz", "7z", "7za"):    # 7zz is always the official 7-Zip; 7z can be an old one
        path = shutil.which(name)
        if path:
            return path
    if os.name == "nt":
        for env in ("ProgramFiles", "ProgramW6432", "ProgramFiles(x86)"):
            root = os.environ.get(env)
            if root and (Path(root) / "7-Zip" / "7z.exe").exists():
                return str(Path(root) / "7-Zip" / "7z.exe")
    return None


def kind_of(path):
    """"7z", "zip" or "", judged by the file's first bytes, not by its name."""
    try:
        with open(path, "rb") as f:
            head = f.read(6)
    except OSError:
        return ""
    return "7z" if head == SIGNATURE else "zip" if head[:4] in ZIP_SIGNATURES else ""


def is_7z(path):
    return kind_of(path) == "7z"


def signpost(first):
    """The first 32 bytes of a 7z archive lead to the header at its very end: (where that begins,
    its size, its checksum). None: they are damaged, or it is no 7z archive."""
    try:
        with open(first, "rb") as f:
            head = f.read(32)
    except OSError:
        return None
    if len(head) < 32 or head[:6] != SIGNATURE:
        return None
    check, at, size, end_check = struct.unpack("<IQQI", head[8:])
    return (32 + at, size, end_check) if size and zlib.crc32(head[12:]) == check else None


def whole_size(first):
    """How big the complete 7z archive is. 0 = not known."""
    at, size, _ = signpost(first) or (0, 0, 0)
    return at + size


def is_end(first, part):
    """Does the 7z archive end with this part? The checksum of its last bytes proves it."""
    _, size, check = signpost(first) or (0, 0, 0)
    try:
        with open(part, "rb") as f:
            if not 0 < size <= min(f.seek(0, os.SEEK_END), 16 * MB):
                return False
            f.seek(-size, os.SEEK_END)
            return zlib.crc32(f.read(size)) == check
    except OSError:
        return False


def end_header(a):
    """The header at the end of a 7z archive. Nothing: it is damaged or not all there."""
    at, size, check = signpost(a.first) or (0, 0, 0)
    end = b""
    try:
        for name, part_size in a.layout if size <= 16 * MB else []:
            if at < part_size and len(end) < size:
                with open(a.first.with_name(name), "rb") as f:
                    f.seek(at)
                    end += f.read(size - len(end))
            at = max(at - part_size, 0)
    except OSError:
        return b""
    return end if zlib.crc32(end) == check else b""


def names_locked(a):
    """Are even the file names of this 7z archive encrypted? Its last bytes, which lead to the
    list of files, say so. Old versions of 7-Zip only report a damaged archive."""
    end = end_header(a)
    return end[:1] == b"\x17" and AES in end


def number_7z(data, at):
    """A number as 7-Zip writes it: the first byte says how many more belong to it."""
    more = next((n for n in range(8) if not data[at] & 0x80 >> n), 8)
    return int.from_bytes(data[at + 1:at + 1 + more], "little") + (
        (data[at] & 0x7F >> more) << 8 * more)


def list_place(a):
    """Where the list of files begins in a 7z archive, and where the damage ends if it can't be
    read. Usually the list is packed, and the header after it only leads to it."""
    at, size, _ = signpost(a.first) or (0, 0, 0)
    end = end_header(a)
    return (32 + number_7z(end, 2), at) if end[:2] == b"\x17\x06" else (at, at + size)


def human(n):
    for unit in ("B", "KB", "MB", "GB", "TB"):
        if n < 1024 or unit == "TB":
            return f"{n} B" if unit == "B" else f"{n:.1f} {unit}"
        n /= 1024


def output_name(base):
    return re.sub(r"[._](7z|zip)$", "", base, flags=re.IGNORECASE)


def plain_error(e):
    """An exception in words a user can act on."""
    if isinstance(e, OSError):
        why = {errno.ENOSPC: "Not enough free disk space",
               errno.EACCES: "No permission to write to this folder",
               errno.EPERM: "No permission to write to this folder",
               errno.EROFS: "This disk can only be read, not written to"}.get(e.errno)
        return why or e.strerror or str(e)
    return f"{type(e).__name__}: {e}"


@dataclass
class Entry:
    """One file or folder inside an archive."""
    path: str
    size: int = 0
    folder: bool = False
    locked: bool = False
    block: str = ""         # files packed together share a block ...
    packed: int = 0         # ... whose size in the archive is given with its first file
    stored: bool = False    # packed without compression
    telling: bool = False   # packed in a way that can't be unpacked with a wrong password
    changed: float = 0.0    # when the file was last changed (0 = not saved in the archive)


@dataclass
class Archive:
    first: Path
    base: str
    parts: list             # the parts that are there
    missing: list           # names of the parts that are not
    size: int = 0
    files: int = 0
    unpacked: int = 0
    locked: bool = False
    problem: str = ""
    result: str = ""        # "" / "ok" / "partial" / "fail" / "skip"
    message: str = ""
    out: Path = None
    damaged: list = field(default_factory=list)   # files that came out broken
    short: list = field(default_factory=list)     # names of parts that are cut short
    layout: list = field(default_factory=list)    # (name, right size) of every part
    entries: list = field(default_factory=list)
    hidden: bool = False    # even the file names need the password
    deleted: bool = False   # the parts were deleted after extracting
    chosen: set = None      # the files to extract (None = all of them)
    suspects: list = field(default_factory=list)  # parts that should be downloaded again ...
    unsure: bool = False    # ... but it need not be one of them, or not all of them
    top: str = ""           # the one folder in it that has its name (see own_folder)
    left_out: list = field(default_factory=list)  # links that lead nowhere or out of the folder

    @property
    def name(self):
        return output_name(self.base).strip() or "Archive"

    @property
    def folder(self):
        """The name of the folder for its files."""
        return self.top or self.name

    @property
    def wanted(self):
        return self.files if self.chosen is None else len(self.chosen)

    @property
    def saved(self):
        return max(self.wanted - len(self.damaged), 0)


@dataclass
class PackResult:
    out_file: Path
    ok: bool = False
    message: str = ""
    parts: list = field(default_factory=list)
    size: int = 0
    locked: bool = False
    skipped: list = field(default_factory=list)   # files that could not be read
    checked: bool = False   # read back and compared after packing
    sizes: list = field(default_factory=list)     # of the parts

    @property
    def name(self):
        return self.out_file.name

    @property
    def folder(self):
        return self.out_file.parent


def part_name(base, width, number):
    return f"{base}.{number:0{width}d}"


def numbered_sets(names):
    """The split archives among file names: {(base, digits): [part numbers]}. All parts are
    written like the first one: next to data.7z.001, data.7z.5 is not a part."""
    numbers = {}
    for name in names:
        m = NUMBERED.match(name)
        if m and int(m["number"]):
            numbers.setdefault(m["base"], []).append(m["number"])
    sets = {}
    for base, texts in numbers.items():
        for width in {len(t) for t in texts if int(t) == 1} or {min(map(len, texts))}:
            parts = []
            for n in sorted(int(t) for t in texts if t == f"{int(t):0{width}d}"):
                if n - (parts[-1] if parts else 0) > MAX_GAP:
                    break
                parts.append(n)
            if parts:
                sets[base, width] = parts
    return sets


def split_archive(folder, base, width, numbers):
    """A split archive from the parts that are there: which ones are missing or cut short?"""
    have = {n: (folder / part_name(base, width, n)).stat().st_size for n in numbers}
    first = folder / part_name(base, width, 1)
    total, run = whole_size(first), 0
    for n in range(1, len(have) + 1):        # parts that go on after the end of the archive are
        run += have.get(n, 0)                # left over from an older one
        if total and run == total and n in have:
            have = {k: size for k, size in have.items() if k <= n}
            break
    got, full = sum(have.values()), max(have.values())
    if got == total:                         # complete, whatever the sizes of its parts
        sizes = have
    else:                                    # every part is as big as the biggest, but the last
        count = max(numbers)
        if total > got and len(have) > 1:
            if is_end(first, folder / part_name(base, width, count)):    # none is missing after it
                full = max(full, -((have[count] - total) // (count - 1)))
            else:
                count = max(count, -(-total // full))
        sizes = dict.fromkeys(range(1, count + 1), full)
        last = total - full * (count - 1)
        sizes[count] = last if 0 < last <= full else have.get(count, full)
    names = {n: part_name(base, width, n) for n in sizes}
    a = Archive(first, base, [folder / names[n] for n in sizes if n in have],
                [names[n] for n in sizes if n not in have], size=got,
                short=[names[n] for n in sizes if have.get(n, sizes[n]) < sizes[n]],
                layout=[(names[n], sizes[n]) for n in sizes])
    end = names[max(sizes)]
    lost = [n for n in parts_at(a, list_place(a)[0], total) if n in a.missing or n in a.short]
    if 1 not in have:
        a.problem = f"The first part ({first.name}) is missing. Nothing can be extracted without it"
    elif total > got and len(have) == 1:
        a.problem = (f"Only this one part is here ({human(got)} of {human(total)}). "
                     "Put all the parts in the same folder")
    elif lost:
        what = f"The last part ({end})" if lost[-1] == end else f"Part {lost[-1]}"
        a.problem = (f"{what} is {'missing' if lost[-1] in a.missing else 'cut short'}. "
                     "It holds the list of files, so nothing can be extracted without it")
    return a


def single_archive(path):
    size, total = path.stat().st_size, whole_size(path)
    a = Archive(path, path.name, [path], [], size=size, layout=[(path.name, size)])
    if total > size:
        a.problem = f"Not fully downloaded: only {human(size)} of {human(total)}. Download it again"
    return a


def called_archive(name):
    """Is it an archive, judged by its name? macOS leaves files like ._data.7z on USB sticks."""
    return ARCHIVE_NAME.search(name) and not name.startswith("._")


def in_folder(folder, names, only=None):
    """The archives among a folder's files; only: just the one this file belongs to."""
    names = remove_stale_stand_ins(folder, names)
    found = []
    for (base, width), numbers in numbered_sets(names).items():
        first = folder / part_name(base, width, 1)
        if only:
            wanted = (m := NUMBERED.match(only)) and m["base"] == base
        else:
            wanted = called_archive(base) or numbers[0] == 1 and kind_of(first)
        if wanted:
            found.append((split_archive, folder, base, width, numbers))
    for name in names:
        if name == only and not found or not only and name.lower().endswith(".7z") and (
                called_archive(name) or is_7z(folder / name)):
            found.append((single_archive, folder / name))
    archives = []
    for make, *args in found:
        try:
            archives.append(make(*args))
        except OSError:      # it was moved away just now
            pass
    return sorted(archives, key=lambda a: a.base.casefold())


def collect(targets, stop=lambda: False):
    """Every archive at targets: folders (searched a few levels deep) or files, where any part
    leads to its whole archive."""
    found = {}               # by first part, so that nothing is listed twice
    for target in [targets] if isinstance(targets, (str, Path)) else targets:
        target = Path(target).absolute()
        if target.is_dir():
            for folder, dirs, files in os.walk(target):
                if stop():
                    return []
                folder = Path(folder)
                deep = len(folder.parts) - len(target.parts) >= SEARCH_DEPTH
                dirs[:] = [] if deep else sorted(d for d in dirs if not d.startswith("."))
                found.update((a.first, a) for a in in_folder(folder, files))
        elif target.parent.is_dir():
            try:
                names = os.listdir(target.parent)
            except PermissionError:
                names = [target.name]
            found.update((a.first, a) for a in in_folder(target.parent, names, target.name))
    return list(found.values())


# ---------------------------------------------------------------- rescue
# Where a part is missing or cut short, 7-Zip gets an empty stand-in full of zeros (it takes no
# disk space). It can then open the archive: files outside the gap come out whole, files inside
# it broken. The stand-ins live in a temporary folder, together with links to the real parts, so
# your own folder is not touched and may even be read-only.
REPORT = "DAMAGED FILES.txt"
MARK_END = ".rescue-stand-in"
MARK = ".{}" + MARK_END


def make_blank(path, size):
    with open(path, "xb") as f:      # "x": never overwrite a real file
        if os.name == "nt":          # Windows must be told that the empty space need not be stored
            import ctypes
            import msvcrt
            ctypes.windll.kernel32.DeviceIoControl(
                ctypes.c_void_p(msvcrt.get_osfhandle(f.fileno())), 0x900C4, None, 0, None, 0,
                ctypes.byref(ctypes.c_ulong()), None)
        f.truncate(size)


def link(part, at):
    try:
        os.symlink(part, at)
    except (OSError, NotImplementedError):   # Windows allows this kind without special rights
        os.link(part, at)


def link_parts(a, work):
    """Lay out a complete set of parts in the folder work; returns its first part."""
    made = []

    def add(make, *args):
        made.append(work / f"archive{Path(a.base).suffix}.{len(made) + 1:03d}")
        make(*args)

    for name, size in a.layout:
        got = 0
        if name not in a.missing:
            part = a.first.with_name(name)
            got = part.stat().st_size
            add(lambda: link(part, made[-1]))
        if got < size:
            add(lambda: make_blank(made[-1], size - got))
    return made[0]


@contextmanager
def openable(a):
    """The file to give to 7-Zip for this archive."""
    if not a.missing and not a.short:
        yield a.first
        return
    places = [None, a.first.parent]          # None: the system's temporary folder
    if os.name == "nt":
        places.reverse()                     # there, links only work on the parts' own drive
    for place in places:
        try:
            work = Path(tempfile.mkdtemp(prefix=".split7z-", dir=place))
        except OSError:
            continue
        try:
            try:
                first = link_parts(a, work)
            except OSError:
                continue
            yield first
            return
        finally:
            shutil.rmtree(work, ignore_errors=True)
    with stand_ins(a):
        yield a.first


@contextmanager
def stand_ins(a):
    """The last resort, for disks without links (USB sticks): stand-ins next to the parts.
    A marker file next to each lets a later scan remove any left by a crash."""
    if a.short:
        raise OSError(f"{a.short[0]} is cut short. Download it again")
    sizes, made = dict(a.layout), []
    try:
        for name in a.missing:
            part, mark = a.first.with_name(name), a.first.with_name(MARK.format(name))
            mark.write_text("Temporary stand-in made by Split 7z Studio. Safe to delete.\n")
            made.append((part, mark))
            make_blank(part, sizes[name])
        yield
    finally:
        for part, mark in made:
            part.unlink(missing_ok=True)
            mark.unlink(missing_ok=True)


def is_blank(path):
    with open(path, "rb") as f:
        while chunk := f.read(1 << 20):
            if chunk.count(0) != len(chunk):
                return False
    return True


def remove_stale_stand_ins(folder, names):
    """Clean up after a crash; returns the names that are left. A part that was downloaded in
    the meantime is not empty any more, and stays."""
    gone = set()
    for mark in names:
        if mark.startswith(".") and mark.endswith(MARK_END):
            part = mark[1:-len(MARK_END)]    # ".X.7z.002.rescue-stand-in" -> "X.7z.002"
            try:
                if part in names and is_blank(folder / part):
                    (folder / part).unlink()
                    gone.add(part)
                (folder / mark).unlink()
            except OSError:
                pass
    return [n for n in names if n not in gone]


# ---------------------------------------------------------------- which part is damaged?
def places(a):
    """Where each file lies in a 7z archive: {path: (start, end)}, in bytes."""
    found, blocks, at = {}, {}, 32
    for e in a.entries:
        if e.folder or not e.size or not e.block:
            continue
        if e.block not in blocks:
            blocks[e.block] = [at, at + e.packed, 0]
            at += e.packed
        start, end, before = blocks[e.block]
        if e.stored:
            first, last = before, before + e.size
            if e.locked:        # encrypted in steps of 16 bytes, which also need the step before
                first, last = max(first // 16 * 16 - 16, 0), -(-last // 16) * 16
            found[e.path] = (start + first, start + last)
        else:
            found[e.path] = (start, end)
        blocks[e.block][2] += e.size
    return found


def parts_at(a, start, end):
    """The parts these bytes of the archive lie in."""
    names, at = [], 0
    for name, size in a.layout:
        if at < end and start < at + size:
            names.append(name)
        at += size
    return names


def parts_with(a, path, where):
    """The parts a file inside the archive lies in."""
    return set(parts_at(a, *where.get(path, (0, 0))))


def find_suspects(a, broken):
    """The parts that most likely hold the damage: the fewest that explain every broken file.
    Files in a part that is missing or cut short are explained already. Also whether there is
    any doubt about them."""
    where, gaps, found = places(a), set(a.missing + a.short), set()
    left = [p for p in (parts_with(a, path, where) for path in broken) if p and not p & gaps]
    unsure = any(len(parts) > 1 for parts in left)
    while left:
        score = Counter(name for parts in left for name in parts)
        most = max(score.values())
        top = {name for name, n in score.items() if n == most}
        found |= top
        left = [parts for parts in left if not parts & top]
    return [name for name, _ in a.layout if name in found], unsure


def on_disk(a, name):
    """How many bytes of a part are really there."""
    try:
        return a.first.with_name(name).stat().st_size
    except OSError:
        return 0


def at_risk(a):
    """The files that lie in a missing or cut-short part, and whether that is certain. In a
    compressed archive it is an upper limit: some of them may still come out whole."""
    gaps, at = [], 0
    for name, size in a.layout:
        if name in a.missing or name in a.short:
            gaps.append((at + (on_disk(a, name) if name in a.short else 0), at + size))
        at += size
    files = {path for path, (start, end) in places(a).items()
             if any(start < gap_end and gap < end for gap, gap_end in gaps)}
    return files, all(e.stored for e in a.entries if e.path in files)


PART_WORDS = {"there": "there", "doubtful": "perhaps damaged", "damaged": "damaged",      # the worst
              "short": "cut short", "missing": "missing"}                                  # comes last


@dataclass
class Part:
    """One part, as the strip draws it."""
    name: str
    size: int
    state: str = "there"
    there: float = 1.0      # how much of it is there
    number: str = ""        # ".003"


def parts_of(a):
    parts = []
    for name, size in a.layout:
        state, there = "there", 1.0
        if name in a.suspects:
            state = "doubtful" if a.unsure else "damaged"
        if name in a.missing:
            state, there = "missing", 0.0
        elif name in a.short:
            state, there = "short", on_disk(a, name) / size
        parts.append(Part(name, size, state, there, ending(name) if len(a.layout) > 1 else ""))
    return parts


def ending(name):
    """The number a part carries: ".003" """
    return "." + name.rsplit(".", 1)[-1]


def grouped(parts, most):
    """Neighbours drawn as one, when there are too many to draw. The worst of them counts."""
    each = -(-len(parts) // max(most, 1))
    if each <= 1:
        return parts
    groups = []
    for i in range(0, len(parts), each):
        some = parts[i:i + each]
        first, last, size = some[0], some[-1], sum(p.size for p in some)
        groups.append(first if first is last else Part(
            f"{first.name} to {last.number}", size,
            max((p.state for p in some), key=list(PART_WORDS).index),
            sum(p.size * p.there for p in some) / (size or 1), f"{first.number}\u2013{last.number}"))
    return groups


def read_checksums(a):
    """{part: (method, value)} from the .sfv, .md5, .sha1 and .sha256 files next to the parts."""
    names, sums = {p.name for p in a.parts}, {}
    for file in a.first.parent.iterdir():
        try:
            if file.suffix.lower() not in CHECKSUM_LINES or file.stat().st_size > 1 << 20:
                continue
            method, line = CHECKSUM_LINES[file.suffix.lower()]
            for m in line.finditer(file.read_text(encoding="utf-8", errors="replace")):
                name = re.split(r"[\\/]", m["name"].strip())[-1]
                if name in names:
                    sums[name] = (method, m["value"].lower())
        except OSError:
            pass
    return sums


def checksum(path, method, stop=lambda: False):
    crc, digest = 0, None if method == "crc32" else hashlib.new(method)
    with open(path, "rb") as f:
        while (chunk := f.read(1 << 20)) and not stop():
            if digest:
                digest.update(chunk)
            else:
                crc = zlib.crc32(chunk, crc)
    return digest.hexdigest() if digest else f"{crc:08x}"


# ---------------------------------------------------------------- running 7-Zip
class Output:
    """Makes sense of what 7-Zip prints, while it prints it."""

    def __init__(self, on_progress=None):
        self.decode = codecs.getincrementaldecoder("utf-8")("replace").decode
        self.on_progress = on_progress
        self.rest = ""
        self.lines = []
        self.broken = {}        # files that came out damaged (a dict: in order, and quick to look up)
        self.skipped = []       # files that could not be read
        self.in_skipped = False
        self.links = {}         # links that 7-Zip refused, and where they lead
        self.errors = 0         # everything else that went wrong

    def feed(self, data, end=False):
        # 7-Zip wipes its progress with backspaces instead of starting a new line
        *pieces, self.rest = re.split(r"[\r\n\b]", self.rest + self.decode(data, end))
        if end:
            pieces.append(self.rest)
        for piece in pieces:
            if piece.strip() and not self.progress(piece):
                self.piece(piece)
        if self.rest:           # it stays on the screen until the next one comes
            self.progress(self.rest)

    def progress(self, text):
        m = PROGRESS.match(text)              # " 12% 3 - folder/file.mp4"
        if m and self.on_progress:
            self.on_progress(min(int(m[1]), 100), (m[2] or "").strip())
        return bool(m)

    def piece(self, text):
        text = text.strip()
        self.lines.append(text)
        # since 25.01 it refuses every link with ".." in it. That is no error of the archive
        if m := REFUSED_LINK.search(text):    # "ERROR: Dangerous link path was ignored : a/b : ../c"
            self.links[m[1]] = m[2]
            return
        self.errors += text.startswith(("ERROR", "System ERROR"))
        if m := BROKEN_FILE.search(text):     # "ERROR: CRC Failed : folder/file.mp4"
            self.broken[m[1]] = True
        elif re.match(r"(Scan )?WARNINGS for files", text):
            self.in_skipped = True
        elif text.startswith("-----"):
            self.in_skipped = False
        elif self.in_skipped and " : " in text:   # "file.txt : errno=13 : Permission denied"
            name = text.split(" : ", 1)[0]
            if name not in self.skipped:
                self.skipped.append(name)


@dataclass
class Run:
    code: int               # 0 = fine, 1 = fine but with warnings
    text: str
    broken: list = field(default_factory=list)
    skipped: list = field(default_factory=list)
    links: dict = field(default_factory=dict)       # links it made an empty file of
    errors: int = 0         # how many errors it named


def clean_env():
    """The environment for other programs, without the packaged app's own libraries."""
    env = dict(os.environ)
    if getattr(sys, "frozen", False) and os.name != "nt":
        env.pop("LD_LIBRARY_PATH", None)
        if "LD_LIBRARY_PATH_ORIG" in env:
            env["LD_LIBRARY_PATH"] = env["LD_LIBRARY_PATH_ORIG"]
    return env


def child_env():
    """The environment for 7-Zip: its messages in English, names and passwords in UTF-8."""
    env = clean_env()
    if os.name == "nt":
        return env
    lang = env.pop("LC_ALL", "") or env.get("LC_CTYPE") or env.get("LANG", "")
    env.update(LC_CTYPE=lang if re.search("utf-?8", lang, re.IGNORECASE) else "C.UTF-8",
               LC_MESSAGES="C")
    env.pop("LANGUAGE", None)
    return env


def parse_version(text):
    m = re.search(r"^7-Zip\b.*?(\d+)\.(\d+)", text, re.MULTILINE)
    return (int(m[1]), int(m[2])) if m else (0, 0)


@lru_cache(maxsize=None)
def version_of(seven):
    """(26, 6) for 7-Zip 26.06; (0, 0) = not known."""
    try:
        r = subprocess.run([seven], stdin=subprocess.DEVNULL, capture_output=True, timeout=10,
                           env=child_env(), creationflags=NO_WINDOW)
    except (OSError, TypeError, subprocess.SubprocessError):
        return 0, 0
    return parse_version(r.stdout.decode("utf-8", "replace"))


def name_of(seven):
    """7-Zip with its version, as a person would write it."""
    version = version_of(seven) if seven else (0, 0)
    return "7-Zip" + (f" {version[0]}.{version[1]:02}" if version[0] else "")


def run_7z(seven, args, password="", on_progress=None, on_start=None, cwd=None):
    """Run 7-Zip to its end. The password is typed in, not put on the command line, where every
    other program on the computer could read it."""
    packing = args[0] == "a"
    ask = ["-p"] if packing == bool(password) else []     # packing: ask for one. Else: never ask
    typed = f"{password}\n" * (2 if packing else 1) if password else ""
    cmd = [seven, args[0], "-y", "-spd", "-sccUTF-8", "-bso1", "-bse1",
           "-bsp1" if on_progress else "-bsp0", *ask, *args[1:]]
    try:
        proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, cwd=cwd,
                                env=child_env(),
                                stdin=subprocess.PIPE if typed else subprocess.DEVNULL,
                                creationflags=NO_WINDOW)
    except OSError as e:
        return Run(2, f"ERROR: 7-Zip could not start ({plain_error(e)})")
    out, raw = Output(on_progress), []
    with proc:
        if on_start:
            on_start(proc)
        if typed:
            try:
                proc.stdin.write(typed.encode())
                proc.stdin.close()
            except OSError:      # it ended before it asked
                pass
        while chunk := proc.stdout.read1(65536):
            raw.append(chunk) if args[0] == "l" else out.feed(chunk)
    out.feed(b"", end=True)
    text = (b"".join(raw).decode("utf-8", "replace").replace("\r\n", "\n") if raw
            else "\n".join(out.lines))
    code = proc.returncode
    if code == 2 and out.links and not out.errors:
        code = int(any(ln.startswith("WARNING") for ln in out.lines))
    return Run(code, text, list(out.broken), out.skipped, out.links, out.errors)


def reason(text):
    """What went wrong, in plain words. File names are left out: they must not decide."""
    lines = [ln[:m.start(1)] if (m := BROKEN_FILE.search(ln)) else ln for ln in text.splitlines()]
    low = "\n".join(lines).lower()
    for pattern, words in REASONS:
        if re.search(pattern, low):
            return words
    for i, line in enumerate(lines):
        if "error" in line.lower():
            detail = line.split(":", 1)[-1].strip() or " ".join(lines[i + 1:i + 2]).strip()
            return f"7-Zip stopped: {detail}" if detail else "7-Zip could not do it"
    return "7-Zip could not do it"


def parse_list(text):
    """The files and folders in a detailed 7-Zip list."""
    entries = []
    for block in text.split("\n----------\n", 1)[-1].split("\n\n"):
        info = dict(ln.split(" = ", 1) for ln in block.splitlines() if " = " in ln)
        if "Path" not in info:
            continue
        try:
            changed = datetime.fromisoformat(info.get("Modified", "")[:19]).timestamp()
        except (ValueError, OSError, OverflowError):
            changed = 0.0
        entries.append(Entry(
            info["Path"], int(info.get("Size") or 0),
            info.get("Folder") == "+" or info.get("Attributes", "").startswith("D"),
            info.get("Encrypted") == "+", info.get("Block", ""),
            int(info.get("Packed Size") or 0), "Copy" in info.get("Method", ""),
            bool(TELLING.search(info.get("Method", ""))), changed))
    return entries


def own_folder(entries, name):
    """Most archives hold one folder with their own name. Then this is its name, as it is written
    there: it needs no other folder around it."""
    top = re.split(r"[\\/]" if os.name == "nt" else "/", entries[0].path)[0] if entries else ""
    inside = (top + "/", top + os.sep)
    return top if top.casefold() == name.casefold() and all(
        e.path.startswith(inside) or e.folder and e.path == top for e in entries) else ""


def read_list(seven, a, first, password="", on_start=None):
    """Read what is inside an archive. False if it could not be read (a wrong password?)."""
    r = run_7z(seven, ["l", "-slt", str(first)], password, on_start=on_start)
    if r.code in (0, 1):
        a.entries = parse_list(r.text)
        files = [e for e in a.entries if not e.folder]
        a.files, a.unpacked = len(files), sum(e.size for e in files)
        a.top = own_folder(a.entries, a.name)
        a.locked = a.hidden or any(e.locked for e in files)
        return True
    if NEEDS_PASSWORD.search(r.text) or names_locked(a):
        a.locked = a.hidden = True           # even the file names are hidden
    else:
        a.problem = reason(r.text)
        if a.problem in (DAMAGED, INCOMPLETE, NO_ARCHIVE):
            a.problem = damaged_list(a) or a.problem
    return False


def damaged_list(a):
    """Which part keeps 7-Zip from reading the list of files? "" for other kinds of archives."""
    kind, split = kind_of(a.first), len(a.layout) > 1
    if kind != "7z" and (kind or not called_archive(a.base)):
        return ""
    if not signpost(a.first):
        return (f"The first part ({a.first.name}) is damaged. Nothing can be extracted until you "
                "download it again" if split else "This archive is damaged. Download it again")
    if not split:
        return "The list of files in this archive is damaged. Download it again"
    names = parts_at(a, *list_place(a))
    what = f"the last part ({names[0]})" if names == [a.layout[-1][0]] else " and ".join(names)
    return (f"The list of files is damaged. It is in {what}: download "
            f"{'that one' if len(names) == 1 else 'them'} again")


def probe(seven, a, password="", on_start=None):
    """Fill in the files inside, their size and whether a password is needed."""
    if a.problem:
        return
    try:
        with openable(a) as first:
            read_list(seven, a, first, password, on_start)
    except OSError as e:
        a.problem = f"Parts are missing, and nothing could be rescued: {plain_error(e)}"


def volumes(out_file):
    """The parts of the split archive out_file that are on the disk."""
    try:
        numbers = numbered_sets(os.listdir(out_file.parent)).get((out_file.name, 3), [])
    except OSError:
        return []
    return [out_file.with_name(part_name(out_file.name, 3, n)) for n in numbers if n]


def name_sources(sources):
    """What to give 7-Zip, and the folder to run it in. Two folders called "photos" would clash
    in the archive; seen from the folder they share, they are a/photos and b/photos."""
    paths = [Path(s).resolve() if Path(s).is_symlink() else Path(s).absolute() for s in sources]
    if len({p.name.casefold() for p in paths}) == len(paths):
        return [str(p) for p in paths], None
    try:
        shared = os.path.commonpath([p.parent for p in paths])
    except ValueError:       # Windows: on different drives
        raise OSError("Two of the chosen items have the same name. Rename one, or pack them "
                      "separately") from None
    return [os.path.relpath(p, shared) for p in paths], shared


# ---------------------------------------------------------------- what will it take?
def time_left(seconds):
    hours, minutes = divmod(round(seconds / 60), 60)
    if seconds < 60:
        return "less than a minute left"
    if not hours:
        return f"about {minutes} min left"
    return f"about {hours} h {minutes} min left" if minutes else f"about {hours} h left"


class Pace:
    """Speed and time left, judged by the last 20 seconds."""

    def __init__(self, total):
        self.total, self.seen = total, deque()

    def at(self, pct, now):
        self.seen.append((now, pct))
        while len(self.seen) > 4 and now - self.seen[1][0] > 20:
            self.seen.popleft()
        then, before = self.seen[0]
        if now - then < 3 or pct <= before:
            return ""
        speed = (pct - before) / (now - then)
        words = [f"{human(self.total * speed / 100)}/s"] if self.total else []
        return ", ".join(words + [time_left((100 - pct) / speed)])


def measure(path, stop=lambda: False):
    """(files, bytes, links) at a path. Links inside it are counted, not followed."""
    files = size = links = 0
    todo = [os.path.realpath(path)]
    while todo and not stop():
        at = todo.pop()
        try:
            if not os.path.isdir(at):
                files, size = files + 1, size + os.path.getsize(at)
                continue
            with os.scandir(at) as inside:
                for e in inside:
                    if e.is_symlink():
                        links += 1
                    elif e.is_dir(follow_symlinks=False):
                        todo.append(e.path)
                    else:
                        files, size = files + 1, size + e.stat(follow_symlinks=False).st_size
        except OSError:      # not readable: 7-Zip will say so when it packs
            pass
    return files, size, links


def parts_needed(size, files, part_size):
    """How many parts it takes without compression. The list of files needs some room too."""
    return -(-(size + 150 + 60 * files) // part_size)


def bad_name(name, windows=os.name == "nt"):
    """Why this can't be the name of a file, or "" if it can."""
    if name in (".", "..") or "\0" in name or "/" in name:
        return "The name can't contain /" if "/" in name else "Choose another name"
    if windows and (m := re.search(r'[<>:"\\|?*\x01-\x1f]', name)):
        return f"The name can't contain {m[0]}"
    if windows and re.match(r"(con|prn|aux|nul|com\d|lpt\d)(\.|$)", name, re.IGNORECASE):
        return "Windows keeps this name for itself. Choose another one"
    return ""


def there_now(folder):
    """The folder, or the nearest one above it that exists already."""
    while not os.path.exists(folder) and folder != folder.parent:
        folder = folder.parent
    return folder


def can_write(folder):
    return os.access(there_now(folder), os.W_OK | os.X_OK)


def space(needs):
    """(needed, free) on the disk where it gets tightest, from [(folder, bytes)]. None = not known."""
    disks = {}
    for folder, size in needs:
        folder = there_now(folder)
        try:
            disk, free = os.stat(folder).st_dev, shutil.disk_usage(folder).free
        except OSError:
            continue
        disks[disk] = (disks.get(disk, (0, 0))[0] + size, free)
    return max(disks.values(), key=lambda d: d[0] - d[1], default=None)


# ---------------------------------------------------------------- small widgets
def label(text="", tone="text", scale=1.0, weight=None, wrap=False, kind=QLabel):
    w = kind(text)
    w.setTextFormat(Qt.TextFormat.PlainText)      # a file can be called "<b>.txt"
    w.setProperty("tone", tone)
    set_font(w, scale, weight)
    w.setWordWrap(wrap)
    return w


def set_font(w, scale=1.0, weight=None, mono=False):
    f = QFontDatabase.systemFont(QFontDatabase.SystemFont.FixedFont) if mono else w.font()
    f.setPointSizeF(QApplication.font().pointSizeF() * scale)
    if weight:
        f.setWeight(QFont.Weight(weight))
    if hasattr(f, "setFeature"):                  # figures of one width don't jump (Qt 6.7)
        f.setFeature(QFont.Tag("tnum"), 1)
    w.setFont(f)
    return f


def restyle(w, **properties):
    """Change what the style sheet looks at."""
    for name, value in properties.items():
        w.setProperty(name, value)
    w.style().unpolish(w)
    w.style().polish(w)


def say(w, text, tone=None):
    """Show a text, or hide its label when there is none."""
    w.setText(text)
    w.setVisible(bool(text))
    if tone and w.property("tone") != tone:
        restyle(w, tone=tone)


def tip(w, text):
    w.setToolTip(f"<p style='white-space: pre-wrap'>{html.escape(text)}</p>" if text else "")


def plural(n, word):
    return f"{n:,} {word}" + ("" if n == 1 else "s")


def some(names, most=4):
    """The first few names, and how many more there are."""
    return ", ".join(names[:most]) + (f" and {len(names) - most:,} more" if len(names) > most else "")


class Elided(QLabel):
    """One line that is shortened in the middle when there is no room for all of it."""

    def minimumSizeHint(self):
        return QSize(48, super().minimumSizeHint().height())

    def paintEvent(self, _):
        p = QPainter(self)
        p.setPen(QColor(C[self.property("tone")]))
        text = self.fontMetrics().elidedText(self.text(), Qt.TextElideMode.ElideMiddle, self.width())
        p.drawText(self.rect(), Qt.AlignmentFlag.AlignVCenter | Qt.AlignmentFlag.AlignLeft, text)

    def event(self, e):
        if e.type() == QEvent.Type.ToolTip:
            tip(self, self.text() if self.sizeHint().width() > self.width() else "")
        return super().event(e)


class Icon(QWidget):
    def __init__(self, name, tone="soft"):
        super().__init__()
        self.name, self.tone = name, tone
        self.setFixedSize(18, 18)

    def paintEvent(self, _):
        draw_icon(QPainter(self), self.name, C[self.tone], self.rect())


class Button(QPushButton):
    """Shows a ring when it is reached with the keyboard, not when it is clicked."""

    def __init__(self, text="", name="", icon="", tone="soft"):
        super().__init__(text)
        self.setObjectName(name)
        self.setCursor(Qt.CursorShape.PointingHandCursor)
        self.icon_name, self.tone = icon, tone
        self.dress()

    def dress(self):
        """Give the icon the colour of the theme."""
        if self.icon_name:
            icon, room = QIcon(), 6 if self.text() else 0      # some room before the text
            for scale in (1, 2, 3):
                image = QPixmap((18 + room) * scale, 18 * scale)
                image.fill(Qt.GlobalColor.transparent)
                p = QPainter(image)
                draw_icon(p, self.icon_name, C[self.tone], QRectF(0, 0, 18 * scale, 18 * scale))
                p.end()
                image.setDevicePixelRatio(scale)
                icon.addPixmap(image)
            self.setIcon(icon)
            self.setIconSize(QSize(18 + room, 18))

    def keyPressEvent(self, e):
        if e.key() in (Qt.Key.Key_Return, Qt.Key.Key_Enter):
            self.click()                          # Qt itself only takes the space bar
        else:
            super().keyPressEvent(e)

    def focusInEvent(self, e):
        keys = (Qt.FocusReason.TabFocusReason, Qt.FocusReason.BacktabFocusReason)
        restyle(self, ring=e.reason() in keys)
        super().focusInEvent(e)

    def focusOutEvent(self, e):
        restyle(self, ring=False)
        super().focusOutEvent(e)


def row(into, margins=0, spacing=12, kind=QHBoxLayout):
    """A row in a widget or in another layout. It has its place before anything is put in it: a
    widget without a place would open as a window of its own."""
    lay = kind(into) if isinstance(into, QWidget) else kind()
    if isinstance(into, QLayout):
        into.addLayout(lay)
    lay.setContentsMargins(*[margins] * 4)
    lay.setSpacing(spacing)
    return lay


def column(into, margins=0, spacing=12):
    return row(into, margins, spacing, QVBoxLayout)


def status(icon, text, tone):
    w = QWidget()
    lay = row(w, 0, 8)
    lay.addWidget(Icon(icon, tone))
    lay.addWidget(label(text, tone))
    return w


def card(spacing=12):
    w = QFrame()
    w.setObjectName("card")
    return w, column(w, 16, spacing)


class Snug(QScrollArea):
    """Only as tall as what is in it. It scrolls when there is no room for all of that."""

    def eventFilter(self, w, e):
        if e.type() in (QEvent.Type.LayoutRequest, QEvent.Type.Resize) and w is self.widget():
            lay = w.layout()
            tall = lay.heightForWidth(w.width()) if lay.hasHeightForWidth() else lay.sizeHint().height()
            self.setMaximumHeight(max(tall, 1))
        return super().eventFilter(w, e)


def scroll_of(widget, kind=QScrollArea):
    s = kind()
    s.setWidgetResizable(True)
    s.setHorizontalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff)
    s.setFocusPolicy(Qt.FocusPolicy.NoFocus)
    s.setWidget(widget)
    return s


def clear(lay):
    while lay.count():
        if w := lay.takeAt(0).widget():
            w.hide()
            w.deleteLater()


def animation(parent, on_value, ms):
    a = QVariantAnimation(parent)
    curve = QEasingCurve(QEasingCurve.Type.BezierSpline)       # quick start, soft end
    curve.addCubicBezierSegment(QPointF(0.22, 1), QPointF(0.36, 1), QPointF(1, 1))
    a.setEasingCurve(curve)
    a.setDuration(ms)
    a.valueChanged.connect(on_value)
    return a


def glide(anim, start, end):
    anim.stop()
    anim.setStartValue(float(start))
    anim.setEndValue(float(end))
    anim.start()


def confirm(parent, title, text, yes=""):
    """Ask before something that can't be undone: the button says what will happen. Without yes
    it is only a message."""
    box = QDialog(parent)
    box.setWindowTitle(APP_NAME)
    lay = column(box, 24, 12)
    lay.addWidget(label(title, scale=1.2, weight=500, wrap=True))
    words = label(text, "soft", wrap=True)
    words.setMinimumWidth(400)
    words.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
    lay.addWidget(words)
    lay.addSpacing(12)
    foot = row(lay, spacing=8)
    foot.addStretch()
    no = Button("Cancel" if yes else "Close")
    no.clicked.connect(box.reject)
    foot.addWidget(no)
    if yes:
        go = Button(yes, "primary")
        go.clicked.connect(box.accept)
        foot.addWidget(go)
    no.setFocus(Qt.FocusReason.TabFocusReason)          # with a ring: Enter presses this one
    good = box.exec() == QDialog.DialogCode.Accepted
    box.deleteLater()
    return good


class About(QDialog):
    """What this app is, what is in it, and under which licences."""

    def __init__(self, seven, parent=None):
        super().__init__(parent)
        self.setWindowTitle("About")
        lay = column(self, 24, 12)
        lay.addWidget(label(APP_NAME, scale=1.3, weight=500))
        lay.addWidget(label(f"Version {VERSION}", "soft"))
        lay.addSpacing(4)
        engine = name_of(seven).replace("-", "\u2011")       # no line may end inside of "7-Zip"
        for text in ("Everything stays on this computer: the app never goes online",
                     "It is free and open source, under the MIT licence",
                     f"{engine} by Igor Pavlov does the work (GNU LGPL, parts of it with the unRAR "
                     "restriction). The window is made with Qt for Python (GNU LGPL)."):
            words = label(text, "soft", wrap=True)
            words.setMinimumWidth(440)
            lay.addWidget(words)
        lay.addSpacing(8)
        foot = row(lay, spacing=16)
        links = [("Source code", HOMEPAGE), ("Report a problem", f"{HOMEPAGE}/issues")]
        texts = app_file(("7-zip-license.txt",), ("licenses", "android/app/src/main/assets/licenses"))
        if texts:
            links.append(("Licences", Path(texts).parent))
        for text, target in links:
            b = Button(text, "link")
            b.clicked.connect(lambda _=False, t=target: open_path(t))
            foot.addWidget(b)
        foot.addStretch()
        close = Button("Close")
        close.clicked.connect(self.accept)
        foot.addWidget(close)
        close.setFocus(Qt.FocusReason.TabFocusReason)


def tell(text):
    confirm(QApplication.activeWindow(), "Something unexpected went wrong", text)


TOLD = set()


def unexpected(kind, error, trace):
    """An error nobody thought of. It would only be printed where nobody looks, and the window
    would go on half done."""
    sys.__excepthook__(kind, error, trace)
    line = traceback.extract_tb(trace)[-1].lineno if trace else 0
    what = f"{kind.__name__}: {error} (line {line})"
    if what not in TOLD:                 # one while drawing would come back many times a second
        TOLD.add(what)
        QTimer.singleShot(0, lambda: tell(
            f"{what}\n\nPlease report it at github.com/atanucsejgec/split-7z-studio/issues. Until you "
            "start the app again, it may not work as it should."))


def open_path(path):
    """Opens a file, a folder or a web page with the program the system has for it."""
    if getattr(sys, "frozen", False) and sys.platform.startswith("linux"):
        try:                 # the packaged app's libraries would confuse the file manager
            subprocess.Popen(["xdg-open", str(path)], env=clean_env(), start_new_session=True,
                             stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                             stderr=subprocess.DEVNULL)
            return
        except OSError:
            pass
    web = str(path).startswith("https://")
    QDesktopServices.openUrl(QUrl(path) if web else QUrl.fromLocalFile(str(path)))


class Strip(QWidget):
    """Every part of an archive, drawn to scale: there, missing, cut short or damaged. It is the
    progress bar too. The numbers under it are the ones on the files."""
    LEAST, GAP = 5, 3           # the smallest part that can still be seen, and what is between two

    def __init__(self, tall=10):
        super().__init__()
        self.tall, self.parts = tall, []
        self.target = self.done = 0.0
        self.anim = animation(self, self._move, 300)
        self.small = set_font(self, 0.8, mono=True)
        self.setSizePolicy(QSizePolicy.Policy.Expanding, QSizePolicy.Policy.Fixed)
        self.setAccessibleName("Parts of the archive")

    def show_parts(self, parts, done=0.0):
        self.anim.stop()
        self.parts, self.target, self.done = parts, done, done
        numbered = len(parts) > 1 and any(p.number for p in parts)
        self.setFixedHeight(self.tall + (self.fontMetrics().height() + 4 if numbered else 0))
        wrong = [f"{p.number or p.name} is {PART_WORDS[p.state]}" for p in parts if p.state != "there"]
        self.setAccessibleDescription(", ".join([plural(len(parts), "part")] + wrong[:20]))
        self.update()

    def progress(self):
        return self.target

    def set_progress(self, share):
        self.target = min(max(share, 0.0), 1.0)
        glide(self.anim, self.done, self.target)

    def _move(self, value):
        self.done = value
        self.update()

    def boxes(self):
        parts = grouped(self.parts, (self.width() + self.GAP) // (self.LEAST + self.GAP))
        total, room = sum(p.size for p in parts) or 1, self.width() - self.GAP * (len(parts) - 1)
        tiny = [p.size * room < self.LEAST * total for p in parts]
        rest = room - self.LEAST * sum(tiny)
        big = sum(p.size for p, t in zip(parts, tiny) if not t) or 1
        x, found = 0.0, []
        for p, t in zip(parts, tiny):
            w = self.LEAST if t else p.size / big * rest
            found.append((p, QRectF(x, 0, w, self.tall)))
            x += w + self.GAP
        return found

    def paintEvent(self, _):
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        boxes = self.boxes()
        reached = self.done * sum(part.size for part, _ in boxes)
        for part, box in boxes:
            shape, r = QPainterPath(), min(3 if self.tall < 20 else 5, box.width() / 2)
            shape.addRoundedRect(box, r, r)
            there = QRectF(box.x(), 0, box.width() * part.there, box.height())
            if part.state == "damaged":
                p.fillPath(shape, QColor(C["bad"]))
                p.save()
                p.setClipPath(shape)
                p.setPen(QPen(QColor(C["card"]), 2))         # split in two: not only by colour
                middle, lean = box.center(), box.height() / 3
                p.drawLine(QPointF(middle.x() - lean, box.bottom()), QPointF(middle.x() + lean, 0))
                p.restore()
            elif part.state != "missing":
                p.save()
                p.setClipPath(shape)
                p.fillRect(there, QColor(C["part"]))
                share = min(max(reached / (part.size or 1), 0.0), 1.0)
                p.fillRect(QRectF(box.x(), 0, min(box.width() * share, there.width()), box.height()),
                           QColor(C["fill"]))
                p.restore()
            if part.state in ("missing", "short", "doubtful"):
                p.setPen(QPen(QColor(C["bad" if part.state == "doubtful" else "warn"]), 1.5))
                p.setBrush(Qt.BrushStyle.NoBrush)
                p.drawRoundedRect(box.adjusted(0.75, 0.75, -0.75, -0.75), r, r)
            reached -= part.size
        if boxes and self.height() > self.tall:
            self._draw_numbers(p, boxes)

    def _draw_numbers(self, p, boxes):
        """The first, the last, and every part something is wrong with, as far as there is room."""
        p.setFont(self.small)
        fm, taken = p.fontMetrics(), []
        wrong = [b for b in boxes if b[0].state != "there"]
        for part, box in wrong + [boxes[0], boxes[-1]]:
            w = fm.horizontalAdvance(part.number)
            x = min(max(box.center().x() - w / 2, 0), self.width() - w)
            if part is boxes[0][0] or part is boxes[-1][0]:
                x = 0 if part is boxes[0][0] else self.width() - w
            if all(x > end + 8 or x + w < start - 8 for start, end in taken):
                taken.append((x, x + w))
                p.setPen(QColor(C[{"there": "muted", "damaged": "bad", "doubtful": "bad"}.get(part.state, "warn")]))
                p.drawText(QPointF(x, self.tall + 4 + fm.ascent()), part.number)

    def event(self, e):
        if e.type() == QEvent.Type.ToolTip:
            at = next((part for part, box in self.boxes()
                       if box.left() <= e.pos().x() <= box.right() + self.GAP), None)
            tip(self, f"{at.name}, {human(at.size)}, {PART_WORDS[at.state]}" if at else "")
        return super().event(e)


class Crates(QWidget):
    """Three parts that are one archive, like the crates in the app's icon. When files are held
    over the window they close up (to open an archive) or come apart (to make one)."""
    HALF, THICK, GAP = 60, 26, 12

    def __init__(self, apart):
        super().__init__()
        self.rest = self.gap = 1.0 if apart else 0.0
        self.anim = animation(self, self._move, 220)
        self.setFixedSize(self.HALF * 2 + 4, self.HALF + (self.THICK + self.GAP) * 3)

    def react(self, on):
        glide(self.anim, self.gap, 1 - self.rest if on else self.rest)

    def _move(self, value):
        self.gap = value
        self.update()

    def paintEvent(self, _):
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        w, h, t = self.HALF, self.HALF / 2, self.THICK
        step, blue = t + self.GAP * self.gap, QColor(C["fill"])
        cx, top = self.width() / 2, (self.height() - 2 * h - t - 2 * step) / 2 + h
        f = QFontDatabase.systemFont(QFontDatabase.SystemFont.FixedFont)
        f.setPixelSize(14)
        f.setWeight(QFont.Weight.DemiBold)
        p.setFont(f)
        for i in (2, 1, 0):                    # from the lowest up
            y = top + i * step
            left, front = QPointF(cx - w, y), QPointF(cx, y + h)
            right, back, down = QPointF(cx + w, y), QPointF(cx, y - h), QPointF(0, t)
            p.setPen(QPen(QColor(C["card"]), 1.5, j=Qt.PenJoinStyle.RoundJoin))
            for colour, corners in ((blue.lighter(128), (left, back, right, front)),
                                    (blue, (left, front, front + down, left + down)),
                                    (blue.darker(128), (front, right, right + down, front + down))):
                p.setBrush(colour)
                p.drawPolygon(QPolygonF(corners))
            p.save()
            p.setTransform(QTransform(1, 0.5, 0, 1, left.x(), left.y()), True)
            p.setPen(QColor("#ffffff"))
            p.drawText(QRectF(10, 0, w, t), Qt.AlignmentFlag.AlignVCenter, f".00{i + 1}")
            p.restore()


class Steps(QWidget):
    """Where you are: the four steps of a job."""
    EXTRACT = ("Choose", "Check", "Extract", "Done")
    CREATE = ("Choose", "Options", "Pack", "Done")
    ROW = 36

    def __init__(self):
        super().__init__()
        self.setFixedHeight(4 * self.ROW)
        self.setAccessibleName("Steps")
        self.show_step(0, False)

    def show_step(self, i, create):
        self.names, self.current = self.CREATE if create else self.EXTRACT, i
        self.setAccessibleDescription(f"Step {i + 1} of 4: {self.names[i]}")
        self.update()

    def paintEvent(self, _):
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        x, middle = 33, self.ROW / 2
        p.setPen(QPen(QColor(C["line"]), 2))
        p.drawLine(QPointF(x, middle), QPointF(x, middle + 3 * self.ROW))
        for i, name in enumerate(self.names):
            y, now = middle + i * self.ROW, i == self.current
            p.setPen(QPen(QColor(C["side"]), 6))              # the line stops short of the dot
            p.setBrush(QColor(C["accent" if now else "soft" if i < self.current else "hover"]))
            p.drawEllipse(QPointF(x, y), 7, 7)
            f = p.font()
            f.setWeight(QFont.Weight.Medium if now else QFont.Weight.Normal)
            p.setFont(f)
            p.setPen(QColor(C["text" if now else "muted"]))
            p.drawText(QRectF(x + 20, y - middle, self.width() - x - 20, self.ROW),
                       Qt.AlignmentFlag.AlignVCenter, name)


class DropZone(QFrame):
    """The place to drop things on. (The window itself takes the drop, wherever it lands.)"""

    def __init__(self, title, sub, folder_text, file_text, apart):
        super().__init__()
        self.setObjectName("drop")
        lay = row(self, 24, 0)
        lay.addStretch(1)
        self.crates = Crates(apart)
        lay.addWidget(self.crates)
        self.between = QSpacerItem(40, 0, QSizePolicy.Policy.Fixed)
        lay.addSpacerItem(self.between)
        side = column(lay, spacing=8)
        side.addStretch()
        side.addWidget(label(title, scale=1.2, weight=500))
        self.sub = label(sub, "soft", wrap=True)
        self.sub.setMinimumWidth(280)
        side.addWidget(self.sub)
        side.addSpacing(12)
        buttons = row(side, spacing=8)
        self.folder_btn, self.file_btn = Button(folder_text, "primary"), Button(file_text)
        buttons.addWidget(self.folder_btn)
        buttons.addWidget(self.file_btn)
        buttons.addStretch()
        side.addStretch()
        lay.addStretch(1)

    def make_small(self, on):
        """Leave the room to the list of what was chosen."""
        self.crates.setVisible(not on)
        self.between.changeSize(0 if on else 40, 0, QSizePolicy.Policy.Fixed)
        self.layout().invalidate()
        self.sub.setVisible(not on)
        self.setMaximumHeight(120 if on else 16777215)

    def react(self, on):
        restyle(self, hot=on)
        self.crates.react(on)


class ArchiveCard(QFrame):
    """An archive in the list: what it is, its parts, and what is wrong or what came out."""
    changed = Signal()

    def __init__(self, a, result="", many=False, show_folder=False):
        """result: "" before a job, "extract" or "test" after it."""
        super().__init__()
        self.setObjectName("card")
        self.a, self.result, self.show_folder = a, result, show_folder
        lay = column(self, spacing=8)
        lay.setContentsMargins(16, 12, 16, 12)
        head = row(lay)
        self.tick = QCheckBox()
        self.tick.setFixedWidth(20)
        self.tick.setAccessibleName(f"Extract {a.name}")
        self.tick.setChecked(not a.problem)
        self.tick.setEnabled(not a.problem)
        self.tick.toggled.connect(lambda _: self.changed.emit())
        head.addWidget(self.tick)
        self.tick.setVisible(many and not result)
        head.addWidget(label(a.name, scale=1.07, weight=500, kind=Elided), 1)
        head.addWidget(status(*(self._outcome() if result else self._state())))
        self.strip = Strip()
        self.strip.show_parts(parts_of(a), 1.0 if a.result in ("ok", "partial") else 0.0)
        lay.addWidget(self.strip)
        self.strip.setVisible(len(a.layout) > 1)
        foot = row(lay)
        self.meta = label("", "soft", kind=Elided)
        foot.addWidget(self.meta, 1)
        self.choose = Button("Choose files", "link")
        foot.addWidget(self.choose)
        self.choose.setVisible(not result and not a.problem and (a.files > 1 or a.hidden))
        self.copy = Button("Copy names", "link")
        tip(self.copy, "Copy the names of the parts to download again")
        self.copy.clicked.connect(self._copy)
        foot.addWidget(self.copy)
        self.copy.setVisible(bool(self.to_download()))
        if result == "extract" and a.result in ("ok", "partial") and a.out:
            b = Button("Open")
            b.setAccessibleName(f"Open {a.name}")
            b.clicked.connect(lambda: open_path(a.out))
            foot.addWidget(b)
        self.note = label("", "soft", wrap=True)
        self.note.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
        lay.addWidget(self.note)
        say(self.note, self._result_note() if result else self._note())
        self.refresh()

    def refresh(self):
        a = self.a
        if self.result:
            text = str(a.out) if self.result == "extract" and a.result in ("ok", "partial") else ""
        else:
            bits = [f"{plural(len(a.parts), 'part')}, {human(a.size)}" if len(a.layout) > 1 else
                    f"{human(a.size)} packed"]
            if a.files:
                size = a.unpacked if a.chosen is None else sum(
                    e.size for e in a.entries if e.path in a.chosen)
                files = plural(a.files, "file")
                bits.insert(0, f"{files if a.chosen is None else f'{a.wanted:,} of {files}'}, "
                               f"{human(size)} unpacked")
            if self.show_folder:
                bits.append(f"in {a.first.parent.name}")
            text = " · ".join(bits)
        self.meta.setText(text)

    def to_download(self):
        """The parts that are not there, not whole or damaged, in their order."""
        wrong = set(self.a.missing + self.a.short + self.a.suspects)
        return [name for name, _ in self.a.layout if name in wrong] if len(self.a.layout) > 1 else []

    def _copy(self):
        QApplication.clipboard().setText("\n".join(self.to_download()))
        self.copy.setText("Copied")

    def _state(self):
        a = self.a
        if a.problem:
            return "cross", "Can't be extracted", "bad"
        if a.missing or a.short:
            words = " or ".join(["missing"] * bool(a.missing) + ["cut short"] * bool(a.short))
            return "alert", f"{plural(len(a.missing + a.short), 'part')} {words}", "warn"
        return ("lock", "Needs a password", "soft") if a.locked else ("check", "Ready", "ok")

    def _note(self):
        a = self.a
        if a.problem or not a.missing + a.short:
            return a.problem
        gaps = []
        for names, words in ((a.missing, "Missing"), (a.short, "Cut short")):
            if names:
                more = f" and {len(names) - 8} more" if len(names) > 8 else ""
                gaps.append(f"{words}: {', '.join(map(ending, names[:8]))}{more}")
        if not a.files:
            return ". ".join(gaps + ["The files in the other parts can still be saved"])
        lost, certain = at_risk(a)
        return ". ".join(gaps + [f"{'' if certain else 'At least '}{a.files - len(lost):,} of "
                                 f"{plural(a.files, 'file')} can still be saved whole"])

    def _outcome(self):
        a = self.a
        if a.result == "ok":
            return "check", "No errors" if self.result == "test" else "Extracted", "ok"
        if a.result == "partial":
            words = "without errors" if self.result == "test" else "saved whole"
            return "alert", f"{a.saved:,} of {plural(a.wanted, 'file')} {words}", "warn"
        return ("cross", "Skipped", "soft") if a.result == "skip" else ("cross", "Failed", "bad")

    def _result_note(self):
        a = self.a
        if a.result != "partial":
            gone = "The parts were deleted" if len(a.parts) > 1 else "The archive was deleted"
            return a.message or self._links() or (gone if a.deleted else "")
        lines = [f"Damaged: {some([Path(x).name for x in a.damaged])}"]
        if a.out and (a.out / REPORT).exists():
            lines[0] += f". The whole list is in {REPORT}"
        parts, maybe = self.to_download(), self.a.suspects if self.a.unsure else []
        if sure := [ending(n) for n in parts if n not in maybe]:
            lines.append(f"Download again: {some(sure, 8)}")
        if len(maybe) == 1 and parts:
            lines.append(f"Probably damaged: {ending(maybe[0])}. Download that one again first")
        elif maybe and parts:
            lines.append(f"One of these parts is damaged: {some(list(map(ending, maybe)), 8)}")
        return "\n".join(lines + [self._links()] * bool(self.a.left_out))

    def _links(self):
        links = self.a.left_out
        return links and (f"{plural(len(links), 'link')} left out, because there is no file in the "
                          f"folder behind {'it' if len(links) == 1 else 'them'}: {some(links)}") or ""


class FilePicker(QDialog):
    """Choose which files of an archive to extract."""

    def __init__(self, a, parent=None):
        super().__init__(parent)
        self.a = a
        self.setWindowTitle("Choose files")
        self.resize(680, 560)
        lay = column(self, 24, 16)
        lay.addWidget(label(a.name, scale=1.3, weight=500, kind=Elided))
        tools = row(lay, spacing=8)
        self.search = QLineEdit()
        self.search.setPlaceholderText("Search")
        self.search.setAccessibleName("Search the files")
        self.search.setClearButtonEnabled(True)
        self.search.textChanged.connect(self._filter)
        self.all, self.none = Button("Select all"), Button("Select none")
        self.all.clicked.connect(lambda: self._tick(True))
        self.none.clicked.connect(lambda: self._tick(False))
        tools.addWidget(self.search, 1)
        tools.addWidget(self.all)
        tools.addWidget(self.none)
        self.tree = QTreeWidget()
        self.tree.setAccessibleName("Files in the archive")
        self.tree.setColumnCount(2)
        self.tree.setHeaderHidden(True)
        self.tree.setUniformRowHeights(True)
        self.tree.header().setStretchLastSection(False)
        self.tree.header().setSectionResizeMode(0, QHeaderView.ResizeMode.Stretch)
        self.tree.header().setSectionResizeMode(1, QHeaderView.ResizeMode.ResizeToContents)
        lay.addWidget(self.tree, 1)
        foot = row(lay, spacing=8)
        self.summary = label("", "soft")
        foot.addWidget(self.summary, 1)
        cancel, self.ok = Button("Cancel"), Button("Use these files", "primary")
        cancel.clicked.connect(self.reject)
        self.ok.clicked.connect(self.accept)
        foot.addWidget(cancel)
        foot.addWidget(self.ok)
        if at_risk(a)[0]:
            lay.insertWidget(3, status("alert", "Files in this colour lie in a missing part and may "
                                       "come out damaged", "warn"))
        self.later = QTimer(self, singleShot=True, interval=0)      # one tick can change thousands
        self.later.timeout.connect(self._count)
        self._fill()
        self.tree.itemChanged.connect(lambda *_: self.later.start())
        self._count()

    def keyPressEvent(self, e):
        """Enter after a search must not close the list: every file would still be ticked."""
        if e.key() not in (Qt.Key.Key_Return, Qt.Key.Key_Enter):
            super().keyPressEvent(e)

    def _fill(self):
        self.items, self.folders, tops = [], {}, []
        lost, _ = at_risk(self.a)
        can_tick = Qt.ItemFlag.ItemIsEnabled | Qt.ItemFlag.ItemIsSelectable | Qt.ItemFlag.ItemIsUserCheckable

        def add(under, name, size=""):
            item = QTreeWidgetItem([name, size])
            item.setFlags(can_tick)
            item.setTextAlignment(1, Qt.AlignmentFlag.AlignRight | Qt.AlignmentFlag.AlignVCenter)
            item.setForeground(1, QColor(C["muted"]))
            under.addChild(item) if under else tops.append(item)
            return item

        def folder(parts):
            if parts and parts not in self.folders:
                self.folders[parts] = item = add(folder(parts[:-1]), parts[-1])
                item.setFlags(can_tick | Qt.ItemFlag.ItemIsAutoTristate)
            return self.folders.get(parts)

        for e in sorted(self.a.entries, key=lambda e: natural(e.path)):
            if not e.folder:
                parts = Path(e.path).parts
                item = add(folder(parts[:-1]), parts[-1] if parts else e.path, human(e.size))
                on = self.a.chosen is None or e.path in self.a.chosen
                item.setCheckState(0, Qt.CheckState.Checked if on else Qt.CheckState.Unchecked)
                if e.path in lost:
                    item.setForeground(0, QColor(C["warn"]))
                    item.setToolTip(0, "In a missing part: it may come out damaged")
                self.items.append((item, e))
        self.tree.addTopLevelItems(tops)
        if tops:
            tops[0].setSizeHint(0, QSize(0, 30))        # the others get the same height
        if len(self.items) <= 300:
            self.tree.expandAll()

    def _filter(self, text):
        text, shown = text.strip().casefold(), set()
        self.tree.setUpdatesEnabled(False)
        for item, e in self.items:
            show = text in e.path.casefold()
            item.setHidden(not show)
            folder = Path(e.path).parts[:-1] if show else ()
            while folder and folder not in shown:      # and every folder it is in
                shown.add(folder)
                folder = folder[:-1]
        for folder, item in self.folders.items():
            item.setHidden(folder not in shown)
        if text:
            self.tree.expandAll()
        self.tree.setUpdatesEnabled(True)

    def _tick(self, on):
        self.tree.blockSignals(True)
        for item, _ in self.items:
            if not item.isHidden():
                item.setCheckState(0, Qt.CheckState.Checked if on else Qt.CheckState.Unchecked)
        self.tree.blockSignals(False)
        self.tree.viewport().update()
        self._count()

    def _picked(self):
        return [e for item, e in self.items if item.checkState(0) == Qt.CheckState.Checked]

    def _count(self):
        picked = self._picked()
        self.summary.setText(f"{len(picked):,} of {plural(len(self.items), 'file')}, "
                             f"{human(sum(e.size for e in picked))}")
        self.ok.setEnabled(bool(picked))

    def chosen(self):
        """The paths of the ticked files. None = all of them."""
        picked = self._picked()
        return None if len(picked) == len(self.items) else {e.path for e in picked}


def natural(text):
    """Sorts "Lesson 2" before "Lesson 10"."""
    return [(int(t), "") if t.isdecimal() else (0, t) for t in re.split(r"(\d+)", text.casefold())]


# ---------------------------------------------------------------- background work
class Bridge(QObject):
    scanned = Signal(list, str)             # archives, what went wrong
    progress = Signal(int, str, int, int)   # overall %, archive name, index, count
    doing = Signal(str)                     # the file being worked on
    looked = Signal(object, str)            # archive, why its list of files could not be read
    finished = Signal(list, bool)           # archives, cancelled
    packed = Signal(object, bool)           # PackResult, cancelled


class Worker:
    def __init__(self, seven, bridge):
        self.seven, self.bridge = seven, bridge
        self.proc = None
        self.cancelled = False
        self.thread = None
        self.unfinished = set()     # folders of extractions that did not end well: may be reused
        self.known = []             # passwords that were right, for the next archive. Never saved

    def _start(self, job, *args):
        self.cancelled = False
        self.thread = threading.Thread(target=job, args=args, daemon=True)
        self.thread.start()

    def _started(self, proc):
        self.proc = proc
        if self.cancelled:          # cancelled in the moment before it started
            proc.terminate()

    def _call(self, args, password="", on_progress=None, cwd=None):
        return run_7z(self.seven, args, password, on_progress, self._started, cwd)

    def wait(self, seconds):
        """Wait for the job to end. False if it is still running after that time."""
        if self.thread:
            self.thread.join(seconds)
        return not (self.thread and self.thread.is_alive())

    def cancel(self):
        self.cancelled = True
        if self.proc and self.proc.poll() is None:
            self.proc.terminate()

    # ---- looking for archives
    def scan(self, targets):
        self._start(self._scan, targets)

    def _scan(self, targets):
        found, wrong = [], ""
        try:
            found = collect(targets, lambda: self.cancelled)
            for a in found:
                if not self.cancelled:
                    probe(self.seven, a, on_start=self._started)
        except Exception as e:      # whatever happens, the window must hear about it
            found, wrong = [], plain_error(e)
        self.bridge.scanned.emit(found, wrong)

    def look(self, a, password):
        """Read the list of files of an archive that hides it behind the password."""
        self._start(self._look, a, password)

    def _look(self, a, password):
        wrong = "Wrong password"
        try:
            with openable(a) as first:
                for p in dict.fromkeys([password] + self.known):
                    if p and read_list(self.seven, a, first, p, self._started):
                        wrong = ""
                        self.known = [p] + [k for k in self.known if k != p]
                        break
        except Exception as e:
            wrong = plain_error(e)
        self.bridge.looked.emit(a, wrong)

    # ---- extracting
    def extract(self, archives, password, out_root, delete, test, rescue, existing="new"):
        """password: one, or several to try. existing, when the folder for the files is already
        there: "new" makes another one, "replace" and "skip" are about the files in it."""
        passwords = [password] if isinstance(password, str) else list(password)
        self._start(self._extract_all, archives, passwords, out_root, delete, test, rescue, existing)

    def _extract_all(self, archives, passwords, out_root, delete, test, rescue, existing):
        todo = []
        for a in archives:
            a.result, a.message, a.deleted = "", "", False
            a.damaged, a.suspects, a.unsure, a.left_out = [], [], False, []
            if a.problem or (a.missing + a.short and not rescue):
                a.result = "skip"
                a.message = a.problem or "Skipped: missing " + ", ".join(a.missing + a.short)
            else:
                todo.append(a)
        total, before, used = sum(a.size for a in todo) or 1, 0, set()
        for i, a in enumerate(todo, 1):
            shown = [int(before * 100 / total)]
            self.bridge.progress.emit(shown[0], a.name, i, len(todo))

            def on_progress(pct, name, a=a, i=i, before=before, shown=shown):
                now = int((before + a.size * pct / 100) * 100 / total)
                if now > shown[0]:
                    shown[0] = now
                    self.bridge.progress.emit(now, a.name, i, len(todo))
                if name:
                    self.bridge.doing.emit(name)
            try:
                if self.cancelled:
                    a.result, a.message = "skip", "Cancelled"
                else:
                    self._extract(a, passwords, out_root, delete, test, existing, used, on_progress)
            except Exception as e:  # one bad archive must not stop the others
                a.result, a.message = "fail", plain_error(e)
            before += a.size
        self.bridge.progress.emit(100, "", len(todo), len(todo))
        self.bridge.finished.emit(archives, self.cancelled)

    def _extract(self, a, passwords, out_root, delete, test, existing, used, on_progress):
        started = time.time()
        with openable(a) as first, tempfile.TemporaryDirectory(prefix="split7z-") as lists:
            password = ""
            if a.locked:
                self.bridge.doing.emit("Checking the password")
                password = next((p for p in dict.fromkeys(passwords + self.known)
                                 if self._fits(a, first, p)), "")
                if not password:
                    a.result = "fail"
                    a.message = "Cancelled" if self.cancelled else (
                        "Wrong password, or the archive is damaged" if any(passwords) else "It needs a password")
                    return
                if password not in self.known:
                    self.known.insert(0, password)
            args = ["t" if test else "x", str(first)]
            if not test:
                a.out = self._out_folder(a, out_root, existing, used)
                fresh = not in_use(a.out)
                # the folder that 7-Zip starts from: the archive may bring this one itself
                base = a.out.parent if a.out.name == a.top else a.out
                args += [f"-o{base}", "-aos" if existing == "skip" else "-aoa"]
            if a.chosen is not None:
                args.append(name_list(lists, a.chosen))
            r = self._call(args, password, on_progress)
        flaw = self._only_files(a, r)
        if not test:
            self._tidy(a, base, r, existing, started, fresh)
        if r.code in (0, 1):
            a.result = "ok"
            one, whole = len(a.parts) == 1, "although every file came out whole"
            if delete and not test and not a.left_out:
                why = (f"{'it' if one else 'one of them'} is damaged, {whole}" if flaw else
                       "7-Zip gave a warning" if r.code == 1 else
                       "not every file was extracted" if a.wanted < a.files else "")
                if why:
                    a.message = f"The {'archive was' if one else 'parts were'} kept: {why}"
                else:
                    self._delete_parts(a)
            elif flaw:
                a.message = f"{'The archive' if one else 'One of the parts'} is damaged, {whole}"
        elif self.cancelled:
            a.result, a.message = "fail", "Cancelled"
        elif r.broken:      # the rest is whole, and a damaged video may still play
            a.result, a.damaged = "partial", sorted(r.broken)
            a.message = f"{a.saved} of {a.wanted} files saved, {len(a.damaged)} damaged"
            if not test:
                self._write_report(a)
        else:
            a.result, a.message = "fail", reason(r.text)
        if r.broken and not self.cancelled:
            self._find_damage(a, r.broken)
        if not test and a.result == "ok":
            self.unfinished.discard(a.out)

    @staticmethod
    def _only_files(a, run):
        """7-Zip also names the blocks that files were packed in, such as "#6". They are no files.
        True if nothing else is wrong: then every file came out whole."""
        blocks = {p for p in run.broken if re.fullmatch("#[0-9]+", p)} - {e.path for e in a.entries}
        run.broken = [p for p in run.broken if p not in blocks]
        if blocks and len(blocks) == run.errors:
            run.code = 1
        return bool(blocks) and run.code == 1

    @staticmethod
    def _tidy(a, base, run, existing, started, fresh):
        """What is still to do after 7-Zip has written the files."""
        if run.code not in (0, 1):
            remove_half_written(a, base, set(run.broken), started)
        a.left_out = make_links(base, a.out, run.links)
        if a.top and base == a.out:
            lift(a.out, a.top, existing)
        if run.code not in (0, 1) and fresh:
            for folder, _, _ in os.walk(a.out, topdown=False):
                try:
                    os.rmdir(folder)        # only the ones with nothing in them go
                except OSError:
                    pass

    def _find_damage(self, a, broken):
        """Which parts should be downloaded again? A checksum file next to them knows it exactly."""
        a.suspects, a.unsure = find_suspects(a, broken)
        sums, where = read_checksums(a), places(a)
        maybe = set().union(*(parts_with(a, path, where) for path in broken)) or set(sums)
        if maybe & set(sums):
            self.bridge.doing.emit("Checking the parts")
            wrong = [p.name for p in a.parts if p.name in maybe and p.name in sums
                     and checksum(p, sums[p.name][0], lambda: self.cancelled) != sums[p.name][1]]
            if wrong and not self.cancelled:
                a.suspects, a.unsure = wrong, False

    def _fits(self, a, first, password):
        """Is this the right password? Found out before anything is written to the disk."""
        if not password:
            return False
        if a.hidden:
            return read_list(self.seven, a, first, password, self._started)
        tried = quick_checks(a)
        return not tried or any(not self.cancelled and self._opens(e, first, password) for e in tried)

    def _opens(self, e, first, password):
        """Can this file be unpacked with the password? It may be damaged all the same: a wrong
        password stops the unpacking at once, so whatever gets further needs no other proof."""
        far = []

        def on_progress(pct, _):        # 7-Zip ends with 100%, whatever came out
            if e.telling and pct < 100 and pct * e.size > 100 * 4 * MB and not far:
                far.append(pct)
                self.proc.terminate()   # sure enough: the rest need not be read twice

        run = self._call(["t", str(first), "-i!" + e.path], password, on_progress)
        return run.code == 0 or bool(far) or e.telling and bool(
            re.search("^ERROR: CRC Failed", run.text, re.MULTILINE))

    def _out_folder(self, a, out_root, existing, used):
        """A folder for the files of this archive that has nobody else's files in it."""
        want = (Path(out_root) if out_root else a.first.parent) / a.folder
        out, n = want, 2
        while str(out).casefold() in used or (out.exists() and not out.is_dir()) or (
                existing == "new" and out not in self.unfinished and in_use(out)):
            out, n = want.with_name(f"{want.name} ({n})"), n + 1
        used.add(str(out).casefold())
        if out in self.unfinished:
            (out / REPORT).unlink(missing_ok=True)      # from the last try
        self.unfinished.add(out)
        return out

    @staticmethod
    def _delete_parts(a):
        sums = [a.first.with_name(n + end) for n in (a.base, a.first.name) for end in (".sfv", ".sha256")]
        for p in a.parts + sums:
            try:
                p.unlink(missing_ok=True)
            except OSError as e:
                what = "parts" if len(a.parts) > 1 else "archive"
                a.message = f"Extracted, but the {what} could not be deleted: {plain_error(e)}"
                return
        a.deleted = True

    @staticmethod
    def _write_report(a):
        try:
            (a.out / REPORT).write_text(
                "These files came from a missing or damaged part of the archive and are broken.\n"
                "They may not open. Download the missing or damaged part again and extract again "
                "to get them back.\n\n" + "\n".join(
                    p[len(a.top) + 1:] if a.top else p for p in a.damaged) + "\n", encoding="utf-8")
            a.message += f"  (listed in {REPORT})"
        except OSError:
            pass

    # ---- packing
    def pack(self, sources, out_file, password, encrypt_names, level, vol_bytes, replace=False,
             check=False, checksums=False):
        self._start(self._pack, sources, Path(out_file), password, encrypt_names, level, vol_bytes,
                    replace, check, checksums)

    def _pack(self, sources, out_file, password, encrypt_names, level, vol_bytes, replace, check,
              checksums):
        """The archive is made in a folder of its own and moved into place when it is complete:
        a stopped job leaves nothing behind, and an old archive is only replaced by a good one."""
        res, work = PackResult(out_file, locked=bool(password)), None
        try:
            old = old_files(out_file, vol_bytes, checksums)
            if old and not replace:
                raise OSError(f"{old[0].name} already exists in that folder")
            sources, cwd = name_sources(sources)
            work = Path(tempfile.mkdtemp(prefix=f"{out_file.name}.unfinished-", dir=out_file.parent))
            made, res.skipped = self._make(sources, cwd, work, out_file, password, encrypt_names,
                                           level, vol_bytes, 0.7 if check else 1)
            if len(made) == 1 and (out_file in old or not out_file.exists()):
                made = [made[0].rename(work / out_file.name)]       # one part is no split archive
            if check:
                res.checked = self._check(made[0], password, out_file.name)
            sums = self._write_checksums(made, work / f"{out_file.name}.sha256") if checksums else []
            for p in old:
                p.unlink(missing_ok=True)
            for p in made + sums:
                os.replace(p, out_file.with_name(p.name))
            res.parts = [out_file.with_name(p.name) for p in made]
            res.sizes = [p.stat().st_size for p in res.parts]
            res.size, res.ok = sum(res.sizes), True
            left = ["the check"] * (check and not res.checked) + ["the checksum file"] * (checksums and not sums)
            if left:
                res.message = f"The archive is complete. You stopped before {' and '.join(left)}"
        except Exception as e:
            res.message = "Cancelled" if self.cancelled else (
                str(e) if isinstance(e, PackError) else plain_error(e))
        if work:
            shutil.rmtree(work, ignore_errors=True)
        self.bridge.packed.emit(res, self.cancelled and not res.ok)

    def _progress(self, name, start, share):
        """Passes 7-Zip's 0-100% on as start to start + share of the whole job."""
        shown = [int(start * 100)]
        self.bridge.progress.emit(shown[0], name, 1, 1)

        def on_progress(pct, file):
            now = int(start * 100 + pct * share)
            if now > shown[0]:
                shown[0] = now
                self.bridge.progress.emit(now, name, 1, 1)
            if file:
                self.bridge.doing.emit(file)
        return on_progress

    def _make(self, sources, cwd, work, out_file, password, encrypt_names, level, vol_bytes, share):
        new = work / out_file.name
        args = ["a", str(new), "-t7z", f"-mx={level}", *memory_args(level, version_of(self.seven)),
                "-ssw", "-snl", "-scsUTF-8", f"-xr!{work.name}", name_list(work, sources)]
        if password:
            args.append("-mhe=on" if encrypt_names else "-mhe=off")
        if vol_bytes:
            args.append(f"-v{vol_bytes}b")
        r = self._call(args, password, self._progress(out_file.name, 0, share), cwd)
        made = volumes(new) if vol_bytes else [new] if new.exists() else []
        if r.code not in (0, 1) or not made:
            raise PackError(reason(r.text))
        return made, r.skipped

    def _check(self, first, password, name):
        """Read the new archive back. False when that was stopped: the archive itself is fine."""
        self.bridge.doing.emit("Checking the new archive")
        r = self._call(["t", str(first)], password, self._progress(name, 0.7, 0.3))
        if self.cancelled:
            return False
        if r.code:
            raise PackError("The new archive did not pass the check, so it was not kept. Your disk "
                            "or memory may be failing")
        return True

    def _write_checksums(self, made, file):
        """Nothing is written when this is stopped: half a list would be a trap."""
        self.bridge.doing.emit("Writing the checksum file")
        lines = [f"{checksum(p, 'sha256', lambda: self.cancelled)}  {p.name}\n" for p in made]
        if self.cancelled:
            return []
        file.write_text("".join(lines), encoding="utf-8")
        return [file]


class PackError(Exception):
    """Packing failed for a reason that is already in plain words."""


def old_files(out_file, vol_bytes, checksums=False):
    """What packing to out_file would replace."""
    old = volumes(out_file) if vol_bytes else [out_file]
    if checksums:
        old.append(out_file.with_name(out_file.name + ".sha256"))
    return [p for p in old if p.exists()]


def deletable(archives):
    """What is deleted after extracting them, in one word."""
    return "parts" if any(len(a.parts) > 1 for a in archives) else (
        "archives" if len(archives) > 1 else "archive")


def in_use(path):
    """Is there already something at this path that an extraction could overwrite?"""
    try:
        return path.exists() and not (path.is_dir() and not any(path.iterdir()))
    except OSError:         # a folder that can't be looked into
        return True


def name_list(folder, names):
    """A file that tells 7-Zip which files to take: a command line has room for only so many."""
    path = Path(folder) / "names.txt"
    path.write_bytes(b"".join(b'"' + os.fsencode(n) + b'"\n' for n in names))
    return f"-i@{path}"


def free_memory():
    """How much memory (RAM) other programs leave free, in bytes. 0 = not known."""
    try:
        if os.name == "nt":
            import ctypes

            class Status(ctypes.Structure):
                _fields_ = [("length", ctypes.c_ulong), ("load", ctypes.c_ulong)] + [
                    (n, ctypes.c_ulonglong) for n in ("total", "free", "c", "d", "e", "f", "g")]
            status = Status(ctypes.sizeof(Status))
            ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(status))
            return status.free
        return int(re.search(r"MemAvailable:\s+(\d+)", Path("/proc/meminfo").read_text())[1]) * 1024
    except (OSError, TypeError, ValueError):
        return 0


def memory_args(level, version):
    """Left alone, 7-Zip takes up to 80% of all memory, even while other programs need it."""
    if not level:
        return []
    limit = max(free_memory() // 2 // MB, 512)
    book = 16           # the "dictionary", in MB: packing takes about 12 times as much memory
    if level == 9:      # 7-Zip's own choice needs 3 GB here, and is too much for a phone to open
        book = next((d for d in (128, 64, 32) if d * 12 <= limit), 16)
    args = [f"-md={book}m"] if level == 9 else []
    if version >= (21, 7):
        return args + [f"-mmemuse={limit}m"]
    pairs = max(limit // (book * 12), 1)     # older ones have no limit, but every two threads
    return args + [f"-mmt={min(pairs * 2, os.cpu_count() or 1)}"]             # take that much


def quick_checks(a):
    """Up to three small encrypted files that show quickly whether a password is right. They
    lie in different places, because one of them may be in a damaged part."""
    cost, best, (lost, _) = {}, {}, at_risk(a)
    for i, e in enumerate(a.entries):
        if e.folder or not e.size:
            continue
        block = e.block or f"file {i}"
        cost[block] = cost.get(block, 0) + e.size      # what lies before it must be read too
        if e.locked and block not in best and e.path not in lost:
            best[block] = (cost[block], e)
    return [e for _, e in sorted(best.values(), key=lambda b: b[0])[:3]]


def remove_half_written(a, base, known, started):
    """A stopped job leaves one file that is cut short but looks fine: remove that one. 7-Zip
    gives finished files their old date back, so only the last one is new."""
    for e in a.entries:
        p = base / e.path
        try:
            info = p.lstat()
            if e.folder or e.path in known or info.st_mtime < started - 2:
                continue
            if info.st_size != e.size or 0 < e.changed < started - 2:
                p.unlink()
        except OSError:
            pass


def make_links(base, out, links):
    """Makes the links that 7-Zip refused, now that nothing more is written through them. Those
    that lead out of the folder stay refused. Returns their names."""
    root, left, left_out = os.path.realpath(out), {}, []

    def inside(path):
        try:
            return os.path.commonpath([root, path]) == root
        except ValueError:      # on another disk
            return False
    for name, target in links.items():
        # an archive can give a link any place it likes, such as "../../autostart/x"
        folder = os.path.realpath((base / name).parent)
        if inside(folder):
            left[os.path.join(folder, os.path.basename(name))] = target
        else:
            left_out.append(name)

    def behind(at):
        return os.path.realpath(os.path.join(os.path.dirname(at), left[at]))
    while left:
        # a link to a link has to wait for the other one
        at = next((p for p in left if behind(p) == p or behind(p) not in left), next(iter(left)))
        there, target = behind(at), left.pop(at)
        try:
            Path(at).unlink(missing_ok=True)        # the empty file in its place
            if not inside(there):
                raise OSError("it leads out of the folder")
            try:
                os.symlink(target, at, target_is_directory=os.path.isdir(there))
            except (OSError, NotImplementedError):      # a disk without links
                shutil.copy2(there, at)
        except OSError:
            left_out.append(os.path.relpath(at, root))
    return left_out


def lift(out, top, existing):
    """Puts what is in the folder `top` into the folder around it."""
    inner = out / f".unfinished-{top}"      # it may have another folder with its own name in it
    try:
        os.rename(out / top, inner)
    except FileNotFoundError:
        return

    def merge(source, to):
        for p in list(source.iterdir()):
            old = to / p.name
            folder = p.is_dir() and not p.is_symlink()
            if folder and old.is_dir():
                merge(p, old)
            elif not os.path.lexists(old) or existing != "skip" and not folder and not old.is_dir():
                os.replace(p, old)
    merge(inner, out)
    shutil.rmtree(inner, ignore_errors=True)


# ---------------------------------------------------------------- the pages
def page_layout(page, heading):
    page.setObjectName("page")
    page.setAttribute(Qt.WidgetAttribute.WA_StyledBackground, True)
    lay = column(page, spacing=16)
    lay.setContentsMargins(32, 28, 32, 24)
    page.top = row(lay)
    page.headline = label(heading, scale=1.55, weight=500, kind=Elided)
    page.top.addWidget(page.headline, 1)
    return lay


def list_of_cards(lay, kind=QScrollArea):
    """The part of a page that scrolls."""
    host = QWidget()
    cards, area = column(host), scroll_of(host, kind)
    area.verticalScrollBar().rangeChanged.connect(       # keep away from the bar, if there is one
        lambda _, most: cards.setContentsMargins(0, 0, 6 if most else 0, 0))
    lay.addWidget(area, 1)
    return cards


def password_field(hint, name):
    w = QLineEdit()
    w.setEchoMode(QLineEdit.EchoMode.Password)
    w.setPlaceholderText(hint)
    w.setAccessibleName(name)
    return w


def show_button(*fields):
    w = QCheckBox("Show")
    w.setAccessibleName("Show the password")
    w.toggled.connect(lambda on: [f.setEchoMode(
        QLineEdit.EchoMode.Normal if on else QLineEdit.EchoMode.Password) for f in fields])
    return w


class Form(QGridLayout):
    """Rows of a name and what belongs to it, all lined up."""

    def __init__(self, parent):
        super().__init__(parent)
        self.setContentsMargins(20, 16, 20, 16)
        self.setHorizontalSpacing(16)
        self.setVerticalSpacing(12)
        self.setColumnMinimumWidth(0, 108)
        self.setColumnStretch(1, 1)

    def add(self, name, *widgets, stretch=(0,)):
        """Widgets side by side; the ones at the positions in stretch share the room that is left."""
        host = QWidget()
        self.addWidget(host, self.rowCount(), 1)
        lay = row(host)
        for i, w in enumerate(widgets):
            lay.addWidget(w, i in stretch)
        if not stretch:
            lay.addStretch()
        if name:
            self.addWidget(label(name, "soft"), self.rowCount() - 1, 0)
        host.name = self.itemAt(self.count() - 1).widget() if name else None
        return host

    @staticmethod
    def show_row(host, on):
        host.setVisible(on)
        if host.name:
            host.name.setVisible(on)


class RecentRow(Button):
    """A folder that was opened before."""

    def __init__(self, path):
        super().__init__("", "row", "folder")
        self.path = path
        self.setAccessibleName(f"Open {path} again")
        lay = row(self)
        lay.setContentsMargins(44, 0, 12, 0)
        folder = Path(path)
        for text, tone, stretch in ((folder.name or path, "text", 0), (str(folder.parent), "muted", 1)):
            w = label(text, tone, kind=Elided)
            w.setAttribute(Qt.WidgetAttribute.WA_TransparentForMouseEvents)
            lay.addWidget(w, stretch)
        self.setSizePolicy(QSizePolicy.Policy.Ignored, QSizePolicy.Policy.Fixed)


class ChoosePage(QWidget):
    def __init__(self):
        super().__init__()
        lay = page_layout(self, "Open a split archive")
        self.drop = DropZone("Drop a folder or any part here",
                             "All archives in the folder and its subfolders are found, "
                             "split or in one piece", "Choose folder", "Choose file", apart=True)
        lay.addWidget(self.drop, 3)
        line = row(lay)
        self.note = label("", "soft", wrap=True)
        line.addWidget(self.note, 1)
        self.stop = Button("Stop")
        line.addWidget(self.stop)
        self.stop.hide()
        self.recent, self.recent_host = [], QWidget()
        lay.addWidget(self.recent_host, 2)
        self.recent_lay = column(self.recent_host, spacing=2)

    def show_recent(self, paths, on_click):
        clear(self.recent_lay)
        self.recent = [RecentRow(p) for p in paths]
        if paths:
            self.recent_lay.addWidget(label("Opened before", "muted", scale=0.92))
        for b in self.recent:
            self.recent_lay.addWidget(b)
            b.clicked.connect(lambda _=False, path=b.path: on_click(path))
        self.recent_lay.addStretch()
        self.recent_host.setVisible(bool(paths))


class CheckPage(QWidget):
    ticked = Signal()

    def __init__(self):
        super().__init__()
        lay = page_layout(self, "")
        self.archives, self.cards = [], []
        self.again = Button("Look again", "link")
        tip(self.again, "After adding a part that was missing (F5)")
        self.top.addWidget(self.again)
        line = row(lay)
        self.summary = label("", "soft", wrap=True)
        line.addWidget(self.summary, 1)
        self.all_none = Button("Select none", "link")
        self.all_none.clicked.connect(self._all_none)
        line.addWidget(self.all_none)
        self.list_lay = list_of_cards(lay, Snug)

        opts = QFrame()
        opts.setObjectName("card")
        form = Form(opts)
        lay.addWidget(opts)
        self.password = password_field("", "Password")
        self.pw_row = form.add("Password", self.password, show_button(self.password))
        self.out_label = label("", kind=Elided)
        self.out_reset = Button("Reset", "link")
        self.out_btn = Button("Change")
        self.out_btn.setAccessibleName("Change where the files are saved")
        form.add("Save to", self.out_label, self.out_reset, self.out_btn)
        self.existing = QComboBox()
        self.existing.setAccessibleName("If the folder exists")
        for text, value in (("Make a new folder next to it", "new"),
                            ("Replace the files in it that have the same name", "replace"),
                            ("Keep the files in it, add only what is missing", "skip")):
            self.existing.addItem(text, value)
        self.existing_row = form.add("Folder exists", self.existing)
        self.room = label("", "warn", wrap=True)
        self.room_row = form.add("", self.room)
        self.delete = QCheckBox("Delete the parts when all went well")
        self.delete_row = form.add("", self.delete)
        lay.addStretch()

        foot = row(lay, spacing=8)
        self.back, self.test, self.go = Button("Back"), Button("Test only"), Button("", "primary")
        tip(self.test, "Look for errors without writing anything")
        self.go.setMinimumWidth(136)
        foot.addWidget(self.back)
        self.hint = label("", "soft")
        self.hint.setAlignment(Qt.AlignmentFlag.AlignRight | Qt.AlignmentFlag.AlignVCenter)
        self.hint.setWordWrap(True)
        foot.addWidget(self.hint, 1)
        foot.addSpacing(8)
        foot.addWidget(self.test)
        foot.addWidget(self.go)

    def show_archives(self, archives):
        clear(self.list_lay)
        self.archives = archives
        folders = {a.first.parent for a in archives}
        self.cards = [ArchiveCard(a, many=len(archives) > 1, show_folder=len(folders) > 1)
                      for a in archives]
        for c in self.cards:
            self.list_lay.addWidget(c)
            c.changed.connect(self.ticked)
        self.headline.setText(f"{plural(len(archives), 'archive')} found")

    def can(self):
        return [a for a in self.archives if not a.problem]

    def picked(self):
        """The archives to extract."""
        return [c.a for c in self.cards if c.tick.isChecked() and not c.a.problem]

    def _all_none(self):
        on = not self.picked()
        for c in self.cards:
            c.tick.blockSignals(True)
            c.tick.setChecked(on and not c.a.problem)
            c.tick.blockSignals(False)
        self.ticked.emit()


class ProgressPage(QWidget):
    def __init__(self):
        super().__init__()
        lay = page_layout(self, "")
        lay.addStretch(2)
        box, inner = card(16)
        inner.setContentsMargins(24, 24, 24, 24)
        lay.addWidget(box)
        head = row(inner)
        self.what = label("", scale=1.15, weight=500, kind=Elided)
        head.addWidget(self.what, 1)
        self.count = label("", "soft")
        head.addWidget(self.count)
        self.strip = Strip(tall=36)
        inner.addWidget(self.strip)
        figures = row(inner, spacing=20)
        self.pct = label("0%", scale=2.3, weight=500)
        figures.addWidget(self.pct)
        words = column(figures, spacing=4)
        self.pace, self.file = label("", "text"), label("", "muted", kind=Elided)
        words.addWidget(self.pace)
        words.addWidget(self.file)
        figures.setStretch(1, 1)
        lay.addStretch(3)
        foot = row(lay)
        foot.addStretch()
        self.cancel = Button("Cancel")
        foot.addWidget(self.cancel)

    def begin(self, title, name, parts, total):
        self.headline.setText(title)
        self.clock = Pace(total)
        self.pct.setText("0%")
        self.pace.setText("Starting")
        self.file.setText("")
        self.cancel.setEnabled(True)
        self.show_job(name, parts)

    def show_job(self, name, parts, i=1, n=1):
        self.job = i
        self.what.setText(name)
        self.count.setText(f"{i} of {n}" if n > 1 else "")
        self.strip.show_parts(parts)

    def step(self, pct, share):
        """pct: of everything; share: of the archive that is shown."""
        if not self.cancel.isEnabled():     # it is being stopped
            return
        self.pct.setText(f"{pct}%")
        self.strip.set_progress(share)
        if text := self.clock.at(pct, time.monotonic()):
            self.pace.setText(text[0].upper() + text[1:])

    def stopping(self):
        self.cancel.setEnabled(False)
        self.pace.setText("Stopping")
        self.file.setText("")


class DonePage(QWidget):
    def __init__(self):
        super().__init__()
        lay = page_layout(self, "")
        self.target = None
        self.summary = label("", "soft", wrap=True)
        lay.addWidget(self.summary)
        self.list_lay = list_of_cards(lay)
        foot = row(lay, spacing=8)
        self.again, self.retry = Button("Open another"), Button("Try again")
        tip(self.retry, "After downloading the missing or damaged parts again")
        self.open = Button("Open folder", "primary")
        self.open.setMinimumWidth(136)
        foot.addWidget(self.again)
        foot.addStretch()
        foot.addWidget(self.retry)
        foot.addWidget(self.open)

    def show_result(self, archives, cancelled, test):
        clear(self.list_lay)
        cards = [ArchiveCard(a, result="test" if test else "extract") for a in archives]
        for c in cards:
            self.list_lay.addWidget(c)
        self.list_lay.addStretch()
        good = [a for a in archives if a.result == "ok"]
        part = [a for a in archives if a.result == "partial"]
        bad = [a for a in archives if a.result not in ("ok", "partial")]
        done = "without errors" if test else "extracted"
        if cancelled and (bad or part):
            title = "Stopped"
            text = "This was only a test" if test else "Files that were already extracted are kept"
        elif not bad and not part:
            title = f"{plural(len(good), 'archive')} {done}"
            text = "Nothing was written: this was only a test" if test else (
                f"{plural(sum(a.wanted for a in good), 'file')}, all without errors")
        else:
            title = "Some files are damaged" if part else "Finished with problems"
            text = ", ".join([f"{len(good)} {done}"] * bool(good) + [
                f"{len(part)} {'with damaged files' if test else 'partly'}"] * bool(part)
                + [f"{len(bad)} failed"] * bool(bad))
            if part:
                what = "the damaged part" if any(a.unsure and a.suspects for a in part) else (
                    "the parts named below") if any(c.to_download() for c in cards) else (
                    "the damaged archive" + "s" * (len(part) > 1))
                text += f". Download {what} again to get every file"
        self.headline.setText(title)
        self.summary.setText(text)
        self.retry.setVisible(bool(bad or part))
        opened = [a.out for a in good + part if a.out and a.out.exists()] if not test else []
        self.open.setVisible(bool(opened))
        self.target = opened[0] if len(opened) == 1 else opened[0].parent if opened else None


# ---------------------------------------------------------------- the Create flow
# How big the parts can be (label, bytes; 0 = one file, -1 = another size).
SPLIT_PRESETS = (
    ("One file, not split", 0),
    ("100 MB", 100 * MB),
    ("500 MB", 500 * MB),
    ("700 MB, for a CD", 700 * MB),
    ("1 GB", GB),
    ("2 GB", 2 * GB),
    ("4 GB, for a USB stick (FAT32) or DVD", 4000 * MB),
    ("Another size", -1),
)
# Compression levels (label, 7-Zip -mx value).
LEVELS = (("None: fastest, right for videos, photos and zips", 0),
          ("Normal", 5), ("Smaller, but slower", 9))
MANY_PARTS = 999


class SourceRow(QFrame):
    """One chosen file or folder on the Create page."""
    remove = Signal(str)

    def __init__(self, path):
        super().__init__()
        self.setObjectName("card")
        self.path = path
        self.many = os.path.isdir(path)
        lay = row(self)
        lay.setContentsMargins(16, 12, 8, 12)
        lay.addWidget(Icon("folder" if self.many else "file"))
        words = column(lay, spacing=2)
        lay.setStretch(1, 1)
        words.addWidget(label(Path(path).name or path, weight=500, kind=Elided))
        words.addWidget(label(str(Path(path).parent), "muted", scale=0.92, kind=Elided))
        self.size = label("", "soft")
        lay.addWidget(self.size)
        b = Button("Remove", "link")
        b.setAccessibleName(f"Remove {Path(path).name}")
        b.clicked.connect(lambda: self.remove.emit(self.path))
        lay.addWidget(b)

    def show_size(self, files, size, _links):
        self.size.setText(f"{plural(files, 'file')}, {human(size)}" if self.many else human(size))


class CreateChoosePage(QWidget):
    removed = Signal(str)
    MOST = 100              # so many are shown: thousands would take seconds to draw

    def __init__(self):
        super().__init__()
        lay = page_layout(self, "Make an archive")
        self.drop = DropZone("Drop folders or files here",
                             "They become one 7-Zip archive, with a password and in parts "
                             "if you like", "Add folder", "Add files", apart=False)
        lay.addWidget(self.drop, 1)
        self.list_host = QWidget()
        lay.addWidget(self.list_host, 3)
        self.list_lay = list_of_cards(column(self.list_host))
        lay.addStretch(0)
        self.rows = []
        foot = row(lay, spacing=8)
        self.clear = Button("Remove all")
        self.next = Button("Next", "primary")
        self.next.setMinimumWidth(136)
        foot.addWidget(self.clear)
        foot.addStretch()
        self.count = label("", "soft")
        foot.addWidget(self.count)
        foot.addSpacing(8)
        foot.addWidget(self.next)

    def show_sources(self, sources):
        clear(self.list_lay)
        self.rows = [SourceRow(s) for s in sources[:self.MOST]]
        for r in self.rows:
            r.remove.connect(self.removed)
            self.list_lay.addWidget(r)
        if len(sources) > self.MOST:
            self.list_lay.addWidget(label(f"and {len(sources) - self.MOST:,} more", "muted"))
        self.list_lay.addStretch()
        self.list_host.setVisible(bool(sources))
        self.drop.make_small(bool(sources))
        self.next.setEnabled(bool(sources))
        self.clear.setVisible(bool(sources))


class CreateOptionsPage(QWidget):
    changed = Signal()

    def __init__(self):
        super().__init__()
        lay = page_layout(self, "Name, parts and password")
        area = list_of_cards(lay)
        box = QFrame()
        box.setObjectName("card")
        form = Form(box)
        area.addWidget(box)

        self.name = QLineEdit()
        self.name.setPlaceholderText("Archive")
        self.name.setAccessibleName("Archive name")
        form.add("Name", self.name, label(".7z", "muted"))
        self.out_label = label("", kind=Elided)
        self.out_btn = Button("Change")
        self.out_btn.setAccessibleName("Change where the archive is saved")
        form.add("Save to", self.out_label, self.out_btn)

        self.split, self.level = QComboBox(), QComboBox()
        for box_, items, name in ((self.split, SPLIT_PRESETS, "Size of the parts"),
                                  (self.level, LEVELS, "Compression")):
            box_.setAccessibleName(name)
            box_.setMinimumContentsLength(12)
            for text, value in items:
                box_.addItem(text, value)
        form.add("Split into", self.split)
        self.custom_size, self.custom_unit = QSpinBox(), QComboBox()
        self.custom_size.setRange(1, 999999)
        self.custom_size.setValue(500)
        self.custom_size.setAccessibleName("Size of each part")
        self.custom_unit.setAccessibleName("Unit")
        self.custom_unit.addItems(["MB", "GB"])
        self.custom_row = form.add("", label("Each part", "soft"), self.custom_size,
                                   self.custom_unit, stretch=())
        self.preview = Strip()
        self.preview_row = form.add("", self.preview)
        self.estimate = label("", "soft", wrap=True)
        self.estimate_row = form.add("", self.estimate)
        form.add("Compression", self.level)

        self.pw = password_field("Leave empty for none", "Password")
        self.pw2 = password_field("Repeat it", "Repeat the password")
        form.add("Password", self.pw, self.pw2, show_button(self.pw, self.pw2), stretch=(0, 1))
        self.pw_note = label("", "warn", wrap=True)
        self.pw_note_row = form.add("", self.pw_note)
        self.hide_names = QCheckBox("Hide the file names too")
        self.hide_row = form.add("", self.hide_names)

        self.check = QCheckBox("Read the archive back to be sure it is good")
        self.sums = QCheckBox("Add a checksum file (.sha256)")
        tip(self.sums, "If a part is damaged later, this file shows exactly which one")
        form.add("When done", self.check)
        form.add("", self.sums)
        area.addStretch()

        foot = row(lay, spacing=8)
        self.back, self.go = Button("Back"), Button("Create", "primary")
        self.go.setMinimumWidth(136)
        foot.addWidget(self.back)
        self.hint = label("", "soft", wrap=True)
        self.hint.setAlignment(Qt.AlignmentFlag.AlignRight | Qt.AlignmentFlag.AlignVCenter)
        foot.addWidget(self.hint, 1)
        foot.addSpacing(8)
        foot.addWidget(self.go)
        for signal in (self.name.textChanged, self.pw.textChanged, self.pw2.textChanged,
                       self.split.currentIndexChanged, self.level.currentIndexChanged,
                       self.custom_size.valueChanged, self.custom_unit.currentIndexChanged):
            signal.connect(lambda *_: self.changed.emit())

    def volume_bytes(self):
        size = self.split.currentData()
        if size >= 0:
            return size
        return self.custom_size.value() * (GB if self.custom_unit.currentText() == "GB" else MB)

    def level_value(self):
        return self.level.currentData()

    def show_estimate(self, name, counted):
        """counted: (files, bytes, links) of everything that will be packed; None = not known yet."""
        part, text, tone, shown = self.volume_bytes(), "", "soft", []
        if counted is None:
            text = "Counting the files"
        else:
            files, size, links = counted
            most = "" if self.level_value() == 0 else "At most "
            n = parts_needed(size, files, part) if part else 1
            if n == 1:
                text = f"{'About' if not most else 'At most'} {human(size)}" + (
                    ", which fits in one file" if part else "")
            else:
                text = f"{most}{plural(n, 'part')}, {human(size)} together"
                shown = [Part(f"{name}.{i:03}", part, number=f".{i:03}") for i in range(1, min(n, 5000))]
                shown.append(Part(f"{name}.{n:03}", max(size - part * (n - 1), 1), number=f".{n:03}"))
            if n > MANY_PARTS:
                text, tone = f"That makes {plural(n, 'part')}. Choose a bigger size", "warn"
            if links:
                text += f". {plural(links, 'link')} will be kept as links, without the files they lead to"
        say(self.estimate, text, tone)
        self.preview.show_parts(shown)
        Form.show_row(self.preview_row, len(shown) > 1)


class CreateDonePage(QWidget):
    def __init__(self):
        super().__init__()
        lay = page_layout(self, "")
        self.result = self.target = None
        self.summary = label("", "soft", wrap=True)
        lay.addWidget(self.summary)
        self.card_lay = list_of_cards(lay)
        foot = row(lay, spacing=8)
        self.again, self.retry = Button("Make another"), Button("Change settings")
        self.open = Button("Open folder", "primary")
        self.open.setMinimumWidth(136)
        foot.addWidget(self.again)
        foot.addStretch()
        foot.addWidget(self.retry)
        foot.addWidget(self.open)

    def show_result(self, res, cancelled):
        self.result = res
        clear(self.card_lay)
        box, inner = card()
        self.card_lay.addWidget(box)
        self.card_lay.addStretch()
        head = row(inner)
        head.addWidget(label(res.name, scale=1.07, weight=500, kind=Elided), 1)
        head.addWidget(status("check", "Ready", "ok") if res.ok else status("cross", "Not made", "bad"))
        if res.ok:
            if len(res.parts) > 1:
                strip = Strip()
                inner.addWidget(strip)
                strip.show_parts([Part(p.name, size, number=ending(p.name))
                                  for p, size in zip(res.parts, res.sizes)], 1.0)
            many = f"{plural(len(res.parts), 'part')} · " if len(res.parts) > 1 else ""
            inner.addWidget(label(f"{many}{human(res.size)} · {res.folder}", "soft", kind=Elided))
        notes = [(res.message, "text")] if res.message else []
        if res.checked:
            notes.append(("Read back from the disk: every file in it is good", "soft"))
        if n := len(res.skipped):
            notes.append((f"{plural(n, 'file')} could not be read and {'is' if n == 1 else 'are'} not "
                          f"in the archive: {', '.join(res.skipped[:4])}{' and more' if n > 4 else ''}",
                          "warn"))
        for text, tone in notes:
            note = label(text, tone, wrap=True)
            note.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
            inner.addWidget(note)
        if cancelled:
            title, text = "Stopped", "Nothing was left behind"
        elif res.ok:
            title = "The archive is ready"
            text = ("Keep the password safe: without it nobody can open the archive, not even you"
                    if res.locked else "It opens with 7-Zip, or here under Extract")
        else:
            title, text = "The archive could not be made", "Nothing was left behind"
        self.headline.setText(title)
        self.summary.setText(text)
        self.retry.setVisible(not res.ok)
        self.open.setVisible(res.ok)
        self.target = res.folder if res.ok else None


# ---------------------------------------------------------------- the window
def settings_file():
    """Where the choices are remembered. Passwords never are."""
    home = os.environ.get("APPDATA" if os.name == "nt" else "XDG_CONFIG_HOME")
    return Path(home or Path.home() / ".config") / APP_NAME / "settings.json"


class Settings(dict):
    """The choices to remember. A damaged file, or one that can't be written, is no problem."""

    def __init__(self, path):
        self.path = path
        try:
            saved = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            saved = {}
        super().__init__(saved if isinstance(saved, dict) else {})

    def number(self, key, low, high, otherwise):
        n = self.get(key)
        return n if type(n) is int and low <= n <= high else otherwise

    def save(self):
        new = self.path.with_suffix(".new")
        try:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            new.write_text(json.dumps(self, indent=1), encoding="utf-8")
            os.replace(new, self.path)
        except OSError:
            pass


class Window(QMainWindow):
    counted = Signal(object)            # {a path that was chosen to be packed: what is in it}

    def __init__(self):
        super().__init__()
        self.setWindowTitle(APP_NAME)
        ico = app_icon_path()
        self.setWindowIcon(QIcon(ico) if ico else QIcon.fromTheme("package-x-generic"))
        self.setMinimumSize(840, 540)
        self.setAcceptDrops(True)
        self.seven = find_7z()
        self.settings = Settings(settings_file())
        self.asked_before = False       # has a dialog for files been open?
        self.mode = "extract"
        # each side has its own worker, so an archive can be made while another is extracted
        self.worker, self.packer = Worker(self.seven, Bridge()), Worker(self.seven, Bridge())
        self.source, self.archives, self.running = [], [], []       # Extract
        self.out_root, self.testing, self.tight = None, False, None
        self.same = self.blocked = False
        self.sources, self.sizes, self.counting = [], {}, 0         # Create
        self.pack_out, self.counter, self.suggested = None, None, ""
        self._build(ico)
        self._connect()
        self._restore()
        self.set_out(None)
        self.set_pack_out(None)
        self.add_sources([])
        self.set_mode("extract")
        late = QTimer(self, singleShot=True)       # it belongs to the window, so it ends with it
        late.timeout.connect(self.show_7z)
        late.start(0)

    def _build(self, ico):
        root = QWidget()
        whole = row(root, spacing=0)
        self.side = QWidget()
        self.side.setObjectName("side")
        self.side.setAttribute(Qt.WidgetAttribute.WA_StyledBackground, True)
        self.side.setFixedWidth(212)
        whole.addWidget(self.side)
        side = column(self.side, spacing=0)
        side.setContentsMargins(12, 20, 12, 12)
        brand = row(side, spacing=10)
        brand.setContentsMargins(8, 0, 0, 0)
        if ico:
            mark = QLabel()
            image = QPixmap(ico).scaled(84, 84, Qt.AspectRatioMode.KeepAspectRatio,
                                        Qt.TransformationMode.SmoothTransformation)
            image.setDevicePixelRatio(3)
            mark.setPixmap(image)
            mark.setTextFormat(Qt.TextFormat.PlainText)
            brand.addWidget(mark)
        brand.addWidget(label(APP_NAME, weight=600), 1)
        side.addSpacing(24)
        self.tab_extract, self.tab_create = Button("Extract", "tab", "open"), Button("Create", "tab", "pack")
        for t in (self.tab_extract, self.tab_create):
            t.setCheckable(True)
            side.addWidget(t)
            side.addSpacing(4)
        side.addSpacing(16)
        self.steps = Steps()
        side.addWidget(self.steps)
        side.addStretch()
        foot = row(side, spacing=0)
        self.about_btn = Button("About", "tab")
        foot.addWidget(self.about_btn)
        foot.addStretch()
        self.theme_btn, self.theme_menu, self.theme_actions = Button("", "tab", "theme"), QMenu(self), {}
        self.theme_btn.setAccessibleName("Light or dark")
        tip(self.theme_btn, "Light or dark")
        for value, text in (("system", "Like the system"), ("light", "Light"), ("dark", "Dark")):
            act = self.theme_actions[value] = self.theme_menu.addAction(text)
            act.setCheckable(True)
            act.triggered.connect(lambda _=False, v=value: self.set_theme(v))
        self.theme_btn.setMenu(self.theme_menu)
        self.theme_btn.setFixedWidth(42)
        foot.addWidget(self.theme_btn)

        self.outer = QStackedWidget()
        self.extract_stack, self.create_stack = QStackedWidget(), QStackedWidget()
        self.choose, self.check, self.progress, self.done = (
            ChoosePage(), CheckPage(), ProgressPage(), DonePage())
        self.cchoose, self.coptions, self.cprogress, self.cdone = (
            CreateChoosePage(), CreateOptionsPage(), ProgressPage(), CreateDonePage())
        for stack, pages in ((self.extract_stack, (self.choose, self.check, self.progress, self.done)),
                             (self.create_stack, (self.cchoose, self.coptions, self.cprogress,
                                                  self.cdone))):
            for page in pages:
                stack.addWidget(page)
            self.outer.addWidget(stack)
        whole.addWidget(self.outer, 1)
        self.setCentralWidget(root)

    def _connect(self):
        def on(button, act):
            button.clicked.connect(lambda _=False: act())
        on(self.tab_extract, lambda: self.set_mode("extract"))
        on(self.tab_create, lambda: self.set_mode("create"))
        on(self.about_btn, lambda: About(self.seven, self).exec())
        on(self.choose.drop.folder_btn, self.pick_folder)
        on(self.choose.drop.file_btn, self.pick_file)
        on(self.choose.stop, self.worker.cancel)
        on(self.check.again, self.look_again)
        on(self.check.back, self.go_back)
        on(self.check.go, lambda: self.start(False))
        on(self.check.test, lambda: self.start(True))
        on(self.check.out_btn, self.pick_out)
        on(self.check.out_reset, lambda: self.set_out(None))
        self.check.ticked.connect(self.refresh)
        self.check.password.textChanged.connect(self.refresh_go)
        self.check.password.returnPressed.connect(self.check.go.click)
        on(self.progress.cancel, lambda: self.cancel(self.progress, self.worker))
        on(self.done.again, lambda: self.goto(0))
        on(self.done.retry, self.retry)
        on(self.done.open, lambda: open_path(self.done.target))
        on(self.cchoose.drop.folder_btn, self.pick_pack_folder)
        on(self.cchoose.drop.file_btn, self.pick_pack_files)
        on(self.cchoose.clear, self.clear_sources)
        self.cchoose.removed.connect(self.remove_source)
        on(self.cchoose.next, self.to_options)
        on(self.coptions.back, self.go_back)
        on(self.coptions.out_btn, self.pick_pack_out)
        on(self.coptions.go, self.start_pack)
        for field in (self.coptions.pw, self.coptions.pw2):
            field.returnPressed.connect(self.coptions.go.click)
        self.coptions.changed.connect(self.refresh_pack)
        on(self.cprogress.cancel, lambda: self.cancel(self.cprogress, self.packer))
        on(self.cdone.again, self.new_pack)
        on(self.cdone.retry, lambda: self.goto(1))
        on(self.cdone.open, lambda: open_path(self.cdone.target))
        self.worker.bridge.scanned.connect(self.scanned)
        self.worker.bridge.looked.connect(self.looked)
        self.worker.bridge.progress.connect(self.on_progress)
        self.worker.bridge.doing.connect(self.progress.file.setText)
        self.worker.bridge.finished.connect(self.finished)
        self.packer.bridge.progress.connect(lambda pct, *_: self.cprogress.step(pct, pct / 100))
        self.packer.bridge.doing.connect(self.cprogress.file.setText)
        self.packer.bridge.packed.connect(self.packed)
        self.counted.connect(self.show_counts)
        for keys, act in (("Ctrl+O", self.pick_any_folder), ("F5", self.look_again),
                          ("Escape", self.go_back), ("Ctrl+Q", self.close)):
            QShortcut(QKeySequence(keys), self, act)
        if hasattr(QApplication.styleHints(), "colorSchemeChanged"):
            QApplication.styleHints().colorSchemeChanged.connect(self.system_changed)

    # ---- what is remembered
    def _restore(self):
        s, o = self.settings, self.coptions
        o.split.setCurrentIndex(s.number("split", 0, len(SPLIT_PRESETS) - 1, 0))
        o.custom_size.setValue(s.number("custom", 1, 999999, 500))
        o.custom_unit.setCurrentIndex(s.number("unit", 0, 1, 0))
        o.level.setCurrentIndex(s.number("level", 0, len(LEVELS) - 1, 1))
        o.hide_names.setChecked(s.get("hide_names") is not False)
        o.check.setChecked(s.get("check") is not False)
        o.sums.setChecked(s.get("sums") is True)
        size = s.get("window")
        if not (isinstance(size, list) and len(size) == 2 and all(type(n) is int for n in size)):
            size = [980, 720]
        room = self.screen().availableSize() - QSize(0, 40)      # 40: the title bar
        self.resize(QSize(*(min(max(n, 0), 9999) for n in size)).boundedTo(room))
        self.set_theme(s.get("theme"))
        self.show_recent()

    def remember(self):
        o = self.coptions
        self.settings.update(
            split=o.split.currentIndex(), custom=o.custom_size.value(),
            unit=o.custom_unit.currentIndex(), level=o.level.currentIndex(),
            hide_names=o.hide_names.isChecked(), check=o.check.isChecked(), sums=o.sums.isChecked(),
            theme=self.theme)
        if not (self.isMaximized() or self.isFullScreen()):
            self.settings["window"] = [self.width(), self.height()]
        self.settings.save()

    def set_theme(self, name):
        """"light", "dark" or "system", which follows the computer, also when it changes."""
        self.theme = name if isinstance(name, str) and name in THEMES else "system"
        hints = QApplication.styleHints()
        if hasattr(hints, "setColorScheme"):       # the title bar should match (Qt 6.8)
            hints.setColorScheme({"light": Qt.ColorScheme.Light, "dark": Qt.ColorScheme.Dark}.get(
                self.theme, Qt.ColorScheme.Unknown))
        use_theme(system_theme() if self.theme == "system" else self.theme)
        for b in self.findChildren(Button):
            b.dress()
        for value, act in self.theme_actions.items():
            act.setChecked(value == self.theme)

    def system_changed(self, *_):
        if self.theme == "system":
            self.set_theme("system")

    def recent(self):
        paths = self.settings.get("recent")
        return [p for p in paths if isinstance(p, str)][:4] if isinstance(paths, list) else []

    def show_recent(self):
        self.choose.show_recent(self.recent(), lambda path: self.load([path]))

    def keep_recent(self, targets, good):
        """Offer these folders again next time, or not any more when nothing was found there."""
        folders = [t if os.path.isdir(t) else os.path.dirname(t) for t in targets]
        rest = [p for p in self.recent() if p not in folders and p not in targets]
        self.settings["recent"] = (list(dict.fromkeys(folders)) if good else []) + rest
        self.settings["recent"] = self.settings["recent"][:4]
        self.settings.save()
        self.show_recent()

    # ---- getting around
    def set_mode(self, mode):
        self.mode = mode
        self.tab_extract.setChecked(mode == "extract")
        self.tab_create.setChecked(mode == "create")
        self.outer.setCurrentWidget(self.stack())
        self.goto(self.stack().currentIndex())

    def stack(self, mode=None):
        return self.create_stack if (mode or self.mode) == "create" else self.extract_stack

    def running_now(self, mode):
        return self.stack(mode).currentIndex() == 2

    def busy(self, mode=None):
        """Must this side be left alone? While a job runs, or while a hidden list of files is read."""
        mode = mode or self.mode
        return self.running_now(mode) or mode == "extract" and not self.check.isEnabled()

    def goto(self, i, mode=None):
        """Show step i of one side. A job that ends while the other side is open must not move that."""
        self.stack(mode).setCurrentIndex(i)
        if (mode or self.mode) == self.mode:
            self.steps.show_step(i, self.mode == "create")

    def go_back(self):
        if self.stack().currentIndex() == 1 and not self.busy():
            self.goto(0)

    def show_7z(self):
        if not self.seven:
            say(self.choose.note, "This app needs 7-Zip, which is not installed. " + (
                "Get it from 7-zip.org, then try again" if os.name == "nt" else
                "Install the package 7zip (on Ubuntu and Debian: sudo apt install 7zip), then try again"),
                "bad")

    def have_7z(self):
        if not self.seven:          # perhaps it was installed just now
            self.seven = self.worker.seven = self.packer.seven = find_7z()
            self.show_7z()
        return bool(self.seven)

    # ---- dropping files, anywhere on the window
    def can_drop(self, e):
        return e.mimeData().hasUrls() and not self.busy() and (
            self.mode == "create" or self.choose.drop.isEnabled())

    def drop_react(self, on):
        page = self.cchoose if self.mode == "create" else self.choose
        page.drop.react(on)

    def dragEnterEvent(self, e):
        if self.can_drop(e):
            e.acceptProposedAction()
            self.drop_react(True)

    def dragLeaveEvent(self, _):
        self.drop_react(False)

    def dropEvent(self, e):
        self.drop_react(False)
        paths = [u.toLocalFile() for u in e.mimeData().urls() if u.isLocalFile()]
        if not paths or not self.can_drop(e):
            return
        e.acceptProposedAction()
        if self.mode == "extract":
            self.load(paths)
        else:
            self.bring(paths)

    # ---- Extract, step 1: where is it?
    def pick_any_folder(self):
        if not self.busy():
            (self.pick_pack_folder if self.mode == "create" else self.pick_folder)()

    def first_folder(self):
        """Where a dialog opens: next to the last archive, or in Downloads. That is for the first one,
        later ones open where the user went last."""
        if self.asked_before:
            return ""
        self.asked_before = True
        near = [os.path.dirname(p) for p in self.recent()] + [
            QStandardPaths.writableLocation(QStandardPaths.StandardLocation.DownloadLocation)]
        return next(filter(os.path.isdir, near), "")

    def pick_folder(self):
        if d := QFileDialog.getExistingDirectory(self, "Folder with the archive", self.first_folder()):
            self.load([d])

    def pick_file(self):
        f, _ = QFileDialog.getOpenFileName(self, "Any part of the archive", self.first_folder())
        if f:
            self.load([f])

    def load(self, targets, again=False):
        """Look for archives in folders, or the ones that files belong to. again: keep what was set for them."""
        targets = [os.path.abspath(t) for t in ([targets] if isinstance(targets, str) else targets)]
        if self.busy("extract") or not self.choose.drop.isEnabled() or not self.have_7z():
            return
        self.same, self.source = again or targets == self.source, targets
        say(self.choose.note, "Looking for archives", "soft")
        self.looking(True)
        self.goto(0, "extract")
        self.worker.scan(targets)

    def looking(self, on):
        self.choose.stop.setVisible(on)
        self.choose.drop.setEnabled(not on)
        self.choose.recent_host.setEnabled(not on)

    def scanned(self, found, wrong):
        self.looking(False)
        if self.worker.cancelled:
            say(self.choose.note, "Stopped looking", "soft")
            return
        self.keep_recent(self.source, bool(found))
        if not found:
            say(self.choose.note, f"Could not look there: {wrong}" if wrong else
                "No archive found there. Choose the folder that holds the .001 or .7z file. "
                "To open a .zip, choose the file itself", "bad")
            return
        say(self.choose.note, "")
        before = {c.a.first: (c.a, c.tick.isChecked()) for c in self.check.cards if not c.a.problem}
        if not self.same:                       # another archive, another password
            before = {}
            self.check.password.clear()
            self.check.existing.setCurrentIndex(0)
        for a in found:
            if a.first in before:
                self.keep_choice(a, before[a.first][0])
        self.archives = found
        self.check.show_archives(found)
        for c in self.check.cards:
            c.tick.setChecked(not c.a.problem and before.get(c.a.first, (c.a, True))[1])
            c.choose.clicked.connect(lambda _=False, c=c: self.pick_files(c))
        self.refresh()
        self.goto(1, "extract")
        if self.mode == "extract":              # ready to type the password, or to start with Enter
            box = self.check.password
            (box if any(a.locked for a in self.check.picked()) else self.check.go).setFocus()
            box.selectAll()

    @staticmethod
    def keep_choice(a, old):
        """Choose the same files as before, when an archive is looked at again."""
        if a.hidden and a.layout == old.layout:
            a.entries, a.files, a.unpacked, a.top = old.entries, old.files, old.unpacked, old.top
        if [e.path for e in a.entries] == [e.path for e in old.entries]:
            a.chosen = old.chosen

    def look_again(self):
        if self.extract_stack.currentIndex() == 1 and self.mode == "extract":
            self.load(self.source)

    # ---- Extract, step 2: what, and where to?
    def pick_files(self, c):
        """Let the user choose single files of the archive on card c."""
        if c.a.hidden and not c.a.entries:         # even the names need the password
            typed = self.check.password.text()
            if typed or self.worker.known:
                self.check.setEnabled(False)
                self.check.hint.setText("Reading the list of files")
                self.worker.look(c.a, typed)
            else:
                self.check.hint.setText("Type the password first to see the files")
                self.check.password.setFocus()
            return
        QApplication.setOverrideCursor(Qt.CursorShape.WaitCursor)      # 100,000 files take a moment
        try:
            picker = FilePicker(c.a, self)
        finally:
            QApplication.restoreOverrideCursor()
        if picker.exec():
            c.a.chosen = picker.chosen()
            c.refresh()
            self.refresh()
        picker.deleteLater()

    def looked(self, a, wrong):
        self.check.setEnabled(True)
        self.refresh()
        c = next((c for c in self.check.cards if c.a is a), None)
        if c and not wrong:
            c.refresh()
            self.pick_files(c)
        else:
            self.check.hint.setText(wrong)
            self.check.password.setFocus()
            self.check.password.selectAll()

    def pick_out(self):
        if d := QFileDialog.getExistingDirectory(self, "Save the extracted files in"):
            self.set_out(d)

    def set_out(self, d):
        self.out_root = d
        self.check.out_label.setText(d or "A new folder next to the parts")
        self.check.out_reset.setVisible(bool(d))
        self.refresh()

    def out_folder(self, a):
        return (Path(self.out_root) if self.out_root else a.first.parent) / a.folder

    def refresh(self):
        """Bring the Check page in line with what is ticked."""
        page, picked = self.check, self.check.picked()
        can = page.can()
        size = {a.first: a.unpacked if a.chosen is None else sum(
            e.size for e in a.entries if e.path in a.chosen) for a in picked}
        folders = [self.out_folder(a) for a in picked]
        room = space([(f, size[a.first] or a.size) for f, a in zip(folders, picked)])
        self.tight = room if room and room[0] > room[1] else None
        self.blocked = next((there_now(f) for f in folders if not can_write(f)), None)
        bits = [f"{human(sum(size.values()))} in {plural(sum(a.wanted for a in picked), 'file')}"]
        if not all(a.files for a in picked):       # the password hides the list
            bits = [f"{human(sum(a.size for a in picked))} to unpack"]
        if room and picked:
            bits.append(f"{human(room[1])} free on the disk")
        if len(can) < len(page.archives):
            bits.append(f"{len(page.archives) - len(can)} can't be extracted")
        say(page.summary, ", ".join(bits if picked else bits[1:]))
        page.all_none.setVisible(len(can) > 1)
        page.all_none.setText("Select none" if picked else "Select all")
        Form.show_row(page.pw_row, any(a.locked for a in can))
        page.password.setPlaceholderText(
            "Leave empty to use the one that was right before" if self.worker.known else "")
        Form.show_row(page.existing_row, any(
            in_use(f) and f not in self.worker.unfinished for f in folders))
        say(page.room, f"No permission to write to {self.blocked}. Choose another folder"
            if self.blocked else f"The files need {human(room[0])}, but only {human(room[1])} is free"
            if self.tight else "")
        Form.show_row(page.room_row, bool(self.tight or self.blocked))
        Form.show_row(page.delete_row, bool(picked))
        page.delete.setText(f"Delete the {deletable(picked)} when all went well")
        gaps = [a for a in picked if a.missing + a.short]
        page.go.setText("Save what is left" if gaps and len(picked) == 1 else
                        f"Extract {len(picked)} archives" if len(picked) > 1 else "Extract")
        self.refresh_go()

    def refresh_go(self):
        picked = self.check.picked()
        locked = any(a.locked for a in picked) and not (self.check.password.text() or self.worker.known)
        self.check.test.setEnabled(bool(picked) and not locked)
        self.check.go.setEnabled(bool(picked) and not locked and not self.blocked)
        self.check.hint.setText("Type the password first" if locked else "" if picked else
                                "Nothing is ticked" if self.check.can() else "Nothing to extract")

    def start(self, test):
        picked, page = self.check.picked(), self.check
        delete = page.delete.isChecked() and not test
        if not picked:
            return
        if self.tight and not test and not confirm(
                self, "Extract without enough room?", f"The files need {human(self.tight[0])}, and only "
                f"{human(self.tight[1])} is free on that disk.", "Extract anyway"):
            return
        if delete and not confirm(
                self, f"Delete the {deletable(picked)} afterwards?",
                "What was extracted without errors is deleted. An archive with errors is kept.",
                "Extract and delete"):
            return
        self.testing, self.running = test, picked
        self.progress.begin("Testing" if test else "Extracting", picked[0].name, parts_of(picked[0]),
                            sum(a.unpacked if a.chosen is None else 0 for a in picked))
        self.goto(2, "extract")
        self.worker.extract(picked, page.password.text(), self.out_root, delete, test, True,
                            page.existing.currentData())

    # ---- Extract, steps 3 and 4
    def on_progress(self, pct, name, i, n):
        if not name:
            return
        a, page = self.running[i - 1], self.progress
        if (page.job, page.what.text()) != (i, a.name) or n > 1 and not page.count.text():
            page.show_job(a.name, parts_of(a), i, n)
        before, total = sum(b.size for b in self.running[:i - 1]), sum(b.size for b in self.running) or 1
        page.step(pct, (pct / 100 * total - before) / (a.size or 1))

    @staticmethod
    def cancel(page, worker):
        page.stopping()
        worker.cancel()

    def finished(self, archives, cancelled):
        self.done.show_result(archives, cancelled, self.testing)
        self.goto(3, "extract")
        QApplication.alert(self)

    def retry(self):
        # parts may have been downloaded again: look anew, but only at what is not done
        self.load([str(a.first) for a in self.running if a.result != "ok"] or self.source, again=True)

    # ---- Create, step 1: what?
    def pick_pack_folder(self):
        if d := QFileDialog.getExistingDirectory(self, "Folder to pack"):
            self.bring([d])

    def pick_pack_files(self):
        files, _ = QFileDialog.getOpenFileNames(self, "Files to pack")
        if files:
            self.bring(files)

    def bring(self, paths):
        """More files or folders to pack, wherever the Create side is just now."""
        if self.create_stack.currentIndex() == 3:
            self.new_pack()
        self.goto(0, "create")
        self.add_sources(paths)

    def add_sources(self, paths):
        have = set(self.sources)
        for p in dict.fromkeys(map(str, map(Path, paths))):
            if p not in have and os.path.exists(p):
                self.sources.append(p)
        self.cchoose.show_sources(self.sources)
        self.count_sources()

    def remove_source(self, path):
        self.sources = [s for s in self.sources if s != path]
        self.sizes.pop(path, None)
        self.add_sources([])        # draw them again

    def clear_sources(self):
        self.sources, self.sizes = [], {}
        self.add_sources([])

    def count_sources(self):
        """Count what was chosen in the background: a folder can hold a million files."""
        self.counting += 1
        turn, todo = self.counting, [p for p in self.sources if p not in self.sizes]

        def job():
            found, last = {}, time.monotonic()
            for path in todo:
                found[path] = measure(path, lambda: turn != self.counting)
                if turn != self.counting:
                    return
                if time.monotonic() - last > 0.2:       # not for every one of thousands
                    self.counted.emit(found)
                    found, last = {}, time.monotonic()
            self.counted.emit(found)
        if todo:
            self.counter = threading.Thread(target=job, daemon=True)
            self.counter.start()
        self.show_counts({})

    def show_counts(self, found):
        chosen = set(self.sources)
        self.sizes.update((path, n) for path, n in found.items() if path in chosen)
        for r in self.cchoose.rows:
            if r.path in self.sizes:
                r.show_size(*self.sizes[r.path])
        total = self.total()
        self.cchoose.count.setText(f"{plural(total[0], 'file')}, {human(total[1])}" if total else "")
        self.refresh_pack()

    def total(self):
        """(files, bytes, links) of everything that was chosen. None = not counted yet."""
        found = [self.sizes.get(p) for p in self.sources]
        return None if None in found or not found else tuple(map(sum, zip(*found)))

    # ---- Create, step 2: how?
    def to_options(self):
        if not self.sources:
            return
        if self.coptions.name.text().strip() in ("", self.suggested):      # not one that was typed
            p = Path(self.sources[0])
            if len(self.sources) > 1:
                name = p.parent.name
            else:
                name = p.name if p.is_dir() else output_name(p.stem)
            self.suggested = name or "Archive"
            self.coptions.name.setText(self.suggested)
        self.refresh_pack()
        self.goto(1)

    def pick_pack_out(self):
        if d := QFileDialog.getExistingDirectory(self, "Save the archive in"):
            self.set_pack_out(d)

    def set_pack_out(self, d):
        self.pack_out = d
        self.coptions.out_label.setText(d or "Next to what is packed")
        self.refresh_pack()

    def pack_name(self):
        name = self.coptions.name.text().strip() or "Archive"
        return name if name.lower().endswith(".7z") else name + ".7z"

    def pack_target(self):
        return (Path(self.pack_out) if self.pack_out else Path(self.sources[0]).parent) / self.pack_name()

    def refresh_pack(self):
        o = self.coptions
        o.show_estimate(self.pack_name(), self.total())
        Form.show_row(o.custom_row, o.split.currentData() == -1)
        pw, again = o.pw.text(), o.pw2.text()
        o.pw2.setEnabled(bool(pw or again))
        Form.show_row(o.hide_row, bool(pw))
        note, wrong, tone = "", bad_name(self.pack_name()), "bad"
        if not wrong and self.sources and not can_write(self.pack_target().parent):
            wrong = "No permission to write to that folder. Change it under Save to"
        if pw and pw == again:
            note = ("A short password is easy to guess. " if len(pw) < 8 else "") + (
                "Nobody can open the archive without it, so keep it somewhere safe")
        elif not wrong and pw.startswith(again) and pw:
            wrong, tone = "Repeat the password", "soft"
        elif not wrong and pw != again:
            wrong = "The two passwords are different"
        say(o.pw_note, note, "warn" if len(pw) < 8 else "soft")
        Form.show_row(o.pw_note_row, bool(note))
        o.hint.setText(wrong)
        if o.hint.property("tone") != tone:
            restyle(o.hint, tone=tone)
        o.go.setEnabled(bool(self.sources) and not wrong)

    def start_pack(self):
        if not self.sources:
            return
        if not self.have_7z():
            self.coptions.hint.setText("7-Zip is not installed. Install it, then try again")
            return
        o, target = self.coptions, self.pack_target()
        part, total = o.volume_bytes(), self.total()
        old = old_files(target, part, o.sums.isChecked())
        if old and not confirm(self, f"Replace {old[0].name}?", "It is in that folder already. It is "
                               "deleted as soon as the new archive is ready.", "Replace"):
            return
        room = space([(target.parent, total[1])]) if total else None
        if room and room[0] > room[1] and not confirm(
                self, "Make the archive without enough room?", f"It can need up to {human(room[0])}, and "
                f"only {human(room[1])} is free on that disk.", "Make it anyway"):
            return
        self.cprogress.begin("Making the archive", target.name,
                             o.preview.parts or [Part(target.name, 1)], total[1] if total else 0)
        self.goto(2, "create")
        self.packer.pack(self.sources, target, o.pw.text(), o.hide_names.isChecked(), o.level_value(),
                         part, replace=bool(old), check=o.check.isChecked(), checksums=o.sums.isChecked())

    def packed(self, res, cancelled):
        self.cdone.show_result(res, cancelled)
        self.goto(3, "create")
        QApplication.alert(self)

    def new_pack(self):
        self.clear_sources()
        for w in (self.coptions.name, self.coptions.pw, self.coptions.pw2):   # they belong to the
            w.clear()                                                         # last archive
        self.goto(0, "create")

    # ---- coming and going
    def changeEvent(self, e):
        super().changeEvent(e)
        if e.type() == QEvent.Type.ActivationChange and self.isActiveWindow() \
                and self.extract_stack.currentIndex() == 1 and self.check.isEnabled():
            self.refresh()      # back from another program: there may be more room now, or a new folder

    def closeEvent(self, e):
        if (self.running_now("extract") or self.running_now("create")) and not confirm(
                self, "Stop and quit?", "A job is still running. Files that are finished are kept, "
                "what is half done is removed.", "Stop and quit"):
            e.ignore()
            return
        self.counting += 1                      # stops the counting
        if self.counter:
            self.counter.join(5)
        for w in (self.worker, self.packer):
            w.cancel()
        for w in (self.worker, self.packer):    # let them clean up
            w.wait(15)
        self.remember()
        e.accept()


def make_app(args):
    app = QApplication(args)
    app.setApplicationName(APP_NAME)
    app.setDesktopFileName("split7z-extractor")
    app.setStyle("Fusion")
    one_font(app)
    return app


def one_font(app):
    """The same letters everywhere, and not too small: some systems give buttons a font of their own."""
    f = app.font()
    f.setPointSizeF(max(f.pointSizeF(), 11))
    app.setFont(f)


def main():
    app = make_app(sys.argv)
    sys.excepthook = unexpected
    w = Window()
    if "--which-7z" in sys.argv:        # a self-check for the build: can Qt and 7-Zip be used?
        print(f"{APP_NAME} {VERSION}, {name_of(w.seven)} at {w.seven}")
        sys.exit(0 if w.seven and version_of(w.seven) > (0, 0) else 1)
    w.show()
    if targets := [a for a in sys.argv[1:] if os.path.exists(a)]:
        w.load(targets)          # opened from the file manager or a terminal
    sys.exit(app.exec())


if __name__ == "__main__":
    main()
