package io.github.mdoodm.ytdlpgui.ui.screens

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.mdoodm.ytdlpgui.FolderMedia
import io.github.mdoodm.ytdlpgui.FolderScan
import io.github.mdoodm.ytdlpgui.Choice
import io.github.mdoodm.ytdlpgui.Deletion
import io.github.mdoodm.ytdlpgui.Downloads
import io.github.mdoodm.ytdlpgui.FileDelete
import io.github.mdoodm.ytdlpgui.History
import io.github.mdoodm.ytdlpgui.HistoryEntry
import io.github.mdoodm.ytdlpgui.HistoryFilter
import io.github.mdoodm.ytdlpgui.HistoryFormat
import io.github.mdoodm.ytdlpgui.KindFilter
import io.github.mdoodm.ytdlpgui.MediaKind
import io.github.mdoodm.ytdlpgui.FileState
import io.github.mdoodm.ytdlpgui.MediaAccess
import io.github.mdoodm.ytdlpgui.fileState
import io.github.mdoodm.ytdlpgui.ui.Actions
import io.github.mdoodm.ytdlpgui.ui.EmptyState
import io.github.mdoodm.ytdlpgui.ui.IconKey
import io.github.mdoodm.ytdlpgui.ui.OptionChip
import io.github.mdoodm.ytdlpgui.ui.fieldColors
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The History tab: a search field and kind chips, then flat rows grouped by day. Tapping a row plays it ([onPlay]);
 * the overflow and TalkBack custom actions hold Open with, Share, Download again, Remove (with Undo) and Delete file.
 * [onBack] goes to the Queue, offered as "View" after Download again instead of jumping there.
 */
