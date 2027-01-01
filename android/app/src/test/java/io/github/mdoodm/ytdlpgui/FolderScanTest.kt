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

    @Test fun listsMediaThePlayerCannotReadButNeverQueuesIt() {
        val out = FolderScan.entries(listOf(file(1, "old.wmv"), file(2, "book.m4b"), file(3, "c.mp4")), emptyList())
        assertEquals(listOf("c.mp4", "book.m4b", "old.wmv"), out.map { it.name })
        assertEquals(null, PlayQueue.build(out, -1))
        assertEquals(listOf(-3L), PlayQueue.build(out, -3)!!.items.map { it.id })
    }

    @Test fun relinksAFileIndexedAgainOrMoved() {
        val h = listOf(hist(100, "content://media/external/downloads/5", "a.mp4").copy(size = 1000),
            hist(101, "content://media/external/downloads/6", "b.mp4").copy(size = 1000))
        val files = listOf(file(15, "a.mp4"), file(16, "b.mp4", folder = "Download/Old/"))
        assertEquals(mapOf(100L to 15L, 101L to 16L), FolderScan.relink(files, h).mapValues { it.value.mediaId })
    }

    @Test fun neverRelinksToTheWrongFile() {
        val gone = hist(100, "content://media/external/downloads/5", "a.mp4").copy(size = 999)
        fun ids(files: List<FolderFile>, h: List<HistoryEntry> = listOf(gone), del: Set<Long> = emptySet()) = FolderScan.relink(files, h, del).keys
        assertTrue(ids(listOf(file(15, "a.mp4", folder = "Download/Other/"))).isEmpty())           // another size elsewhere
        assertTrue(ids(listOf(file(5, "a.mp4"), file(15, "a.mp4"))).isEmpty())                     // still listed
        assertTrue(ids(listOf(file(15, "a.mp4")), del = setOf(15)).isEmpty())                      // deleted here
        assertTrue(ids(listOf(file(15, "a.mp4")), listOf(hist(101, "content://media/external/downloads/15"), gone)).isEmpty())  // downloaded again
        val twins = listOf(file(15, "a.mp4", folder = "Download/X/"), file(16, "a.mp4", folder = "Download/Y/"))
        assertTrue(ids(twins, listOf(gone.copy(size = 1000))).isEmpty())                           // ambiguous
        assertEquals(1, ids(listOf(file(15, "a.mp4")), listOf(gone, gone.copy(id = 101))).size)    // one file, one entry
    }

    @Test fun accessLevels() {
        assertEquals(MediaAccess.Full, FolderScan.access(audio = true, video = true, selected = true))
        assertEquals(MediaAccess.Limited, FolderScan.access(audio = true, video = false, selected = true))
        assertEquals(MediaAccess.None, FolderScan.access(audio = true, video = false, selected = false))
    }

    @Test fun listsOnlyTheAppFolder() {
        val files = listOf("Download/", "Download/Old/", "Download/yt-dlp GUI 2/", "Download/yt-dlp GUI/", "Download/yt-dlp GUI/My list/")
            .mapIndexed { i, f -> file(i + 1L, "$i.mp4", folder = f) }
        assertEquals(setOf(-4L, -5L), FolderScan.entries(files, emptyList()).map { it.id }.toSet())
    }

    @Test fun folderMetaOfAFileThatMovedOut() {
        val zone = ZoneId.of("UTC"); val at = 1_734_134_400_000
        fun meta(folder: String) = HistoryFormat.folderMeta(hist(7, "content://m/7").copy(size = 2048, finishedAt = at, location = folder), at, zone, Locale.UK)
        assertEquals("2 KB, Downloads, Today", meta("Download"))
        assertEquals("2 KB, Downloads \u203a yt-dlp GUI 2, Today", meta("Download/yt-dlp GUI 2"))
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
