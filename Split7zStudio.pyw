#!/usr/bin/env python3
"""
Split 7z Studio - extract and create split 7-Zip archives (name.7z.001, .002, ... or
name_7z.001, ...) on Linux and Windows, in four simple steps:

  1 Choose   pick (or drop) the folder with the parts, or the .001 file
  2 Check    see every archive found, missing parts, whether a password is needed
  3 Extract  one progress bar for everything, with Cancel
  4 Done     what worked, what did not and why, and Open folder

Needs Python 3.9+, PySide6 and 7-Zip:
  Linux:   sudo apt install 7zip ;  pip install PySide6-Essentials
  Windows: Python from python.org, 7-Zip from 7-zip.org, then
           pip install PySide6-Essentials ; double-click this file
"""
import os
import re
import shutil
import subprocess
import sys
import threading
from contextlib import contextmanager, nullcontext
from dataclasses import dataclass, field
from pathlib import Path

try:
    from PySide6.QtCore import QObject, QPointF, QRectF, Qt, QUrl, Signal
    from PySide6.QtGui import (QColor, QDesktopServices, QFont, QIcon, QLinearGradient,
                               QPainter, QPalette)
    from PySide6.QtWidgets import (
        QApplication, QButtonGroup, QCheckBox, QComboBox, QFileDialog, QFrame, QGridLayout,
        QHBoxLayout, QLabel, QLineEdit, QMainWindow, QMessageBox, QProgressBar, QPushButton,
        QRadioButton, QScrollArea, QSizePolicy, QSpinBox, QStackedWidget, QVBoxLayout, QWidget,
    )
except ImportError:  # show the problem even when started without a terminal
    MSG = ("This app needs PySide6.\n\nInstall it with:\n    pip install PySide6-Essentials\n"
           "then start the app again.")
    try:
        import tkinter
        from tkinter import messagebox
        tkinter.Tk().withdraw()
        messagebox.showerror("Split 7z Studio", MSG)
    except Exception:
        print(MSG, file=sys.stderr)
    sys.exit(1)

APP_NAME = "Split 7z Studio"
SIGNATURE = b"7z\xbc\xaf\x27\x1c"
FIRST_PART = re.compile(r"^(?P<base>.+?)\.0*1$")
SEARCH_DEPTH = 3     # how many folder levels below the chosen one are searched
BROKEN_FILE = re.compile(r"ERROR: (?:CRC Failed|Data Error|Unavailable data|Unexpected end)"
                         r"[^:]*? : (.+)$")
NO_WINDOW = 0x08000000 if os.name == "nt" else 0  # no console window for 7z on Windows

# ---------------------------------------------------------------- look (as Photo Sorter)
C = {
    "bg": "#0d1117", "panel": "#161b22", "deep": "#0a0e14", "raised": "#21262d",
    "border": "#30363d", "border_soft": "#262c36", "border_hover": "#484f58",
    "line": "#1f2630", "text": "#e6edf3", "muted": "#8b949e", "disabled": "#6e7681",
    "accent_from": "#06b6d4", "accent_to": "#8b5cf6", "brand_from": "#22d3ee",
    "brand_to": "#a78bfa", "on_accent": "#ffffff", "focus": "#22d3ee",
    "selection": "#12384a", "danger": "#f85149", "tag_bg": "#3b1d24", "tag_text": "#ff9aa8",
    "ok": "#3fb950", "ok_bg": "#12301f", "warn": "#d29922", "warn_bg": "#3a2c0d",
}
GRADIENT = (f"qlineargradient(x1:0, y1:0, x2:1, y2:0, "
            f"stop:0 {C['accent_from']}, stop:1 {C['accent_to']})")
STYLE = f"""
QMainWindow, QDialog, QWidget#page {{ background: {C['bg']}; }}
QLabel {{ color: {C['text']}; }}
QLabel#muted {{ color: {C['muted']}; }}
QLabel#heading {{ font-weight: bold; }}
QLabel#pillOk {{ background: {C['ok_bg']}; color: {C['ok']}; border-radius: 9px; padding: 2px 10px; }}
QLabel#pillBad {{ background: {C['tag_bg']}; color: {C['tag_text']}; border-radius: 9px; padding: 2px 10px; }}
QLabel#pillLock {{ background: {C['warn_bg']}; color: {C['warn']}; border-radius: 9px; padding: 2px 10px; }}
QLabel#pillInfo {{ background: {C['selection']}; color: {C['focus']}; border-radius: 9px; padding: 2px 10px; }}
QPushButton {{ background: {C['raised']}; color: {C['text']}; border: 1px solid {C['border']};
    border-radius: 8px; padding: 8px 16px; }}
QPushButton:hover {{ border-color: {C['border_hover']}; }}
QPushButton:pressed {{ background: {C['border']}; }}
QPushButton:focus {{ border: 2px solid {C['focus']}; padding: 7px 15px; }}
QPushButton:disabled {{ background: {C['panel']}; color: {C['disabled']}; border-color: {C['border_soft']}; }}
QPushButton#primary {{ background: {GRADIENT}; color: {C['on_accent']}; font-weight: bold;
    border: 1px solid transparent; }}
QPushButton#primary:focus {{ border: 2px solid {C['focus']}; }}
QPushButton#primary:disabled {{ background: {C['raised']}; color: {C['disabled']}; border-color: {C['border_soft']}; }}
QPushButton#link {{ background: transparent; border: none; color: {C['focus']}; padding: 2px 4px; }}
QPushButton#link:hover {{ text-decoration: underline; }}
QPushButton#tab {{ background: transparent; color: {C['muted']}; text-align: left;
    border: 1px solid transparent; border-radius: 8px; padding: 9px 12px; font-weight: bold; }}
QPushButton#tab:hover {{ color: {C['text']}; border-color: {C['border']}; }}
QPushButton#tab:checked {{ background: {C['panel']}; color: {C['text']};
    border-color: {C['border_soft']}; }}
QPushButton#tab:focus {{ border: 2px solid {C['focus']}; padding: 8px 11px; }}
QLineEdit, QComboBox, QSpinBox {{ background: {C['panel']}; color: {C['text']};
    border: 1px solid {C['border']}; border-radius: 8px; padding: 7px 9px;
    selection-background-color: {C['selection']}; }}
QLineEdit:focus, QComboBox:focus, QSpinBox:focus {{ border: 2px solid {C['focus']}; padding: 6px 8px; }}
QComboBox QAbstractItemView {{ background: {C['panel']}; color: {C['text']};
    border: 1px solid {C['border']}; selection-background-color: {C['selection']};
    selection-color: {C['text']}; outline: none; }}
QComboBox::drop-down {{ border: none; width: 22px; }}
QComboBox::down-arrow {{ width: 0; height: 0; border-left: 5px solid transparent;
    border-right: 5px solid transparent; border-top: 6px solid {C['muted']}; margin-right: 8px; }}
QSpinBox::up-button, QSpinBox::down-button {{ width: 18px; background: {C['raised']};
    border: none; }}
QSpinBox::up-arrow {{ width: 0; height: 0; border-left: 4px solid transparent;
    border-right: 4px solid transparent; border-bottom: 5px solid {C['text']}; }}
QSpinBox::down-arrow {{ width: 0; height: 0; border-left: 4px solid transparent;
    border-right: 4px solid transparent; border-top: 5px solid {C['text']}; }}
QCheckBox {{ color: {C['text']}; spacing: 8px; }}
QCheckBox::indicator {{ width: 16px; height: 16px; background: {C['panel']};
    border: 1px solid {C['border_hover']}; border-radius: 4px; }}
QCheckBox::indicator:checked {{ background: {C['focus']}; border-color: {C['focus']}; }}
QFrame#card {{ background: {C['panel']}; border: 1px solid {C['border_soft']}; border-radius: 10px; }}
QFrame#drop {{ background: {C['panel']}; border: 2px dashed {C['border']}; border-radius: 14px; }}
QFrame#drop[hot="true"] {{ border-color: {C['focus']}; background: {C['selection']}; }}
QWidget#sidebar {{ background: {C['deep']}; border-right: 1px solid {C['line']}; }}
QScrollArea {{ background: transparent; border: none; }}
QScrollArea > QWidget > QWidget {{ background: transparent; }}
QScrollBar:vertical {{ background: transparent; width: 10px; }}
QScrollBar::handle {{ background: {C['border']}; border-radius: 5px; min-height: 24px; }}
QScrollBar::add-line, QScrollBar::sub-line {{ height: 0; }}
QProgressBar {{ background: {C['raised']}; border: none; border-radius: 6px; max-height: 12px;
    min-height: 12px; color: transparent; }}
QProgressBar::chunk {{ background: {GRADIENT}; border-radius: 6px; }}
QMessageBox {{ background: {C['bg']}; }}
"""


