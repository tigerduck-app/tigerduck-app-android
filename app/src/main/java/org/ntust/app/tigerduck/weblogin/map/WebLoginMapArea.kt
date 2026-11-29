package org.ntust.app.tigerduck.weblogin.map

import org.ntust.app.tigerduck.weblogin.WebClient
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/** Which map the sign-in page draws for a point. */
enum class MapArea { TAIWAN, WORLD }

/** A coarse point, as the backend gives it: degrees to one decimal place. */
data class MapPoint(val latitude: Double, val longitude: Double)

/**
 * What a map shows, in degrees: an equirectangular window from [west] to [east] and [south] to
 * [north], each degree of longitude [xScale] as wide as one of latitude, as it is at the window's
 * middle latitude. A box of [aspect] (width over height) shows it whole, at one scale both ways.
 */
data class MapViewport(val west: Double, val east: Double, val south: Double, val north: Double, val xScale: Double) {
    val aspect: Double get() = (east - west) * xScale / (north - south)

    /** Where [longitude] falls across a box [width] wide. */
    fun x(longitude: Double, width: Float): Float = ((longitude - west) / (east - west) * width).toFloat()

    /** Where [latitude] falls down a box [height] high. */
    fun y(latitude: Double, height: Float): Float = ((north - latitude) / (north - south) * height).toFloat()
}

/**
 * The map for a sign-in's point: Taiwan's counties for a point in or near Taiwan, Kinmen, Matsu and
 * Penghu included, and the world's countries otherwise. Each is drawn in a box of a fixed shape, so
 * the page does not jump between answers, and the window is widened to fill it.
 */
object WebLoginMapArea {
    /** Width over height of Taiwan's box, which fits the island beside its neighbors' coasts. */
    const val TAIWAN_ASPECT = 4.0 / 3.0

    /** Where a point counts as near Taiwan: the islands and the sea between them. */
    private val NEAR_TAIWAN = MapViewport(west = 117.8, east = 122.8, south = 21.3, north = 26.6, xScale = 1.0)

    /**
     * Taiwan's own window, before a point outside it widens it: the main island, Penghu, and Kinmen
     * and Matsu on every map of Taiwan, wherever the point is. Leaving either out drops a county.
     */
    private val TAIWAN = MapViewport(west = 118.1, east = 122.2, south = 21.8, north = 26.5, xScale = 1.0)
    private const val TAIWAN_MARGIN = 0.3

    /** The world, but for the poles, where no browser signs in from. */
    private val WORLD = MapViewport(west = -180.0, east = 180.0, south = -58.0, north = 84.0, xScale = 1.0)
    private const val WORLD_MARGIN = 3.0
    val WORLD_ASPECT: Double = WORLD.aspect

    /** The map point [client] gives, null without one: then the page draws no map. */
    fun pointOf(client: WebClient): MapPoint? {
        val latitude = client.latitude ?: return null
        val longitude = client.longitude ?: return null
        return MapPoint(latitude, longitude).takeIf { latitude in -90.0..90.0 && longitude in -180.0..180.0 }
    }

    fun areaOf(point: MapPoint): MapArea =
        if (point.longitude in NEAR_TAIWAN.west..NEAR_TAIWAN.east && point.latitude in NEAR_TAIWAN.south..NEAR_TAIWAN.north) {
            MapArea.TAIWAN
        } else {
            MapArea.WORLD
        }

    /** The window [area]'s box shows for [point], with the point inside it, at the box's shape. */
    fun viewportOf(area: MapArea, point: MapPoint): MapViewport = when (area) {
        MapArea.TAIWAN -> fitted(around(TAIWAN, point, TAIWAN_MARGIN), TAIWAN_ASPECT, scaleLongitude = true)
        // The whole world as the plain grid every world map starts from.
        MapArea.WORLD -> fitted(around(WORLD, point, WORLD_MARGIN), WORLD_ASPECT, scaleLongitude = false)
    }

    /** The box's shape for [area]. */
    fun aspectOf(area: MapArea): Double = when (area) {
        MapArea.TAIWAN -> TAIWAN_ASPECT
        MapArea.WORLD -> WORLD_ASPECT
    }

    /** [base] grown to hold [point] with [margin] degrees around it, the poles as far as it goes. */
    private fun around(base: MapViewport, point: MapPoint, margin: Double) = base.copy(
        west = min(base.west, point.longitude - margin),
        east = max(base.east, point.longitude + margin),
        south = max(-90.0, min(base.south, point.latitude - margin)),
        north = min(90.0, max(base.north, point.latitude + margin)),
    )

    /** [window] widened about its middle to [aspect], longitude scaled as at its middle latitude when [scaleLongitude]. */
    private fun fitted(window: MapViewport, aspect: Double, scaleLongitude: Boolean): MapViewport {
        val middle = (window.south + window.north) / 2
        val xScale = if (scaleLongitude) cos(Math.toRadians(middle)).coerceAtLeast(MIN_X_SCALE) else 1.0
        val scaled = window.copy(xScale = xScale)
        return if (scaled.aspect < aspect) {
            val width = aspect * (scaled.north - scaled.south) / scaled.xScale
            val center = (scaled.west + scaled.east) / 2
            scaled.copy(west = center - width / 2, east = center + width / 2)
        } else {
            val height = (scaled.east - scaled.west) * scaled.xScale / aspect
            val center = (scaled.south + scaled.north) / 2
            scaled.copy(south = center - height / 2, north = center + height / 2)
        }
    }

    // A window around a pole would otherwise squeeze its longitudes to nothing.
    private const val MIN_X_SCALE = 0.2
}
