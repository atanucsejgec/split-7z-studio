"""Creating archives, with a real 7-Zip."""
import hashlib
import os
import threading
import time

import pytest
import split7z_app as app
from conftest import needs_rights, noise

not_windows = pytest.mark.skipif(os.name == "nt", reason="not possible on Windows")


def test_brackets_in_the_name_do_not_hide_the_parts(lab):
    src = lab.source({"a.bin": noise(5000)})
    res = lab.pack([src], lab.root / "Course [2024].7z", part_size=2048)
    assert res.ok and len(res.parts) == 3 and res.size > 5000


@not_windows
def test_a_question_mark_in_a_name_packs_only_that_file(lab):
    src = lab.source({"a?.txt": "wanted", "ab.txt": "not wanted"})
    res = lab.pack([src / "a?.txt"], lab.root / "x.7z")
    assert res.ok and lab.names(lab.root / "x.7z") == {"a?.txt"}


@needs_rights
def test_a_file_that_cannot_be_read_is_a_warning_not_a_failure(lab):
    src = lab.source({"ok.txt": "fine", "secret.txt": "no access"})
    (src / "secret.txt").chmod(0)
    res = lab.pack([src], lab.root / "x.7z")
    assert res.ok and "src/ok.txt" in lab.names(lab.root / "x.7z")
    assert [os.path.basename(n) for n in res.skipped] == ["secret.txt"]


def test_two_folders_with_the_same_name_can_be_packed_together(lab):
    one = lab.source({"x.txt": "1"}, "a/photos")
    two = lab.source({"x.txt": "2"}, "b/photos")
    res = lab.pack([one, two], lab.root / "x.7z")
    assert res.ok, res.message
    assert {"a/photos/x.txt", "b/photos/x.txt"} <= lab.names(lab.root / "x.7z")


@not_windows
def test_a_link_back_to_its_own_folder_is_not_followed(lab):
    src = lab.source({"sub/f.txt": "hello"})
    (src / "sub" / "loop").symlink_to("..")
    res = lab.pack([src], lab.root / "x.7z")
    assert res.ok and lab.names(lab.root / "x.7z") == {"src", "src/sub", "src/sub/f.txt", "src/sub/loop"}


@not_windows
def test_a_chosen_link_packs_the_real_folder(lab):
    lab.source({"f.txt": "hello"}, "real")
    (lab.root / "link").symlink_to(lab.root / "real")
    res = lab.pack([lab.root / "link"], lab.root / "x.7z")
    assert res.ok and any(n.endswith("/f.txt") for n in lab.names(lab.root / "x.7z"))


def test_a_password_works_and_is_not_shown_to_other_programs(lab, fake):
    src = lab.source({"a.txt": "hello"})
    assert lab.pack([src], lab.root / "x.7z", password="sécret পাস").ok
    assert "src/a.txt" in lab.names(lab.root / "x.7z", "sécret পাস")
    program = fake("say(b'Everything is Ok\\n')")
    lab.pack([src], lab.root / "y.7z", password="hunter2", seven=program)
    assert "hunter2" not in str(fake.calls())


def test_cancel_leaves_no_half_made_parts(lab, fake):
    src = lab.source({"a.txt": "hello"})
    (lab.root / "x.7z.notes").write_text("mine")
    # dies at once without tidying up, as 7-Zip does when Windows stops it
    program = fake(r'''
        out = next(a for a in args[1:] if a.endswith(".7z"))
        for n in ("001", "002"):
            with open(f"{out}.{n}", "wb") as f:
                f.write(b"x" * 500)
        time.sleep(30)''')

    def stop(worker):
        end = time.monotonic() + 5
        while not any(lab.root.rglob("x.7z.002")) and time.monotonic() < end:
            time.sleep(0.01)
        worker.cancel()
    res = lab.pack([src], lab.root / "x.7z", part_size=500, seven=program, when_running=stop)
    assert not res.ok
    assert [p.name for p in lab.root.glob("x.7z*")] == ["x.7z.notes"]


def test_an_old_archive_is_kept_until_the_new_one_is_ready(lab, fake):
    src = lab.source({"a.bin": noise(5000)})
    lab.pack([src], lab.root / "x.7z", part_size=2048)
    before = {p.name: p.read_bytes() for p in lab.root.glob("x.7z.0*")}
    res = lab.pack([src], lab.root / "x.7z", part_size=2048, replace=True,
                   seven=fake("say(b'ERROR: errno=28 : No space left on device\\n'); sys.exit(2)"))
    assert not res.ok and res.message == "Not enough free disk space"
    assert {p.name: p.read_bytes() for p in lab.root.glob("x.7z.0*")} == before


def test_thousands_of_chosen_files_fit_on_the_command_line(lab, fake):
    src = lab.source({f"{i}.txt": str(i) for i in range(3000)})
    program = fake("say(b'Everything is Ok\\n')")
    lab.pack(sorted(src.iterdir()), lab.root / "y.7z", seven=program)
    assert sum(map(len, fake.calls()[0])) < 2000
    assert lab.pack(sorted(src.iterdir()), lab.root / "x.7z").ok
    assert len(lab.names(lab.root / "x.7z")) == 3000


