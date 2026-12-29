"""The window itself, clicked through without a screen."""
import os
import subprocess
import sys
import threading
import time
from pathlib import Path

import pytest
import split7z_app as app
from conftest import SIX, needs_rights, noise, slashes, until
from PySide6.QtCore import QMimeData
from PySide6.QtGui import QDropEvent
from PySide6.QtTest import QTest
from PySide6.QtWidgets import QAbstractButton

ENTER = app.Qt.Key.Key_Return
not_windows = pytest.mark.skipif(os.name == "nt", reason="not possible on Windows")


def load(window, *targets):
    window.load([str(t) for t in targets])
    until(lambda: window.extract_stack.currentIndex() == 1)


def extract(window, button=None):
    (button or window.check.go).click()
    until(lambda: window.extract_stack.currentIndex() == 3)


def test_a_scan_that_ends_while_you_are_on_create_leaves_create_alone(window, lab):
    folder = lab.archive({"a.bin": noise(5000)}, "data.7z", "-v2k")
    window.load(str(folder))
    window.set_mode("create")
    until(lambda: 1 in (window.extract_stack.currentIndex(), window.create_stack.currentIndex()))
    assert window.create_stack.currentIndex() == 0
    assert window.extract_stack.currentIndex() == 1


def test_an_error_while_scanning_is_shown_instead_of_waiting_forever(window, monkeypatch, tmp_path):
    def broken(*_):
        raise OSError("the disk was unplugged")
    monkeypatch.setattr(app, "collect", broken)
    window.load(str(tmp_path))
    until(lambda: window.choose.drop.isEnabled(), seconds=3)
    assert "unplugged" in window.choose.note.text()


def test_pack_another_starts_clean(window, lab):
    one, two = lab.source({"a.txt": "1"}, "First"), lab.source({"b.txt": "2"}, "Second")
    window.set_mode("create")
    window.add_sources([str(one)])
    window.to_options()
    window.coptions.pw.setText("secret")
    window.coptions.pw2.setText("secret")
    window.new_pack()
    window.add_sources([str(two)])
    window.to_options()
    assert window.coptions.name.text() == "Second"      # not "First": that would replace it
    assert window.coptions.pw.text() == window.coptions.pw2.text() == ""


def test_dots_in_a_folder_name_are_kept(window, lab):
    window.set_mode("create")
    window.add_sources([str(lab.source({"a.txt": "1"}, "My.Course.v2"))])
    window.to_options()
    assert window.coptions.name.text() == "My.Course.v2"


def test_replacing_an_archive_deletes_only_its_own_parts(window, lab, monkeypatch):
    src = lab.source({"a.bin": noise(5000)}, "MyCourse")
    (lab.root / "MyCourse.7z.001").write_bytes(b"an old part")
    (lab.root / "MyCourse.7z.notes").write_text("my notes")
    window.set_mode("create")
    window.add_sources([str(src)])
    window.to_options()
    monkeypatch.setattr(window.coptions, "volume_bytes", lambda: 2048)
    window.start_pack()
    until(lambda: window.create_stack.currentIndex() == 3)
    assert (lab.root / "MyCourse.7z.notes").exists()
    assert (lab.root / "MyCourse.7z.001").stat().st_size == 2048


# ---------------------------------------------------------------- choosing
def test_only_the_ticked_archives_are_extracted(window, lab):
    lab.archive(SIX, "one.7z", "-v4k")
    folder = lab.archive(SIX, "two.7z", "-v4k")
    load(window, folder)
    window.check.cards[0].tick.setChecked(False)
    extract(window)
    assert not (folder / "one").exists() and (folder / "two").exists()


def test_with_nothing_ticked_there_is_nothing_to_extract(window, lab):
    lab.archive(SIX, "one.7z", "-v4k")
    load(window, lab.archive(SIX, "two.7z", "-v4k"))
    window.check.all_none.click()
    assert not window.check.go.isEnabled() and not window.check.picked()
    window.check.all_none.click()
    assert window.check.go.isEnabled() and len(window.check.picked()) == 2


def test_an_archive_that_cannot_be_extracted_cannot_be_ticked(window, lab):
    folder = lab.archive(SIX, "one.7z", "-v4k")
    (folder / "one.7z.001").unlink()
    load(window, lab.archive(SIX, "two.7z", "-v4k"))
    bad, good = window.check.cards
    assert not bad.tick.isEnabled() and not bad.tick.isChecked() and good.tick.isChecked()


def test_everything_that_is_dropped_is_searched(window, lab):
    one = lab.archive(SIX, "one.7z", "-v4k", folder="first")
    two = lab.archive(SIX, "two.7z", "-v4k", folder="second")
    drop(window, one, two / "two.7z.003")
    until(lambda: window.extract_stack.currentIndex() == 1)
    assert [a.name for a in window.archives] == ["one", "two"]


def test_files_dropped_on_create_are_added(window, lab):
    src = lab.source({"a.txt": "1", "b.txt": "2"})
    window.set_mode("create")
    drop(window, src / "a.txt", src / "b.txt")
    assert [app.Path(p).name for p in window.sources] == ["a.txt", "b.txt"]


def drop(window, *paths):
    mime = QMimeData()
    mime.setUrls([app.QUrl.fromLocalFile(str(p)) for p in paths])
    window.dropEvent(QDropEvent(app.QPointF(500, 300), app.Qt.DropAction.CopyAction, mime,
                                app.Qt.MouseButton.LeftButton, app.Qt.KeyboardModifier.NoModifier))


