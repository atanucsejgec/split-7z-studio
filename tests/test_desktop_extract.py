"""Finding and extracting archives, with a real 7-Zip."""
import os
import subprocess
import time
import zipfile
from pathlib import Path

import pytest
import split7z_app as app
from conftest import SIX, needs_rights, noise



# ---------------------------------------------------------------- finding archives
def test_a_single_7z_file_is_found(lab):
    folder = lab.archive({"a.txt": "hello"}, "movie.7z")       # the app can make these itself
    assert [a.name for a in lab.find(folder)] == ["movie"]
    assert [a.name for a in lab.find(folder / "movie.7z")] == ["movie"]


def test_zip_files_can_be_opened(lab):
    folder = lab.archive({"a.bin": noise(5000)}, "one.zip", "-tzip", "-v2k")
    lab.archive({"b.txt": "hello"}, "two.zip", "-tzip")
    assert [(a.name, a.files) for a in lab.find(folder / "two.zip")] == [("two", 1)]
    # a folder is often full of zip files that nobody asked for: only the split one is listed
    assert [(a.name, a.files) for a in lab.find(folder)] == [("one", 1)]


def test_picking_any_part_finds_its_archive(lab):
    folder = lab.archive({"a.bin": noise(5000)}, "data.7z", "-v2k")
    found = lab.find(folder / "data.7z.002")
    assert [a.first.name for a in found] == ["data.7z.001"]


def test_a_stray_number_is_not_a_part(lab):
    folder = lab.archive({"a.bin": noise(5000)}, "data.7z", "-v2k")
    (folder / "data.7z.200000").write_text("a backup with a date for a name")
    assert app.collect(folder)[0].missing == []


def test_a_number_written_differently_is_not_a_part(lab):
    folder = lab.archive({"a.bin": noise(5000)}, "data.7z", "-v2k")
    (folder / "data.7z.9").write_text("not a part: the parts are .001, .002, ...")
    assert app.collect(folder)[0].missing == []


def test_a_missing_first_part_is_explained(lab):
    folder = lab.archive({"a.bin": noise(5000)}, "data.7z", "-v2k")
    (folder / "data.7z.001").unlink()
    found = lab.find(folder)
    assert len(found) == 1 and "data.7z.001" in found[0].problem


def test_a_part_downloaded_again_after_a_crash_is_never_deleted(lab):
    folder = lab.archive({"a.bin": noise(5000)}, "data.7z", "-v2k")
    # version 1.1 crashed during a rescue and left its marker; the user then got the real part
    (folder / ".data.7z.002.rescue-stand-in").write_text("Temporary stand-in")
    app.collect(folder)
    assert (folder / "data.7z.002").exists()


def test_an_empty_stand_in_left_by_a_crash_is_removed(lab):
    folder = lab.archive({"a.bin": noise(5000)}, "data.7z", "-v2k")
    (folder / "data.7z.002").write_bytes(b"\0" * 2048)
    (folder / ".data.7z.002.rescue-stand-in").write_text("Temporary stand-in")
    assert app.collect(folder)[0].missing == ["data.7z.002"]


# ---------------------------------------------------------------- extracting
def test_files_you_already_have_are_not_overwritten(lab):
    folder = lab.archive({"notes.txt": "from the archive" * 200}, "data.7z", "-v2k")
    lab.extract(lab.find(folder))
    mine = folder / "data" / "notes.txt"
    mine.write_text("my own changes")
    again = lab.find(folder)
    lab.extract(again)
    assert mine.read_text() == "my own changes"
    assert (again[0].out / "notes.txt").read_text() == "from the archive" * 200


def test_two_archives_with_the_same_name_do_not_mix(lab):
    lab.archive({"info.txt": "one" * 1000}, "movie.7z", "-v2k", folder="all/a")
    lab.archive({"info.txt": "two" * 1000}, "movie.7z", "-v2k", folder="all/b")
    out = lab.root / "out"
    lab.extract(lab.find(lab.root / "all"), out=out)
    assert sorted(p.read_text()[:3] for p in out.rglob("info.txt")) == ["one", "two"]


