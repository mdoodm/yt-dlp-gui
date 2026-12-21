package io.github.mdoodm.ytdlpgui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Updater.status keeps "up to date" apart from failures; Updater.state shows what older screens always did. */
class UpdaterStateTest {
    private val rel = AppRelease("android-v9.9.9", "9.9.9", "https://example/apk", "https://example/sums", "")

    @Test fun manualUpToDateIsTheOldMessageInLegacyState() {
        val legacy = Updater.legacy(UpdateState.UpToDate("1.2.0", 1L, manual = true))
        assertTrue(legacy is UpdateState.Failed)
        assertEquals("You have the latest version (1.2.0).", (legacy as UpdateState.Failed).message)
        assertEquals(UpdateState.Failed.Stage.CHECK, legacy.stage)
    }

    @Test fun automaticUpToDateIsIdleInLegacyState() {
        assertSame(UpdateState.Idle, Updater.legacy(UpdateState.UpToDate("1.2.0", 1L, manual = false)))
    }

    @Test fun otherStatesPassThrough() {
        val states = listOf(UpdateState.Idle, UpdateState.Checking, UpdateState.Available(rel), UpdateState.Downloading(rel, 40),
            UpdateState.Ready(rel, File("x.apk")), UpdateState.Failed("Update failed: boom", UpdateState.Failed.Stage.DOWNLOAD))
        states.forEach { assertSame(it, Updater.legacy(it)) }
    }

    @Test fun failedKeepsItsOldConstructor() {
        assertEquals(UpdateState.Failed.Stage.OTHER, UpdateState.Failed("x").stage)
    }
}
