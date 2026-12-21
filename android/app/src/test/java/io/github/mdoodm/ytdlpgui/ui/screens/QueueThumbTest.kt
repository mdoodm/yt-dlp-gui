package io.github.mdoodm.ytdlpgui.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

/** Every queue row gets a letter in place of a missing or failed thumbnail, never an empty box. */
class QueueThumbTest {
    @Test fun siteInitial() {
        assertEquals("Y", thumbInitial("https://www.youtube.com/watch?v=x", "Title"))
        assertEquals("V", thumbInitial("https://m.vimeo.com/1", null))
    }

    @Test fun pastedWithSpacesOrNotAWebAddress() {
        assertEquals("Y", thumbInitial("  \nhttps://youtube.com/watch?v=x", null))
        assertEquals("Y", thumbInitial("ytsearch:cats", null))
    }

    @Test fun fallsBackToTheTitleThenAQuestionMark() {
        assertEquals("T", thumbInitial("", "the title"))
        assertEquals("T", thumbInitial("://", "the title"))
        assertEquals("?", thumbInitial("  ", "  "))
        assertEquals("?", thumbInitial("", null))
    }
}