# ---------------------------------------------------------------- 7-Zip helpers
def bundled_7z():
    """A 7-Zip packaged with the app (so a built one-file app needs nothing installed).
    Looks next to the executable and in PyInstaller's unpack dir."""
    names = ("7z.exe", "7za.exe", "7zz.exe") if os.name == "nt" else ("7zz", "7za", "7z")
    roots = []
    if getattr(sys, "frozen", False):                 # built with PyInstaller
        roots.append(Path(sys.executable).parent)
        if hasattr(sys, "_MEIPASS"):
            roots.append(Path(sys._MEIPASS))
    roots.append(Path(__file__).resolve().parent)     # running as a plain script
    for root in roots:
        for sub in ("", "bin", "7zip"):
            for name in names:
                p = root / sub / name
                if p.exists():
                    return str(p)
    return None


def app_icon_path():
    """The app's own icon, bundled next to the executable / in the unpack dir."""
    roots = []
    if getattr(sys, "frozen", False):
        roots.append(Path(sys.executable).parent)
        if hasattr(sys, "_MEIPASS"):
            roots.append(Path(sys._MEIPASS))
    roots.append(Path(__file__).resolve().parent)
    for root in roots:
        for name in ("app_icon.png", "app.ico"):
            p = root / name
            if p.exists():
                return str(p)
    return None


def find_7z():
    got = bundled_7z()
    if got:
        return got
    for name in ("7z", "7zz", "7za"):
        path = shutil.which(name)
        if path:
            return path
    if os.name == "nt":
        for env in ("ProgramFiles", "ProgramW6432", "ProgramFiles(x86)"):
            root = os.environ.get(env)
            if root and (Path(root) / "7-Zip" / "7z.exe").exists():
                return str(Path(root) / "7-Zip" / "7z.exe")
    return None


def is_7z(path):
    try:
        with open(path, "rb") as f:
            return f.read(6) == SIGNATURE
    except OSError:
        return False


def human(n):
    for unit in ("B", "KB", "MB", "GB", "TB"):
        if n < 1024 or unit == "TB":
            return f"{n} B" if unit == "B" else f"{n:.1f} {unit}"
        n /= 1024


def output_name(base):
    return re.sub(r"[._]7z$", "", base, flags=re.IGNORECASE)


def run_7z(seven, args):
    return subprocess.run([seven, *args], capture_output=True, text=True, errors="replace",
                          stdin=subprocess.DEVNULL, creationflags=NO_WINDOW)


def reason(text):
    low = text.lower()
    if "wrong password" in low or "can not open encrypted" in low or "cannot open encrypted" in low:
        return "Wrong or missing password"
    if "crc failed" in low or "data error" in low:
        return "A part is damaged. Download it again."
    if "unexpected end" in low or "missing volume" in low or "is not archive" in low:
        return "A part is missing or not fully downloaded"
    if "no space" in low or "disk full" in low:
        return "Not enough free disk space"
    if "cancel" in low:
        return "Cancelled"
    errors = [ln.strip() for ln in text.splitlines() if "ERROR" in ln.upper()]
    return errors[-1] if errors else "7-Zip could not extract it"


@dataclass
class Archive:
    first: Path
    base: str
    parts: list
    missing: list
    size: int = 0
    files: int = 0
    unpacked: int = 0
    locked: bool = False
    problem: str = ""
    result: str = ""        # "" / "ok" / "partial" / "fail" / "skip"
    message: str = ""
    out: Path = None
    damaged: list = field(default_factory=list)   # files that came out broken

    @property
    def name(self):
        return output_name(self.base)

    @property
    def saved(self):
        return max(self.files - len(self.damaged), 0)


# A missing middle part is replaced, while 7-Zip runs, by a stand-in of the same size
# full of zeros (sparse: it takes no disk space on Linux). 7-Zip can then open the
# archive; files outside the missing part come out whole, files inside it broken.
# A marker file next to each stand-in lets a later scan remove any left by a crash.
MARK_END = ".rescue-stand-in"
MARK = ".{}" + MARK_END


@contextmanager
def stand_ins(a):
    made = []
    try:
        size = a.parts[0].stat().st_size
        for name in a.missing:
            part, mark = a.first.with_name(name), a.first.with_name(MARK.format(name))
            made.append((part, mark))
            mark.write_text("Temporary stand-in made by Split 7z Studio. Safe to delete.\n")
            with open(part, "xb") as f:   # "x": never overwrite a real file
                f.truncate(size)
        yield
    finally:
        for part, mark in made:
            if mark.exists():
                part.unlink(missing_ok=True)
                mark.unlink(missing_ok=True)


def remove_stale_stand_ins(folder):
    for mark in folder.glob(MARK.format("*")):
        name = mark.name[1:-len(MARK_END)]   # ".X.7z.002.rescue-stand-in" -> "X.7z.002"
        (folder / name).unlink(missing_ok=True)
        mark.unlink(missing_ok=True)


@dataclass
class PackResult:
    out_file: Path
    ok: bool = False
    message: str = ""
    parts: list = field(default_factory=list)
    size: int = 0

    @property
    def name(self):
        return self.out_file.name

    @property
    def folder(self):
        return self.out_file.parent


def collect(target):
    """Every split 7z archive at target (a folder, or one first-part file)."""
    target = Path(target)
    if target.is_file():
        firsts = [target] if FIRST_PART.match(target.name) else []
    elif target.is_dir():
        firsts = []
        top = len(target.parts)
        for folder, dirs, files in os.walk(target):
            dirs[:] = sorted(d for d in dirs if not d.startswith("."))
            if len(Path(folder).parts) - top >= SEARCH_DEPTH:
                dirs[:] = []    # don't search too deep
            firsts += [Path(folder) / f for f in sorted(files)
                       if FIRST_PART.match(f) and is_7z(Path(folder) / f)]
    else:
        firsts = []
    found = []
    for folder in {f.parent for f in firsts}:
        remove_stale_stand_ins(folder)
    for first in firsts:
        base = FIRST_PART.match(first.name).group("base")
        width = len(first.name) - len(base) - 1
        pat = re.compile(re.escape(base) + r"\.(\d+)$")
        nums = [int(m.group(1)) for p in first.parent.iterdir() if (m := pat.match(p.name))]
        parts, missing = [], []
        for n in range(1, max(nums, default=1) + 1):
            p = first.with_name(f"{base}.{n:0{width}d}")
            (parts if p.exists() else missing).append(p if p.exists() else p.name)
        a = Archive(first, base, parts, missing, size=sum(p.stat().st_size for p in parts))
        found.append(a)
    return found


def probe(seven, a, password=""):
    """Fill in files, unpacked size and whether a password is needed."""
    try:
        with stand_ins(a) if a.missing else nullcontext():
            r = run_7z(seven, ["l", "-slt", "-p" + password, str(a.first)])
    except OSError:
        a.problem = "Missing parts, and this folder can't be written to, so nothing can be rescued"
        return
    out = r.stdout + r.stderr
    if r.returncode != 0:
        if "password" in out.lower() or "encrypted" in out.lower():
            a.locked = True     # even the file names are hidden
        elif ("unexpected end" in out.lower() or "can not open" in out.lower()
              or "cannot open" in out.lower()) and a.parts[-1].stat().st_size == a.parts[0].stat().st_size:
            a.problem = ("The last part is missing. It holds the list of files, "
                         "so nothing can be extracted without it")
        else:
            a.problem = reason(out)
        return
    a.locked = "Encrypted = +" in out
    a.files = a.unpacked = 0
    entries = out.split("\n----------\n", 1)[-1]   # skip the archive's own details
    for block in entries.split("\n\n"):
        if "Path = " in block and not re.search(r"^Attributes = D", block, re.M):
            a.files += 1
            m = re.search(r"^Size = (\d+)", block, re.M)
            a.unpacked += int(m.group(1)) if m else 0


# ---------------------------------------------------------------- small widgets
def label(text, name=None, scale=1.0, bold=False, wrap=False):
    w = QLabel(text)
    if name:
        w.setObjectName(name)
    if scale != 1.0 or bold:
        f = w.font()
        f.setPointSizeF(f.pointSizeF() * scale)
        if bold:
            f.setWeight(QFont.Weight.Bold)
        w.setFont(f)
    w.setWordWrap(wrap)
    return w


def button(text, primary=False, name=None):
    b = QPushButton(text)
    if primary:
        b.setObjectName("primary")
    elif name:
        b.setObjectName(name)
    b.setCursor(Qt.CursorShape.PointingHandCursor)
    return b


def page_layout(page, heading, sub=None):
    page.setObjectName("page")
    lay = QVBoxLayout(page)
    lay.setContentsMargins(36, 28, 36, 24)
    lay.setSpacing(14)
    lay.addWidget(label(heading, "heading", scale=1.6, bold=True))
    if sub:
        lay.addWidget(label(sub, "muted", wrap=True))
    return lay


