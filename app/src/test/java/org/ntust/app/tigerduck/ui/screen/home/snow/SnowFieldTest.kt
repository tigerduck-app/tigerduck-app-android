package org.ntust.app.tigerduck.ui.screen.home.snow

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sin
import kotlin.random.Random

/**
 * The falling snow's flakes, as the iPhone's `SnowField` (tigerduck-app#1244, SnowFieldTests.swift)
 * moves them: air drag pulls each toward its terminal velocity along gravity, the fall starts at the
 * top and runs out once stopped, and a frame allocates nothing.
 */
class SnowFieldTest {

    private val frame = 1f / 60

    private fun field(seed: Int, width: Float = WIDTH, height: Float = HEIGHT, thickness: Float = 1f) =
        SnowField(Random(seed)).apply {
            resize(width, height)
            emitting = true
            this.thickness = thickness
        }

    private fun SnowField.run(seconds: Int, toward: Float = 0f) = repeat(seconds * 60) { step(frame, toward) }

    private fun SnowField.heading(i: Int) = atan2(vx[i], vy[i])

    @Test
    fun `the depths and the drag are the iPhone's`() {
        assertEquals(
            listOf(6f to 26f, 4f to 44f, 1.25f to 78f),
            SnowField.depths.map { it.flakesPerPhoneWidthPerSecond to it.dpPerSecond },
        )
        assertEquals(
            listOf(0.9f, 0.25f, 0.7f, 393f, 2.2f, 24f, 0.1f),
            listOf(
                SnowField.DRAG_SECONDS, SnowField.GRAVITY_TURN_SECONDS, SnowField.STEEPEST, SnowField.PHONE_WIDTH,
                SnowField.MOST_PHONE_WIDTHS, SnowField.MARGIN, SnowField.LONGEST_STEP,
            ),
        )
    }

    @Test
    fun `each flake's own opacity is at most a tenth off its depth's, either way`() {
        val field = field(seed = 1)
        field.run(seconds = 20)

        val offsets = (0 until field.count).map { field.alphaOffset[it] }
        assertTrue("${offsets.min()} to ${offsets.max()}", offsets.min() in -0.1f..-0.05f && offsets.max() in 0.05f..0.1f)
    }

    @Test
    fun `flakes come in every shape, turned every way, and at 0_6 to 1_4 of their depth's size`() {
        val field = field(seed = 1)
        field.run(seconds = 20)

        assertEquals(Snow.SHAPES.indices.toSet(), (0 until field.count).map { field.shape[it] }.toSet())
        val sizes = (0 until field.count).map { field.sizeFactor[it] }
        assertTrue("${sizes.min()} to ${sizes.max()}", sizes.min() in 0.6f..0.7f && sizes.max() in 1.3f..1.4f)
        val turns = (0 until field.count).map { sin(field.rotation(it)) }
        assertTrue(turns.min() < -0.9f && turns.max() > 0.9f)
    }

    @Test
    fun `a flake keeps its shape and turns little by little as others leave`() {
        val field = field(seed = 12)
        field.run(seconds = 40)
        field.emitting = false
        var before = (0 until field.count).associate { field.swayPhase[it] to (field.shape[it] to field.rotation(it)) }
        val full = field.count
        // The most it spins and rocks in a frame, the rocking at its quickest sway.
        val most = (SnowField.FASTEST_SPIN + SnowField.ROCKING * 2 * PI.toFloat() * 0.45f) * frame + 1e-3f
        var turned = 0f
        repeat(600) {
            field.step(frame, 0f)
            for (i in 0 until field.count) {
                val (shape, rotation) = before.getValue(field.swayPhase[i])
                assertEquals(shape, field.shape[i])
                val turn = abs(field.rotation(i) - rotation)
                assertTrue("turned $turn", turn <= most)
                turned = maxOf(turned, turn)
            }
            before = (0 until field.count).associate { field.swayPhase[it] to (field.shape[it] to field.rotation(it)) }
        }
        assertTrue(field.count < full)
        assertTrue("the quickest turned $turned in a frame", turned > most / 2)
    }

    @Test
    fun `a starting fall begins at the top`() {
        val field = field(seed = 1)
        field.run(seconds = 2)

        assertFalse(field.isEmpty)
        assertTrue((0 until field.count).maxOf { field.y[it] } < 250f)
    }

    @Test
    fun `a stopped fall empties once every flake leaves`() {
        val field = field(seed = 2)
        field.run(seconds = 40)
        val falling = field.count

        field.emitting = false
        field.run(seconds = 1)
        assertTrue(field.count <= falling)
        assertFalse(field.isEmpty)

        field.run(seconds = 60)
        assertTrue(field.isEmpty)
    }