def test_the_last_folders_are_offered_again(make_window, lab):
    folder = lab.archive(SIX, "data.7z", "-v4k", folder="my downloads")
    first = make_window()
    load(first, folder)
    first.close()
    second = make_window()
    assert [b.path for b in second.choose.recent] == [str(folder)]
    second.choose.recent[0].click()
    until(lambda: second.extract_stack.currentIndex() == 1)
    second.close()


def test_a_search_can_be_stopped(window, monkeypatch, tmp_path):
    def endless(_, stop):
        while not stop():
            time.sleep(0.005)
        return []
    monkeypatch.setattr(app, "collect", endless)
    window.load(str(tmp_path))
    window.choose.stop.click()
    until(lambda: window.choose.drop.isEnabled(), seconds=3)
    assert "stopped" in window.choose.note.text().lower()


# ---------------------------------------------------------------- picking single files
WEEKS = {f"Week {w}/Lesson {w}.{n}.mp4": noise(1500, w * 10 + n) for w in (1, 2) for n in (1, 2, 3)}


def test_single_files_can_be_picked(window, lab, monkeypatch):
    folder = lab.archive(WEEKS, "course.7z", "-v4k")
    load(window, folder)

    def pick(picker):
        week2 = next(picker.tree.topLevelItem(i) for i in range(picker.tree.topLevelItemCount())
                     if picker.tree.topLevelItem(i).text(0) == "Week 2")
        week2.setCheckState(0, app.Qt.CheckState.Unchecked)
        return True
    monkeypatch.setattr(app.FilePicker, "exec", pick)
    window.check.cards[0].choose.click()
    assert set(map(slashes, window.archives[0].chosen)) == {f"Week 1/Lesson 1.{n}.mp4" for n in (1, 2, 3)}
    assert "3 of 6 files" in window.check.cards[0].meta.text()
    extract(window)
    assert sorted(p.name for p in (folder / "course").rglob("*.mp4")) == [
        "Lesson 1.1.mp4", "Lesson 1.2.mp4", "Lesson 1.3.mp4"]


def test_all_and_none_only_touch_the_files_that_are_shown(qapp, lab):
    picker = app.FilePicker(lab.find(lab.archive(WEEKS, "course.7z", "-v4k"))[0])
    assert picker.chosen() is None                           # None = everything
    picker.none.click()
    assert picker.chosen() == set() and not picker.ok.isEnabled()
    picker.search.setText("lesson 2")
    picker.all.click()
    picker.search.clear()
    assert set(map(slashes, picker.chosen())) == {f"Week 2/Lesson 2.{n}.mp4" for n in (1, 2, 3)}


def test_hidden_file_names_are_shown_once_the_password_is_typed(window, lab, monkeypatch):
    shown = []
    monkeypatch.setattr(app.FilePicker, "exec", lambda picker: shown.append(picker.a.files))
    load(window, lab.archive(WEEKS, "course.7z", "-v4k", "-pgood", "-mhe=on"))
    window.check.cards[0].choose.click()
    assert not shown and "password" in window.check.hint.text().lower()
    window.check.password.setText("wrong")
    window.check.cards[0].choose.click()
    until(lambda: "wrong" in window.check.hint.text().lower())
    window.check.password.setText("good")
    window.check.cards[0].choose.click()
    until(lambda: shown)
    assert shown == [6]


# ---------------------------------------------------------------- before extracting
def test_the_choice_about_an_existing_folder_is_only_shown_when_there_is_one(window, lab):
    folder = lab.archive({"a.txt": "new", "b.bin": noise(5000)}, "data.7z", "-v2k")
    load(window, folder)
    assert not window.check.existing_row.isVisibleTo(window)
    mine = lab.source({"a.txt": "my own"}, "parts/data")
    load(window, folder)
    assert window.check.existing_row.isVisibleTo(window)
    window.check.existing.setCurrentIndex(window.check.existing.findData("skip"))
    extract(window)
    assert (mine / "a.txt").read_text() == "my own" and (mine / "b.bin").exists()


def test_too_little_space_is_said_before_anything_is_written(make_window, lab, monkeypatch):
    make_window.answer = False
    window = make_window()
    folder = lab.archive(SIX, "data.7z", "-v4k")
    monkeypatch.setattr(app, "space", lambda needs: (sum(n for _, n in needs), 100))
    load(window, folder)
    assert "only 100 B" in window.check.room.text()
    window.check.go.click()
    assert "100 B" in window.asked[-1] and window.extract_stack.currentIndex() == 1
    assert not (folder / "data").exists()
    window.close()


def test_room_that_was_made_in_the_meantime_is_noticed(window, lab, monkeypatch):
    free = [100]
    folder = lab.archive(SIX, "data.7z", "-v4k")
    monkeypatch.setattr(app, "space", lambda needs: (sum(n for _, n in needs), free[0]))
    load(window, folder)
    assert "only 100 B" in window.check.room.text()
    free[0] = 10 ** 9                                       # deleted something in the file manager ...
    (folder / "data").mkdir()
    (folder / "data" / "mine.txt").write_text("mine")
    monkeypatch.setattr(window, "isActiveWindow", lambda: True)
    app.QApplication.sendEvent(window, app.QEvent(app.QEvent.Type.ActivationChange))      # ... and came back
    assert window.check.room.text() == "" and not window.tight
    assert not window.check.existing.isHidden()
    window.check.go.click()
    until(lambda: window.extract_stack.currentIndex() == 3)
    assert window.asked == [] and (folder / "data (2)").is_dir()


def test_the_card_says_what_a_missing_part_costs(window, lab):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    (folder / "data.7z.003").unlink()
    load(window, folder)
    card = window.check.cards[0]
    assert ".003" in card.note.text() and "3 of 6 files" in card.note.text()
    card.copy.click()
    assert app.QApplication.clipboard().text() == "data.7z.003"


