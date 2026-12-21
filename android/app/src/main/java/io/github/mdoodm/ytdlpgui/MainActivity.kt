package io.github.mdoodm.ytdlpgui

import android.Manifest
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.graphics.drawable.Icon as PlatformIcon
import android.util.Rational
import androidx.activity.compose.BackHandler
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mdoodm.ytdlpgui.ui.Actions
import io.github.mdoodm.ytdlpgui.ui.AppTheme
import io.github.mdoodm.ytdlpgui.ui.DataMono
import io.github.mdoodm.ytdlpgui.ui.KeyButton
import io.github.mdoodm.ytdlpgui.ui.Note
import io.github.mdoodm.ytdlpgui.ui.OptionChip
import io.github.mdoodm.ytdlpgui.ui.OutlineKey
import io.github.mdoodm.ytdlpgui.ui.Panel
import io.github.mdoodm.ytdlpgui.ui.SectionRule
import io.github.mdoodm.ytdlpgui.ui.SwitchRow
import io.github.mdoodm.ytdlpgui.ui.Tag
import io.github.mdoodm.ytdlpgui.ui.Term
import io.github.mdoodm.ytdlpgui.ui.TextKey
import io.github.mdoodm.ytdlpgui.ui.TextSetting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    private val shared = mutableStateOf<String?>(null)
    private val inPip = mutableStateOf(false)

    /** Video is loaded and playing, so leaving the app should go to picture-in-picture. */
    private var pipWanted = false
    private var pipKey: Any? = null

    private val pipActions = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_PIP_TOGGLE -> Playback.togglePlay()
                ACTION_PIP_NEXT -> Playback.controller.value?.seekToNextMediaItem()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge() // Android 15+ forces edge-to-edge; draw behind the bars on purpose and pad with insets
        super.onCreate(savedInstanceState)
        take(intent)
        ContextCompat.registerReceiver(this, pipActions, IntentFilter().apply { addAction(ACTION_PIP_TOGGLE); addAction(ACTION_PIP_NEXT) },
            ContextCompat.RECEIVER_NOT_EXPORTED)
        addOnPictureInPictureModeChangedListener { inPip.value = it.isInPictureInPictureMode }
        lifecycleScope.launch { Playback.now.collect { updatePip(it) } }
        setContent { AppTheme { Root(shared, inPip) } }
    }

    override fun onStart() { super.onStart(); Playback.connect(this) }

    // Releasing the controller never stops playback: the service keeps playing in the background.
    override fun onStop() { super.onStop(); if (!isInPictureInPictureMode) Playback.release() }

    override fun onDestroy() { unregisterReceiver(pipActions); super.onDestroy() }

    /** Android 10 and 11 have no auto-enter, so go to picture-in-picture when the person leaves the app. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && pipWanted) enterPip()
    }

    fun enterPip() {
        if (!Playback.now.value.loaded) return
        runCatching { enterPictureInPictureMode(pipParams(Playback.now.value)) }
            .onFailure { Toast.makeText(this, "Picture-in-picture is off for this app in system settings", Toast.LENGTH_SHORT).show() }
    }

    private fun updatePip(now: NowPlaying) {
        pipWanted = now.video && now.playing
        val key = listOf(pipWanted, now.playing, now.hasNext, now.videoWidth, now.videoHeight)
        if (key == pipKey) return
        pipKey = key
        runCatching { setPictureInPictureParams(pipParams(now)) }
    }

    private fun pipParams(now: NowPlaying): PictureInPictureParams {
        val b = PictureInPictureParams.Builder()
        if (now.videoWidth > 0 && now.videoHeight > 0) {
            val r = (now.videoWidth.toFloat() / now.videoHeight).coerceIn(0.42f, 2.39f)   // the limits Android accepts
            b.setAspectRatio(Rational((r * 1000).toInt(), 1000))
        }
        fun action(icon: Int, label: String, act: String, code: Int, enabled: Boolean = true) =
            RemoteAction(PlatformIcon.createWithResource(this, icon), label, label,
                PendingIntent.getBroadcast(this, code, Intent(act).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .apply { isEnabled = enabled }
        b.setActions(listOf(
            if (now.playing) action(R.drawable.ic_pause, "Pause", ACTION_PIP_TOGGLE, 1) else action(R.drawable.ic_play, "Play", ACTION_PIP_TOGGLE, 1),
            action(R.drawable.ic_skip_next, "Next", ACTION_PIP_NEXT, 2, now.hasNext),
        ))
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(pipWanted).setSeamlessResizeEnabled(true)
        return b.build()
    }

    /** Fullscreen video: landscape with the system bars hidden until swiped in. */
    fun setFullscreen(on: Boolean) {
        requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        WindowCompat.getInsetsController(window, window.decorView).run {
            if (on) { systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; hide(WindowInsetsCompat.Type.systemBars()) }
            else show(WindowInsetsCompat.Type.systemBars())
        }
    }

    companion object {
        private const val ACTION_PIP_TOGGLE = "io.github.mdoodm.ytdlpgui.PIP_TOGGLE"
        private const val ACTION_PIP_NEXT = "io.github.mdoodm.ytdlpgui.PIP_NEXT"
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); take(intent) }

    private fun take(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND) i.getStringExtra(Intent.EXTRA_TEXT)?.let { shared.value = it }
    }
}

