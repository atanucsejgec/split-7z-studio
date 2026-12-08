package com.crontel.split7zstudio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Colour tokens, matching the desktop app. */
object C {
    val bg = Color(0xFF0D1117)
    val panel = Color(0xFF161B22)
    val panel2 = Color(0xFF1C2230)
    val line = Color(0xFF2A3140)
    val text = Color(0xFFE6EDF3)
    val dim = Color(0xFF9DA7B3)
    val faint = Color(0xFF6E7A88)
    val accentFrom = Color(0xFF06B6D4)
    val accentTo = Color(0xFF8B5CF6)
    val ok = Color(0xFF3FB950)
    val warn = Color(0xFFD29922)
    val bad = Color(0xFFF85149)
}

val AccentBrush = Brush.horizontalGradient(listOf(C.accentFrom, C.accentTo))

@Composable
fun StudioTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = C.accentFrom,
        secondary = C.accentTo,
        background = C.bg,
        surface = C.panel,
        onBackground = C.text,
        onSurface = C.text,
        error = C.bad,
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Big gradient-dot brand header, like the desktop. */
@Composable
fun Brand(subtitle: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(AccentBrush),
            contentAlignment = Alignment.Center
        ) { Text("7z", color = Color.White, fontWeight = FontWeight.Black, fontSize = 16.sp) }
        Spacer(Modifier.width(12.dp))
        Column {
            Text("Split 7z Studio", color = C.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = C.dim, fontSize = 13.sp)
        }
    }
}

/** A numbered step rail (1 Choose · 2 Check · 3 Work · 4 Done). */
@Composable
fun StepRail(steps: List<String>, active: Int, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        steps.forEachIndexed { i, label ->
            val on = i <= active
            Box(
                Modifier.size(22.dp).clip(RoundedCornerShape(11.dp))
                    .background(if (on) AccentBrush else Brush.horizontalGradient(listOf(C.line, C.line))),
                contentAlignment = Alignment.Center
            ) { Text("${i + 1}", color = if (on) Color.White else C.faint, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(6.dp))
            Text(label, color = if (i == active) C.text else C.faint, fontSize = 12.sp,
                fontWeight = if (i == active) FontWeight.SemiBold else FontWeight.Normal)
            if (i < steps.lastIndex) {
                Spacer(Modifier.width(10.dp))
                Box(Modifier.width(18.dp).height(2.dp).background(C.line)); Spacer(Modifier.width(10.dp))
            }
        }
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.panel)
            .padding(16.dp), content = content
    )
}

@Composable
fun GradientButton(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val brush = if (enabled) AccentBrush else Brush.horizontalGradient(listOf(C.line, C.line))
    Box(
        modifier.clip(RoundedCornerShape(10.dp)).background(brush)
            .then(if (enabled) Modifier.clickableNoRipple(onClick) else Modifier)
            .padding(horizontal = 22.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, color = if (enabled) Color.White else C.faint, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun GhostButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(10.dp)).background(C.panel2).clickableNoRipple(onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, color = C.text, fontWeight = FontWeight.Medium) }
}

fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.clickable(
        indication = null,
        interactionSource = MutableInteractionSource(),
        onClick = onClick)

fun humanSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB"); var v = bytes.toDouble(); var i = -1
    do { v /= 1024; i++ } while (v >= 1024 && i < units.lastIndex)
    return String.format("%.1f %s", v, units[i])
}
