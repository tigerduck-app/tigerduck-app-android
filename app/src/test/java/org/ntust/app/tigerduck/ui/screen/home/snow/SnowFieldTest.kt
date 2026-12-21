package org.ntust.app.tigerduck.ui.screen.home.snow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.random.Random

/**
 * The falling snow's flakes, as the iPhone's `CAEmitterLayer` makes them: each depth's flakes are
 * born along a line above a field that covers the screen at any lean and fall through it; Home
 * opens on a field already full, battery saver halves the flakes, and the arrays are kept from the
 * start, so a frame allocates nothing.
 */
class SnowFieldTest {

    private val density = 2.75f
    private val width = 393f * density
    private val height = 852f * density

    private fun field(powerSave: Boolean = false, prewarm: Boolean = true, dark: Boolean = true) =
        SnowField(Random(957)).apply { configure(width, height, density, dark, powerSave, prewarm) }

    /** Runs [field] for [seconds] at 60 frames a second with the phone upright. */
    private fun run(field: SnowField, seconds: Float, from: Double = 0.0) {
        val frames = (seconds * 60).toInt()
        repeat(frames) { field.step(1f / 60, from + it / 60.0, tilt = 0f) }
    }

    /**
     * Moves [field] one frame and holds that it lost no flake but those the frame carried past its
     * bottom: a flake still in the field lives on, however long it has been falling.
     */
    private fun assertNoneLostInAFrame(field: SnowField) {
        val frame = 1f / 60
        val staying = field.layers.map { layer ->
            (0 until layer.count).count { i -> layer.y[i] + layer.vy[i] * frame - layer.radius[i] <= field.fieldHeightPx }
        }
        field.step(frame, 0.0, tilt = 0f)
        field.layers.forEachIndexed { d, layer ->
            assertTrue("${layer.depth.dpPerSecond} dp/s: ${layer.count} after the frame, $staying in the field", layer.count >= staying[d])
        }
    }

    private fun visible(field: SnowField): List<FloatArray> = buildList {
        field.forEachVisible { x, y, radius, alpha -> add(floatArrayOf(x, y, radius, alpha)) }
    }

    @Test
    fun `Home opens already snowing, top to bottom`() {
        val shown = visible(field())

        assertTrue("a full fall, not an empty first one: ${shown.size}", shown.size > 300)
        listOf(0f, height / 3, height * 2 / 3).forEach { top ->
            assertTrue("flakes from $top down", shown.count { it[1] >= top && it[1] < top + height / 3 } > 50)
        }
    }

    @Test
    fun `the field opens as full as a long fall leaves it`() {
        val warm = field()
        val cold = field(prewarm = false)
        assertEquals("unwarmed, the first fall would start empty", 0, cold.flakeCount)

        run(cold, seconds = 90f)

        val total = warm.flakeCount.toFloat() / cold.flakeCount
        assertTrue("${warm.flakeCount} opened, ${cold.flakeCount} after a long fall", total in 0.9f..1.1f)
        // The near depth has some fifty flakes, so it is held more loosely.
        warm.layers.zip(cold.layers).forEach { (opened, fallen) ->
            val ratio = opened.count.toFloat() / fallen.count
            assertTrue("${opened.depth.dpPerSecond} dp/s: ${opened.count} opened, ${fallen.count} after a long fall", ratio in 0.75f..1.25f)
        }
    }

    @Test
    fun `battery saver halves the flakes, from the start and once switched on`() {
        val full = field().flakeCount.toFloat()
        val saving = field(powerSave = true)

        assertTrue("${saving.flakeCount} against $full", saving.flakeCount / full in 0.42f..0.58f)

        val switched = field()
        switched.powerSave = true
        run(switched, seconds = 90f)
        assertTrue("${switched.flakeCount} against $full", switched.flakeCount / full in 0.42f..0.58f)
    }

    @Test
    fun `each flake's speed, direction, size and opacity vary as the issue gives`() {
        val field = field()
        field.layers.forEach { layer ->
            val speed = layer.depth.dpPerSecond * density
            val radius = Snow.FLAKE_DP * layer.depth.scale * density / 2
            for (i in 0 until layer.count) {
                val vx = layer.vx[i]
                val vy = layer.vy[i]
                val v = kotlin.math.sqrt(vx * vx + vy * vy)
                assertTrue("speed $v of $speed", v >= speed * 0.65f - 1e-3f && v <= speed * 1.35f + 1e-3f)
                assertTrue("down the field, within 10 degrees", abs(atan2(vx, vy)) <= Snow.DIRECTION_RANGE + 1e-5f)
                assertTrue("radius ${layer.radius[i]} of $radius", layer.radius[i] in radius * 0.2f - 1e-3f..radius * 1.8f + 1e-3f)
                assertTrue("alpha ${layer.alpha[i]}", layer.alpha[i] in (layer.depth.alpha - 0.2f).coerceAtLeast(0f)..(layer.depth.alpha + 0.2f).coerceAtMost(1f))
            }
        }
    }

    @Test
    fun `leaning right, the fall goes down and to the right on screen`() {
        val field = field()
        repeat(200) { field.step(1f / 30, 9.0 / 4, tilt = 0.4f) }
        assertTrue("eased toward its target", field.lean > 0.3f)

        val dx = field.screenX(500f, 600f) - field.screenX(500f, 500f)
        val dy = field.screenY(500f, 600f) - field.screenY(500f, 500f)
        assertTrue("right: $dx", dx > 0)
        assertTrue("down: $dy", dy > 0)
        assertEquals("the lean is the angle from straight down", field.lean, atan2(dx, dy), 1e-4f)
    }