private enum class Tab(val label: String, val title: String) { Downloads("Downloads", "Queue"), History("History", "History"), Settings("Settings", "Settings") }

/** App shell: top bar (wordmark, section, live count), update notice, bottom navigation. */
@Composable
private fun Root(shared: androidx.compose.runtime.MutableState<String?>, inPip: androidx.compose.runtime.State<Boolean>) {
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
                Tab.Downloads -> DownloadsScreen(padding, shared)
                Tab.History -> HistoryScreen(padding, onPlayer = openPlayer) { tab = Tab.Downloads }
                Tab.Settings -> SettingsScreen(padding)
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

@Composable
private fun DownloadsScreen(padding: PaddingValues, shared: androidx.compose.runtime.MutableState<String?>) {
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
private fun ChoicePicker(choice: Choice, onChange: (Choice) -> Unit) {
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

private fun openFile(ctx: Context, u: String) {
    val uri = Uri.parse(u)
    if (!fileExists(ctx, uri)) { Toast.makeText(ctx, "The file was moved or deleted", Toast.LENGTH_SHORT).show(); return }
    runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, ctx.contentResolver.getType(uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { Toast.makeText(ctx, "No app can open this file", Toast.LENGTH_SHORT).show() }
}

private fun shareFile(ctx: Context, u: String, title: String?) {
    val uri = Uri.parse(u)
    if (!fileExists(ctx, uri)) { Toast.makeText(ctx, "The file was moved or deleted", Toast.LENGTH_SHORT).show(); return }
    val send = Intent(Intent.ACTION_SEND).setType(ctx.contentResolver.getType(uri) ?: "application/octet-stream")
        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(send, title ?: "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private val thumbCache = android.util.LruCache<String, Bitmap>(40)

/** A download's thumbnail from the web, cached; null until loaded or when there is none. */
@Composable
internal fun thumbBitmap(url: String?): Bitmap? {
    val bmp by produceState<Bitmap?>(url?.let { thumbCache.get(it) }, url) {
        value = if (url == null) null else thumbCache.get(url) ?: withContext(Dispatchers.IO) {
            runCatching {
                URL(url).openStream().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 2 }) }
            }.getOrNull()?.also { thumbCache.put(url, it) }
        }
    }
    return bmp
}

@Composable
private fun Thumb(url: String?) {
    val bmp = thumbBitmap(url)
    Box(Modifier.size(width = 88.dp, height = 50.dp).clip(RoundedCornerShape(8.dp)).background(Term.PanelHigh)) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

@Composable
private fun HistoryScreen(padding: PaddingValues, onPlayer: () -> Unit, onQueued: () -> Unit) {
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
        items(entries, key = { it.id }) { HistoryRow(it, onPlayer, onQueued) }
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
private fun HistoryRow(e: HistoryEntry, onPlayer: () -> Unit, onQueued: () -> Unit) {
    val ctx = LocalContext.current
    val choice = Choice.decode(e.choice)
    val playable = MediaKind.playable(e.name)
    // Video opens the full player; audio keeps playing in the mini-player so the list stays usable.
    val play = { Playback.play(ctx, e) { if (MediaKind.isVideo(e.name)) onPlayer() } }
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
                onQueued()
            })
            TextKey("Remove", { History.remove(e.id) }, color = Term.Dim)
        }
    }
}

@Composable
private fun SettingsScreen(padding: PaddingValues) {
    // Bumped by "Reset download options" so every remembered value below is read again from the prefs.
    var generation by remember { mutableIntStateOf(0) }
    key(generation) { SettingsContent(padding) { generation++ } }
}

@Composable
private fun SettingsContent(padding: PaddingValues, onReset: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = Downloads.prefs
    val engine by Downloads.engine.collectAsState()
    val hasCookies by Downloads.hasCookies.collectAsState()
    var choice by remember { mutableStateOf(p.defaultChoice) }
    var parallel by remember { mutableIntStateOf(p.parallel) }
    var auto by remember { mutableStateOf(p.autoUpdate) }
    var appAuto by remember { mutableStateOf(p.appAutoUpdate) }
    var every by remember { mutableIntStateOf(p.updateEveryHours) }
    var notify by remember { mutableStateOf(p.notify) }
    var wifi by remember { mutableStateOf(p.wifiOnly) }
    var subs by remember { mutableStateOf(p.subs) }
    var autoSubs by remember { mutableStateOf(p.autoSubs) }
    var subLangs by remember { mutableStateOf(p.subLangs) }
    var embedSubs by remember { mutableStateOf(p.embedSubs) }
    var subFormat by remember { mutableStateOf(p.subFormat) }
    var embedMeta by remember { mutableStateOf(p.embedMetadata) }
    var embedThumb by remember { mutableStateOf(p.embedThumbnail) }
    var sponsor by remember { mutableStateOf(p.sponsor) }
    var cats by remember { mutableStateOf(p.sponsorCats) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    val pickCookies = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val err = withContext(Dispatchers.IO) { Downloads.importCookies(uri) }
            Toast.makeText(ctx, err ?: "Cookies imported", if (err == null) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
        }
    }
    val version = remember { Updater.currentVersion(ctx) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp),
    ) {
        item {
            SectionRule("Downloads")
            Panel {
                Text("Default quality", color = Term.Dim, style = MaterialTheme.typography.bodyMedium)
                Note("Used for new links. You can still pick another one when adding links.")
                Spacer(Modifier.height(8.dp))
                ChoicePicker(choice) { choice = it; p.defaultChoice = it }
                Text("Downloads at once", color = Term.Dim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
                Actions(Modifier.padding(top = 8.dp, bottom = 8.dp)) {
                    (1..3).forEach { n -> OptionChip("$n", parallel == n, { parallel = n; p.parallel = n }, mono = true) }
                }
                SwitchRow("Wi-Fi only", wifi, { wifi = it; p.wifiOnly = it }, "Wait for Wi-Fi or an unmetered network.")
                SwitchRow("Notify when finished", notify, { notify = it; p.notify = it })
            }

            SectionRule("Subtitles")
            Panel {
                SwitchRow("Download subtitles", subs, { subs = it; p.subs = it })
                if (subs) {
                    SwitchRow("Include auto-generated", autoSubs, { autoSubs = it; p.autoSubs = it }, "Used when a video has no real subtitles.")
                    SwitchRow("Embed in the video", embedSubs, { embedSubs = it; p.embedSubs = it }, "Off saves them as separate files next to the video.")
                    Spacer(Modifier.height(8.dp))
                    TextSetting("Languages", subLangs, { subLangs = it; p.subLangs = it }, mono = true, placeholder = "en.*",
                        hint = "Comma-separated, e.g. en.*,de or all")
                    Text("Convert to", color = Term.Dim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                    Actions(Modifier.padding(top = 8.dp)) {
                        SUB_FORMATS.forEach { (f, label) -> OptionChip(label, subFormat == f, { subFormat = f; p.subFormat = f }) }
                    }
                }
            }

            SectionRule("Embed in the file")
            Panel {
                SwitchRow("Metadata", embedMeta, { embedMeta = it; p.embedMetadata = it }, "Title, artist, date, description and chapters.")
                SwitchRow("Thumbnail", embedThumb, { embedThumb = it; p.embedThumbnail = it }, "Shows as cover art in music and video players.")
            }

            SectionRule("SponsorBlock")
            Panel {
                Note("Uses community data to find sponsor reads and similar segments in YouTube videos.")
                Actions(Modifier.padding(top = 8.dp)) {
                    SponsorMode.entries.forEach { m -> OptionChip(m.label, sponsor == m, { sponsor = m; p.sponsor = m }) }
                }
                if (sponsor != SponsorMode.OFF) {
                    Text("Segments", color = Term.Dim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
                    Actions(Modifier.padding(top = 8.dp)) {
                        SPONSOR_CATEGORIES.forEach { (k, label) ->
                            OptionChip(label, k in cats, { cats = if (k in cats) cats - k else cats + k; p.sponsorCats = cats })
                        }
                    }
                    if (cats.isEmpty()) Note("Pick at least one segment type, or SponsorBlock stays off.", Modifier.padding(top = 6.dp), color = Term.Yellow)
                }
            }

            SectionRule("Cookies")
            Panel(accent = if (hasCookies) Term.Green else Term.Rule) {
                Note("For age-restricted or members-only videos: import a cookies.txt exported from your browser.")
                if (hasCookies) Box(Modifier.padding(top = 8.dp)) { Tag("Cookies imported", Term.Green) }
                Actions(Modifier.padding(top = 8.dp)) {
                    OutlineKey(if (hasCookies) "Replace cookies.txt" else "Import cookies.txt", { pickCookies.launch(arrayOf("text/plain", "*/*")) })
                    if (hasCookies) TextKey("Remove cookies", { Downloads.removeCookies() }, color = Term.Red)
                }
            }

            SectionRule("Updates")
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("yt-dlp", color = Term.Dim, style = MaterialTheme.typography.bodyMedium)
                        Text(engine.removePrefix("yt-dlp ").ifBlank { "..." }, fontFamily = DataMono, style = MaterialTheme.typography.bodyMedium)
                    }
                    OutlineKey("Update now", { Downloads.updateNow() })
                }
                SwitchRow("Keep yt-dlp up to date", auto, { auto = it; p.autoUpdate = it })
            }
            Spacer(Modifier.height(12.dp))
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("YT-DLP GUI by mdoodm", color = Term.Dim, style = MaterialTheme.typography.bodyMedium)
                        Text(version, fontFamily = DataMono, style = MaterialTheme.typography.bodyMedium)
                    }
                    OutlineKey("Check now", { Updater.check(ctx, manual = true) })
                }
                SwitchRow("Check GitHub for new versions", appAuto, { appAuto = it; p.appAutoUpdate = it })
                Text("Check for updates", color = Term.Dim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                Actions(Modifier.padding(top = 8.dp)) {
                    listOf("Every start" to 0, "Daily" to 24, "Weekly" to 168, "Monthly" to 720).forEach { (label, h) ->
                        OptionChip(label, every == h, { every = h; p.updateEveryHours = h })
                    }
                }
            }
            SectionRule("Background downloads")
            Panel(accent = Term.Yellow) {
                Text("Samsung keeps background apps asleep", style = MaterialTheme.typography.titleSmall)
                Note("Downloads run as a foreground service, so they continue with the screen off. If they still stop, set this app's battery usage to Unrestricted.", Modifier.padding(top = 4.dp))
                Actions(Modifier.padding(top = 8.dp)) {
                    OutlineKey("Open app settings", {
                        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
                    }, color = Term.Yellow)
                }
            }

            SectionRule("Advanced") {
                TextKey(if (advanced) "Hide" else "Show", { advanced = !advanced })
            }
            if (advanced) AdvancedPanel(onReset) else Note("Playlists, file names, speed limit, retries, proxy and extra yt-dlp options.", Modifier.padding(horizontal = 4.dp))
            Note("Files are saved in Downloads/yt-dlp GUI.", Modifier.padding(start = 4.dp, top = 12.dp))
        }
    }
}

