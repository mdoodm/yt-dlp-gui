package io.github.mdoodm.ytdlpgui.ui

import io.github.mdoodm.ytdlpgui.AppRelease
import io.github.mdoodm.ytdlpgui.UpdateState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TabTest {
    @Test fun queueIsTheStartAndTheOnlyTabWithTheWordmark() {
        assertEquals(Tab.Queue, Tab.Start)
        assertEquals(listOf(Tab.Queue), Tab.entries.filter { it.showsWordmark })
    }

    @Test fun theNavLabelSaysQueueNotDownloads() {
        assertEquals(listOf("Queue", "History", "Settings"), Tab.entries.map { it.label })
    }

    @Test fun routesMapBackToTabs() {
        Tab.entries.forEach { assertEquals(it, Tab.of(it.route)) }
        assertEquals(Tab.Settings, Tab.of("settings/cookies"))
        assertEquals(Tab.History, Tab.of("history?x=1"))
        assertEquals(Tab.Queue, Tab.of(null))
        assertEquals(Tab.Queue, Tab.of("nowhere"))
    }

    @Test fun routesAreUnique() {
        assertEquals(Tab.entries.size, Tab.entries.map { it.route }.toSet().size)
    }

    @Test fun updateBannerOnQueueAndSettingsOnly() {
        assertTrue(Tab.Queue.showsUpdateBanner)
        assertTrue(Tab.Settings.showsUpdateBanner)
        assertFalse(Tab.History.showsUpdateBanner)
    }
}

class UpdateBannerTest {
    private val rel = AppRelease("android-v9.9.9", "9.9.9", "https://example/apk", "https://example/sums", "")

    @Test fun nothingForIdleCheckingOrUpToDate() {
        assertNull(updateBanner(UpdateState.Idle))
        assertNull(updateBanner(UpdateState.Checking))
        assertNull(updateBanner(UpdateState.UpToDate("1.2.0", 1L, manual = true)))
        assertNull(updateBanner(UpdateState.UpToDate("1.2.0", 1L, manual = false)))
    }

    @Test fun newsUsesSignalNotTheFailureColour() {
        listOf(UpdateState.Available(rel), UpdateState.Downloading(rel, 40), UpdateState.Ready(rel, File("x.apk"))).forEach {
            val b = assertNotNullAndGet(updateBanner(it))
            assertFalse("$it must not be shown as a failure", b.failed)
        }
    }

    @Test fun eachStateHasItsAction() {
        assertEquals(UpdateBanner.Action.Download, updateBanner(UpdateState.Available(rel))!!.action)
        assertEquals(UpdateBanner.Action.Install, updateBanner(UpdateState.Ready(rel, File("x.apk")))!!.action)
        assertNull(updateBanner(UpdateState.Downloading(rel, 3))!!.action)
        assertEquals(UpdateBanner.Action.Retry, updateBanner(UpdateState.Failed("Update failed: x", UpdateState.Failed.Stage.DOWNLOAD))!!.action)
    }

    @Test fun downloadingShowsClampedProgressAndCannotBeDismissed() {
        val b = updateBanner(UpdateState.Downloading(rel, 140))!!
        assertEquals(100, b.percent)
        assertFalse(b.dismissible)
        assertTrue(updateBanner(UpdateState.Available(rel))!!.dismissible)
    }

    @Test fun failureKeepsItsMessageAndFailColour() {
        val b = updateBanner(UpdateState.Failed("Could not check for updates: timeout", UpdateState.Failed.Stage.CHECK))!!
        assertTrue(b.failed)
        assertEquals("Could not check for updates: timeout", b.message)
    }

    @Test fun upToDateSnackbarOnlyForManualChecks() {
        assertEquals("You're up to date (1.2.0).", upToDateMessage(UpdateState.UpToDate("1.2.0", 1L, manual = true)))
        assertNull(upToDateMessage(UpdateState.UpToDate("1.2.0", 1L, manual = false)))
        assertNull(upToDateMessage(UpdateState.Available(rel)))
        assertNull(upToDateMessage(UpdateState.Failed("x")))
    }

    private fun <T> assertNotNullAndGet(v: T?): T { assertNotNull(v); return v!! }
}

class PlayerRulesTest {
    @Test fun screenStaysOnOnlyForPlayingVideo() {
        assertTrue(keepScreenOn(video = true, playing = true))
        assertFalse(keepScreenOn(video = true, playing = false))
        assertFalse(keepScreenOn(video = false, playing = true))
    }

    @Test fun collapseShrinksToNinetyPercentAndClamps() {
        assertEquals(1f, CollapseMotion.scale(0f), 0f)
        assertEquals(0.9f, CollapseMotion.scale(1f), 1e-6f)
        assertEquals(0.95f, CollapseMotion.scale(0.5f), 1e-6f)
        assertEquals(0.9f, CollapseMotion.scale(3f), 1e-6f)
        assertEquals(0f, CollapseMotion.drop(-1f), 0f)
        assertTrue(CollapseMotion.drop(1f) > 0f)
    }
}