def test_a_wrong_password_leaves_no_broken_files(lab):
    folder = lab.archive({"a.bin": noise(5000), "b.txt": "tiny"}, "data.7z", "-v2k", "-pgood")
    found = lab.find(folder)
    lab.extract(found, password="bad")
    assert found[0].result == "fail" and "password" in found[0].message.lower()
    assert [p for p in folder.rglob("*") if p.is_file() and ".7z." not in p.name] == []


def test_the_right_password_works_in_any_language(lab):
    folder = lab.archive({"a.bin": noise(5000)}, "data.7z", "-v2k", "-psécret পাস", "-mhe=on")
    found = lab.find(folder)
    lab.extract(found, password="sécret পাস")
    assert found[0].result == "ok" and (found[0].out / "a.bin").read_bytes() == noise(5000)


def test_the_password_is_not_shown_to_other_programs(lab, fake, two_parts):
    program = fake("say(b'Everything is Ok\\n')")
    lab.extract(app.collect(two_parts), password="hunter2", seven=program)
    assert "hunter2" not in str(fake.calls())


def test_deleting_the_parts_keeps_other_checksum_files(lab):
    folder = lab.archive({"a.bin": noise(5000)}, "data.7z", "-v2k")
    for p in list(folder.iterdir()):
        p.rename(folder / p.name.replace("data.7z.", "data."))
    (folder / "data.sfv").write_text("mine")
    (folder / "database.sfv").write_text("someone else's")
    found = lab.find(folder)
    lab.extract(found, delete=True)
    assert found[0].result == "ok"
    assert {p.name for p in folder.iterdir()} == {"data", "database.sfv"}


@needs_rights
def test_parts_that_cannot_be_deleted_do_not_hang_the_app(lab):
    folder = lab.archive({"a.bin": noise(5000)}, "data.7z", "-v2k")
    found = lab.find(folder)
    folder.chmod(0o555)
    try:
        lab.extract(found, out=lab.root / "out", delete=True, wait=3)
    finally:
        folder.chmod(0o755)
    assert found[0].result == "ok" and "delete" in found[0].message


# ---------------------------------------------------------------- rescue


def whole(folder):
    return {n for n, data in SIX.items() if (folder / n).exists() and (folder / n).read_bytes() == data}


def test_a_missing_part_costs_only_the_files_in_it(lab):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    (folder / "data.7z.003").unlink()
    found = lab.find(folder)
    lab.extract(found)
    assert found[0].result == "partial"
    assert whole(found[0].out) == set(SIX) - set(found[0].damaged)
    assert len(whole(found[0].out)) >= 3


@needs_rights
def test_rescue_works_from_a_folder_that_cannot_be_written_to(lab):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    (folder / "data.7z.003").unlink()
    folder.chmod(0o555)
    try:
        found = lab.find(folder)
        assert found[0].problem == ""
        lab.extract(found, out=lab.root / "out")
    finally:
        folder.chmod(0o755)
    assert found[0].result == "partial" and len(whole(found[0].out)) >= 3


def test_a_part_that_is_not_fully_downloaded_is_named_and_rescued(lab):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    part = folder / "data.7z.002"
    part.write_bytes(part.read_bytes()[:1000])
    found = lab.find(folder)
    assert found[0].short == ["data.7z.002"] and found[0].problem == ""
    lab.extract(found)
    assert found[0].result == "partial" and len(whole(found[0].out)) >= 3


# ---------------------------------------------------------------- progress and stopping
def test_a_percent_sign_in_a_file_name_does_not_move_the_bar(lab, fake, two_parts):
    program = fake(r'''
        say(b"  0%\b\b\b\b    \b\b\b\b 12% 1 - 100% Complete Guide.mp4", 0.05)
        say(b"\b" * 34 + b" " * 34 + b"\b" * 34 + b" 34% 1 - 100% Complete Guide.mp4", 0.05)
        say(b"\nEverything is Ok\n")''')
    steps = lab.extract(app.collect(two_parts), seven=program)
    assert [s[0] for s in steps][:-1] == [0, 12, 34]


