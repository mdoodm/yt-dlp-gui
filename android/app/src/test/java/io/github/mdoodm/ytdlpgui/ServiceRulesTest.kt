package io.github.mdoodm.ytdlpgui

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ServiceNeededTest {
    private fun item(state: State, wait: Wait? = null, mobileDataOk: Boolean = false) =
        Item(id = 1, url = "https://e.com/1", state = state, wait = wait, mobileDataOk = mobileDataOk)

    @Test fun rowsWaitingOnlyForWifiAreIdle() {
        assertFalse(serviceNeeded(emptyList()))
        assertFalse(serviceNeeded(listOf(item(State.QUEUED, Wait.WIFI), item(State.DONE), item(State.STOPPED))))
    }

    @Test fun runningOrWaitingForATurnKeepsItGoing() {
        assertTrue(serviceNeeded(listOf(item(State.RUNNING))))
        assertTrue(serviceNeeded(listOf(item(State.QUEUED, Wait.TURN))))
        assertTrue(serviceNeeded(listOf(item(State.QUEUED, Wait.ENGINE))))
        assertTrue(serviceNeeded(listOf(item(State.QUEUED))))
        // "Download now on mobile data" was tapped: about to start even though it still says Wi-Fi.
        assertTrue(serviceNeeded(listOf(item(State.QUEUED, Wait.WIFI, mobileDataOk = true))))
    }
}

class HistoryIdTest {
    private fun entry(id: Long) = HistoryEntry(id, "u", null, null, 0, 0, "n.mp4", "content://x/$id", "Download/yt-dlp GUI")

    @Test fun neverReusesAnExistingId() {
        assertEquals(1_000L, firstHistoryId(1_000L, emptyList()))
        assertEquals(1_000L, firstHistoryId(1_000L, listOf(entry(5), entry(999))))
        // A previous run handed out ids past the clock (many downloads at once, or the clock went back).
        assertEquals(1_006L, firstHistoryId(1_000L, listOf(entry(1_005), entry(3))))
    }
}

class AtomicWriteTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun replacesTheFileAndLeavesNoTemporary() {
        val dir = tmp.newFolder()
        val f = File(dir, "queue.json")
        writeAtomically(f, "[1]")
        writeAtomically(f, "[1,2]")
        assertEquals("[1,2]", f.readText())
        assertEquals(listOf("queue.json"), dir.list()!!.toList())
    }
}

class ControllerAccessTest {
    @Test fun untrustedAppsGetTransportOnly() {
        val allowed = ControllerAccess.UNTRUSTED_COMMANDS
        assertTrue(Player.COMMAND_PLAY_PAUSE in allowed)
        assertTrue(Player.COMMAND_SEEK_TO_NEXT in allowed)
        listOf(
            Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA,
            Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_GET_TRACKS,
        ).forEach { assertFalse("command $it", it in allowed) }
    }
}

class FinishedNoteTest {
    @Test fun countsEveryDownloadSinceTheNotificationWasSeen() {
        // One download finishes and is notified; a second finishes later, before the first notification was seen.
        val first = FinishedNote.total(unseen = 0, batch = 1)
        assertEquals("1 download saved to Downloads/yt-dlp GUI", FinishedNote.text(first))
        val second = FinishedNote.total(unseen = first, batch = 1)
        assertEquals("2 downloads saved to Downloads/yt-dlp GUI", FinishedNote.text(second))
        // Seen or dismissed: counting starts again.
        assertEquals(3, FinishedNote.total(unseen = 0, batch = 3))
        assertEquals(1, FinishedNote.total(unseen = -4, batch = 1))
    }
}
