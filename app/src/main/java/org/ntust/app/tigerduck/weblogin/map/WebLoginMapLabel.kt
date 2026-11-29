package org.ntust.app.tigerduck.weblogin.map

import kotlin.math.max

/** A box on the map in pixels, [left] to [right] across and [top] to [bottom] down. */
data class MapBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun overlaps(other: MapBox): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom

    /** How much of [other] this covers, in square pixels. */
    fun overlapArea(other: MapBox): Float =
        max(0f, minOf(right, other.right) - max(left, other.left)) * max(0f, minOf(bottom, other.bottom) - max(top, other.top))

    fun fitsIn(width: Float, height: Float): Boolean = left >= 0f && top >= 0f && right <= width && bottom <= height

    fun grown(by: Float) = MapBox(left - by, top - by, right + by, bottom + by)

    companion object {
        /** [area]'s degrees as they land on [viewport]'s map, [width] by [height] pixels. */
        fun of(area: MapViewport, viewport: MapViewport, width: Float, height: Float) = MapBox(
            viewport.x(area.west, width), viewport.y(area.north, height),
            viewport.x(area.east, width), viewport.y(area.south, height),
        )
    }
}

/**
 * Where the dot's label goes: beside the dot, [gap] away, on the first side that stays on the map
 * and covers none of [keepClear], Taiwan's land when the sign-in is not from Taiwan, so another
 * place's name never sits on Taiwan. The sides, in order: right, left, below and above (centered,
 * then reaching right, then left). With no side clear, the one on the map covering the least of
 * them; with none on the map, the right one pulled onto it, else the left.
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
    ): MapBox {
        val middleTop = (dotY - height / 2).coerceIn(0f, max(0f, mapHeight - height))
        val across = listOf(dotX - width / 2, dotX - gap / 2, dotX + gap / 2 - width)
            .map { it.coerceIn(0f, max(0f, mapWidth - width)) }
        val sides = listOf(box(dotX + gap, middleTop, width, height), box(dotX - gap - width, middleTop, width, height)) +
            listOf(dotY + gap, dotY - gap - height).flatMap { top -> across.map { box(it, top, width, height) } }
        val onMap = sides.filter { it.fitsIn(mapWidth, mapHeight) }
        fun covered(side: MapBox) = keepClear.sumOf { side.overlapArea(it).toDouble() }
        return onMap.firstOrNull { side -> keepClear.none { side.overlaps(it) } }
            ?: onMap.minByOrNull(::covered)
            ?: if (dotX + gap + width <= mapWidth) sides[0] else box((dotX - gap - width).coerceAtLeast(0f), middleTop, width, height)
    }

    private fun box(left: Float, top: Float, width: Float, height: Float) = MapBox(left, top, left + width, top + height)
}
