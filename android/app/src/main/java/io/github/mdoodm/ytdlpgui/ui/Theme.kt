package io.github.mdoodm.ytdlpgui.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mdoodm.ytdlpgui.R

/**
 * Colour tokens. Dark only, on purpose: the app plays video, so true black is functional (OLED, a letterbox that
 * disappears, a player that blends with the UI).
 *
 * Six core tokens, three status colours, two derived values. WCAG 2.x contrast, checked by `ContrastTest`:
 *
 * | Token   | Hex     | Ground | Raised | Raised2 | Use |
 * | ------- | ------- | ------ | ------ | ------- | --- |
 * | Ink     | #E8EDF3 | 17.84  | 15.68  | 13.91   | primary text and icons |
 * | Ink2    | #A3AEBF |  9.36  |  8.23  |  7.30   | secondary text, metadata, neutral text buttons |
 * | Signal  | #6EA8FF |  8.71  |  7.65  |  6.79   | the one primary action, selection, running download |
 * | Done    | #5FD68D | 11.49  | 10.10  |  8.96   | status only: saved |
 * | Hold    | #F2C94C | 13.23  | 11.63  | 10.32   | status only: stopped or waiting on you |
 * | Fail    | #FF6B6B |  7.57  |  6.65  |  5.90   | status only: failed (and destructive text buttons) |
 * | Line    | #64708A |  4.23  |  3.71  |  3.30   | component boundaries (3:1 needed): outline, chips, fields, cards |
 *
 * Also: Ground on Signal (filled button) 8.71; Ink on the selected fill [SelectedFill] 9.31; Signal border vs
 * Raised 7.65. [Rule] (1.30 on Raised) is for purely decorative dividers and must never be the only edge of a
 * control. No surface role is brighter than Raised2, so Line passes 3:1 on every surface in the scheme.
 */
object Palette {
    /** App background, video letterbox, player. */
    val Ground = Color(0xFF000000)
    /** Cards, nav bar, sheets, mini-player. Edges come from [Line], not from this fill (1.14 vs Ground). */
    val Raised = Color(0xFF10141B)
    /** Derived surface: menus, selected rows, switch tracks. */
    val Raised2 = Color(0xFF1A2029)
    /** Component boundaries, unselected chips, unfocused fields, the queued edge. */
    val Line = Color(0xFF64708A)
    /** Decorative dividers only (fails 3:1 on purpose). */
    val Rule = Color(0xFF222A36)
    val Ink = Color(0xFFE8EDF3)
    val Ink2 = Color(0xFFA3AEBF)
    val Signal = Color(0xFF6EA8FF)

    val Done = Color(0xFF5FD68D)
    val Hold = Color(0xFFF2C94C)
    val Fail = Color(0xFFFF6B6B)

    /** Signal at 28 % over Raised, flattened: selected chips and the primary container. */
    val SelectedFill = Color(0xFF2A3D5B)
    /** Fail at 20 % over Raised, flattened. */
    val FailFill = Color(0xFF40252B)
    /** Darker Signal for actions on the light inverse surface (5.37 on Ink). */
    val SignalOnInk = Color(0xFF2F5FA8)
}

/**
 * Old colour names. Each maps to its redesign token, so the screens still compile and already get the new look.
 * Remove after the screens move to [Palette], `MaterialTheme.colorScheme` and the kit. Only the members are
 * deprecated (not the object too), so each old use raises one warning instead of two.
 */
object Term {
    @Deprecated("Use Palette.Ground", ReplaceWith("Palette.Ground")) val Black = Palette.Ground
    @Deprecated("Use Palette.Raised", ReplaceWith("Palette.Raised")) val Panel = Palette.Raised
    @Deprecated("Use Palette.Raised2", ReplaceWith("Palette.Raised2")) val PanelHigh = Palette.Raised2
    /** Was #222A36 and used for borders, which failed 3:1. Every current use is a boundary or the queued edge, so it maps to Line. */
    @Deprecated("Use Palette.Line for boundaries or Palette.Rule for decorative dividers", ReplaceWith("Palette.Line")) val Rule = Palette.Line
    @Deprecated("Use Palette.Ink2", ReplaceWith("Palette.Ink2")) val Dim = Palette.Ink2
    @Deprecated("Use Palette.Signal", ReplaceWith("Palette.Signal")) val Blue = Palette.Signal
    @Deprecated("Use Palette.Done", ReplaceWith("Palette.Done")) val Green = Palette.Done
    @Deprecated("Use Palette.Hold", ReplaceWith("Palette.Hold")) val Yellow = Palette.Hold
    @Deprecated("Use Palette.Fail", ReplaceWith("Palette.Fail")) val Red = Palette.Fail
    @Deprecated("Use Palette.Ink", ReplaceWith("Palette.Ink")) val White = Palette.Ink
}

/** Spacing on a 4 dp base. */
object Space {
    val XS = 4.dp
    val S = 8.dp
    val M = 12.dp
    val L = 16.dp
    val XL = 24.dp
    val XXL = 32.dp
    /** Screen margin and row padding. */
    val Screen = 16.dp
    /** Gap between cards in a list. */
    val CardGap = 8.dp
    /** Gap between groups of settings or sections. */
    val GroupGap = 24.dp
    /** Minimum touch target. */
    val Touch = 48.dp
}

