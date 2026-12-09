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
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL

private val Bg = Color(0xFF17181C)
private val Surf = Color(0xFF24262C)
private val Accent = Color(0xFFD8404A)
private val Muted = Color(0xFF9A9EA8)
private val Ok = Color(0xFF6FD68A)

private val Scheme = darkColorScheme(
    primary = Accent, onPrimary = Color.White, background = Bg, surface = Surf, onSurface = Color(0xFFE8E9EC),
    onBackground = Color(0xFFE8E9EC), secondaryContainer = Color(0xFF4A2A2E), onSecondaryContainer = Color.White,
    surfaceVariant = Surf, onSurfaceVariant = Muted, outline = Color(0xFF3A3D45),
)

class MainActivity : ComponentActivity() {
    private val shared = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge() // Android 15+ forces edge-to-edge; draw behind the bars on purpose and pad with insets
        super.onCreate(savedInstanceState)
        take(intent)
        setContent { MaterialTheme(colorScheme = Scheme) { Root(shared) } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); take(intent) }

    private fun take(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND) i.getStringExtra(Intent.EXTRA_TEXT)?.let { shared.value = it }
    }
}

@Composable
private fun Root(shared: androidx.compose.runtime.MutableState<String?>) {
    var page by remember { mutableStateOf("main") }
    BackHandler(enabled = page != "main") { page = "main" }
    Surface(Modifier.fillMaxSize(), color = Bg) {
        Box(Modifier.safeDrawingPadding()) {
            if (page == "main") MainPage(shared) { page = "settings" } else SettingsPage { page = "main" }
        }
    }
}

@Composable
private fun MainPage(shared: androidx.compose.runtime.MutableState<String?>, openSettings: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val items by Downloads.items.collectAsState()
    val engine by Downloads.engine.collectAsState()
    var text by remember { mutableStateOf("") }
    var preset by remember { mutableStateOf(Downloads.prefs.preset) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun go(raw: String) {
        if (Build.VERSION.SDK_INT >= 33 && !DownloadService.canNotify(ctx)) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        val n = Downloads.add(raw)
        if (n == 0) Toast.makeText(ctx, "No new links found", Toast.LENGTH_SHORT).show() else text = ""
    }
    LaunchedEffect(shared.value) { shared.value?.let { go(it); shared.value = null } }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        UpdateBanner()
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("yt-dlp downloader", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = openSettings) { Text("Settings", color = Muted) }
        }
        OutlinedTextField(
            value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Paste one or more links, or share them to this app") }, minLines = 2, maxLines = 4,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Preset.entries.forEach { p ->
                FilterChip(selected = p == preset, onClick = { preset = p; Downloads.prefs.preset = p }, label = { Text(p.label) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { go(text) }, enabled = text.isNotBlank(), colors = ButtonDefaults.buttonColors(containerColor = Accent),
                modifier = Modifier.weight(1f).height(48.dp)) { Text("Download", fontWeight = FontWeight.SemiBold) }
            TextButton(onClick = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                if (clip.isNotBlank()) text = (text + "\n" + clip).trim()
            }) { Text("Paste") }
        }
        val active = items.count { it.state == State.QUEUED || it.state == State.RUNNING }
        val failed = items.count { it.state == State.FAILED || it.state == State.STOPPED }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (items.isEmpty()) "Queue" else "Queue — $active to go, ${items.count { it.state == State.DONE }} done",
                color = Muted, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (failed > 0) TextButton(onClick = { Downloads.retryAll() }) { Text("Retry all") }
            if (active > 0) TextButton(onClick = { Downloads.stopAll() }) { Text("Stop all", color = Muted) }
            if (items.any { it.state == State.DONE }) TextButton(onClick = { Downloads.clearFinished() }) { Text("Clear finished", color = Muted) }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (items.isEmpty()) item { Text("Nothing queued yet. Paste a link above.", color = Muted, modifier = Modifier.padding(top = 24.dp)) }
            items(items.asReversed(), key = { it.id }) { QueueRow(it) }
        }
        Text(engine, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
    }
}