@Composable
private fun AdvancedPanel(onReset: () -> Unit) {
    val p = Downloads.prefs
    var playlist by remember { mutableStateOf(p.playlist) }
    var template by remember { mutableStateOf(p.template) }
    var rate by remember { mutableStateOf(p.rateLimit) }
    var retries by remember { mutableStateOf(p.retries) }
    var fragments by remember { mutableIntStateOf(p.fragments) }
    var proxy by remember { mutableStateOf(p.proxy) }
    var extra by remember { mutableStateOf(p.extraArgs) }
    var confirm by remember { mutableStateOf(false) }
    Panel {
        Text("Playlist links", color = Term.Dim, style = MaterialTheme.typography.bodyMedium)
        Note("For a video link that is also part of a playlist. Auto lets yt-dlp decide.")
        Actions(Modifier.padding(top = 8.dp, bottom = 12.dp)) {
            PlaylistMode.entries.forEach { m -> OptionChip(m.label, playlist == m, { playlist = m; p.playlist = m }) }
        }

        TextSetting("File name", template, { template = it; if (Args.validTemplate(it)) p.template = it.trim() }, mono = true,
            error = if (Args.validTemplate(template)) null else "Needs %(ext)s and no leading / or ..",
            hint = "yt-dlp output template. A / makes a folder inside Downloads/yt-dlp GUI.")
        Actions(Modifier.padding(bottom = 12.dp)) {
            TEMPLATES.forEachIndexed { i, t ->
                OptionChip(listOf("Title [ID]", "Title", "Channel/Title", "Playlist/Number - Title", "Date - Title")[i], template == t,
                    { template = t; p.template = t })
            }
        }

        TextSetting("Speed limit", rate, { rate = it; if (Args.validRate(it)) p.rateLimit = it.trim() }, mono = true, placeholder = "Unlimited",
            error = if (Args.validRate(rate)) null else "Use a number with K, M or G, e.g. 2M", hint = "Bytes per second, e.g. 2M or 500K. Blank = unlimited.")
        TextSetting("Retries", retries, { retries = it; if (Args.validRetries(it)) p.retries = it.trim() }, mono = true, placeholder = "10",
            error = if (Args.validRetries(retries)) null else "A whole number, or infinite", hint = "How often to retry a failed download.")

        Text("Parts downloaded at once", color = Term.Dim, style = MaterialTheme.typography.bodyMedium)
        Note("Can speed up streams that come in fragments.")
        Actions(Modifier.padding(top = 8.dp, bottom = 12.dp)) {
            listOf(1, 2, 4, 8).forEach { n -> OptionChip("$n", fragments == n, { fragments = n; p.fragments = n }, mono = true) }
        }

        TextSetting("Proxy", proxy, { proxy = it; p.proxy = it.trim() }, mono = true, placeholder = "None",
            hint = "e.g. socks5://127.0.0.1:9050 or http://host:port")
        TextSetting("Extra yt-dlp options", extra, { extra = it; p.extraArgs = it }, mono = true,
            hint = "Passed to yt-dlp as-is, e.g. --download-sections *1:00-2:30")

        Actions(Modifier.padding(top = 4.dp)) { TextKey("Reset download options", { confirm = true }, color = Term.Red) }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false }, containerColor = Term.PanelHigh,
        title = { Text("Reset download options?") },
        text = { Text("Quality, subtitles, embedding, SponsorBlock and the advanced options go back to their defaults. Cookies, updates and history are kept.") },
        confirmButton = { TextKey("Reset", { Downloads.prefs.resetDownloadOptions(); confirm = false; onReset() }, color = Term.Red) },
        dismissButton = { TextKey("Cancel", { confirm = false }, color = Term.Dim) },
    )
}