    @Test
    fun `turning gravity bends a flake instead of moving it`() {
        val field = field(seed = 3)
        field.run(seconds = 3)
        field.emitting = false
        val before = (0 until field.count).associate { field.swayPhase[it] to Triple(field.heading(it), field.x[it], field.y[it]) }

        field.step(frame, SnowField.STEEPEST)
        for (i in 0 until field.count) {
            val (heading, x, y) = before.getValue(field.swayPhase[i])
            assertTrue("turned ${field.heading(i) - heading}", abs(field.heading(i) - heading) < 0.05f)
            assertTrue("moved a frame's fall at most", abs(field.x[i] - x) < 3f && abs(field.y[i] - y) < 3f)
        }

        field.run(seconds = 4, toward = SnowField.STEEPEST)
        val mean = (0 until field.count).map { field.heading(it) }.average()
        assertEquals(SnowField.STEEPEST.toDouble(), mean, 0.15)
    }

    @Test
    fun `gravity turns 0_7 rad at most, either way`() {
        val field = field(seed = 3)
        field.run(seconds = 5, toward = 1.5f)
        assertEquals(0.7f, field.gravityAngle, 1e-3f)
        field.run(seconds = 5, toward = -1.5f)
        assertEquals(-0.7f, field.gravityAngle, 1e-3f)
    }

    @Test
    fun `the flakes that stay keep their order, new ones after them`() {
        val field = field(seed = 6)
        field.run(seconds = 30, toward = 0.3f)
        var sawLeaving = false
        repeat(600) {
            val before = field.swayPhase.copyOf(field.count).toList()
            field.step(frame, 0.3f)
            val after = field.swayPhase.copyOf(field.count).toList()
            val known = before.toSet()
            val kept = after.takeWhile { it in known }
            assertTrue("a new flake before a kept one", after.drop(kept.size).none { it in known })
            val still = kept.toSet()
            assertEquals(before.filter { it in still }, kept)
            sawLeaving = sawLeaving || kept.size < before.size
        }
        assertTrue(sawLeaving)
    }

    @Test
    fun `a flake past a side and heading away leaves`() {
        val field = field(seed = 7)
        field.run(seconds = 60, toward = SnowField.STEEPEST)

        assertTrue((0 until field.count).none { field.x[it] > WIDTH + SnowField.MARGIN && field.vx[it] > 0 })
    }

    @Test
    fun `a leaning fall still covers the upwind edge`() {
        val field = field(seed = 4)
        field.run(seconds = 60, toward = 0.5f)

        assertTrue((0 until field.count).any { field.x[it] in 0f..40f && field.y[it] in 300f..600f })
    }

    @Test
    fun `battery saver halves the flakes`() {
        val full = field(seed = 5)
        val thin = field(seed = 5, thickness = Snow.POWER_SAVE_SHARE)
        full.run(seconds = 20)
        thin.run(seconds = 20)

        assertTrue("${thin.count} of ${full.count}", thin.count.toFloat() / full.count in 0.4f..0.6f)
    }

    /** A split-screen divider dragged lays the fall out at many sizes in a row. */
    @Test
    fun `a new size keeps every flake where it is, until it falls out of it`() {
        val field = field(seed = 8)
        field.run(seconds = 10)
        val count = field.count
        val x = field.x.copyOf(count)
        val y = field.y.copyOf(count)
        val array = field.x

        repeat(30) { field.resize(WIDTH - it * 5, HEIGHT - it * 10) }

        assertSame(array, field.x)
        assertEquals(count, field.count)
        assertArrayEquals(x, field.x.copyOf(count), 0f)
        assertArrayEquals(y, field.y.copyOf(count), 0f)

        field.step(frame, 0f)
        for (i in 0 until field.count) assertTrue(field.y[i] <= field.height + SnowField.MARGIN)
    }

    @Test
    fun `a stalled frame moves the fall a tenth of a second at most, and no time or no size moves nothing`() {
        val field = field(seed = 9)
        field.run(seconds = 5)
        field.emitting = false
        val y = field.y.copyOf(field.count)
        field.step(0f, 0f)
        assertArrayEquals(y, field.y.copyOf(field.count), 0f)
        field.step(30f, 0f)
        for (i in 0 until field.count) assertTrue(field.y[i] - y[i] < 78f * 1.7f * 0.1f)

        val unsized = SnowField(Random(9)).apply { emitting = true }
        unsized.step(1f, 0f)
        assertTrue(unsized.isEmpty)
    }

    @Test
    fun `a phone's fall allocates nothing at its steepest, and a denser one on a tablet grows its arrays a few times in all`() {
        val phone = field(seed = 10)
        val array = phone.x
        phone.run(seconds = 120, toward = SnowField.STEEPEST)
        assertSame("${phone.count} flakes", array, phone.x)

        val tablet = field(seed = 11, width = 1_280f, height = 800f, thickness = 3f)
        val arrays = mutableListOf(tablet.x)
        repeat(120 * 60) {
            tablet.step(frame, SnowField.STEEPEST)
            if (tablet.x !== arrays.last()) arrays += tablet.x
        }
        assertTrue("grew ${arrays.size - 1} times", arrays.size - 1 in 1..2)
    }

    private companion object {
        const val WIDTH = 393f
        const val HEIGHT = 852f
    }
}
