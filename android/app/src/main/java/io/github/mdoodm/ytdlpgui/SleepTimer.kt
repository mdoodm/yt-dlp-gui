package io.github.mdoodm.ytdlpgui

/*
 * Pure logic behind the sleep timer, free of Android and Media3 types so the JVM tests cover it. The timer itself
 * runs in [PlaybackService]; times are on one monotonic clock (the service passes SystemClock.elapsedRealtime()).
 */

/** What the person picked in the sleep timer menu. [minutes] is sent to the service: 0 is off, -1 the end of the item. */
enum class SleepChoice(val label: String, val minutes: Int) {
    OFF("Off", 0),
    MIN_15("15 min", 15),
    MIN_30("30 min", 30),
    MIN_45("45 min", 45),
    HOUR_1("1 hour", 60),
    END_OF_ITEM("End of this item", -1);

    companion object {
        /** The choice for [minutes] as sent by [Playback]; null for any other number. */
        fun of(minutes: Int): SleepChoice? = entries.firstOrNull { it.minutes == minutes }
    }
}

/** The sleep timer's state. */
sealed interface Sleep {
    /** No timer. */
    data object Off : Sleep

    /** Pause at [endsAtMs] (monotonic clock), after fading out over the last [SleepTimer.FADE_MS]. */
    data class At(val endsAtMs: Long, val choice: SleepChoice) : Sleep

    /** Pause when the item playing now ends, instead of going on to the next. */
    data object EndOfItem : Sleep
}

object SleepTimer {
    /** The volume fades to nothing over this long before the timer pauses. */
    const val FADE_MS = 5_000L

    /** How often the service checks the timer while fading. */
    const val FADE_STEP_MS = 100L

    /** The longest the service waits between checks before the fade, so a clock change is noticed. */
    const val MAX_WAIT_MS = 60_000L

    /** The state after picking [choice] at [nowMs]. */
    fun start(choice: SleepChoice, nowMs: Long): Sleep = when (choice) {
        SleepChoice.OFF -> Sleep.Off
        SleepChoice.END_OF_ITEM -> Sleep.EndOfItem
        else -> Sleep.At(nowMs + choice.minutes * 60_000L, choice)
    }

    /** Milliseconds until [s] fires (never negative), or null when it doesn't fire at a set time. */
    fun remaining(s: Sleep, nowMs: Long): Long? = (s as? Sleep.At)?.let { (it.endsAtMs - nowMs).coerceAtLeast(0) }

    /**
     * The state once playback starts or resumes at [nowMs]. The countdown keeps running while paused, but a set time
     * that ran out while paused (the check can't run while the device sleeps) is dropped instead of pausing the
     * playback the person has just started; anything else is kept.
     */
    fun onPlay(s: Sleep, nowMs: Long): Sleep = if (s is Sleep.At && s.endsAtMs <= nowMs) Sleep.Off else s

    /** The choice to tick in the menu. */
    fun choice(s: Sleep): SleepChoice = when (s) {
        Sleep.Off -> SleepChoice.OFF
        Sleep.EndOfItem -> SleepChoice.END_OF_ITEM
        is Sleep.At -> s.choice
    }

    /** The chip's text: "Sleep timer", "Sleep 24:13" or "End of item". Seconds round up, so it never shows 0:00 early. */
    fun label(s: Sleep, nowMs: Long): String = when (s) {
        Sleep.Off -> "Sleep timer"
        Sleep.EndOfItem -> "End of item"
        is Sleep.At -> "Sleep " + TimeFmt.clock(roundUp(remaining(s, nowMs) ?: 0))
    }

    /** What TalkBack says for the chip: "Sleep timer, off", "Sleep timer, 25 minutes left", "Sleep timer, end of this item". Minutes round up. */
    fun spoken(s: Sleep, nowMs: Long): String = "Sleep timer, " + when (s) {
        Sleep.Off -> "off"
        Sleep.EndOfItem -> "end of this item"
        is Sleep.At -> {
            val left = remaining(s, nowMs) ?: 0
            val min = (left + 59_999) / 60_000
            when {
                left < 60_000 -> "less than a minute left"
                min == 1L -> "1 minute left"
                else -> "$min minutes left"
            }
        }
    }

    /** The player volume with [remainingMs] to go: full until the fade, then down to 0 in a straight line. */
    fun volume(remainingMs: Long): Float = when {
        remainingMs >= FADE_MS -> 1f
        remainingMs <= 0 -> 0f
        else -> remainingMs.toFloat() / FADE_MS
    }

    /** How long the service waits before the next check, with [remainingMs] to go. 0 means fire now. */
    fun nextCheck(remainingMs: Long): Long = when {
        remainingMs <= 0 -> 0
        remainingMs <= FADE_MS -> minOf(FADE_STEP_MS, remainingMs)
        else -> minOf(remainingMs - FADE_MS, MAX_WAIT_MS)
    }

    private fun roundUp(ms: Long) = (ms + 999) / 1000 * 1000
}