def test_a_password_that_was_right_before_does_not_have_to_be_typed_again(window, lab):
    lab.archive(SIX, "one.7z", "-v4k", "-psame", folder="first")
    lab.archive(SIX, "two.7z", "-v4k", "-psame", folder="second")
    load(window, lab.root / "first")
    assert not window.check.go.isEnabled()
    window.check.password.setText("same")
    extract(window)
    load(window, lab.root / "second")
    assert window.check.password.text() == "" and window.check.go.isEnabled()
    extract(window)
    assert window.archives[0].result == "ok"


def test_testing_writes_nothing(window, lab):
    folder = lab.archive(SIX, "data.7z", "-v4k")
    load(window, folder)
    extract(window, window.check.test)
    assert window.archives[0].result == "ok" and not (folder / "data").exists()
    assert not window.done.open.isVisibleTo(window)


def test_trying_again_leaves_out_what_is_done(window, lab):
    lab.archive(SIX, "good.7z", "-v4k")
    folder = lab.archive(SIX, "hurt.7z", "-v4k")
    (folder / "hurt.7z.003").unlink()
    load(window, folder)
    extract(window)
    window.done.retry.click()
    until(lambda: window.extract_stack.currentIndex() == 1)
    assert [a.name for a in window.archives] == ["hurt"]


def test_trying_again_keeps_what_was_chosen(window, lab):
    folder = lab.archive(SIX, "data.7z", "-v4k", "-pgood")
    load(window, folder)
    window.archives[0].chosen = {"f2.bin"}
    window.check.password.setText("godo")
    window.check.existing.setCurrentIndex(1)
    extract(window)
    assert [a.result for a in window.running] == ["fail"]
    window.done.retry.click()
    until(lambda: window.extract_stack.currentIndex() == 1)
    assert window.archives[0].chosen == {"f2.bin"}
    assert window.check.password.text() == "godo"           # often only one letter is wrong
    assert window.check.existing.currentIndex() == 1
    window.check.password.setText("good")
    extract(window)
    assert [f.name for f in (folder / "data").iterdir()] == ["f2.bin"]


# ---------------------------------------------------------------- while it runs
SLOW = r"""
    if args[0] == "x":
        for i in range(400):
            say(b" %d%% 1 - week 1/lesson.mp4\b\b\b" % min(i, 60), 0.01)
"""


def test_the_file_being_worked_on_is_shown(window, lab, fake, two_parts):
    window.worker.seven = fake(SLOW, size=2000)
    load(window, two_parts)
    window.check.go.click()
    until(lambda: window.progress.strip.progress() > 0.1)
    assert window.progress.file.text() == "week 1/lesson.mp4"
    assert window.progress.pct.text().endswith("%")
    window.progress.cancel.click()
    until(lambda: window.extract_stack.currentIndex() == 3)
    assert window.done.headline.text() == "Stopped"


def test_an_archive_can_be_made_while_another_is_extracted(window, lab, fake, two_parts):
    window.worker.seven = fake(SLOW)
    load(window, two_parts)
    window.check.go.click()
    window.set_mode("create")
    window.add_sources([str(lab.source({"a.bin": noise(5000)}))])
    window.to_options()
    window.start_pack()
    until(lambda: window.create_stack.currentIndex() == 3)
    assert window.cdone.result.ok and window.extract_stack.currentIndex() == 2
    window.set_mode("extract")
    window.progress.cancel.click()
    until(lambda: window.extract_stack.currentIndex() == 3)


def test_closing_in_the_middle_of_a_job_leaves_nothing_half_done(window, lab, fake):
    src = lab.source({"a.bin": noise(5000)})
    window.packer.seven = fake(r"""
        new = next(a for a in args[1:] if a.endswith(".7z"))
        open(new, "wb").write(b"half")
        time.sleep(30)""")
    window.set_mode("create")
    window.add_sources([str(src)])
    window.to_options()
    window.start_pack()
    until(lambda: list(lab.root.glob("*.unfinished-*/*.7z")))
    assert window.close() and not list(lab.root.glob("*.unfinished-*"))


# ---------------------------------------------------------------- creating
def test_the_number_of_parts_is_shown_before_packing(window, lab, monkeypatch):
    window.set_mode("create")
    window.add_sources([str(lab.source({"a.bin": noise(50000)}))])
    monkeypatch.setattr(window.coptions, "volume_bytes", lambda: 10000)
    window.coptions.level.setCurrentIndex(window.coptions.level.findData(0))
    window.to_options()
    until(lambda: "6 parts" in window.coptions.estimate.text())


def test_a_name_that_cannot_be_used_is_refused_with_the_reason(window, lab):
    window.set_mode("create")
    window.add_sources([str(lab.source({"a.txt": "1"}))])
    window.to_options()
    window.coptions.name.setText("a/b")
    assert not window.coptions.go.isEnabled() and "/" in window.coptions.hint.text()


def test_several_files_are_named_after_their_folder(window, lab):
    src = lab.source({"a.txt": "1", "b.txt": "2"}, "Holiday photos")
    window.set_mode("create")
    window.add_sources([str(src / "a.txt"), str(src / "b.txt")])
    window.to_options()
    assert window.coptions.name.text() == "Holiday photos"


