package io.github.mdoodm.ytdlpgui.ui.screens

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mdoodm.ytdlpgui.ALL_CHOICES
import io.github.mdoodm.ytdlpgui.AudioFormat
import io.github.mdoodm.ytdlpgui.Choice
import io.github.mdoodm.ytdlpgui.DownloadService
import io.github.mdoodm.ytdlpgui.Downloads
import io.github.mdoodm.ytdlpgui.Item
import io.github.mdoodm.ytdlpgui.Quality
import io.github.mdoodm.ytdlpgui.State
import io.github.mdoodm.ytdlpgui.ui.Actions
import io.github.mdoodm.ytdlpgui.ui.DataMono
import io.github.mdoodm.ytdlpgui.ui.KeyButton
import io.github.mdoodm.ytdlpgui.ui.Note
import io.github.mdoodm.ytdlpgui.ui.OptionChip
import io.github.mdoodm.ytdlpgui.ui.OutlineKey
import io.github.mdoodm.ytdlpgui.ui.Panel
import io.github.mdoodm.ytdlpgui.ui.SectionRule
import io.github.mdoodm.ytdlpgui.ui.Tag
import io.github.mdoodm.ytdlpgui.ui.Term
import io.github.mdoodm.ytdlpgui.ui.TextKey
import io.github.mdoodm.ytdlpgui.ui.Thumb
import io.github.mdoodm.ytdlpgui.ui.openFile

/**
 * The Queue tab. [onPlay] plays a finished download and [onOpenCookies] goes to Settings > Cookies;
 * the shell wires both, and nothing on this screen calls them yet.
 */
@Composable
internal fun DownloadsScreen(
    padding: PaddingValues,
    shared: MutableState<String?>,
    @Suppress("UNUSED_PARAMETER") onPlay: (Item) -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenCookies: () -> Unit,
) {
    val ctx = LocalContext.current
    val items by Downloads.items.collectAsState()
    var text by rememberSaveable { mutableStateOf("") }
    // Quality for the links added next; starts at the default from Settings whenever this screen is opened.
    var choice by remember { mutableStateOf(Downloads.prefs.defaultChoice) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun go(raw: String) {
        if (Build.VERSION.SDK_INT >= 33 && !DownloadService.canNotify(ctx)) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        if (Downloads.add(raw, choice) == 0) Toast.makeText(ctx, "No new links found", Toast.LENGTH_SHORT).show() else text = ""
    }
    LaunchedEffect(shared.value) { shared.value?.let { go(it); shared.value = null } }

    val active = items.count { it.state == State.QUEUED || it.state == State.RUNNING }
    val done = items.count { it.state == State.DONE }
    val retryable = items.count { it.state == State.FAILED || it.state == State.STOPPED }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Panel {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4,
                    placeholder = { Text("Paste links, or share them to this app", color = Term.Dim) },
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Term.Blue, unfocusedBorderColor = Term.Rule),
                )
                Spacer(Modifier.height(10.dp))
                ChoicePicker(choice) { choice = it }
                Spacer(Modifier.height(12.dp))
                Actions {
                    KeyButton("Download", { go(text) }, enabled = text.isNotBlank())
                    OutlineKey("Paste", {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                        if (clip.isNotBlank()) text = (text + "\n" + clip).trim()
                    })
                }
            }
        }
        item {
            SectionRule(if (items.isEmpty()) "Queue" else "$active to go, $done done")
            if (retryable > 0 || active > 0 || done > 0) Actions {
                if (retryable > 0) TextKey("Retry all", { Downloads.retryAll() })
                if (active > 0) TextKey("Stop all", { Downloads.stopAll() }, color = Term.Dim)
                if (done > 0) TextKey("Clear finished", { Downloads.clearFinished() }, color = Term.Dim)
            }
        }
        if (items.isEmpty()) item { Note("Nothing queued. Paste a link above, or share one from your browser.", Modifier.padding(horizontal = 4.dp)) }
        items(items.asReversed(), key = { it.id }) { QueueRow(it) }
    }
}

/** Quality chips, plus audio format chips when "Audio only" is picked. */
@Composable
internal fun ChoicePicker(choice: Choice, onChange: (Choice) -> Unit) {
    Actions {
        Quality.entries.forEach { q -> OptionChip(q.label, choice.quality == q, { onChange(choice.copy(quality = q)) }) }
    }
    if (choice.quality == Quality.AUDIO) {
        Text("Audio format", color = Term.Dim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        Actions(Modifier.padding(top = 4.dp)) {
            AudioFormat.entries.forEach { a -> OptionChip(a.label, choice.audio == a, { onChange(choice.copy(audio = a)) }) }
        }
    }
}

@Composable
private fun QueueRow(item: Item) {
    val ctx = LocalContext.current
    val accent = when (item.state) { State.RUNNING -> Term.Blue; State.DONE -> Term.Green; State.FAILED -> Term.Red; State.STOPPED -> Term.Yellow; State.QUEUED -> Term.Rule }
    var menu by remember { mutableStateOf(false) }
    Panel(accent = accent) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Thumb(item.thumb)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(item.title ?: item.url, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                when (item.state) {
                    State.RUNNING -> Text(item.status, color = Term.White, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = DataMono), maxLines = 2)
                    State.DONE -> Tag(if (item.files > 1) "Done, ${item.files} files" else "Done", Term.Green)
                    State.FAILED -> Text(item.status, color = Term.Red, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    State.STOPPED -> Tag("Stopped", Term.Yellow)
                    State.QUEUED -> Text(item.status, color = Term.Dim, style = MaterialTheme.typography.bodySmall)
                }
                Actions {
                    Tag(item.choice.label, Term.Dim)
                    if (item.seen && item.state != State.DONE) Tag("Downloaded before", Term.Yellow)
                }
            }
        }
        if (item.state == State.RUNNING || item.state == State.DONE) {
            LinearProgressIndicator(progress = { item.progress }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(4.dp).clip(RoundedCornerShape(50)),
                color = accent, trackColor = Term.Rule, gapSize = 0.dp, drawStopIndicator = {})
        }
        Actions(Modifier.padding(top = 6.dp)) {
            when (item.state) {
                State.QUEUED, State.RUNNING -> TextKey("Stop", { Downloads.stop(item.id) }, color = Term.Dim)
                State.FAILED, State.STOPPED -> TextKey("Retry", { Downloads.retry(item.id) })
                State.DONE -> item.savedUri?.let { u -> TextKey("Open", { openFile(ctx, u) }) }
            }
            if (item.state == State.QUEUED || item.state == State.FAILED || item.state == State.STOPPED) Box {
                TextKey("Quality", { menu = true })
                DropdownMenu(menu, { menu = false }, containerColor = Term.PanelHigh) {
                    ALL_CHOICES.forEach { c ->
                        DropdownMenuItem(text = { Text(c.label, color = if (c == item.choice) Term.Blue else Term.White) },
                            onClick = { Downloads.setChoice(item.id, c); menu = false })
                    }
                }
            }
            TextKey("Remove", { Downloads.remove(item.id) }, color = Term.Dim)
        }
    }
}
