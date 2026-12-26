// The snow bank's outline and look, as the iPhone's SnowBank and Drift (HomeSnowfall.swift):
// a back ridge and front mounds through fixed crests, each lit at its crest and shaded below.

package org.ntust.app.tigerduck.ui.screen.home.snow

import androidx.compose.ui.graphics.Color

/** A crest of a drift: [x] a share of the bank's width, [heightDp] above its bottom. */
internal data class Crest(val x: Float, val heightDp: Float)

/** One step of a drift's outline, in pixels from the bank's top left. */
internal sealed interface DriftStep {
    data class MoveTo(val x: Float, val y: Float) : DriftStep
    data class LineTo(val x: Float, val y: Float) : DriftStep
    data class QuadTo(val controlX: Float, val controlY: Float, val x: Float, val y: Float) : DriftStep
    data object Close : DriftStep
}

internal object SnowBankShape {
    /** The bank's height; the crests are measured against it. */
    const val HEIGHT_DP = 112f

    val BACK_RIDGE: List<Crest> = listOf(
        Crest(0f, 93f), Crest(0.05f, 99f), Crest(0.14f, 95f), Crest(0.2f, 98f), Crest(0.34f, 104f), Crest(0.46f, 97f),
        Crest(0.53f, 99f), Crest(0.67f, 108f), Crest(0.79f, 98f), Crest(0.9f, 103f), Crest(1f, 96f),
    )

    val FRONT_MOUNDS: List<Crest> = listOf(
        Crest(0f, 76f), Crest(0.06f, 88f), Crest(0.15f, 79f), Crest(0.24f, 70f), Crest(0.37f, 84f), Crest(0.44f, 81f),
        Crest(0.55f, 68f), Crest(0.7f, 87f), Crest(0.78f, 83f), Crest(0.88f, 72f), Crest(0.95f, 86f), Crest(1f, 78f),
    )

    /**
     * A drift over a bank [width] by [height] pixels: up from the bottom left to the first crest,
     * a curve through the midpoint of each crest and the next with the crest as its control, on to
     * the last crest, and back along the bottom.
     */
    fun outline(crests: List<Crest>, width: Float, height: Float): List<DriftStep> {
        val perDp = height / HEIGHT_DP
        val points = crests.map { (it.x * width) to (height - it.heightDp * perDp) }
        if (points.isEmpty()) return emptyList()
        return buildList {
            add(DriftStep.MoveTo(0f, height))
            add(DriftStep.LineTo(points.first().first, points.first().second))
            points.zipWithNext().forEach { (from, to) ->
                val (x, y) = from
                val (nextX, nextY) = to
                add(DriftStep.QuadTo(x, y, (x + nextX) / 2, (y + nextY) / 2))
            }
            val (lastX, lastY) = points.last()
            add(DriftStep.QuadTo(lastX, lastY, lastX, lastY))
            add(DriftStep.LineTo(width, height))
            add(DriftStep.Close)
        }
    }
}

/** A shadow under a drift, as SwiftUI's `shadow(color:radius:y:)`: [radiusDp] of blur, [dyDp] down. */
internal data class Shadow(val color: Color, val radiusDp: Float, val dyDp: Float)

/**
 * How a drift is filled: a vertical gradient through [stops], from [from] to [to] of the bank's
 * height (its ends padded with the first and last color), over [shadow].
 */
internal data class DriftLook(val stops: List<Pair<Float, Color>>, val from: Float, val to: Float, val shadow: Shadow)

/** The bank's two drifts, [back] then [front], in a mode. */
internal data class SnowBankLook(val back: DriftLook, val front: DriftLook) {
    companion object {
        fun of(dark: Boolean): SnowBankLook = if (dark) DARK else LIGHT

        private val DARK = SnowBankLook(
            back = DriftLook(
                stops = listOf(0f to Color(0xFF8EA0C4), 0.25f to Color(0xFF586688), 1f to Color(0xFF262E44)),
                from = 0.06f,
                to = 0.55f,
                shadow = Shadow(Color(0xFF96AFDC).copy(alpha = 0.28f), radiusDp = 5f, dyDp = -1f),
            ),
            front = DriftLook(
                stops = listOf(
                    0f to Color(0xFFB8C8E4), 0.3f to Color(0xFF7080A2), 0.65f to Color(0xFF3A445E), 1f to Color(0xFF1E2436),
                ),
                from = 0.2f,
                to = 1f,
                shadow = Shadow(Color.Black.copy(alpha = 0.45f), radiusDp = 4f, dyDp = -2f),
            ),
        )

        private val LIGHT = SnowBankLook(
            back = DriftLook(
                stops = listOf(0f to Color(0xFFEEF2FA), 0.35f to Color(0xFFD0DBEC), 1f to Color(0xFFC8D4E8)),
                from = 0.06f,
                to = 0.75f,
                shadow = Shadow(Color(0xFF788CAF).copy(alpha = 0.25f), radiusDp = 3f, dyDp = -1f),
            ),
            front = DriftLook(
                stops = listOf(0f to Color.White, 0.4f to Color(0xFFF7F9FD), 1f to Color(0xFFE2E9F5)),
                from = 0.2f,
                to = 1f,
                shadow = Shadow(Color(0xFF60769C).copy(alpha = 0.22f), radiusDp = 5f, dyDp = -3f),
            ),
        )
    }
}
