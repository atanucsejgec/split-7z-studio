"""
Shared test setup: loads the app (one ".pyw" file) as the module "split7z_app", and a
small lab that makes real archives and runs the app's own engine on them.

    pip install PySide6-Essentials pytest
    pytest tests/              (needs 7-Zip installed, or 7zz on the PATH)
"""
import importlib.util
import json
import os
import random
import subprocess
import sys
import textwrap
import threading
import time
import traceback
from importlib.machinery import SourceFileLoader
from pathlib import Path

import pytest

os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")    # no window appears while testing

if importlib.util.find_spec("PySide6") is None:
    collect_ignore_glob = ["test_*.py"]                   # the app can't load without it
else:
    # ".pyw" is not a name Python imports by itself, so load it with an explicit loader
    _loader = SourceFileLoader(
        "split7z_app", str(Path(__file__).resolve().parent.parent / "Split7zStudio.pyw"))
    app = importlib.util.module_from_spec(importlib.util.spec_from_loader("split7z_app", _loader))
    sys.modules["split7z_app"] = app
    _loader.exec_module(app)


def noise(size, seed=1):
    """The same incompressible bytes every time."""
    return random.Random(seed).randbytes(size)


def slashes(path):
    """A name inside an archive as it is written on Linux. On Windows 7-Zip says "a\\b"."""
    return path.replace(os.sep, "/")


# for tests that take away the right to read or write, which nothing takes from root
needs_rights = pytest.mark.skipif(os.name == "nt" or os.geteuid() == 0, reason="needs a normal user on Linux")
SIX = {f"f{i}.bin": noise(3000, i) for i in range(1, 7)}


class Lab:
    """Makes real archives in a temporary folder and runs the app's engine on them."""

    def __init__(self, seven, root):
        self.seven, self.root = seven, root

    def source(self, files, folder="src"):
        d = self.root / folder
        for name, content in files.items():
            p = d / name
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_bytes(content if isinstance(content, bytes) else content.encode())
        return d

    def archive(self, files, name="data.7z", *switches, folder="parts"):
        """Pack files into folder/name (stored, not compressed) and return the folder."""
        src = self.source(files, f"src of {folder} {name}")
        dst = self.root / folder
        dst.mkdir(parents=True, exist_ok=True)
        subprocess.run([self.seven, "a", str(dst / name), ".", "-mx=0", *switches, "-bso0", "-bsp0"],
                       cwd=src, check=True, stdin=subprocess.DEVNULL)
        return dst

    def find(self, target, password=""):
        found = app.collect(target)
        for a in found:
            app.probe(self.seven, a, password)
        return found

    def extract(self, archives, password="", out=None, delete=False, test=False, rescue=True,
                seven=None, wait=10, when_running=None, **more):
        """Run the app's extract job to its end; returns every progress step it reported."""
        bridge, done, steps = app.Bridge(), threading.Event(), []
        direct = app.Qt.ConnectionType.DirectConnection
        bridge.progress.connect(lambda *step: steps.append(step), direct)
        bridge.finished.connect(lambda *_: done.set(), direct)
        worker = app.Worker(seven or self.seven, bridge)
        worker.extract(archives, password, str(out) if out else None, delete, test, rescue, **more)
        if when_running:
            when_running(worker)
        assert done.wait(wait), "the job never finished"
        return steps

    def pack(self, sources, out_file, password="", hide=True, level=0, part_size=0,
             seven=None, wait=10, when_running=None, **more):
        bridge, done, got = app.Bridge(), threading.Event(), []
        direct = app.Qt.ConnectionType.DirectConnection
        bridge.packed.connect(lambda res, _: (got.append(res), done.set()), direct)
        worker = app.Worker(seven or self.seven, bridge)
        worker.pack([str(s) for s in sources], out_file, password, hide, level, part_size, **more)
        if when_running:
            when_running(worker)
        assert done.wait(wait), "the job never finished"
        return got[0]

    def names(self, first, password=""):
        """The names inside an archive, as 7-Zip itself lists them."""
        out = subprocess.run([self.seven, "l", "-slt", "-spd", "-sccUTF-8", "-p" + password, str(first)],
                             capture_output=True, stdin=subprocess.DEVNULL).stdout.decode()
        body = out.replace("\r\n", "\n").split("\n----------\n", 1)[-1]
        return {slashes(ln[7:]) for ln in body.splitlines() if ln.startswith("Path = ")}


