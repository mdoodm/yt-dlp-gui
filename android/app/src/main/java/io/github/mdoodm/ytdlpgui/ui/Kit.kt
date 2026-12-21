package io.github.mdoodm.ytdlpgui.ui

import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay

/*
 * The component kit. Rules every component follows:
 * - shapes come from MaterialTheme.shapes / Corners (8, 12, 20, pill); nothing else;
 * - every control boundary is Palette.Line (3:1 or better on every surface); Rule is for decorative dividers only;
 * - touch targets are 48 dp or more (Material controls enforce it through minimumInteractiveComponentSize; custom
 *   clickable rows set heightIn(min = Space.Touch));
 * - icon-only controls take a required contentDescription;
 * - colour is never the only cue: selected chips show a check, states carry a text label.
 */

/** Section heading with optional trailing actions. A heading for TalkBack. */
@Composable
fun SectionRule(title: String, modifier: Modifier = Modifier, trailing: (@Composable RowScope.() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = Space.L, bottom = Space.S, start = Space.XS), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Palette.Ink2, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).semantics { heading() })
        trailing?.invoke(this)
    }
}

/** Sub-heading above a group of chips or a control ("Audio format", "Downloads at once"). Replaces inline dim Text. */
@Composable
fun FieldLabel(text: String, modifier: Modifier = Modifier) =
    Text(text, color = Palette.Ink2, style = MaterialTheme.typography.bodyMedium, modifier = modifier.semantics { heading() })

/** Download and other states, each with a text label and a colour. [edge] is the Panel accent. */
enum class Status(val color: Color, val edge: Color) {
    Queued(Palette.Ink2, Palette.Line),
    Running(Palette.Signal, Palette.Signal),
    Done(Palette.Done, Palette.Done),
    Hold(Palette.Hold, Palette.Hold),
    Fail(Palette.Fail, Palette.Fail),
    Neutral(Palette.Ink2, Palette.Line),
}

private val EdgeWidth = 4.dp

/**
 * Raised card (Large corners) with a Line border. A 4 dp start edge is always reserved, so content never shifts
 * when the state changes; [accent] paints it (use [Status.edge]), null leaves it empty.
 */
@Composable
fun Panel(modifier: Modifier = Modifier, accent: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = MaterialTheme.shapes.large
    Column(
        modifier.fillMaxWidth().clip(shape).background(Palette.Raised)
            .then(if (accent != null) Modifier.drawBehind { drawRect(accent, size = Size(EdgeWidth.toPx(), size.height)) } else Modifier)
            .border(BorderStroke(1.dp, Palette.Line), shape)
            .padding(start = EdgeWidth + Space.L, end = Space.L, top = 14.dp, bottom = 14.dp),
        content = content,
    )
}

/** Small label on a 16 % tint of its colour (5.3:1 or better for every token). */
@Composable
fun Tag(text: String, color: Color = Palette.Signal) {
    Text(text, color = color, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(MaterialTheme.shapes.small).background(color.copy(alpha = 0.16f)).padding(horizontal = Space.S, vertical = 2.dp))
}

/** A [Tag] for a state; use it for state only. */
@Composable
fun StatusTag(text: String, status: Status) = Tag(text, status.color)

/** Explanatory text: bodyMedium (14 sp) in Ink2. */
@Composable
fun Note(text: String, modifier: Modifier = Modifier, color: Color = Palette.Ink2) =
    Text(text, color = color, style = MaterialTheme.typography.bodyMedium, modifier = modifier)

private val KeyPad = PaddingValues(horizontal = 18.dp, vertical = 10.dp)

/** The one filled, primary action on a screen. */
@Composable
fun KeyButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Palette.Signal) =
    Button(onClick, modifier, enabled = enabled, shape = MaterialTheme.shapes.medium, contentPadding = KeyPad,
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Palette.Ground,
            disabledContainerColor = Palette.Raised2, disabledContentColor = Palette.Ink2),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }

/** Secondary bezelled action: [color] label, Line border (the old 50 % tint border was 2.81:1). */
@Composable
fun OutlineKey(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Palette.Signal, enabled: Boolean = true) =
    OutlinedButton(onClick, modifier, enabled = enabled, shape = MaterialTheme.shapes.medium, contentPadding = KeyPad, border = BorderStroke(1.dp, Palette.Line),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = color, disabledContentColor = Palette.Ink2),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }

