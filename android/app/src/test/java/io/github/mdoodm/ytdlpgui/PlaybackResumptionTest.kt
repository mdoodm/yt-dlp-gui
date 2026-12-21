package io.github.mdoodm.ytdlpgui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private fun item(id: Long, name: String) =
    HistoryEntry(id = id, url = "https://example.com/$id", title = "T$id", thumb = null, finishedAt = id, size = 1,
        name = name, uri = "content://media/external/downloads/$id", location = "Download/yt-dlp GUI")

/** Bluetooth or headset Play with nothing loaded restarts the item played last, inside a queue of the same kind. */
class PlaybackResumptionTest {
    @get:Rule val tmp = TemporaryFolder()
    private val history = listOf(item(3, "c.mp4"), item(2, "b.description"), item(1, "a.opus"))

    @Test fun resumesAtTheLastPlayedItem() {
        val q = PlayQueue.resume(history, 1)!!
        assertEquals(listOf(1L), q.items.map { it.id })   // audio only: the video is a different kind
        assertEquals(1L, q.items[q.start].id)
        assertEquals(listOf(3L), PlayQueue.resume(history, 3)!!.items.map { it.id })
    }

    @Test fun nothingToResume() {
        assertNull(PlayQueue.resume(history, null))
        assertNull(PlayQueue.resume(history, 99))   // removed from history since
        assertNull(PlayQueue.resume(history, 2))    // not playable
        assertNull(PlayQueue.resume(emptyList(), 1))
    }

    @Test fun lastPlayedSurvivesARestart() {
        val dir = tmp.newFolder()
        ResumePositions.init(dir)
        assertNull(ResumePositions.lastPlayed())
        ResumePositions.setLastPlayed(42)
        ResumePositions.init(dir)   // a new process reads it back
        assertEquals(42L, ResumePositions.lastPlayed())
    }
}
