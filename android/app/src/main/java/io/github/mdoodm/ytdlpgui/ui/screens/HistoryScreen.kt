package io.github.mdoodm.ytdlpgui.ui.screens

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mdoodm.ytdlpgui.Choice
import io.github.mdoodm.ytdlpgui.Downloads
import io.github.mdoodm.ytdlpgui.History
import io.github.mdoodm.ytdlpgui.HistoryEntry
import io.github.mdoodm.ytdlpgui.HistoryFormat
import io.github.mdoodm.ytdlpgui.MediaKind
import io.github.mdoodm.ytdlpgui.fileExists
import io.github.mdoodm.ytdlpgui.ui.EmptyState
import io.github.mdoodm.ytdlpgui.ui.KeyRole
import io.github.mdoodm.ytdlpgui.ui.MenuAction
import io.github.mdoodm.ytdlpgui.ui.OverflowMenu
import io.github.mdoodm.ytdlpgui.ui.Palette
import io.github.mdoodm.ytdlpgui.ui.Space
import io.github.mdoodm.ytdlpgui.ui.TextKey
import io.github.mdoodm.ytdlpgui.ui.Thumb
import io.github.mdoodm.ytdlpgui.ui.appType
import io.github.mdoodm.ytdlpgui.ui.FILE_GONE
import io.github.mdoodm.ytdlpgui.ui.openFile
import io.github.mdoodm.ytdlpgui.ui.Notifier
import io.github.mdoodm.ytdlpgui.ui.screens.settings.largeFont
import io.github.mdoodm.ytdlpgui.ui.screens.settings.listPadding
import io.github.mdoodm.ytdlpgui.ui.rememberNotifier
import io.github.mdoodm.ytdlpgui.ui.shareFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The History tab: flat rows grouped by day. Tapping a row plays it ([onPlay]); the overflow and TalkBack custom
 * actions hold Open with, Share, Download again and Remove (with Undo). [onBack] goes to the Queue, offered as
 * "View" after Download again instead of jumping there.
 */
@Composable
internal fun HistoryScreen(padding: PaddingValues, onPlay: (HistoryEntry) -> Unit, onBack: () -> Unit) {
    val entries by History.entries.collectAsState()
    val notifier = rememberNotifier()
    var confirm by remember { mutableStateOf(false) }
    val now = remember(entries) { System.currentTimeMillis() }
    val groups = remember(entries, now) { HistoryFormat.groupByDay(entries, now) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(padding, margin = 0.dp)) {
        if (entries.isEmpty()) {
            item(key = "empty") {
                EmptyState("No downloads yet", "Files you download appear here, ready to play. They're saved in Downloads › yt-dlp GUI.")
            }
        } else {
            item(key = "header") {
                Row(Modifier.fillMaxWidth().padding(start = Space.L, top = Space.S), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (entries.size == 1) "1 download" else "${entries.size} downloads", color = Palette.Ink2,
                        style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).semantics { heading() })
                    OverflowMenu(listOf(MenuAction("Clear history", { confirm = true }, destructive = true)), "More history options")
                }
            }
        }
        groups.forEach { (day, list) ->
            item(key = "day:" + list.first().id) {
                Text(day, color = Palette.Ink2, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(start = Space.L, end = Space.L, top = Space.L, bottom = Space.XS).semantics { heading() })
            }
            items(list, key = { it.id }) { e ->
                HistoryRow(e, notifier, onPlay, onBack)
                if (e != list.last()) HorizontalDivider(Modifier.padding(start = Space.L), color = Palette.Rule)
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false }, containerColor = Palette.Raised2,
        title = { Text("Clear history?") },
        text = { Text("Your files stay in Downloads. Only the list is cleared.") },
        confirmButton = {
            TextKey("Clear history", {
                confirm = false
                val old = History.clear()
                notifier.undo("History cleared.") { History.restoreAll(old) }
            }, role = KeyRole.Destructive)
        },
        dismissButton = { TextKey("Cancel", { confirm = false }, role = KeyRole.Neutral) },
    )
}

@Composable
private fun HistoryRow(e: HistoryEntry, notifier: Notifier, onPlay: (HistoryEntry) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    // Null while checking; false when the file was moved or deleted in a file manager.
    val exists by produceState<Boolean?>(null, e.uri) { value = withContext(Dispatchers.IO) { fileExists(ctx, Uri.parse(e.uri)) } }
    val missing = exists == false
    val title = e.title ?: e.name
    val playable = MediaKind.playable(e.name)

    val remove = {
        val r = History.remove(e.id)
        notifier.undo("Removed from history.") { r?.let(History::restore) }
    }
    val gone = { notifier.message(FILE_GONE, "Remove from history", onAction = remove) }
    val open = { if (missing) gone() else openFile(ctx, e.uri) { notifier.message(it) } }
    val share = { if (missing) gone() else shareFile(ctx, e.uri, e.title) { notifier.message(it) } }
    val again = {
        val added = Downloads.add(e.url, Choice.decode(e.choice) ?: Downloads.prefs.defaultChoice).count > 0
        notifier.message(if (added) "Added to the queue." else "Already in the queue.", "View", onAction = onBack)
    }
    val (defaultLabel, default) = when {
        missing -> "Remove from history" to remove
        playable -> "Play" to { onPlay(e) }
        else -> "Open" to open
    }
    val meta = if (missing) "File moved or deleted" else HistoryFormat.meta(e)
    val textColor = if (missing) Palette.Ink2 else Palette.Ink

    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(MaterialTheme.shapes.medium)
            .clickable(onClickLabel = defaultLabel, role = Role.Button, onClick = default)
            .semantics(mergeDescendants = true) {
                if (missing) stateDescription = "File moved or deleted"
                customActions = listOf(
                    CustomAccessibilityAction("Open with") { open(); true },
                    CustomAccessibilityAction("Share") { share(); true },
                    CustomAccessibilityAction("Download again") { again(); true },
                    CustomAccessibilityAction("Remove from history") { remove(); true },
                )
            }
            .padding(start = Space.L, top = Space.S, bottom = Space.S),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.M),
    ) {
        val big = largeFont()
        // At large font sizes the thumbnail goes, so the title gets the width it needs.
        if (!big) Thumb(e.thumb)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = textColor, maxLines = if (big) 4 else 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            Text(meta, color = Palette.Ink2, style = MaterialTheme.appType.meta)
        }
        // Touch only: TalkBack users get the same actions as custom actions on the row.
        OverflowMenu(
            listOfNotNull(
                MenuAction("Play", { onPlay(e) }).takeIf { playable && !missing },
                MenuAction("Open with…", open),
                MenuAction("Share", share),
                MenuAction("Download again", again),
                MenuAction("Remove from history", remove, destructive = true),
            ),
            "More for $title",
            Modifier.clearAndSetSemantics { },
        )
    }
}
