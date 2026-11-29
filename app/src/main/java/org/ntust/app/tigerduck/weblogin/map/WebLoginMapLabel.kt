package org.ntust.app.tigerduck.weblogin.map

import kotlin.math.max

/** A box on the map in pixels, [left] to [right] across and [top] to [bottom] down. */
data class MapBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun overlaps(other: MapBox): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom

    fun fitsIn(width: Float, height: Float): Boolean = left >= 0f && top >= 0f && right <= width && bottom <= height

    fun grown(by: Float) = MapBox(left - by, top - by, right + by, bottom + by)
}

/**
 * Where the dot's label goes: beside the dot, [gap] away, on the first side that stays on the map
 * and covers none of [keepClear], Taiwan's land when the sign-in is not from Taiwan. The sides, in
 * order: right, left, below and above (centered, then reaching right, then left). With nothing to
 * keep clear and no side on the map, the right one if it fits across, else the left pulled onto it.
 * Null when every side would cover some of [keepClear]: then the page draws no label, so another
 * place's name never sits on Taiwan.
 */
object WebLoginMapLabel {
    fun place(
        dotX: Float,
        dotY: Float,
        width: Float,
        height: Float,
        gap: Float,
        mapWidth: Float,
        mapHeight: Float,
        keepClear: List<MapBox>,
    ): MapBox? {
        val middleTop = (dotY - height / 2).coerceIn(0f, max(0f, mapHeight - height))
        val across = listOf(dotX - width / 2, dotX - gap / 2, dotX + gap / 2 - width)
            .map { it.coerceIn(0f, max(0f, mapWidth - width)) }
        val sides = listOf(box(dotX + gap, middleTop, width, height), box(dotX - gap - width, middleTop, width, height)) +
            listOf(dotY + gap, dotY - gap - height).flatMap { top -> across.map { box(it, top, width, height) } }
        fun clear(side: MapBox) = keepClear.none { side.overlaps(it) }
        val onMap = sides.filter { it.fitsIn(mapWidth, mapHeight) }
        onMap.firstOrNull(::clear)?.let { return it }
        val lastResort = if (dotX + gap + width <= mapWidth) sides[0] else box((dotX - gap - width).coerceAtLeast(0f), middleTop, width, height)
        return lastResort.takeIf(::clear)
    }

    /**
     * What a label keeps clear of: nothing for a sign-in from Taiwan, whose dot is on Taiwan; for any
     * other, every Taiwan ring the map draws ([rings]), each as the box it covers on [viewport]'s map
     * of [width] by [height] pixels, so no islet of Taiwan's is missed.
     */
    fun keepClear(rings: List<MapRing>, viewport: MapViewport, width: Float, height: Float, fromTaiwan: Boolean): List<MapBox> {
        if (fromTaiwan) return emptyList()
        return rings.filter { it.kind.isTaiwan }.map { ring ->
            var left = Float.POSITIVE_INFINITY
            var top = Float.POSITIVE_INFINITY
            var right = Float.NEGATIVE_INFINITY
            var bottom = Float.NEGATIVE_INFINITY
            for (i in 0 until ring.size) {
                val x = viewport.x(ring.points[2 * i].toDouble(), width)
                val y = viewport.y(ring.points[2 * i + 1].toDouble(), height)
                left = minOf(left, x); right = maxOf(right, x); top = minOf(top, y); bottom = maxOf(bottom, y)
            }
            MapBox(left, top, right, bottom)
        }
    }

    private fun box(left: Float, top: Float, width: Float, height: Float) = MapBox(left, top, left + width, top + height)
}