def test_damaged_names_in_other_alphabets_are_listed_correctly(lab, fake, two_parts):
    program = fake(r'''
        line = "ERROR: CRC Failed : বাংলা ক্লাস.mp4\n".encode()
        say(line[:24], 0.1)          # the pipe cuts the text in the middle of a letter
        say(line[24:])
        sys.exit(2)''')
    found = app.collect(two_parts)
    app.probe(program, found[0])
    lab.extract(found, seven=program)
    assert found[0].damaged == ["বাংলা ক্লাস.mp4"]


def test_cancel_removes_the_half_written_file_only(lab, fake, two_parts):
    program = fake(r'''
        out = next(a[2:] for a in args if a.startswith("-o"))
        os.makedirs(out, exist_ok=True)
        with open(out + "/a.mp4", "wb") as f:
            f.write(b"x" * 1000)
        os.utime(out + "/a.mp4", (1767261600, 1767261600))
        with open(out + "/b.mp4", "wb") as f:
            f.write(b"x" * 400)
        time.sleep(30)''')
    found = app.collect(two_parts)
    app.probe(program, found[0])

    def stop(worker):
        end = time.monotonic() + 5
        while not (two_parts / "data" / "b.mp4").exists() and time.monotonic() < end:
            time.sleep(0.01)
        time.sleep(0.05)
        worker.cancel()
    lab.extract(found, seven=program, when_running=stop)
    assert {p.name for p in (two_parts / "data").iterdir()} == {"a.mp4"}


# ---------------------------------------------------------------- incomplete downloads
def test_missing_last_parts_are_counted_and_named(lab):
    folder = lab.archive(SIX, "data.7z", "-v4k")            # five parts
    (folder / "data.7z.004").unlink()
    (folder / "data.7z.005").unlink()
    a = lab.find(folder)[0]
    assert a.missing == ["data.7z.004", "data.7z.005"] and "data.7z.005" in a.problem


def test_a_lone_part_says_how_big_the_whole_archive_is(lab):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    for n in "2345":
        (folder / f"data.7z.00{n}").unlink()
    assert "4.0 KB of 17." in lab.find(folder)[0].problem


def test_a_half_downloaded_single_file_is_explained(lab):
    folder = lab.archive(SIX, "data.7z")
    (folder / "data.7z").write_bytes((folder / "data.7z").read_bytes()[:9000])
    assert "Not fully downloaded" in lab.find(folder)[0].problem


def test_parts_of_different_sizes_are_fine_when_nothing_is_missing(lab):
    folder = lab.archive(SIX, "data.7z", "-v1k", "-v9k", "-v3k")
    a = lab.find(folder)[0]
    assert a.missing == a.short == [] and a.problem == "" and a.files == 6


def test_a_damaged_list_of_files_points_to_the_last_part(lab):
    folder = lab.archive(SIX, "data.7z", "-v4k", folder="my password list")
    part = folder / "data.7z.005"
    part.write_bytes(part.read_bytes()[:-60] + b"\xff" * 60)
    a = lab.find(folder)[0]
    assert "data.7z.005" in a.problem and not a.locked      # the folder's name must not decide


# ---------------------------------------------------------------- rescue on other systems
def test_rescue_works_where_only_hard_links_are_allowed(lab, monkeypatch):      # Windows
    def not_allowed(*_):
        raise OSError("a required privilege is not held by the client")
    monkeypatch.setattr(app.os, "symlink", not_allowed)
    folder = lab.archive(SIX, "data.7z", "-v4k")
    (folder / "data.7z.003").unlink()
    found = lab.find(folder)
    lab.extract(found, out=lab.root / "out")
    assert found[0].result == "partial" and len(whole(found[0].out)) >= 3
    assert len(list(folder.iterdir())) == 4                 # nothing left behind


def test_rescue_works_on_a_disk_without_links(lab, monkeypatch):                # USB stick
    def not_allowed(*_):
        raise OSError("links are not supported")
    monkeypatch.setattr(app, "link", not_allowed)
    folder = lab.archive(SIX, "data.7z", "-v4k")
    (folder / "data.7z.003").unlink()
    found = lab.find(folder)
    lab.extract(found, out=lab.root / "out")
    assert found[0].result == "partial" and len(whole(found[0].out)) >= 3
    assert len(list(folder.iterdir())) == 4