def test_a_checksum_file_and_a_check_can_be_asked_for(window, lab):
    window.set_mode("create")
    window.add_sources([str(lab.source({"a.bin": noise(5000)}, "MyCourse"))])
    window.to_options()
    window.coptions.check.setChecked(True)
    window.coptions.sums.setChecked(True)
    window.start_pack()
    until(lambda: window.create_stack.currentIndex() == 3)
    assert window.cdone.result.checked and (lab.root / "MyCourse.7z.sha256").exists()


# ---------------------------------------------------------------- settings and look
def test_choices_are_remembered_but_passwords_never(make_window, lab, tmp_path):
    first = make_window()
    first.coptions.split.setCurrentIndex(2)
    first.coptions.level.setCurrentIndex(2)
    first.coptions.check.setChecked(False)
    first.coptions.pw.setText("hunter22")
    first.check.password.setText("hunter22")
    first.set_theme("light")
    first.close()
    second = make_window()
    o = second.coptions
    assert (o.split.currentIndex(), o.level.currentIndex(), o.check.isChecked()) == (2, 2, False)
    assert second.theme == "light" and not second.check.delete.isChecked()
    second.close()
    assert "hunter22" not in (tmp_path / "config" / "settings.json").read_text()


def test_a_damaged_settings_file_does_not_stop_the_app(make_window, tmp_path):
    (tmp_path / "config").mkdir()
    for text in ('{"level": "many", "split": 99, "custom": [], "theme": ["pink"], "check": 3, '
                 '"window": [1, null], "recent": 5}', '{"split": 2, "le', "[1, 2]", ""):
        (tmp_path / "config" / "settings.json").write_text(text)
        window = make_window()
        assert window.theme == "system" and window.coptions.split.currentIndex() == 0
        window.close()


def contrast(one, two):
    def light(name):
        parts = (v / 12.92 if v <= 0.03928 else ((v + 0.055) / 1.055) ** 2.4
                 for v in app.QColor(name).getRgbF()[:3])
        return sum(v * share for v, share in zip(parts, (0.2126, 0.7152, 0.0722)))
    dark, bright = sorted((light(one), light(two)))
    return (bright + 0.05) / (dark + 0.05)


@pytest.mark.parametrize("theme", ["dark", "light"])
def test_every_text_can_be_read(theme):
    c = app.THEMES[theme]
    pairs = [(ink, ground) for ink in ("text", "soft", "muted", "ok", "warn", "bad", "accent")
             for ground in ("bg", "side", "card", "raised")] + [("on_primary", "primary"),
                                                                ("on_primary", "primary_hover"),
                                                                ("text", "selected"), ("text", "hover")]
    assert not [(ink, ground, round(contrast(c[ink], c[ground]), 2)) for ink, ground in pairs
                if contrast(c[ink], c[ground]) < 4.5]


@pytest.mark.parametrize("theme", ["dark", "light"])
def test_boxes_and_parts_can_be_told_from_what_is_behind_them(theme):
    c = app.THEMES[theme]
    assert not [(name, round(contrast(c[name], c["card"]), 2)) for name in ("edge", "part", "fill")
                if contrast(c[name], c["card"]) < 3]


def test_the_theme_can_be_changed_while_the_window_is_open(window):
    window.resize(900, 640)
    for theme in ("light", "dark"):
        window.set_theme(theme)
        assert window.grab().toImage().pixelColor(600, 8).name() == app.THEMES[theme]["bg"]


@not_windows            # no file can have such a name there
def test_names_are_never_read_as_formatting(window, lab):
    name = "<b>bold</b> &amp; <img src=x>".replace("/", "_")
    load(window, lab.archive(SIX, f"{name}.7z", "-v4k"))
    extract(window)
    labels = window.findChildren(app.QLabel)
    assert any(name in w.text() for w in labels)
    assert not [w.text() for w in labels if w.textFormat() != app.Qt.TextFormat.PlainText]


def test_long_names_do_not_make_a_page_wider_than_the_window(window, lab):
    long = ("a very long name " * (4 if os.name == "nt" else 9)).strip()      # Windows: 260 letters with all folders
    load(window, lab.archive({f"{long}.txt": noise(9000)}, "data.7z", "-v4k", folder=long))
    window.set_mode("create")
    window.add_sources([str(lab.root / long / "data.7z.001"), str(lab.root / long)])
    window.to_options()
    room = window.minimumWidth() - window.side.width()
    pages = [p for stack in (window.extract_stack, window.create_stack)
             for p in (stack.widget(i) for i in range(stack.count()))]
    assert not [(type(p).__name__, p.minimumSizeHint().width()) for p in pages
                if p.minimumSizeHint().width() > room]
    for area in window.findChildren(app.QScrollArea):
        assert area.widget().minimumSizeHint().width() <= room


def test_every_control_has_a_name_for_screen_readers(window, lab):
    folder = lab.archive(SIX, "one.7z", "-v4k")
    (folder / "one.7z.003").unlink()
    load(window, lab.archive(SIX, "two.7z", "-v4k"))
    window.set_mode("create")
    window.add_sources([str(folder)])
    window.to_options()
    controls = (window.findChildren(QAbstractButton) + window.findChildren(app.QLineEdit)
                + window.findChildren(app.QComboBox) + window.findChildren(app.Strip))
    assert len(controls) > 25
    assert not [(type(w).__name__, w.objectName()) for w in controls
                if not (w.accessibleName() or getattr(w, "text", str)())
                and not isinstance(w.parent(), (app.QSpinBox, app.QScrollArea))]


