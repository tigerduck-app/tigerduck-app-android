// The falling snow's flakes, as the iPhone's SnowField moves them (tigerduck-app#1244, #1322). Plain
// arrays kept from one frame to the next, so a frame, its step and its drawing, allocates nothing.

package org.ntust.app.tigerduck.ui.screen.home.snow

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan
import kotlin.random.Random

/** One depth of the fall: [flakesPerPhoneWidthPerSecond] born, falling [dpPerSecond]. */
internal class SnowDepth(val flakesPerPhoneWidthPerSecond: Float, val dpPerSecond: Float)

/**
 * Falling snow as air drag pulling each flake toward its own terminal velocity along gravity, so a
 * change in gravity's direction bends every flake's path where it is instead of turning the fall.
 *
 * A screen [width] by [height] dp, whose flakes are the first [count] of each array, in the order
 * they were born, at [x], [y] dp from its top left. While [emitting], new ones start above the top,
 * [thickness] of the usual number; once not, those in the air fall out until it [isEmpty].
 */
internal class SnowField(private val random: Random = Random.Default) {
    var width = 0f
        private set
    var height = 0f
        private set
    var emitting = false
    var thickness = 1f

    /** Gravity's direction from the screen's down, in radians toward the right. */
    var gravityAngle = 0f
        private set
    var count = 0
        private set
    val isEmpty: Boolean get() = count == 0

    var x = FloatArray(ROOM)
        private set
    var y = FloatArray(ROOM)
        private set
    var vx = FloatArray(ROOM)
        private set
    var vy = FloatArray(ROOM)
        private set

    /** Which of [depths] the flake is in. */
    var depth = IntArray(ROOM)
        private set

    /** The flake's own share of its depth's size, and what it adds to its depth's opacity. */
    var sizeFactor = FloatArray(ROOM)
        private set
    var alphaOffset = FloatArray(ROOM)
        private set
    var swayPhase = FloatArray(ROOM)
        private set

    /** Which of [Snow.SHAPES] the flake is drawn as. */
    var shape = IntArray(ROOM)
        private set
    private var startAngle = FloatArray(ROOM)
    private var spin = FloatArray(ROOM)
    private var speed = FloatArray(ROOM)
    private var headingOffGravity = FloatArray(ROOM)
    private var swaySpeed = FloatArray(ROOM)
    private var swayHertz = FloatArray(ROOM)

    private var seconds = 0.0
    private val owed = FloatArray(depths.size)

    /** The screen's size now, in dp. Every flake stays where it is. */
    fun resize(width: Float, height: Float) {
        this.width = width
        this.height = height
    }

    /** Advances the fall [interval] seconds, gravity turning toward [target]. */
    fun step(interval: Float, target: Float) {
        val dt = interval.coerceIn(0f, LONGEST_STEP)
        if (dt <= 0f || width <= 0f || height <= 0f) return
        seconds += dt
        gravityAngle += (target.coerceIn(-STEEPEST, STEEPEST) - gravityAngle) * (1f - exp(-dt / GRAVITY_TURN_SECONDS))
        val pull = 1f - exp(-dt / DRAG_SECONDS)
        val reach = height * tan(STEEPEST) + MARGIN
        var kept = 0
        for (i in 0 until count) {
            val angle = gravityAngle + headingOffGravity[i]
            val sway = swayNow(i)
            vx[i] += (terminalX(i, angle, sway) - vx[i]) * pull
            vy[i] += (terminalY(i, angle, sway) - vy[i]) * pull
            x[i] += vx[i] * dt
            y[i] += vy[i] * dt
            if (!hasLeft(i, reach)) {
                if (kept != i) move(from = i, to = kept)
                kept++
            }
        }
        count = kept
        if (emitting) spawn(dt)
    }

    private fun hasLeft(i: Int, reach: Float): Boolean =
        y[i] > height + MARGIN || x[i] < -reach || x[i] > width + reach ||
            (x[i] < -MARGIN && vx[i] < 0) || (x[i] > width + MARGIN && vx[i] > 0)

    private fun swayNow(i: Int): Float = swaySpeed[i] * sin(2 * PI * swayHertz[i] * seconds + swayPhase[i]).toFloat()

    /** How far flake [i] is turned now, in radians: it spins on and rocks with its sway. */
    fun rotation(i: Int): Float =
        (startAngle[i] + spin[i] * seconds + ROCKING * sin(2 * PI * swayHertz[i] * seconds + swayPhase[i])).toFloat()

    private fun terminalX(i: Int, angle: Float, sway: Float): Float = sin(angle) * speed[i] + cos(angle) * sway

    private fun terminalY(i: Int, angle: Float, sway: Float): Float = cos(angle) * speed[i] - sin(angle) * sway

