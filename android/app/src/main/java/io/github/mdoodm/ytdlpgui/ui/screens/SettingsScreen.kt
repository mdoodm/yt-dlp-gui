package io.github.mdoodm.ytdlpgui.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.mdoodm.ytdlpgui.Downloads
import io.github.mdoodm.ytdlpgui.EngineState
import io.github.mdoodm.ytdlpgui.UpdateState
import io.github.mdoodm.ytdlpgui.Updater
import io.github.mdoodm.ytdlpgui.ui.Actions
import io.github.mdoodm.ytdlpgui.ui.KeyButton
import io.github.mdoodm.ytdlpgui.ui.Note
import io.github.mdoodm.ytdlpgui.ui.OptionChip
import io.github.mdoodm.ytdlpgui.ui.OutlineKey
import io.github.mdoodm.ytdlpgui.ui.Palette
import io.github.mdoodm.ytdlpgui.ui.SectionRule
import io.github.mdoodm.ytdlpgui.ui.SettingsGroup
import io.github.mdoodm.ytdlpgui.ui.SettingsRow
import io.github.mdoodm.ytdlpgui.ui.Space
import io.github.mdoodm.ytdlpgui.ui.SwitchRow
import io.github.mdoodm.ytdlpgui.ui.appType
import io.github.mdoodm.ytdlpgui.ui.screens.settings.ActionRow
import io.github.mdoodm.ytdlpgui.ui.screens.settings.AdvancedSettings
import io.github.mdoodm.ytdlpgui.ui.screens.settings.AppUpdatesSettings
import io.github.mdoodm.ytdlpgui.ui.screens.settings.CookiesSettings
import io.github.mdoodm.ytdlpgui.ui.screens.settings.EmbedSettings
import io.github.mdoodm.ytdlpgui.ui.screens.settings.NavRow
import io.github.mdoodm.ytdlpgui.ui.screens.settings.QualitySettings
import io.github.mdoodm.ytdlpgui.ui.screens.settings.RowInset
import io.github.mdoodm.ytdlpgui.ui.screens.settings.SettingsModel
import io.github.mdoodm.ytdlpgui.ui.screens.settings.SettingsSection
import io.github.mdoodm.ytdlpgui.ui.screens.settings.SponsorBlockSettings
import io.github.mdoodm.ytdlpgui.ui.screens.settings.SubScreenHeader
import io.github.mdoodm.ytdlpgui.ui.screens.settings.SubtitlesSettings
import io.github.mdoodm.ytdlpgui.ui.screens.settings.TopRow
import io.github.mdoodm.ytdlpgui.ui.screens.settings.SettingsList
import io.github.mdoodm.ytdlpgui.ui.rememberNotifier
import kotlinx.coroutines.delay

/**
 * The Settings tab: four groups plus Advanced at the top level, each detailed area on its own sub-screen.
 * Back from a sub-screen returns to the top level (handled here); back from the top level is the shell's (to the
 * Queue, with the predictive-back preview).
 *
 * [openSection] opens a sub-screen directly (the Queue's "Import cookies" passes [SettingsSection.Cookies]), and
 * [onSectionOpened] then tells the caller to clear its request, so it is applied once.
 */
@Composable
internal fun SettingsScreen(padding: PaddingValues, openSection: SettingsSection? = null, onSectionOpened: () -> Unit = {},
                            onSectionChanged: () -> Unit = {}) {
    var section by rememberSaveable { mutableStateOf(openSection) }
    // Lets the shell bring its collapsed app bar back, so a sub-screen never opens without its title.
    LaunchedEffect(section) { onSectionChanged() }
    LaunchedEffect(openSection) { if (openSection != null) { section = openSection; onSectionOpened() } }
    BackHandler(enabled = section != null) { section = null }
    // Bumped by "Reset download options" so every remembered value is read again from the prefs.
    var generation by remember { mutableIntStateOf(0) }
    // Saveable, so the top level keeps its scroll position across sub-screens, tab switches and screen off/on.
    val top = rememberLazyListState()
    key(generation) {
        val s = section
        if (s == null) TopLevel(padding, top) { section = it }
        else SubScreen(padding, s, onBack = { section = null }, onReset = { generation++ })
    }
}

