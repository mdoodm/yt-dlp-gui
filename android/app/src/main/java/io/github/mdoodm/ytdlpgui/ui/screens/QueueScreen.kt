package io.github.mdoodm.ytdlpgui.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.currentComposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mdoodm.ytdlpgui.ALL_CHOICES
import io.github.mdoodm.ytdlpgui.Choice
import io.github.mdoodm.ytdlpgui.DownloadService
import io.github.mdoodm.ytdlpgui.Downloads
import io.github.mdoodm.ytdlpgui.EngineState
import io.github.mdoodm.ytdlpgui.ErrorAction
import io.github.mdoodm.ytdlpgui.Item
import io.github.mdoodm.ytdlpgui.State
import io.github.mdoodm.ytdlpgui.Wait
import io.github.mdoodm.ytdlpgui.findLinks
import io.github.mdoodm.ytdlpgui.ui.Actions
import io.github.mdoodm.ytdlpgui.ui.EmptyState
import io.github.mdoodm.ytdlpgui.ui.Feedback
import io.github.mdoodm.ytdlpgui.ui.KeyRole
import io.github.mdoodm.ytdlpgui.ui.LocalFeedback
import io.github.mdoodm.ytdlpgui.ui.MenuAction
import io.github.mdoodm.ytdlpgui.ui.Note
import io.github.mdoodm.ytdlpgui.ui.OutlineKey
import io.github.mdoodm.ytdlpgui.ui.OverflowMenu
import io.github.mdoodm.ytdlpgui.ui.Palette
import io.github.mdoodm.ytdlpgui.ui.Panel
import io.github.mdoodm.ytdlpgui.ui.Readout
import io.github.mdoodm.ytdlpgui.ui.SectionRule
import io.github.mdoodm.ytdlpgui.ui.Space
import io.github.mdoodm.ytdlpgui.ui.Status
import io.github.mdoodm.ytdlpgui.ui.StatusTag
import io.github.mdoodm.ytdlpgui.ui.Tag
import io.github.mdoodm.ytdlpgui.ui.TextKey
import io.github.mdoodm.ytdlpgui.ui.appType
import io.github.mdoodm.ytdlpgui.ui.fieldColors
import io.github.mdoodm.ytdlpgui.ui.openFile
import io.github.mdoodm.ytdlpgui.ui.thumbBitmap
import kotlinx.coroutines.delay

// ---- pure helpers (unit-tested in QueueLogicTest) ----

/** The queue in three groups: Downloading (running, then waiting in line), Needs attention (failed, stopped) and Done. */
internal data class QueueGroups(val downloading: List<Item>, val attention: List<Item>, val done: List<Item>)

internal fun groupQueue(items: List<Item>) = QueueGroups(
    downloading = items.filter { it.state == State.RUNNING } + items.filter { it.state == State.QUEUED },
    attention = items.filter { it.state == State.FAILED || it.state == State.STOPPED }.asReversed(),
    done = items.filter { it.state == State.DONE }.asReversed(),
)

/** "Downloading 1 of 3" while something runs, otherwise "3 waiting". */
internal fun downloadingHeader(running: Int, waiting: Int): String =
    if (running > 0) "Downloading $running of ${running + waiting}" else "$waiting waiting"

