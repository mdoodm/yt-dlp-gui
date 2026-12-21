package io.github.mdoodm.ytdlpgui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareTest {
    @Test fun singleLinkWithYouTubeSubject() {
        val s = readShare("https://youtu.be/dQw4w9WgXcQ", "Watch \"Never Gonna Give You Up\" on YouTube", emptySet())
        assertEquals(listOf("https://youtu.be/dQw4w9WgXcQ"), s.fresh)
        assertEquals("Never Gonna Give You Up", s.title)
    }

    @Test fun browserSubjectIsThePageTitle() {
        assertEquals("A talk about Compose", titleHint("  A talk   about Compose "))
    }

    @Test fun subjectThatIsALinkOrEmptyGivesNoTitle() {
        assertNull(titleHint("https://example.com/v"))
        assertNull(titleHint(""))
        assertNull(titleHint(null))
        assertTrue(titleHint("x".repeat(300))!!.length <= 200)
    }

    @Test fun severalLinksSkipWhatIsAlreadyQueued() {
        val s = readShare("https://a.com/1 https://b.com/2\nhttps://c.com/3", "Some page", setOf("https://b.com/2"))
        assertEquals(3, s.links.size)
        assertEquals(listOf("https://a.com/1", "https://c.com/3"), s.fresh)
        assertNull(s.title)   // a title only describes a single link
    }

    @Test fun textWithoutLinks() {
        val s = readShare("just some words", null, emptySet())
        assertTrue(s.links.isEmpty())
        assertTrue(s.fresh.isEmpty())
    }
}
