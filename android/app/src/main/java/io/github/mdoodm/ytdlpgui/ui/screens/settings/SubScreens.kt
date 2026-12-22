package io.github.mdoodm.ytdlpgui.ui.screens.settings

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import io.github.mdoodm.ytdlpgui.Args
import io.github.mdoodm.ytdlpgui.AudioFormat
import io.github.mdoodm.ytdlpgui.Downloads
import io.github.mdoodm.ytdlpgui.PlaylistMode
import io.github.mdoodm.ytdlpgui.Quality
import io.github.mdoodm.ytdlpgui.SPONSOR_CATEGORIES
import io.github.mdoodm.ytdlpgui.SUB_FORMATS
import io.github.mdoodm.ytdlpgui.SponsorMode
import io.github.mdoodm.ytdlpgui.TEMPLATES
import io.github.mdoodm.ytdlpgui.ui.Actions
import io.github.mdoodm.ytdlpgui.ui.FieldLabel
import io.github.mdoodm.ytdlpgui.ui.KeyRole
import io.github.mdoodm.ytdlpgui.ui.Note
import io.github.mdoodm.ytdlpgui.ui.OptionChip
import io.github.mdoodm.ytdlpgui.ui.OutlineKey
import io.github.mdoodm.ytdlpgui.ui.Palette
import io.github.mdoodm.ytdlpgui.ui.SettingsRow
import io.github.mdoodm.ytdlpgui.ui.Space
import io.github.mdoodm.ytdlpgui.ui.SwitchRow
import io.github.mdoodm.ytdlpgui.ui.TextKey
import io.github.mdoodm.ytdlpgui.ui.TextSetting
import io.github.mdoodm.ytdlpgui.ui.rememberNotifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Settings sub-screens. Each one is content only: SettingsScreen draws the header, the list and the back handling.
 * Every control writes its pref at once, with the same keys as before, so upgrades keep every setting.
 */

/** Default quality for new links: the same choices as the add-link form. */
@Composable
internal fun QualitySettings() {
    val p = Downloads.prefs
    var choice by remember { mutableStateOf(p.defaultChoice) }
    Column(RowInset) {
        Note("Used for new links. You can still pick another one when adding a link.")
        FieldLabel("Quality", Modifier.padding(top = Space.L))
        Actions(Modifier.padding(top = Space.S)) {
            Quality.entries.forEach { q -> OptionChip(q.label, choice.quality == q, { choice = choice.copy(quality = q); p.defaultChoice = choice }) }
        }
        if (choice.quality == Quality.AUDIO) {
            FieldLabel("Audio format", Modifier.padding(top = Space.L))
            Actions(Modifier.padding(top = Space.S)) {
                AudioFormat.entries.forEach { a -> OptionChip(a.label, choice.audio == a, { choice = choice.copy(audio = a); p.defaultChoice = choice }) }
            }
        }
    }
}

@Composable
internal fun SubtitlesSettings() {
    val p = Downloads.prefs
    var subs by remember { mutableStateOf(p.subs) }
    var autoSubs by remember { mutableStateOf(p.autoSubs) }
    var subLangs by remember { mutableStateOf(p.subLangs) }
    var embedSubs by remember { mutableStateOf(p.embedSubs) }
    var subFormat by remember { mutableStateOf(p.subFormat) }
    Column(RowInset) {
        SwitchRow("Download subtitles", subs, { subs = it; p.subs = it })
        if (subs) {
            SwitchRow("Include auto-generated", autoSubs, { autoSubs = it; p.autoSubs = it }, "Used when a video has no real subtitles.")
            SwitchRow("Embed in the video", embedSubs, { embedSubs = it; p.embedSubs = it }, "Off saves them as separate files next to the video.")
            TextSetting("Languages", subLangs, { subLangs = it; p.subLangs = it }, Modifier.padding(top = Space.S), mono = true,
                placeholder = "en.*", hint = "Separate with commas, for example en.*,de or all")
            FieldLabel("Convert to", Modifier.padding(top = Space.S))
            Actions(Modifier.padding(top = Space.S)) {
                SUB_FORMATS.forEach { (f, label) -> OptionChip(label, subFormat == f, { subFormat = f; p.subFormat = f }) }
            }
        }
    }
}