def test_a_password_works_without_a_language_set(lab, monkeypatch):
    folder = lab.archive({"a.bin": noise(5000)}, "data.7z", "-v2k", "-psécret পাস", "-mhe=on")
    monkeypatch.setenv("LC_ALL", "C")
    found = lab.find(folder)
    lab.extract(found, password="sécret পাস")
    assert found[0].result == "ok"


# ---------------------------------------------------------------- choices
def files_in(folder):
    return {p.relative_to(folder).as_posix() for p in folder.rglob("*") if p.is_file()}


def test_only_the_chosen_files_are_extracted(lab):
    odd = ["week 1/two [a]?.txt", ' "quoted" .txt', "-dash.txt", "@at.txt"]
    if os.name == "nt":
        odd = ["week 1/two [a].txt", "-dash.txt", "@at.txt"]
    folder = lab.archive({"one.txt": "1" * 3000, "week 1/two.txt": "2", **dict.fromkeys(odd, "x")},
                         "data.7z", "-v2k")
    found = lab.find(folder)
    found[0].chosen = set(odd)
    lab.extract(found, delete=True)
    assert found[0].result == "ok" and files_in(found[0].out) == set(odd)
    assert found[0].first.exists()       # files were left out, so the parts must stay


def test_every_password_typed_so_far_is_tried(lab):
    lab.archive({"a.txt": "1" * 3000}, "one.7z", "-v2k", "-pfirst")
    folder = lab.archive({"b.txt": "2" * 3000}, "two.7z", "-v2k", "-psecond", "-mhe=on")
    found = lab.find(folder)
    lab.extract(found, password=["first", "second"])
    assert [a.result for a in found] == ["ok", "ok"]


@pytest.mark.parametrize("existing, mine", [("replace", "from the archive"), ("skip", "my own")])
def test_files_that_exist_can_be_replaced_or_skipped(lab, existing, mine):
    folder = lab.archive({"notes.txt": "from the archive", "a.bin": noise(4000)}, "data.7z", "-v2k")
    lab.source({"notes.txt": "my own"}, "parts/data")
    found = lab.find(folder)
    lab.extract(found, existing=existing)
    assert found[0].out == folder / "data"
    assert (folder / "data" / "notes.txt").read_text() == mine
    assert (folder / "data" / "a.bin").read_bytes() == noise(4000)


def test_trying_again_after_damage_uses_the_same_folder(lab):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    good = (folder / "data.7z.003").read_bytes()
    (folder / "data.7z.003").unlink()
    worker = app.Worker(lab.seven, app.Bridge())
    for expected in ("partial", "ok"):
        found = lab.find(folder)
        worker.extract(found, "", None, False, False, True)
        worker.thread.join(10)
        assert (found[0].result, found[0].out) == (expected, folder / "data")
        (folder / "data.7z.003").write_bytes(good)
    assert whole(folder / "data") == set(SIX)
    assert not (folder / "data" / "DAMAGED FILES.txt").exists()     # not true any more


# ---------------------------------------------------------------- which part is damaged?
def damage(part, at):
    data = bytearray(part.read_bytes())
    data[at:at + 8] = bytes(b ^ 0xFF for b in data[at:at + 8])
    part.write_bytes(data)


def test_the_damaged_part_is_named(lab):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    damage(folder / "data.7z.003", 1000)                    # inside f4.bin, all of it in part 3
    found = lab.find(folder)
    lab.extract(found)
    assert found[0].damaged == ["f4.bin"] and found[0].suspects == ["data.7z.003"]


@pytest.mark.parametrize("kind", ["sfv", "sha256", "md5"])
def test_a_checksum_file_names_the_damaged_part_exactly(lab, kind):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    parts = sorted(folder.iterdir())
    if kind == "sfv":
        text = "; made by some tool\n" + "".join(
            f"{p.name} {app.zlib.crc32(p.read_bytes()):08X}\n" for p in parts)
    else:
        text = "".join(f"{app.hashlib.new(kind, p.read_bytes()).hexdigest()} *{p.name}\n" for p in parts)
    (folder / f"checksums.{kind}").write_text(text)
    damage(folder / "data.7z.002", 2100)                    # f3.bin lies in both part 2 and part 3
    found = lab.find(folder)
    lab.extract(found)
    assert found[0].damaged == ["f3.bin"] and found[0].suspects == ["data.7z.002"]


