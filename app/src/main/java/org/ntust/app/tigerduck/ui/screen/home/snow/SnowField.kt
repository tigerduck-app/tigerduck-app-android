// The falling snow's flakes, as the iPhone's CAEmitterLayer makes them (HomeSnowfall.swift):
// born along a line above a field that covers the screen at any lean, falling straight down the
// field, which turns on the screen by the lean. Plain arrays kept from the start, so a frame, its
// step and its drawing, allocates nothing.

package org.ntust.app.tigerduck.ui.screen.home.snow

import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * The flakes of one [depth], in the field's pixels: flake `i` of the first [count] is at [x], [y],
 * moving [vx], [vy] a second, [radius] across and [alpha] opaque, [age] seconds old. [rate] flakes
 * are born a second and each lives [lifetime] seconds at most.
 */
internal class SnowLayer(val depth: SnowDepth, capacity: Int, var lifetime: Float) {
    val x = FloatArray(capacity)
    val y = FloatArray(capacity)
    val vx = FloatArray(capacity)
    val vy = FloatArray(capacity)
    val radius = FloatArray(capacity)
    val alpha = FloatArray(capacity)
    val age = FloatArray(capacity)
    var count = 0
    var rate = 0f

    /** Flakes owed since the last birth, a fraction of one at most once a frame has paid them. */
    var owed = 0f

    /** This layer's flakes, its rate and what it owes, copied into [other], which has room for them. */
    fun copyInto(other: SnowLayer) {
        x.copyInto(other.x, endIndex = count)
        y.copyInto(other.y, endIndex = count)
        vx.copyInto(other.vx, endIndex = count)
        vy.copyInto(other.vy, endIndex = count)
        radius.copyInto(other.radius, endIndex = count)
        alpha.copyInto(other.alpha, endIndex = count)
        age.copyInto(other.age, endIndex = count)
        other.count = count
        other.rate = rate
        other.owed = owed
    }

    /** Flake [i] gone: the last takes its place. */
    fun remove(i: Int) {
        val last = --count
        x[i] = x[last]
        y[i] = y[last]
        vx[i] = vx[last]
        vy[i] = vy[last]
        radius[i] = radius[last]
        alpha[i] = alpha[last]
        age[i] = age[last]
    }
}

/**
 * The fall over a screen [widthPx] by [heightPx], far, middle and near ([layers]), leaning [lean]
 * radians toward the right from straight down. [fit] follows the screen's size and mode,
 * [configure] sets it up anew, [refill] fills it as a long fall would have, [step] moves it a
 * frame, and [forEachVisible] hands each flake on the screen to the drawing.
 */
internal class SnowField(private val random: Random = Random.Default) {
    var layers: Array<SnowLayer> = emptyArray()
        private set
    var lean = Snow.WIND
        private set
    var widthPx = 0f
        private set
    var heightPx = 0f
        private set
    var fieldWidthPx = 0f
        private set
    var fieldHeightPx = 0f
        private set

    // The field's turn on the screen, -lean, kept for each flake's place.
    var turnCos = 1f
        private set
    var turnSin = 0f
        private set

    private var density = 1f
    private var dark = true
    private var fieldWidthDp = 0f
    private var fieldHeightDp = 0f

    /** Battery saver: half the flakes are born from now on, and the field thins as they fall. */
    var powerSave = false
        set(value) {
            field = value
            for (layer in layers) layer.rate = Snow.birthRate(layer.depth, fieldWidthDp, value)
        }

    val flakeCount: Int get() = layers.sumOf { it.count }

