package io.github.mdoodm.ytdlpgui.ui.screens.settings

import io.github.mdoodm.ytdlpgui.SponsorMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsModelTest {
    @Test fun topLevelStaysSmall() {
        val rows = SettingsModel.groups(showBackground = true).flatMap { it.rows }
        // 14 plus the two sharing and link switches in Downloads: in-place switches, cheaper than another sub-screen.
        assertTrue("at most 16 rows, got ${rows.size}", rows.size <= 16)
        assertEquals(rows.size, rows.toSet().size)
        assertEquals(listOf("Downloads", "Extras", "Access", "About", null), SettingsModel.groups(false).map { it.title })
    }

    @Test fun sharingAndLinkSwitchesAreInDownloads() {
        val downloads = SettingsModel.groups(false).first { it.title == "Downloads" }.rows
        assertTrue(TopRow.AskOnShare in downloads)
        assertTrue(TopRow.CleanLinks in downloads)
        assertNull(SettingsModel.opens(TopRow.AskOnShare))
        assertNull(SettingsModel.opens(TopRow.CleanLinks))
    }

    @Test fun backgroundRowOnlyWhenOptimised() {
        assertTrue(TopRow.Background in SettingsModel.groups(true).flatMap { it.rows })
        assertFalse(TopRow.Background in SettingsModel.groups(false).flatMap { it.rows })
    }

    @Test fun everySectionIsReachableFromTheTopLevel() {
        val opened = SettingsModel.groups(false).flatMap { it.rows }.mapNotNull(SettingsModel::opens).toSet()
        assertEquals(SettingsSection.entries.toSet(), opened)
    }

    @Test fun summaries() {
        assertEquals("Off", SettingsModel.subtitles(false, true, "en.*"))
        assertEquals("On, en.*", SettingsModel.subtitles(true, false, "en.*"))
        assertEquals("On, de, with auto-generated", SettingsModel.subtitles(true, true, " de "))
        assertEquals("Off", SettingsModel.sponsorBlock(SponsorMode.OFF, setOf("sponsor")))
        assertEquals("Off (no segments picked)", SettingsModel.sponsorBlock(SponsorMode.MARK, emptySet()))
        assertEquals("Mark: Sponsor, Self-promotion", SettingsModel.sponsorBlock(SponsorMode.MARK, setOf("selfpromo", "sponsor")))
        assertEquals("Remove: Sponsor, Intro and 2 more", SettingsModel.sponsorBlock(SponsorMode.REMOVE, setOf("sponsor", "intro", "outro", "filler")))
        assertEquals("Metadata, thumbnail", SettingsModel.embed(true, true))
        assertEquals("Thumbnail", SettingsModel.embed(false, true))
        assertEquals("Off", SettingsModel.embed(false, false))
        assertEquals("Imported", SettingsModel.cookies(true))
        assertEquals("Not set", SettingsModel.cookies(false))
    }

    @Test fun appUpdatesIsOnePickerWithOff() {
        assertEquals("Off", SettingsModel.appUpdates(false, 168))
        assertEquals("Weekly", SettingsModel.appUpdates(true, 168))
        assertEquals("Every start", SettingsModel.appUpdates(true, 0))
        assertEquals("Every 6 hours", SettingsModel.appUpdates(true, 6))
        assertEquals("Off", SettingsModel.APP_UPDATE_OPTIONS.first().first)
    }

    @Test fun ago() {
        val now = 10_000_000_000L
        assertNull(SettingsModel.ago(0, now))
        assertEquals("just now", SettingsModel.ago(now - 5_000, now))
        assertEquals("1 minute ago", SettingsModel.ago(now - 60_000, now))
        assertEquals("5 minutes ago", SettingsModel.ago(now - 300_000, now))
        assertEquals("3 hours ago", SettingsModel.ago(now - 3 * 3_600_000, now))
        assertEquals("yesterday", SettingsModel.ago(now - 86_400_000, now))
        assertEquals("4 days ago", SettingsModel.ago(now - 4 * 86_400_000L, now))
        assertEquals("just now", SettingsModel.ago(now + 5_000, now))
    }

    @Test fun appAndEngineRowsSayWhichIsWhich() {
        assertEquals("YT-DLP GUI app", SettingsModel.APP_TITLE)
        assertEquals("yt-dlp (download engine)", SettingsModel.ENGINE_TITLE)
        assertEquals("Version 1.4.0", SettingsModel.versionLine("1.4.0"))
        assertEquals("Version 1.4.0", SettingsModel.versionLine("v1.4.0"))
        assertEquals("Version 2026.12.12", SettingsModel.versionLine("2026.12.12"))
        assertEquals("Version 2026.12.12", SettingsModel.versionLine("yt-dlp 2026.12.12"))
        assertNull(SettingsModel.versionLine(""))
        assertNull(SettingsModel.versionLine(null))
        assertNull(SettingsModel.versionLine("yt-dlp "))
    }

    @Test fun appNotesNameTheApp() {
        listOf(SettingsModel.appUpToDate("5 minutes ago"), SettingsModel.appAvailable("1.5.0"),
            SettingsModel.appDownloading("1.5.0"), SettingsModel.appReady("1.5.0")).forEach {
            assertTrue(it, it.contains("app", ignoreCase = true))
            assertFalse(it, it.contains("yt-dlp"))
        }
        assertEquals("The app is up to date. Checked just now.", SettingsModel.appUpToDate(null))
        assertEquals("App version 1.5.0 is available.", SettingsModel.appAvailable("1.5.0"))
    }
}
