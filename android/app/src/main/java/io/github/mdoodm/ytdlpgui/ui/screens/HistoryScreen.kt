package io.github.mdoodm.ytdlpgui.ui.screens

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mdoodm.ytdlpgui.Choice
import io.github.mdoodm.ytdlpgui.Downloads
import io.github.mdoodm.ytdlpgui.History
import io.github.mdoodm.ytdlpgui.HistoryEntry
import io.github.mdoodm.ytdlpgui.MediaKind
import io.github.mdoodm.ytdlpgui.fmtSize
import io.github.mdoodm.ytdlpgui.ui.Actions
import io.github.mdoodm.ytdlpgui.ui.DataMono
import io.github.mdoodm.ytdlpgui.ui.Note
import io.github.mdoodm.ytdlpgui.ui.Panel
import io.github.mdoodm.ytdlpgui.ui.SectionRule
import io.github.mdoodm.ytdlpgui.ui.Term
import io.github.mdoodm.ytdlpgui.ui.TextKey
import io.github.mdoodm.ytdlpgui.ui.Thumb
import io.github.mdoodm.ytdlpgui.ui.openFile
import io.github.mdoodm.ytdlpgui.ui.shareFile
import java.text.DateFormat
import java.util.Date

/** The History tab. [onPlay] plays an entry; [onBack] returns to the Queue (after "Download again"). */
@Composable
internal fun HistoryScreen(padding: PaddingValues, onPlay: (HistoryEntry) -> Unit, onBack: () -> Unit) {
    val entries by History.entries.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionRule(if (entries.isEmpty()) "Finished downloads" else if (entries.size == 1) "1 download" else "${entries.size} downloads") {
                if (entries.isNotEmpty()) TextKey("Clear history", { confirm = true }, color = Term.Dim)
            }
            if (entries.isEmpty()) Note("Finished downloads show up here. Removing one from the list keeps the file.", Modifier.padding(horizontal = 4.dp))
        }
        items(entries, key = { it.id }) { HistoryRow(it, onPlay, onBack) }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false }, containerColor = Term.PanelHigh,
        title = { Text("Clear history?") },
        text = { Text("The list is emptied. Your downloaded files stay in Downloads.") },
        confirmButton = { TextKey("Clear", { History.clear(); confirm = false }, color = Term.Red) },
        dismissButton = { TextKey("Cancel", { confirm = false }, color = Term.Dim) },
    )
}

private val dateFormat = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)

@Composable
private fun HistoryRow(e: HistoryEntry, onPlay: (HistoryEntry) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val choice = Choice.decode(e.choice)
    val playable = MediaKind.playable(e.name)
    val play = { onPlay(e) }
    Panel {
        Row(Modifier.then(if (playable) Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Play", role = Role.Button, onClick = play) else Modifier),
            verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Thumb(e.thumb)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(e.title ?: e.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Text(dateFormat.format(Date(e.finishedAt)) + "  ·  " + fmtSize(e.size), color = Term.Dim,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = DataMono), maxLines = 1)
                Note("${e.location}/${e.name}", color = Term.Dim)
            }
        }
        Actions(Modifier.padding(top = 6.dp)) {
            if (playable) TextKey("Play", play)
            TextKey("Open", { openFile(ctx, e.uri) })
            TextKey("Share", { shareFile(ctx, e.uri, e.title) })
            TextKey("Download again", {
                val added = Downloads.add(e.url, choice ?: Downloads.prefs.defaultChoice) > 0
                Toast.makeText(ctx, if (added) "Added to the queue" else "Already in the queue", Toast.LENGTH_SHORT).show()
                onBack()
            })
            TextKey("Remove", { History.remove(e.id) }, color = Term.Dim)
        }
    }
}
