package io.github.mdoodm.ytdlpgui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryFilterTest {
    private fun e(id: Long, title: String?, name: String) =
        HistoryEntry(id, "https://x/$id", title, null, id, 1, name, "content://media/external/downloads/$id", "Download/yt-dlp GUI")

    private val list = listOf(
        e(1, "Big Buck Bunny", "Big Buck Bunny [abc].mp4"),
        e(2, "Lo-fi beats", "Lo-fi beats [def].opus"),
        e(3, null, "holiday_clip.MKV"),
        e(4, "Notes", "Notes.description"),
    )

    @Test fun nothingToFilterKeepsTheSameList() {
        assertSame(list, HistoryFilter.apply(list, "  ", KindFilter.All))
        assertFalse(HistoryFilter.active(" ", KindFilter.All))
        assertTrue(HistoryFilter.active("a", KindFilter.All))
        assertTrue(HistoryFilter.active("", KindFilter.Audio))
    }

    @Test fun matchesTitleOrFileNameIgnoringCase() {
        assertEquals(listOf(1L), HistoryFilter.apply(list, "bUnNy", KindFilter.All).map { it.id })
        assertEquals(listOf(2L), HistoryFilter.apply(list, "[DEF]", KindFilter.All).map { it.id })
        assertEquals(listOf(3L), HistoryFilter.apply(list, " holiday ", KindFilter.All).map { it.id })
        assertEquals(emptyList<Long>(), HistoryFilter.apply(list, "zzz", KindFilter.All).map { it.id })
    }

    @Test fun kindChipsKeepOrderAndSkipOtherFiles() {
        assertEquals(listOf(1L, 3L), HistoryFilter.apply(list, "", KindFilter.Video).map { it.id })
        assertEquals(listOf(2L), HistoryFilter.apply(list, "", KindFilter.Audio).map { it.id })
        assertEquals(emptyList<Long>(), HistoryFilter.apply(list, "bunny", KindFilter.Audio).map { it.id })
    }
}
