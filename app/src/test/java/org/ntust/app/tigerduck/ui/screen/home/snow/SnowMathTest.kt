package org.ntust.app.tigerduck.ui.screen.home.snow

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * The fall's look and the gravity it falls along, as the iPhone's `SnowfallView`
 * (tigerduck-app#1244, #1322) gives them: three depths, and gravity turned by the wind, a gust on a 9 s
 * sine and the phone's tilt toward the ground.
 */
class SnowMathTest {

    private val delta = 1e-5f

    @Test
    fun `the three depths look as the iPhone's, dark and light`() {
        fun row(look: SnowLook) = listOf(look.scale, look.alpha)

        assertEquals(listOf(listOf(0.075f, 0.3f), listOf(0.105f, 0.45f), listOf(0.14f, 0.6f)), Snow.looks(dark = true).map(::row))
        assertEquals(listOf(listOf(0.075f, 0.35f), listOf(0.105f, 0.5f), listOf(0.14f, 0.6f)), Snow.looks(dark = false).map(::row))
        assertEquals(48f, Snow.FLAKE_DP, 0f)
    }

    @Test
    fun `a flake's opacity is its depth's and its own, between 0_05 and 1`() {
        assertEquals(0.45f, Snow.alpha(SnowLook(0.08f, 0.35f), 0.1f), delta)
        assertEquals(1f, Snow.alpha(SnowLook(0.28f, 0.9f), 0.2f), 0f)
        assertEquals(0.05f, Snow.alpha(SnowLook(0.08f, 0.1f), -0.2f), 0f)
    }

    @Test
    fun `gravity points 0_14 rad right, plus a 0_05 rad gust on a 9 s sine, plus all of the tilt`() {
        assertEquals(0.14f, Snow.gravity(seconds = 0.0, tilt = 0f), delta)
        assertEquals(0.19f, Snow.gravity(seconds = 9.0 / 4, tilt = 0f), delta)
        assertEquals(0.09f, Snow.gravity(seconds = 9.0 * 3 / 4, tilt = 0f), delta)
        assertEquals(0.19f, Snow.gravity(seconds = 9.0 + 9.0 / 4, tilt = 0f), delta)
        assertEquals(0.44f, Snow.gravity(seconds = 0.0, tilt = 0.3f), delta)
        assertEquals(-0.16f, Snow.gravity(seconds = 0.0, tilt = -0.3f), delta)
    }

    /** The share of a [hertz] screen's frames drawn in a second, held to [framesPerSecond]. */
    private fun drawn(hertz: Int, framesPerSecond: Int): Int {
        val pacer = FramePacer().apply { this.framesPerSecond = framesPerSecond }
        // Uneven by up to 0.3 ms, as a phone's frames are.
        return (1..hertz).count { pacer.due(5_000_000_000L + it * 1_000_000_000L / hertz + (it % 3) * 150_000L) }
    }

    @Test
    fun `60 frames a second on a fast screen, 30 with battery saver, and never fewer`() {
        assertEquals(60, drawn(60, framesPerSecond = 60))
        assertEquals(60, drawn(120, framesPerSecond = 60))
        assertEquals("every other frame would be 45", 90, drawn(90, framesPerSecond = 60))
        assertEquals(30, drawn(60, framesPerSecond = 30))
        assertEquals(30, drawn(90, framesPerSecond = 30))
        assertEquals(30, drawn(120, framesPerSecond = 30))
        assertEquals(60, Snow.FRAMES_PER_SECOND)
        assertEquals(30, Snow.POWER_SAVE_FRAMES_PER_SECOND)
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
     * axes: the right edge lowered reads a negative x. Gravity then turns toward that edge.
     */
    @Test
    fun `the right edge lowered turns gravity right, whichever way the screen is turned`() {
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
    fun `flakes are near white on a dark page and gray blue on a light one`() {
        assertEquals(Color(236, 242, 255), Snow.flakeColor(dark = true))
        assertEquals(Color(172, 186, 208), Snow.flakeColor(dark = false))
    }

    /** Past its cell a lump would show cut off, and its neighbor on the sheet along with it. */
    @Test
    fun `every lump, its soft edge included, stays within its cell`() {
        assertEquals(6, Snow.SHAPES.size)
        // Two standard deviations out, next to nothing is left to see.
        val edge = 2 * Snow.EDGE_DP / Snow.FLAKE_DP
        for (grain in Snow.SHAPES.flatten()) {
            assertTrue(grain.x - grain.a - edge > 0f && grain.x + grain.a + edge < 1f)
            assertTrue(grain.y - grain.b - edge > 0f && grain.y + grain.b + edge < 1f)
        }
    }
}
