package com.crontel.split7zstudio

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Every part of an archive, drawn to scale: there, missing, cut short or damaged. It is the
 * progress bar too. The numbers under it are the ones on the files.
 */
@Composable
fun Strip(pieces: List<Piece>, modifier: Modifier = Modifier, progress: Float = 0f, tall: Dp = 10.dp) {
    val scheme = MaterialTheme.colorScheme
    val extra = scheme.extra
    val done by animateFloatAsState(progress, tween(300), label = "progress")
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
    val under = if (pieces.size > 1) 4.dp + with(LocalDensity.current) { style.lineHeight.toDp() } else 0.dp
    val words = describe(pieces)
    Canvas(modifier.fillMaxWidth().height(tall + under).semantics { contentDescription = words }) {
        val high = tall.toPx()
        val all = boxes(pieces, size.width, 5.dp.toPx(), 3.dp.toPx())
        var reached = done * all.sumOf { it.piece.size.toDouble() }
        for (box in all) {
            val part = box.piece
            val r = minOf((if (tall < 20.dp) 3.dp else 5.dp).toPx(), box.width / 2)
            val shape = Path().apply { addRoundRect(RoundRect(box.x, 0f, box.x + box.width, high, CornerRadius(r))) }
            when (part.state) {
                State.DAMAGED -> clipPath(shape) {
                    drawRect(scheme.error, Offset(box.x, 0f), Size(box.width, high))
                    val middle = box.x + box.width / 2          // split in two: not only the colour says it
                    drawLine(scheme.surfaceContainerLow, Offset(middle - high / 3, high), Offset(middle + high / 3, 0f), 2.dp.toPx())
                }
                State.MISSING -> Unit
                else -> clipPath(shape) {
                    val there = box.width * part.there
                    drawRect(extra.part, Offset(box.x, 0f), Size(there, high))
                    val share = (reached / maxOf(part.size, 1)).coerceIn(0.0, 1.0).toFloat()
                    drawRect(extra.fill, Offset(box.x, 0f), Size(minOf(box.width * share, there), high))
                }
            }
            if (part.state == State.MISSING || part.state == State.SHORT || part.state == State.DOUBTFUL) {
                val w = 1.5.dp.toPx()
                val edge = RoundRect(box.x + w / 2, w / 2, box.x + box.width - w / 2, high - w / 2, CornerRadius(maxOf(r - w / 2, 0f)))
                drawPath(Path().apply { addRoundRect(edge) }, if (part.state == State.DOUBTFUL) scheme.error else scheme.tertiary, style = Stroke(w))
            }
            reached -= part.size
        }
        if (pieces.size > 1 && all.isNotEmpty()) numbers(all, high + 4.dp.toPx(), measurer, style) {
            when (it) { State.THERE -> extra.muted; State.DAMAGED, State.DOUBTFUL -> scheme.error; else -> scheme.tertiary }
        }
    }
}

/** The first, the last, and every part something is wrong with, as far as there is room. */
private fun DrawScope.numbers(all: List<Box>, y: Float, measurer: TextMeasurer, style: TextStyle, colour: (State) -> Color) {
    val taken = mutableListOf<ClosedFloatingPointRange<Float>>()
    val space = 8.dp.toPx()
    for (box in all.filter { it.piece.state != State.THERE } + all.first() + all.last()) {
        val text = measurer.measure(box.piece.number, style, maxLines = 1)
        val w = text.size.width.toFloat()
        val x = when (box) {
            all.first() -> 0f
            all.last() -> size.width - w
            else -> (box.x + box.width / 2 - w / 2).coerceIn(0f, maxOf(size.width - w, 0f))
        }
        if (w > size.width || taken.any { x < it.endInclusive + space && it.start - space < x + w }) continue
        taken += x..x + w
        drawText(text, colour(box.piece.state), Offset(x, y))
    }
}

@Composable
private fun describe(pieces: List<Piece>): String {
    val res = LocalResources.current
    val wrong = pieces.filter { it.state != State.THERE }.take(20).map {
        res.getString(when (it.state) { State.MISSING -> R.string.part_missing; State.SHORT -> R.string.part_short; State.DOUBTFUL -> R.string.part_doubtful; else -> R.string.part_damaged }, it.number.ifEmpty { it.name })
    }
    return (listOf(res.getQuantityString(R.plurals.parts, pieces.size, pieces.size)) + wrong).joinToString(", ")
}

/**
 * Three parts that are one archive, like the crates in the app's icon. [apart]: 0 = closed up,
 * 1 = taken apart.
 */
@Composable
fun Crates(apart: Float, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val fill = scheme.extra.fill
    val white = scheme.extra.onFill
    val measurer = rememberTextMeasurer()
    Canvas(modifier) {
        // drawn on a grid of 124 by 174
        val u = minOf(size.width / 124, size.height / 174)
        val w = 60 * u
        val h = w / 2
        val t = 26 * u
        val step = t + 12 * u * apart
        val cx = size.width / 2
        val top = (size.height - 2 * h - t - 2 * step) / 2 + h
        val number = TextStyle(white, (14 * u / density / fontScale).sp, FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
        for (i in 2 downTo 0) {         // from the lowest up
            val y = top + i * step
            val left = Offset(cx - w, y)
            val front = Offset(cx, y + h)
            val right = Offset(cx + w, y)
            val down = Offset(0f, t)
            fun face(colour: Color, corners: List<Offset>) {
                val path = Path().apply { moveTo(corners[0].x, corners[0].y); corners.drop(1).forEach { lineTo(it.x, it.y) }; close() }
                drawPath(path, colour)
                drawPath(path, scheme.surfaceContainerLow, style = Stroke(1.5f * u, join = StrokeJoin.Round))
            }
            face(lerp(fill, white, 0.25f), listOf(left, Offset(cx, y - h), right, front))
            face(fill, listOf(left, front, front + down, left + down))
            face(lerp(fill, scheme.scrim, 0.22f), listOf(front, right, right + down, front + down))
            val text = measurer.measure(".00${i + 1}", number, maxLines = 1)
            withTransform({ transform(Matrix().apply { values[Matrix.SkewY] = 0.5f; values[Matrix.TranslateX] = left.x; values[Matrix.TranslateY] = left.y }) }) {
                drawText(text, topLeft = Offset(10 * u, (t - text.size.height) / 2))
            }
        }
    }
}
