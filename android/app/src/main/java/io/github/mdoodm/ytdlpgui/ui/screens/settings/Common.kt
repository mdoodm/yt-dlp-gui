package io.github.mdoodm.ytdlpgui.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import io.github.mdoodm.ytdlpgui.ui.Bars
import io.github.mdoodm.ytdlpgui.ui.IconKey
import io.github.mdoodm.ytdlpgui.ui.SettingsRow
import io.github.mdoodm.ytdlpgui.ui.Space

/*
 * Small pieces shared by the Queue, History, Settings and the Settings sub-screens.
 */

/** True at large font scales (150 % and up): rows stack their trailing value or button below the label. */
@Composable
internal fun largeFont(): Boolean = LocalDensity.current.fontScale >= 1.5f

/**
 * Content padding for a tab's list: the shell's [padding] plus [margin] on each side, [topExtra] above and
 * [bottomExtra] below. The shell's tab pane already keeps the content clear of side bars and cut-outs.
 */
@Composable
internal fun listPadding(padding: PaddingValues, margin: Dp = Space.Screen, topExtra: Dp = 0.dp, bottomExtra: Dp = Space.L): PaddingValues {
    val ld = LocalLayoutDirection.current
    return PaddingValues(
        start = padding.calculateStartPadding(ld) + margin,
        end = padding.calculateEndPadding(ld) + margin,
        top = padding.calculateTopPadding() + topExtra,
        bottom = padding.calculateBottomPadding() + bottomExtra,
    )
}

/**
 * The scrolling list of the Settings top level and of every sub-screen. Unlike the other tabs, the list starts
 * below the app bar (padded, not content-padded) and clips to its bounds, so no row is ever drawn behind the app bar
 * or the status bar, whatever the font scale, the collapsing app bar's state or the overscroll stretch. The top is at
 * least the status bar and cut-out inset even if the bar above reports less.
 */
@Composable
internal fun SettingsList(padding: PaddingValues, state: LazyListState = rememberLazyListState(), content: LazyListScope.() -> Unit) {
    val top = max(padding.calculateTopPadding(), Bars.only(WindowInsetsSides.Top).asPaddingValues().calculateTopPadding())
    LazyColumn(
        Modifier.fillMaxSize().padding(top = top).clipToBounds(), state = state,
        contentPadding = listPadding(PaddingValues(bottom = padding.calculateBottomPadding()), margin = 0.dp),
        content = content,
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