@Composable
private fun SubScreen(padding: PaddingValues, section: SettingsSection, onBack: () -> Unit, onReset: () -> Unit) {
    // A fresh list per section, so each sub-screen opens at its top.
    key(section) {
        SettingsList(padding) {
            item { SubScreenHeader(section.title, onBack) }
            item {
                when (section) {
                    SettingsSection.Quality -> QualitySettings()
                    SettingsSection.Subtitles -> SubtitlesSettings()
                    SettingsSection.SponsorBlock -> SponsorBlockSettings()
                    SettingsSection.Embed -> EmbedSettings()
                    SettingsSection.Cookies -> CookiesSettings()
                    SettingsSection.AppUpdates -> AppUpdatesSettings()
                    SettingsSection.Advanced -> AdvancedSettings(onReset)
                }
            }
        }
    }
}

/** True while Android may stop this app in the background (battery optimisation on). Re-read on every resume. */
@Composable
private fun batteryOptimised(): Boolean {
    val ctx = LocalContext.current
    fun read(): Boolean { val pm = ctx.getSystemService(PowerManager::class.java); return pm != null && !pm.isIgnoringBatteryOptimizations(ctx.packageName) }
    // Read at once too, so the row doesn't pop in after the first frame and shift the list.
    var optimised by remember { mutableStateOf(read()) }
    LifecycleResumeEffect(ctx) {
        optimised = read()
        onPauseOrDispose { }
    }
    return optimised
}

@Composable
private fun TopLevel(padding: PaddingValues, state: androidx.compose.foundation.lazy.LazyListState, open: (SettingsSection) -> Unit) {
    val ctx = LocalContext.current
    val p = Downloads.prefs
    val hasCookies by Downloads.hasCookies.collectAsState()
    var parallel by remember { mutableIntStateOf(p.parallel) }
    var wifi by remember { mutableStateOf(p.wifiOnly) }
    var notify by remember { mutableStateOf(p.notify) }
    var askOnShare by remember { mutableStateOf(p.askOnShare) }
    var cleanLinks by remember { mutableStateOf(p.cleanLinks) }
    var auto by remember { mutableStateOf(p.autoUpdate) }
    val showBackground = batteryOptimised()

    SettingsList(padding, state) {
        SettingsModel.groups(showBackground).forEach { group ->
            item(key = group.title ?: "more") {
                SettingsGroup(null) {
                    // Heading start lines up with the 16 dp text inset of the rows below it.
                    group.title?.let { SectionRule(it, Modifier.padding(start = Space.M)) }
                    group.rows.forEach { row ->
                        when (row) {
                            TopRow.Quality -> NavRow("Default quality", p.defaultChoice.label, { open(SettingsSection.Quality) })
                            TopRow.Parallel -> Column(RowInset.padding(vertical = Space.S)) {
                                Text("Downloads at once", style = MaterialTheme.typography.bodyLarge)
                                Actions(Modifier.padding(top = Space.S)) {
                                    (1..3).forEach { n -> OptionChip("$n", parallel == n, { parallel = n; p.parallel = n }, mono = true) }
                                }
                            }
                            TopRow.WifiOnly -> Column(RowInset) {
                                SwitchRow("Wi-Fi only", wifi, { wifi = it; Downloads.setWifiOnly(it) }, "Wait for Wi-Fi or another unmetered network.")
                            }
                            TopRow.Notify -> Column(RowInset) { SwitchRow("Notify when downloads finish", notify, { notify = it; p.notify = it }) }
                            TopRow.AskOnShare -> Column(RowInset) {
                                SwitchRow("Ask for quality when sharing", askOnShare, { askOnShare = it; p.askOnShare = it },
                                    "When off, shared links are added at the default quality.")
                            }
                            TopRow.CleanLinks -> Column(RowInset) {
                                SwitchRow("Remove tracking from links", cleanLinks, { cleanLinks = it; p.cleanLinks = it },
                                    "Strips si=, utm_ and similar from links before downloading.")
                            }
                            TopRow.Subtitles -> NavRow("Subtitles", SettingsModel.subtitles(p.subs, p.autoSubs, p.subLangs), { open(SettingsSection.Subtitles) })
                            TopRow.SponsorBlock -> NavRow("SponsorBlock", SettingsModel.sponsorBlock(p.sponsor, p.sponsorCats), { open(SettingsSection.SponsorBlock) })
                            TopRow.Embed -> NavRow("Embed in file", SettingsModel.embed(p.embedMetadata, p.embedThumbnail), { open(SettingsSection.Embed) })
                            TopRow.Cookies -> NavRow("Cookies", SettingsModel.cookies(hasCookies), { open(SettingsSection.Cookies) })
                            TopRow.Background -> SettingsRow(
                                "Allow background downloads",
                                supporting = "Your phone may pause downloads when the screen is off." +
                                    if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) " On Samsung, set battery use to Unrestricted." else "",
                                onClick = {
                                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION))
                                },
                            )
                            TopRow.YtDlp -> YtDlpRow()
                            TopRow.YtDlpAuto -> Column(RowInset) { SwitchRow("Update yt-dlp automatically", auto, { auto = it; p.autoUpdate = it }) }
                            TopRow.App -> AppRow()
                            TopRow.AppUpdates -> NavRow("App updates", SettingsModel.appUpdates(p.appAutoUpdate, p.updateEveryHours), { open(SettingsSection.AppUpdates) })
                            TopRow.Advanced -> NavRow("Advanced", null, { open(SettingsSection.Advanced) },
                                supporting = "Playlists, file names, speed limit, retries, proxy and extra yt-dlp options.")
                        }
                    }
                }
            }
        }
        item(key = "footer") { Note("Files are saved in Downloads › yt-dlp GUI.", Modifier.padding(horizontal = Space.L, vertical = Space.M)) }
    }
}

