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
        PlayWhenDone.request(9)
        assertEquals(9L, PlayWhenDone.take())
        assertNull(PlayWhenDone.take())
    }
}
