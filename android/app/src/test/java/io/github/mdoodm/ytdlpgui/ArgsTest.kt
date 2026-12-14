package io.github.mdoodm.ytdlpgui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArgsTest {
    private val dir = "/cache/dl/1"

    /** The value that follows [flag], or null when the flag is absent. */
    private fun List<String>.after(flag: String): String? = indexOf(flag).takeIf { it >= 0 }?.let { getOrNull(it + 1) }

    @Test fun defaultsMatchTheOldAndroidBehaviour() {
        val a = Args.build(DlOptions(), Choice(), dir)
        assertEquals(
            listOf("-o", "$dir/%(title).150B [%(id)s].%(ext)s", "--no-mtime", "--newline",
                "-f", "bv*+ba/b", "-S", "vcodec:h264,res,acodec:m4a", "--merge-output-format", "mp4",
                "--embed-metadata", "--no-playlist"),
            a,
        )
    }

    @Test fun videoHeightsUseTheDesktopFormatFilter() {
        for ((q, h) in listOf(Quality.P1080 to 1080, Quality.P720 to 720, Quality.P480 to 480, Quality.P360 to 360)) {
            val a = Args.build(DlOptions(), Choice(q), dir)
            assertEquals("bv*[height<=$h]+ba/b[height<=$h]", a.after("-f"))
            assertEquals("mp4", a.after("--merge-output-format"))
            assertFalse("-x" in a)
        }
    }

    @Test fun audioOnlyExtractsWithTheChosenFormat() {
        for (fmt in AudioFormat.entries) {
            val a = Args.build(DlOptions(), Choice(Quality.AUDIO, fmt), dir)
            assertEquals("ba/b", a.after("-f"))
            assertTrue("-x" in a)
            assertEquals(fmt.arg, a.after("--audio-format"))
            assertEquals("0", a.after("--audio-quality"))
            assertFalse("--merge-output-format" in a)
            assertFalse("-S" in a)
        }
    }

    @Test fun subtitlesOffAddNothing() {
        val a = Args.build(DlOptions(subs = false, autoSubs = true, subFormat = "srt"), Choice(), dir)
        assertTrue(a.none { it.contains("sub") })
    }

    @Test fun subtitlesEmbeddedInVideo() {
        val a = Args.build(DlOptions(subs = true, autoSubs = true, subLangs = "en.*,de", embedSubs = true, subFormat = "srt"), Choice(), dir)
        assertTrue("--write-subs" in a)
        assertTrue("--write-auto-subs" in a)
        assertTrue("--embed-subs" in a)
        assertEquals("en.*,de", a.after("--sub-langs"))
        assertEquals("srt", a.after("--convert-subs"))
    }

    @Test fun subtitlesAsSeparateFilesAndNeverEmbeddedInAudio() {
        val sep = Args.build(DlOptions(subs = true, embedSubs = false), Choice(), dir)
        assertTrue("--write-subs" in sep)
        assertFalse("--embed-subs" in sep)
        assertFalse("--write-auto-subs" in sep)
        assertNull(sep.after("--convert-subs"))
        val audio = Args.build(DlOptions(subs = true, embedSubs = true), Choice(Quality.AUDIO), dir)
        assertFalse("--embed-subs" in audio)
        assertTrue("--write-subs" in audio)
    }

    @Test fun blankSubtitleLanguagesFallBackToEnglish() {
        assertEquals("en.*", Args.build(DlOptions(subs = true, subLangs = "  "), Choice(), dir).after("--sub-langs"))
    }

    @Test fun embedding() {
        val none = Args.build(DlOptions(embedMetadata = false, embedThumbnail = false), Choice(), dir)
        assertFalse("--embed-metadata" in none)
        assertFalse("--embed-thumbnail" in none)
        val both = Args.build(DlOptions(embedMetadata = true, embedThumbnail = true), Choice(Quality.AUDIO), dir)
        assertTrue("--embed-metadata" in both)
        assertTrue("--embed-thumbnail" in both)
    }

    @Test fun sponsorBlockModes() {
        val cats = setOf("intro", "sponsor", "filler")
        assertTrue(Args.build(DlOptions(sponsor = SponsorMode.OFF, sponsorCats = cats), Choice(), dir).none { it.startsWith("--sponsorblock") })
        // Categories come out in the desktop's order, whatever order the set has.
        assertEquals("sponsor,intro,filler", Args.build(DlOptions(sponsor = SponsorMode.MARK, sponsorCats = cats), Choice(), dir).after("--sponsorblock-mark"))
        assertEquals("sponsor,intro,filler", Args.build(DlOptions(sponsor = SponsorMode.REMOVE, sponsorCats = cats), Choice(), dir).after("--sponsorblock-remove"))
        assertTrue(Args.build(DlOptions(sponsor = SponsorMode.REMOVE, sponsorCats = emptySet()), Choice(), dir).none { it.startsWith("--sponsorblock") })
        assertTrue(Args.build(DlOptions(sponsor = SponsorMode.MARK, sponsorCats = setOf("bogus")), Choice(), dir).none { it.startsWith("--sponsorblock") })
    }

    @Test fun playlistModes() {
        val single = Args.build(DlOptions(playlist = PlaylistMode.SINGLE), Choice(), dir)
        assertTrue("--no-playlist" in single); assertFalse("--yes-playlist" in single)
        val whole = Args.build(DlOptions(playlist = PlaylistMode.WHOLE), Choice(), dir)
        assertTrue("--yes-playlist" in whole); assertFalse("--no-playlist" in whole)
        val auto = Args.build(DlOptions(playlist = PlaylistMode.AUTO), Choice(), dir)
        assertFalse("--yes-playlist" in auto); assertFalse("--no-playlist" in auto)
    }

    @Test fun templates() {
        assertEquals("$dir/%(uploader)s/%(title).150B.%(ext)s", Args.build(DlOptions(template = TEMPLATES[2]), Choice(), dir).after("-o"))
        for (bad in listOf("", "  ", "/etc/%(title)s.%(ext)s", "../%(title)s.%(ext)s", "a//%(ext)s", "%(title)s")) {
            assertFalse(bad, Args.validTemplate(bad))
            assertEquals("$dir/${TEMPLATES[0]}", Args.build(DlOptions(template = bad), Choice(), dir).after("-o"))
        }
        TEMPLATES.forEach { assertTrue(it, Args.validTemplate(it)) }
    }

    @Test fun networkOptions() {
        val a = Args.build(DlOptions(rateLimit = " 2M ", retries = "3", fragments = 4, proxy = "socks5://127.0.0.1:9050"), Choice(), dir, cookies = "/files/cookies.txt")
        assertEquals("2M", a.after("-r"))
        assertEquals("3", a.after("-R"))
        assertEquals("4", a.after("-N"))
        assertEquals("socks5://127.0.0.1:9050", a.after("--proxy"))
        assertEquals("/files/cookies.txt", a.after("--cookies"))
        // Defaults (10 retries, one fragment) and invalid values are left out, as on the desktop.
        val d = Args.build(DlOptions(rateLimit = "fast", retries = "lots"), Choice(), dir)
        listOf("-r", "-R", "-N", "--proxy", "--cookies").forEach { assertFalse(it, it in d) }
        assertEquals("infinite", Args.build(DlOptions(retries = "infinite"), Choice(), dir).after("-R"))
    }

    @Test fun validators() {
        listOf("", "500K", "2M", "1.5m", "1G", "100000").forEach { assertTrue(it, Args.validRate(it)) }
        listOf("2MB", "M", "-1", "2 M", "fast").forEach { assertFalse(it, Args.validRate(it)) }
        listOf("", "0", "10", "infinite").forEach { assertTrue(it, Args.validRetries(it)) }
        listOf("-1", "ten", "1.5").forEach { assertFalse(it, Args.validRetries(it)) }
    }

    @Test fun extraArgumentsAreAppendedLast() {
        val a = Args.build(DlOptions(extraArgs = "--download-sections \"*1:00-2:30\" --no-part"), Choice(), dir)
        assertEquals(listOf("--download-sections", "*1:00-2:30", "--no-part"), a.takeLast(3))
    }

    @Test fun shellSplit() {
        assertEquals(emptyList<String>(), Args.split("   "))
        assertEquals(listOf("a", "b c", "d'e", "f\"g", "", "h i"), Args.split("""a "b c" "d'e" 'f"g' '' h\ i"""))
        assertEquals(listOf("--x", "a\\b"), Args.split("""--x 'a\b'"""))
        assertEquals(listOf("unterminated quote"), Args.split("\"unterminated quote"))
    }

    @Test fun networkArgsForTitleLookup() {
        assertEquals(emptyList<String>(), Args.network(DlOptions(), null))
        assertEquals(listOf("--proxy", "http://p:1", "--cookies", "/c"), Args.network(DlOptions(proxy = "http://p:1"), "/c"))
    }

    @Test fun cookiesFileDetection() {
        assertTrue(Args.looksLikeCookies("# Netscape HTTP Cookie File\n# comment\n"))
        assertTrue(Args.looksLikeCookies(".youtube.com\tTRUE\t/\tTRUE\t1999999999\tPREF\tf6=40000000"))
        assertFalse(Args.looksLikeCookies("<html><body>not cookies</body></html>"))
        assertFalse(Args.looksLikeCookies(""))
    }
}
