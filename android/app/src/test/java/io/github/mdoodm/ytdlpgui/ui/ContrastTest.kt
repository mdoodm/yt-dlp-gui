package io.github.mdoodm.ytdlpgui.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow
import kotlin.math.roundToInt

/** WCAG 2.x contrast for the colour tokens: text 4.5:1 or better, component boundaries 3:1 or better. */
class ContrastTest {
    private fun channel(c: Float) = if (c <= 0.03928f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    private fun luminance(c: Color) = 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    private fun ratio(a: Color, b: Color): Double {
        val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    private val surfaces = mapOf("Ground" to Palette.Ground, "Raised" to Palette.Raised, "Raised2" to Palette.Raised2)
    private val text = mapOf(
        "Ink" to Palette.Ink, "Ink2" to Palette.Ink2, "Signal" to Palette.Signal,
        "Done" to Palette.Done, "Hold" to Palette.Hold, "Fail" to Palette.Fail,
    )

    private fun check(what: String, fg: Color, bg: Color, min: Double) {
        val r = ratio(fg, bg)
        assertTrue("$what is ${"%.2f".format(r)}:1, needs $min:1", r >= min)
    }

    @Test fun textTokensPassOnEverySurface() =
        text.forEach { (t, c) -> surfaces.forEach { (s, bg) -> check("$t on $s", c, bg, 4.5) } }

    @Test fun lineIsAVisibleBoundaryOnEverySurface() =
        surfaces.forEach { (s, bg) -> check("Line on $s", Palette.Line, bg, 3.0) }

    @Test fun reviewNumbersForLine() {
        assertEquals(4.23, ratio(Palette.Line, Palette.Ground), 0.01)
        assertEquals(3.71, ratio(Palette.Line, Palette.Raised), 0.01)
        assertEquals(3.30, ratio(Palette.Line, Palette.Raised2), 0.01)
    }

    @Test fun filledAndSelectedStates() {
        check("Ground on Signal (KeyButton)", Palette.Ground, Palette.Signal, 4.5)
        check("Ground on Fail (onError)", Palette.Ground, Palette.Fail, 4.5)
        check("Ink on SelectedFill (selected chip)", Palette.Ink, Palette.SelectedFill, 4.5)
        check("Signal border vs Raised (selected chip)", Palette.Signal, Palette.Raised, 3.0)
        check("Signal border vs Ground (selected chip)", Palette.Signal, Palette.Ground, 3.0)
        check("Ink on FailFill (errorContainer)", Palette.Ink, Palette.FailFill, 4.5)
        check("SignalOnInk on Ink (inversePrimary)", Palette.SignalOnInk, Palette.Ink, 4.5)
        check("Raised on Ink (inverseOnSurface)", Palette.Raised, Palette.Ink, 4.5)
    }

    @Test fun selectedFillIsSignalAt28PercentOverRaised() {
        val mixed = Palette.Signal.copy(alpha = 0.28f).compositeOver(Palette.Raised)
        listOf(mixed.red to Palette.SelectedFill.red, mixed.green to Palette.SelectedFill.green, mixed.blue to Palette.SelectedFill.blue)
            .forEach { (a, b) -> assertEquals((b * 255).roundToInt().toDouble(), (a * 255).roundToInt().toDouble(), 1.0) }
    }

    @Test fun tagTextOnItsOwnTint() = (text - "Ink").forEach { (t, c) ->
        listOf("Raised" to Palette.Raised, "Ground" to Palette.Ground).forEach { (s, bg) ->
            check("$t tag on its 16 % tint over $s", c, c.copy(alpha = 0.16f).compositeOver(bg), 4.5)
        }
    }
}
