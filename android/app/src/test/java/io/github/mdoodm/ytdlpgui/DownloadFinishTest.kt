package io.github.mdoodm.ytdlpgui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadFinishTest {
    private fun entry(id: Long, name: String) =
        HistoryEntry(id, "https://example.com/v", null, null, 0, 1, name, "content://x/$id", "Download/yt-dlp GUI")

    @Test fun printedTitleIsTheOnlyLine() {
        assertEquals("Me at the zoo", printedValue("Me at the zoo\n"))
        assertEquals("https://i.ytimg.com/vi/x/maxresdefault.jpg", printedValue("  https://i.ytimg.com/vi/x/maxresdefault.jpg \r\n\n"))
    }

    @Test fun missingOrSeveralPrintedValuesAreIgnored() {
        assertNull(printedValue(null))
        assertNull(printedValue(""))
        assertNull(printedValue("NA\n"))
        assertNull(printedValue("First video\nSecond video\n"))
    }

    @Test fun thePlayedFileIsTheFirstPlayableOne() {
        val l = listOf(entry(1, "a.srt.txt"), entry(2, "Part 1.mp4"), entry(3, "Part 2.mp4"))
        assertEquals(2L, firstPlayable(l)?.id)
        assertNull(firstPlayable(listOf(entry(4, "notes.txt"))))
    }

    @Test fun addingInReverseLeavesThePlayedFileOnTop() {
        val added = listOf(entry(1, "Part 1.mp4"), entry(2, "Part 2.mp4"), entry(3, "Part 3.mp4"))
        var history = emptyList<HistoryEntry>()
        added.asReversed().forEach { history = listOf(it) + history }   // what History.add does
        assertEquals(listOf(1L, 2L, 3L), history.map { it.id })
        assertEquals(history.first().id, firstPlayable(added)?.id)
    }
}