# ---------------------------------------------------------------- odd cases
def test_leftover_parts_of_an_older_archive_are_ignored(lab):
    folder = lab.archive(SIX, "data.7z", "-v4k")            # five parts
    (folder / "data.7z.006").write_bytes(noise(4096))
    (folder / "data.7z.007").write_bytes(noise(900))
    found = lab.find(folder)
    assert found[0].short == found[0].missing == [] and len(found[0].parts) == 5
    lab.extract(found, delete=True)
    assert found[0].result == "ok"
    assert {p.name for p in folder.iterdir()} == {"data", "data.7z.006", "data.7z.007"}


def test_the_password_check_avoids_the_missing_part(lab):
    # the three small files, the quickest to check, all lie in the part that is missing
    files = {"1.bin": noise(5000, 1), "2.bin": noise(500, 2), "3.bin": noise(500, 3),
             "4.bin": noise(500, 4), "5.bin": noise(2000, 5), "6.bin": noise(9000, 6)}
    folder = lab.archive(files, "data.7z", "-v4k", "-pgood")
    (folder / "data.7z.002").unlink()
    found = lab.find(folder)
    lab.extract(found, password="good")
    assert found[0].result == "partial"
    assert (found[0].out / "6.bin").read_bytes() == files["6.bin"]


def test_a_single_damaged_file_is_kept_and_reported(lab):
    video = noise(18000)
    folder = lab.archive({"video.mp4": video}, "data.7z", "-v4k")
    damage(folder / "data.7z.003", 1000)
    found = lab.find(folder)
    lab.extract(found)
    a = found[0]
    assert (a.result, a.damaged, a.saved) == ("partial", ["video.mp4"], 0)
    assert (a.out / "video.mp4").read_bytes()[:8000] == video[:8000]    # most of it may still play


def test_7zip_ending_before_it_reads_the_password_is_not_a_crash(lab, fake, two_parts):
    program = fake("say(b'ERROR: errno=28 : No space left on device\\n'); sys.exit(2)")
    found = app.collect(two_parts)
    for password in ("x", "y" * 200000):
        assert app.run_7z(program, ["x", "a.7z"], password).code == 2
    lab.extract(found, seven=program)
    assert found[0].message == "Not enough free disk space"


# ---------------------------------------------------------------- older versions of 7-Zip
SAYS_LITTLE = r'''
    say(b"ERROR: /parts/data.7z.001 : data.7z\nOpen ERROR: Can not open the file as [7z] archive\n")
    sys.exit(2)'''              # p7zip 16.02, when even the file names need the password


def test_hidden_names_are_recognised_when_7zip_does_not_say_so(lab, fake):
    folder = lab.archive({"a.bin": noise(5000)}, "data.7z", "-v2k", "-psecret", "-mhe=on")
    a = app.collect(folder)[0]
    app.probe(fake(SAYS_LITTLE, lists=False), a)
    assert a.locked and a.hidden and a.problem == ""


def test_a_damaged_list_is_not_mistaken_for_a_locked_one(lab, fake):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    part = folder / "data.7z.005"
    part.write_bytes(part.read_bytes()[:-60] + b"\xff" * 60)
    a = app.collect(folder)[0]
    app.probe(fake(SAYS_LITTLE, lists=False), a)
    assert not a.locked and "data.7z.005" in a.problem


def test_a_password_that_worked_is_tried_on_the_next_archive(lab):
    lab.archive({"a.txt": "1" * 3000}, "one.7z", "-v2k", "-psame", folder="first")
    lab.archive({"b.txt": "2" * 3000}, "two.7z", "-v2k", "-psame", folder="second")
    worker = app.Worker(lab.seven, app.Bridge())
    for folder, password in (("first", "same"), ("second", "")):
        found = lab.find(lab.root / folder)
        worker.extract(found, password, None, False, False, True)
        assert worker.wait(10) and found[0].result == "ok"


