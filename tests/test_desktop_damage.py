"""Damaged archives: is the right part named, is all of the rest saved, and is damage never taken
for a wrong password?"""
import hashlib
import random
import re
import shutil
import subprocess
import time
from pathlib import Path

import pytest
import split7z_app as app
from conftest import SIX, noise, slashes


def flip(part, at, count=1):
    data = bytearray(part.read_bytes())
    data[at:at + count] = bytes(b ^ 0xFF for b in data[at:at + count])
    part.write_bytes(data)


def cut(part, size):
    with open(part, "r+b") as f:
        f.truncate(size)


def problem(lab, folder):
    found = lab.find(folder)
    assert len(found) == 1
    return found[0].problem


def split_late(lab, *switches):
    """Three equal parts and a last one of 16 bytes: the list of files begins in the third."""
    for size in range(9000, 9100):
        shutil.rmtree(lab.root, ignore_errors=True)
        lab.root.mkdir()
        whole = lab.archive({"a.bin": noise(size), "b.bin": noise(50, 2)}, "whole.7z", *switches,
                            folder="whole") / "whole.7z"
        data = whole.read_bytes()
        if (len(data) - 16) % 3 == 0:
            break
    each, folder = (len(data) - 16) // 3, lab.root / "parts"
    folder.mkdir()
    for n in range(4):
        (folder / f"data.7z.00{n + 1}").write_bytes(data[n * each:min((n + 1) * each, len(data) - 16 * (n < 3))])
    assert [p.stat().st_size for p in sorted(folder.iterdir())] == [each] * 3 + [16]
    return folder, each


# ---------------------------------------------------------------- the first of two parts
@pytest.mark.parametrize("left", [5000, 11000])     # less than the second part has, and more
def test_a_first_part_that_is_cut_short_does_not_make_up_a_missing_last_one(lab, left):
    folder = lab.archive(SIX, "data.7z", "-v12000b")
    cut(folder / "data.7z.001", left)
    a, = lab.find(folder)
    assert (a.missing, a.short, a.problem) == ([], ["data.7z.001"], "")
    assert a.layout[0] == ("data.7z.001", 12000)
    lab.extract([a])
    lost = {Path(p).name for p in a.damaged}
    assert a.result == "partial" and lost == {f"f{i}.bin" for i in range(1, 7) if 32 + 3000 * i > left
                                              and 32 + 3000 * (i - 1) < 12000}


def test_last_parts_that_are_missing_are_still_noticed(lab):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    for n in (4, 5):
        (folder / f"data.7z.00{n}").unlink()
    a, = lab.find(folder)
    assert a.missing == ["data.7z.004", "data.7z.005"] and "(data.7z.005) is missing" in a.problem


@pytest.mark.parametrize("content", [b"", b"<html>404 Not Found</html>", app.SIGNATURE + bytes(20)])
def test_a_useless_first_part_does_not_hide_the_archive(lab, content):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    (folder / "data.7z.001").write_bytes(content)
    (folder / "._data.7z.001").write_bytes(b"macOS leaves such files on USB sticks")
    assert problem(lab, folder).startswith("The first part (data.7z.001) is damaged")


def test_a_useless_single_file_is_shown_too(lab):
    folder = lab.source({"data.7z": b"", "._data.7z": b"\0" * 90, "photo.jpg": b"x"})
    assert problem(lab, folder) == "This archive is damaged. Download it again"


def test_other_files_are_not_called_damaged_archives(lab):
    folder = lab.source({"notes.txt": b"no archive"})
    a, = lab.find(folder / "notes.txt")
    assert a.problem == "This is not an archive that 7-Zip can open"


def test_a_split_file_that_is_no_archive_is_put_together(lab):
    film = noise(900)
    folder = lab.source({"film.mkv.001": film[:500], "film.mkv.002": film[500:]})
    a, = lab.find(folder / "film.mkv.002")
    lab.extract([a])
    assert a.result == "ok" and (a.out / "film.mkv").read_bytes() == film


# ---------------------------------------------------------------- where the list of files lies
@pytest.mark.parametrize("at", [9, 13, 21, 29])      # its own checksum, and where the list is
def test_damage_at_the_very_start_names_the_first_part(lab, at):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    flip(folder / "data.7z.001", at)
    assert problem(lab, folder).startswith("The first part (data.7z.001) is damaged")


@pytest.mark.parametrize("switches", [[], ["-ppw", "-mhe=on"]])     # no password helps here either
@pytest.mark.parametrize("gone", [True, False])
def test_the_list_of_files_can_begin_before_the_last_part(lab, switches, gone):
    folder, each = split_late(lab, *switches)
    part = folder / "data.7z.003"
    part.unlink() if gone else cut(part, each - 10)
    assert problem(lab, folder) == (f"Part data.7z.003 is {'missing' if gone else 'cut short'}. It "
                                    "holds the list of files, so nothing can be extracted without it")


