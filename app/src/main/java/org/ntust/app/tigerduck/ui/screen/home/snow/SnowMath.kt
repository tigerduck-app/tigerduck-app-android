// The falling snow's look and the gravity it falls along, as the iPhone's SnowfallView
// (tigerduck-app#1244) gives them. Plain math, so it is tested without a screen.

package org.ntust.app.tigerduck.ui.screen.home.snow

import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sin
import kotlin.math.sqrt

/** How the flakes of one of [SnowField.depths] look: each about [scale] of a 48 dp soft dot, at about [alpha]. */
internal class SnowLook(val scale: Float, val alpha: Float)

internal object Snow {
    /** The fall's lean from straight down with the phone upright, in radians toward the right. */
    const val WIND = 0.14f

    /** The gust on top of [WIND], a sine of this many radians every [GUST_PERIOD_SECONDS]. */
    const val GUST = 0.05f
    const val GUST_PERIOD_SECONDS = 9.0

    /** Added to gravity's downward part, so a phone lying flat turns gravity next to nothing. */
    const val FLAT = 0.35f

    /** The soft dot a flake is a [SnowLook.scale] of, in dp. */
    const val FLAKE_DP = 48f

    /** Battery saver keeps this share of the flakes. */
    const val POWER_SAVE_SHARE = 0.5f

    /** Frames drawn a second, and with battery saver on. */
    const val FRAMES_PER_SECOND = 60
    const val POWER_SAVE_FRAMES_PER_SECOND = 30

    /**
     * How each depth looks. Over a light page the flakes are fainter and the nearest smaller, since
     * they cross dark text.
     */
    fun looks(dark: Boolean): Array<SnowLook> = arrayOf(
        SnowLook(scale = 0.08f, alpha = if (dark) 0.175f else 0.25f),
        SnowLook(scale = 0.15f, alpha = if (dark) 0.3f else 0.35f),
        SnowLook(scale = if (dark) 0.28f else 0.22f, alpha = if (dark) 0.45f else 0.4f),
    )

    /** A flake's opacity: its depth's and its own [offset], never quite gone. */
    fun alpha(look: SnowLook, offset: Float): Float = (look.alpha + offset).coerceIn(0.05f, 1f)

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