@Composable
internal fun SponsorBlockSettings() {
    val p = Downloads.prefs
    var sponsor by remember { mutableStateOf(p.sponsor) }
    var cats by remember { mutableStateOf(p.sponsorCats) }
    Column(RowInset) {
        Note("Uses community data to find sponsor reads and similar segments in YouTube videos.")
        FieldLabel("Segments found", Modifier.padding(top = Space.L))
        Actions(Modifier.padding(top = Space.S)) {
            SponsorMode.entries.forEach { m -> OptionChip(m.label, sponsor == m, { sponsor = m; p.sponsor = m }) }
        }
        if (sponsor != SponsorMode.OFF) {
            FieldLabel("Segment types", Modifier.padding(top = Space.L))
            Actions(Modifier.padding(top = Space.S)) {
                SPONSOR_CATEGORIES.forEach { (k, label) ->
                    OptionChip(label, k in cats, { cats = if (k in cats) cats - k else cats + k; p.sponsorCats = cats })
                }
            }
            if (cats.isEmpty()) Note("Pick at least one segment type, or SponsorBlock stays off.", Modifier.padding(top = Space.S))
        }
    }
}

@Composable
internal fun EmbedSettings() {
    val p = Downloads.prefs
    var meta by remember { mutableStateOf(p.embedMetadata) }
    var thumb by remember { mutableStateOf(p.embedThumbnail) }
    Column(RowInset) {
        SwitchRow("Metadata", meta, { meta = it; p.embedMetadata = it }, "Title, artist, date, description and chapters.")
        SwitchRow("Thumbnail", thumb, { thumb = it; p.embedThumbnail = it }, "Shows as cover art in music and video players.")
    }
}

/** The system file picker, flagged as not a "leave the app" so playing video doesn't jump into picture-in-picture. */
private object PickDocument : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION)
}

@Composable
internal fun CookiesSettings() {
    val notifier = rememberNotifier()
    val scope = rememberCoroutineScope()
    val hasCookies by Downloads.hasCookies.collectAsState()
    val pick = rememberLauncherForActivityResult(PickDocument) { uri ->
        if (uri != null) scope.launch {
            val err = withContext(Dispatchers.IO) { Downloads.importCookies(uri) }
            notifier.message(err ?: "Cookies imported.")
        }
    }
    Column {
        Note("Cookies let yt-dlp download as your signed-in account. Export cookies.txt from a desktop browser, then import it here. " +
            "Needed for age-restricted, members-only and \"confirm you're not a bot\" videos.", RowInset)
        SettingsRow("Status", value = SettingsModel.cookies(hasCookies))
        Actions(RowInset.padding(top = Space.S), spacing = Space.L) {
            OutlineKey(if (hasCookies) "Replace cookies.txt" else "Import cookies.txt", { pick.launch(arrayOf("text/plain", "*/*")) })
            if (hasCookies) TextKey("Remove cookies", { Downloads.removeCookies(); notifier.message("Cookies removed.") }, role = KeyRole.Destructive)
        }
    }
}

/** App update checks: one choice whose first option is Off (replaces the old switch plus frequency chips). */
@Composable
internal fun AppUpdatesSettings() {
    val p = Downloads.prefs
    var auto by remember { mutableStateOf(p.appAutoUpdate) }
    var every by remember { mutableIntStateOf(p.updateEveryHours) }
    Column(Modifier.selectableGroup()) {
        Note("How often YT-DLP GUI checks GitHub for a new app version. yt-dlp has its own update setting. You can always check by hand.", RowInset.padding(bottom = Space.S))
        SettingsModel.APP_UPDATE_OPTIONS.forEach { (label, hours) ->
            val selected = if (hours == null) !auto else auto && every == hours
            Row(
                Modifier.fillMaxWidth().heightIn(min = Space.Touch).selectable(selected, role = Role.RadioButton) {
                    if (hours == null) { auto = false; p.appAutoUpdate = false }
                    else { auto = true; every = hours; p.appAutoUpdate = true; p.updateEveryHours = hours }
                }.then(RowInset),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Palette.Signal, unselectedColor = Palette.Line))
                Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = Space.M))
            }
        }
    }
}

