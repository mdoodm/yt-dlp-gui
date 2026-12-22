package io.github.mdoodm.ytdlpgui

import io.github.mdoodm.ytdlpgui.PlayWhenDone.Action
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayWhenDoneTest {
    private fun entry(id: Long, title: String? = "A talk", name: String = "a.mp4") =
        HistoryEntry(id, "https://example.com/v", title, null, 0, 1, name, "content://x/$id", "Download/yt-dlp GUI")

    @Test fun playsAtOnceOnlyWhileTheAppIsResumed() {
        assertEquals(Action.PlayNow, PlayWhenDone.decide(playable = true, appResumed = true, canNotify = true))
        assertEquals(Action.PlayNow, PlayWhenDone.decide(playable = true, appResumed = true, canNotify = false))
    }

    @Test fun inTheBackgroundItNotifiesInsteadOfPlaying() {
        assertEquals(Action.Notify, PlayWhenDone.decide(playable = true, appResumed = false, canNotify = true))
        assertEquals(Action.Nothing, PlayWhenDone.decide(playable = true, appResumed = false, canNotify = false))
    }

    @Test fun nothingPlayableDoesNothing() {
        assertEquals(Action.Nothing, PlayWhenDone.decide(playable = false, appResumed = true, canNotify = true))
        assertEquals(Action.Nothing, PlayWhenDone.decide(playable = false, appResumed = false, canNotify = true))
    }

    @Test fun offeredForOneLinkOnly() {
        assertTrue(PlayWhenDone.offered(1))
        assertFalse(PlayWhenDone.offered(0))
        assertFalse(PlayWhenDone.offered(3))
    }

    @Test fun oldQueueRowsLoadWithoutTheFlag() {
        assertFalse(PlayWhenDone.read(JSONObject("""{"id":1,"url":"https://example.com","state":"DONE"}""")))
        assertTrue(PlayWhenDone.read(JSONObject().put(PlayWhenDone.JSON_KEY, true)))
        assertFalse(PlayWhenDone.read(JSONObject().put(PlayWhenDone.JSON_KEY, false)))
    }

    @Test fun notificationNamesTheTitleOrTheFile() {
        assertEquals("Ready to play: A talk", PlayWhenDone.notificationText(entry(1)))
        assertEquals("Ready to play: a.mp4", PlayWhenDone.notificationText(entry(1, title = " ")))
        assertEquals("Ready to play: a.mp4", PlayWhenDone.notificationText(entry(1, title = null)))
    }

    @Test fun aRemovedEntryIsNotFound() {
        val list = listOf(entry(5), entry(6))
        assertEquals(6L, PlayWhenDone.find(6, list)?.id)
        assertNull(PlayWhenDone.find(7, list))
    }

    @Test fun onlyReadyToPlayIntentsCarryAnId() {
        assertEquals(42L, PlayWhenDone.historyId(PlayWhenDone.ACTION, 42))
        assertNull(PlayWhenDone.historyId(PlayWhenDone.ACTION, -1))
        assertNull(PlayWhenDone.historyId("android.intent.action.SEND", 42))
        assertNull(PlayWhenDone.historyId(null, 42))
    }

    @Test fun notificationIdsStayClearOfTheServiceOnes() {
        val id = PlayWhenDone.notificationId(1_766_000_123_456L)
        assertTrue(id >= 1000)
        assertTrue(id != DownloadService.ONGOING && id != DownloadService.FINISHED)
    }

    @Test fun takeIsOnce() {
        PlayWhenDone.request(9, at = 1234)
        assertEquals(PlayWhenDone.Request(9, 1234), PlayWhenDone.take())
        assertNull(PlayWhenDone.take())
    }

    @Test fun onlyARecentRequestPlaysByItself() {
        assertTrue(PlayWhenDone.fresh(at = 50_000, now = 50_000))
        assertTrue(PlayWhenDone.fresh(at = 50_000, now = 50_000 + PlayWhenDone.FRESH_MS))
        assertFalse(PlayWhenDone.fresh(at = 50_000, now = 50_001 + PlayWhenDone.FRESH_MS))
        assertFalse(PlayWhenDone.fresh(at = 50_000, now = 50_000 + 600_000))
        // A clock that went backwards (another boot) is never fresh.
        assertFalse(PlayWhenDone.fresh(at = 50_000, now = 10))
    }

    @Test fun offeredIdsAreCappedToTheNewest() {
        var set = emptySet<Long>()
        for (id in 1L..30L) set = PlayWhenDone.withOffered(set, id)
        assertEquals(PlayWhenDone.MAX_OFFERED, set.size)
        assertTrue(30L in set && 11L in set)
        assertFalse(10L in set)
        assertEquals(setOf(5L), PlayWhenDone.withOffered(setOf(5L), 5L))
    }

    @Test fun storedIdsParseLeniently() {
        assertEquals(setOf(1L, 42L), PlayWhenDone.parseOffered(setOf("1", "42", "x", "")))
        assertEquals(emptySet<Long>(), PlayWhenDone.parseOffered(null))
    }

    @Test fun switchAsksForThePermissionOrExplains() {
        val need = PlayWhenDone::switchNeed
        assertEquals(PlayWhenDone.SwitchNeed.Nothing, need(false, false, 34, false, true))
        assertEquals(PlayWhenDone.SwitchNeed.Nothing, need(true, true, 34, true, true))
        assertEquals(PlayWhenDone.SwitchNeed.AskPermission, need(true, false, 34, false, true))
        // Already asked (or refused for good): explain instead of asking again.
        assertEquals(PlayWhenDone.SwitchNeed.ShowNote, need(true, false, 34, false, false))
        // Permission granted but notifications switched off for the app, or no runtime permission before API 33.
        assertEquals(PlayWhenDone.SwitchNeed.ShowNote, need(true, false, 34, true, true))
        assertEquals(PlayWhenDone.SwitchNeed.ShowNote, need(true, false, 32, true, true))
    }
}