internal fun ordinal(n: Int): String {
    val suffix = if (n % 100 in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
    return "$n$suffix"
}

/** Why a queued row waits, in words. [place] is its 1-based place among rows waiting for a free slot. */
internal fun waitingText(wait: Wait?, place: Int): String = when (wait) {
    Wait.ENGINE -> "Waiting for yt-dlp"
    Wait.WIFI -> "Waiting for Wi-Fi"
    Wait.TURN -> if (place <= 1) "Waiting, next in line" else "Waiting, ${ordinal(place)} in line"
    null -> "Waiting"
}

/** Percent and time left read from a running row's status ("42.3%  ETA 01:23"); null when it holds no percent. */
internal data class Progress(val percent: Int, val eta: String?)

private val PCT = Regex("""(\d{1,3}(?:\.\d+)?)%""")
private val ETA = Regex("""ETA\s+(\d+:\d{2}(?::\d{2})?)""")

internal fun parseProgress(status: String): Progress? {
    val pct = PCT.find(status)?.groupValues?.get(1)?.toFloatOrNull() ?: return null
    return Progress(pct.toInt().coerceIn(0, 100), ETA.find(status)?.groupValues?.get(1))
}

/** What the fix button on a failed row does. */
internal enum class FixKind { Retry, OpenCookies, UpdateYtDlp, ChooseQuality, RestartEngine, Remove }

/** The fix button for an [ErrorAction]: its label, what it does, and whether a separate Retry sits next to it. */
internal data class Fix(val label: String, val kind: FixKind, val alsoRetry: Boolean)

internal fun fixFor(action: ErrorAction): Fix = when (action) {
    ErrorAction.None -> Fix("Remove", FixKind.Remove, alsoRetry = false)
    ErrorAction.Retry -> Fix("Retry", FixKind.Retry, alsoRetry = false)
    ErrorAction.ImportCookies -> Fix("Import cookies", FixKind.OpenCookies, alsoRetry = true)
    ErrorAction.UpdateYtDlp -> Fix("Update yt-dlp", FixKind.UpdateYtDlp, alsoRetry = true)
    ErrorAction.CheckConnection -> Fix("Try again", FixKind.Retry, alsoRetry = false)
    ErrorAction.ChooseLowerQuality -> Fix("Choose quality", FixKind.ChooseQuality, alsoRetry = true)
    ErrorAction.FreeSpace -> Fix("Try again", FixKind.Retry, alsoRetry = false)
    ErrorAction.RestartYtDlp -> Fix("Try again", FixKind.RestartEngine, alsoRetry = false)
}

/** "youtube.com" from a link, without www. or m.; the link itself when it has no host. */
internal fun hostOf(url: String): String =
    Regex("""^https?://([^/?#:]+)""", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)?.lowercase()
        ?.removePrefix("www.")?.removePrefix("m.") ?: url

// ---- feedback ----

/** Snackbars through the shell's [LocalFeedback]; Toasts (without Undo) if no shell provides one. */
private class QueueNotice(private val feedback: Feedback?, private val ctx: Context) {
    fun message(text: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        if (feedback != null) feedback.message(text, actionLabel, onAction = onAction)
        else Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show()
    }

    fun undo(text: String, onUndo: () -> Unit) {
        if (feedback != null) feedback.undo(text, onUndo = onUndo)
        else Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun rememberNotice(): QueueNotice {
    val ctx = LocalContext.current
    // LocalFeedback has no default and throws when nothing provides it. The composition-local map is a Map at
    // runtime, so check for a provider first; if that ever stops being true, trust the shell to provide one.
    val provided = (currentComposer.currentCompositionLocalMap as? Map<*, *>)?.containsKey(LocalFeedback) ?: true
    val feedback = if (provided) LocalFeedback.current else null
    return remember(feedback, ctx) { QueueNotice(feedback, ctx) }
}

/** The composer's text and quality live outside the screen, so they survive switching tabs. */
private object ComposerState {
    var text by mutableStateOf("")
    /** Null until the person picks one: then it follows the default from Settings. */
    var choice by mutableStateOf<Choice?>(null)
}

/**
 * The Queue tab. [onPlay] plays a finished download and [onOpenCookies] goes to Settings > Cookies; the shell
 * wires both. [shared] text (the share sheet's "Open app") is put into the composer, not added, so the person
 * still picks the quality.
 */
@Composable
internal fun DownloadsScreen(
    padding: PaddingValues,
    shared: MutableState<String?>,
    onPlay: (Item) -> Unit,
    onOpenCookies: () -> Unit,
) {
    val ctx = LocalContext.current
    val notice = rememberNotice()
    val focus = LocalFocusManager.current
    val items by Downloads.items.collectAsState()
    val engine by Downloads.engineState.collectAsState()
    val forWifi by Downloads.waitingForWifi.collectAsState()
    val choice = ComposerState.choice ?: Downloads.prefs.defaultChoice
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LaunchedEffect(shared.value) {
        shared.value?.let { ComposerState.text = (ComposerState.text + "\n" + it).trim(); shared.value = null }
    }

    fun go() {
        val text = ComposerState.text
        val n = Downloads.add(text, choice)
        if (n == 0) {
            notice.message(if (findLinks(text).isEmpty()) "That text has no link in it." else "Those links are already in the queue.")
            return
        }
        ComposerState.text = ""
        focus.clearFocus()
        if (Build.VERSION.SDK_INT >= 33 && Downloads.prefs.notify && !DownloadService.canNotify(ctx)) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    fun remove(item: Item) {
        val r = Downloads.remove(item.id)
        notice.undo("Removed.") { Downloads.undoRemove(r) }
    }

    val groups = groupQueue(items)
    val dir = LocalLayoutDirection.current
    LazyColumn(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        contentPadding = PaddingValues(
            start = padding.calculateStartPadding(dir) + Space.Screen, end = padding.calculateEndPadding(dir) + Space.Screen,
            top = padding.calculateTopPadding() + Space.S, bottom = padding.calculateBottomPadding() + Space.L,
        ),
        verticalArrangement = Arrangement.spacedBy(Space.CardGap),
    ) {
        item(key = "composer") {
            AddPanel(
                expandAlways = items.isEmpty(), choice = choice,
                onDownload = ::go,
                onPaste = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                    if (clip.isNotBlank()) ComposerState.text = (ComposerState.text + "\n" + clip).trim()
                    else notice.message("The clipboard is empty.")
                },
            )
        }
        val e = engine
        if (e is EngineState.Failed) item(key = "engine") { EngineFailedStrip(e, notice) }
        else if (e is EngineState.Starting && items.any { it.state == State.QUEUED }) item(key = "engine") { EngineStartingStrip() }
        if (forWifi > 0) item(key = "wifi") { WifiStrip(forWifi) }

        if (items.isEmpty()) {
            item(key = "empty") {
                EmptyState("Nothing downloading.",
                    "Paste a link above, or tap Share in YouTube or your browser and choose YT-DLP GUI.")
            }
            return@LazyColumn
        }

        if (groups.downloading.isNotEmpty()) {
            val running = groups.downloading.count { it.state == State.RUNNING }
            item(key = "h-downloading") {
                SectionRule(downloadingHeader(running, groups.downloading.size - running)) {
                    TextKey("Stop all", { Downloads.stopAll() }, role = KeyRole.Neutral)
                }
            }
            val inLine = groups.downloading.filter { it.state == State.QUEUED && it.wait == Wait.TURN }.map { it.id }
            items(groups.downloading, key = { it.id }) { item ->
                QueueRow(item, inLine.indexOf(item.id) + 1, Modifier.animateItem(), onPlay, onOpenCookies, notice, ::remove)
            }
        }
        if (groups.attention.isNotEmpty()) {
            item(key = "h-attention") {
                SectionRule("Needs attention") { TextKey("Retry all", { Downloads.retryAll() }) }
            }
            items(groups.attention, key = { it.id }) { item ->
                QueueRow(item, 0, Modifier.animateItem(), onPlay, onOpenCookies, notice, ::remove)
            }
        }
        if (groups.done.isNotEmpty()) {
            item(key = "h-done") {
                SectionRule("Done") {
                    TextKey("Clear finished", {
                        val r = Downloads.clearFinished()
                        if (!r.isEmpty()) notice.undo(if (r.size == 1) "Cleared 1 download." else "Cleared ${r.size} downloads.") { Downloads.undoRemove(r) }
                    }, role = KeyRole.Neutral)
                }
            }
            items(groups.done, key = { it.id }) { item ->
                QueueRow(item, 0, Modifier.animateItem(), onPlay, onOpenCookies, notice, ::remove)
            }
        }
    }
}

/**
 * The add panel. On an empty queue it is the hero, fully open. Once the queue has rows it collapses to one line
 * (field plus Paste) and opens in place when the field is focused or holds text (H6). The field is the same
 * composable in both states, so focus is never lost while it opens.
 */
@Composable
private fun AddPanel(expandAlways: Boolean, choice: Choice, onDownload: () -> Unit, onPaste: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val text = ComposerState.text
    val open = expandAlways || focused || text.isNotBlank()
    val count = remember(text) { findLinks(text).size }
    Panel(Modifier.animateContentSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text, onValueChange = { ComposerState.text = it },
                modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused },
                minLines = if (open) 2 else 1, maxLines = if (open) 4 else 1,
                placeholder = { Text("Paste a link", color = Palette.Ink2) },
                shape = MaterialTheme.shapes.medium,
                colors = fieldColors(),
            )
            if (!open) {
                Spacer(Modifier.width(Space.S))
                OutlineKey("Paste", onPaste)
            }
        }
        if (open) {
            AddLinkForm(
                choice = choice, onChoice = { ComposerState.choice = it }, linkCount = count, onDownload = onDownload,
                enabled = text.isNotBlank(),
                secondary = { OutlineKey("Paste", onPaste) },
            )
        }
    }
}