class Brand(QWidget):
    """'◆ Split 7z Studio', with 'Studio' in the brand gradient."""

    def __init__(self):
        super().__init__()
        self.setMinimumHeight(64)

    def paintEvent(self, _):
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        f = self.font()
        f.setPointSizeF(f.pointSizeF() * 1.15)
        f.setWeight(QFont.Weight.Bold)
        p.setFont(f)
        fm = p.fontMetrics()
        x, y = 20, 26 + fm.ascent() // 2
        grad = QLinearGradient(QPointF(x, 0), QPointF(x + 14, 14))
        grad.setColorAt(0, QColor(C["brand_from"]))
        grad.setColorAt(1, QColor(C["brand_to"]))
        p.setBrush(grad)
        p.setPen(Qt.PenStyle.NoPen)
        cy = y - fm.ascent() / 2 + 2
        p.drawPolygon([QPointF(x + 6, cy - 7), QPointF(x + 13, cy), QPointF(x + 6, cy + 7),
                       QPointF(x - 1, cy)])
        x += 22
        p.setPen(QColor(C["text"]))
        p.drawText(x, y, "Split 7z ")
        x += fm.horizontalAdvance("Split 7z ")
        word = "Studio"
        g2 = QLinearGradient(QPointF(x, 0), QPointF(x + fm.horizontalAdvance(word), 0))
        g2.setColorAt(0, QColor(C["brand_from"]))
        g2.setColorAt(1, QColor(C["brand_to"]))
        p.setPen(Qt.PenStyle.SolidLine)
        pen = p.pen()
        pen.setBrush(g2)
        p.setPen(pen)
        p.drawText(x, y, word)


class Steps(QWidget):
    """The sidebar's list of steps; the current one is lit."""

    EXTRACT = (("Choose", "Pick the parts"), ("Check", "See what's inside"),
               ("Extract", "Wait a moment"), ("Done", "Open your files"))
    CREATE = (("Choose", "Pick what to pack"), ("Options", "Password & parts"),
              ("Pack", "Wait a moment"), ("Done", "Open the archive"))

    def __init__(self):
        super().__init__()
        self.current = 0
        self.steps = self.EXTRACT
        self.setMinimumHeight(len(self.steps) * 58)

    def set_mode(self, create):
        self.steps = self.CREATE if create else self.EXTRACT
        self.update()

    def set_step(self, i):
        self.current = i
        self.update()

    def paintEvent(self, _):
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        base = self.font()
        small = QFont(base)
        small.setPointSizeF(base.pointSizeF() * 0.85)
        bold = QFont(base)
        bold.setWeight(QFont.Weight.Bold)
        for i, (name, hint) in enumerate(self.steps):
            top = i * 58
            cx, cy, r = 34, top + 22, 13
            if i < len(self.steps) - 1:  # the line to the next step
                p.setPen(QColor(C["border"]))
                p.drawLine(QPointF(cx, cy + r + 3), QPointF(cx, cy + 58 - r - 3))
            done, now = i < self.current, i == self.current
            if now:
                g = QLinearGradient(QPointF(cx - r, cy - r), QPointF(cx + r, cy + r))
                g.setColorAt(0, QColor(C["accent_from"]))
                g.setColorAt(1, QColor(C["accent_to"]))
                p.setBrush(g)
                p.setPen(Qt.PenStyle.NoPen)
            elif done:
                p.setBrush(QColor(C["selection"]))
                p.setPen(QColor(C["focus"]))
            else:
                p.setBrush(QColor(C["panel"]))
                p.setPen(QColor(C["border"]))
            p.drawEllipse(QPointF(cx, cy), r, r)
            p.setFont(bold)
            p.setPen(QColor(C["on_accent"] if now else C["focus"] if done else C["muted"]))
            p.drawText(QRectF(cx - r, cy - r, 2 * r, 2 * r), Qt.AlignmentFlag.AlignCenter,
                       "✓" if done else str(i + 1))
            p.setPen(QColor(C["text"] if now or done else C["muted"]))
            p.drawText(QPointF(cx + 24, cy - 1), name)
            p.setFont(small)
            p.setPen(QColor(C["muted"] if now else C["disabled"]))
            p.drawText(QPointF(cx + 24, cy + 16), hint)


class DropZone(QFrame):
    dropped = Signal(list)

    def __init__(self, title="Drop the folder or the .001 file here",
                 folder_text="Choose folder…", file_text="Choose .001 file…", height=250):
        super().__init__()
        self.setObjectName("drop")
        self.setAcceptDrops(True)
        self.setMinimumHeight(height)
        lay = QVBoxLayout(self)
        lay.setAlignment(Qt.AlignmentFlag.AlignCenter)
        lay.setSpacing(10)
        icon = label("⇩", scale=3.2)
        icon.setStyleSheet(f"color: {C['focus']};")
        icon.setAlignment(Qt.AlignmentFlag.AlignCenter)
        lay.addWidget(icon)
        t = label(title, scale=1.2, bold=True)
        t.setAlignment(Qt.AlignmentFlag.AlignCenter)
        lay.addWidget(t)
        o = label("or", "muted")
        o.setAlignment(Qt.AlignmentFlag.AlignCenter)
        lay.addWidget(o)
        row = QHBoxLayout()
        row.setSpacing(10)
        row.addStretch()
        self.folder_btn = button(folder_text, primary=True)
        self.file_btn = button(file_text)
        row.addWidget(self.folder_btn)
        row.addWidget(self.file_btn)
        row.addStretch()
        lay.addLayout(row)

    def _hot(self, on):
        self.setProperty("hot", "true" if on else "false")
        self.style().unpolish(self)
        self.style().polish(self)

    def dragEnterEvent(self, e):
        if e.mimeData().hasUrls():
            e.acceptProposedAction()
            self._hot(True)

    def dragLeaveEvent(self, _):
        self._hot(False)

    def dropEvent(self, e):
        self._hot(False)
        paths = [u.toLocalFile() for u in e.mimeData().urls() if u.isLocalFile()]
        if paths:
            self.dropped.emit(paths)


def pill(text, kind):
    w = QLabel(text)
    w.setObjectName({"ok": "pillOk", "bad": "pillBad", "lock": "pillLock"}.get(kind, "pillInfo"))
    w.setSizePolicy(QSizePolicy.Policy.Fixed, QSizePolicy.Policy.Fixed)
    return w


class ArchiveCard(QFrame):
    def __init__(self, a, result_mode=False, show_folder=False):
        super().__init__()
        self.setObjectName("card")
        lay = QHBoxLayout(self)
        lay.setContentsMargins(16, 12, 16, 12)
        lay.setSpacing(14)
        sign, colour = {"ok": ("✔", C["ok"]), "partial": ("⚠", C["warn"])}.get(
            a.result, ("✖", C["danger"]))
        icon = label(sign if result_mode else "📦", scale=1.6)
        if result_mode:
            icon.setStyleSheet(f"color: {colour};")
        lay.addWidget(icon)
        text = QVBoxLayout()
        text.setSpacing(2)
        text.addWidget(label(a.name, bold=True))
        if result_mode:
            detail = (f"Extracted to  {a.out}" if a.result == "ok" else a.message)
            if a.result == "partial":
                names = [Path(x).name for x in a.damaged]
                detail += "\nDamaged: " + ", ".join(names[:4]) + (
                    f"  and {len(names) - 4} more" if len(names) > 4 else "")
        else:
            bits = [f"{len(a.parts)} part{'s' if len(a.parts) != 1 else ''}", human(a.size)]
            if a.files:
                bits.insert(0, f"{a.files} files")
            if show_folder:
                bits.append("in  " + a.first.parent.name)
            detail = "  ·  ".join(bits)
        d = label(detail, "muted", wrap=True)
        d.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
        text.addWidget(d)
        lay.addLayout(text, 1)
        if result_mode:
            if a.result == "ok":
                lay.addWidget(pill("Parts deleted" if a.message == "deleted" else "Done", "ok"))
                b = button("Open")
                b.clicked.connect(lambda: open_path(a.out))
                lay.addWidget(b)
            elif a.result == "partial":
                lay.addWidget(pill("Partly saved", "lock"))
                if a.out and a.out.exists():
                    b = button("Open")
                    b.clicked.connect(lambda: open_path(a.out))
                    lay.addWidget(b)
            else:
                lay.addWidget(pill("Skipped" if a.result == "skip" else "Failed", "bad"))
        elif a.problem:
            p = pill("Can't extract", "bad")
            p.setToolTip(a.problem)
            lay.addWidget(p)
            d.setText(d.text() + "\n" + a.problem)
        elif a.missing:
            short = ", ".join("." + m.rsplit(".", 1)[-1] for m in a.missing[:3])
            lay.addWidget(pill(f"Missing {short}{'…' if len(a.missing) > 3 else ''}"
                               " · can rescue the rest", "lock"))
        elif a.locked:
            lay.addWidget(pill("🔒 Needs password", "lock"))
        else:
            lay.addWidget(pill("Ready", "ok"))