    /**
     * Sets the field up anew for a screen [widthPx] by [heightPx] at [density] px a dp, in [dark] or
     * light, full unless not [prewarm].
     */
    fun configure(widthPx: Float, heightPx: Float, density: Float, dark: Boolean, powerSave: Boolean, prewarm: Boolean = true) {
        this.density = density
        this.dark = dark
        measure(widthPx, heightPx)
        layers = Snow.depths(dark).map { depth ->
            val lifetime = Snow.lifetime(depth, fieldHeightDp)
            SnowLayer(depth, capacity(depth, lifetime), lifetime)
        }.toTypedArray()
        this.powerSave = powerSave
        turn()
        if (prewarm) refill()
    }

    /**
     * Fits the field to a screen [widthPx] by [heightPx]. A new size keeps every flake, moved to
     * where it was in the field, and its arrays while they have room: a split-screen divider dragged
     * across many sizes neither empties the fall nor allocates at each. The first fit, a new mode
     * or a new density sets it up anew, full ([configure]).
     */
    fun fit(widthPx: Float, heightPx: Float, density: Float, dark: Boolean) {
        when {
            layers.isEmpty() || dark != this.dark || density != this.density ->
                configure(widthPx, heightPx, density, dark, powerSave)
            widthPx != this.widthPx || heightPx != this.heightPx -> resize(widthPx, heightPx)
        }
    }

    /**
     * Fills the field as a fall that has run a full lifetime leaves it, as the iPhone starts its
     * emitter a lifetime early: births spread evenly over the last lifetime, each flake where its
     * age has carried it, so Home opens already snowing.
     */
    fun refill() {
        for (layer in layers) {
            layer.count = 0
            layer.owed = 0f
            repeat((layer.rate * layer.lifetime).roundToInt()) { birth(layer, age = random.nextFloat() * layer.lifetime) }
        }
    }

    /** Moves the field [seconds] on, its lean easing toward the wind, gust and [tilt] at [clockSeconds]. */
    fun step(seconds: Float, clockSeconds: Double, tilt: Float) {
        if (seconds <= 0f) return
        // A stalled frame moves the fall a quarter second at most, rather than jump it.
        val dt = min(seconds, MOST_SECONDS_A_FRAME)
        lean = Snow.eased(lean, Snow.targetLean(clockSeconds, tilt), dt)
        turn()
        for (layer in layers) {
            var i = layer.count - 1
            while (i >= 0) {
                layer.x[i] += layer.vx[i] * dt
                layer.y[i] += layer.vy[i] * dt
                layer.age[i] += dt
                if (layer.age[i] > layer.lifetime || layer.y[i] - layer.radius[i] > fieldHeightPx) layer.remove(i)
                i--
            }
            layer.owed += layer.rate * dt
            while (layer.owed >= 1f) {
                birth(layer, age = 0f)
                layer.owed -= 1f
            }
        }
    }

    /** Where a point of the field at [fx], [fy] is on the screen, across. */
    fun screenX(fx: Float, fy: Float): Float =
        widthPx / 2 + (fx - fieldWidthPx / 2) * turnCos - (fy - fieldHeightPx / 2) * turnSin

    /** Where a point of the field at [fx], [fy] is on the screen, down. */
    fun screenY(fx: Float, fy: Float): Float =
        heightPx / 2 + (fx - fieldWidthPx / 2) * turnSin + (fy - fieldHeightPx / 2) * turnCos

    /** Hands [draw] each flake on the screen, far to near, at its place on the screen. */
    inline fun forEachVisible(draw: (x: Float, y: Float, radius: Float, alpha: Float) -> Unit) {
        for (layer in layers) {
            for (i in 0 until layer.count) {
                val r = layer.radius[i]
                val sx = screenX(layer.x[i], layer.y[i])
                if (sx < -r || sx > widthPx + r) continue
                val sy = screenY(layer.x[i], layer.y[i])
                if (sy < -r || sy > heightPx + r) continue
                draw(sx, sy, r, layer.alpha[i])
            }
        }
    }