@Composable
private fun EngineStartingStrip() = Panel(accent = Status.Running.edge) {
    Note("Getting yt-dlp ready…", color = Palette.Ink)
    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = Space.S).height(4.dp).clip(MaterialTheme.shapes.small),
        color = Palette.Signal, trackColor = Palette.Raised2)
}

@Composable
private fun EngineFailedStrip(e: EngineState.Failed, notice: QueueNotice) {
    val ctx = LocalContext.current
    Panel(Modifier.clearAndSetSemantics {
        contentDescription = listOfNotNull(e.error.title, e.error.detail).joinToString(" ")
        liveRegion = LiveRegionMode.Polite
        customActions = listOf(
            CustomAccessibilityAction("Try again") { Downloads.restartEngine(); true },
            CustomAccessibilityAction("Copy details") { copyDetails(ctx, e.error.raw, notice); true },
        )
    }, accent = Status.Fail.edge) {
        Text(e.error.title, style = MaterialTheme.typography.titleMedium)
        e.error.detail?.let { Note(it, Modifier.padding(top = Space.XS)) }
        Actions(Modifier.padding(top = Space.S), spacing = Space.L) {
            OutlineKey("Try again", { Downloads.restartEngine() })
            TextKey("Copy details", { copyDetails(ctx, e.error.raw, notice) }, role = KeyRole.Neutral)
        }
    }
}