    /** New flakes over [dt], from a line above the screen widened upwind so that a leaning fall still reaches all of it. */
    private fun spawn(dt: Float) {
        val lean = height * tan(gravityAngle)
        val from = min(0f, -lean) - MARGIN
        val to = max(width, width - lean) + MARGIN
        val screens = min(width / PHONE_WIDTH, MOST_PHONE_WIDTHS) * (to - from) / width
        for (d in depths.indices) {
            owed[d] += depths[d].flakesPerPhoneWidthPerSecond * thickness * screens * dt
            while (owed[d] >= 1f) {
                owed[d] -= 1f
                birth(d, between(from, to))
            }
        }
    }

    private fun birth(d: Int, across: Float) {
        if (count == x.size) grow()
        val i = count++
        val fall = depths[d].dpPerSecond
        x[i] = across
        y[i] = -MARGIN
        depth[i] = d
        speed[i] = fall * between(0.65f, 1.35f)
        headingOffGravity[i] = between(-HEADING_RANGE, HEADING_RANGE)
        swaySpeed[i] = fall * between(0.08f, 0.25f)
        swayHertz[i] = between(0.15f, 0.45f)
        swayPhase[i] = between(0f, (2 * PI).toFloat())
        sizeFactor[i] = between(0.6f, 1.4f)
        alphaOffset[i] = between(-0.1f, 0.1f)
        shape[i] = random.nextInt(Snow.SHAPES.size)
        startAngle[i] = between(0f, (2 * PI).toFloat())
        spin[i] = between(-FASTEST_SPIN, FASTEST_SPIN)
        val angle = gravityAngle + headingOffGravity[i]
        val sway = swayNow(i)
        vx[i] = terminalX(i, angle, sway)
        vy[i] = terminalY(i, angle, sway)
    }

    private fun move(from: Int, to: Int) {
        x[to] = x[from]
        y[to] = y[from]
        vx[to] = vx[from]
        vy[to] = vy[from]
        depth[to] = depth[from]
        speed[to] = speed[from]
        headingOffGravity[to] = headingOffGravity[from]
        swaySpeed[to] = swaySpeed[from]
        swayHertz[to] = swayHertz[from]
        swayPhase[to] = swayPhase[from]
        sizeFactor[to] = sizeFactor[from]
        alphaOffset[to] = alphaOffset[from]
        shape[to] = shape[from]
        startAngle[to] = startAngle[from]
        spin[to] = spin[from]
    }

    /** Twice the room: a phone's fall never needs it, and a tablet's a few times in all. */
    private fun grow() {
        val room = x.size * 2
        x = x.copyOf(room)
        y = y.copyOf(room)
        vx = vx.copyOf(room)
        vy = vy.copyOf(room)
        depth = depth.copyOf(room)
        speed = speed.copyOf(room)
        headingOffGravity = headingOffGravity.copyOf(room)
        swaySpeed = swaySpeed.copyOf(room)
        swayHertz = swayHertz.copyOf(room)
        swayPhase = swayPhase.copyOf(room)
        sizeFactor = sizeFactor.copyOf(room)
        alphaOffset = alphaOffset.copyOf(room)
        shape = shape.copyOf(room)
        startAngle = startAngle.copyOf(room)
        spin = spin.copyOf(room)
    }

    private fun between(from: Float, to: Float): Float = from + random.nextFloat() * (to - from)

    companion object {
        val depths = arrayOf(
            SnowDepth(flakesPerPhoneWidthPerSecond = 6f, dpPerSecond = 26f),
            SnowDepth(flakesPerPhoneWidthPerSecond = 4f, dpPerSecond = 44f),
            SnowDepth(flakesPerPhoneWidthPerSecond = 1.25f, dpPerSecond = 78f),
        )

        /** How long the air takes to pull a flake most of the way to its terminal velocity. */
        const val DRAG_SECONDS = 0.9f
        const val GRAVITY_TURN_SECONDS = 0.25f

        /** The most gravity leans either way, in radians. */
        const val STEEPEST = 0.7f

        /** The width, in dp, the depths' rates are for, counted up to [MOST_PHONE_WIDTHS] times. */
        const val PHONE_WIDTH = 393f
        const val MOST_PHONE_WIDTHS = 2.2f

        /** How far past the screen's edges, in dp, flakes start and leave: past the largest one's radius. */
        const val MARGIN = 24f

        /** A stalled frame moves the fall this many seconds at most, rather than jump it. */
        const val LONGEST_STEP = 0.1f

        /** Each flake falls up to this far off gravity's direction, either side. */
        private const val HEADING_RANGE = (PI / 18).toFloat()

        /** How far a flake rocks either way as it sways, in radians, and the most it spins in a second. */
        const val ROCKING = 0.35f
        const val FASTEST_SPIN = 0.8f

        /** Room for a phone's fall leaning its most. */
        private const val ROOM = 2_048
    }
}
