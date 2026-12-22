package io.github.mdoodm.ytdlpgui.ui.screens.settings

import io.github.mdoodm.ytdlpgui.SPONSOR_CATEGORIES
import io.github.mdoodm.ytdlpgui.SponsorMode

/*
 * The Settings structure and its summary text. Pure Kotlin (no Android or Compose types), so JVM tests cover it.
 */

/** A Settings sub-screen. The shell can open one directly, e.g. Cookies from the Queue's "Import cookies". */
enum class SettingsSection(val title: String) {
    Quality("Default quality"),
    Subtitles("Subtitles"),
    SponsorBlock("SponsorBlock"),
    Embed("Embed in file"),
    Cookies("Cookies"),
    AppUpdates("App updates"),
    Advanced("Advanced"),
}

/** One row on the Settings top level. */
enum class TopRow { Quality, Parallel, WifiOnly, Notify, AskOnShare, CleanLinks, Subtitles, SponsorBlock, Embed, Cookies, Background, YtDlp, YtDlpAuto, App, AppUpdates, Advanced }

/** A titled group of top-level rows (title null for the ungrouped Advanced row). */
data class RowGroup(val title: String?, val rows: List<TopRow>)

object SettingsModel {
    /** The top level: four groups plus Advanced. [showBackground] is true while the app is battery-optimised. */
    fun groups(showBackground: Boolean): List<RowGroup> = listOf(
        RowGroup("Downloads", listOf(TopRow.Quality, TopRow.Parallel, TopRow.WifiOnly, TopRow.Notify, TopRow.AskOnShare, TopRow.CleanLinks)),
        RowGroup("Extras", listOf(TopRow.Subtitles, TopRow.SponsorBlock, TopRow.Embed)),
        RowGroup("Access", listOfNotNull(TopRow.Cookies, TopRow.Background.takeIf { showBackground })),
        RowGroup("About", listOf(TopRow.YtDlp, TopRow.YtDlpAuto, TopRow.App, TopRow.AppUpdates)),
        RowGroup(null, listOf(TopRow.Advanced)),
    )

    /** The sub-screen a row opens, or null when it is controlled in place. */
    fun opens(row: TopRow): SettingsSection? = when (row) {
        TopRow.Quality -> SettingsSection.Quality
        TopRow.Subtitles -> SettingsSection.Subtitles
        TopRow.SponsorBlock -> SettingsSection.SponsorBlock
        TopRow.Embed -> SettingsSection.Embed
        TopRow.Cookies -> SettingsSection.Cookies
        TopRow.AppUpdates -> SettingsSection.AppUpdates
        TopRow.Advanced -> SettingsSection.Advanced
        else -> null
    }

    /** "Off", or "On, en.*" (plus "with auto-generated"). */
    fun subtitles(on: Boolean, auto: Boolean, langs: String): String =
        if (!on) "Off" else listOfNotNull("On", langs.trim().ifEmpty { null }, "with auto-generated".takeIf { auto }).joinToString(", ")

    /** "Off", "Mark: Sponsor, Self-promotion", "Remove: Sponsor, Intro and 2 more". No segments picked means off. */
    fun sponsorBlock(mode: SponsorMode, cats: Set<String>): String {
        if (mode == SponsorMode.OFF) return "Off"
        val labels = SPONSOR_CATEGORIES.filterKeys { it in cats }.values.toList()
        if (labels.isEmpty()) return "Off (no segments picked)"
        val verb = if (mode == SponsorMode.MARK) "Mark" else "Remove"
        val list = if (labels.size <= 2) labels.joinToString(", ") else "${labels[0]}, ${labels[1]} and ${labels.size - 2} more"
        return "$verb: $list"
    }

    /** "Metadata, thumbnail", "Metadata", "Thumbnail" or "Off". */
    fun embed(metadata: Boolean, thumbnail: Boolean): String =
        listOfNotNull("metadata".takeIf { metadata }, "thumbnail".takeIf { thumbnail }).joinToString(", ")
            .replaceFirstChar { it.uppercase() }.ifEmpty { "Off" }

    /** The About rows' titles: named so the app's version is never mistaken for yt-dlp's, or the other way round. */
    const val APP_TITLE = "YT-DLP GUI app"
    const val ENGINE_TITLE = "yt-dlp (download engine)"

    /** "Version 1.4.0" from "1.4.0", "v1.4.0" or "yt-dlp 2026.12.12"; null when the version isn't known. */
    fun versionLine(raw: String?): String? {
        var v = raw?.trim()?.removePrefix("yt-dlp")?.trim().orEmpty()
        if (v.length > 1 && v[0] == 'v' && v[1].isDigit()) v = v.substring(1)
        return if (v.isEmpty()) null else "Version $v"
    }

    /** The app row's notes. Each says "app", so none of them can be read as being about yt-dlp. */
    fun appUpToDate(ago: String?): String = "The app is up to date. Checked ${ago ?: "just now"}."
    fun appAvailable(version: String): String = "App version $version is available."
    fun appDownloading(version: String): String = "Downloading app version $version"
    fun appReady(version: String): String = "App version $version is ready to install."

    fun cookies(imported: Boolean): String = if (imported) "Imported" else "Not set"

    /** App update check options; null hours means Off (automatic checks disabled). */
    val APP_UPDATE_OPTIONS: List<Pair<String, Int?>> =
        listOf("Off" to null, "Every start" to 0, "Daily" to 24, "Weekly" to 168, "Monthly" to 720)

    /** The App updates row value: "Off" when automatic checks are disabled, else the frequency. */
    fun appUpdates(auto: Boolean, everyHours: Int): String =
        if (!auto) "Off" else APP_UPDATE_OPTIONS.firstOrNull { it.second == everyHours }?.first ?: "Every $everyHours hours"

    /** "just now", "5 minutes ago", "3 hours ago", "2 days ago"; null when never checked. */
    fun ago(at: Long, now: Long): String? {
        if (at <= 0) return null
        val s = ((now - at) / 1000).coerceAtLeast(0)
        return when {
            s < 60 -> "just now"
            s < 3600 -> (s / 60).let { if (it == 1L) "1 minute ago" else "$it minutes ago" }
            s < 86_400 -> (s / 3600).let { if (it == 1L) "1 hour ago" else "$it hours ago" }
            else -> (s / 86_400).let { if (it == 1L) "yesterday" else "$it days ago" }
        }
    }
}
