package io.github.mdoodm.ytdlpgui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SleepTimerTest {
    private val t0 = 1_000_000L

    @Test fun choicesRoundTripThroughTheirMinutes() {
        SleepChoice.entries.forEach { assertEquals(it, SleepChoice.of(it.minutes)) }
        assertNull(SleepChoice.of(7))
        assertEquals(listOf("Off", "15 min", "30 min", "45 min", "1 hour", "End of this item"), SleepChoice.entries.map { it.label })
    }

    @Test fun startingAChoice() {
        assertEquals(Sleep.Off, SleepTimer.start(SleepChoice.OFF, t0))
        assertEquals(Sleep.EndOfItem, SleepTimer.start(SleepChoice.END_OF_ITEM, t0))
        assertEquals(Sleep.At(t0 + 30 * 60_000L, SleepChoice.MIN_30), SleepTimer.start(SleepChoice.MIN_30, t0))
        assertEquals(Sleep.At(t0 + 3_600_000L, SleepChoice.HOUR_1), SleepTimer.start(SleepChoice.HOUR_1, t0))
    }

    @Test fun remainingNeverGoesNegative() {
        val s = SleepTimer.start(SleepChoice.MIN_15, t0)
        assertEquals(15 * 60_000L, SleepTimer.remaining(s, t0))
        assertEquals(0L, SleepTimer.remaining(s, t0 + 20 * 60_000L))
        assertNull(SleepTimer.remaining(Sleep.Off, t0))
        assertNull(SleepTimer.remaining(Sleep.EndOfItem, t0))
    }

    @Test fun chipLabels() {
        assertEquals("Sleep timer", SleepTimer.label(Sleep.Off, t0))
        assertEquals("End of item", SleepTimer.label(Sleep.EndOfItem, t0))
        val s = Sleep.At(t0 + 24 * 60_000L + 13_000L, SleepChoice.MIN_30)
        assertEquals("Sleep 24:13", SleepTimer.label(s, t0))
        // Part seconds round up, so it reads 0:01 until it fires, not 0:00.
        assertEquals("Sleep 24:13", SleepTimer.label(s, t0 + 500))
        assertEquals("Sleep 0:01", SleepTimer.label(s, s.endsAtMs - 200))
        assertEquals("Sleep 1:00:00", SleepTimer.label(SleepTimer.start(SleepChoice.HOUR_1, t0), t0))
    }

    @Test fun spokenLabels() {
        assertEquals("Sleep timer, off", SleepTimer.spoken(Sleep.Off, t0))
        assertEquals("Sleep timer, end of this item", SleepTimer.spoken(Sleep.EndOfItem, t0))
        val s = Sleep.At(t0 + 24 * 60_000L + 13_000L, SleepChoice.MIN_30)
        assertEquals("Sleep timer, 25 minutes left", SleepTimer.spoken(s, t0))
        assertEquals("Sleep timer, 1 minute left", SleepTimer.spoken(s, s.endsAtMs - 60_000L))
        assertEquals("Sleep timer, less than a minute left", SleepTimer.spoken(s, s.endsAtMs - 59_000L))
    }

    @Test fun menuTicksTheCurrentChoice() {
        assertEquals(SleepChoice.OFF, SleepTimer.choice(Sleep.Off))
        assertEquals(SleepChoice.END_OF_ITEM, SleepTimer.choice(Sleep.EndOfItem))
        assertEquals(SleepChoice.MIN_45, SleepTimer.choice(SleepTimer.start(SleepChoice.MIN_45, t0)))
    }

    @Test fun fadesOutOverTheLastSeconds() {
        assertEquals(1f, SleepTimer.volume(60_000L), 0f)
        assertEquals(1f, SleepTimer.volume(SleepTimer.FADE_MS), 0f)
        assertEquals(0.5f, SleepTimer.volume(SleepTimer.FADE_MS / 2), 0.001f)
        assertEquals(0f, SleepTimer.volume(0), 0f)
        assertEquals(0f, SleepTimer.volume(-5), 0f)
    }

    @Test fun aTimeThatRanOutWhilePausedNeverPausesTheResumedPlayback() {
        val at = SleepTimer.start(SleepChoice.MIN_15, t0)
        val ends = t0 + 15 * 60_000L
        // Still counting down (including mid-fade): kept as it is.
        assertEquals(at, SleepTimer.onPlay(at, t0 + 60_000L))
        assertEquals(at, SleepTimer.onPlay(at, ends - 1))
        // Ran out while paused: dropped, rather than pausing the playback just started.
        assertEquals(Sleep.Off, SleepTimer.onPlay(at, ends))
        assertEquals(Sleep.Off, SleepTimer.onPlay(at, ends + 3_600_000L))
        // Other states don't depend on the clock.
        assertEquals(Sleep.Off, SleepTimer.onPlay(Sleep.Off, ends + 1))
        assertEquals(Sleep.EndOfItem, SleepTimer.onPlay(Sleep.EndOfItem, ends + 1))
    }

    @Test fun checksOftenOnlyWhileFading() {
        assertEquals(0L, SleepTimer.nextCheck(0))
        assertEquals(SleepTimer.FADE_STEP_MS, SleepTimer.nextCheck(3_000))
        assertEquals(40L, SleepTimer.nextCheck(40))
        // Wakes up just as the fade starts, and at least once a minute before that.
        assertEquals(10_000L, SleepTimer.nextCheck(SleepTimer.FADE_MS + 10_000))
        assertEquals(SleepTimer.MAX_WAIT_MS, SleepTimer.nextCheck(30 * 60_000L))
    }
}

class MiniLayoutTest {
    @Test fun neverUnderTouchSizeNorOverACap() {
        assertEquals(MiniLayout.MIN_DP, MiniLayout.maxHeight(360f), 0f)    // a phone on its side
        assertEquals(MiniLayout.MAX_DP, MiniLayout.maxHeight(800f), 0f)
        assertEquals(MiniLayout.MAX_DP, MiniLayout.maxHeight(1200f), 0f)
        assertEquals(88f, MiniLayout.maxHeight(704f), 0f)
    }
}
