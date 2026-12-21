package io.github.mdoodm.ytdlpgui.ui

import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mdoodm.ytdlpgui.Downloads
import io.github.mdoodm.ytdlpgui.FullscreenPlayer
import io.github.mdoodm.ytdlpgui.History
import io.github.mdoodm.ytdlpgui.HistoryEntry
import io.github.mdoodm.ytdlpgui.MainActivity
import io.github.mdoodm.ytdlpgui.MediaKind
import io.github.mdoodm.ytdlpgui.MiniPlayer
import io.github.mdoodm.ytdlpgui.PipPlayer
import io.github.mdoodm.ytdlpgui.Playback
import io.github.mdoodm.ytdlpgui.PlayerScreen
import io.github.mdoodm.ytdlpgui.State
import io.github.mdoodm.ytdlpgui.UpdateState
import io.github.mdoodm.ytdlpgui.Updater
import io.github.mdoodm.ytdlpgui.ui.screens.DownloadsScreen
import io.github.mdoodm.ytdlpgui.ui.screens.HistoryScreen
import io.github.mdoodm.ytdlpgui.ui.screens.SettingsScreen
import kotlinx.coroutines.delay

private enum class Tab(val label: String, val title: String) { Downloads("Downloads", "Queue"), History("History", "History"), Settings("Settings", "Settings") }

/**
 * App shell: top bar (wordmark, section, live count), update notice, bottom navigation, and the mini-player above it.
 *
 * The screens talk back to the shell only through callbacks:
 * - `onPlay`: play a finished download (History rows; Queue Done rows once they get a Play key);
 * - `onOpenCookies`: from the Queue to Settings > Cookies;
 * - `onBack`: from History or Settings back to the Queue.
 */
@Composable
internal fun Root(shared: androidx.compose.runtime.MutableState<String?>, inPip: androidx.compose.runtime.State<Boolean>) {
    var tab by rememberSaveable { mutableStateOf(Tab.Downloads) }
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    val items by Downloads.items.collectAsState()
    val now by Playback.now.collectAsState()
    val activity = LocalContext.current as MainActivity
    val active = items.count { it.state == State.RUNNING || it.state == State.QUEUED }
    LaunchedEffect(shared.value) { if (shared.value != null) { tab = Tab.Downloads; playerOpen = false; fullscreen = false } }
    val showFull = fullscreen && now.video
    LaunchedEffect(showFull) { activity.setFullscreen(showFull) }
    if (inPip.value) { Box(Modifier.fillMaxSize().background(Color.Black)) { PipPlayer() }; return }
    if (showFull) { BackHandler { fullscreen = false }; FullscreenPlayer { fullscreen = false }; return }
    if (playerOpen && now.loaded) {
        BackHandler { playerOpen = false }
        PlayerScreen(onHide = { playerOpen = false }, onPip = { activity.enterPip() }, onFullscreen = { fullscreen = true })
        return
    }
    val openPlayer = { playerOpen = true }
    // Video opens the full player; audio keeps playing in the mini-player so the list stays usable.
    val play: (HistoryEntry) -> Unit = { e -> Playback.play(activity, e) { if (MediaKind.isVideo(e.name)) openPlayer() } }
    val back = { tab = Tab.Downloads }
    Scaffold(
        containerColor = Term.Black,
        topBar = {
            Column(Modifier.background(Term.Black).statusBarsPadding()) {
                TopBar(tab.title, active, tab == Tab.Settings) { tab = if (tab == Tab.Settings) Tab.Downloads else Tab.Settings }
                UpdateNotice()
            }
        },
        bottomBar = {
          Column {
            MiniPlayer(onOpen = openPlayer)
            NavigationBar(containerColor = Term.Panel, tonalElevation = 0.dp) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        icon = { Icon(when (t) { Tab.Downloads -> Icons.AutoMirrored.Filled.List; Tab.History -> Icons.Filled.DateRange; Tab.Settings -> Icons.Filled.Settings }, null) },
                        label = { Text(t.label, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Term.Blue, selectedTextColor = Term.White, indicatorColor = Term.Blue.copy(alpha = 0.18f),
                            unselectedIconColor = Term.Dim, unselectedTextColor = Term.Dim),
                    )
                }
            }
          }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().consumeWindowInsets(padding).imePadding()) {
            when (tab) {
                Tab.Downloads -> DownloadsScreen(padding, shared,
                    onPlay = { item -> History.entries.value.firstOrNull { it.uri == item.savedUri }?.let(play) },
                    onOpenCookies = { tab = Tab.Settings })
                Tab.History -> HistoryScreen(padding, onPlay = play, onBack = back)
                Tab.Settings -> SettingsScreen(padding, onBack = back)
            }
        }
    }
}