    @Test
    fun `the field's center is the screen's, whatever the lean`() {
        val field = field()
        repeat(100) { field.step(1f / 30, 0.0, tilt = -0.5f) }

        assertEquals(width / 2, field.screenX(field.fieldWidthPx / 2, field.fieldHeightPx / 2), 1e-2f)
        assertEquals(height / 2, field.screenY(field.fieldWidthPx / 2, field.fieldHeightPx / 2), 1e-2f)
    }

    @Test
    fun `only flakes on the screen are drawn`() {
        val field = field()
        run(field, seconds = 3f)
        val shown = visible(field)

        assertTrue("${shown.size} of ${field.flakeCount}", shown.size < field.flakeCount)
        shown.forEach { (x, y, r) ->
            assertTrue("x $x", x >= -r && x <= width + r)
            assertTrue("y $y", y >= -r && y <= height + r)
        }
    }

    @Test
    fun `flakes leave once past the field, and a long fall allocates nothing`() {
        val field = field()
        val arrays = field.layers.map { it.x }

        run(field, seconds = 600f)

        field.layers.forEachIndexed { d, layer ->
            assertSame("the arrays from the start", arrays[d], layer.x)
            assertTrue("within its arrays", layer.count <= layer.x.size)
            for (i in 0 until layer.count) {
                assertTrue("no flake below the field", layer.y[i] - layer.radius[i] <= field.fieldHeightPx)
                assertTrue("none older than its lifetime", layer.age[i] <= layer.lifetime)
            }
        }
    }

    /** A split-screen divider dragged lays the fall out at many sizes in a row. */
    @Test
    fun `a new size keeps the flakes and their arrays, each where it was in the field`() {
        val field = field()
        run(field, seconds = 2f)
        val arrays = field.layers.map { it.x }
        val counts = field.layers.map { it.count }
        val first = field.layers.map { it.x[0] / field.fieldWidthPx to it.y[0] / field.fieldHeightPx }

        field.fit(width * 0.8f, height * 0.9f, density, dark = true)

        assertEquals(Snow.fieldWidth(width * 0.8f, height * 0.9f), field.fieldWidthPx, 1e-2f)
        field.layers.forEachIndexed { d, layer ->
            assertSame("the arrays from before", arrays[d], layer.x)
            assertEquals("no flake dropped or added", counts[d], layer.count)
            assertEquals(first[d].first, layer.x[0] / field.fieldWidthPx, 1e-5f)
            assertEquals(first[d].second, layer.y[0] / field.fieldHeightPx, 1e-5f)
        }
        field.layers.forEach { layer ->
            val fieldDp = field.fieldWidthPx / density
            assertEquals("births per the new width", Snow.birthRate(layer.depth, fieldDp, powerSave = false), layer.rate, 1e-4f)
            assertEquals("lives per the new height", Snow.lifetime(layer.depth, field.fieldHeightPx / density), layer.lifetime, 1e-3f)
        }
        // A shorter field means shorter lives; a flake kept on screen must not die of its old age.
        assertNoneLostInAFrame(field)
    }

    @Test
    fun `a much shorter size keeps every flake still in the field`() {
        val field = field()
        run(field, seconds = 2f)

        field.fit(width, height * 0.4f, density, dark = true)

        assertNoneLostInAFrame(field)
    }

    @Test
    fun `a much larger size grows the arrays once and keeps the flakes`() {
        val field = field()
        val counts = field.layers.map { it.count }

        field.fit(width * 2.5f, height * 1.5f, density, dark = true)
        val grown = field.layers.map { it.x }
        assertEquals(counts, field.layers.map { it.count })
        assertNoneLostInAFrame(field)
        run(field, seconds = 120f)
        field.layers.forEachIndexed { d, layer -> assertSame("grown once, then kept", grown[d], layer.x) }
        assertTrue(field.flakeCount > counts.sum())
    }

    /**
     * Home grown in split screen, 30 sizes in a row from a small pane to a tablet's: the arrays grow
     * by doubling, so a few times in all, where growing each to its need would reallocate and copy
     * them at nearly every size.
     */
    @Test
    fun `growing across many sizes reallocates a few times, not at each`() {
        val field = SnowField(Random(957)).apply { configure(200f * density, 400f * density, density, dark = true, powerSave = false) }
        val allocated = field.layers.map { mutableListOf(it.x) }

        repeat(30) { step ->
            val t = (step + 1) / 30f
            field.fit((200f + 1000f * t) * density, (400f + 1200f * t) * density, density, dark = true)
            field.layers.forEachIndexed { d, layer -> if (allocated[d].none { it === layer.x }) allocated[d] += layer.x }
        }

        field.layers.forEachIndexed { d, layer ->
            val grown = allocated[d].size - 1
            assertTrue("${layer.depth.dpPerSecond} dp/s grew $grown times", grown in 1..4)
            assertTrue("room for a full fall at the last size", layer.x.size >= layer.rate * layer.lifetime)
        }
    }

    @Test
    fun `the same size again changes nothing, and a new mode starts a full field of its own`() {
        val field = field()
        val before = field.layers.map { it.x }
        field.fit(width, height, density, dark = true)
        field.layers.forEachIndexed { d, layer -> assertSame(before[d], layer.x) }

        field.fit(width, height, density, dark = false)
        assertEquals(Snow.depths(dark = false).map { it.scale }, field.layers.map { it.depth.scale })
        assertTrue("full at once", visible(field).size > 300)
    }

    @Test
    fun `a light page's flakes are its own, the nearest smaller`() {
        val light = field(dark = false)
        assertEquals(Snow.depths(dark = false).map { it.scale }, light.layers.map { it.depth.scale })
        assertEquals(Snow.depths(dark = false).map { it.alpha }, light.layers.map { it.depth.alpha })
    }
}
