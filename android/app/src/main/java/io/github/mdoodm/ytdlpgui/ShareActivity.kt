package io.github.mdoodm.ytdlpgui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.github.mdoodm.ytdlpgui.ui.AppTheme
import io.github.mdoodm.ytdlpgui.ui.KeyButton
import io.github.mdoodm.ytdlpgui.ui.KeyRole
import io.github.mdoodm.ytdlpgui.ui.Note
import io.github.mdoodm.ytdlpgui.ui.Palette
import io.github.mdoodm.ytdlpgui.ui.Space
import io.github.mdoodm.ytdlpgui.ui.TextKey
import io.github.mdoodm.ytdlpgui.ui.screens.AddLinkForm
import io.github.mdoodm.ytdlpgui.ui.screens.hostOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---- pure helpers (unit-tested in ShareTest) ----

/** What a share holds: its links, the ones not already waiting or running, and a title hint for a single link. */
internal data class SharedLinks(val links: List<String>, val fresh: List<String>, val title: String?)

internal fun readShare(text: String, subject: String?, queued: Set<String>): SharedLinks {
    val links = findLinks(text)
    return SharedLinks(links, links.filter { it !in queued }, if (links.size == 1) titleHint(subject) else null)
}

private val YT_SUBJECT = Regex("""^Watch "(.+)" on YouTube$""")

/** A title from the share's subject (browsers send the page title, YouTube `Watch "…" on YouTube`); null if it's a link or empty. */
internal fun titleHint(subject: String?): String? {
    val s = subject?.trim()?.replace(Regex("""\s+"""), " ").orEmpty()
    if (s.isEmpty() || findLinks(s).isNotEmpty()) return null
    val t = YT_SUBJECT.find(s)?.groupValues?.get(1) ?: s
    return if (t.length > 200) t.take(199).trimEnd() + "…" else t
}