@Composable
private fun TopBar(title: String, active: Int, inSettings: Boolean, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Wordmark(active > 0)
            Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (active > 0) Box(Modifier.padding(end = 10.dp)) { Tag("$active active", Term.Blue) }
        // A filled, bordered button so it can't be mistaken for the title text next to it.
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(14.dp))
                .background(if (inSettings) Term.Blue.copy(alpha = 0.22f) else Term.PanelHigh)
                .border(BorderStroke(1.dp, if (inSettings) Term.Blue else Term.Rule), RoundedCornerShape(14.dp))
                .clickable(onClickLabel = if (inSettings) "Back to downloads" else "Open settings", role = Role.Button, onClick = onSettings),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Settings, null, tint = if (inSettings) Term.Blue else Term.White) }
    }
}

/** "yt-dlp" in Plex Mono with a cursor: blinks green while something downloads, and rests dim otherwise. */
@Composable
private fun Wordmark(busy: Boolean) {
    val ctx = LocalContext.current
    val still = remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    var on by remember { mutableStateOf(true) }
    if (busy && !still) LaunchedEffect(Unit) { while (true) { delay(530); on = !on } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("YT-DLP GUI", color = Term.Blue, fontFamily = DataMono, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, softWrap = false)
        Box(Modifier.padding(start = 2.dp).size(width = 7.dp, height = 13.dp)
            .background(if (!busy) Term.Dim else if (on || still) Term.Green else Color.Transparent))
    }
}

@Composable
private fun UpdateNotice() {
    val ctx = LocalContext.current
    val st by Updater.state.collectAsState()
    val s = st
    if (s is UpdateState.Idle || s is UpdateState.Checking) return
    val accent = if (s is UpdateState.Failed) Term.Yellow else Term.Blue
    Panel(Modifier.padding(horizontal = 16.dp).padding(bottom = 4.dp), accent = accent) {
        val msg = when (s) {
            is UpdateState.Available -> "Version ${s.rel.version} is available"
            is UpdateState.Downloading -> "Downloading version ${s.rel.version}"
            is UpdateState.Ready -> "Version ${s.rel.version} is ready to install"
            is UpdateState.Failed -> s.message
            else -> ""
        }
        Text(msg, style = MaterialTheme.typography.bodyMedium)
        if (s is UpdateState.Downloading) {
            LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), color = Term.Blue, trackColor = Term.Rule)
        }
        Actions(Modifier.padding(top = 4.dp)) {
            when (s) {
                is UpdateState.Available -> KeyButton("Download", { Updater.download(ctx, s.rel) })
                is UpdateState.Ready -> KeyButton("Install", {
                    if (Updater.canInstall(ctx)) Updater.install(ctx, s.file)
                    else { Toast.makeText(ctx, "Allow installs from this app, then tap Install again", Toast.LENGTH_LONG).show(); ctx.startActivity(Updater.allowInstallsIntent(ctx)) }
                })
                else -> Unit
            }
            if (s !is UpdateState.Downloading) TextKey("Dismiss", { Updater.dismiss() }, color = Term.Dim)
        }
    }
}
