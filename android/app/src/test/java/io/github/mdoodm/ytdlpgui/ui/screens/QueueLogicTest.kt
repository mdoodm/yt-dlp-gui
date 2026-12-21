package io.github.mdoodm.ytdlpgui.ui.screens

import io.github.mdoodm.ytdlpgui.AudioFormat
import io.github.mdoodm.ytdlpgui.Choice
import io.github.mdoodm.ytdlpgui.ErrorAction
import io.github.mdoodm.ytdlpgui.Item
import io.github.mdoodm.ytdlpgui.Quality
import io.github.mdoodm.ytdlpgui.State
import io.github.mdoodm.ytdlpgui.Wait
import io.github.mdoodm.ytdlpgui.explain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueLogicTest {
    @Test fun everyErrorActionHasAFix() {
        ErrorAction.entries.forEach { assertTrue(fixFor(it).label.isNotBlank()) }
        assertEquals(FixKind.OpenCookies, fixFor(ErrorAction.ImportCookies).kind)
        assertEquals("Import cookies", fixFor(ErrorAction.ImportCookies).label)
        assertTrue(fixFor(ErrorAction.ImportCookies).alsoRetry)
        assertEquals(FixKind.Remove, fixFor(ErrorAction.None).kind)
        assertEquals(FixKind.UpdateYtDlp, fixFor(ErrorAction.UpdateYtDlp).kind)
        assertEquals(FixKind.ChooseQuality, fixFor(ErrorAction.ChooseLowerQuality).kind)
        assertEquals(FixKind.RestartEngine, fixFor(ErrorAction.RestartYtDlp).kind)
        assertEquals(FixKind.Retry, fixFor(ErrorAction.CheckConnection).kind)
        assertFalse(fixFor(ErrorAction.Retry).alsoRetry)   // no second Retry next to Retry
    }

    @Test fun signInErrorOffersImportCookies() {
        val e = explain("ERROR: [youtube] dQw4w9WgXcQ: Sign in to confirm you're not a bot. Use --cookies-from-browser")
        assertEquals("Import cookies", fixFor(e.action).label)
    }

    @Test fun downloadButtonNamesTheOutcome() {
        assertEquals("Download 1080p", downloadLabel(Choice(Quality.P1080), 1))
        assertEquals("Download MP3 audio", downloadLabel(Choice(Quality.AUDIO, AudioFormat.MP3), 1))
        assertEquals("Download 3 links", downloadLabel(Choice(Quality.P720), 3))
        assertEquals("Download", downloadLabel(Choice(), 0))
    }

    @Test fun groupsRunningFirstThenAttentionThenDone() {
        fun i(id: Long, s: State) = Item(id = id, url = "https://e.com/$id", state = s)
        val g = groupQueue(listOf(i(1, State.DONE), i(2, State.QUEUED), i(3, State.FAILED), i(4, State.RUNNING), i(5, State.STOPPED), i(6, State.DONE)))
        assertEquals(listOf(4L, 2L), g.downloading.map { it.id })
        assertEquals(listOf(5L, 3L), g.attention.map { it.id })
        assertEquals(listOf(6L, 1L), g.done.map { it.id })
    }

    @Test fun headersAndWaitingText() {
        assertEquals("Downloading 1 of 3", downloadingHeader(1, 2))
        assertEquals("3 waiting", downloadingHeader(0, 3))
        assertEquals("Waiting for yt-dlp", waitingText(Wait.ENGINE, 0))
        assertEquals("Waiting for Wi-Fi", waitingText(Wait.WIFI, 0))
        assertEquals("Waiting, next in line", waitingText(Wait.TURN, 1))
        assertEquals("Waiting, 2nd in line", waitingText(Wait.TURN, 2))
        assertEquals("Waiting", waitingText(null, 0))
        assertEquals(listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd"), listOf(1, 2, 3, 4, 11, 12, 13, 21, 22).map { ordinal(it) })
    }

    @Test fun parsesTheRunningStatus() {
        assertEquals(Progress(42, "01:23"), parseProgress("42.3%  ETA 01:23"))
        assertEquals(Progress(100, null), parseProgress("100.0%  ETA --:--"))
        assertNull(parseProgress("Starting…"))
        assertNull(parseProgress("[Merger] Merging formats"))
    }

    @Test fun hosts() {
        assertEquals("youtube.com", hostOf("https://www.youtube.com/watch?v=x"))
        assertEquals("youtube.com", hostOf("https://m.youtube.com/watch?v=x"))
        assertEquals("vimeo.com", hostOf("http://VIMEO.com:443/1"))
        assertEquals("not a link", hostOf("not a link"))
    }
}
