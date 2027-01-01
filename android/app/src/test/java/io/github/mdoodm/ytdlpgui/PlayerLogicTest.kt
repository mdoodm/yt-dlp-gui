package io.github.mdoodm.ytdlpgui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private fun entry(id: Long, name: String, location: String = "Download/yt-dlp GUI") =
    HistoryEntry(id = id, url = "https://example.com/$id", title = "T$id", thumb = null, finishedAt = id, size = 1,
        name = name, uri = "content://media/external/downloads/$id", location = location)

class PlayQueueTest {
    private val history = listOf(
        entry(5, "newest.mp4"), entry(4, "song.opus"), entry(3, "notes.description"), entry(2, "clip.webm"), entry(1, "oldest.m4a"),
    )

    @Test fun queuesPlayableEntriesOfTheSameKindInHistoryOrder() {
        val q = PlayQueue.build(history, 2)!!
        assertEquals(listOf(5L, 2L), q.items.map { it.id })   // videos only
        assertEquals(1, q.start)
        assertEquals(2L, q.items[q.start].id)
    }

    @Test fun audioQueuesOnlyAudio() {
        // The reported bug: an MP3 ran on into the next history item, a video.
        val h = listOf(entry(4, "next.mp4"), entry(3, "song.mp3"), entry(2, "other.mkv"), entry(1, "older.flac"))
        val q = PlayQueue.build(h, 3)!!
        assertEquals(listOf(3L, 1L), q.items.map { it.id })
        assertEquals(0, q.start)
        assertEquals(listOf(4L, 2L), PlayQueue.build(h, 2)!!.items.map { it.id })
    }

    @Test fun firstAndLast() {
        assertEquals(0, PlayQueue.build(history, 5)!!.start)
        assertEquals(1, PlayQueue.build(history, 1)!!.start)
        assertEquals(0, PlayQueue.build(history, 4)!!.start)
    }

    @Test fun unknownOrUnplayableStartGivesNull() {
        assertNull(PlayQueue.build(history, 99))
        assertNull(PlayQueue.build(history, 3))
        assertNull(PlayQueue.build(emptyList(), 1))
    }

    @Test fun bigLibraryQueuesOnlyTheNeighbours() {
        val h = (1L..1000L).map { entry(it, "$it.mp4") }
        val q = PlayQueue.build(h, 500)!!
        assertEquals(PlayQueue.BEFORE + 1 + PlayQueue.AFTER, q.items.size)
        assertEquals(500L, q.items[q.start].id)
        assertEquals(0, PlayQueue.build(h, 1)!!.start)
        assertEquals(1000L, PlayQueue.build(h, 1000)!!.let { it.items[it.start].id })
    }

    @Test fun errorsSayWhatWentWrong() {
        assertEquals("Can't play \u201ca.mp4\u201d: this phone can't decode it.", PlayErrors.message("a.mp4", 4003, denied = false, skipped = false))
        assertEquals("Skipped \u201ca.mp4\u201d: it was moved or deleted.", PlayErrors.message("a.mp4", 2005, denied = false, skipped = true))
        assertTrue(PlayErrors.reason(2000, denied = true).contains("won't let"))
        assertNull(PlayErrors.partial("a.mp4", videoMissing = false, audioMissing = false))
        assertTrue(PlayErrors.partial("a.mp4", videoMissing = true, audioMissing = false)!!.contains("picture"))
    }

    @Test fun mediaKinds() {
        assertTrue(MediaKind.isVideo("a.MP4")); assertTrue(MediaKind.isVideo("a.b.mkv"))
        assertTrue(MediaKind.isAudio("a.opus")); assertTrue(MediaKind.isAudio("a.m4a"))
    }
}

class ResumeBookTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun keepsAPositionInTheMiddle() {
        val b = ResumeBook()
        assertTrue(b.update(1, 60_000, 600_000))
        assertEquals(60_000, b.get(1))
        assertFalse(b.update(1, 60_000, 600_000))   // unchanged
        assertEquals(0, b.get(2))
    }

    @Test fun nearTheStartOrTheEndStartsOver() {
        val b = ResumeBook()
        b.update(1, 60_000, 600_000)
        assertTrue(b.update(1, 3_000, 600_000)); assertEquals(0, b.get(1))
        b.update(1, 60_000, 600_000)
        assertTrue(b.update(1, 595_000, 600_000)); assertEquals(0, b.get(1))
        b.update(1, 60_000, 600_000)
        assertTrue(b.update(1, 590_000, 600_000)); assertEquals(0, b.get(1))   // 98 %
        assertFalse(b.update(2, 1_000, 600_000))
    }

    @Test fun unknownDurationStillKeeps() {
        val b = ResumeBook()
        b.update(1, 42_000, 0)
        assertEquals(42_000, b.get(1))
    }

    @Test fun finishClears() {
        val b = ResumeBook()
        b.update(1, 60_000, 600_000)
        assertTrue(b.finish(1)); assertEquals(0, b.get(1)); assertFalse(b.finish(1))
    }

    @Test fun dropsTheOldestWhenFull() {
        val b = ResumeBook(max = 2)
        b.update(1, 10_000, 0); b.update(2, 10_000, 0); b.update(1, 20_000, 0); b.update(3, 10_000, 0)
        assertEquals(2, b.size)
        assertEquals(0, b.get(2))            // 1 was touched again, so 2 was the oldest
        assertEquals(20_000, b.get(1)); assertEquals(10_000, b.get(3))
    }

    @Test fun roundTripAndBadInput() {
        val b = ResumeBook()
        b.update(7, 61_000, 0); b.update(1234567890123, 99_000, 0)
        val c = ResumeBook.decode(b.encode())
        assertEquals(61_000, c.get(7)); assertEquals(99_000, c.get(1234567890123))
        assertEquals(0, ResumeBook.decode("not json").size)
        assertEquals(1, ResumeBook.decode("""{"5":12000,"x":1,"6":"nope"}""").size)
    }

    @Test fun getAppliesTheRuleAgainForOldEntries() {
        // Written by an older version (no duration) and still near the start: starts at 0.
        assertEquals(0, ResumeBook.decode("""{"1":3000}""").get(1))
        assertEquals(42_000, ResumeBook.decode("""{"1":42000}""").get(1))
        // With a duration: 5 % of 10 min is 30 s, more than 10 s, so 575 s is too close to the end.
        assertEquals(0, ResumeBook.decode("""{"1":[575000,600000]}""").get(1))
        assertEquals(570_000, ResumeBook.decode("""{"1":[570000,600000]}""").get(1))
    }

    @Test fun durationSurvivesARoundTrip() {
        val b = ResumeBook()
        b.update(1, 60_000, 600_000)
        val c = ResumeBook.decode(b.encode())
        assertEquals(60_000, c.get(1))
        assertTrue(b.encode().contains("600000"))
    }

    @Test fun storePersistsToAFile() {
        val dir = tmp.newFolder()
        ResumePositions.init(dir)
        ResumePositions.update(3, 30_000, 300_000)
        ResumePositions.init(dir)
        assertEquals(30_000, ResumePositions.get(3))
        ResumePositions.finish(3)
        ResumePositions.init(dir)
        assertEquals(0, ResumePositions.get(3))
    }
}

class ResumeRuleTest {
    @Test fun tooEarlyStartsAtZero() {
        assertEquals(0, Resume.startAt(0, 600_000))
        assertEquals(0, Resume.startAt(4_999, 600_000))
        assertEquals(5_000, Resume.startAt(5_000, 600_000))
    }

    @Test fun longItemsUseFivePercentOfTheEnd() {
        // 10 min: the margin is 30 s.
        assertEquals(570_000, Resume.startAt(570_000, 600_000))
        assertEquals(0, Resume.startAt(570_001, 600_000))
    }