def test_no_stray_window_flashes_up(window, lab, qapp):
    class Watch(app.QObject):
        seen = []

        def eventFilter(self, w, e):
            if e.type() == app.QEvent.Type.Show and isinstance(w, app.QWidget) and w.isWindow():
                self.seen.append(type(w).__name__)
            return False
    watch = Watch()
    qapp.installEventFilter(watch)
    lab.archive(SIX, "one.7z", "-v4k", "-ppw")
    folder = lab.archive(SIX, "two.7z", "-v4k")
    (folder / "two.7z.003").unlink()
    load(window, folder)
    window.check.password.setText("pw")
    extract(window)
    window.set_mode("create")
    window.add_sources([str(folder)])
    window.to_options()
    app.FilePicker(window.archives[0], window)
    qapp.removeEventFilter(watch)
    assert watch.seen == []


def test_no_text_is_cut_off_in_the_smallest_window(window, lab):
    lab.archive(SIX, "one.7z", "-v4k", "-ppw")
    lab.source({"mine.txt": "x"}, "parts/two")
    folder = lab.archive(SIX, "two.7z", "-v4k")
    (folder / "two.7z.003").unlink()
    window.resize(window.minimumSize())
    window.show()
    cut = []

    def look(page):
        app.QApplication.processEvents()
        for w in window.findChildren(QAbstractButton) + window.findChildren(app.QLabel):
            wraps = isinstance(w, app.Elided) or isinstance(w, app.QLabel) and w.wordWrap()
            if w.isVisible() and w.text() and not wraps and w.width() < w.sizeHint().width():
                cut.append((page, w.text(), w.width(), w.sizeHint().width()))
            if w.isVisible() and isinstance(w, app.QLabel) and w.wordWrap() and (
                    w.height() < w.heightForWidth(w.width())):
                cut.append((page, w.text(), "too low"))
    look("choose")
    load(window, folder)
    look("check")
    window.check.password.setText("pw")
    extract(window)
    look("done")
    window.set_mode("create")
    look("create")
    window.add_sources([str(folder)])
    window.to_options()
    window.coptions.split.setCurrentIndex(window.coptions.split.count() - 1)
    window.coptions.pw.setText("pw")
    window.coptions.pw2.setText("pw")
    look("options")
    window.start_pack()
    until(lambda: window.create_stack.currentIndex() == 3)
    look("made")
    assert cut == []


# ---------------------------------------------------------------- keyboard
def test_enter_in_the_file_search_does_not_close_the_list(qapp, lab):
    picker = app.FilePicker(lab.find(lab.archive(WEEKS, "course.7z", "-v4k"))[0])
    picker.show()
    picker.search.setText("lesson 2")
    QTest.keyClick(picker.search, ENTER)
    assert picker.isVisible()                    # to close it now would take every file
    picker.close()


def test_enter_presses_the_button_that_has_the_focus(window, lab):
    window.set_mode("create")
    window.add_sources([str(lab.source({"a.txt": "1"}))])
    QTest.keyClick(window.cchoose.next, ENTER)
    assert window.create_stack.currentIndex() == 1


def test_enter_in_the_name_does_not_start_before_a_password_is_typed(window, lab):
    window.set_mode("create")
    window.add_sources([str(lab.source({"a.txt": "1"}))])
    window.to_options()
    QTest.keyClick(window.coptions.name, ENTER)
    assert window.create_stack.currentIndex() == 1


def test_the_shortcuts_work(window, lab, monkeypatch):
    folder = lab.archive(SIX, "one.7z", "-v4k")
    window.show()
    window.activateWindow()
    assert QTest.qWaitForWindowActive(window)
    monkeypatch.setattr(app.QFileDialog, "getExistingDirectory", lambda *_: str(folder))
    QTest.keyClick(window, app.Qt.Key.Key_O, app.Qt.KeyboardModifier.ControlModifier)
    until(lambda: window.extract_stack.currentIndex() == 1)
    before = window.archives[0]
    QTest.keyClick(window, app.Qt.Key.Key_F5)
    until(lambda: window.extract_stack.currentIndex() == 1 and window.archives[0] is not before)
    QTest.keyClick(window, app.Qt.Key.Key_Escape)
    assert window.extract_stack.currentIndex() == 0
    QTest.keyClick(window, app.Qt.Key.Key_Q, app.Qt.KeyboardModifier.ControlModifier)
    assert not window.isVisible()


# ---------------------------------------------------------------- when things go differently
def test_leaving_while_the_list_is_read_does_not_start_a_second_job(window, lab, monkeypatch):
    shown, go_on, real = [], threading.Event(), app.read_list
    monkeypatch.setattr(app.FilePicker, "exec", lambda picker: shown.append(picker.a.files))
    folder = lab.archive(WEEKS, "course.7z", "-v4k", "-pgood", "-mhe=on")
    load(window, folder)
    monkeypatch.setattr(app, "read_list", lambda *args: go_on.wait(5) and real(*args))
    window.check.password.setText("good")
    window.check.cards[0].choose.click()
    reading = window.worker.thread
    window.go_back()
    drop(window, folder)
    window.look_again()
    assert window.worker.thread is reading and window.extract_stack.currentIndex() == 1
    go_on.set()
    until(lambda: shown == [6])


def test_an_error_while_the_list_is_read_does_not_freeze_the_page(window, lab, monkeypatch):
    load(window, lab.archive(WEEKS, "course.7z", "-v4k", "-pgood", "-mhe=on"))

    def broken(*_):
        raise ValueError("unexpected")
    monkeypatch.setattr(app, "read_list", broken)
    window.check.password.setText("good")
    window.check.cards[0].choose.click()
    until(lambda: window.check.isEnabled(), seconds=3)


