package io.github.mdoodm.ytdlpgui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueEditTest {
    private fun item(id: Long, state: State = State.QUEUED, choice: Choice = Choice()) = Item(id = id, url = "https://e.com/$id", state = state, choice = choice)

    private val list = listOf(
        item(1, State.DONE), item(2, State.RUNNING), item(3, State.DONE, Choice(Quality.P720)), item(4, State.FAILED), item(5, State.DONE),
    )

    @Test fun removeOneThenUndoPutsItBackInPlace() {
        val (rest, removal) = QueueEdit.take(list) { it.id == 3L }
        assertEquals(listOf(1L, 2L, 4L, 5L), rest.map { it.id })
        assertEquals(1, removal.size)
        val back = QueueEdit.putBack(rest, removal)
        assertEquals(list, back)
        assertEquals(Choice(Quality.P720), back[2].choice)
    }

    @Test fun clearFinishedThenUndoRestoresOrder() {
        val (rest, removal) = QueueEdit.take(list) { it.state == State.DONE }
        assertEquals(listOf(2L, 4L), rest.map { it.id })
        assertEquals(listOf(0, 2, 4), removal.entries.map { it.first })
        assertEquals(list, QueueEdit.putBack(rest, removal))
    }

    @Test fun undoAfterTheQueueChangedClampsAndSkipsDuplicates() {
        val (rest, removal) = QueueEdit.take(list) { it.id == 5L }
        val shorter = rest.filter { it.id == 1L }          // other rows went meanwhile
        val back = QueueEdit.putBack(shorter, removal)
        assertEquals(listOf(1L, 5L), back.map { it.id })
        // Undo twice adds nothing the second time.
        assertEquals(back, QueueEdit.putBack(back, removal))
    }

    @Test fun reviveAdjustsRestoredRows() {
        val (rest, removal) = QueueEdit.take(list) { it.id == 2L }
        val back = QueueEdit.putBack(rest, removal) { if (it.state == State.RUNNING) it.copy(state = State.QUEUED, progress = 0f) else it }
        assertEquals(State.QUEUED, back.first { it.id == 2L }.state)
        assertEquals(1, back.indexOfFirst { it.id == 2L })
    }

    @Test fun takingNothingIsEmpty() {
        val (rest, removal) = QueueEdit.take(list) { false }
        assertEquals(list, rest)
        assertTrue(removal.isEmpty())
        assertEquals(list, QueueEdit.putBack(list, removal))
    }
}

class FindLinksTest {
    @Test fun findsLinksInSharedText() {
        assertEquals(listOf("https://youtu.be/dQw4w9WgXcQ"), findLinks("Watch this: https://youtu.be/dQw4w9WgXcQ."))
        assertEquals(listOf("https://a.com/x", "http://b.org/y?z=1"), findLinks("https://a.com/x\nand (http://b.org/y?z=1), https://a.com/x"))
        assertTrue(findLinks("no links here, just youtube.com").isEmpty())
    }
}

class LinksToAddTest {
    private val text = "Watch https://youtu.be/dQw4w9WgXcQ?si=AbC and https://vimeo.com/5?fbclid=x, also https://example.com/a"

    @Test fun cleansEachLinkWhenOn() {
        assertEquals(
            listOf(NewLink("https://youtu.be/dQw4w9WgXcQ", true), NewLink("https://vimeo.com/5", true), NewLink("https://example.com/a", false)),
            linksToAdd(text, clean = true),
        )
    }

    @Test fun leavesLinksUntouchedWhenOff() {
        assertEquals(
            listOf(NewLink("https://youtu.be/dQw4w9WgXcQ?si=AbC", false), NewLink("https://vimeo.com/5?fbclid=x", false), NewLink("https://example.com/a", false)),
            linksToAdd(text, clean = false),
        )
    }

    @Test fun linksThatOnlyDifferInTrackingAreAddedOnce() {
        val two = "https://youtu.be/dQw4w9WgXcQ?si=A https://youtu.be/dQw4w9WgXcQ?si=B"
        assertEquals(listOf("https://youtu.be/dQw4w9WgXcQ"), linksToAdd(two, clean = true).map { it.url })
        assertEquals(2, linksToAdd(two, clean = false).size)
    }

    @Test fun snackbarText() {
        assertEquals("Removed tracking from 1 link.", trackingRemovedMessage(1))
        assertEquals("Removed tracking from 3 links.", trackingRemovedMessage(3))
    }

    @Test fun downloadedBeforeIgnoresTracking() {
        // Not a video link, so only cleaning makes these match.
        assertEquals(linkKey("https://www.youtube.com/playlist?list=PL1&si=A"), linkKey("https://youtube.com/playlist?list=PL1&si=B"))
        assertEquals(linkKey("https://example.com/v/1?utm_source=x"), linkKey("https://example.com/v/1"))
        assertTrue(linkKey("https://example.com/v/1?id=1") != linkKey("https://example.com/v/1?id=2"))
    }
}