    private fun measure(widthPx: Float, heightPx: Float) {
        this.widthPx = widthPx
        this.heightPx = heightPx
        fieldWidthPx = Snow.fieldWidth(widthPx, heightPx)
        fieldHeightPx = Snow.fieldHeight(widthPx, heightPx)
        fieldWidthDp = fieldWidthPx / density
        fieldHeightDp = fieldHeightPx / density
    }

    /** Room for the most a full fall of [depth] holds, battery saver off, so neither switch allocates. */
    private fun capacity(depth: SnowDepth, lifetime: Float): Int =
        (Snow.birthRate(depth, fieldWidthDp, powerSave = false) * lifetime * 1.1f).roundToInt() + 16

    /**
     * Room for a layer that has [had] and now needs [needed]: at least twice as much, so a pane grown
     * through many sizes reallocates a few times in all, and never more than twice the most any size
     * it was fitted to needs. A cap at the widest density for the field's height would stop the
     * doubling as soon as the width passes [Snow.MOST_PHONE_WIDTHS], and growth by height alone would
     * reallocate at each size again.
     */
    private fun grown(had: Int, needed: Int): Int = maxOf(needed, had * 2)

    private fun resize(widthPx: Float, heightPx: Float) {
        val oldWidth = fieldWidthPx
        val oldHeight = fieldHeightPx
        measure(widthPx, heightPx)
        val across = fieldWidthPx / oldWidth
        val down = fieldHeightPx / oldHeight
        val top = -Snow.EMITTER_ABOVE_DP * density
        for (d in layers.indices) {
            val old = layers[d]
            val lifetime = Snow.lifetime(old.depth, fieldHeightDp)
            val needed = capacity(old.depth, lifetime)
            val layer = if (needed <= old.x.size) {
                old
            } else {
                SnowLayer(old.depth, grown(old.x.size, needed), lifetime).also(old::copyInto)
            }
            layer.lifetime = lifetime
            layer.rate = Snow.birthRate(layer.depth, fieldWidthDp, powerSave)
            for (i in 0 until layer.count) {
                layer.x[i] *= across
                layer.y[i] *= down
                // Its age follows its place: as old as a flake born on the line above that has fallen
                // there at its speed. The new lifetime then lets it fall out of the new field, as it
                // does a flake born in it, so a shorter field does not end flakes still on screen.
                layer.age[i] = ((layer.y[i] - top) / layer.vy[i]).coerceIn(0f, lifetime)
            }
            layers[d] = layer
        }
        turn()
    }

    private fun turn() {
        turnCos = cos(lean)
        turnSin = -sin(lean)
    }

    /** A flake of [layer] born [age] seconds ago on the line above the field, unless it has left the field since. */
    private fun birth(layer: SnowLayer, age: Float) {
        if (layer.count == layer.x.size) return
        val depth = layer.depth
        val speed = depth.dpPerSecond * density * (1f + Snow.SPEED_RANGE * signed())
        val direction = Snow.DIRECTION_RANGE * signed()
        val vx = speed * sin(direction)
        val vy = speed * cos(direction)
        val x = fieldWidthPx / 2 + (random.nextFloat() - 0.5f) * fieldWidthPx * Snow.EMITTER_WIDTH_SHARE + vx * age
        val y = -Snow.EMITTER_ABOVE_DP * density + vy * age
        val radius = Snow.FLAKE_DP * depth.scale * density / 2 * (1f + Snow.SIZE_RANGE * signed())
        if (y - radius > fieldHeightPx) return
        val i = layer.count++
        layer.x[i] = x
        layer.y[i] = y
        layer.vx[i] = vx
        layer.vy[i] = vy
        layer.radius[i] = radius
        layer.alpha[i] = (depth.alpha + Snow.ALPHA_RANGE * signed()).coerceIn(0f, 1f)
        layer.age[i] = age
    }

    /** Evenly between -1 and 1. */
    private fun signed(): Float = random.nextFloat() * 2f - 1f

    private companion object {
        const val MOST_SECONDS_A_FRAME = 0.25f
    }
}