def test_a_gap_before_the_list_of_files_is_no_problem(lab):
    folder, each = split_late(lab)
    cut(folder / "data.7z.002", each - 10)
    a, = lab.find(folder)
    lab.extract([a])
    assert a.problem == "" and a.damaged == ["a.bin"] and a.saved == 1


@pytest.mark.parametrize("back, named", [
    (12, "data.7z.003"),                                        # the list itself
    (-8, "data.7z.003 and data.7z.004")])                       # what leads to it lies in both
def test_a_damaged_list_of_files_names_its_parts(lab, back, named):
    folder, each = split_late(lab)
    lead = app.signpost(folder / "data.7z.001")[0] - 2 * each   # where the lead begins in part 3
    flip(*((folder / "data.7z.003", lead - back) if back > 0 else (folder / "data.7z.004", -back)))
    assert problem(lab, folder) == (f"The list of files is damaged. It is in {named}: download "
                                    f"{'that one' if back > 0 else 'them'} again")


def test_damage_in_a_single_file_does_not_speak_of_parts(lab):
    folder = lab.archive(SIX, "data.7z")
    flip(folder / "data.7z", (folder / "data.7z").stat().st_size - 5)
    assert problem(lab, folder) == "The list of files in this archive is damaged. Download it again"


def test_no_permission_is_not_called_damage(lab, fake):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    a, = app.collect(folder)
    app.probe(fake("say(b'ERROR: errno=13 : Permission denied\\n'); sys.exit(2)", lists=False), a)
    assert a.problem == "No permission to write to this folder"


# ---------------------------------------------------------------- damage, or a wrong password?
BIG = {"film.mp4": noise(90000)}


def test_a_damaged_part_is_not_taken_for_a_wrong_password(lab):
    folder = lab.archive(BIG, "data.7z", "-v30000b", "-pgood", "-mx=1")
    flip(folder / "data.7z.002", 9000, 40)
    a, = lab.find(folder)
    lab.extract([a], password="good")
    got = (a.out / "film.mp4").read_bytes()
    assert (a.result, a.damaged) == ("partial", ["film.mp4"])
    assert sum(x == y for x, y in zip(got, BIG["film.mp4"])) > 89000


@pytest.mark.parametrize("level", ["-mx=0", "-mx=1"])
@pytest.mark.parametrize("hurt", [True, False])
def test_a_wrong_password_still_writes_nothing(lab, level, hurt):
    folder = lab.archive(BIG, "data.7z", "-v30000b", "-pgood", level)
    if hurt:
        flip(folder / "data.7z.002", 9000, 40)
    a, = lab.find(folder)
    lab.extract([a], password="bad")
    assert (a.result, a.message) == ("fail", "Wrong password, or the archive is damaged")
    assert {p.name for p in folder.iterdir()} == {f"data.7z.00{n}" for n in range(1, 5)}


def huge(method="LZMA2:24 7zAES:19"):
    text = (f"----------\nPath = film.mp4\nSize = {40 << 30}\nPacked Size = {40 << 30}\n"
            f"Attributes = A\nEncrypted = +\nMethod = {method}\nBlock = 0\n")
    entry, = app.parse_list(text)
    return app.Archive(Path("/x/data.7z"), "data.7z", [], [], entries=[entry], locked=True, files=1)


def test_the_password_check_of_a_huge_file_ends_as_soon_as_it_is_sure(fake):
    worker = app.Worker(fake(r"say(b'  0% 1 Open\b\b  1% 1 T film.mp4', 9)"), None)
    began, a = time.time(), huge()
    assert worker._fits(a, a.first, "good") and time.time() - began < 5


@pytest.mark.parametrize("method", ["Copy 7zAES:19", "PPMD:o6:mem24 7zAES:19"])
def test_not_every_method_notices_a_wrong_password_on_the_way(fake, method):
    bad = r"""
        say(b"  0% 1 Open\b\b 40% 1 T film.mp4\b\b")
        say(b"ERROR: CRC Failed in encrypted file. Wrong password? : film.mp4\n"); sys.exit(2)"""
    a = huge(method)
    assert not app.Worker(fake(bad), None)._fits(a, a.first, "bad")


def test_the_name_of_a_file_proves_nothing(fake):
    bad = r"""
        say(b"ERROR: Data Error in encrypted file. Wrong password? : ERROR: CRC Failed.mp4\n")
        sys.exit(2)"""
    a = huge()
    assert not app.Worker(fake(bad), None)._fits(a, a.first, "bad")