def open_path(path):
    QDesktopServices.openUrl(QUrl.fromLocalFile(str(path)))


def scroll_of(widget):
    s = QScrollArea()
    s.setWidgetResizable(True)
    s.setFrameShape(QFrame.Shape.NoFrame)
    s.setWidget(widget)
    return s


# ---------------------------------------------------------------- background work
class Bridge(QObject):
    scanned = Signal(list)
    progress = Signal(int, str, int, int)   # overall %, archive name, index, count
    finished = Signal(list, bool)           # archives, cancelled
    packed = Signal(object, bool)           # PackResult, cancelled


class Worker:
    def __init__(self, seven, bridge):
        self.seven, self.bridge = seven, bridge
        self.proc = None
        self.cancelled = False

    def scan(self, target):
        def job():
            found = collect(target)
            for a in found:
                probe(self.seven, a)
            self.bridge.scanned.emit(found)
        threading.Thread(target=job, daemon=True).start()

    def cancel(self):
        self.cancelled = True
        if self.proc and self.proc.poll() is None:
            self.proc.terminate()

    def extract(self, archives, password, out_root, delete, test, rescue):
        self.cancelled = False

        def job():
            todo = [a for a in archives if not a.problem and (rescue or not a.missing)]
            total = sum(a.size for a in todo) or 1
            done_bytes = 0
            for a in archives:
                a.damaged = []
                if a not in todo:
                    a.result, a.message = "skip", (
                        a.problem or "Skipped: missing " + ", ".join(a.missing))
            for i, a in enumerate(todo):
                if self.cancelled:
                    a.result, a.message = "skip", "Cancelled"
                    continue
                if a.locked and not a.files:   # names were hidden: count with the password
                    probe(self.seven, a, password)
                a.out = Path(out_root) / a.name if out_root else a.first.parent / a.name
                cmd = [self.seven, "t" if test else "x", str(a.first), "-p" + password,
                       "-y", "-bsp1", "-bso1", "-bse1"]
                if not test:
                    cmd += [f"-o{a.out}", "-aoa"]
                self.bridge.progress.emit(int(done_bytes * 100 / total), a.name, i + 1, len(todo))
                try:
                    with stand_ins(a) if a.missing else nullcontext():
                        code, tail, broken = self._run(cmd, a, done_bytes, total, i, len(todo))
                except OSError as e:
                    code, tail, broken = 1, f"Could not make the stand-in parts: {e}", []
                done_bytes += a.size
                self._judge(a, code, tail, broken, test, delete)
            self.bridge.progress.emit(100, "", len(todo), len(todo))
            self.bridge.finished.emit(archives, self.cancelled)
        threading.Thread(target=job, daemon=True).start()

    def _judge(self, a, code, tail, broken, test, delete):
        if self.cancelled:
            a.result, a.message = "fail", "Cancelled"
        elif code == 0:
            a.result, a.message = "ok", "tested" if test else ""
            if delete and not test:
                for p in a.parts:
                    p.unlink(missing_ok=True)
                for sfv in a.first.parent.glob(a.base + "*.sfv"):
                    sfv.unlink(missing_ok=True)
                a.message = "deleted"
        elif broken and a.files and len(broken) < a.files:
            # Some files came out broken, the rest are whole. (A broken file in an
            # encrypted archive is reported as "Wrong password?": a real wrong
            # password breaks every file, and then this branch is not taken.)
            a.result, a.damaged = "partial", sorted(broken)
            a.message = f"{a.saved} of {a.files} files saved, {len(broken)} damaged"
            if not test:
                try:
                    report = a.out / "DAMAGED FILES.txt"
                    report.write_text(
                        "These files came from a missing or damaged part of the archive "
                        "and are broken.\nThey may not open. Download the missing or damaged "
                        "part again and extract again to get them back.\n\n"
                        + "\n".join(a.damaged) + "\n", encoding="utf-8")
                    a.message += "  (listed in DAMAGED FILES.txt)"
                except OSError:
                    pass
        else:
            a.result, a.message = "fail", reason(tail)

    def _run(self, cmd, a, before, total, i, count):
        tail, best, line, broken = "", 0, "", set()
        try:
            self.proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                         stdin=subprocess.DEVNULL, creationflags=NO_WINDOW)
        except OSError as e:
            return 1, str(e), []
        while True:
            chunk = self.proc.stdout.read1(4096)
            if not chunk:
                break
            text = chunk.decode("utf-8", "replace")
            tail = (tail + text)[-6000:]
            line += text
            *lines, line = re.split(r"[\r\n]", line)
            for ln in lines:   # e.g. "ERROR: CRC Failed : folder/file.mp4"
                m = BROKEN_FILE.search(ln.split("\b")[-1])
                if m:
                    broken.add(m.group(1).strip())
            pcts = [int(p) for p in re.findall(r"(\d{1,3})%", text) if int(p) <= 100]
            if pcts and max(pcts) > best:
                best = max(pcts)
                overall = (before + a.size * best / 100) * 100 / total
                self.bridge.progress.emit(int(overall), a.name, i + 1, count)
        return self.proc.wait(), tail, list(broken)

    def pack(self, sources, out_file, password, encrypt_names, level, vol_bytes):
        self.cancelled = False
        out_file = Path(out_file)

        def job():
            res = PackResult(out_file)
            cmd = [self.seven, "a", "-t7z", str(out_file), "-bsp1", "-bso1", "-bse1", "-y",
                   f"-mx={level}", "-ssw", "-scsUTF-8"]
            if password:
                cmd.append("-p" + password)
                cmd.append("-mhe=on" if encrypt_names else "-mhe=off")
            if vol_bytes:
                cmd.append(f"-v{vol_bytes}b")
            cmd += [str(s) for s in sources]
            code, tail = self._run_pack(cmd, out_file.name)
            if self.cancelled:
                res.message = "Cancelled"
            elif code == 0:
                res.ok = True
                res.parts = (sorted(out_file.parent.glob(out_file.name + ".*"))
                             if vol_bytes else [out_file])
                res.size = sum(p.stat().st_size for p in res.parts if p.exists())
            else:
                res.message = reason(tail) if "ERROR" in tail.upper() else (
                    tail.strip().splitlines()[-1] if tail.strip() else "7-Zip could not pack it")
            self.bridge.packed.emit(res, self.cancelled)
        threading.Thread(target=job, daemon=True).start()

    def _run_pack(self, cmd, name):
        tail, best = "", 0
        try:
            self.proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                         stdin=subprocess.DEVNULL, creationflags=NO_WINDOW)
        except OSError as e:
            return 1, str(e)
        while True:
            chunk = self.proc.stdout.read1(4096)
            if not chunk:
                break
            text = chunk.decode("utf-8", "replace")
            tail = (tail + text)[-6000:]
            pcts = [int(p) for p in re.findall(r"(\d{1,3})%", text) if int(p) <= 100]
            if pcts and max(pcts) > best:
                best = max(pcts)
                self.bridge.progress.emit(best, name, 1, 1)
        return self.proc.wait(), tail


# ---------------------------------------------------------------- the pages
class ChoosePage(QWidget):
    def __init__(self):
        super().__init__()
        lay = page_layout(self, "Choose your archive",
                          "Split archives come in pieces named like  name.7z.001,  name.7z.002 …  "
                          "Pick the folder they are in. Every archive in it (and in its subfolders) is found for you.")
        self.drop = DropZone()
        lay.addWidget(self.drop, 1)
        self.note = label("", "muted", wrap=True)
        lay.addWidget(self.note)
        tips = QFrame()
        tips.setObjectName("card")
        tl = QVBoxLayout(tips)
        tl.setContentsMargins(16, 12, 16, 12)
        tl.addWidget(label("How it works", bold=True))
        tl.addWidget(label("1. Choose the folder with all the parts.   2. Check the list, and type "
                           "the password if one is asked for.   3. Press Extract.   "
                           "4. Open your files.", "muted", wrap=True))
        lay.addWidget(tips)


