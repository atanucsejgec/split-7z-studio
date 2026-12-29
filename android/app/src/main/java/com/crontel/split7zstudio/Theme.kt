package com.crontel.split7zstudio

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Plain greys and one blue, the same as on the desktop. The parts of an archive carry the colour.
 * The main button uses the "inverse" roles: dark on a light screen, light on a dark one.
 */

/** Colours that Material has no role for. */
class Extra(val ok: Color, val muted: Color, val part: Color, val fill: Color, val onFill: Color)

private val Dark = darkColorScheme(
    primary = Color(0xFF79ADF2), onPrimary = Color(0xFF0B1F38), primaryContainer = Color(0xFF1F2C40), onPrimaryContainer = Color(0xFFCFE1FA),
    inversePrimary = Color(0xFF2461BD),
    secondary = Color(0xFFB1B1B7), onSecondary = Color(0xFF1B1B1D), secondaryContainer = Color(0xFF1F2C40), onSecondaryContainer = Color(0xFFCFE1FA),
    tertiary = Color(0xFFE2AB45), onTertiary = Color(0xFF261A04), tertiaryContainer = Color(0xFF35290F), onTertiaryContainer = Color(0xFFF3D9A4),
    error = Color(0xFFF47F82), onError = Color(0xFF2D0A0C), errorContainer = Color(0xFF3F1C1E), onErrorContainer = Color(0xFFFACBCC),
    background = Color(0xFF141415), onBackground = Color(0xFFEDEDED), surface = Color(0xFF141415), onSurface = Color(0xFFEDEDED),
    surfaceVariant = Color(0xFF262629), onSurfaceVariant = Color(0xFFB1B1B7), surfaceTint = Color(0xFF79ADF2),
    inverseSurface = Color(0xFFEDEDED), inverseOnSurface = Color(0xFF161618), outline = Color(0xFF707078), outlineVariant = Color(0xFF2B2B2F),
    scrim = Color(0xFF000000), surfaceBright = Color(0xFF303034), surfaceDim = Color(0xFF0F0F10), surfaceContainerLowest = Color(0xFF0F0F10),
    surfaceContainerLow = Color(0xFF1B1B1D), surfaceContainer = Color(0xFF202022), surfaceContainerHigh = Color(0xFF262629), surfaceContainerHighest = Color(0xFF303034),
    primaryFixed = Color(0xFFCFE1FA), primaryFixedDim = Color(0xFF79ADF2), onPrimaryFixed = Color(0xFF0B1F38), onPrimaryFixedVariant = Color(0xFF2461BD),
    secondaryFixed = Color(0xFFE1E1E5), secondaryFixedDim = Color(0xFFB1B1B7), onSecondaryFixed = Color(0xFF1B1B1D), onSecondaryFixedVariant = Color(0xFF4C4C52),
    tertiaryFixed = Color(0xFFF3D9A4), tertiaryFixedDim = Color(0xFFE2AB45), onTertiaryFixed = Color(0xFF261A04), onTertiaryFixedVariant = Color(0xFF855600),
)
private val DarkExtra = Extra(ok = Color(0xFF4CC38A), muted = Color(0xFF97979E), part = Color(0xFF6F6F77), fill = Color(0xFF4E87D9), onFill = Color(0xFFFFFFFF))

private val Light = lightColorScheme(
    primary = Color(0xFF2461BD), onPrimary = Color(0xFFFFFFFF), primaryContainer = Color(0xFFE4EDFB), onPrimaryContainer = Color(0xFF123A75),
    inversePrimary = Color(0xFF79ADF2),
    secondary = Color(0xFF4C4C52), onSecondary = Color(0xFFFFFFFF), secondaryContainer = Color(0xFFE4EDFB), onSecondaryContainer = Color(0xFF123A75),
    tertiary = Color(0xFF855600), onTertiary = Color(0xFFFFFFFF), tertiaryContainer = Color(0xFFFBEFD6), onTertiaryContainer = Color(0xFF4F3300),
    error = Color(0xFFBB262B), onError = Color(0xFFFFFFFF), errorContainer = Color(0xFFFCE6E7), onErrorContainer = Color(0xFF71141A),
    background = Color(0xFFFAFAFA), onBackground = Color(0xFF18181A), surface = Color(0xFFFAFAFA), onSurface = Color(0xFF18181A),
    surfaceVariant = Color(0xFFF0F0F2), onSurfaceVariant = Color(0xFF4C4C52), surfaceTint = Color(0xFF2461BD),
    inverseSurface = Color(0xFF1D1D20), inverseOnSurface = Color(0xFFFFFFFF), outline = Color(0xFF8C8C94), outlineVariant = Color(0xFFE1E1E5),
    scrim = Color(0xFF000000), surfaceBright = Color(0xFFFFFFFF), surfaceDim = Color(0xFFE5E5E9), surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF), surfaceContainer = Color(0xFFF4F4F6), surfaceContainerHigh = Color(0xFFF0F0F2), surfaceContainerHighest = Color(0xFFE5E5E9),
    primaryFixed = Color(0xFFE4EDFB), primaryFixedDim = Color(0xFF79ADF2), onPrimaryFixed = Color(0xFF0B1F38), onPrimaryFixedVariant = Color(0xFF2461BD),
    secondaryFixed = Color(0xFFE1E1E5), secondaryFixedDim = Color(0xFFB1B1B7), onSecondaryFixed = Color(0xFF1B1B1D), onSecondaryFixedVariant = Color(0xFF4C4C52),
    tertiaryFixed = Color(0xFFFBEFD6), tertiaryFixedDim = Color(0xFFE2AB45), onTertiaryFixed = Color(0xFF261A04), onTertiaryFixedVariant = Color(0xFF855600),
)
private val LightExtra = Extra(ok = Color(0xFF17703D), muted = Color(0xFF65656C), part = Color(0xFF8A8A92), fill = Color(0xFF3F7AD0), onFill = Color(0xFFFFFFFF))

private val LocalExtra = staticCompositionLocalOf { LightExtra }

private fun TextStyle.at(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    copy(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = 0.sp)

private val Type = Typography().run {
    copy(
        displaySmall = displaySmall.at(44, 52, FontWeight.Medium).copy(fontFeatureSettings = "tnum"),
        headlineSmall = headlineSmall.at(24, 32, FontWeight.Medium), titleLarge = titleLarge.at(20, 28, FontWeight.Medium),
        titleMedium = titleMedium.at(17, 24, FontWeight.Medium), titleSmall = titleSmall.at(15, 20, FontWeight.Medium),
        bodyLarge = bodyLarge.at(16, 24), bodyMedium = bodyMedium.at(15, 22), bodySmall = bodySmall.at(13, 18),
        labelLarge = labelLarge.at(15, 20, FontWeight.Medium), labelMedium = labelMedium.at(13, 18, FontWeight.Medium), labelSmall = labelSmall.at(12, 16),
    )
}

private val Corners = Shapes(extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp), extraLarge = RoundedCornerShape(24.dp))

@Composable
fun StudioTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalExtra provides if (dark) DarkExtra else LightExtra) {
        MaterialTheme(if (dark) Dark else Light, typography = Type, shapes = Corners, content = content)
    }

val ColorScheme.extra: Extra
    @Composable get() = LocalExtra.current
