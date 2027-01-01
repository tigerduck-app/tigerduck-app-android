// The falling snow's look and the gravity it falls along, as the iPhone's SnowfallView
// (tigerduck-app#1244, #1322, #1366) gives them. Plain math, so it is tested without a screen.

package org.ntust.app.tigerduck.ui.screen.home.snow

import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sin
import kotlin.math.sqrt

/** How the flakes of one of [SnowField.depths] look: each about [scale] of a 48 dp lump, at about [alpha]. */
internal class SnowLook(val scale: Float, val alpha: Float)

/** An ellipse of a lump around [x], [y] with radii [a] across and [b] down, in shares of the flake's side. */
internal class SnowGrain(val x: Float, val y: Float, val a: Float, val b: Float)

internal object Snow {
    /** The fall's lean from straight down with the phone upright, in radians toward the right. */
    const val WIND = 0.14f

    /** The gust on top of [WIND], a sine of this many radians every [GUST_PERIOD_SECONDS]. */
    const val GUST = 0.05f
    const val GUST_PERIOD_SECONDS = 9.0

    /** Added to gravity's downward part, so a phone lying flat turns gravity next to nothing. */
    const val FLAT = 0.35f

    /** The lump a flake is a [SnowLook.scale] of, in dp. */
    const val FLAKE_DP = 48f

    /** Battery saver keeps this share of the flakes. */
    const val POWER_SAVE_SHARE = 0.5f

    /** Frames drawn a second, and with battery saver on. */
    const val FRAMES_PER_SECOND = 60
    const val POWER_SAVE_FRAMES_PER_SECOND = 30

    /** How each depth looks: over a light page the farther ones a little stronger, to show at all. */
    fun looks(dark: Boolean): Array<SnowLook> = arrayOf(
        SnowLook(scale = 0.075f, alpha = if (dark) 0.3f else 0.35f),
        SnowLook(scale = 0.105f, alpha = if (dark) 0.45f else 0.5f),
        SnowLook(scale = 0.14f, alpha = 0.6f),
    )

    /** A flake's opacity: its depth's and its own [offset], never quite gone. */
    fun alpha(look: SnowLook, offset: Float): Float = (look.alpha + offset).coerceIn(0.05f, 1f)

    /** The flakes' color: a near white, but on a light page, where white would vanish, a cool gray blue. */
    fun flakeColor(dark: Boolean): Color = if (dark) Color(236, 242, 255) else Color(172, 186, 208)

    /** How soft a lump's edge is: its blur's standard deviation, in dp of a [FLAKE_DP] flake. */
    const val EDGE_DP = 2.5f

    /** The lumps the flakes are drawn as, each of grains that run together. */
    val SHAPES: List<List<SnowGrain>> = listOf(
        listOf(SnowGrain(0.42f, 0.52f, 0.27f, 0.18f), SnowGrain(0.62f, 0.44f, 0.2f, 0.16f)),
        listOf(
            SnowGrain(0.44f, 0.4f, 0.22f, 0.19f), SnowGrain(0.6f, 0.36f, 0.15f, 0.13f),
            SnowGrain(0.42f, 0.6f, 0.15f, 0.17f), SnowGrain(0.56f, 0.52f, 0.16f, 0.14f),
        ),
        listOf(SnowGrain(0.36f, 0.52f, 0.17f, 0.16f), SnowGrain(0.53f, 0.45f, 0.2f, 0.18f), SnowGrain(0.69f, 0.56f, 0.15f, 0.13f)),
        listOf(SnowGrain(0.44f, 0.38f, 0.17f, 0.2f), SnowGrain(0.48f, 0.56f, 0.2f, 0.17f), SnowGrain(0.62f, 0.62f, 0.15f, 0.12f)),
        listOf(
            SnowGrain(0.5f, 0.42f, 0.21f, 0.15f), SnowGrain(0.36f, 0.56f, 0.16f, 0.11f),
            SnowGrain(0.64f, 0.57f, 0.17f, 0.12f), SnowGrain(0.5f, 0.54f, 0.16f, 0.11f),
        ),
        listOf(SnowGrain(0.46f, 0.5f, 0.2f, 0.25f), SnowGrain(0.58f, 0.38f, 0.16f, 0.15f)),
    )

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

    /**
     * Gravity's direction at [seconds] on the frame clock with the phone at [tilt], in radians toward
     * the right: wind, gust and tilt. [SnowField] turns toward it, up to its steepest.
     */
    fun gravity(seconds: Double, tilt: Float): Float =
        WIND + GUST * sin(seconds * 2 * PI / GUST_PERIOD_SECONDS).toFloat() + tilt
}

/**
 * Holds the fall to [framesPerSecond] on a faster screen: whole screen frames are skipped, so the
 * motion stays even, and never so many that it falls below that, so a 90 Hz screen draws them all.
 */
internal class FramePacer {
    var framesPerSecond = Snow.FRAMES_PER_SECOND
    private var lastSeen = 0L
    private var lastDue = 0L

    /** Whether the screen frame at [now] nanoseconds is drawn: when waiting for the next would be too late. */
    fun due(now: Long): Boolean {
        val interval = now - lastSeen
        lastSeen = now
        // A tenth over, so frames a little uneven still count as on time.
        if (now - lastDue + interval <= 1_100_000_000L / framesPerSecond) return false
        lastDue = now
        return true
    }
}