/** Corner tokens: Small 8 (thumbnails, tags), Medium 12 (buttons, chips, fields, menus), Large 20 (cards, sheets), pill. */
object Corners {
    val Small = RoundedCornerShape(8.dp)
    val Medium = RoundedCornerShape(12.dp)
    val Large = RoundedCornerShape(20.dp)
    /** Dialogs only. */
    val ExtraLarge = RoundedCornerShape(28.dp)
    /** Badges and progress tracks. */
    val Pill = CircleShape
}

/** IBM Plex Mono. Used in exactly two kinds of place: the live readout and version strings, via [AppType]. */
val PlexMono = FontFamily(Font(R.font.plex_mono_regular, FontWeight.Normal), Font(R.font.plex_mono_medium, FontWeight.Medium))

@Deprecated("Use MaterialTheme.appType.readout or .version instead of setting the font at call sites", ReplaceWith("PlexMono"))
val DataMono = PlexMono

/** Old button shape. */
@Deprecated("Use MaterialTheme.shapes.medium (Corners.Medium)", ReplaceWith("Corners.Medium"))
val KeyShape = Corners.Medium

/** App styles outside the Material type scale. Read them with `MaterialTheme.appType`. */
@Immutable
data class AppType(
    /** The signature: the running progress line ("42%  2.1 MB/s  1:23 left"). Plex Mono Medium 14/20, tabular. */
    val readout: TextStyle,
    /** Version strings (yt-dlp and app). Plex Mono 14/20. */
    val version: TextStyle,
    /** Sizes, dates, counts: body face with tabular figures, 12/16. */
    val meta: TextStyle,
    /** Body text with tabular figures, for numbers in chips and fields. */
    val tabular: TextStyle,
)

private val Base = Typography()

private val Type = Base.copy(
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.Medium),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.Medium, fontSize = 22.sp, lineHeight = 28.sp),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 24.sp),
    titleSmall = Base.titleSmall.copy(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = Base.bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = Base.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = Base.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = Base.labelLarge.copy(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = Base.labelMedium.copy(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    // Nothing below 12 sp.
    labelSmall = Base.labelSmall.copy(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
)

private val Extra = AppType(
    readout = TextStyle(fontFamily = PlexMono, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp, fontFeatureSettings = "tnum"),
    version = TextStyle(fontFamily = PlexMono, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    meta = Type.labelMedium.copy(fontWeight = FontWeight.Normal, fontFeatureSettings = "tnum"),
    tabular = Type.bodyMedium.copy(fontFeatureSettings = "tnum"),
)

val LocalAppType = staticCompositionLocalOf { Extra }

/** `MaterialTheme.appType.readout` and friends. */
@Suppress("UnusedReceiverParameter")
val MaterialTheme.appType: AppType
    @Composable @ReadOnlyComposable get() = LocalAppType.current

/** Every Material 3 role set explicitly, so no baseline purple-grey leaks into switches, menus, sheets or dialogs. */
private val Colors = darkColorScheme(
    primary = Palette.Signal, onPrimary = Palette.Ground,
    primaryContainer = Palette.SelectedFill, onPrimaryContainer = Palette.Ink,
    inversePrimary = Palette.SignalOnInk,
    secondary = Palette.Ink2, onSecondary = Palette.Ground,
    // Selected state (filter chips, nav indicator) reads as Signal.
    secondaryContainer = Palette.SelectedFill, onSecondaryContainer = Palette.Ink,
    tertiary = Palette.Ink2, onTertiary = Palette.Ground,
    tertiaryContainer = Palette.Raised2, onTertiaryContainer = Palette.Ink,
    background = Palette.Ground, onBackground = Palette.Ink,
    surface = Palette.Ground, onSurface = Palette.Ink,
    surfaceVariant = Palette.Raised2, onSurfaceVariant = Palette.Ink2,
    surfaceTint = Color.Transparent,
    inverseSurface = Palette.Ink, inverseOnSurface = Palette.Raised,
    error = Palette.Fail, onError = Palette.Ground,
    errorContainer = Palette.FailFill, onErrorContainer = Palette.Ink,
    outline = Palette.Line, outlineVariant = Palette.Rule,
    scrim = Palette.Ground,
    surfaceDim = Palette.Ground, surfaceBright = Palette.Raised2,
    surfaceContainerLowest = Palette.Ground, surfaceContainerLow = Palette.Raised,
    surfaceContainer = Palette.Raised, surfaceContainerHigh = Palette.Raised2, surfaceContainerHighest = Palette.Raised2,
)

private val Shape = Shapes(
    extraSmall = Corners.Small, small = Corners.Small,
    medium = Corners.Medium, large = Corners.Large, extraLarge = Corners.ExtraLarge,
)

@Composable
fun AppTheme(content: @Composable () -> Unit) = CompositionLocalProvider(LocalAppType provides Extra) {
    MaterialTheme(colorScheme = Colors, typography = Type, shapes = Shape, content = content)
}