@Composable
internal fun AdvancedSettings(onReset: () -> Unit) {
    val p = Downloads.prefs
    val notifier = rememberNotifier()
    var playlist by remember { mutableStateOf(p.playlist) }
    var template by remember { mutableStateOf(p.template) }
    var rate by remember { mutableStateOf(p.rateLimit) }
    var retries by remember { mutableStateOf(p.retries) }
    var fragments by remember { mutableIntStateOf(p.fragments) }
    var proxy by remember { mutableStateOf(p.proxy) }
    var extra by remember { mutableStateOf(p.extraArgs) }
    var confirm by remember { mutableStateOf(false) }
    Column(RowInset) {
        FieldLabel("Playlist links")
        Note("For a video link that is also part of a playlist. Auto lets yt-dlp decide.")
        Actions(Modifier.padding(top = Space.S, bottom = Space.M)) {
            PlaylistMode.entries.forEach { m -> OptionChip(m.label, playlist == m, { playlist = m; p.playlist = m }) }
        }

        TextSetting("File name", template, { template = it; if (Args.validTemplate(it)) p.template = it.trim() }, mono = true,
            error = if (Args.validTemplate(template)) null else "Needs %(ext)s, and can't start with / or ..",
            hint = "yt-dlp output template. A / makes a folder inside Downloads › yt-dlp GUI.")
        Actions(Modifier.padding(top = Space.S, bottom = Space.M)) {
            TEMPLATES.forEachIndexed { i, t ->
                OptionChip(listOf("Title [ID]", "Title", "Channel/Title", "Playlist/Number - Title", "Date - Title")[i], template == t,
                    { template = t; p.template = t })
            }
        }

        TextSetting("Speed limit", rate, { rate = it; if (Args.validRate(it)) p.rateLimit = it.trim() }, mono = true, placeholder = "Unlimited",
            error = if (Args.validRate(rate)) null else "Use a number with K, M or G, for example 2M",
            hint = "Bytes per second, for example 2M or 500K. Leave blank for no limit.")
        TextSetting("Retries", retries, { retries = it; if (Args.validRetries(it)) p.retries = it.trim() }, Modifier.padding(top = Space.S),
            mono = true, placeholder = "10",
            error = if (Args.validRetries(retries)) null else "A whole number, or infinite", hint = "How often to retry a failed download.")

        FieldLabel("Parts downloaded at once", Modifier.padding(top = Space.M))
        Note("Can speed up streams that come in fragments.")
        Actions(Modifier.padding(top = Space.S, bottom = Space.M)) {
            listOf(1, 2, 4, 8).forEach { n -> OptionChip("$n", fragments == n, { fragments = n; p.fragments = n }, mono = true) }
        }

        TextSetting("Proxy", proxy, { proxy = it; p.proxy = it.trim() }, mono = true, placeholder = "None",
            hint = "For example socks5://127.0.0.1:9050 or http://host:port")
        TextSetting("Extra yt-dlp options", extra, { extra = it; p.extraArgs = it }, Modifier.padding(top = Space.S), mono = true,
            hint = "Passed to yt-dlp as is, for example --download-sections *1:00-2:30")

        Actions(Modifier.padding(top = Space.S)) { TextKey("Reset download options", { confirm = true }, role = KeyRole.Destructive) }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false }, containerColor = Palette.Raised2,
        title = { Text("Reset download options?") },
        text = { Text("Quality, subtitles, embedding, SponsorBlock and the advanced options go back to their defaults. Cookies, updates and history are kept.") },
        confirmButton = {
            TextKey("Reset options", {
                Downloads.prefs.resetDownloadOptions(); confirm = false; onReset(); notifier.message("Download options reset.")
            }, role = KeyRole.Destructive)
        },
        dismissButton = { TextKey("Cancel", { confirm = false }, role = KeyRole.Neutral) },
    )
}
