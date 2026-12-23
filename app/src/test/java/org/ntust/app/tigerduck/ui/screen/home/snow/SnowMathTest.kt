package org.ntust.app.tigerduck.ui.screen.home.snow

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * The fall's numbers and its lean, as the iPhone's `SnowfallView` (tigerduck-app#1241) and
 * tigerduck-app-android#957 give them: three depths, the wind, a gust on a 9 s sine, and 0.6 of
 * the phone's tilt toward the ground, clamped to 0.38 rad and eased.
 */
class SnowMathTest {

    private val delta = 1e-5f

    @Test
    fun `the three depths, dark and light, are the issue's`() {
        fun row(depth: SnowDepth) = listOf(depth.flakesPerSecond, depth.dpPerSecond, depth.scale, depth.alpha)

        assertEquals(
            listOf(listOf(12f, 26f, 0.08f, 0.35f), listOf(8f, 44f, 0.15f, 0.6f), listOf(2.5f, 78f, 0.28f, 0.9f)),
            Snow.depths(dark = true).map(::row),
        )
        assertEquals(
            listOf(listOf(12f, 26f, 0.08f, 0.5f), listOf(8f, 44f, 0.15f, 0.7f), listOf(2.5f, 78f, 0.22f, 0.8f)),
            Snow.depths(dark = false).map(::row),
        )
    }

    @Test
    fun `speed varies by 35 percent, size by 80, direction by 10 degrees either side`() {
        assertEquals(0.35f, Snow.SPEED_RANGE, 0f)
        assertEquals(0.8f, Snow.SIZE_RANGE, 0f)
        assertEquals((PI / 18).toFloat(), Snow.DIRECTION_RANGE, delta)
        assertEquals(48f, Snow.FLAKE_DP, 0f)
    }

    @Test
    fun `upright and calm, the fall leans 0_14 rad right, plus a 0_05 rad gust on a 9 s sine`() {
        assertEquals(0.14f, Snow.targetLean(seconds = 0.0, tilt = 0f), delta)
        assertEquals(0.19f, Snow.targetLean(seconds = 9.0 / 4, tilt = 0f), delta)
        assertEquals(0.14f, Snow.targetLean(seconds = 9.0 / 2, tilt = 0f), delta)
        assertEquals(0.09f, Snow.targetLean(seconds = 9.0 * 3 / 4, tilt = 0f), delta)
        assertEquals(0.19f, Snow.targetLean(seconds = 9.0 + 9.0 / 4, tilt = 0f), delta)
        val t = 1.3
        assertEquals((0.14 + 0.05 * sin(t * 2 * PI / 9)).toFloat(), Snow.targetLean(t, 0f), delta)
    }

    @Test
    fun `the phone's tilt adds 0_6 of itself, and the lean stops at 0_38 rad either way`() {
        assertEquals(0.14f + 0.6f * 0.3f, Snow.targetLean(seconds = 0.0, tilt = 0.3f), delta)
        assertEquals(0.14f - 0.6f * 0.3f, Snow.targetLean(seconds = 0.0, tilt = -0.3f), delta)
        assertEquals(0.38f, Snow.targetLean(seconds = 9.0 / 4, tilt = 1.2f), 0f)
        assertEquals(-0.38f, Snow.targetLean(seconds = 9.0 * 3 / 4, tilt = -1.5f), 0f)
    }

    @Test
    fun `tilt is atan2 of gravity's sideways part over its downward part plus 0_35`() {
        assertEquals(0f, Snow.tilt(right = 0f, down = 1f), 0f)
        assertEquals(atan2(0.5f, 0.8f + 0.35f), Snow.tilt(right = 0.5f, down = 0.8f), delta)
        assertEquals("upside down leans the same way", Snow.tilt(0.5f, 0.8f), Snow.tilt(0.5f, -0.8f), 0f)
        assertEquals(atan2(-0.6f, 0.35f), Snow.tilt(right = -0.6f, down = 0f), delta)
    }

    @Test
    fun `an upright phone has no tilt, and lying flat next to none`() {
        assertEquals(0f, Snow.screenTilt(0f, 9.81f, 0f, quarterTurns = 0), delta)
        assertEquals(0f, Snow.screenTilt(0f, 0f, 9.81f, quarterTurns = 0), delta)
        assertEquals(0f, Snow.screenTilt(0f, 0f, 0f, quarterTurns = 0), 0f)
    }

    /**
     * Android's gravity sensor reads up, the opposite of the iPhone's gravity, in the device's own
     * axes: the right edge lowered reads a negative x. The fall then leans toward that edge.
     */
    @Test
    fun `the right edge lowered leans the fall right, whichever way the screen is turned`() {
        val angle = 0.4f
        val side = 9.81f * sin(angle)
        val up = 9.81f * cos(angle)
        val expected = atan2(sin(angle), cos(angle) + 0.35f)

        // The screen's right edge lowered, in each of its four turns: the reading in device axes.
        assertEquals(expected, Snow.screenTilt(-side, up, 0f, quarterTurns = 0), delta)
        assertEquals(expected, Snow.screenTilt(up, side, 0f, quarterTurns = 1), delta)
        assertEquals(expected, Snow.screenTilt(side, -up, 0f, quarterTurns = 2), delta)
        assertEquals(expected, Snow.screenTilt(-up, -side, 0f, quarterTurns = 3), delta)
        assertEquals(-expected, Snow.screenTilt(side, up, 0f, quarterTurns = 0), delta)
    }

    @Test
    fun `the lean eases toward its target by 0_08 a thirtieth of a second, whatever the frame rate`() {
        assertEquals(0.08f, Snow.eased(lean = 0f, target = 1f, seconds = 1f / 30), delta)
        var at120 = 0f
        repeat(4) { at120 = Snow.eased(at120, 1f, 1f / 120) }
        assertEquals("four 120 Hz frames ease as one 30 Hz frame", 0.08f, at120, delta)
        assertEquals(1f - 0.92f.pow(30), Snow.eased(0f, 1f, 1f), delta)
        assertEquals("no time, no change", 0.2f, Snow.eased(0.2f, 1f, 0f), 0f)
        assertTrue("a long stall lands on the target, not past it", Snow.eased(0f, 1f, 600f) <= 1f)
    }

    @Test
    fun `the field covers the screen at the steepest lean`() {
        val w = 393f
        val h = 852f
        assertEquals(w * cos(0.38f) + h * sin(0.38f), Snow.fieldWidth(w, h), 1e-3f)
        assertEquals(w * sin(0.38f) + h * cos(0.38f), Snow.fieldHeight(w, h), 1e-3f)
    }

    @Test
    fun `flakes come per 393 dp of the field's width, capped at 2_2 phone widths, halved by battery saver`() {
        val far = Snow.depths(dark = true)[0]

        assertEquals(12f, Snow.birthRate(far, fieldWidthDp = 393f, powerSave = false), delta)
        assertEquals(24f, Snow.birthRate(far, fieldWidthDp = 786f, powerSave = false), delta)
        assertEquals("a large screen's density is capped", 12f * 2.2f, Snow.birthRate(far, 2000f, powerSave = false), delta)
        assertEquals(6f, Snow.birthRate(far, fieldWidthDp = 393f, powerSave = true), delta)
        assertEquals(12f * 2.2f / 2, Snow.birthRate(far, 2000f, powerSave = true), delta)
    }

    @Test
    fun `a dark page's flake is a soft dot of 236 242 255, a light page's a gray blue that fades out`() {
        fun rgb(r: Int, g: Int, b: Int, a: Float) = Color(r, g, b).copy(alpha = a)

        assertEquals(
            listOf(0f to rgb(236, 242, 255, 1f), 0.35f to rgb(236, 242, 255, 0.85f), 0.6f to rgb(236, 242, 255, 0.4f), 1f to rgb(236, 242, 255, 0f)),
            Snow.flakeStops(dark = true),
        )
        assertEquals(
            listOf(0f to rgb(172, 186, 208, 0.9f), 0.5f to rgb(182, 194, 214, 0.65f), 0.8f to rgb(194, 205, 222, 0.25f), 1f to rgb(194, 205, 222, 0f)),
            Snow.flakeStops(dark = false),
        )
    }

    @Test
    fun `a flake lives long enough for the slowest of its depth to cross the field`() {
        val near = Snow.depths(dark = true)[2]
        assertEquals((900f + 48f) / (78f * 0.65f), Snow.lifetime(near, fieldHeightDp = 900f), 1e-3f)
    }
}
