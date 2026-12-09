package io.github.mdoodm.ytdlpgui

import android.Manifest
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
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import io.github.mdoodm.ytdlpgui.ui.OutlineKey
import io.github.mdoodm.ytdlpgui.ui.Panel
import io.github.mdoodm.ytdlpgui.ui.SectionRule
import io.github.mdoodm.ytdlpgui.ui.SwitchRow
import io.github.mdoodm.ytdlpgui.ui.Tag
import io.github.mdoodm.ytdlpgui.ui.Term
import io.github.mdoodm.ytdlpgui.ui.TextKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.URL

class MainActivity : ComponentActivity() {
    private val shared = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge() // Android 15+ forces edge-to-edge; draw behind the bars on purpose and pad with insets
        super.onCreate(savedInstanceState)
        take(intent)
        setContent { AppTheme { Root(shared) } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); take(intent) }

    private fun take(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND) i.getStringExtra(Intent.EXTRA_TEXT)?.let { shared.value = it }
    }
}

private enum class Tab(val label: String, val title: String) { Downloads("Downloads", "Queue"), Settings("Settings", "Settings") }

/** App shell: top bar (wordmark, section, live count), update notice, bottom navigation. */
@Composable
private fun Root(shared: androidx.compose.runtime.MutableState<String?>) {
    var tab by rememberSaveable { mutableStateOf(Tab.Downloads) }
    val items by Downloads.items.collectAsState()
    val active = items.count { it.state == State.RUNNING || it.state == State.QUEUED }
    LaunchedEffect(shared.value) { if (shared.value != null) tab = Tab.Downloads }
    Scaffold(
        containerColor = Term.Black,
        topBar = {
            Column(Modifier.background(Term.Black).statusBarsPadding()) {
                TopBar(tab.title, active, tab == Tab.Settings) { tab = if (tab == Tab.Settings) Tab.Downloads else Tab.Settings }
                UpdateNotice()
            }
        },
        bottomBar = {
            NavigationBar(containerColor = Term.Panel, tonalElevation = 0.dp) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        icon = { Icon(if (t == Tab.Downloads) Icons.Filled.List else Icons.Filled.Settings, null) },
                        label = { Text(t.label, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Term.Blue, selectedTextColor = Term.White, indicatorColor = Term.Blue.copy(alpha = 0.18f),
                            unselectedIconColor = Term.Dim, unselectedTextColor = Term.Dim),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().consumeWindowInsets(padding).imePadding()) {
            when (tab) {
                Tab.Downloads -> DownloadsScreen(padding, shared)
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
    var preset by remember { mutableStateOf(Downloads.prefs.preset) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun go(raw: String) {
        if (Build.VERSION.SDK_INT >= 33 && !DownloadService.canNotify(ctx)) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        if (Downloads.add(raw) == 0) Toast.makeText(ctx, "No new links found", Toast.LENGTH_SHORT).show() else text = ""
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
                Actions {
                    Preset.entries.forEach { p ->
                        FilterChip(selected = p == preset, onClick = { preset = p; Downloads.prefs.preset = p }, label = { Text(p.label) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Term.Blue.copy(alpha = 0.18f), selectedLabelColor = Term.White))
                    }
                }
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

@Composable
private fun QueueRow(item: Item) {
    val ctx = LocalContext.current
    val accent = when (item.state) { State.RUNNING -> Term.Blue; State.DONE -> Term.Green; State.FAILED -> Term.Red; State.STOPPED -> Term.Yellow; State.QUEUED -> Term.Rule }
    Panel(accent = accent) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Thumb(item.thumb)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(item.title ?: item.url, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                when (item.state) {
                    State.RUNNING -> Text(item.status, color = Term.White, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = DataMono), maxLines = 2)
                    State.DONE -> Tag("Done", Term.Green)
                    State.FAILED -> Text(item.status, color = Term.Red, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    State.STOPPED -> Tag("Stopped", Term.Yellow)
                    State.QUEUED -> Text(item.status, color = Term.Dim, style = MaterialTheme.typography.bodySmall)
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
                State.DONE -> item.savedUri?.let { u ->
                    TextKey("Open", {
                        runCatching {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(u), ctx.contentResolver.getType(Uri.parse(u)))
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
                        }.onFailure { Toast.makeText(ctx, "No app can open this file", Toast.LENGTH_SHORT).show() }
                    })
                }
            }
            TextKey("Remove", { Downloads.remove(item.id) }, color = Term.Dim)
        }
    }
}

private val thumbCache = android.util.LruCache<String, Bitmap>(40)

@Composable
private fun Thumb(url: String?) {
    val bmp by produceState<Bitmap?>(null, url) {
        value = if (url == null) null else thumbCache.get(url) ?: withContext(Dispatchers.IO) {
            runCatching {
                URL(url).openStream().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 2 }) }
            }.getOrNull()?.also { thumbCache.put(url, it) }
        }
    }
    Box(Modifier.size(width = 88.dp, height = 50.dp).clip(RoundedCornerShape(8.dp)).background(Term.PanelHigh)) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

@Composable
private fun SettingsScreen(padding: PaddingValues) {
    val ctx = LocalContext.current
    val p = Downloads.prefs
    val engine by Downloads.engine.collectAsState()
    var parallel by remember { mutableIntStateOf(p.parallel) }
    var auto by remember { mutableStateOf(p.autoUpdate) }
    var appAuto by remember { mutableStateOf(p.appAutoUpdate) }
    var every by remember { mutableIntStateOf(p.updateEveryHours) }
    var notify by remember { mutableStateOf(p.notify) }
    var wifi by remember { mutableStateOf(p.wifiOnly) }
    val version = remember { Updater.currentVersion(ctx) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp),
    ) {
        item {
            SectionRule("Downloads")
            Panel {
                Text("Downloads at once", color = Term.Dim, style = MaterialTheme.typography.bodyMedium)
                Actions(Modifier.padding(top = 8.dp, bottom = 8.dp)) {
                    (1..3).forEach { n ->
                        FilterChip(selected = parallel == n, onClick = { parallel = n; p.parallel = n }, label = { Text("$n", fontFamily = DataMono) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Term.Blue.copy(alpha = 0.18f), selectedLabelColor = Term.White))
                    }
                }
                SwitchRow("Wi-Fi only", wifi, { wifi = it; p.wifiOnly = it }, "Wait for Wi-Fi or an unmetered network.")
                SwitchRow("Notify when finished", notify, { notify = it; p.notify = it })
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
                        FilterChip(selected = every == h, onClick = { every = h; p.updateEveryHours = h }, label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Term.Blue.copy(alpha = 0.18f), selectedLabelColor = Term.White))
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
            Note("Files are saved in Downloads/yt-dlp GUI.", Modifier.padding(start = 4.dp, top = 12.dp))
        }
    }
}