private fun copyDetails(ctx: Context, raw: String, notice: QueueNotice) {
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("yt-dlp error", raw))
    // Android 13+ confirms clipboard writes itself.
    if (Build.VERSION.SDK_INT < 33) notice.message("Details copied.")
}

@Composable
private fun WifiStrip(count: Int) = Panel(accent = Status.Hold.edge) {
    Text(if (count == 1) "1 download is waiting for Wi-Fi" else "$count downloads are waiting for Wi-Fi", style = MaterialTheme.typography.bodyLarge)
    Note("Wi-Fi only is on in Settings.", Modifier.padding(top = Space.XS))
    OutlineKey("Download now on mobile data", { Downloads.downloadNowOnMobileData() }, Modifier.padding(top = Space.S))
}

private fun statusOf(state: State) = when (state) {
    State.RUNNING -> Status.Running
    State.QUEUED -> Status.Queued
    State.DONE -> Status.Done
    State.FAILED -> Status.Fail
    State.STOPPED -> Status.Hold
}

private fun stateLabel(state: State) = when (state) {
    State.RUNNING -> "Downloading"
    State.QUEUED -> "Waiting"
    State.DONE -> "Done"
    State.FAILED -> "Failed"
    State.STOPPED -> "Stopped"
}

/** Running status without the ellipsis, in plain words ("Starting", "Saving to Downloads"). */
private fun plainStatus(status: String) = when (status) {
    "Starting…" -> "Starting"
    "Saving…" -> "Saving to Downloads"
    else -> status
}

/**
 * One queue row. The structure is the same in every state (thumbnail, title, tags, one body line, a progress
 * slot, actions), so nothing jumps when the state changes. For TalkBack the row is one stop that reads the title
 * and the state, with every action offered as a custom action (H3).
 */
