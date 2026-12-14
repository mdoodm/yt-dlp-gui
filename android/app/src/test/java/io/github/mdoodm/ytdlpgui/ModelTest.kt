package io.github.mdoodm.ytdlpgui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChoiceTest {
    @Test fun roundTrip() {
        ALL_CHOICES.forEach { assertEquals(it, Choice.decode(it.encode())) }
        assertEquals(10, ALL_CHOICES.size)
    }

    @Test fun readsTheOldPresetNames() {
        assertEquals(Choice(Quality.BEST), Choice.decode("BEST"))
        assertEquals(Choice(Quality.P1080), Choice.decode("P1080"))
        assertEquals(Choice(Quality.P720), Choice.decode("P720"))
        assertEquals(Choice(Quality.AUDIO, AudioFormat.MP3), Choice.decode("MP3"))
        assertEquals(Choice(Quality.AUDIO, AudioFormat.M4A), Choice.decode("M4A"))
    }

    @Test fun unknownValues() {
        assertNull(Choice.decode(null))
        assertNull(Choice.decode(""))
        assertNull(Choice.decode("P9000"))
        assertEquals(Choice(Quality.AUDIO, AudioFormat.MP3), Choice.decode("AUDIO:WAV"))
    }

    @Test fun labels() {
        assertEquals("720p", Choice(Quality.P720, AudioFormat.FLAC).label)
        assertEquals("Opus audio", Choice(Quality.AUDIO, AudioFormat.OPUS).label)
    }
}

class LinkKeyTest {
    @Test fun youtubeShapesShareOneKey() {
        val keys = listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://youtube.com/watch?v=dQw4w9WgXcQ&t=42",
            "https://m.youtube.com/watch?feature=share&v=dQw4w9WgXcQ", "https://youtu.be/dQw4w9WgXcQ?si=abc",
            "https://www.youtube.com/shorts/dQw4w9WgXcQ", "https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=RD",
        ).map { linkKey(it) }.toSet()
        assertEquals(setOf("youtube:dQw4w9WgXcQ"), keys)
        assertNotEquals(linkKey("https://youtu.be/dQw4w9WgXcQ"), linkKey("https://youtu.be/aaaaaaaaaaa"))
    }

    @Test fun otherSites() {
        assertEquals(linkKey("https://vimeo.com/123/"), linkKey("http://www.VIMEO.com/123#t=5"))
        assertNotEquals(linkKey("https://example.com/A"), linkKey("https://example.com/a"))
    }
}

class SizeTest {
    @Test fun formats() {
        assertEquals("0 B", fmtSize(0))
        assertEquals("1023 B", fmtSize(1023))
        assertEquals("1 KB", fmtSize(1024))
        assertEquals("1.50 MB", fmtSize(1536L * 1024))
        assertEquals("12.3 MB", fmtSize((12.3 * 1024 * 1024).toLong()))
        assertEquals("700 MB", fmtSize(700L * 1024 * 1024))
        assertEquals("1.40 GB", fmtSize((1.4 * 1024 * 1024 * 1024).toLong()))
    }
}

class HistoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun entry(id: Long, url: String = "https://youtu.be/dQw4w9WgXcQ", title: String? = "Title $id", thumb: String? = null) =
        HistoryEntry(id, url, title, thumb, finishedAt = 1_765_000_000_000 + id, size = 1234L * id, name = "file$id.mp4",
            uri = "content://media/external/downloads/$id", location = "Download/yt-dlp GUI", choice = "P720")

    @Test fun codecRoundTrip() {
        val list = listOf(entry(1, thumb = "https://i.ytimg.com/vi/x/hq.jpg"), entry(2, title = null), entry(3).copy(choice = null, location = "Download/yt-dlp GUI/Some channel"))
        assertEquals(list, HistoryCodec.decode(HistoryCodec.encode(list)))
    }

    @Test fun decodeIsForgiving() {
        assertEquals(emptyList<HistoryEntry>(), HistoryCodec.decode("not json"))
        assertEquals(emptyList<HistoryEntry>(), HistoryCodec.decode(""))
        // A broken entry is skipped, the rest survive; missing optional fields get defaults.
        val mixed = """[{"id":1},{"id":2,"url":"u","name":"n.mp4","uri":"content://x"}]"""
        val out = HistoryCodec.decode(mixed)
        assertEquals(1, out.size)
        assertEquals(HistoryEntry(2, "u", null, null, 0, 0, "n.mp4", "content://x", "Download/yt-dlp GUI", null), out[0])
    }

    @Test fun persistsAcrossRestarts() {
        val dir = tmp.newFolder()
        History.init(dir)
        History.clear()
        History.add(entry(1))
        History.add(entry(2, url = "https://vimeo.com/5"))
        assertEquals(listOf(2L, 1L), History.entries.value.map { it.id })   // newest first

        History.init(dir)   // as after an app restart
        assertEquals(listOf(entry(2, url = "https://vimeo.com/5"), entry(1)), History.entries.value)
        assertTrue(History.has("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertFalse(History.has("https://youtu.be/aaaaaaaaaaa"))

        History.remove(2)
        History.init(dir)
        assertEquals(listOf(1L), History.entries.value.map { it.id })
        assertFalse(History.has("https://vimeo.com/5"))

        History.clear()
        History.init(dir)
        assertTrue(History.entries.value.isEmpty())
    }

    @Test fun capsTheList() {
        History.init(tmp.newFolder())
        History.clear()
        repeat(History.MAX + 5) { History.add(entry(it.toLong())) }
        assertEquals(History.MAX, History.entries.value.size)
        assertEquals((History.MAX + 4).toLong(), History.entries.value.first().id)
    }
}
