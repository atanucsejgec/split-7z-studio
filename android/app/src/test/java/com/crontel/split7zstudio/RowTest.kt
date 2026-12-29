package com.crontel.split7zstudio

import org.junit.Assert.*
import org.junit.Test
import java.io.InputStream

/** What stays when the same archive is looked at again. */
class RowTest {
    private fun source(size: Long) = object : Source {
        override val name = "part"; override val size = size
        override fun open(at: Long): InputStream = error("not read"); override fun delete() = false
    }
    private fun archive(files: List<String> = listOf("a", "b", "c"), there: List<Long?> = listOf(100L, 100L), hidden: Boolean = false, problem: String = "") =
        Archive("data.7z", there.mapIndexed { i, n -> Part("data.7z.%03d".format(i + 1), 100, n?.let(::source)) }, "7z",
            entries = files.map { Entry(it, 10) }, locked = hidden, hidden = hidden, problem = problem)
    private fun again(old: Row, new: Archive = archive(), test: Boolean = false) = Row(new).also { it.keep(old, test) }
    private fun ended(result: Result) = Row(archive()).also { it.outcome = Outcome(result) }

    @Test fun whatIsDoneIsNotDoneAgain() {
        val first = again(ended(Result.OK))
        assertFalse(first.on)
        assertFalse(again(first).on)            // nor the time after that
        assertTrue(again(ended(Result.PARTIAL)).on); assertTrue(again(ended(Result.FAIL)).on)
    }

    @Test fun aTestIsNoExtraction() = assertTrue(again(ended(Result.OK), test = true).on)

    @Test fun whatTheUserUntickedStaysOff() {
        val old = Row(archive()).also { it.on = false }
        assertFalse(again(old).on); assertFalse(again(old, test = true).on)
    }

    @Test fun anArchiveThatCanBeOpenedNowIsTicked() {
        val old = Row(archive(emptyList(), problem = "The first part is missing"))
        assertFalse(old.on); assertTrue(again(old).on)
        assertFalse(again(Row(archive()), archive(emptyList(), problem = "The first part is missing")).on)
    }

    @Test fun theChosenFilesStayChosen() {
        val old = Row(archive(there = listOf(100, null))).also { it.chosen = setOf("b") }
        assertEquals(setOf("b"), again(old).chosen)                                 // also when the missing part is there now
        assertNull(again(old, archive(listOf("x", "b"))).chosen)                    // another archive with the same name
        assertNull(again(Row(archive())).chosen)
    }

    @Test fun aListThatNeededThePasswordIsNotForgotten() {
        val old = Row(archive(hidden = true)).also { it.chosen = setOf("b") }
        val new = again(old, archive(emptyList(), hidden = true))
        assertEquals(setOf("b"), new.chosen); assertEquals(listOf("a", "b", "c"), new.archive.entries.map { it.path })
        val other = again(old, archive(emptyList(), there = listOf(100, 100, 100), hidden = true))
        assertNull(other.chosen); assertEquals(0, other.archive.files)
    }
}