/** What a text button means. Neutral is never used for destructive actions, and the reverse. */
enum class KeyRole(val color: Color) {
    /** Go ahead: Retry, Open, Show. */
    Primary(Palette.Signal),
    /** Secondary: Stop, Dismiss, Cancel, Hide. */
    Neutral(Palette.Ink2),
    /** Loses something: Remove, Clear, Reset. */
    Destructive(Palette.Fail),
}

/** Unbezelled text button. Put 16 dp between neighbours (`Actions(spacing = Space.L)`) or move them into an [OverflowMenu]. */
@Composable
fun TextKey(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, role: KeyRole = KeyRole.Primary, enabled: Boolean = true) =
    TextKeyImpl(text, onClick, modifier, role.color, enabled)

@Deprecated("Pass role = KeyRole.Neutral / Destructive / Primary instead of a colour",
    ReplaceWith("TextKey(text, onClick, modifier, role = KeyRole.Neutral)"))
@Composable
fun TextKey(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color) =
    TextKeyImpl(text, onClick, modifier, color, true)

@Composable
private fun TextKeyImpl(text: String, onClick: () -> Unit, modifier: Modifier, color: Color, enabled: Boolean) =
    TextButton(onClick, modifier, enabled = enabled, shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.textButtonColors(contentColor = color, disabledContentColor = Palette.Ink2)) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }

/** Icon-only button, 48 dp. [contentDescription] is required: say what it does, with context ("Remove Big Buck Bunny"). */
@Composable
fun IconKey(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier,
            tint: Color = Palette.Ink2, enabled: Boolean = true) =
    IconButton(onClick, modifier, enabled = enabled, colors = IconButtonDefaults.iconButtonColors(contentColor = tint)) {
        Icon(icon, contentDescription)
    }

/** One item in an [OverflowMenu]. */
data class MenuAction(val label: String, val onClick: () -> Unit, val destructive: Boolean = false, val enabled: Boolean = true)

/**
 * Trailing "more" button with a menu, so a row shows one primary action plus this. [contentDescription] names
 * the row ("More for Big Buck Bunny"). Destructive items are Fail coloured.
 */
@Composable
fun OverflowMenu(items: List<MenuAction>, contentDescription: String, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        IconKey(Icons.Filled.MoreVert, contentDescription, { open = true })
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium, containerColor = Palette.Raised2,
            border = BorderStroke(1.dp, Palette.Line)) {
            items.forEach { a ->
                DropdownMenuItem(
                    text = { Text(a.label, style = MaterialTheme.typography.bodyLarge) },
                    onClick = { open = false; a.onClick() }, enabled = a.enabled,
                    colors = MenuDefaults.itemColors(textColor = if (a.destructive) Palette.Fail else Palette.Ink),
                )
            }
        }
    }
}

/** Row of buttons or chips that wraps instead of squeezing. Use `spacing = Space.L` for unbezelled text buttons. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Actions(modifier: Modifier = Modifier, spacing: Dp = Space.S, content: @Composable () -> Unit) =
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(spacing), verticalArrangement = Arrangement.spacedBy(Space.S)) { content() }

/** Whole-row switch, 48 dp or taller. */
@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, note: String? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = Space.Touch).clip(MaterialTheme.shapes.medium).toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = Space.M)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (note != null) Note(note)
        }
        Switch(checked, onCheckedChange = null)
    }
}

/**
 * One option in a row of [Actions]. Selected: check icon, Signal 28 % fill and a Signal border; unselected: Line
 * border. [mono] now means tabular figures in the body face (Plex Mono is kept for the readout and versions).
 */
@Composable
fun OptionChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, mono: Boolean = false) =
    FilterChip(selected = selected, onClick = onClick, modifier = modifier, shape = MaterialTheme.shapes.medium,
        label = { Text(label, style = if (mono) MaterialTheme.appType.tabular else MaterialTheme.typography.labelLarge) },
        leadingIcon = if (selected) { { Icon(Icons.Filled.Check, null, Modifier.size(FilterChipDefaults.IconSize)) } } else null,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = Color.Transparent, labelColor = Palette.Ink2,
            selectedContainerColor = Palette.SelectedFill, selectedLabelColor = Palette.Ink, selectedLeadingIconColor = Palette.Ink,
        ),
        border = FilterChipDefaults.filterChipBorder(enabled = true, selected = selected,
            borderColor = Palette.Line, selectedBorderColor = Palette.Signal, borderWidth = 1.dp, selectedBorderWidth = 1.dp),
    )

/**
 * Single-line text setting with an optional hint and an error shown while the value is invalid. Unfocused border
 * is Line. [mono] now means tabular figures (see [OptionChip]).
 */