def test_the_end_of_a_failed_check_is_no_progress(fake):
    bad = r"""
        say(b"  0% 1 Open\b\b")
        say(b"ERROR: Data Error in encrypted file. Wrong password? : film.mp4\n100% T film.mp4\b\b")
        sys.exit(2)"""
    a = huge()
    assert not app.Worker(fake(bad), None)._fits(a, a.first, "bad")


# ---------------------------------------------------------------- how sure is it?
def told(a):
    return app.ArchiveCard(a, result="extract")._result_note().splitlines()[1:]


def test_a_part_that_must_be_the_damaged_one_is_named(lab, qapp):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    flip(folder / "data.7z.003", 1000, 8)
    a, = lab.find(folder)
    lab.extract([a])
    assert told(a) == ["Download again: .003"] and app.parts_of(a)[2].state == "damaged"


def test_a_part_that_is_only_likely_is_called_so(lab, qapp):
    a = app.Archive(Path("/x/data.7z.001"), "data.7z", [], [], result="partial", damaged=["f"],
                    layout=[(f"data.7z.00{n}", 100) for n in range(1, 6)], suspects=["data.7z.003"], unsure=True)
    assert told(a) == ["Probably damaged: .003. Download that one again first"]
    assert app.parts_of(a)[2].state == "doubtful"


def test_if_any_part_can_be_the_damaged_one_it_says_so(lab, qapp):
    text = {f"{n}.txt": f"line {n} of a text\n".encode() * 400 + noise(4000, n) for n in range(4)}
    folder = lab.archive(text, "data.7z", "-v4k", "-mx=5", "-ms=on")
    flip(folder / "data.7z.002", 1000, 8)
    a, = lab.find(folder)
    lab.extract([a])
    assert a.result == "partial" and told(a)[0].startswith("One of these parts is damaged: .001, .002")
    assert [p.state for p in app.parts_of(a)] == ["doubtful"] * 4 + ["there"]    # it only has the list


def test_a_checksum_file_makes_it_sure(lab, qapp):
    text = {f"{n}.txt": f"line {n} of a text\n".encode() * 400 + noise(4000, n) for n in range(4)}
    folder = lab.archive(text, "data.7z", "-v4k", "-mx=5", "-ms=on")
    (folder / "data.7z.sha256").write_text("".join(
        f"{hashlib.sha256(p.read_bytes()).hexdigest()} *{p.name}\n" for p in sorted(folder.iterdir())))
    flip(folder / "data.7z.002", 1000, 8)
    a, = lab.find(folder)
    lab.extract([a])
    assert told(a) == ["Download again: .002"] and app.parts_of(a)[1].state == "damaged"


def lies(before, size, locked):
    """Where in its block a stored file lies, behind `before` bytes of another one."""
    a = app.Archive(Path("x"), "x", [], [], locked=locked, entries=[
        app.Entry("first", before, locked=locked, block="0", packed=9000, stored=True),
        app.Entry("file", size, locked=locked, block="0", stored=True)])
    return tuple(at - 32 for at in app.places(a)["file"])


def test_an_encrypted_file_needs_a_little_more_than_its_own_bytes():
    assert lies(1000, 500, locked=False) == (1000, 1500)
    # 16 bytes are encrypted at a time, and each time needs the 16 before it
    assert lies(1000, 500, locked=True) == (976, 1504)
    assert lies(5, 16, locked=True) == (0, 32) and lies(1024, 1024, locked=True) == (1008, 2048)


@pytest.mark.parametrize("gap, lost", [(2, ["b.bin"]), (1, ["a.bin", "b.bin"])])
def test_what_a_gap_costs_in_an_encrypted_archive_is_exact(lab, gap, lost):
    # a.bin ends 8 bytes before part 2 does not begin yet: its last step of 16 reaches into it
    folder = lab.archive({"a.bin": noise(1000), "b.bin": noise(2000, 2), "c.bin": noise(900, 3)},
                         "data.7z", "-ppw", "-ms=off", f"-v{32 + 1008 if gap == 2 else 32 + 1000}b")
    (folder / "data.7z.002").unlink()
    a, = lab.find(folder)
    risk, certain = app.at_risk(a)
    lab.extract([a], password="pw")
    assert certain and sorted(risk) == a.damaged == lost


# ---------------------------------------------------------------- damage around the files
def test_a_damaged_block_is_not_counted_as_a_file(lab, fake, two_parts):
    program = fake(r"""
        say(b"ERROR: CRC Failed : b.mp4\nERROR: Data Error : #1\n"); sys.exit(2)""")
    a, = app.collect(two_parts)
    app.probe(program, a)
    lab.extract([a], seven=program)
    assert (a.result, a.damaged, a.saved) == ("partial", ["b.mp4"], 2)


def test_a_file_that_is_called_like_a_block_is_still_a_file(lab, fake, two_parts):
    program = fake(r"""say(b"ERROR: CRC Failed : #1\n"); sys.exit(2)""", files=("#1", "b.mp4"))
    a, = app.collect(two_parts)
    app.probe(program, a)
    lab.extract([a], seven=program)
    assert (a.result, a.damaged) == ("partial", ["#1"])


