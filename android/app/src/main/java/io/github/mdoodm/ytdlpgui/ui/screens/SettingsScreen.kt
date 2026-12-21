package io.github.mdoodm.ytdlpgui.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.mdoodm.ytdlpgui.Args
import io.github.mdoodm.ytdlpgui.Downloads
import io.github.mdoodm.ytdlpgui.PlaylistMode
import io.github.mdoodm.ytdlpgui.SPONSOR_CATEGORIES
import io.github.mdoodm.ytdlpgui.SUB_FORMATS
import io.github.mdoodm.ytdlpgui.SponsorMode
import io.github.mdoodm.ytdlpgui.TEMPLATES
import io.github.mdoodm.ytdlpgui.Updater
import io.github.mdoodm.ytdlpgui.ui.Actions
import io.github.mdoodm.ytdlpgui.ui.DataMono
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Settings tab. [onBack] returns to the Queue; the shell wires it, and nothing on this screen calls it yet. */
@Composable
internal fun SettingsScreen(padding: PaddingValues, @Suppress("UNUSED_PARAMETER") onBack: () -> Unit) {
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
