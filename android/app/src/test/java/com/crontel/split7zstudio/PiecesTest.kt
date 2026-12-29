package com.crontel.split7zstudio

import org.junit.Assert.*
import org.junit.Test
import java.io.InputStream

class PiecesTest {
    private fun source(size: Long) = object : Source {
        override val name = "part"; override val size = size
        override fun open(at: Long): InputStream = error("not read"); override fun delete() = false
    }
    private fun archive(vararg there: Long?, size: Long = 100) =
        Archive("data.7z", there.mapIndexed { i, n -> Part("data.7z.%03d".format(i + 1), size, n?.let(::source)) })

    @Test fun everyPartWithItsState() {
        val p = pieces(archive(100, 40, null, 100), listOf("data.7z.004"))
        assertEquals(listOf(State.THERE, State.SHORT, State.MISSING, State.DAMAGED), p.map { it.state })
        assertEquals(listOf(1f, 0.4f, 0f, 1f), p.map { it.there }); assertEquals(".002", p[1].number)
        assertEquals("", pieces(Archive("a.7z", listOf(Part("a.7z", 5, source(5))))).single().number)
    }

    @Test fun neighboursAreJoinedWhenThereAreTooMany() {
        val p = pieces(archive(*Array(10) { if (it == 3) null else 100L }))
        assertEquals(10, joined(p, 10).size)
        val few = joined(p, 4)
        assertEquals(listOf(".001\u2013.003", ".004\u2013.006", ".007\u2013.009", ".010"), few.map { it.number })
        assertEquals(listOf(State.THERE, State.MISSING, State.THERE, State.THERE), few.map { it.state })
        assertEquals(300L, few[1].size); assertEquals(2 / 3f, few[1].there, 0.001f); assertEquals("data.7z.004 to .006", few[1].name)
        assertEquals(1, joined(p, 0).size)
    }

    @Test fun theBoxesAreToScaleButNeverTooSmall() {
        val p = listOf(Piece("a", 1000), Piece("b", 1000), Piece("c", 1))
        val b = boxes(p, 206f, least = 5f, gap = 3f)
        assertEquals(listOf(0f, 100.5f, 201f), b.map { it.x }); assertEquals(listOf(97.5f, 97.5f, 5f), b.map { it.width })
        assertEquals(206f, b.last().let { it.x + it.width }, 0.01f)
    }

    @Test fun nothingToDrawIsNoProblem() {
        assertEquals(0, boxes(emptyList(), 100f, 5f, 3f).size); assertEquals(1, boxes(listOf(Piece("a", 0)), 100f, 5f, 3f).size)
        assertTrue(boxes(List(5000) { Piece("$it", 10) }, 100f, 5f, 3f).all { it.x + it.width <= 100.1f })
        assertEquals(0, boxes(listOf(Piece("a", 10)), 0f, 5f, 3f).count { it.width < 0 })
    }
}