def test_an_archive_that_fits_in_one_part_is_a_plain_7z_file(lab):
    res = lab.pack([lab.source({"a.txt": "small"})], lab.root / "x.7z", part_size=1 << 20)
    assert res.ok and [p.name for p in res.parts] == ["x.7z"]


def test_a_new_archive_is_checked(lab, fake):
    src = lab.source({"a.bin": noise(5000)})
    res = lab.pack([src], lab.root / "x.7z", password="pw", part_size=2048, check=True)
    assert res.ok and res.checked
    bad = fake(r'''
        if args[0] == "a":
            open(next(a for a in args[1:] if a.endswith(".7z")), "wb").write(b"x")
        else:
            say(b"ERROR: CRC Failed : src/a.bin\n"); sys.exit(2)''')
    res = lab.pack([src], lab.root / "y.7z", check=True, seven=bad)
    assert not res.ok and "check" in res.message.lower() and not (lab.root / "y.7z").exists()


def test_a_checksum_file_lists_every_part(lab):
    src = lab.source({"a.bin": noise(5000)})
    res = lab.pack([src], lab.root / "x.7z", part_size=2048, checksums=True)
    lines = (lab.root / "x.7z.sha256").read_text().splitlines()
    assert res.ok and lines == [
        f"{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.name}" for p in res.parts]


def test_packing_leaves_memory_for_other_programs(lab, fake):
    lab.pack([lab.source({"a.txt": "x"})], lab.root / "x.7z", level=9,
             seven=fake("say(b'Everything is Ok\\n')"))
    limit = next(a for a in fake.calls()[0] if a.startswith("-mmemuse="))
    assert 0 < int(limit[9:-1]) * 2 ** 20 < app.free_memory()


# ---------------------------------------------------------------- older versions of 7-Zip
@pytest.mark.parametrize("banner, version", [
    ("7-Zip (z) 26.06 (x64) : Copyright (c) 1999-2026 Igor Pavlov : 2026-11-06", (26, 6)),
    ("7-Zip 23.01 (x64) : Copyright (c) 1999-2023 Igor Pavlov : 2023-06-20", (23, 1)),
    ("7-Zip [64] 16.02 : Copyright (c) 1999-2016 Igor Pavlov : 2016-05-21", (16, 2)),
    ("something else", (0, 0))])
def test_the_version_is_read_from_what_7zip_says(banner, version):
    assert app.parse_version(f"\n{banner}\np7zip Version 16.02 (locale=C)\n") == version


@pytest.mark.parametrize("level", [5, 9])
def test_an_old_7zip_is_not_given_switches_it_does_not_know(lab, fake, level):
    old = fake("say(b'Everything is Ok\\n')", version="16.02")
    lab.pack([lab.source({"a.txt": "x"})], lab.root / "x.7z", level=level, seven=old)
    args = next(a for a in fake.calls() if a[0] == "a")
    assert not [a for a in args if a.startswith("-mmemuse")]
    threads = int(next(a for a in args if a.startswith("-mmt="))[5:])      # held back this way
    book = int(next((a for a in args if a.startswith("-md=")), "-md=16m")[4:-1])
    assert 1 <= threads and (threads + 1) // 2 * book * 12 * 2 ** 20 < max(app.free_memory(), 2 ** 30)


@not_windows
def test_error_messages_come_in_english_whatever_the_language(monkeypatch):
    monkeypatch.setenv("LC_ALL", "de_DE.UTF-8")
    monkeypatch.setenv("LANGUAGE", "de")
    env = app.child_env()
    assert "LC_ALL" not in env and "LANGUAGE" not in env
    assert env["LC_MESSAGES"] == "C" and env["LC_CTYPE"] == "de_DE.UTF-8"
    monkeypatch.setenv("LC_ALL", "C")
    assert app.child_env()["LC_CTYPE"] == "C.UTF-8"


@not_windows
def test_other_programs_do_not_get_the_packaged_apps_libraries(monkeypatch):
    monkeypatch.setattr(app.sys, "frozen", True, raising=False)
    monkeypatch.setenv("LD_LIBRARY_PATH", "/tmp/_MEI1234")
    monkeypatch.delenv("LD_LIBRARY_PATH_ORIG", raising=False)
    assert "LD_LIBRARY_PATH" not in app.child_env()
    monkeypatch.setenv("LD_LIBRARY_PATH_ORIG", "/opt/mine")
    assert app.child_env()["LD_LIBRARY_PATH"] == "/opt/mine"


def test_stopping_while_checksums_are_written_keeps_the_archive(lab, monkeypatch):
    writing, real = threading.Event(), app.checksum

    def slow(path, method, stop=lambda: False):
        writing.set()
        end = time.monotonic() + 5
        while not stop() and time.monotonic() < end:
            time.sleep(0.01)
        return real(path, method, stop)
    monkeypatch.setattr(app, "checksum", slow)
    start = time.monotonic()
    res = lab.pack([lab.source({"a.bin": noise(5000)})], lab.root / "x.7z", part_size=2048,
                   checksums=True, when_running=lambda w: writing.wait(5) and w.cancel())
    assert res.ok and len(res.parts) == 3 and time.monotonic() - start < 4
    assert not (lab.root / "x.7z.sha256").exists()          # half a list would be a trap
