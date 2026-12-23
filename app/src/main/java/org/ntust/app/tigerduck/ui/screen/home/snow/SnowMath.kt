// The falling snow's numbers and its lean, as the iPhone's SnowfallView (tigerduck-app#1241) and
// tigerduck-app-android#957 give them. Plain math, so it is tested without a screen.

package org.ntust.app.tigerduck.ui.screen.home.snow

import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One depth of the fall, as one of the iPhone's emitter cells: [flakesPerSecond] per 393 dp of the
 * field's width, falling [dpPerSecond], each flake [scale] of a 48 dp soft dot at [alpha].
 */
internal class SnowDepth(val flakesPerSecond: Float, val dpPerSecond: Float, val scale: Float, val alpha: Float)

internal object Snow {
    /** The fall's lean from straight down with the phone upright, in radians toward the right. */
    const val WIND = 0.14f

    /** The gust on top of [WIND], a sine of this many radians every [GUST_PERIOD_SECONDS]. */
    const val GUST = 0.05f
    const val GUST_PERIOD_SECONDS = 9.0

    /** How much of the phone's tilt toward the ground the fall leans by. */
    const val TILT_SHARE = 0.6f

    /** Added to gravity's downward part, so a phone lying flat leans the fall next to nothing. */
    const val FLAT = 0.35f

    /** The most the fall leans either way, in radians. */
    const val STEEPEST = 0.38f

    /** The share of the way to its target the lean goes each thirtieth of a second. */
    const val EASE = 0.08f
    private const val EASE_FRAMES_PER_SECOND = 30f

    /** Rates are per this many dp of the field's width, a phone's, up to [MOST_PHONE_WIDTHS] of them. */
    const val PHONE_WIDTH_DP = 393f
    const val MOST_PHONE_WIDTHS = 2.2f

    /** Battery saver keeps this share of the flakes. */
    const val POWER_SAVE_SHARE = 0.5f

    /** The soft dot a flake is a [SnowDepth.scale] of. */
    const val FLAKE_DP = 48f

    /** Each flake's speed, size and opacity vary by these either side; its direction by [DIRECTION_RANGE]. */
    const val SPEED_RANGE = 0.35f
    const val SIZE_RANGE = 0.8f
    const val ALPHA_RANGE = 0.2f
    const val DIRECTION_RANGE = (PI / 18).toFloat()

    /** Flakes are born on a line this far above the field, [EMITTER_WIDTH_SHARE] of its width. */
    const val EMITTER_ABOVE_DP = 16f
    const val EMITTER_WIDTH_SHARE = 1.1f

    /** Over a light page the flakes are fainter and the nearest smaller, since they cross dark text. */
    fun depths(dark: Boolean): List<SnowDepth> = listOf(
        SnowDepth(flakesPerSecond = 12f, dpPerSecond = 26f, scale = 0.08f, alpha = if (dark) 0.35f else 0.5f),
        SnowDepth(flakesPerSecond = 8f, dpPerSecond = 44f, scale = 0.15f, alpha = if (dark) 0.6f else 0.7f),
        SnowDepth(flakesPerSecond = 2.5f, dpPerSecond = 78f, scale = if (dark) 0.28f else 0.22f, alpha = if (dark) 0.9f else 0.8f),
    )

    /**
     * A flake's soft dot, center to edge: on a dark page a near white; white would vanish on a light
     * page, so there a cool gray blue.
     */
    fun flakeStops(dark: Boolean): List<Pair<Float, Color>> = if (dark) {
        val snow = Color(236, 242, 255)
        listOf(0f to snow, 0.35f to snow.copy(alpha = 0.85f), 0.6f to snow.copy(alpha = 0.4f), 1f to snow.copy(alpha = 0f))
    } else {
        listOf(
            0f to Color(172, 186, 208).copy(alpha = 0.9f),
            0.5f to Color(182, 194, 214).copy(alpha = 0.65f),
            0.8f to Color(194, 205, 222).copy(alpha = 0.25f),
            1f to Color(194, 205, 222).copy(alpha = 0f),
        )
    }

    /**
     * The ground's direction from the screen's down, in radians toward the right, from gravity's
     * [right] and [down] parts in the screen's axes, in g: near zero lying flat.
     */
    fun tilt(right: Float, down: Float): Float = atan2(right, abs(down) + FLAT)

    /**
     * [tilt] from a reading of Android's gravity sensor ([x], [y], [z] in the device's axes, which
     * point up, against gravity) with the screen turned [quarterTurns] from its natural way
     * (`Display.getRotation`, counterclockwise turns of the device).
     */
    fun screenTilt(x: Float, y: Float, z: Float, quarterTurns: Int): Float {
        val length = sqrt(x * x + y * y + z * z)
        if (length == 0f) return 0f
        // Up in the screen's axes, right and up the screen; no pair, as it runs at each reading.
        val turns = quarterTurns and 3
        val upRight = when (turns) { 1 -> -y; 2 -> -x; 3 -> y; else -> x }
        val upScreen = when (turns) { 1 -> x; 2 -> -y; 3 -> -x; else -> y }
        // Gravity is the reading turned around: its right part is up's left, its down part up's up.
        return tilt(right = -upRight / length, down = upScreen / length)
    }

    /** Where the lean heads at [seconds] on the frame clock with the phone at [tilt]: wind, gust and tilt, clamped. */
    fun targetLean(seconds: Double, tilt: Float): Float {
        val gust = GUST * sin(seconds * 2 * PI / GUST_PERIOD_SECONDS).toFloat()
        return (WIND + gust + tilt * TILT_SHARE).coerceIn(-STEEPEST, STEEPEST)
    }

    /** [lean] eased toward [target] over [seconds]: [EASE] of the way each thirtieth, at any frame rate. */
    fun eased(lean: Float, target: Float, seconds: Float): Float {
        if (seconds <= 0f) return lean
        val kept = (1f - EASE).pow(seconds * EASE_FRAMES_PER_SECOND)
        return target + (lean - target) * kept
    }

    /** The field is the screen's bounds turned [STEEPEST] either way, so it covers the screen at any lean. */
    fun fieldWidth(width: Float, height: Float): Float = width * cos(STEEPEST) + height * sin(STEEPEST)

    fun fieldHeight(width: Float, height: Float): Float = width * sin(STEEPEST) + height * cos(STEEPEST)

    /** Flakes of [depth] a second over a field [fieldWidthDp] wide: per phone width, capped, halved by [powerSave]. */
    fun birthRate(depth: SnowDepth, fieldWidthDp: Float, powerSave: Boolean): Float {
        val widths = min(fieldWidthDp / PHONE_WIDTH_DP, MOST_PHONE_WIDTHS)
        return depth.flakesPerSecond * widths * if (powerSave) POWER_SAVE_SHARE else 1f
    }

    /** Long enough for the slowest flake of [depth] to cross a field [fieldHeightDp] tall and a flake past it. */
    fun lifetime(depth: SnowDepth, fieldHeightDp: Float): Float =
        (fieldHeightDp + FLAKE_DP) / (depth.dpPerSecond * (1f - SPEED_RANGE))
}
