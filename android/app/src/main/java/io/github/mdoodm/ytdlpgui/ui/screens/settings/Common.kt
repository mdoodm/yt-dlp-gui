package io.github.mdoodm.ytdlpgui.ui.screens.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.InternalComposeApi
import androidx.compose.runtime.currentComposer
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mdoodm.ytdlpgui.ui.Feedback
import io.github.mdoodm.ytdlpgui.ui.IconKey
import io.github.mdoodm.ytdlpgui.ui.LocalFeedback
import io.github.mdoodm.ytdlpgui.ui.SettingsRow
import io.github.mdoodm.ytdlpgui.ui.Space

/*
 * Small pieces shared by History, Settings and the Settings sub-screens.
 */

/**
 * Snackbar feedback through [LocalFeedback] when the shell provides it. [LocalFeedback] has no default (reading it
 * outside ProvideFeedback throws), so this falls back to a Toast, and Undo degrades to a plain message.
 */
internal class Notifier(private val feedback: Feedback?, private val ctx: Context) {
    fun message(text: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        if (feedback != null) feedback.message(text, actionLabel, onAction = onAction)
        else Toast.makeText(ctx, text, if (actionLabel != null) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    fun undo(text: String, onUndo: () -> Unit) {
        if (feedback != null) feedback.undo(text, onUndo = onUndo) else Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show()
    }
}

@OptIn(InternalComposeApi::class)
@Composable
internal fun rememberNotifier(): Notifier {
    val composer = currentComposer
    // consume() only reads the provider map; when nothing is provided it throws from the default factory before
    // touching the slot table, so catching it here is safe.
    val feedback = runCatching { composer.consume(LocalFeedback) }.getOrNull()
    val ctx = LocalContext.current
    return remember(feedback, ctx) { Notifier(feedback, ctx) }
}

/** True at large font scales (150 % and up): rows stack their trailing value or button below the label. */
@Composable
internal fun largeFont(): Boolean = LocalDensity.current.fontScale >= 1.5f

/**
 * List padding from the shell's [padding], plus the horizontal cut-out and navigation-bar insets in landscape,
 * plus [margin] on each side.
 */
@Composable
internal fun listPadding(padding: PaddingValues, margin: Dp = Space.Screen, bottomExtra: Dp = Space.L): PaddingValues {
    val ld = LocalLayoutDirection.current
    val side = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    return PaddingValues(
        start = maxOf(padding.calculateStartPadding(ld), side.calculateStartPadding(ld)) + margin,
        end = maxOf(padding.calculateEndPadding(ld), side.calculateEndPadding(ld)) + margin,
        top = padding.calculateTopPadding(),
        bottom = padding.calculateBottomPadding() + bottomExtra,
    )
}

/** A row that opens something. At large font sizes the value moves under the label instead of squeezing it. */
@Composable
internal fun NavRow(headline: String, value: String?, onClick: () -> Unit, supporting: String? = null) {
    if (largeFont()) SettingsRow(headline, supporting = listOfNotNull(value, supporting).joinToString("\n").ifEmpty { null }, onClick = onClick)
    else SettingsRow(headline, supporting = supporting, value = value, onClick = onClick)
}

/**
 * A settings row with a button (Update now, Check now). Side by side normally; stacked at large font sizes so the
 * label is never truncated. Padding matches ListItem.
 */
@Composable
internal fun ActionRow(headline: String, action: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val text: @Composable ColumnScope.() -> Unit = {
        Text(headline, style = MaterialTheme.typography.bodyLarge)
        content()
    }
    val mod = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Space.L, vertical = Space.S)
    if (largeFont()) {
        Column(mod, verticalArrangement = Arrangement.spacedBy(Space.XS)) { text(); action() }
    } else {
        Row(mod, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.M)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp), content = text)
            action()
        }
    }
}

/** Sub-screen title with a back button (the system back gesture does the same). */
@Composable
internal fun SubScreenHeader(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = Space.S), verticalAlignment = Alignment.CenterVertically) {
        IconKey(Icons.AutoMirrored.Filled.ArrowBack, "Back to settings", onBack)
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = Space.XS).semantics { heading() })
    }
}

/** Horizontal padding that lines a kit control without its own padding (SwitchRow, chips) up with ListItem text. */
internal val RowInset = Modifier.padding(horizontal = Space.L)