class CheckPage(QWidget):
    def __init__(self):
        super().__init__()
        lay = page_layout(self, "Check before extracting")
        self.archives = []
        self.summary = label("", "muted", wrap=True)
        lay.addWidget(self.summary)

        self.list_host = QWidget()
        self.list_lay = QVBoxLayout(self.list_host)
        self.list_lay.setContentsMargins(0, 0, 4, 0)
        self.list_lay.setSpacing(8)
        lay.addWidget(scroll_of(self.list_host), 1)

        opts = QFrame()
        opts.setObjectName("card")
        ol = QVBoxLayout(opts)
        ol.setContentsMargins(16, 14, 16, 14)
        ol.setSpacing(10)

        self.pw_row = QWidget()
        pr = QHBoxLayout(self.pw_row)
        pr.setContentsMargins(0, 0, 0, 0)
        pr.addWidget(label("🔒  Password", bold=True))
        self.password = QLineEdit()
        self.password.setEchoMode(QLineEdit.EchoMode.Password)
        self.password.setPlaceholderText("Type the archive's password")
        pr.addWidget(self.password, 1)
        self.show_pw = QCheckBox("Show")
        self.show_pw.toggled.connect(lambda on: self.password.setEchoMode(
            QLineEdit.EchoMode.Normal if on else QLineEdit.EchoMode.Password))
        pr.addWidget(self.show_pw)
        ol.addWidget(self.pw_row)

        orow = QHBoxLayout()
        orow.addWidget(label("📁  Save to", bold=True))
        self.out_label = label("A new folder next to the parts", "muted")
        self.out_label.setSizePolicy(QSizePolicy.Policy.Ignored, QSizePolicy.Policy.Preferred)
        orow.addWidget(self.out_label, 1)
        self.out_btn = button("Change…")
        self.out_reset = button("Reset", name="link")
        orow.addWidget(self.out_reset)
        orow.addWidget(self.out_btn)
        ol.addLayout(orow)

        self.delete = QCheckBox("Delete the parts when extraction finishes without errors "
                                "(saves space)")
        ol.addWidget(self.delete)
        self.rescue = QCheckBox("Rescue: if parts are missing, save all the files that are "
                                "not in them")
        self.rescue.setChecked(True)
        self.rescue.setToolTip("Files that were inside the missing part come out broken and are "
                               "listed in DAMAGED FILES.txt.\nDamaged parts are always rescued "
                               "like this: 7-Zip saves every file it can.")
        ol.addWidget(self.rescue)
        lay.addWidget(opts)

        brow = QHBoxLayout()
        self.back = button("← Back")
        self.test = button("Test only")
        self.test.setToolTip("Check the archives for errors without extracting anything")
        self.go = button("Extract  →", primary=True)
        self.go.setMinimumWidth(150)
        brow.addWidget(self.back)
        brow.addStretch()
        self.hint = label("", "muted")
        brow.addWidget(self.hint)
        brow.addWidget(self.test)
        brow.addWidget(self.go)
        lay.addLayout(brow)

    def show_archives(self, archives):
        while self.list_lay.count():
            w = self.list_lay.takeAt(0).widget()
            if w:
                w.deleteLater()
        many = len({a.first.parent for a in archives}) > 1
        for a in archives:
            self.list_lay.addWidget(ArchiveCard(a, show_folder=many))
        self.list_lay.addStretch()
        self.archives = archives
        self.rescue.setVisible(any(a.missing and not a.problem for a in archives))
        self.update_summary()

    def ready(self):
        return [a for a in self.archives
                if not a.problem and (not a.missing or self.rescue.isChecked())]

    def update_summary(self):
        archives, ready = self.archives, self.ready()
        total = sum(a.unpacked or a.size for a in ready)
        n = len(archives)
        s = f"Found {n} archive{'s' if n != 1 else ''}."
        if ready:
            s += f"  {len(ready)} can be extracted ({human(total)})."
        rescued = [a for a in ready if a.missing]
        if rescued:
            s += f"  {len(rescued)} will be rescued: only the files outside the missing parts."
        if len(ready) < n:
            s += "  The others will be skipped."
        self.summary.setText(s)
        self.pw_row.setVisible(any(a.locked for a in ready))


class ProgressPage(QWidget):
    def __init__(self):
        super().__init__()
        lay = page_layout(self, "Extracting…")
        lay.addStretch(1)
        card = QFrame()
        card.setObjectName("card")
        cl = QVBoxLayout(card)
        cl.setContentsMargins(28, 28, 28, 28)
        cl.setSpacing(14)
        self.what = label("", scale=1.15, bold=True, wrap=True)
        cl.addWidget(self.what)
        self.bar = QProgressBar()
        self.bar.setRange(0, 100)
        cl.addWidget(self.bar)
        row = QHBoxLayout()
        self.count = label("", "muted")
        self.pct = label("0 %", scale=1.4, bold=True)
        row.addWidget(self.count)
        row.addStretch()
        row.addWidget(self.pct)
        cl.addLayout(row)
        lay.addWidget(card)
        lay.addWidget(label("You can keep using your computer. Big archives can take a few "
                            "minutes.", "muted", wrap=True))
        lay.addStretch(2)
        brow = QHBoxLayout()
        brow.addStretch()
        self.cancel = button("Cancel")
        brow.addWidget(self.cancel)
        lay.addLayout(brow)

    def set(self, pct, name, i, n, verb):
        self.bar.setValue(pct)
        self.pct.setText(f"{pct} %")
        if name:
            self.what.setText(f"{verb} {name}")
            self.count.setText(f"Archive {i} of {n}" if n > 1 else "")


class DonePage(QWidget):
    def __init__(self):
        super().__init__()
        self.lay = page_layout(self, "All done")
        self.headline = self.lay.itemAt(0).widget()
        self.summary = label("", "muted", wrap=True)
        self.lay.addWidget(self.summary)
        self.list_host = QWidget()
        self.list_lay = QVBoxLayout(self.list_host)
        self.list_lay.setContentsMargins(0, 0, 4, 0)
        self.list_lay.setSpacing(8)
        self.lay.addWidget(scroll_of(self.list_host), 1)
        brow = QHBoxLayout()
        self.again = button("Extract more")
        self.retry = button("← Fix and try again")
        self.open = button("Open folder", primary=True)
        self.open.setMinimumWidth(150)
        brow.addWidget(self.again)
        brow.addStretch()
        brow.addWidget(self.retry)
        brow.addWidget(self.open)
        self.lay.addLayout(brow)

    def show_result(self, archives, cancelled, test):
        while self.list_lay.count():
            w = self.list_lay.takeAt(0).widget()
            if w:
                w.deleteLater()
        for a in archives:
            card = ArchiveCard(a, result_mode=True)
            if test and a.result == "ok":
                # a test makes no folder: no Open button, a plain line instead
                card = QFrame()
                card.setObjectName("card")
                cl = QHBoxLayout(card)
                cl.setContentsMargins(16, 12, 16, 12)
                ok = label("✔", scale=1.6)
                ok.setStyleSheet(f"color: {C['ok']};")
                cl.addWidget(ok)
                cl.addWidget(label(a.name, bold=True), 1)
                cl.addWidget(pill("No errors", "ok"))
            self.list_lay.addWidget(card)
        self.list_lay.addStretch()
        good = [a for a in archives if a.result == "ok"]
        part = [a for a in archives if a.result == "partial"]
        bad = [a for a in archives if a.result not in ("ok", "partial")]
        if cancelled:
            self.headline.setText("Stopped")
            self.summary.setText("You cancelled. Files extracted so far are kept.")
        elif not bad and not part:
            self.headline.setText("Test passed" if test else "All done 🎉")
            self.summary.setText("Every archive is fine. Nothing was extracted." if test else
                                 f"{len(good)} archive{'s' if len(good) != 1 else ''} "
                                 "extracted without errors.")
        else:
            self.headline.setText("Some files are damaged" if not bad
                                  else "Finished with problems")
            bits = []
            if good:
                bits.append(f"{len(good)} fully extracted")
            if part:
                saved = sum(a.saved for a in part)
                broken = sum(len(a.damaged) for a in part)
                bits.append(f"{len(part)} partly: {saved} files saved, {broken} damaged")
            if bad:
                bits.append(f"{len(bad)} failed")
            self.summary.setText(", ".join(bits) + ".  "
                                 + ("Download the missing or damaged parts again to get every "
                                    "file." if part else "The reason is shown on each card."))
        self.retry.setVisible(bool(bad or part))
        opened = [a for a in good + part if a.out and a.out.exists()] if not test else []
        self.open.setVisible(bool(opened))
        self.target = None
        if opened:
            parents = {a.out.parent for a in opened}
            self.target = opened[0].out if len(opened) == 1 else next(iter(parents))


# ---------------------------------------------------------------- the Create flow
# The split-size presets offered on the Options page (label, bytes; 0 = one file).
MB, GB = 1024 ** 2, 1024 ** 3
SPLIT_PRESETS = (
    ("One file (don't split)", 0),
    ("100 MB", 100 * MB),
    ("500 MB", 500 * MB),
    ("700 MB — CD", 700 * MB),
    ("1 GB", GB),
    ("2 GB", 2 * GB),
    ("4 GB — fits FAT32 / DVD", 4000 * MB),
    ("Custom…", -1),
)
# Compression levels (label, 7-Zip -mx value).
LEVELS = (("Store — no compression, fastest (videos, photos, zips)", 0),
          ("Normal", 5), ("Smaller — slower", 9))