def packed_end(lab):
    """An archive whose last packed byte is damaged. It only says that nothing follows."""
    folder = lab.archive({"a.txt": b"some words of a text " * 300}, "data.7z", "-m0=lzma2", "-mx=5")
    flip(folder / "data.7z", app.list_place(app.collect(folder)[0])[0] - 1)
    return folder


def test_damage_that_costs_no_file_is_no_failure(lab):
    folder = packed_end(lab)
    a, = lab.find(folder)
    lab.extract([a])
    assert (a.result, a.damaged) == ("ok", []) and (a.out / "a.txt").stat().st_size == 6300
    assert a.message == "The archive is damaged, although every file came out whole"


def test_a_damaged_archive_is_not_deleted_even_if_every_file_is_whole(lab):
    folder = packed_end(lab)
    a, = lab.find(folder)
    lab.extract([a], delete=True)
    assert (folder / "data.7z").exists() and not a.deleted
    assert a.message == "The archive was kept: it is damaged, although every file came out whole"


# ---------------------------------------------------------------- damage at random
def random_case(lab, seed):
    """An archive like any other, with up to two parts missing, cut short or damaged."""
    r, words = random.Random(seed), ["Lesson", "über", "ভাই", "a b", "photo (1)", "it's", "100%", "-dash", "#1"]
    files = {f"{r.choice(['', '', 'sub/', 'sub/ভাষা/'])}{i} {r.choice(words)}.bin":
             noise(r.choice([0, r.randint(1, 90), r.randint(100, 9000), r.randint(3000, 40000)]), seed + i)
             if r.random() < 0.7 else b"the same words again and again" * r.randint(1, 900) for i in range(r.randint(2, 9))}
    files["last.bin"] = noise(500, seed)
    password = r.choice(["", "", "geheim ভ"])
    size = max(600, sum(map(len, files.values())) // r.randint(2, 9))
    folder = lab.archive(files, "data.7z", f"-v{size}b", r.choice(["-ms=off", "-ms=on"]), r.choice(["-mx=0", "-mx=1"]),
                         *["-p" + password] * bool(password), *["-mhe=on"] * (bool(password) and r.random() < 0.5))
    names, hurt = sorted(p.name for p in folder.iterdir()), {}
    # what leads to the list of files proves which part is the last one, if all of it lies there
    proof = (folder / names[-1]).stat().st_size >= (app.signpost(folder / names[0]) or (0, 0))[1]
    for name in r.sample(names, min(len(names) - 1, r.choice([0, 1, 1, 2]))):
        part = folder / name
        hurt[name] = r.choice(["missing", "cut short", "damaged"] if proof else ["missing", "damaged"])
        if hurt[name] == "missing":
            part.unlink()
        elif hurt[name] == "cut short":
            cut(part, r.randrange(part.stat().st_size))
        else:
            flip(part, r.randrange(part.stat().st_size), r.choice([1, 200]))
    return files, password, folder, names, hurt


@pytest.mark.parametrize("seed", range(120))
def test_no_damage_goes_unnoticed_and_nothing_whole_is_lost(lab, seed):
    files, password, folder, names, hurt = random_case(lab, seed)
    before = {p.name: p.read_bytes() for p in folder.iterdir()}
    a, = lab.find(folder, password)
    if a.problem:                               # then the parts it names are really hurt
        named = re.findall(r"data\.7z\.\d+", a.problem)
        assert set(named) & set(hurt) or a.problem.startswith("Only this one part is here") and (
            len(before) == 1), (a.problem, hurt)
        return
    lab.extract([a], password)
    out = {p.relative_to(a.out).as_posix(): p.read_bytes() for p in a.out.rglob("*") if p.is_file()} if a.out else {}
    assert {n: d for n, d in out.items() if n not in files}.keys() <= {app.REPORT}
    whole = {n for n, d in files.items() if out.get(n) == d}
    if a.result == "fail":                      # only if really nothing could be saved
        assert hurt and not whole, (a.message, hurt)
    else:
        assert set(files) - whole == set(map(slashes, a.damaged)), (a.message, hurt)
        assert a.result == ("partial" if a.damaged else "ok")
        assert set(a.missing) == {n for n in hurt if hurt[n] == "missing"}
        assert set(a.short) == {n for n in hurt if hurt[n] == "cut short"}
        assert not a.damaged or a.unsure or set(a.missing + a.short + a.suspects) <= set(hurt)
    assert {p.name: p.read_bytes() for p in folder.iterdir() if p.is_file()} == before
    assert {p for p in folder.iterdir() if p.is_dir()} <= {a.out}
