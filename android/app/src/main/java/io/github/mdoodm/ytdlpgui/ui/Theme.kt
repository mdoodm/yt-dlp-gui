package io.github.mdoodm.ytdlpgui.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.mdoodm.ytdlpgui.R

/** True black with one lead colour. Colour carries meaning: Blue = action/running, Green = done, Yellow = waiting/stopped, Red = failed. */
object Term {
    val Black = Color(0xFF000000)
    val Panel = Color(0xFF0E1218)
    val PanelHigh = Color(0xFF151A22)
    val Rule = Color(0xFF222A36)
    val Dim = Color(0xFF8A96A8)
    val Blue = Color(0xFF6EA8FF)
    val Green = Color(0xFF5FD68D)
    val Yellow = Color(0xFFF2C94C)
    val Red = Color(0xFFFF6B6B)
    val White = Color(0xFFE8EDF3)
}

/** IBM Plex Mono for measured values: percentages, speed, ETA, versions. */
val DataMono = FontFamily(Font(R.font.plex_mono_regular, FontWeight.Normal), Font(R.font.plex_mono_medium, FontWeight.Medium))

private val Colors = darkColorScheme(
    primary = Term.Blue, onPrimary = Color(0xFF001A40),
    primaryContainer = Color(0xFF16305A), onPrimaryContainer = Color(0xFFD7E5FF),
    secondaryContainer = Color(0xFF16305A), onSecondaryContainer = Color(0xFFD7E5FF),
    error = Term.Red, background = Term.Black, onBackground = Term.White,
    surface = Term.Black, onSurface = Term.White, surfaceVariant = Term.PanelHigh, onSurfaceVariant = Term.Dim,
    surfaceTint = Color.Transparent, surfaceContainer = Term.Panel, surfaceContainerHigh = Term.PanelHigh,
    outline = Color(0xFF3A4556), outlineVariant = Term.Rule,
)

private val Base = Typography()
private val Type = Base.copy(
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.Medium),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.Medium),
    titleSmall = Base.titleSmall.copy(fontWeight = FontWeight.Medium),
)

private val Corners = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(18.dp), extraLarge = RoundedCornerShape(26.dp),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Colors, typography = Type, shapes = Corners, content = content)
