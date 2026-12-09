package io.github.mdoodm.ytdlpgui.ui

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

val KeyShape = RoundedCornerShape(12.dp)
private val PanelShape = RoundedCornerShape(16.dp)

@Composable
fun SectionRule(title: String, modifier: Modifier = Modifier, trailing: (@Composable RowScope.() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Term.Dim, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).semantics { heading() })
        trailing?.invoke(this)
    }
}

/** Raised rounded surface; [accent] adds a slim left edge that encodes meaning. */
@Composable
fun Panel(modifier: Modifier = Modifier, accent: Color = Term.Rule, content: @Composable ColumnScope.() -> Unit) {
    val tinted = accent != Term.Rule
    Column(
        modifier.fillMaxWidth().clip(PanelShape).background(Term.Panel)
            .then(if (tinted) Modifier.drawBehind { drawRect(accent, size = Size(4.dp.toPx(), size.height)) } else Modifier)
            .border(BorderStroke(1.dp, if (tinted) accent.copy(alpha = 0.35f) else Term.Rule), PanelShape)
            .padding(start = if (tinted) 20.dp else 16.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
        content = content,
    )
}

@Composable
fun Tag(text: String, color: Color = Term.Blue) {
    Text(text, color = color, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 2.dp))
}

@Composable
fun Note(text: String, modifier: Modifier = Modifier, color: Color = Term.Dim) =
    Text(text, color = color, style = MaterialTheme.typography.bodySmall, modifier = modifier)

private val KeyPad = PaddingValues(horizontal = 18.dp, vertical = 10.dp)

@Composable
fun KeyButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Term.Blue) =
    Button(onClick, modifier, enabled = enabled, shape = KeyShape, contentPadding = KeyPad,
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Term.Black, disabledContainerColor = Term.PanelHigh, disabledContentColor = Term.Dim)
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }

@Composable
fun OutlineKey(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Term.Blue) =
    OutlinedButton(onClick, modifier, shape = KeyShape, contentPadding = KeyPad, border = BorderStroke(1.dp, color.copy(alpha = 0.5f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = color)) { Text(text, style = MaterialTheme.typography.labelLarge) }

@Composable
fun TextKey(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Term.Blue) =
    TextButton(onClick, modifier, shape = KeyShape, colors = ButtonDefaults.textButtonColors(contentColor = color)) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }

/** Row of buttons or chips that wraps instead of squeezing. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Actions(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, note: String? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(KeyShape).toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (note != null) Note(note)
        }
        Switch(checked, onCheckedChange = null)
    }
}
