package io.github.mdoodm.ytdlpgui

import io.github.mdoodm.ytdlpgui.DeleteRules.Next
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteRulesTest {
    @Test fun deletedOrAlreadyGoneIsDone() {
        assertEquals(Next.Done, DeleteRules.afterDelete(1, stillThere = true, sdk = 29))
        assertEquals(Next.Done, DeleteRules.afterDelete(0, stillThere = false, sdk = 34))
    }

    @Test fun nothingDeletedAsksOnlyWhereTheSystemCan() {
        assertEquals(Next.AskSystem, DeleteRules.afterDelete(0, stillThere = true, sdk = 30))
        assertEquals(Next.Fail, DeleteRules.afterDelete(0, stillThere = true, sdk = 29))
    }

    @Test fun refusedDeleteAsksTheRightWay() {
        assertEquals(Next.AskSystem, DeleteRules.afterDenied(33, recoverable = true))
        assertEquals(Next.AskSystem, DeleteRules.afterDenied(30, recoverable = false))
        assertEquals(Next.AskThenRetry, DeleteRules.afterDenied(29, recoverable = true))
        assertEquals(Next.Fail, DeleteRules.afterDenied(29, recoverable = false))
    }

    @Test fun queueIndexesLastFirst() {
        assertEquals(listOf(3, 1), DeleteRules.queueIndexes(listOf("5", "-7", "9", "-7"), -7))
        assertEquals(emptyList<Int>(), DeleteRules.queueIndexes(listOf("5"), 6))
    }

    @Test fun stopsOnlyWhenTheDeletedFileIsPlayingLast() {
        assertTrue(DeleteRules.stopPlayer(playingId = 4, id = 4, hasNext = false))
        assertFalse(DeleteRules.stopPlayer(playingId = 4, id = 4, hasNext = true))
        assertFalse(DeleteRules.stopPlayer(playingId = 5, id = 4, hasNext = false))
        assertFalse(DeleteRules.stopPlayer(playingId = null, id = 4, hasNext = false))
    }
}