def test_the_checksum_file_goes_with_the_parts(lab):
    src = lab.source({"a.bin": noise(5000)}, "Course")
    res = lab.pack([src], lab.root / "Course.7z", part_size=2048, checksums=True)
    (lab.root / "Other.7z.sha256").write_text("keep me")
    lab.extract(lab.find(res.parts[0]), out=lab.root / "out", delete=True)
    assert sorted(p.name for p in lab.root.glob("*.7z*")) == ["Other.7z.sha256"]


def test_huge_archives_do_not_make_the_password_check_slow():
    layout = [(f"a.7z.{i:03}", 100_000) for i in range(1, 901)]
    a = app.Archive(Path("a.7z.001"), "a.7z", [], ["a.7z.002"], layout=layout, entries=[
        app.Entry(f"{i}.txt", 1000, locked=True, block=str(i), packed=1000) for i in range(80_000)])
    start = time.monotonic()
    small = app.quick_checks(a)
    assert time.monotonic() - start < 1.5
    lost = app.at_risk(a)[0]
    assert len(small) == 3 and not lost & {e.path for e in small}


# ---------------------------------------------------------------- one folder with its own name
WRAPPED = {"data/a.txt": "a", "data/sub/b.bin": noise(3000), "data/data/c.txt": "c"}
FLAT = {"a.txt", "sub/b.bin", "data/c.txt"}


def test_a_folder_is_not_put_into_another_one_of_the_same_name(lab):
    folder = lab.archive(WRAPPED, "data.7z", "-v2k")
    found = lab.find(folder)
    lab.extract(found)
    assert (found[0].result, found[0].out) == ("ok", folder / "data")
    assert files_in(folder / "data") == FLAT


def test_nor_if_the_folder_has_a_number(lab):
    folder = lab.archive(WRAPPED, "data.7z", "-v2k")
    lab.source({"mine.txt": "my own"}, "parts/data")
    found = lab.find(folder)
    lab.extract(found)
    assert found[0].out == folder / "data (2)" and files_in(folder / "data (2)") == FLAT
    assert files_in(folder / "data") == {"mine.txt"}


def test_the_name_of_the_folder_counts_and_not_how_it_is_written(lab):
    folder = lab.archive({"Data/a.txt": "a"}, "data.7z")
    found = lab.find(folder)
    lab.extract(found)
    assert found[0].out == folder / "Data" and files_in(folder / "Data") == {"a.txt"}


def test_a_folder_with_something_next_to_it_stays_a_folder(lab):
    folder = lab.archive({"data/a.txt": "a", "read me.txt": "r"}, "data.7z")
    found = lab.find(folder)
    lab.extract(found)
    assert files_in(folder / "data") == {"data/a.txt", "read me.txt"}
    single = lab.archive({"data": "a file and not a folder"}, "data.7z", folder="single")
    found = lab.find(single)
    lab.extract(found)
    assert files_in(single / "data") == {"data"}


@pytest.mark.parametrize("existing, mine", [("replace", "a"), ("skip", "my own")])
@pytest.mark.parametrize("used", ["data", "data (2)"])      # the second one if a file is in the way
def test_replace_and_skip_find_the_files_of_such_a_folder(lab, existing, mine, used):
    folder = lab.archive(WRAPPED, "data.7z", "-v2k")
    lab.source({"a.txt": "my own", "sub/other.txt": "mine too"}, f"parts/{used}")
    if used != "data":
        (folder / "data").write_text("a file")
    found = lab.find(folder)
    lab.extract(found, existing=existing)
    assert found[0].out == folder / used and files_in(folder / used) == FLAT | {"sub/other.txt"}
    assert (folder / used / "a.txt").read_text() == mine
    assert used == "data" or (folder / "data").read_text() == "a file"


