"""
Unit tests for the pure, GUI-free logic of the desktop app (Split7zStudio.pyw):
split-part detection and grouping, missing-part detection, the error-to-reason
mapping, and the is_7z / human / output_name / saved helpers.

The desktop module imports PySide6 at load time (and exits if it is absent), so
these tests are skipped when PySide6 is not installed. Run them in the same
environment that runs the app, e.g.:

    pip install PySide6-Essentials pytest
    pytest tests/
"""
import importlib.util
from importlib.machinery import SourceFileLoader
from pathlib import Path

import pytest

pytest.importorskip("PySide6")  # the module below needs PySide6 to import at all

# The app lives in a ".pyw" file, which the default import machinery does not treat
# as Python source, so load it with an explicit source loader.
_ROOT = Path(__file__).resolve().parent.parent
_loader = SourceFileLoader("split7z_app", str(_ROOT / "Split7zStudio.pyw"))
_spec = importlib.util.spec_from_loader("split7z_app", _loader)
app = importlib.util.module_from_spec(_spec)
_loader.exec_module(app)

SIG = b"7z\xbc\xaf\x27\x1c"


def _part(folder: Path, name: str, seven_z: bool = True) -> Path:
    f = folder / name
    f.write_bytes((SIG if seven_z else b"\x00" * 6) + b"\x00" * 10)
    return f


def test_groups_parts_and_detects_missing_middle(tmp_path):
    _part(tmp_path, "data.7z.001")
    _part(tmp_path, "data.7z.002")
    _part(tmp_path, "data.7z.004")
    found = app.collect(tmp_path)
    assert len(found) == 1
    a = found[0]
    assert a.name == "data"                       # the ".7z" tail is stripped
    assert len(a.parts) == 3                       # 001, 002, 004 present
    assert a.missing == ["data.7z.003"]


def test_complete_set_has_no_missing(tmp_path):
    for n in ("001", "002", "003"):
        _part(tmp_path, f"ok.7z.{n}")
    a = app.collect(tmp_path)[0]
    assert a.missing == []
    assert len(a.parts) == 3


def test_ignores_non_seven_z_first_parts(tmp_path):
    _part(tmp_path, "notzip.001", seven_z=False)   # right name, wrong signature
    assert app.collect(tmp_path) == []


def test_reason_maps_common_errors():
    assert app.reason("ERROR: Wrong password?") == "Wrong or missing password"
    assert app.reason("ERROR: CRC Failed") == "A part is damaged. Download it again."
    assert app.reason("Unexpected end of data") == "A part is missing or not fully downloaded"
    assert app.reason("E_FAIL: no space left on device") == "Not enough free disk space"


def test_is_7z_checks_signature(tmp_path):
    good = _part(tmp_path, "good.001", seven_z=True)
    bad = _part(tmp_path, "bad.001", seven_z=False)
    assert app.is_7z(good) is True
    assert app.is_7z(bad) is False
    assert app.is_7z(tmp_path / "nope.001") is False


def test_output_name_strips_seven_z_suffix():
    assert app.output_name("movie.7z") == "movie"
    assert app.output_name("movie_7z") == "movie"
    assert app.output_name("plain") == "plain"
    assert app.output_name("DATA.7Z") == "DATA"     # case-insensitive


def test_human_readable_sizes():
    assert app.human(0) == "0 B"
    assert app.human(512) == "512 B"
    assert app.human(1024) == "1.0 KB"
    assert app.human(1536) == "1.5 KB"
    assert app.human(1048576) == "1.0 MB"


def test_saved_count_never_goes_negative():
    a = app.Archive(Path("x"), "x", [], [], files=2, damaged=["a", "b", "c"])
    assert a.saved == 0
