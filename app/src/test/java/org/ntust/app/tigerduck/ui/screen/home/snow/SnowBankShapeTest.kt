package org.ntust.app.tigerduck.ui.screen.home.snow

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.ui.screen.home.snow.DriftStep.Close
import org.ntust.app.tigerduck.ui.screen.home.snow.DriftStep.LineTo
import org.ntust.app.tigerduck.ui.screen.home.snow.DriftStep.MoveTo
import org.ntust.app.tigerduck.ui.screen.home.snow.DriftStep.QuadTo

/**
 * The snow bank along Home's bottom, as the iPhone's `SnowBank` and `Drift` draw it: 112 dp tall,
 * a back ridge and front mounds through the issue's crests, joined by curves through their
 * midpoints, each lit at its crest and shaded below.
 */
class SnowBankShapeTest {

    private fun crests(vararg points: Pair<Float, Float>) = points.map { (x, h) -> Crest(x, h) }

    @Test
    fun `the bank is 112 dp tall, with the issue's crests`() {
        assertEquals(112f, SnowBankShape.HEIGHT_DP, 0f)
        assertEquals(
            crests(
                0f to 93f, 0.05f to 99f, 0.14f to 95f, 0.2f to 98f, 0.34f to 104f, 0.46f to 97f,
                0.53f to 99f, 0.67f to 108f, 0.79f to 98f, 0.9f to 103f, 1f to 96f,
            ),
            SnowBankShape.BACK_RIDGE,
        )
        assertEquals(
            crests(
                0f to 76f, 0.06f to 88f, 0.15f to 79f, 0.24f to 70f, 0.37f to 84f, 0.44f to 81f,
                0.55f to 68f, 0.7f to 87f, 0.78f to 83f, 0.88f to 72f, 0.95f to 86f, 1f to 78f,
            ),
            SnowBankShape.FRONT_MOUNDS,
        )
    }

    @Test
    fun `a drift rises from the bottom corner, curves through its crests' midpoints and closes along the bottom`() {
        // 2 px a dp, so a crest's height in dp is half its distance from the bottom in px.
        val steps = SnowBankShape.outline(crests(0f to 93f, 0.5f to 99f, 1f to 96f), width = 400f, height = 224f)

        assertEquals(
            listOf(
                MoveTo(0f, 224f),
                LineTo(0f, 224f - 186f),
                // Each crest is a control point; the curve passes through the midpoint to the next.
                QuadTo(0f, 38f, 100f, (38f + 26f) / 2),
                QuadTo(200f, 26f, 300f, (26f + 32f) / 2),
                QuadTo(400f, 32f, 400f, 32f),
                LineTo(400f, 224f),
                Close,
            ),
            steps,
        )
    }

    @Test
    fun `the front mounds' outline passes the midpoint of each pair of crests`() {
        val width = 393f
        val height = 112f
        val steps = SnowBankShape.outline(SnowBankShape.FRONT_MOUNDS, width, height).filterIsInstance<QuadTo>()
        val points = SnowBankShape.FRONT_MOUNDS.map { it.x * width to height - it.heightDp }

        assertEquals(points.size, steps.size)
        points.zipWithNext().forEachIndexed { i, (point, next) ->
            assertEquals(point.first, steps[i].controlX, 1e-4f)
            assertEquals(point.second, steps[i].controlY, 1e-4f)
            assertEquals((point.first + next.first) / 2, steps[i].x, 1e-4f)
            assertEquals((point.second + next.second) / 2, steps[i].y, 1e-4f)
        }
    }

    @Test
    fun `the bank's colors and shadows are the iPhone's, per mode`() {
        val dark = SnowBankLook.of(dark = true)
        assertEquals(listOf(0f to Color(0xFF8EA0C4), 0.25f to Color(0xFF586688), 1f to Color(0xFF262E44)), dark.back.stops)
        assertEquals(0.06f to 0.55f, dark.back.from to dark.back.to)
        assertEquals(Shadow(Color(0x96AFDC).copy(alpha = 0.28f), radiusDp = 5f, dyDp = -1f), dark.back.shadow)
        assertEquals(
            listOf(0f to Color(0xFFB8C8E4), 0.3f to Color(0xFF7080A2), 0.65f to Color(0xFF3A445E), 1f to Color(0xFF1E2436)),
            dark.front.stops,
        )
        assertEquals(0.2f to 1f, dark.front.from to dark.front.to)
        assertEquals(Shadow(Color.Black.copy(alpha = 0.45f), radiusDp = 4f, dyDp = -2f), dark.front.shadow)

        val light = SnowBankLook.of(dark = false)
        assertEquals(listOf(0f to Color(0xFFEEF2FA), 0.35f to Color(0xFFD0DBEC), 1f to Color(0xFFC8D4E8)), light.back.stops)
        assertEquals(0.06f to 0.75f, light.back.from to light.back.to)
        assertEquals(Shadow(Color(0x788CAF).copy(alpha = 0.25f), radiusDp = 3f, dyDp = -1f), light.back.shadow)
        assertEquals(listOf(0f to Color.White, 0.4f to Color(0xFFF7F9FD), 1f to Color(0xFFE2E9F5)), light.front.stops)
        assertEquals(0.2f to 1f, light.front.from to light.front.to)
        assertEquals(Shadow(Color(0x60769C).copy(alpha = 0.22f), radiusDp = 5f, dyDp = -3f), light.front.shadow)
    }
}