@Composable
private fun QueueRow(
    item: Item, place: Int, modifier: Modifier,
    onPlay: (Item) -> Unit, onOpenCookies: () -> Unit, notice: QueueNotice, onRemove: (Item) -> Unit,
) {
    val ctx = LocalContext.current
    val title = item.title ?: item.url
    val status = statusOf(item.state)
    var details by remember(item.id) { mutableStateOf(false) }
    var quality by remember(item.id) { mutableStateOf(false) }
    var retryAfterPick by remember(item.id) { mutableStateOf(false) }
    val progress = if (item.state == State.RUNNING) parseProgress(item.status) else null

    // The cursor blinks while bytes arrive and goes solid when nothing has moved for a few seconds.
    var live by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(item.progress, item.state) {
        live = item.state == State.RUNNING && progress != null
        if (live) { delay(5000); live = false }
    }

    val fix = item.failure?.let { fixFor(it.action) }
    fun runFix(f: Fix) = when (f.kind) {
        FixKind.Retry -> Downloads.retry(item.id)
        FixKind.OpenCookies -> onOpenCookies()
        FixKind.UpdateYtDlp -> {
            notice.message("Updating yt-dlp, then trying again.")
            Downloads.updateNow().invokeOnCompletion { Downloads.retry(item.id) }
            Unit
        }
        FixKind.ChooseQuality -> { retryAfterPick = true; quality = true }
        FixKind.RestartEngine -> Downloads.restartEngine()
        FixKind.Remove -> onRemove(item)
    }
    val canPickQuality = item.state == State.QUEUED || item.state == State.FAILED || item.state == State.STOPPED

    // Visible actions: one primary (plus Retry beside a fix that isn't Retry), and the overflow.
    data class Act(val label: String, val role: KeyRole, val run: () -> Unit)
    val primary = buildList {
        when (item.state) {
            State.QUEUED, State.RUNNING -> add(Act("Stop", KeyRole.Neutral) { Downloads.stop(item.id) })
            State.STOPPED -> add(Act("Retry", KeyRole.Primary) { Downloads.retry(item.id) })
            State.FAILED -> {
                val f = fix ?: Fix("Retry", FixKind.Retry, false)
                add(Act(f.label, if (f.kind == FixKind.Remove) KeyRole.Destructive else KeyRole.Primary) { runFix(f) })
                if (f.alsoRetry) add(Act("Retry", KeyRole.Primary) { Downloads.retry(item.id) })
            }
            State.DONE -> if (item.savedUri != null) add(Act("Play", KeyRole.Primary) { onPlay(item) })
        }
    }
    val overflow = buildList {
        if (canPickQuality) add(MenuAction("Quality: ${item.choice.label}", { retryAfterPick = false; quality = true }))
        if (item.state == State.QUEUED && item.wait == Wait.WIFI) add(MenuAction("Download now on mobile data", { Downloads.downloadNowOnMobileData(item.id) }))
        if (item.state == State.DONE && item.savedUri != null) add(MenuAction("Open with another app", { openFile(ctx, item.savedUri) }))
        if (fix?.kind != FixKind.Remove) add(MenuAction("Remove", { onRemove(item) }, destructive = true))
    }

    val body: String = when (item.state) {
        State.RUNNING -> progress?.let { p -> listOfNotNull("${p.percent} percent", p.eta?.let { "$it left" }).joinToString(", ") } ?: plainStatus(item.status)
        State.QUEUED -> waitingText(item.wait, place)
        State.DONE -> if (item.files > 1) "${item.files} files saved to Downloads" else "Saved to Downloads"
        State.FAILED -> listOfNotNull(item.failure?.title ?: item.status, item.failure?.detail).joinToString(" ")
        State.STOPPED -> "Retry to start again"
    }
    val a11yState = listOfNotNull(stateLabel(item.state), body, item.choice.label, "already downloaded".takeIf { item.seen && item.state != State.DONE })
        .joinToString(", ")

    val stacked = LocalDensity.current.fontScale >= 1.5f
    Panel(
        modifier.clearAndSetSemantics {
            contentDescription = title
            stateDescription = a11yState
            // Rows in a final state no longer tick, so a polite live region announces only the change into it.
            if (item.state == State.DONE || item.state == State.FAILED) liveRegion = LiveRegionMode.Polite
            customActions = primary.map { a -> CustomAccessibilityAction(a.label) { a.run(); true } } +
                (if (item.state == State.FAILED && item.failure != null)
                    listOf(CustomAccessibilityAction(if (details) "Hide details" else "Show details") { details = !details; true }) else emptyList()) +
                overflow.filter { it.enabled }.map { m -> CustomAccessibilityAction(m.label) { m.onClick(); true } }
        },
        accent = status.edge,
    ) {
        if (stacked) {
            // At large font sizes the thumbnail moves above the title so the title gets the full width.
            RowThumb(item, 160.dp, 90.dp)
            Spacer(Modifier.height(Space.S))
            RowText(item, title, status, 5)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.M)) {
                RowThumb(item, 96.dp, 54.dp)
                Column(Modifier.weight(1f)) { RowText(item, title, status, 3) }
            }
        }

        // Body: one line in most states; the explanation in plain words when it failed (H5).
        Box(Modifier.padding(top = Space.S).heightIn(min = 20.dp)) {
            when (item.state) {
                State.RUNNING ->
                    if (progress != null) Readout(progress.percent, null, progress.eta, live)
                    else Text(plainStatus(item.status), style = MaterialTheme.appType.readout, color = Palette.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                State.FAILED -> Column {
                    Text(item.failure?.title ?: item.status, style = MaterialTheme.typography.bodyMedium, color = Palette.Ink)
                    item.failure?.detail?.let { Note(it, Modifier.padding(top = 2.dp)) }
                }
                else -> Note(body)
            }
        }

        // Progress slot: always 4 dp so rows keep their height; drawn only while downloading (L7).
        Box(Modifier.fillMaxWidth().padding(top = Space.S).height(4.dp)) {
            if (item.state == State.RUNNING) {
                LinearProgressIndicator(progress = { item.progress }, modifier = Modifier.fillMaxSize().clip(MaterialTheme.shapes.small),
                    color = Palette.Signal, trackColor = Palette.Raised2, gapSize = 0.dp, drawStopIndicator = {})
            }
        }

        if (details && item.failure != null) {
            Text(item.failure.raw, style = MaterialTheme.appType.version.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize,
                lineHeight = MaterialTheme.typography.bodySmall.lineHeight), color = Palette.Ink2,
                modifier = Modifier.padding(top = Space.S).fillMaxWidth().clip(MaterialTheme.shapes.small).background(Palette.Ground).padding(Space.S))
        }

        Row(Modifier.fillMaxWidth().padding(top = Space.XS), verticalAlignment = Alignment.CenterVertically) {
            Actions(Modifier.weight(1f), spacing = Space.S) {
                primary.forEach { a -> TextKey(a.label, a.run, role = a.role) }
                if (item.state == State.FAILED && item.failure != null)
                    TextKey(if (details) "Hide details" else "Details", { details = !details }, role = KeyRole.Neutral)
            }
            Box {
                OverflowMenu(overflow, "More for $title")
                DropdownMenu(quality, { quality = false }, shape = MaterialTheme.shapes.medium, containerColor = Palette.Raised2) {
                    ALL_CHOICES.forEach { c ->
                        val selected = c == item.choice
                        DropdownMenuItem(
                            text = { Text(c.label, style = MaterialTheme.typography.bodyLarge) },
                            leadingIcon = { if (selected) Icon(Icons.Filled.Check, "Selected") else Spacer(Modifier.size(24.dp)) },
                            colors = MenuDefaults.itemColors(textColor = if (selected) Palette.Signal else Palette.Ink, leadingIconColor = Palette.Signal),
                            onClick = {
                                quality = false
                                Downloads.setChoice(item.id, c)
                                if (retryAfterPick) Downloads.retry(item.id)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RowText(item: Item, title: String, status: Status, maxLines: Int) {
    Text(title, maxLines = maxLines, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
    Actions(Modifier.padding(top = Space.XS)) {
        StatusTag(stateLabel(item.state).let { if (item.state == State.DONE && item.files > 1) "Done, ${item.files} files" else it }, status)
        Tag(item.choice.label, Palette.Ink2)
        if (item.seen && item.state != State.DONE) Tag("Already downloaded", Palette.Hold)
    }
}

/** Thumbnail, or the site's initial on Raised2 until it loads (or when there is none). */
@Composable
private fun RowThumb(item: Item, width: Dp, height: Dp) {
    val bmp = thumbBitmap(item.thumb)
    Box(Modifier.size(width, height).clip(MaterialTheme.shapes.small).background(Palette.Raised2), contentAlignment = Alignment.Center) {
        if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(hostOf(item.url).take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = Palette.Ink2)
    }
}