@Composable
fun TextSetting(
    label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier,
    hint: String? = null, error: String? = null, placeholder: String? = null, mono: Boolean = false, number: Boolean = false,
) = OutlinedTextField(
    value = value, onValueChange = onChange, modifier = modifier.fillMaxWidth(), singleLine = true,
    label = { Text(label) }, isError = error != null,
    placeholder = placeholder?.let { { Text(it, color = Palette.Ink2) } },
    supportingText = (error ?: hint)?.let { { Text(it) } },
    shape = MaterialTheme.shapes.medium,
    textStyle = if (mono) MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum") else MaterialTheme.typography.bodyLarge,
    keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text, autoCorrectEnabled = false),
    colors = fieldColors(),
)

/** Outlined field colours for fields built outside [TextSetting] (the add-link composer): Line unfocused, Signal focused. */
@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Palette.Signal, unfocusedBorderColor = Palette.Line, disabledBorderColor = Palette.Rule,
    errorBorderColor = Palette.Fail, cursorColor = Palette.Signal,
    focusedLabelColor = Palette.Signal, unfocusedLabelColor = Palette.Ink2,
    focusedSupportingTextColor = Palette.Ink2, unfocusedSupportingTextColor = Palette.Ink2,
)

/** A flat settings group: a heading and rows, no card. */
@Composable
fun SettingsGroup(title: String?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().padding(bottom = Space.S)) {
        if (title != null) SectionRule(title)
        content()
    }

/** One settings row (ListItem): label, optional explanation, trailing value and a chevron when it opens something. */
@Composable
fun SettingsRow(
    headline: String, modifier: Modifier = Modifier, supporting: String? = null, value: String? = null,
    onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
) = ListItem(
    headlineContent = { Text(headline, style = MaterialTheme.typography.bodyLarge) },
    supportingContent = supporting?.let { { Text(it, style = MaterialTheme.typography.bodyMedium) } },
    trailingContent = when {
        trailing != null -> trailing
        value != null || onClick != null -> {
            {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (value != null) Text(value, color = Palette.Ink2, style = MaterialTheme.typography.bodyMedium)
                    if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Palette.Ink2)
                }
            }
        }
        else -> null
    },
    colors = ListItemDefaults.colors(containerColor = Color.Transparent, headlineColor = Palette.Ink,
        supportingColor = Palette.Ink2, trailingIconColor = Palette.Ink2),
    modifier = modifier.fillMaxWidth().heightIn(min = Space.Touch)
        .then(if (onClick != null) Modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = onClick) else Modifier),
)

/** Centred empty state: what this place is for, and the one thing to do next. */
@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier, actionLabel: String? = null, onAction: (() -> Unit)? = null) =
    Column(modifier.fillMaxWidth().padding(horizontal = Space.XL, vertical = Space.XXL), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.S)) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        Text(body, color = Palette.Ink2, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        if (actionLabel != null && onAction != null) OutlineKey(actionLabel, onAction, Modifier.padding(top = Space.S))
    }

/** True when the system asks for no animation (Developer options or Remove animations). Re-read on every resume. */
@Composable
fun animationsOff(): Boolean {
    val ctx = LocalContext.current
    var off by remember { mutableStateOf(false) }
    LifecycleResumeEffect(ctx) {
        off = Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        onPauseOrDispose { }
    }
    return off
}

/**
 * The signature: one Plex Mono line on the running row, "▌ 42%   2.1 MB/s   1:23 left". The block cursor blinks
 * Done green while bytes flow ([live]) and goes solid Hold when stalled. It stays solid when animations are off.
 * TalkBack reads the values without the cursor.
 */
@Composable
fun Readout(percent: Int?, speed: String?, eta: String?, live: Boolean, modifier: Modifier = Modifier) {
    val still = animationsOff()
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(live, still) {
        on = true
        if (live && !still) while (true) { delay(530); on = !on }
    }
    val text = listOfNotNull(percent?.let { "$it%" }, speed, eta?.let { "$it left" }).joinToString("   ")
    Row(modifier.semantics(mergeDescendants = true) { contentDescription = text }, verticalAlignment = Alignment.CenterVertically) {
        Text("▌", style = MaterialTheme.appType.readout, color = if (live) Palette.Done.copy(alpha = if (on) 1f else 0f) else Palette.Hold,
            modifier = Modifier.padding(end = Space.S).clearAndSetSemantics { })
        Text(text, style = MaterialTheme.appType.readout, color = Palette.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clearAndSetSemantics { })
    }
}
