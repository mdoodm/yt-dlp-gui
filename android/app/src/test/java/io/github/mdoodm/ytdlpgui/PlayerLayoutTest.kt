package io.github.mdoodm.ytdlpgui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sanity checks for the full player's sizing, without Compose: the media always fits its space at its aspect
 * ratio, and the controls always keep the room they need (or scroll inside their pane at a large font).
 */
class PlayerLayoutTest {
    private val eps = 0.01f

    // Rough heights in dp of the controls (title, meta, seek bar, transport, chips) and the top bar, from the kit
    // tokens: at 100 % and at 200 % font scale.
    private val controls1x = 330f
    private val controls2x = 560f
    private val topBar = 48f

    @Test fun ratios() {
        assertEquals(4f / 3, PlayerLayout.ratio(true, 640, 480), eps)
        assertEquals(16f / 9, PlayerLayout.ratio(true, 0, 0), eps)
        assertEquals(1f, PlayerLayout.ratio(false, 640, 480), eps)
        assertEquals(2.4f, PlayerLayout.ratio(true, 4000, 100), eps)
    }

    @Test fun fitKeepsTheRatioAndStaysInside() {
        for ((w, h, r) in listOf(Triple(840f, 700f, 4f / 3), Triple(328f, 200f, 16f / 9), Triple(1000f, 300f, 0.5f), Triple(500f, 500f, 1f))) {
            val s = PlayerLayout.fit(w, h, r)
            assertTrue(s.width <= w + eps && s.height <= h + eps)
            assertEquals(r, s.width / s.height, eps)
            assertTrue(s.width >= w - eps || s.height >= h - eps)   // touches one side: as large as it can be
        }
        assertEquals(PlayerLayout.Size(0f, 0f), PlayerLayout.fit(0f, 100f, 1f))
        assertEquals(PlayerLayout.Size(0f, 0f), PlayerLayout.fit(100f, -5f, 1f))
    }

    @Test fun wideWhenWiderThanTall() {
        assertTrue(PlayerLayout.isWide(1280f, 720f))
        assertFalse(PlayerLayout.isWide(411f, 891f))
        assertFalse(PlayerLayout.isWide(600f, 600f))
    }

    @Test fun sidePaneBounds() {
        assertEquals(440f, PlayerLayout.sidePane(1920f), eps)
        assertEquals(320f, PlayerLayout.sidePane(700f), eps)
        assertEquals(300f, PlayerLayout.sidePane(600f), eps)   // never more than half
    }

    /** The reported case: 1920×1080 landscape (1280×720 dp at 1.5×, or 1920×1080 dp at 1×) with a 4:3 video. */
    @Test fun landscape1080pFitsA43VideoBesideTheControls() {
        for ((w, h) in listOf(1280f to 720f, 1920f to 1080f)) {
            assertTrue(PlayerLayout.isWide(w, h))
            val pane = PlayerLayout.sidePane(w)
            val media = PlayerLayout.fit(w - pane - 16f, h - 16f, 4f / 3)
            assertTrue(media.height <= h)
            assertTrue(media.width + pane <= w)
            // The controls pane is the full height, so at 100 % font it needs no scrolling.
            assertTrue(topBar + controls1x <= h)
        }
    }

    @Test fun portraitControlsAlwaysFitAt100Percent() {
        // A 411×891 dp phone less bars (~800 dp), media area 379 dp wide.
        val w = 379f; val h = 800f - topBar
        for (r in listOf(16f / 9, 4f / 3, 1f, 9f / 16, 0.5f)) {
            assertTrue(controls1x <= PlayerLayout.portraitControlsMax(w, h, r))   // not squeezed, so no scrolling
            val media = PlayerLayout.portraitMedia(w, h, controls1x, r)
            assertTrue(media.height + controls1x <= h + eps)
            assertTrue(media.width <= w + eps)
            assertEquals(r, media.width / media.height, eps)
        }
    }

    @Test fun portraitAtLargeFontKeepsSomeMediaAndScrollsTheControls() {
        val w = 379f; val h = 640f - topBar   // a small phone
        val r = 9f / 16                        // a tall video would like all of the height
        val max = PlayerLayout.portraitControlsMax(w, h, r)
        val min = PlayerLayout.portraitMinMedia(w, h, r)
        assertEquals(h * 0.25f, min, eps)
        assertTrue(controls2x > max)            // the controls scroll inside max
        val media = PlayerLayout.portraitMedia(w, h, max, r)
        assertEquals(min, media.height, eps)
        assertTrue(media.height + max <= h + eps)
    }

    @Test fun portraitMediaNeverOverflowsEvenIfControlsReportMore() {
        val media = PlayerLayout.portraitMedia(379f, 600f, 10_000f, 16f / 9)
        assertTrue(media.height > 0f)
        assertTrue(media.height <= 600f)
    }
}