class SourceRow(QFrame):
    """One chosen file or folder on the Create → Choose page, with a Remove button."""
    remove = Signal(str)

    def __init__(self, path):
        super().__init__()
        self.setObjectName("card")
        self.path = Path(path)
        lay = QHBoxLayout(self)
        lay.setContentsMargins(14, 10, 12, 10)
        lay.setSpacing(12)
        folder = self.path.is_dir()
        lay.addWidget(label("📁" if folder else "📄", scale=1.4))
        col = QVBoxLayout()
        col.setSpacing(1)
        col.addWidget(label(self.path.name, bold=True))
        col.addWidget(label(("Folder" if folder else "File") + "  ·  " + str(self.path.parent),
                            "muted"))
        lay.addLayout(col, 1)
        b = button("Remove", name="link")
        b.clicked.connect(lambda: self.remove.emit(str(self.path)))
        lay.addWidget(b)


class CreateChoosePage(QWidget):
    removed = Signal(str)

    def __init__(self):
        super().__init__()
        lay = page_layout(self, "What do you want to pack?",
                          "Pick a folder, or one or more files. They are packed into a single "
                          "7-Zip archive that you can protect with a password and split into parts.")
        self.drop = DropZone("Drop a folder or files here", "Choose folder…", "Choose files…",
                             height=160)
        lay.addWidget(self.drop)
        self.list_host = QWidget()
        self.list_lay = QVBoxLayout(self.list_host)
        self.list_lay.setContentsMargins(0, 0, 4, 0)
        self.list_lay.setSpacing(8)
        self.scroll = scroll_of(self.list_host)
        lay.addWidget(self.scroll, 1)
        brow = QHBoxLayout()
        self.clear = button("Remove all")
        self.next = button("Next  →", primary=True)
        self.next.setMinimumWidth(150)
        brow.addWidget(self.clear)
        brow.addStretch()
        self.count = label("", "muted")
        brow.addWidget(self.count)
        brow.addWidget(self.next)
        lay.addLayout(brow)

    def show_sources(self, sources):
        while self.list_lay.count():
            w = self.list_lay.takeAt(0).widget()
            if w:
                w.deleteLater()
        for s in sources:
            row = SourceRow(s)
            row.remove.connect(self.removed)
            self.list_lay.addWidget(row)
        self.list_lay.addStretch()
        n = len(sources)
        self.count.setText(f"{n} item{'s' if n != 1 else ''} to pack" if n else "Nothing chosen yet")
        self.next.setEnabled(n > 0)
        self.clear.setEnabled(n > 0)


class CreateOptionsPage(QWidget):
    def __init__(self):
        super().__init__()
        lay = page_layout(self, "Password & parts")
        card = QFrame()
        card.setObjectName("card")
        form = QGridLayout(card)
        form.setContentsMargins(18, 16, 18, 16)
        form.setHorizontalSpacing(12)
        form.setVerticalSpacing(12)
        form.setColumnStretch(1, 1)
        r = 0

        form.addWidget(label("Archive name", bold=True), r, 0)
        self.name = QLineEdit()
        self.name.setPlaceholderText("Archive")
        name_row = QHBoxLayout()
        name_row.setContentsMargins(0, 0, 0, 0)
        name_row.addWidget(self.name, 1)
        name_row.addWidget(label(".7z", "muted"))
        wrap = QWidget()
        wrap.setLayout(name_row)
        form.addWidget(wrap, r, 1)
        r += 1

        form.addWidget(label("🔒  Password", bold=True), r, 0)
        self.pw = QLineEdit()
        self.pw.setEchoMode(QLineEdit.EchoMode.Password)
        self.pw.setPlaceholderText("Leave empty to pack without a password")
        form.addWidget(self.pw, r, 1)
        r += 1
        form.addWidget(label("Repeat it", bold=True), r, 0)
        pw2row = QHBoxLayout()
        pw2row.setContentsMargins(0, 0, 0, 0)
        self.pw2 = QLineEdit()
        self.pw2.setEchoMode(QLineEdit.EchoMode.Password)
        self.pw2.setPlaceholderText("Type the same password again")
        pw2row.addWidget(self.pw2, 1)
        self.show_pw = QCheckBox("Show")
        pw2row.addWidget(self.show_pw)
        wrap2 = QWidget()
        wrap2.setLayout(pw2row)
        form.addWidget(wrap2, r, 1)
        r += 1
        self.pw_note = label("", "muted", wrap=True)
        form.addWidget(self.pw_note, r, 1)
        r += 1
        self.hide_names = QCheckBox("Also hide the file names (needs the password even to see the "
                                    "list)")
        self.hide_names.setChecked(True)
        form.addWidget(self.hide_names, r, 1)
        r += 1

        form.addWidget(label("✂  Split into", bold=True), r, 0)
        self.split = QComboBox()
        for text, _ in SPLIT_PRESETS:
            self.split.addItem(text)
        form.addWidget(self.split, r, 1)
        r += 1
        self.custom_row = QWidget()
        cr = QHBoxLayout(self.custom_row)
        cr.setContentsMargins(0, 0, 0, 0)
        cr.addWidget(label("Each part", "muted"))
        self.custom_size = QSpinBox()
        self.custom_size.setRange(1, 999999)
        self.custom_size.setValue(500)
        cr.addWidget(self.custom_size)
        self.custom_unit = QComboBox()
        self.custom_unit.addItems(["MB", "GB"])
        cr.addWidget(self.custom_unit)
        cr.addStretch()
        form.addWidget(self.custom_row, r, 1)
        r += 1

        form.addWidget(label("Compression", bold=True), r, 0)
        self.level = QComboBox()
        for text, _ in LEVELS:
            self.level.addItem(text)
        self.level.setCurrentIndex(1)
        form.addWidget(self.level, r, 1)
        r += 1

        form.addWidget(label("📁  Save to", bold=True), r, 0)
        orow = QHBoxLayout()
        orow.setContentsMargins(0, 0, 0, 0)
        self.out_label = label("Next to what you are packing", "muted")
        self.out_label.setSizePolicy(QSizePolicy.Policy.Ignored, QSizePolicy.Policy.Preferred)
        orow.addWidget(self.out_label, 1)
        self.out_btn = button("Change…")
        orow.addWidget(self.out_btn)
        owrap = QWidget()
        owrap.setLayout(orow)
        form.addWidget(owrap, r, 1)
        lay.addWidget(card)
        lay.addStretch(1)

        brow = QHBoxLayout()
        self.back = button("← Back")
        self.go = button("Create  →", primary=True)
        self.go.setMinimumWidth(150)
        brow.addWidget(self.back)
        brow.addStretch()
        self.hint = label("", "muted")
        brow.addWidget(self.hint)
        brow.addWidget(self.go)
        lay.addLayout(brow)

        self.split.currentIndexChanged.connect(self._split_changed)
        self.show_pw.toggled.connect(self._show)
        self._split_changed()

    def _show(self, on):
        mode = QLineEdit.EchoMode.Normal if on else QLineEdit.EchoMode.Password
        self.pw.setEchoMode(mode)
        self.pw2.setEchoMode(mode)

    def _split_changed(self):
        self.custom_row.setVisible(SPLIT_PRESETS[self.split.currentIndex()][1] == -1)

    def volume_bytes(self):
        val = SPLIT_PRESETS[self.split.currentIndex()][1]
        if val >= 0:
            return val
        factor = MB if self.custom_unit.currentText() == "MB" else GB
        return self.custom_size.value() * factor

    def level_value(self):
        return LEVELS[self.level.currentIndex()][1]