def test_looking_again_keeps_the_password_and_the_chosen_files(window, lab):
    lab.archive(SIX, "other.7z", "-v4k", folder="parts")
    folder = lab.archive(WEEKS, "course.7z", "-v4k", "-pgood")
    load(window, folder)
    before = window.archives
    window.check.password.setText("good")
    window.archives[0].chosen = {"Week 1/Lesson 1.1.mp4"}
    window.check.cards[1].tick.setChecked(False)
    window.look_again()
    until(lambda: window.archives is not before)
    assert window.check.password.text() == "good"
    assert window.archives[0].chosen == {"Week 1/Lesson 1.1.mp4"}
    assert [c.tick.isChecked() for c in window.check.cards] == [True, False]
    load(window, lab.archive(SIX, "one.7z", "-v4k", folder="elsewhere"))
    until(lambda: window.archives[0].base == "one.7z")
    assert window.check.password.text() == ""


def test_create_says_when_7zip_is_missing(make_window, lab, monkeypatch):
    monkeypatch.setattr(app, "find_7z", lambda: None)
    window = make_window()
    window.set_mode("create")
    window.add_sources([str(lab.source({"a.txt": "1"}))])
    window.to_options()
    window.start_pack()
    assert "7-Zip" in window.coptions.hint.text() and window.create_stack.currentIndex() == 1
    window.load(str(lab.root))
    assert "7-Zip" in window.choose.note.text()


@needs_rights
def test_a_folder_that_cannot_be_read_does_not_block_the_page(window, lab):
    folder = lab.archive(SIX, "one.7z", "-v4k")
    (folder / "one").mkdir(mode=0)
    load(window, folder)
    assert window.check.existing_row.isVisibleTo(window)


@needs_rights
def test_a_folder_that_cannot_be_written_to_is_said_before_starting(window, lab):
    folder = lab.archive(SIX, "one.7z", "-v4k")
    folder.chmod(0o555)
    load(window, folder)
    assert "write" in window.check.room.text() and not window.check.go.isEnabled()
    assert window.check.test.isEnabled()                    # looking for errors writes nothing
    window.set_out(str(lab.root))
    assert window.check.go.isEnabled()
    window.set_mode("create")
    window.add_sources([str(folder / "one.7z.001")])
    window.to_options()
    assert "write" in window.coptions.hint.text() and not window.coptions.go.isEnabled()
    window.set_pack_out(str(lab.root))
    assert window.coptions.go.isEnabled()
    folder.chmod(0o755)


def test_a_relative_folder_is_remembered_by_its_full_path(window, lab, monkeypatch):
    folder = lab.archive(SIX, "one.7z", "-v4k")
    monkeypatch.chdir(folder.parent)
    load(window, folder.name)
    assert window.recent() == [str(folder)]


def test_select_none_works_out_the_page_only_once(window, lab, monkeypatch):
    for n in range(4):
        lab.archive({"a.txt": "1"}, f"{n}.7z")
    load(window, lab.root / "parts")
    counted, real = [], app.space
    monkeypatch.setattr(app, "space", lambda needs: counted.append(needs) or real(needs))
    window.check.all_none.click()
    assert window.check.picked() == [] and len(counted) == 1


def test_stopping_too_late_is_still_a_success(qapp, lab):
    page, found = app.DonePage(), lab.find(lab.archive(SIX, "one.7z", "-v4k"))
    lab.extract(found)
    page.show_result(found, True, False)
    assert page.headline.text() == "1 archive extracted"


def test_a_stopped_test_does_not_talk_about_saved_files(qapp, lab):
    page, found = app.DonePage(), lab.find(lab.archive(SIX, "one.7z", "-v4k"))
    found[0].result = "fail"
    page.show_result(found, True, True)
    assert page.headline.text() == "Stopped" and "kept" not in page.summary.text()


def test_after_damage_to_a_single_file_no_parts_are_promised(window, lab):
    file = lab.archive(SIX, "one.7z") / "one.7z"
    data = bytearray(file.read_bytes())
    data[5000] ^= 255
    file.write_bytes(data)
    load(window, file)
    extract(window)
    assert "partly" in window.done.summary.text() and "named below" not in window.done.summary.text()
    assert "again" in window.done.summary.text()


def test_stopping_stays_on_the_screen(qapp, monkeypatch):
    page = app.ProgressPage()
    page.begin("Extracting", "x", [app.Part("x", 1)], 100)
    monkeypatch.setattr(page.clock, "at", lambda *_: "5 MB/s")
    page.step(10, 0.1)
    assert page.pace.text() == "5 MB/s"
    page.stopping()
    page.step(11, 0.1)
    assert page.pace.text() == "Stopping"


# ---------------------------------------------------------------- creating, more
def test_thousands_of_files_can_be_added_without_waiting(window, lab):
    src = lab.source({f"{i}.txt": "x" for i in range(3000)})
    window.set_mode("create")
    start = time.monotonic()
    window.add_sources([str(p) for p in src.iterdir()])
    until(lambda: window.total(), seconds=60)
    assert time.monotonic() - start < 3
    assert window.total()[:2] == (3000, 3000) and "3,000 files" in window.cchoose.count.text()
    window.remove_source(window.sources[0])
    until(lambda: window.total() and window.total()[0] == 2999)


def test_the_suggested_name_follows_what_is_packed(window, lab):
    one, two = (str(lab.source({"a.txt": "1"}, name)) for name in ("First", "Second"))
    window.set_mode("create")
    window.add_sources([one])
    window.to_options()
    window.go_back()
    window.remove_source(one)
    window.add_sources([two])
    window.to_options()
    assert window.coptions.name.text() == "Second"
    window.coptions.name.setText("Mine")                    # but a name that was typed stays
    window.go_back()
    window.remove_source(two)
    window.add_sources([one])
    window.to_options()
    assert window.coptions.name.text() == "Mine"