@Composable
private fun UpdateBanner() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val st by Updater.state.collectAsState()
    val s = st
    if (s is UpdateState.Idle || s is UpdateState.Checking) return
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF3A2A1A)).padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val msg = when (s) {
            is UpdateState.Available -> "yt-dlp GUI ${s.rel.version} is available"
            is UpdateState.Downloading -> "Downloading ${s.rel.version}… ${s.percent}%"
            is UpdateState.Ready -> "yt-dlp GUI ${s.rel.version} is ready to install"
            is UpdateState.Failed -> s.message
            else -> ""
        }
        Text(msg, fontSize = 14.sp, modifier = Modifier.weight(1f))
        when (s) {
            is UpdateState.Available -> TextButton(onClick = { Updater.download(ctx, s.rel) }) { Text("Download") }
            is UpdateState.Ready -> TextButton(onClick = {
                if (Updater.canInstall(ctx)) Updater.install(ctx, s.file)
                else { Toast.makeText(ctx, "Allow installs from this app, then tap Install again", Toast.LENGTH_LONG).show(); ctx.startActivity(Updater.allowInstallsIntent(ctx)) }
            }) { Text("Install") }
            else -> Unit
        }
        if (s !is UpdateState.Downloading) TextButton(onClick = { Updater.dismiss() }) { Text("Dismiss", color = Muted) }
    }
}

@Composable
private fun QueueRow(item: Item) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Surf).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Thumb(item.thumb)
            Spacer(Modifier.size(10.dp))
            Column(Modifier.weight(1f)) {
                Text(item.title ?: item.url, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                val color = when (item.state) { State.DONE -> Ok; State.FAILED -> Accent; else -> Muted }
                Text(item.status, color = color, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (item.state == State.RUNNING || item.state == State.DONE) {
            LinearProgressIndicator(progress = { item.progress }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                color = if (item.state == State.DONE) Ok else Accent, trackColor = Color(0xFF3A3D45))
        }
        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
            when (item.state) {
                State.QUEUED, State.RUNNING -> TextButton(onClick = { Downloads.stop(item.id) }) { Text("Stop", color = Muted) }
                State.FAILED, State.STOPPED -> TextButton(onClick = { Downloads.retry(item.id) }) { Text("Retry") }
                State.DONE -> item.savedUri?.let { u ->
                    TextButton(onClick = {
                        runCatching {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(u), ctx.contentResolver.getType(Uri.parse(u)))
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
                        }.onFailure { Toast.makeText(ctx, "No app can open this file", Toast.LENGTH_SHORT).show() }
                    }) { Text("Open") }
                }
            }
            TextButton(onClick = { Downloads.remove(item.id) }) { Text("Remove", color = Muted) }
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
    Box(Modifier.size(width = 96.dp, height = 54.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF30333B))) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

@Composable
private fun SettingsPage(back: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val p = Downloads.prefs
    val engine by Downloads.engine.collectAsState()
    var parallel by remember { mutableIntStateOf(p.parallel) }
    var auto by remember { mutableStateOf(p.autoUpdate) }
    var notify by remember { mutableStateOf(p.notify) }
    var wifi by remember { mutableStateOf(p.wifiOnly) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = back) { Text("‹ Back") }
            Text("Settings", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Text("Downloads at once", color = Muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (1..3).forEach { n -> FilterChip(selected = parallel == n, onClick = { parallel = n; p.parallel = n }, label = { Text("$n") }) }
        }
        Toggle("Only download on Wi‑Fi or unmetered networks", wifi) { wifi = it; p.wifiOnly = it }
        Toggle("Notify me when downloads finish", notify) { notify = it; p.notify = it }
        Toggle("Keep yt-dlp up to date automatically", auto) { auto = it; p.autoUpdate = it }
        var appAuto by remember { mutableStateOf(p.appAutoUpdate) }
        Toggle("Check GitHub for new versions of this app", appAuto) { appAuto = it; p.appAutoUpdate = it }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("This app ${BuildConfigVersion(ctx)}", color = Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Button(onClick = { Updater.check(ctx, manual = true); back() }) { Text("Check for app update") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(engine, color = Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Button(onClick = { Downloads.updateNow() }) { Text("Update now") }
        }
        Text("Samsung keeps background apps asleep. Downloads run as a foreground service so they continue with the screen off. " +
            "If they still stop, set this app's battery usage to Unrestricted.", color = Muted, fontSize = 13.sp)
        TextButton(onClick = {
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
        }) { Text("Open app settings") }
        Text("Files are saved in Downloads/yt-dlp GUI. yt-dlp GUI ${BuildConfigVersion(ctx)}", color = Muted, fontSize = 12.sp)
    }
}

private fun BuildConfigVersion(ctx: Context) =
    runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()

@Composable
private fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f).widthIn(max = 600.dp))
        Switch(checked = value, onCheckedChange = onChange)
    }
}