def test_damage_in_such_a_folder(lab):
    folder = lab.archive({f"data/{n}": c for n, c in SIX.items()}, "data.7z", "-v4k", "-ms=off")
    (folder / "data.7z.003").unlink()
    for name in ("data", "data (2)"):
        found = lab.find(folder)
        lab.extract(found)
        report = folder / name / "DAMAGED FILES.txt"
        assert (found[0].result, found[0].out) == ("partial", folder / name)
        lost = {Path(n).name for n in found[0].damaged}
        assert lost and report.read_text().split("\n\n")[1].split() == sorted(lost)     # as they are there
        assert files_in(folder / name) == set(SIX) | {report.name}


def test_a_failure_leaves_no_empty_folders(lab, fake, two_parts, tmp_path):
    out = tmp_path / "an empty folder of mine"
    out.mkdir()
    seven = fake("""
        import os
        base = next(a[2:] for a in args if a.startswith("-o"))
        os.makedirs(os.path.join(base, "data", "sub", "er"))
        say(b"ERROR: Can not create file : data/a.mp4 : errno=28 : No space left on device\\n")
        sys.exit(2)
        """, files=("data/a.mp4", "data/sub/er/b.mp4"))
    found = app.collect(two_parts)
    app.probe(seven, found[0])
    lab.extract(found, out=out, seven=seven)
    assert (found[0].result, found[0].message) == ("fail", "Not enough free disk space")
    assert out.is_dir() and not any(out.iterdir())
    # straight to its place: so 7-Zip itself sees which files are there already
    assert f"-o{out}" in next(args for args in fake.calls() if args[0] == "x")


def test_the_chosen_files_of_such_a_folder(lab):
    folder = lab.archive(WRAPPED, "data.7z", "-v2k")
    lab.source({"mine.txt": "my own"}, "parts/data")
    found = lab.find(folder)
    found[0].chosen = {str(Path("data/sub/b.bin"))}
    lab.extract(found)
    assert files_in(folder / "data (2)") == {"sub/b.bin"}


# ---------------------------------------------------------------- links
@pytest.fixture
def linked(lab):
    """An archive with links as they are in the folders of programs and websites."""
    if os.name == "nt":
        pytest.skip("making links needs special rights on Windows")
    src = lab.source({"lib/tool.js": "the tool", "bin/x.txt": "x", "shared/deep/y.txt": "y"}, "links")
    for at, target in {"bin/near.txt": "x.txt", "bin/tool": "../lib/tool.js", "a chain": "bin/tool",
                       "bin/chain": "../a chain", "shared/deep/up": "../../lib", "bin/dead": "../lib/gone"}.items():
        (src / at).symlink_to(target)

    def pack(*switches, folder="parts", **more):
        for at, target in more.items():
            (src / at).symlink_to(target)
        dst = lab.root / folder
        dst.mkdir()
        subprocess.run([lab.seven, "a", "-snl", "-mx=0", "-bso0", "-bsp0", *switches, str(dst / "data.7z"), "."],
                       cwd=src, check=True)
        return dst
    return pack


def test_links_come_out_as_links(lab, linked):
    """7-Zip 25.01 and later refuse every link with ".." in it and leave an empty file."""
    folder = linked()
    found = lab.find(folder)
    lab.extract(found, delete=True)
    a, out = found[0], folder / "data"
    assert (a.result, a.message, a.left_out, a.deleted) == ("ok", "", [], True)
    assert {p.relative_to(out).as_posix(): os.readlink(p) for p in out.rglob("*") if p.is_symlink()} == {
        "bin/near.txt": "x.txt", "bin/tool": "../lib/tool.js", "a chain": "bin/tool",
        "bin/chain": "../a chain", "shared/deep/up": "../../lib", "bin/dead": "../lib/gone"}
    assert (out / "bin/chain").read_text() == "the tool" and (out / "shared/deep/up/tool.js").is_file()


def test_a_link_out_of_the_folder_is_left_out(lab, linked):
    if app.version_of(lab.seven) < (25, 1):
        pytest.skip("this 7-Zip makes such links by itself")
    folder = linked(out="../../elsewhere/file.txt", sly="bin/../../../elsewhere")
    lab.source({"file.txt": "somebody's"}, "elsewhere")
    found = lab.find(folder)
    lab.extract(found, delete=True)
    a, out = found[0], folder / "data"
    assert a.result == "ok" and not a.deleted and a.first.exists() and sorted(a.left_out) == ["out", "sly"]
    assert not os.path.lexists(out / "out") and not os.path.lexists(out / "sly")
    assert (out / "bin/chain").read_text() == "the tool"


