"""What the app works out before and during a job: which files a missing part takes with it, how
many parts a split makes, how long it still takes, and whether there is room."""
import random
from pathlib import Path
from types import SimpleNamespace

import pytest
import split7z_app as app
from conftest import SIX, noise


# ---------------------------------------------------------------- what a gap costs
@pytest.mark.parametrize("gone", [2, 3, 4])
def test_the_files_a_missing_part_takes_with_it_are_known_beforehand(lab, gone):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    (folder / f"data.7z.00{gone}").unlink()
    found = lab.find(folder)
    files, certain = app.at_risk(found[0])
    lab.extract(found)
    assert certain and files == set(found[0].damaged)


def test_a_part_that_is_cut_short_only_loses_what_came_after_the_cut(lab):
    folder = lab.archive(SIX, "data.7z", "-v4k", "-ppw")
    part = folder / "data.7z.003"
    part.write_bytes(part.read_bytes()[:2500])
    found = lab.find(folder)
    files, certain = app.at_risk(found[0])
    lab.extract(found, password="pw")
    assert certain and files == set(found[0].damaged) and len(files) < 3


def test_in_a_compressed_archive_it_is_an_upper_limit(lab):
    text = {f"{i}.txt": noise(2000, i).hex() for i in range(8)}
    folder = lab.archive(text, "data.7z", "-mx=5", "-v4k")
    (folder / "data.7z.003").unlink()
    found = lab.find(folder)
    files, certain = app.at_risk(found[0])
    lab.extract(found)
    assert not certain and files >= set(found[0].damaged)


def test_nothing_is_at_risk_when_all_parts_are_there(lab):
    assert app.at_risk(lab.find(lab.archive(SIX, "data.7z", "-v4k"))[0]) == (set(), True)


# ---------------------------------------------------------------- the strip of parts
def test_the_strip_shows_what_is_there_missing_and_cut_short(lab):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    (folder / "data.7z.002").unlink()
    part = folder / "data.7z.004"
    part.write_bytes(part.read_bytes()[:1024])
    parts = app.parts_of(lab.find(folder)[0])
    assert [p.state for p in parts] == ["there", "missing", "there", "short", "there"]
    assert [p.there for p in parts] == [1, 0, 1, 0.25, 1]


def test_the_strip_marks_the_parts_to_download_again(lab):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    part = folder / "data.7z.003"
    part.write_bytes(part.read_bytes()[:1000] + b"broken!!" + part.read_bytes()[1008:])
    found = lab.find(folder)
    lab.extract(found)
    assert [p.state for p in app.parts_of(found[0])] == ["there", "there", "damaged", "there", "there"]


def test_the_one_missing_part_of_a_thousand_can_still_be_seen():
    layout = [(f"x.7z.{n:03}", 100) for n in range(1, 1001)]
    a = app.Archive(Path("x.7z.001"), "x.7z", [], ["x.7z.500"], layout=layout)
    parts = app.grouped(app.parts_of(a), 80)
    assert len(parts) <= 80 and sum(p.size for p in parts) == 100000
    assert [p.state for p in parts].count("missing") == 1
    assert any(p.state == "missing" and p.name.startswith("x.7z.4") for p in parts)


# ---------------------------------------------------------------- speed and time left
def test_speed_and_time_left():
    pace = app.Pace(100 * app.GB)
    assert pace.at(0, 0.0) == ""                             # nothing to go by yet
    for pct in range(1, 31):
        text = pace.at(pct, pct * 10.0)                      # 1 GB in 10 seconds
    assert text == "102.4 MB/s, about 12 min left"


def test_time_left_follows_a_change_of_speed():
    pace = app.Pace(0)
    for pct in range(51):
        pace.at(pct, pct * 1.0)
    for pct in range(51, 61):
        text = pace.at(pct, 50 + (pct - 50) * 30.0)
    assert text == "about 20 min left"


@pytest.mark.parametrize("seconds, words", [
    (4, "less than a minute left"), (59, "less than a minute left"), (61, "about 1 min left"),
    (3540, "about 59 min left"), (3599, "about 1 h left"), (5400, "about 1 h 30 min left")])
def test_time_in_words(seconds, words):
    assert app.time_left(seconds) == words


# ---------------------------------------------------------------- before packing
def test_what_is_to_be_packed_is_counted(lab):
    src = lab.source({"a.bin": noise(5000), "sub/b.bin": noise(300)})
    (src / "again").symlink_to(src)                          # stored as a link, not followed
    assert app.measure(src) == (2, 5300, 1)
    assert app.measure(src / "a.bin") == (1, 5000, 0)


def test_the_number_of_parts_is_known_beforehand(lab):
    rng = random.Random(7)
    for i in range(12):
        files = {f"{n}.bin": noise(rng.randrange(1, 9000), n) for n in range(rng.randrange(1, 9))}
        src, size = lab.source(files, f"src{i}"), rng.choice([1024, 4096, 10000])
        count, total, _ = app.measure(src)
        parts = len(lab.pack([src], lab.root / f"{i}.7z", part_size=size).parts)
        assert abs(app.parts_needed(total, count, size) - parts) <= 1


@pytest.mark.parametrize("name", ["a/b", "..", ".", "a\0b"])
def test_names_that_cannot_be_a_file_are_refused(name):
    assert app.bad_name(name, windows=False)


@pytest.mark.parametrize("name", ["a:b", "what?", "a\\b", "con", "AUX.txt"])
def test_windows_refuses_more_names(name):
    assert app.bad_name(name, windows=True) and not app.bad_name(name, windows=False)


@pytest.mark.parametrize("name", ["My.Course.v2", "très bien", "a (2)", "-dash", "পাস", "console"])
def test_ordinary_names_are_fine(name):
    assert not app.bad_name(name, windows=False) and not app.bad_name(name, windows=True)


# ---------------------------------------------------------------- free space
def test_archives_on_one_disk_share_its_space(tmp_path, monkeypatch):
    monkeypatch.setattr(app.shutil, "disk_usage", lambda _: SimpleNamespace(free=1000))
    assert app.space([(tmp_path / "not" / "there" / "yet", 600), (tmp_path, 700)]) == (1300, 1000)


def test_a_disk_that_does_not_tell_its_free_space_is_no_problem(tmp_path, monkeypatch):
    def refuses(_):
        raise OSError("not supported")
    monkeypatch.setattr(app.shutil, "disk_usage", refuses)
    assert app.space([(tmp_path, 600)]) is None