@pytest.fixture(autouse=True)
def nothing_swallowed(monkeypatch):
    """An error in a click or in a thread is only printed, and the app goes on half done. Here
    it makes the test fail."""
    errors = []

    def note(kind, error, trace, *_):
        errors.append("".join(traceback.format_exception(kind, error, trace)))
    monkeypatch.setattr(sys, "excepthook", note)
    monkeypatch.setattr(sys, "unraisablehook", lambda u: note(u.exc_type, u.exc_value, u.exc_traceback))
    monkeypatch.setattr(threading, "excepthook",
                        lambda t: note(t.exc_type, t.exc_value, t.exc_traceback))
    yield
    assert not errors, "\n".join(errors)


@pytest.fixture(scope="session")
def seven():
    path = app.find_7z()
    if not path:
        pytest.skip("7-Zip is not installed")
    return path


@pytest.fixture
def lab(seven, tmp_path):
    return Lab(seven, tmp_path)


FAKE = '''#!{python}
import json, os, sys, time
args = sys.argv[1:]
with open({log!r}, "a") as f:
    f.write(json.dumps(args) + "\\n")
def say(data, pause=0.0):
    sys.stdout.buffer.write(data); sys.stdout.buffer.flush(); time.sleep(pause)
if not args:
    say({banner!r}); sys.exit(0)
if args[0] == "l" and {listing!r}:
    say({listing!r}); sys.exit(0)
{body}
'''


@pytest.fixture
def fake(tmp_path):
    """A stand-in for 7-Zip that says exactly what a test needs, when it needs it. Its texts
    are copied from what 7-Zip 26.06 really prints."""
    if os.name == "nt":
        pytest.skip("needs a Unix-style script")

    def make(body, files=("a.mp4", "b.mp4", "c.mp4"), size=1000, lists=True,
             version="26.06"):
        entries = "\n\n".join(
            f"Path = {n}\nSize = {size}\nPacked Size = {size}\nModified = 2026-01-01 10:00:00\n"
            f"Attributes = A -rw-r--r--\nCRC = 00000000\nEncrypted = -\nMethod = Copy\nBlock = {i}"
            for i, n in enumerate(files))
        listing = f"\nPath = data.7z\nType = 7z\n\n----------\n{entries}\n\n".encode()
        script, make.log = tmp_path / "fake7z", tmp_path / "fake7z.log"
        script.write_text(FAKE.format(python=sys.executable, log=str(make.log),
                                      banner=f"\n7-Zip (z) {version} (x64) : Copyright\n".encode(),
                                      listing=listing if lists else b"",
                                      body=textwrap.dedent(body)), encoding="utf-8")
        script.chmod(0o755)
        return str(script)

    make.calls = lambda: [args for ln in make.log.read_text().splitlines() if (args := json.loads(ln))]
    return make


@pytest.fixture
def two_parts(tmp_path):
    """A folder with data.7z.001 and .002 that looks right to the app (for the fake 7-Zip)."""
    d = tmp_path / "parts"
    d.mkdir()
    (d / "data.7z.001").write_bytes(app.SIGNATURE + b"\0" * 1994)
    (d / "data.7z.002").write_bytes(b"\1" * 1200)
    return d


@pytest.fixture(scope="session")
def qapp():
    return app.QApplication.instance() or app.make_app([])


@pytest.fixture
def make_window(qapp, seven, monkeypatch, tmp_path):
    """Opens the app's window. Settings go to a folder of the test, never to the real ones."""
    monkeypatch.setattr(app, "settings_file", lambda: tmp_path / "config" / "settings.json")
    asked = []                                               # a real question would wait forever

    def yes(_, title, text, button):
        asked.append(f"{title}\n{text}")
        return make.answer
    monkeypatch.setattr(app, "confirm", yes)

    def make():
        w = app.Window()
        w.asked = asked
        made.append(w)
        return w
    make.answer, made = True, []
    yield make
    make.answer = True
    for w in made:
        w.close()
        w.deleteLater()                                      # closed windows would pile up
    qapp.sendPostedEvents(None, app.QEvent.Type.DeferredDelete.value)


@pytest.fixture
def window(make_window):
    return make_window()


def until(condition, seconds=8):
    """Let the window work until condition() is true."""
    end = time.monotonic() + seconds
    while not condition():
        assert time.monotonic() < end, "waited too long"
        app.QApplication.processEvents()
        time.sleep(0.005)
