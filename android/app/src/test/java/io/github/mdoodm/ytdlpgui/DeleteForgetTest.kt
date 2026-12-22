package io.github.mdoodm.ytdlpgui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What a deleted file leaves behind: no resume mark, no last-played mark, no folder row. */
class DeleteForgetTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun forgottenIdIgnoresLaterSaves() {
        val b = ResumeBook()
        b.update(1, 60_000, 600_000)
        b.update(2, 60_000, 600_000)
        assertTrue(b.forget(1))
        assertEquals(0, b.get(1))
        assertTrue(b.isForgotten(1))
        // The playback service saves the item it was playing after the delete: dropped.
        assertFalse(b.update(1, 90_000, 600_000))
        assertEquals(0, b.get(1))
        assertEquals(1, b.size)
        assertEquals(60_000, b.get(2))
        assertFalse(b.forget(3))  // nothing to drop, but still a tombstone
        assertFalse(b.update(3, 60_000, 600_000))
    }

    @Test fun positionsForgetClearsLastPlayedAndStaysCleared() {
        val dir = tmp.newFolder()
        ResumePositions.init(dir)
        ResumePositions.update(7, 60_000, 600_000)
        ResumePositions.setLastPlayed(7)
        ResumePositions.forget(7)
        assertNull(ResumePositions.lastPlayed())
        // Late saves from the service.
        ResumePositions.update(7, 90_000, 600_000)
        ResumePositions.setLastPlayed(7)
        assertNull(ResumePositions.lastPlayed())
        assertEquals(0, ResumePositions.get(7))
        ResumePositions.init(dir)   // a new process reads neither back
        assertNull(ResumePositions.lastPlayed())
        assertEquals(0, ResumePositions.get(7))
    }

    @Test fun forgetKeepsAnotherLastPlayed() {
        val dir = tmp.newFolder()
        ResumePositions.init(dir)
        ResumePositions.setLastPlayed(8)
        ResumePositions.forget(9)
        assertEquals(8L, ResumePositions.lastPlayed())
    }

    private fun file(id: Long, name: String, col: String = "downloads") =
        FolderFile(id, name, "Download/yt-dlp GUI/", 1000, id, "content://media/external/$col/$id")

    @Test fun deletedFilesStayOutOfScans() {
        val out = FolderScan.entries(listOf(file(5, "a.mp4"), file(6, "b.mp4")), emptyList(), gone = setOf(5L))
        assertEquals(listOf(-6L), out.map { it.id })
    }

    @Test fun withoutMatchesUriOrMediaId() {
        val list = FolderScan.entries(listOf(file(5, "a.mp4"), file(6, "b.mp4", col = "video/media"), file(7, "c.mp4")), emptyList())
        assertEquals(listOf(-7L, -5L), FolderScan.without(list, "content://media/external/video/media/6").map { it.id })
        assertEquals(listOf(-7L, -6L), FolderScan.without(list, "content://media/external/audio/media/5").map { it.id })
        assertEquals(3, FolderScan.without(list, "content://media/external/downloads/99").size)
        assertEquals(3, FolderScan.without(list, "not a uri").size)
    }

    @Test fun mediaIdIsTheLastSegment() {
        assertEquals(12L, FolderScan.mediaId("content://media/external/downloads/12"))
        assertNull(FolderScan.mediaId("content://media/external/downloads/x"))
    }
}