def test_a_folder_picked_on_a_later_page_is_shown(window, lab, monkeypatch):
    one, two = (str(lab.source({"a.txt": "1"}, name)) for name in ("First", "Second"))
    monkeypatch.setattr(app.QFileDialog, "getExistingDirectory", lambda *_: two)
    window.set_mode("create")
    window.add_sources([one])
    window.to_options()
    window.pick_any_folder()
    assert window.create_stack.currentIndex() == 0 and window.sources == [one, two]
    window.goto(3)                                          # after a finished job: a new one
    window.pick_any_folder()
    assert window.create_stack.currentIndex() == 0 and window.sources == [two]


def test_a_new_archive_that_was_moved_at_once_is_still_reported(qapp, lab):
    res = lab.pack([lab.source({"a.bin": noise(5000)})], lab.root / "x.7z", part_size=2048)
    for part in res.parts:
        part.unlink()
    page = app.CreateDonePage()
    page.show_result(res, False)
    assert page.headline.text() == "The archive is ready"


# ---------------------------------------------------------------- the window itself
def test_the_window_fits_on_the_screen(make_window, qapp, tmp_path):
    (tmp_path / "config").mkdir()
    (tmp_path / "config" / "settings.json").write_text('{"window": [7000, 7000]}')
    window, room = make_window(), qapp.primaryScreen().availableGeometry()
    assert window.height() <= room.height()
    assert window.width() <= max(room.width(), window.minimumWidth())
    assert window.minimumHeight() <= 540                    # laptops with big letters


def test_an_unexpected_error_is_shown_once(qapp, monkeypatch):
    shown = []
    monkeypatch.setattr(app, "tell", shown.append)
    for _ in range(3):
        try:
            {}["what"]
        except KeyError:
            app.unexpected(*sys.exc_info())
    qapp.processEvents()                                    # it waits until nothing is being drawn
    assert len(shown) == 1 and "KeyError" in shown[0]


def test_the_small_drop_area_is_centred(window, lab, qapp):
    window.show()
    window.set_mode("create")
    window.add_sources([str(lab.source({"a.txt": "1"}))])
    qapp.processEvents()
    zone = window.cchoose.drop
    left = zone.folder_btn.mapTo(zone, zone.folder_btn.rect().topLeft()).x()
    right = zone.width() - zone.file_btn.mapTo(zone, zone.file_btn.rect().topRight()).x()
    assert abs(left - right) < 12


@pytest.mark.parametrize("how, answer", [("yes", True), ("cancel", False), ("escape", False),
                                         ("enter", False)])
def test_a_question_is_only_yes_when_that_button_is_clicked(qapp, how, answer):
    def act():
        box = next(w for w in qapp.topLevelWidgets() if isinstance(w, app.QDialog) and w.isVisible())
        buttons = {b.text(): b for b in box.findChildren(app.Button)}
        assert set(buttons) == {"Cancel", "Replace"}
        if how in ("yes", "cancel"):
            buttons["Replace" if how == "yes" else "Cancel"].click()
        else:
            QTest.keyClick(box.focusWidget() or box, app.Qt.Key.Key_Escape if how == "escape" else ENTER)
    app.QTimer.singleShot(50, act)
    assert app.confirm(None, "Replace <b>x</b>?", "It is deleted.", "Replace") is answer


# ---------------------------------------------------------------- about
def test_about_says_what_is_in_the_app(window, monkeypatch):
    opened = []
    monkeypatch.setattr(app, "open_path", lambda what: opened.append(str(what)))
    monkeypatch.setattr(app.QDialog, "exec", lambda box: [b.click() for b in box.findChildren(app.QPushButton)
                                                         if b.objectName() == "link"] and seen.append(box))
    seen = []
    window.about_btn.click()
    words = " ".join(w.text() for w in seen[0].findChildren(app.QLabel))
    assert f"Version {app.VERSION}" in words and "7\u2011Zip" in words and "LGPL" in words and "MIT" in words
    assert [o.startswith("https://github.com/atanucsejgec/split-7z-studio") for o in opened] == [True, True, False]
    assert {"7-zip-license.txt", "lgpl-2.1.txt"} <= set(os.listdir(opened[2]))


def test_both_apps_have_the_same_version():
    gradle = (Path(app.__file__).parent / "android/app/build.gradle.kts").read_text(encoding="utf-8")
    assert f'versionName = "{app.VERSION}"' in gradle


@not_windows        # there it would open a message box and wait for a click
@pytest.mark.parametrize("fault, told, not_told", [
    ("ModuleNotFoundError(\"No module named 'PySide6'\")", "pip install", "apt install"),
    ("ImportError('libEGL.so.1: cannot open shared object file')", "libEGL.so.1", "pip install")])
def test_if_qt_does_not_start_the_real_reason_is_told(fault, told, not_told, tmp_path):
    (tmp_path / "PySide6.py").write_text(f"raise {fault}")
    env = {k: v for k, v in os.environ.items() if k not in ("DISPLAY", "WAYLAND_DISPLAY")}
    p = subprocess.run([sys.executable, app.__file__], env={**env, "PYTHONPATH": str(tmp_path)},
                       capture_output=True, text=True, timeout=30)
    assert p.returncode == 1 and told in p.stderr and not_told not in p.stderr