/** A clock that ticks every minute, so "Checked 5 minutes ago" stays true while Settings is open. */
@Composable
private fun minuteClock(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); now = System.currentTimeMillis() } }
    return now
}

/** yt-dlp, the download engine: version, inline progress while updating, and an update error as a note (the old version still works). */
@Composable
private fun YtDlpRow() {
    val state by Downloads.engineState.collectAsState()
    val s = state
    val version = when (s) {
        is EngineState.Ready -> s.version
        is EngineState.Updating -> s.version
        else -> null
    }.let { SettingsModel.versionLine(it) }
    ActionRow(
        SettingsModel.ENGINE_TITLE,
        action = {
            when (s) {
                is EngineState.Failed -> OutlineKey("Try again", { Downloads.updateNow() })
                else -> OutlineKey("Update now", { Downloads.updateNow() }, enabled = s is EngineState.Ready)
            }
        },
    ) {
        if (version != null) Text(version, style = MaterialTheme.appType.version, color = Palette.Ink2)
        when (s) {
            EngineState.Starting -> Note("Starting yt-dlp")
            is EngineState.Updating -> {
                Note("Updating yt-dlp", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = Space.XS), color = Palette.Signal, trackColor = Palette.Raised2)
            }
            is EngineState.Ready -> s.updateError?.let { Note("Couldn't update yt-dlp. ${it.title} The current version still works.") }
            is EngineState.Failed -> Note("yt-dlp didn't start. ${s.error.title}", color = Palette.Fail)
        }
    }
}

/** This app: version and the update status from [Updater.status]. Up to date is neutral, never the failure colour. */
@Composable
private fun AppRow() {
    val ctx = LocalContext.current
    val notifier = rememberNotifier()
    val status by Updater.status.collectAsState()
    val s = status
    val version = remember { SettingsModel.versionLine(Updater.currentVersion(ctx)) }
    val now = minuteClock()
    ActionRow(
        SettingsModel.APP_TITLE,
        action = {
            when (s) {
                is UpdateState.Available -> KeyButton("Download", { Updater.download(ctx, s.rel) })
                is UpdateState.Ready -> KeyButton("Install", {
                    if (Updater.canInstall(ctx)) Updater.install(ctx, s.file)
                    else notifier.message("To update, allow installs from YT-DLP GUI.", "Allow") { ctx.startActivity(Updater.allowInstallsIntent(ctx)) }
                })
                else -> OutlineKey("Check now", { Updater.check(ctx, manual = true) },
                    enabled = s !is UpdateState.Checking && s !is UpdateState.Downloading)
            }
        },
    ) {
        if (version != null) Text(version, style = MaterialTheme.appType.version, color = Palette.Ink2)
        val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        when (s) {
            UpdateState.Idle -> SettingsModel.ago(Downloads.prefs.lastAppCheck, now)?.let { Note("Last checked $it") }
            UpdateState.Checking -> {
                Note("Checking for updates", live)
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = Space.XS), color = Palette.Signal, trackColor = Palette.Raised2)
            }
            is UpdateState.UpToDate -> Note(SettingsModel.appUpToDate(SettingsModel.ago(s.checkedAt, now)), live)
            is UpdateState.Available -> Note(SettingsModel.appAvailable(s.rel.version), live)
            is UpdateState.Downloading -> {
                Note(SettingsModel.appDownloading(s.rel.version), live)
                LinearProgressIndicator({ s.percent / 100f }, Modifier.fillMaxWidth().padding(top = Space.XS), color = Palette.Signal, trackColor = Palette.Raised2)
            }
            is UpdateState.Ready -> Note(SettingsModel.appReady(s.rel.version), live)
            is UpdateState.Failed -> Note(s.message, live, color = Palette.Fail)
        }
    }
}