class CreateDonePage(QWidget):
    def __init__(self):
        super().__init__()
        self.lay = page_layout(self, "Packed")
        self.headline = self.lay.itemAt(0).widget()
        self.summary = label("", "muted", wrap=True)
        self.lay.addWidget(self.summary)
        self.card_host = QWidget()
        self.card_lay = QVBoxLayout(self.card_host)
        self.card_lay.setContentsMargins(0, 0, 4, 0)
        self.card_lay.setSpacing(8)
        self.lay.addWidget(scroll_of(self.card_host), 1)
        brow = QHBoxLayout()
        self.again = button("Pack another")
        self.retry = button("← Change settings")
        self.open = button("Open folder", primary=True)
        self.open.setMinimumWidth(150)
        brow.addWidget(self.again)
        brow.addStretch()
        brow.addWidget(self.retry)
        brow.addWidget(self.open)
        self.lay.addLayout(brow)

    def show_result(self, res, cancelled):
        while self.card_lay.count():
            w = self.card_lay.takeAt(0).widget()
            if w:
                w.deleteLater()
        card = QFrame()
        card.setObjectName("card")
        cl = QHBoxLayout(card)
        cl.setContentsMargins(16, 12, 16, 12)
        cl.setSpacing(14)
        sign = "✔" if res.ok else "✖"
        icon = label(sign, scale=1.6)
        icon.setStyleSheet(f"color: {C['ok'] if res.ok else C['danger']};")
        cl.addWidget(icon)
        col = QVBoxLayout()
        col.setSpacing(2)
        col.addWidget(label(res.name, bold=True))
        if res.ok:
            n = len(res.parts)
            detail = (f"{n} part{'s' if n != 1 else ''}  ·  {human(res.size)}"
                      if n > 1 else human(res.size))
            detail += f"\nSaved in  {res.folder}"
        else:
            detail = res.message
        d = label(detail, "muted", wrap=True)
        d.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
        col.addWidget(d)
        cl.addLayout(col, 1)
        cl.addWidget(pill("Done" if res.ok else "Failed", "ok" if res.ok else "bad"))
        self.card_lay.addWidget(card)
        self.card_lay.addStretch()
        if cancelled:
            self.headline.setText("Stopped")
            self.summary.setText("You cancelled. Any half-written parts were left in the folder; "
                                 "you can delete them.")
        elif res.ok:
            self.headline.setText("Done 🎉")
            locked = "  It is password-protected — keep the password safe, it can't be recovered." \
                if getattr(res, "locked", False) else ""
            self.summary.setText("Your archive is ready." + locked)
        else:
            self.headline.setText("Could not pack")
            self.summary.setText("Nothing was created. See the reason below.")
        self.retry.setVisible(not res.ok and not cancelled)
        self.open.setVisible(res.ok)
        self.target = res.folder if res.ok else None