/**
 * The share target (H2): a translucent activity in its own task showing a bottom sheet over the app the link came
 * from. Nothing is added until the person taps Download with the quality they picked, so the download can't start
 * at the wrong quality. Back or swiping the sheet down closes it without adding.
 */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raw = intent?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        // Tracking parameters come off before anything is shown, added or handed to the app.
        val text = if (Downloads.prefs.cleanLinks) cleanLinks(raw) else raw
        val subject = intent?.getStringExtra(Intent.EXTRA_SUBJECT)
        if (!Downloads.prefs.askOnShare) {
            // "Ask for quality when sharing" is off: add with the default quality and go straight back.
            val choice = Downloads.prefs.defaultChoice
            val n = Downloads.add(text, choice).count
            val msg = when {
                n > 0 -> "Added: ${choice.label}"
                findLinks(text).isEmpty() -> "That text has no link in it."
                else -> "Already in the queue."
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        setContent { AppTheme { ShareSheet(text, subject, close = ::finish, openApp = { openApp(text) }) } }
    }

    /** Opens the app with the shared text in the Queue's add panel (not added), then closes the sheet. */
    private fun openApp(text: String) {
        startActivity(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}

private enum class Phase { Choose, Added, AskNotify }

private val ChoiceSaver = Saver<Choice, String>(save = { it.encode() }, restore = { Choice.decode(it) })

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ShareSheet(text: String, subject: String?, close: () -> Unit, openApp: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // What is waiting when the sheet opens; links already there are skipped rather than added twice.
    val share = remember(text) {
        val queued = Downloads.items.value.filter { it.state == State.QUEUED || it.state == State.RUNNING }.map { it.url }.toSet()
        readShare(text, subject, queued)
    }
    var choice by rememberSaveable(stateSaver = ChoiceSaver) { mutableStateOf(Downloads.prefs.defaultChoice) }
    var phase by rememberSaveable { mutableStateOf(Phase.Choose) }
    var added by rememberSaveable { mutableStateOf(0) }
    var play by rememberSaveable { mutableStateOf(Downloads.prefs.playWhenDone) }
    val offerPlay = PlayWhenDone.offered(share.fresh.size)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun dismiss() { scope.launch { sheet.hide() }.invokeOnCompletion { close() } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { dismiss() }

    fun download() {
        val playIt = offerPlay && play
        added = Downloads.add(share.fresh.joinToString("\n"), choice, playWhenDone = playIt).count
        val p = Downloads.prefs
        // "Play when it's done" needs a notification when the app is closed, so it asks even if download notifications are off.
        phase = if (Build.VERSION.SDK_INT >= 33 && (p.notify || playIt) && !p.notifyAsked && !DownloadService.canNotify(ctx)) Phase.AskNotify else Phase.Added
    }

    LaunchedEffect(phase) {
        // Show the confirmation briefly, then return to the app the link came from.
        if (phase == Phase.Added) { delay(600); dismiss() }
    }

    ModalBottomSheet(onDismissRequest = close, sheetState = sheet, containerColor = Palette.Raised, contentColor = Palette.Ink) {
        Column(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .verticalScroll(rememberScrollState()).padding(start = Space.XL, end = Space.XL, bottom = Space.XL),
        ) {
            when {
                phase != Phase.Choose -> {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                        Icon(Icons.Filled.Check, null, tint = Palette.Done, modifier = Modifier.padding(end = Space.S))
                        Text(if (added == 1) "Added to the queue" else "Added $added links to the queue", style = MaterialTheme.typography.titleLarge)
                    }
                    if (phase == Phase.AskNotify) {
                        Note("Allow notifications to hear when downloads are saved.", Modifier.padding(top = Space.S))
                        FlowRow(Modifier.fillMaxWidth().padding(top = Space.L), horizontalArrangement = Arrangement.spacedBy(Space.S, Alignment.End)) {
                            TextKey("Not now", { Downloads.prefs.notifyAsked = true; dismiss() }, role = KeyRole.Neutral)
                            KeyButton("Allow", { Downloads.prefs.notifyAsked = true; ask.launch(Manifest.permission.POST_NOTIFICATIONS) })
                        }
                    }
                }
                share.links.isEmpty() -> {
                    Heading("That text has no link in it.")
                    if (text.isNotBlank()) Note(text, Modifier.padding(top = Space.S))
                    FlowRow(Modifier.fillMaxWidth().padding(top = Space.L), horizontalArrangement = Arrangement.End) {
                        TextKey("Close", { dismiss() }, role = KeyRole.Neutral)
                    }
                }
                share.fresh.isEmpty() -> {
                    Heading(if (share.links.size == 1) "Already in the queue." else "Those links are already in the queue.")
                    FlowRow(Modifier.fillMaxWidth().padding(top = Space.L), horizontalArrangement = Arrangement.spacedBy(Space.S, Alignment.End)) {
                        TextKey("Close", { dismiss() }, role = KeyRole.Neutral)
                        TextKey("Open app", openApp)
                    }
                }
                else -> {
                    val hosts = share.fresh.map { hostOf(it) }.distinct()
                    Heading(if (share.fresh.size == 1) "Download from ${hosts.first()}" else "Download ${share.fresh.size} links")
                    if (share.fresh.size == 1) {
                        Text(share.title ?: share.fresh.first(), style = MaterialTheme.typography.bodyMedium, color = Palette.Ink2,
                            maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = Space.XS))
                    } else {
                        share.fresh.take(4).forEach {
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = Palette.Ink2, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = Space.XS))
                        }
                        if (share.fresh.size > 4) Note("and ${share.fresh.size - 4} more", Modifier.padding(top = Space.XS))
                    }
                    val skipped = share.links.size - share.fresh.size
                    if (skipped > 0) Note(if (skipped == 1) "1 link is already in the queue and is skipped." else "$skipped links are already in the queue and are skipped.",
                        Modifier.padding(top = Space.S))
                    AddLinkForm(
                        choice = choice, onChoice = { choice = it }, linkCount = share.fresh.size, onDownload = ::download,
                        modifier = Modifier.padding(top = Space.S),
                        secondary = { TextKey("Open app", openApp) },
                        playWhenDone = play.takeIf { offerPlay },
                        onPlayWhenDone = { play = it; Downloads.prefs.playWhenDone = it },
                    )
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
