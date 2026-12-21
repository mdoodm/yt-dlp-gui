package io.github.mdoodm.ytdlpgui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale

/** Remove and Clear with Undo, and the History row text (day headers, metadata line). */
class HistoryUndoTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun e(id: Long, at: Long = 0, size: Long = 0, choice: String? = null) =
        HistoryEntry(id, "https://example.com/$id", "T$id", null, at, size, "f$id.mp4", "content://x/$id", "Download/yt-dlp GUI", choice)

    @Test fun removeReturnsEntryAndIndex() {
        val (left, r) = HistoryOps.remove(listOf(e(3), e(2), e(1)), 2)
        assertEquals(listOf(3L, 1L), left.map { it.id })
        assertEquals(Removed(e(2), 1), r)
    }

    @Test fun removeOfUnknownIdChangesNothing() {
        val list = listOf(e(1))
        val (left, r) = HistoryOps.remove(list, 9)
        assertSame(list, left)
        assertNull(r)
    }

    @Test fun restorePutsItBackInPlace() {
        val list = listOf(e(3), e(2), e(1))
        val (left, r) = HistoryOps.remove(list, 2)
        assertEquals(list, HistoryOps.restore(left, r!!))
    }

    @Test fun restoreClampsIndexAndSkipsDuplicates() {
        assertEquals(listOf(1L, 5L), HistoryOps.restore(listOf(e(1)), Removed(e(5), 7)).map { it.id })
        val list = listOf(e(5))
        assertSame(list, HistoryOps.restore(list, Removed(e(5), 0)))
    }

    @Test fun restoreKeepsTheCap() {
        val full = (1L..3L).map { e(it) }
        assertEquals(listOf(9L, 1L, 2L), HistoryOps.restore(full, Removed(e(9), 0), max = 3).map { it.id })
    }

    @Test fun restoreAllKeepsNewerDownloadsFirst() {
        val cleared = listOf(e(2), e(1))
        assertEquals(listOf(3L, 2L, 1L), HistoryOps.restoreAll(listOf(e(3)), cleared).map { it.id })
        assertEquals(listOf(2L, 1L), HistoryOps.restoreAll(listOf(e(2)), cleared).map { it.id })
    }

    @Test fun historyUndoIsSaved() {
        val dir = tmp.newFolder()
        History.init(dir)
        History.clear()
        History.add(e(1)); History.add(e(2)); History.add(e(3))
        val r = History.remove(2)!!
        History.init(dir)
        assertEquals(listOf(3L, 1L), History.entries.value.map { it.id })
        History.restore(r)
        History.init(dir)
        assertEquals(listOf(3L, 2L, 1L), History.entries.value.map { it.id })

        val old = History.clear()
        assertEquals(0, History.entries.value.size)
        History.restoreAll(old)
        History.init(dir)
        assertEquals(listOf(3L, 2L, 1L), History.entries.value.map { it.id })
        assertNull(History.remove(42))
    }

    private val zone = ZoneOffset.UTC
    private fun at(y: Int, mo: Int, d: Int, h: Int = 12, mi: Int = 0) = LocalDateTime.of(y, mo, d, h, mi).toInstant(zone).toEpochMilli()

    @Test fun dayLabels() {
        val now = at(2026, 12, 21, 9)
        assertEquals("Today", HistoryFormat.dayLabel(at(2026, 12, 21, 0, 1), now, zone, Locale.UK))
        assertEquals("Yesterday", HistoryFormat.dayLabel(at(2026, 12, 20, 23, 59), now, zone, Locale.UK))
        assertEquals("14 Dec", HistoryFormat.dayLabel(at(2026, 12, 14), now, zone, Locale.UK))
        assertEquals("3 Jan 2025", HistoryFormat.dayLabel(at(2025, 1, 3), now, zone, Locale.UK))
    }

    @Test fun metaLine() {
        val x = e(1, at = at(2026, 12, 21, 14, 2), size = 412L * 1024 * 1024, choice = "P720")
        assertEquals("412 MB, 720p, 14:02", HistoryFormat.meta(x, zone, Locale.UK))
        assertEquals("14:02", HistoryFormat.meta(x.copy(size = 0, choice = null), zone, Locale.UK))
    }

    @Test fun groupsConsecutiveDays() {
        val now = at(2026, 12, 21)
        val list = listOf(e(4, at(2026, 12, 21, 10)), e(3, at(2026, 12, 21, 8)), e(2, at(2026, 12, 20)), e(1, at(2026, 12, 1)))
        val g = HistoryFormat.groupByDay(list, now, zone, Locale.UK)
        assertEquals(listOf("Today", "Yesterday", "1 Dec"), g.map { it.first })
        assertEquals(listOf(4L, 3L), g[0].second.map { it.id })
    }
}