# ---------------------------------------------------------------- the window
class Window(QMainWindow):
    def __init__(self):
        super().__init__()
        self.setWindowTitle(APP_NAME)
        _ico = app_icon_path()
        self.setWindowIcon(QIcon(_ico) if _ico else QIcon.fromTheme("package-x-generic"))
        self.resize(940, 640)
        self.setMinimumSize(800, 560)
        self.seven = find_7z()
        self.bridge = Bridge()
        self.worker = Worker(self.seven, self.bridge)
        self.archives = []
        self.source = None
        self.out_root = None
        self.testing = False

        self.mode = "extract"
        self.sources = []       # Create: the files/folders to pack
        self.pack_out = None

        root = QWidget()
        rl = QHBoxLayout(root)
        rl.setContentsMargins(0, 0, 0, 0)
        rl.setSpacing(0)
        side = QWidget()
        side.setObjectName("sidebar")
        side.setAttribute(Qt.WidgetAttribute.WA_StyledBackground, True)
        side.setFixedWidth(210)
        sl = QVBoxLayout(side)
        sl.setContentsMargins(0, 8, 0, 16)
        sl.addWidget(Brand())
        sl.addSpacing(8)
        tabs = QVBoxLayout()
        tabs.setContentsMargins(12, 0, 12, 0)
        tabs.setSpacing(4)
        self.tab_extract = button("📂  Extract", name="tab")
        self.tab_create = button("🔒  Create", name="tab")
        for t in (self.tab_extract, self.tab_create):
            t.setCheckable(True)
            tabs.addWidget(t)
        self.tab_extract.setChecked(True)
        sl.addLayout(tabs)
        sl.addSpacing(14)
        self.steps = Steps()
        sl.addWidget(self.steps)
        sl.addStretch()
        seven_note = label(("7-Zip found" if self.seven else "7-Zip NOT found"), "muted")
        seven_note.setContentsMargins(20, 0, 10, 0)
        sl.addWidget(seven_note)
        rl.addWidget(side)

        # extract flow
        self.extract_stack = QStackedWidget()
        self.choose, self.check = ChoosePage(), CheckPage()
        self.progress, self.done = ProgressPage(), DonePage()
        for p in (self.choose, self.check, self.progress, self.done):
            self.extract_stack.addWidget(p)
        # create flow
        self.create_stack = QStackedWidget()
        self.cchoose, self.coptions = CreateChoosePage(), CreateOptionsPage()
        self.cprogress, self.cdone = ProgressPage(), CreateDonePage()
        for p in (self.cchoose, self.coptions, self.cprogress, self.cdone):
            self.create_stack.addWidget(p)
        self.outer = QStackedWidget()
        self.outer.addWidget(self.extract_stack)
        self.outer.addWidget(self.create_stack)
        rl.addWidget(self.outer, 1)
        self.setCentralWidget(root)

        # wiring: mode tabs
        self.tab_extract.clicked.connect(lambda: self.set_mode("extract"))
        self.tab_create.clicked.connect(lambda: self.set_mode("create"))
        # wiring: extract flow
        self.choose.drop.folder_btn.clicked.connect(self.pick_folder)
        self.choose.drop.file_btn.clicked.connect(self.pick_file)
        self.choose.drop.dropped.connect(lambda paths: self.load(paths[0]))
        self.check.back.clicked.connect(lambda: self.goto(0))
        self.check.go.clicked.connect(lambda: self.start(False))
        self.check.test.clicked.connect(lambda: self.start(True))
        self.check.out_btn.clicked.connect(self.pick_out)
        self.check.out_reset.clicked.connect(lambda: self.set_out(None))
        self.check.password.textChanged.connect(self.refresh_buttons)
        self.check.rescue.toggled.connect(self.check.update_summary)
        self.check.rescue.toggled.connect(self.refresh_buttons)
        self.check.password.returnPressed.connect(lambda: self.check.go.click())
        self.progress.cancel.clicked.connect(self.cancel)
        self.done.again.clicked.connect(lambda: self.goto(0))
        self.done.retry.clicked.connect(self.retry)
        self.done.open.clicked.connect(lambda: self.done.target and open_path(self.done.target))
        # wiring: create flow
        self.cchoose.drop.folder_btn.clicked.connect(self.pick_pack_folder)
        self.cchoose.drop.file_btn.clicked.connect(self.pick_pack_files)
        self.cchoose.drop.dropped.connect(self.add_sources)
        self.cchoose.clear.clicked.connect(self.clear_sources)
        self.cchoose.removed.connect(self.remove_source)
        self.cchoose.next.clicked.connect(self.to_options)
        self.coptions.back.clicked.connect(lambda: self.goto(0))
        self.coptions.out_btn.clicked.connect(self.pick_pack_out)
        self.coptions.go.clicked.connect(self.start_pack)
        for w in (self.coptions.pw, self.coptions.pw2, self.coptions.name):
            w.textChanged.connect(self.refresh_pack)
        self.cprogress.cancel.clicked.connect(self.cancel)
        self.cdone.again.clicked.connect(self.new_pack)
        self.cdone.retry.clicked.connect(lambda: self.goto(1))
        self.cdone.open.clicked.connect(lambda: self.cdone.target and open_path(self.cdone.target))
        # worker signals
        self.bridge.scanned.connect(self.scanned)
        self.bridge.progress.connect(self.on_progress)
        self.bridge.finished.connect(self.finished)
        self.bridge.packed.connect(self.packed)

        self.set_out(None)
        self.set_pack_out(None)
        self.cchoose.show_sources([])
        self.refresh_pack()
        self.goto(0)
        if not self.seven:
            self.choose.note.setText("⚠  7-Zip is not installed.  Linux: sudo apt install 7zip   "
                                     "Windows: install it from 7-zip.org, then restart this app.")
            self.choose.note.setStyleSheet(f"color: {C['danger']};")

    # ---- mode & navigation
    def set_mode(self, mode):
        if self.busy():
            self.sync_tabs()
            QMessageBox.information(self, APP_NAME, "Please wait for the current job to finish.")
            return
        self.mode = mode
        self.sync_tabs()
        self.outer.setCurrentWidget(self.create_stack if mode == "create" else self.extract_stack)
        self.steps.set_mode(mode == "create")
        self.goto(self.active_stack().currentIndex())

    def sync_tabs(self):
        self.tab_extract.setChecked(self.mode == "extract")
        self.tab_create.setChecked(self.mode == "create")

    def active_stack(self):
        return self.create_stack if self.mode == "create" else self.extract_stack

    def busy(self):
        return self.active_stack().currentIndex() == 2

    def goto(self, i):
        self.active_stack().setCurrentIndex(i)
        self.steps.set_step(i)

    def on_progress(self, pct, name, i, c):
        if self.mode == "create":
            self.cprogress.set(pct, name, i, c, "Packing")
        else:
            self.progress.set(pct, name, i, c, "Testing" if self.testing else "Extracting")

    # step 1
    def pick_folder(self):
        d = QFileDialog.getExistingDirectory(self, "Folder with the archive parts")
        if d:
            self.load(d)

    def pick_file(self):
        f, _ = QFileDialog.getOpenFileName(self, "First part of the archive", "",
                                           "First part (*.001 *.01);;All files (*)")
        if f:
            self.load(f)

    def load(self, path):
        if not self.seven:
            QMessageBox.warning(self, APP_NAME, "Install 7-Zip first, then restart this app.")
            return
        self.source = path
        self.choose.note.setStyleSheet("")
        self.choose.note.setText("Looking for archives…")
        self.choose.drop.setEnabled(False)
        self.worker.scan(path)

    def scanned(self, found):
        self.choose.drop.setEnabled(True)
        if not found:
            self.choose.note.setStyleSheet(f"color: {C['danger']};")
            self.choose.note.setText(f"No split 7z archive found in  {self.source}.  "
                                     "Choose the folder that holds the .001 file.")
            return
        self.choose.note.setText("")
        self.archives = found
        self.check.show_archives(found)
        self.check.password.clear()
        self.refresh_buttons()
        self.goto(1)

    # step 2
    def pick_out(self):
        d = QFileDialog.getExistingDirectory(self, "Save the extracted files in")
        if d:
            self.set_out(d)

    def set_out(self, d):
        self.out_root = d
        self.check.out_label.setText(d if d else "A new folder next to the parts, named after "
                                                  "the archive")
        self.check.out_label.setToolTip(d or "")
        self.check.out_reset.setVisible(bool(d))

    def refresh_buttons(self):
        ready = self.check.ready()
        needs_pw = any(a.locked for a in ready) and not self.check.password.text()
        ok = bool(ready) and not needs_pw
        self.check.go.setEnabled(ok)
        self.check.test.setEnabled(ok)
        self.check.hint.setText("" if ok else ("Type the password first" if needs_pw
                                               else "Nothing to extract"))

    def start(self, test):
        if self.check.delete.isChecked() and not test:
            r = QMessageBox.question(
                self, "Delete the parts?",
                "Each archive's parts will be deleted after it extracts without errors.\n"
                "Archives with errors keep their parts.\n\nContinue?")
            if r != QMessageBox.StandardButton.Yes:
                return
        for a in self.archives:
            a.result, a.message = "", ""
        self.testing = test
        self.progress.headline = self.progress.layout().itemAt(0).widget()
        self.progress.headline.setText("Testing…" if test else "Extracting…")
        self.progress.cancel.setEnabled(True)
        self.progress.set(0, self.archives[0].name, 1, len(self.archives),
                          "Testing" if test else "Extracting")
        self.goto(2)
        self.worker.extract(self.archives, self.check.password.text(), self.out_root,
                            self.check.delete.isChecked(), test, self.check.rescue.isChecked())

    def cancel(self):
        prog = self.cprogress if self.mode == "create" else self.progress
        prog.cancel.setEnabled(False)
        prog.what.setText("Stopping…")
        self.worker.cancel()

    # step 4
    def finished(self, archives, cancelled):
        self.done.show_result(archives, cancelled, self.testing)
        self.goto(3)
        QApplication.alert(self)

    def retry(self):
        # the parts may have changed (re-downloaded): look again
        self.load(self.source)

    # ---- create flow
    def pick_pack_folder(self):
        d = QFileDialog.getExistingDirectory(self, "Folder to pack")
        if d:
            self.add_sources([d])

    def pick_pack_files(self):
        files, _ = QFileDialog.getOpenFileNames(self, "Files to pack")
        if files:
            self.add_sources(files)

    def add_sources(self, paths):
        for p in paths:
            p = str(Path(p))
            if p not in self.sources and Path(p).exists():
                self.sources.append(p)
        self.cchoose.show_sources(self.sources)

    def remove_source(self, path):
        if path in self.sources:
            self.sources.remove(path)
        self.add_sources([])   # redraw

    def clear_sources(self):
        self.sources = []
        self.cchoose.show_sources([])

    def to_options(self):
        if not self.coptions.name.text().strip() and len(self.sources) == 1:
            self.coptions.name.setText(output_name(Path(self.sources[0]).stem) or "Archive")
        self.refresh_pack()
        self.goto(1)

    def pick_pack_out(self):
        d = QFileDialog.getExistingDirectory(self, "Save the archive in")
        if d:
            self.set_pack_out(d)

    def set_pack_out(self, d):
        self.pack_out = d
        self.coptions.out_label.setText(d if d else "Next to what you are packing")
        self.coptions.out_label.setToolTip(d or "")

    def refresh_pack(self):
        o = self.coptions
        pw, pw2 = o.pw.text(), o.pw2.text()
        ok, note = True, ""
        if pw or pw2:
            if pw != pw2:
                ok, note = False, "The two passwords are different."
            else:
                note = ("⚠  There is no way to recover this password. Write it down somewhere safe."
                        if pw else "")
        if ok and pw and len(pw) < 4:
            note = "⚠  Short passwords are easy to guess. " + note
        o.pw_note.setText(note)
        o.pw_note.setStyleSheet(f"color: {C['danger']};" if not ok else f"color: {C['warn']};")
        o.hide_names.setEnabled(bool(pw))
        o.go.setEnabled(ok and bool(self.sources))
        o.hint.setText("" if ok else "Passwords don't match")

    def pack_target(self):
        name = self.coptions.name.text().strip() or "Archive"
        if name.lower().endswith(".7z"):
            name = name[:-3]
        folder = Path(self.pack_out) if self.pack_out else Path(self.sources[0]).parent
        return folder / (name + ".7z")

    def start_pack(self):
        if not self.sources:
            return
        target = self.pack_target()
        vol = self.coptions.volume_bytes()
        existing = (sorted(target.parent.glob(target.name + ".*")) if vol
                    else ([target] if target.exists() else []))
        if existing:
            r = QMessageBox.question(
                self, "Replace?",
                f"{target.name} already exists in that folder.\n"
                "7-Zip would add to the old archive instead of replacing it.\n\n"
                "Delete the old file(s) and make a fresh archive?")
            if r != QMessageBox.StandardButton.Yes:
                return
            for p in existing:
                try:
                    p.unlink()
                except OSError as e:
                    QMessageBox.warning(self, APP_NAME, f"Could not delete {p.name}: {e}")
                    return
        self.cprogress.headline = self.cprogress.layout().itemAt(0).widget()
        self.cprogress.headline.setText("Packing…")
        self.cprogress.cancel.setEnabled(True)
        self.cprogress.set(0, target.name, 1, 1, "Packing")
        self._pack_locked = bool(self.coptions.pw.text())
        self.goto(2)
        self.worker.pack(self.sources, target, self.coptions.pw.text(),
                         self.coptions.hide_names.isChecked(), self.coptions.level_value(), vol)

    def packed(self, res, cancelled):
        res.locked = getattr(self, "_pack_locked", False)
        self.cdone.show_result(res, cancelled)
        self.goto(3)
        QApplication.alert(self)

    def new_pack(self):
        self.clear_sources()
        self.goto(0)

    def closeEvent(self, e):
        if self.busy():
            r = QMessageBox.question(self, APP_NAME, "A job is still running. Stop it and quit?")
            if r != QMessageBox.StandardButton.Yes:
                e.ignore()
                return
            self.worker.cancel()
        e.accept()


def main():
    if "--which-7z" in sys.argv:        # a self-check for the build/packaging
        print(find_7z() or "7-Zip not found")
        return
    app = QApplication(sys.argv)
    app.setApplicationName(APP_NAME)
    app.setDesktopFileName("split7z-extractor")
    _ico = app_icon_path()
    if _ico:
        app.setWindowIcon(QIcon(_ico))
    app.setStyle("Fusion")
    f = app.font()
    if f.pointSizeF() < 11:
        f.setPointSizeF(11)
        app.setFont(f)
    pal = QPalette()
    for role, key in ((QPalette.ColorRole.Window, "bg"), (QPalette.ColorRole.WindowText, "text"),
                      (QPalette.ColorRole.Base, "panel"), (QPalette.ColorRole.Text, "text"),
                      (QPalette.ColorRole.Button, "raised"),
                      (QPalette.ColorRole.ButtonText, "text"),
                      (QPalette.ColorRole.Highlight, "selection"),
                      (QPalette.ColorRole.ToolTipBase, "panel"),
                      (QPalette.ColorRole.ToolTipText, "text"),
                      (QPalette.ColorRole.PlaceholderText, "muted")):
        pal.setColor(role, QColor(C[key]))
    app.setPalette(pal)
    app.setStyleSheet(STYLE)
    w = Window()
    w.show()
    if len(sys.argv) > 1:        # a folder or .001 file given on the command line
        w.load(sys.argv[1])
    sys.exit(app.exec())


if __name__ == "__main__":
    main()
