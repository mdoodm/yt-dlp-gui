package io.github.mdoodm.ytdlpgui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

class FolderScanTest {
    private fun file(id: Long, name: String, modified: Long = id, folder: String = "Download/yt-dlp GUI/", col: String = "downloads") =
        FolderFile(id, name, folder, 1000, modified, "content://media/external/$col/$id")

    private fun hist(id: Long, uri: String, name: String = "a.mp4") =
        HistoryEntry(id, "https://x", "A", null, id, 1, name, uri, "Download/yt-dlp GUI")

    @Test fun skipsFilesHistoryListsWhicheverCollection() {
        val history = listOf(hist(1_700_000_000_000, "content://media/external/downloads/5"))
        val out = FolderScan.entries(listOf(file(5, "a.mp4", col = "video/media"), file(6, "b.mp4")), history)
        assertEquals(listOf(-6L), out.map { it.id })
    }

    @Test fun onlyPlayableOnceEachNewestFirst() {
        val out = FolderScan.entries(listOf(file(1, "a.srt"), file(2, "b.opus", 10), file(2, "b.opus", 10, col = "audio/media"),
            file(3, "c.mkv", 30), file(4, "notes.txt")), emptyList())
        assertEquals(listOf("c.mkv", "b.opus"), out.map { it.name })
        assertTrue(out.all { FolderScan.isFolderEntry(it) && it.url.isEmpty() })
        assertEquals("Download/yt-dlp GUI", out.first().location)
    }

    @Test fun folderEntriesQueueWithHistory() {
        val h = hist(1_700_000_000_000, "content://media/external/downloads/9", "h.mp4")
        val folder = FolderScan.entries(listOf(file(3, "c.mp4"), file(4, "d.mp3")), listOf(h))
        val q = PlayQueue.build(listOf(h) + folder, -3)!!
        assertEquals(listOf(h.id, -3L), q.items.map { it.id })
        assertEquals(1, q.start)
    }

    @Test fun folderMetaShowsSubfolder() {
        val zone = ZoneId.of("UTC")
        val at = 1_734_134_400_000 // 14 Dec 2024
        val e = FolderScan.entries(listOf(FolderFile(7, "x.mp3", "Download/yt-dlp GUI/My list/", 2048, at, "content://m/7")), emptyList()).single()
        assertEquals("2 KB, My list, 14 Dec 2024", HistoryFormat.folderMeta(e, at + 400L * 86_400_000, zone, Locale.UK))
        val top = e.copy(location = "Download/yt-dlp GUI")
        assertEquals("2 KB, Today", HistoryFormat.folderMeta(top, at, zone, Locale.UK))
    }
}