def test_the_check_after_a_build_opens_the_window_and_runs_7zip(capsys, monkeypatch, window):
    monkeypatch.setattr(app, "make_app", lambda _: None)
    monkeypatch.setattr(app.sys, "argv", ["app", "--which-7z"])
    with pytest.raises(SystemExit) as good:
        app.main()
    monkeypatch.setattr(app, "find_7z", lambda: None)
    with pytest.raises(SystemExit) as bad:
        app.main()
    assert (good.value.code, bad.value.code) == (0, 1) and app.VERSION in capsys.readouterr().out


def test_only_one_ring_shows_where_the_keyboard_is(window):
    window.show()
    window.activateWindow()
    until(window.isActiveWindow)
    seen = []
    for _ in range(8):
        QTest.keyClick(window.focusWidget() or window, app.Qt.Key.Key_Tab)
        if isinstance(w := window.focusWidget(), app.Button):
            picture = w.grab().toImage()
            x = picture.width() - 9     # right of the text, inside of the ring
            seen.append(w.text())
            assert len({picture.pixel(x, y) for y in range(5, picture.height() - 5)}) == 1, w.text()
    assert {"Create", "Choose folder", "About"} <= set(seen)


def test_buttons_have_the_same_letters_as_everything_else(qapp):
    def sizes():
        return [qapp.font(kind).pointSizeF() for kind in ("QPushButton", "QLabel")]
    before = qapp.font()
    try:
        qapp.setFont(app.QFont("Serif", 30))
        qapp.setFont(app.QFont("Serif", 7), "QPushButton")      # as the theme of some systems does
        app.one_font(qapp)
        assert sizes() == [30, 30]
        qapp.setFont(app.QFont("Serif", 7))
        app.one_font(qapp)
        assert sizes() == [11, 11]
    finally:
        qapp.setFont(before)


def test_the_first_dialog_opens_where_archives_are(make_window, monkeypatch, tmp_path):
    asked = []
    monkeypatch.setattr(app.QFileDialog, "getExistingDirectory", lambda *a: asked.append(a[2]) or "")
    monkeypatch.setattr(app.QFileDialog, "getOpenFileName", lambda *a: asked.append(a[2]) or ("", ""))
    downloads, opened = tmp_path / "Downloads", tmp_path / "Videos" / "Course"
    downloads.mkdir()
    opened.mkdir(parents=True)
    monkeypatch.setattr(app.QStandardPaths, "writableLocation", lambda _: str(downloads))
    first = make_window()
    first.pick_folder()
    first.pick_file()                       # from here on Qt opens them where the user went last
    first.keep_recent([str(opened)], good=True)
    make_window().pick_file()
    assert asked == [str(downloads), "", str(opened.parent)]


def focused(window):
    window.show()
    window.activateWindow()
    until(window.isActiveWindow)


def test_the_password_can_be_typed_at_once_and_enter_starts(window, lab):
    focused(window)
    load(window, lab.archive(SIX, "locked.7z", "-psunny"))
    QTest.keyClicks(window.focusWidget(), "wrong")
    QTest.keyClick(window.focusWidget(), ENTER)
    until(lambda: window.extract_stack.currentIndex() == 3)
    window.done.retry.click()
    until(lambda: window.extract_stack.currentIndex() == 1)
    QTest.keyClicks(window.focusWidget(), "sunny")          # takes the place of the wrong one
    QTest.keyClick(window.focusWidget(), ENTER)
    until(lambda: window.extract_stack.currentIndex() == 3)
    assert window.archives[0].result == "ok"


def test_enter_starts_if_no_password_is_needed(window, lab):
    focused(window)
    load(window, lab.archive(SIX, "open.7z"))
    QTest.keyClick(window.focusWidget(), ENTER)
    until(lambda: window.extract_stack.currentIndex() == 3)
    assert window.archives[0].result == "ok"


def test_the_keyboard_stays_on_create_when_a_search_ends(window, lab):
    focused(window)
    window.load(str(lab.archive(SIX, "open.7z")))
    window.set_mode("create")
    window.add_sources([str(lab.source({"a.txt": "1"}))])
    window.to_options()
    window.coptions.name.setFocus()
    until(lambda: window.extract_stack.currentIndex() == 1)
    assert window.coptions.name.hasFocus()


def test_the_facts_of_an_archive_come_in_two_groups(window, lab):
    folder = lab.archive({"a.bin": noise(3 * 1024)}, "split.7z", "-v2k")
    lab.archive({"b.bin": noise(1024), "c.bin": noise(1024)}, "whole.7z")
    load(window, folder)
    facts = {c.a.name: c.meta.text() for c in window.check.cards}
    assert facts["split"].startswith("1 file, 3.0 KB unpacked · 2 parts, 3.")
    assert facts["whole"].startswith("2 files, 2.0 KB unpacked · 2.") and facts["whole"].endswith("KB packed")


def test_cards_line_up_with_the_buttons_and_keep_away_from_a_scroll_bar(window, lab):
    def edges(w):
        return [w.mapTo(window, p).x() for p in (w.rect().topLeft(), w.rect().topRight())]

    folder = lab.archive({"a.bin": noise(100)}, "0.7z")
    window.show()
    load(window, folder)
    app.QApplication.processEvents()
    assert edges(window.check.cards[0])[1] == edges(window.check.go)[1]
    for i in range(1, 12):
        lab.archive({"a.bin": noise(100)}, f"{i}.7z")
    load(window, folder)
    until(lambda: len(window.check.cards) == 12)
    app.QApplication.processEvents()
    area = next(a for a in window.check.findChildren(app.QScrollArea) if a.isAncestorOf(window.check.cards[0]))
    assert area.verticalScrollBar().isVisible()
    assert edges(area.verticalScrollBar())[0] - edges(window.check.cards[0])[1] > 4
