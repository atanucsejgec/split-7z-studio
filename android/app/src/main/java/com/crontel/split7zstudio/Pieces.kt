package com.crontel.split7zstudio

/** What can be wrong with a part, from "nothing" to the worst. */
enum class State { THERE, DOUBTFUL, DAMAGED, SHORT, MISSING }

/** A part as the strip draws it. [there]: how much of it is there, 0 to 1. */
class Piece(val name: String, val size: Long, val state: State = State.THERE, val there: Float = 1f, val number: String = "")

/** A piece and its place in the strip. */
class Box(val piece: Piece, val x: Float, val width: Float)

/** [unsure]: any of the [damaged] parts can be a good one. */
fun pieces(a: Archive, damaged: Collection<String> = emptyList(), unsure: Boolean = false): List<Piece> = a.parts.map { p ->
    val state = when {
        p.missing -> State.MISSING
        p.short -> State.SHORT
        p.name in damaged -> if (unsure) State.DOUBTFUL else State.DAMAGED
        else -> State.THERE
    }
    Piece(p.name, p.size, state, if (p.missing || p.short) p.there.toFloat() / p.size else 1f, if (a.split) p.number else "")
}

/** Neighbours are drawn as one when there are too many to draw. The worst of them counts. */
fun joined(pieces: List<Piece>, most: Int): List<Piece> {
    val each = (pieces.size + maxOf(most, 1) - 1) / maxOf(most, 1)
    if (each <= 1) return pieces
    return pieces.chunked(each) { some ->
        val size = some.sumOf { it.size }
        if (some.size == 1) some[0] else Piece("${some[0].name} to ${some.last().number}", size, some.maxOf { it.state },
            (some.sumOf { it.size * it.there.toDouble() } / maxOf(size, 1)).toFloat(), "${some[0].number}\u2013${some.last().number}")
    }
}

/** The places of the pieces, to scale. [least]: the smallest width that can still be seen. */
fun boxes(pieces: List<Piece>, width: Float, least: Float, gap: Float): List<Box> {
    val all = joined(pieces, ((width + gap) / (least + gap)).toInt())
    val total = maxOf(all.sumOf { it.size }, 1).toDouble()
    val room = maxOf(width - gap * (all.size - 1), 0f)
    val tiny = all.map { it.size * room < least * total }
    val rest = maxOf(room - least * tiny.count { it }, 0f)
    val big = maxOf(all.filterIndexed { i, _ -> !tiny[i] }.sumOf { it.size }, 1).toDouble()
    var x = 0f
    return all.mapIndexed { i, piece ->
        val w = if (tiny[i]) minOf(least, room) else (piece.size / big * rest).toFloat()
        Box(piece, x, w).also { x += w + gap }
    }
}