def test_links_become_copies_where_there_are_none(lab, linked, monkeypatch):
    if app.version_of(lab.seven) < (25, 1):
        pytest.skip("this 7-Zip makes such links by itself")
    monkeypatch.setattr(os, "symlink", lambda *a, **k: (_ for _ in ()).throw(OSError("no links on this disk")))
    folder = linked()
    found = lab.find(folder)
    lab.extract(found)
    out = folder / "data"
    assert found[0].result == "ok" and sorted(found[0].left_out) == ["bin/dead", "shared/deep/up"]
    assert (out / "bin/tool").read_text() == "the tool" and not (out / "bin/tool").is_symlink()
    assert (out / "bin/chain").read_text() == "the tool"
    assert not os.path.lexists(out / "bin/dead") and not os.path.lexists(out / "shared/deep/up")


def test_a_refused_link_does_not_hide_real_damage(lab, linked):
    lab.source({f"many/{n}": c for n, c in SIX.items()}, "links")
    folder = linked("-v5k", "-ms=off")
    (folder / "data.7z.002").unlink()
    found = lab.find(folder)
    lab.extract(found)
    a, out = found[0], folder / "data"
    assert a.result == "partial" and a.damaged and all(n.startswith("many") for n in a.damaged)
    assert os.readlink(out / "bin/tool") == "../lib/tool.js" and os.readlink(out / "bin/near.txt") == "x.txt"


def test_links_in_a_folder_with_its_own_name(lab):
    if os.name == "nt":
        pytest.skip("making links needs special rights on Windows")
    src = lab.source({"data/lib/t.js": "t", "data/bin/x": "x"}, "wrapped links")
    (src / "data/bin/t").symlink_to("../lib/t.js")
    folder = lab.root / "parts"
    (folder / "data").mkdir(parents=True)
    subprocess.run([lab.seven, "a", "-snl", "-bso0", "-bsp0", str(folder / "data.7z"), "."], cwd=src, check=True)
    for name in ("data", "data (2)"):
        found = lab.find(folder)
        lab.extract(found)
        assert (found[0].result, found[0].out) == ("ok", folder / name)
        assert os.readlink(folder / name / "bin/t") == "../lib/t.js" and (folder / name / "bin/t").read_text() == "t"


def test_a_crafted_link_touches_nothing_outside_the_folder(lab):
    folder = lab.root / "parts"
    folder.mkdir()
    (folder / "mine.txt").write_text("my own")
    with zipfile.ZipFile(folder / "data.zip", "w") as z:
        z.writestr("a.txt", "from the archive")
        for at in ("../mine.txt", "x/../../mine.txt", str(folder / "mine.txt")):
            link = zipfile.ZipInfo(at)
            link.create_system, link.external_attr = 3, 0o120777 << 16
            z.writestr(link, "data/../data/a.txt")
    found = lab.find(folder / "data.zip")
    lab.extract(found)
    assert (folder / "mine.txt").read_text() == "my own" and not (folder / "mine.txt").is_symlink()
    assert (folder / "data" / "a.txt").read_text() == "from the archive"
    if app.version_of(lab.seven) >= (25, 1):
        assert found[0].result == "ok" and len(found[0].left_out) == 3


def test_only_refused_links_are_no_error():
    def read(*lines):
        out = app.Output()
        out.feed("\n".join(lines).encode(), end=True)
        return out
    out = read("ERROR: Dangerous link path was ignored : bin/tool : ../lib/tool.js", "Sub items Errors: 1", "Archives with Errors: 1")
    assert out.links == {"bin/tool": "../lib/tool.js"} and not out.errors
    for bad in ("ERROR: CRC Failed : a.txt", "ERRORS:", "System ERROR:", "ERROR: data.7z : Can not open the file as archive"):
        assert read(bad).errors
