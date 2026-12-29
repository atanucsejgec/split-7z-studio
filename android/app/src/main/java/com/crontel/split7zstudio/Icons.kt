package com.crontel.split7zstudio

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Line drawings on a grid of 24, the same ones as on the desktop. An icon takes the colour of the text next to it. */
object Icons {
    val back = icon("M19 12H5 M11 6l-6 6l6 6", mirrored = true)
    val right = icon("M9.5 6.5L15 12l-5.5 5.5", mirrored = true)
    val folder = icon("M3 7a2 2 0 0 1 2-2h4l2.5 3H19a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z")
    val file = icon("M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z M14 3v5h5")
    val lock = icon("M6 11h12a1 1 0 0 1 1 1v7a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1v-7a1 1 0 0 1 1-1z M8 11V8a4 4 0 0 1 8 0v3")
    val check = icon("M5 12.5l4.5 4.5L19 7.5")
    val alert = icon("M12 4.5L21 19.5H3z M12 10.5v4 M12 17v.01")
    val cross = icon("M6.5 6.5l11 11 M17.5 6.5l-11 11")
    val plus = icon("M12 5.5v13 M5.5 12h13")
    val again = icon("M19.5 12a7.5 7.5 0 1 1-2.2-5.3 M19.5 4v4h-4")
    val copy = icon("M10 8.5h8a1.5 1.5 0 0 1 1.5 1.5v9a1.5 1.5 0 0 1-1.5 1.5h-8a1.5 1.5 0 0 1-1.5-1.5v-9a1.5 1.5 0 0 1 1.5-1.5z M5 15.5v-10a2 2 0 0 1 2-2h8")
    val search = icon("M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 1 0 0-13z M15.5 15.5L20 20")
    val info = icon("M12 3.5a8.5 8.5 0 1 0 0 17a8.5 8.5 0 1 0 0-17z M12 11.5v4.5 M12 8v.01")
    private const val EYE = "M2.5 12s3.5-6.5 9.5-6.5s9.5 6.5 9.5 6.5s-3.5 6.5-9.5 6.5s-9.5-6.5-9.5-6.5z M12 9.2a2.8 2.8 0 1 0 0 5.6a2.8 2.8 0 1 0 0-5.6z"
    val show = icon(EYE)
    val hide = icon("$EYE M4 4l16 16")

    private fun icon(path: String, mirrored: Boolean = false): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f, autoMirror = mirrored)
            .addPath(PathParser().parsePathString(path).toNodes(), stroke = SolidColor(Color.Black), strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
            .build()
}