@Composable
internal fun HistoryScreen(padding: PaddingValues, onPlay: (HistoryEntry) -> Unit, onBack: () -> Unit) {
    val entries by History.entries.collectAsState()
    val folder by FolderMedia.entries.collectAsState()
    val ctx = LocalContext.current
    val notifier = rememberNotifier()
    var access by remember { mutableStateOf(FolderMedia.access(ctx)) }
    var scans by remember { mutableIntStateOf(0) }
    // Rescan when History changes, when access is granted, and on coming back (files may have been added meanwhile).
    LifecycleResumeEffect(Unit) { scans++; onPauseOrDispose { } }
    LaunchedEffect(entries, access, scans) { access = FolderMedia.access(ctx); FolderMedia.refresh(ctx) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        access = FolderMedia.access(ctx); scans++
        if (access == MediaAccess.None && granted.isNotEmpty()) notifier.message("To show them, allow music and audio and videos for this app in Settings.", "Settings") {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))) }
        }
    }
    // A file Android refuses: offer the permission, unless it is granted already and wouldn't help.
    val denied = {
        if (access == MediaAccess.Full) notifier.message("Android won't let this app read that file. Try opening it in the Files app.")
        else notifier.message("Android won't let this app read that file.", "Allow") { ask.launch(FolderMedia.permissions) }
    }
    var confirm by remember { mutableStateOf(false) }

    var query by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf(KindFilter.All) }
    val clearSearch = { query = ""; kind = KindFilter.All }
    // Nothing at all to list: only the empty state shows, with no search bar, so the search is ignored, and cleared
    // when the last file goes (not on a fresh start, where the folder scan may simply not have finished yet).
    val nothing = entries.isEmpty() && folder.isEmpty()
    val searchShown = !nothing
    var hadAny by remember { mutableStateOf(false) }
    LaunchedEffect(nothing) { if (!nothing) hadAny = true else if (hadAny) { hadAny = false; clearSearch() } }
    val filtering = searchShown && HistoryFilter.active(query, kind)
    BackHandler(enabled = searchShown && query.isNotEmpty()) { query = "" }
    val shown = remember(entries, query, kind) { HistoryFilter.apply(entries, query, kind) }
    val shownFolder = remember(folder, query, kind) { HistoryFilter.apply(folder, query, kind) }

    val now = remember(entries) { System.currentTimeMillis() }
    val groups = remember(shown, now) { HistoryFormat.groupByDay(shown, now) }

    // Delete file: confirm, delete, and ask Android when the file belongs to another app. Ids and URIs are kept
    // across rotation, since the system's own dialog can outlive this screen.
    var deleteId by rememberSaveable { mutableStateOf<Long?>(null) }
    var consentId by rememberSaveable { mutableStateOf<Long?>(null) }
    var consentUri by rememberSaveable { mutableStateOf<String?>(null) }
    var consentRetry by rememberSaveable { mutableStateOf(false) }
    val app = ctx.applicationContext
    val finished = { id: Long, uri: String, r: Deletion ->
        if (r == Deletion.Done) FileDelete.scope.launch { FileDelete.forget(app, id, uri); notifier.message("Deleted.") }
        else notifier.message("Couldn't delete that file. Try again, or delete it in the Files app.")
    }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val id = consentId; val uri = consentUri; val retry = consentRetry
        consentId = null; consentUri = null
        if (id == null || uri == null) return@rememberLauncherForActivityResult
        if (res.resultCode != Activity.RESULT_OK) notifier.message("The file wasn't deleted.")
        else FileDelete.scope.launch { finished(id, uri, FileDelete.afterConsent(app, Uri.parse(uri), retry)) }
    }
    val delete = { e: HistoryEntry ->
        FileDelete.scope.launch {
            when (val r = FileDelete.delete(app, Uri.parse(e.uri))) {
                is Deletion.Ask -> {
                    consentId = e.id; consentUri = e.uri; consentRetry = r.retry
                    runCatching { consent.launch(IntentSenderRequest.Builder(r.sender).build()) }
                        .onFailure { consentId = null; consentUri = null; finished(e.id, e.uri, Deletion.Failed) }
                }
                else -> finished(e.id, e.uri, r)
            }
        }
        Unit
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(padding, margin = 0.dp)) {
        if (!searchShown) {
            item(key = "empty") {
                EmptyState("No downloads yet", "Files you download appear here, ready to play. They're saved in Downloads › yt-dlp GUI.")
            }
        } else {
            item(key = "search") { SearchBar(query, { query = it }, kind, { kind = it }) }
        }
        if (filtering && shown.isEmpty() && shownFolder.isEmpty()) {
            item(key = "no-matches") {
                val body = if (query.isBlank()) "There are no ${kind.label.lowercase()} files here." else "Nothing matches \u201c${query.trim()}\u201d."
                EmptyState("No matches", body, actionLabel = "Clear search", onAction = clearSearch)
            }
        } else if (shown.isNotEmpty()) {
            item(key = "header") {
                Row(Modifier.fillMaxWidth().padding(start = Space.L, top = Space.S), verticalAlignment = Alignment.CenterVertically) {
                    val total = if (entries.size == 1) "1 download" else "${entries.size} downloads"
                    Text(if (filtering) "${shown.size} of $total" else total, color = Palette.Ink2,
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
                HistoryRow(e, notifier, onPlay, onBack, { deleteId = e.id }, denied, scans, now)
                if (e != list.last()) HorizontalDivider(Modifier.padding(start = Space.L), color = Palette.Rule)
            }
        }
        // Other audio and video in the download folder: files taken off this list, or put there by another app.
        val askAccess = access != MediaAccess.Full && !filtering
        if (shownFolder.isNotEmpty() || askAccess) {
            item(key = "folder") {
                Column(Modifier.fillMaxWidth().padding(start = Space.L, end = Space.L, top = Space.XL, bottom = Space.XS)) {
                    Text((if (shown.isEmpty()) "In Downloads › yt-dlp GUI" else "Also in this folder") + (if (shownFolder.isEmpty()) "" else " (${shownFolder.size})"), color = Palette.Ink2,
                        style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                    Text("Audio and video in Downloads › yt-dlp GUI that aren't in your history.", color = Palette.Ink2,
                        style = MaterialTheme.appType.meta)
                }
            }
            if (askAccess) item(key = "folder-access") {
                Row(Modifier.fillMaxWidth().padding(start = Space.L, end = Space.S), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (access == MediaAccess.Limited) "Android only shows this app the videos you picked." else "Files saved by other apps, or before a reinstall, are hidden.", color = Palette.Ink2, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f))
                    TextKey(if (access == MediaAccess.Limited) "Change" else "Show them", { ask.launch(FolderMedia.permissions) })
                }
            }
            items(shownFolder, key = { it.id }) { e ->
                HistoryRow(e, notifier, onPlay, onBack, { deleteId = e.id }, denied, scans, now)
                if (e != shownFolder.last()) HorizontalDivider(Modifier.padding(start = Space.L), color = Palette.Rule)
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
    val target = deleteId?.let { FolderMedia.find(it) }
    if (deleteId != null && target == null) LaunchedEffect(deleteId) { deleteId = null }
    if (target != null) AlertDialog(
        onDismissRequest = { deleteId = null }, containerColor = Palette.Raised2,
        title = { Text("Delete ${displayTitle(target)}?") },
        text = { Text("The file is removed from your phone. This can't be undone.") },
        confirmButton = { TextKey("Delete", { deleteId = null; delete(target) }, role = KeyRole.Destructive) },
        dismissButton = { TextKey("Cancel", { deleteId = null }, role = KeyRole.Neutral) },
    )
}

/** The search field and the All / Audio / Video chips at the top of History. */
@Composable
private fun SearchBar(query: String, onQuery: (String) -> Unit, kind: KindFilter, onKind: (KindFilter) -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    Column(Modifier.fillMaxWidth().padding(start = Space.L, end = Space.L, top = Space.S), verticalArrangement = Arrangement.spacedBy(Space.S)) {
        OutlinedTextField(
            value = query, onValueChange = onQuery, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Search downloads") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = if (query.isEmpty()) null else { { IconKey(Icons.Filled.Close, "Clear search", { onQuery("") }) } },
            shape = MaterialTheme.shapes.medium, textStyle = MaterialTheme.typography.bodyLarge,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            colors = fieldColors(),
        )
        Actions { KindFilter.entries.forEach { k -> OptionChip(k.label, kind == k, { onKind(k) }) } }
    }
}

/** The row title: the video title, or the file name without its extension for files found in the folder. */
private fun displayTitle(e: HistoryEntry) = e.title ?: if (FolderScan.isFolderEntry(e)) e.name.substringBeforeLast('.') else e.name

@Composable
private fun HistoryRow(e: HistoryEntry, notifier: Notifier, onPlay: (HistoryEntry) -> Unit, onBack: () -> Unit, onDelete: () -> Unit,
                       onDenied: () -> Unit, scans: Int, now: Long) {
    val ctx = LocalContext.current
    // A file found in the folder rather than downloaded: no link to download again and no history entry to remove.
    val loose = FolderScan.isFolderEntry(e)
    // Null while checking; checked again on coming back, since a file or a permission may have changed meanwhile.
    val state by produceState<FileState?>(null, e.uri, scans) { value = withContext(Dispatchers.IO) { fileState(ctx, Uri.parse(e.uri)) } }
    val missing = state == FileState.Gone
    val refused = state == FileState.Denied
    val title = displayTitle(e)
    val playable = MediaKind.playable(e.name)
    val canDelete = state == FileState.Ok

    val remove = {
        val r = History.remove(e.id)
        notifier.undo("Removed from history.") { r?.let(History::restore) }
    }
    val gone = { if (loose) notifier.message(FILE_GONE) else notifier.message(FILE_GONE, "Remove from history", onAction = remove) }
    val open = { if (missing) gone() else if (refused) onDenied() else openFile(ctx, e.uri) { notifier.message(it) } }
    val share = { if (missing) gone() else if (refused) onDenied() else shareFile(ctx, e.uri, e.title) { notifier.message(it) } }
    val again = {
        val added = Downloads.add(e.url, Choice.decode(e.choice) ?: Downloads.prefs.defaultChoice).count > 0
        notifier.message(if (added) "Added to the queue." else "Already in the queue.", "View", onAction = onBack)
    }
    val (defaultLabel, default) = when {
        missing && !loose -> "Remove from history" to remove
        missing -> "Open" to gone
        refused -> "Allow access" to onDenied
        playable -> "Play" to { onPlay(e) }
        else -> "Open" to open
    }
    val meta = when {
        missing -> "File moved or deleted"
        refused -> "Needs permission to open"
        loose -> HistoryFormat.folderMeta(e, now)
        else -> HistoryFormat.meta(e)
    }
    val textColor = if (missing || refused) Palette.Ink2 else Palette.Ink
    val thumb = e.thumb ?: e.uri.takeIf { loose && !missing }

    val rowModifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(MaterialTheme.shapes.medium)
        .clickable(onClickLabel = defaultLabel, role = Role.Button, onClick = default)
        .semantics(mergeDescendants = true) {
            if (missing) stateDescription = "File moved or deleted"
            customActions = listOfNotNull(
                CustomAccessibilityAction("Open with") { open(); true },
                CustomAccessibilityAction("Share") { share(); true },
                CustomAccessibilityAction("Download again") { again(); true }.takeIf { !loose },
                CustomAccessibilityAction("Remove from history") { remove(); true }.takeIf { !loose },
                CustomAccessibilityAction("Delete file") { onDelete(); true }.takeIf { canDelete },
            )
        }
        .padding(start = Space.L, top = Space.S, bottom = Space.S)
    // Touch only: TalkBack users get the same actions as custom actions on the row.
    val menu = @Composable {
        OverflowMenu(
            listOfNotNull(
                MenuAction("Play", { onPlay(e) }).takeIf { playable && !missing && !refused },
                MenuAction("Open with…", open),
                MenuAction("Share", share),
                MenuAction("Download again", again).takeIf { !loose },
                MenuAction("Remove from history", remove, destructive = true).takeIf { !loose },
                MenuAction("Delete file", onDelete, destructive = true).takeIf { canDelete },
            ),
            "More for $title",
            Modifier.clearAndSetSemantics { },
        )
    }
    val text = @Composable { lines: Int ->
        Text(title, color = textColor, maxLines = lines, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
        Text(meta, color = Palette.Ink2, style = MaterialTheme.appType.meta)
    }

    if (largeFont()) {
        // Large text: the thumbnail and the menu share the top line, so the title below gets the full width.
        Column(rowModifier, verticalArrangement = Arrangement.spacedBy(Space.XS)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Thumb(thumb)
                Spacer(Modifier.weight(1f))
                menu()
            }
            Column(Modifier.fillMaxWidth().padding(end = Space.L), verticalArrangement = Arrangement.spacedBy(2.dp)) { text(4) }
        }
    } else {
        Row(rowModifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.M)) {
            Thumb(thumb)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) { text(2) }
            menu()
        }
    }
}