    @Test fun shortItemsUseTenSeconds() {
        // 3 min: 5 % is 9 s, so the 10 s margin wins.
        assertEquals(170_000, Resume.startAt(170_000, 180_000))
        assertEquals(0, Resume.startAt(171_000, 180_000))
        // Shorter than 15 s: nothing is both 5 s in and 10 s before the end.
        assertEquals(0, Resume.startAt(5_000, 14_000))
    }

    @Test fun unknownDurationOnlyChecksTheStart() {
        assertEquals(90_000, Resume.startAt(90_000, 0))
        assertEquals(90_000, Resume.startAt(90_000, -1))
        assertEquals(0, Resume.startAt(2_000, 0))
    }
}

class SidecarsTest {
    private val f = "Download/yt-dlp GUI/"
    private fun c(name: String, folder: String = f) = SubtitleCandidate(folder, name, "content://x/$name")

    @Test fun picksSubtitlesNamedAfterTheVideo() {
        val got = Sidecars.pick("Download/yt-dlp GUI", "Talk [abc].mp4", listOf(
            c("Talk [abc].en.srt"), c("Talk [abc].de.vtt"), c("Talk [abc].srt"), c("Talk [abc].pt-BR.ass"),
            c("Other [xyz].en.srt"), c("Talk [abc].en.lrc"), c("Talk [abc].mp4"),
        ))
        assertEquals(listOf("Talk [abc].srt", "Talk [abc].de.vtt", "Talk [abc].en.srt", "Talk [abc].pt-BR.ass"), got.map { it.name })
        assertEquals(listOf(null, "de", "en", "pt-BR"), got.map { it.lang })
        assertEquals(listOf("application/x-subrip", "text/vtt", "application/x-subrip", "text/x-ssa"), got.map { it.mime })
        assertEquals("Subtitles", got[0].label); assertEquals("en", got[2].label)
    }

    @Test fun onlyTheSameFolder() {
        val got = Sidecars.pick("Download/yt-dlp GUI/Channel", "Talk.mp4", listOf(
            c("Talk.en.srt"), c("Talk.fr.srt", "Download/yt-dlp GUI/Channel/"), c("Talk.it.srt", "Download/yt-dlp GUI/Channel/Sub/"),
        ))
        assertEquals(listOf("fr"), got.map { it.lang })
    }

    @Test fun doesNotTakeAnotherVideosSubtitles() {
        val got = Sidecars.pick(f, "Title.mp4", listOf(c("Title.part2.en.srt"), c("Title.part2.srt"), c("Title 2.en.srt"), c("Title.en.srt")))
        assertEquals(listOf("Title.en.srt"), got.map { it.name })
    }

    @Test fun subtitleExtensions() {
        assertTrue(Sidecars.isSubtitle("a.SRT")); assertTrue(Sidecars.isSubtitle("a.ttml"))
        assertFalse(Sidecars.isSubtitle("a.json3")); assertFalse(Sidecars.isSubtitle("a.mp4"))
    }
}

class TimeFmtTest {
    @Test fun clock() {
        assertEquals("0:00", TimeFmt.clock(0))
        assertEquals("0:07", TimeFmt.clock(7_900))
        assertEquals("12:34", TimeFmt.clock(754_000))
        assertEquals("1:02:03", TimeFmt.clock(3_723_000))
        assertEquals("--:--", TimeFmt.clock(-1))
        assertEquals("--:--", TimeFmt.clock(Long.MIN_VALUE + 1))   // Media3's C.TIME_UNSET
    }

    @Test fun speed() {
        assertEquals(listOf("0.5×", "0.75×", "1×", "1.25×", "1.5×", "1.75×", "2×"), TimeFmt.SPEEDS.map { TimeFmt.speed(it) })
    }
}
