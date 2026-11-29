package org.ntust.app.tigerduck.weblogin.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.weblogin.WebClient
import java.io.File
import java.io.IOException

/**
 * The sign-in page's map: which one a point gets, where the point lands on it, and the outlines it
 * draws, which the app carries itself so that drawing them asks no one.
 */
class WebLoginMapTest {
    private val taipei = MapPoint(25.0, 121.5)
    private val kinmen = MapPoint(24.4, 118.3)
    private val matsu = MapPoint(26.2, 120.0)
    private val penghu = MapPoint(23.6, 119.6)
    private val orchidIsland = MapPoint(22.0, 121.5)
    private val xiamen = MapPoint(24.5, 118.1)
    private val tokyo = MapPoint(35.7, 139.7)

    // Hong Kong, Macau, Shanghai, Beijing, Seoul, Tokyo, Sapporo, Okinawa, Manila, Hanoi.
    private val eastAsia = listOf(
        MapPoint(22.3, 114.2), MapPoint(22.2, 113.5), MapPoint(31.2, 121.5), MapPoint(39.9, 116.4), MapPoint(37.6, 127.0),
        tokyo, MapPoint(43.1, 141.4), MapPoint(26.2, 127.7), MapPoint(14.6, 121.0), MapPoint(21.0, 105.8),
    )
    private val taipeiCity = MapPoint(25.04, 121.56)

    private fun client(latitude: Double?, longitude: Double?) =
        WebClient("Chrome", "macOS", "Taipei", null, "TW", latitude, longitude, null)

    @Test
    fun `a point in or near Taiwan gets Taiwan's map, one in East Asia the region's, and any other the world's`() {
        for (point in listOf(taipei, kinmen, matsu, penghu, orchidIsland, xiamen)) {
            assertEquals("$point", MapArea.TAIWAN, WebLoginMapArea.areaOf(point))
        }
        for (point in eastAsia) {
            assertEquals("$point", MapArea.EAST_ASIA, WebLoginMapArea.areaOf(point))
        }
        // Frankfurt, San Francisco, Sydney, New York, Delhi, Ulaanbaatar.
        val world = listOf(MapPoint(50.1, 8.7), MapPoint(37.8, -122.4), MapPoint(-33.9, 151.2), MapPoint(40.7, -74.0), MapPoint(28.6, 77.2), MapPoint(47.9, 106.9))
        for (point in world) {
            assertEquals("$point", MapArea.WORLD, WebLoginMapArea.areaOf(point))
        }
    }

    @Test
    fun `no map without both coordinates`() {
        assertNull(WebLoginMapArea.pointOf(client(null, null)))
        assertNull(WebLoginMapArea.pointOf(client(25.0, null)))
        assertNull(WebLoginMapArea.pointOf(client(null, 121.5)))
        assertEquals(taipei, WebLoginMapArea.pointOf(client(25.0, 121.5)))
    }

    @Test
    fun `the point projects inside its map, at the box's shape`() {
        val points = listOf(taipei, kinmen, matsu, penghu, orchidIsland, tokyo) +
            (-90..90 step 15).flatMap { lat -> (-180..180 step 30).map { lon -> MapPoint(lat.toDouble(), lon.toDouble()) } } +
            listOf(MapPoint(26.6, 117.8), MapPoint(21.3, 122.8), MapPoint(-77.8, 166.7))
        val width = 1000f
        for (point in points) {
            val area = WebLoginMapArea.areaOf(point)
            val viewport = WebLoginMapArea.viewportOf(area, point)
            val aspect = WebLoginMapArea.aspectOf(area)
            assertEquals("$point", aspect, viewport.aspect, 1e-9)
            val height = (width / aspect).toFloat()
            val x = viewport.x(point.longitude, width)
            val y = viewport.y(point.latitude, height)
            assertTrue("$point x $x", x in 0f..width)
            assertTrue("$point y $y", y in 0f..height)
        }
    }

    @Test
    fun `Taiwan's map shows the whole main island and Penghu for a Taipei point`() {
        val viewport = WebLoginMapArea.viewportOf(MapArea.TAIWAN, taipei)
        assertTrue(viewport.west <= 119.3 && viewport.east >= 122.0)
        assertTrue(viewport.south <= 21.9 && viewport.north >= 25.3)
    }

    @Test
    fun `Taiwan's map always holds Kinmen and Matsu, wherever in Taiwan the point is`() {
        // The far ends of Taiwan's land: Lesser Kinmen's west, Dongyin's north and east, Juguang,
        // Pengjia Islet, Orchid Island's south. A map of Taiwan without Kinmen or Matsu drops a county.
        val ends = listOf(MapPoint(24.43, 118.22), MapPoint(26.37, 120.49), MapPoint(25.96, 119.94), MapPoint(25.63, 122.07), MapPoint(22.0, 121.55))
        val kaohsiung = MapPoint(22.6, 120.3)
        val hualien = MapPoint(24.0, 121.6)
        for (point in listOf(taipei, kaohsiung, hualien, penghu, orchidIsland, kinmen, matsu)) {
            val viewport = WebLoginMapArea.viewportOf(MapArea.TAIWAN, point)
            for (end in ends) {
                assertTrue(
                    "$end outside the map for $point: $viewport",
                    end.longitude in viewport.west..viewport.east && end.latitude in viewport.south..viewport.north,
                )
            }
        }
    }

    @Test
    fun `East Asia's map holds Taiwan's main island and the point, apart and off its edges`() {
        assertEquals(WebLoginMapArea.TAIWAN_ASPECT, WebLoginMapArea.aspectOf(MapArea.EAST_ASIA), 1e-9)
        val width = 1000f
        val edge = width / 20
        for (point in eastAsia) {
            val viewport = WebLoginMapArea.viewportOf(MapArea.EAST_ASIA, point)
            val height = (width / viewport.aspect).toFloat()
            // Taiwan's main island, from Tainan's coast to Sandiao Cape and from Eluanbi to Fugui Cape.
            val left = viewport.x(120.0, width)
            val right = viewport.x(122.1, width)
            val top = viewport.y(25.3, height)
            val bottom = viewport.y(21.9, height)
            val x = viewport.x(point.longitude, width)
            val y = viewport.y(point.latitude, height)
            for ((what, at) in listOf("Taiwan's west" to left, "Taiwan's east" to right, "the point" to x)) {
                assertTrue("$what at $at for $point: $viewport", at in edge..width - edge)
            }
            for ((what, at) in listOf("Taiwan's north" to top, "Taiwan's south" to bottom, "the point" to y)) {
                assertTrue("$what at $at for $point: $viewport", at in edge..height - edge)
            }
            // The dot a tenth of the map's width from the island at least, so neither covers the other.
            val apart = Math.hypot(maxOf(0f, left - x, x - right).toDouble(), maxOf(0f, top - y, y - bottom).toDouble())
            assertTrue("$point $apart", apart >= width / 10)
        }
    }

    @Test
    fun `every window lies inside the region its asset's neighbors were cut to`() {
        // tools/maps cuts the neighbors' coasts to a region: a window past it would show sea where land is.
        val script = file("tools/maps/build_web_login_maps.py").readText()
        for ((area, name) in listOf(MapArea.TAIWAN to "TAIWAN_REGION", MapArea.EAST_ASIA to "EAST_ASIA_REGION")) {
            val numbers = Regex("^$name = \\(([^)]*)\\)", RegexOption.MULTILINE).find(script)?.groupValues?.get(1)
            val (west, south, east, north) = numbers!!.split(",").map { it.trim().toDouble() }
            // Every quarter degree from 60E to 180E and from 5S to 70N.
            for (lat in -20..280) {
                for (lon in 240..720) {
                    val point = MapPoint(lat / 4.0, lon / 4.0)
                    if (WebLoginMapArea.areaOf(point) != area) continue
                    val viewport = WebLoginMapArea.viewportOf(area, point)
                    val inside = viewport.west >= west && viewport.east <= east && viewport.south >= south && viewport.north <= north
                    assertTrue("$point: $viewport", inside)
                }
            }
        }
    }

    @Test
    fun `Taiwan is its own land on the world's and East Asia's maps, and nothing else is`() {
        for (name in listOf(WebLoginMapData.WORLD_ASSET, WebLoginMapData.EAST_ASIA_ASSET)) {
            val rings = WebLoginMapData.read(asset(name).inputStream())
            val own = rings.filter { it.kind.isTaiwan }
            assertTrue(name, own.isNotEmpty() && rings.all { it.kind.isTaiwan || it.kind == MapRing.Kind.LAND })
            // Every ring of Taiwan's lies around Taiwan, Kinmen and Matsu, where Taiwan's own map is drawn for.
            for (ring in own) {
                for (i in 0 until ring.size) {
                    val point = MapPoint(ring.points[2 * i + 1].toDouble(), ring.points[2 * i].toDouble())
                    assertEquals("$name $point", MapArea.TAIWAN, WebLoginMapArea.areaOf(point))
                }
            }
            assertTrue(name, own.any { it.holds(taipeiCity) })
            assertFalse(name, rings.filter { !it.kind.isTaiwan }.any { it.holds(taipeiCity) })
        }
    }

    @Test
    fun `Taiwan's land is drawn last on every map, over any neighbor's coarser coast`() {
        for (area in MapArea.entries) {
            val kinds = WebLoginMapData.read(asset(WebLoginMapData.assetOf(area)).inputStream()).map { it.kind.isTaiwan }
            assertTrue("$area", kinds.contains(true))
            assertEquals("$area", kinds.sorted(), kinds)
        }
    }

    @Test
    fun `the bundled outlines read, Taiwan's counties among them`() {
        val world = WebLoginMapData.read(asset(WebLoginMapData.WORLD_ASSET).inputStream())
        val taiwan = WebLoginMapData.read(asset(WebLoginMapData.TAIWAN_ASSET).inputStream())
        assertTrue(world.size > 150)
        val counties = taiwan.filter { it.kind == MapRing.Kind.COUNTY }
        assertTrue(counties.size >= 21)
        assertTrue(taiwan.any { it.kind == MapRing.Kind.NEIGHBOR })
        // Every county and island of Taiwan's lies where Taiwan's map is drawn for.
        for (ring in taiwan.filter { it.kind != MapRing.Kind.NEIGHBOR }) {
            for (i in 0 until ring.size) {
                val point = MapPoint(ring.points[2 * i + 1].toDouble(), ring.points[2 * i].toDouble())
                assertEquals("$point", MapArea.TAIWAN, WebLoginMapArea.areaOf(point))
            }
        }
    }

    @Test
    fun `Taiwan's own land is drawn under its outlying islands, Kinmen, Matsu and Penghu`() {
        val taiwan = WebLoginMapData.read(asset(WebLoginMapData.TAIWAN_ASSET).inputStream())
        val own = taiwan.filter { it.kind != MapRing.Kind.NEIGHBOR }
        // Nangan (Matsu), Kinmen, and Magong (Penghu): some of Taiwan's own outline within 0.1 degrees.
        for (place in listOf(MapPoint(26.16, 119.95), kinmen, MapPoint(23.57, 119.58))) {
            val near = own.any { ring ->
                (0 until ring.size).any { i ->
                    Math.abs(ring.points[2 * i + 1] - place.latitude) < 0.1 && Math.abs(ring.points[2 * i] - place.longitude) < 0.1
                }
            }
            assertTrue("$place", near)
        }
    }

    @Test
    fun `the bundled outlines stay small`() {
        val bytes = MapArea.entries.sumOf { asset(WebLoginMapData.assetOf(it)).length() }
        assertTrue("$bytes bytes", bytes <= 300 * 1024)
    }

    @Test
    fun `a file that is not a map is refused`() {
        for (bytes in listOf(ByteArray(0), "TDM2".toByteArray(), "TDM1".toByteArray(), asset(WebLoginMapData.TAIWAN_ASSET).readBytes().copyOf(100))) {
            val refused = try {
                WebLoginMapData.read(bytes.inputStream())
                false
            } catch (_: IOException) {
                true
            }
            assertTrue(refused)
        }
    }

    @Test
    fun `the map asks no one, nothing that draws it reaches the network`() {
        val sources = listOf(
            "weblogin/map/WebLoginMapData.kt",
            "weblogin/map/WebLoginMapArea.kt",
            "ui/screen/weblogin/WebLoginMap.kt",
        ).map { source(it) }
        for (source in sources) {
            for (network in listOf("okhttp", "java.net", "HttpURLConnection", "WebView", "retrofit", "Uri.parse")) {
                assertFalse(network, source.contains(network))
            }
        }
    }

    /** Whether [point] lies inside the ring, by the crossings of a ray east from it. */
    private fun MapRing.holds(point: MapPoint): Boolean {
        val x = point.longitude.toFloat()
        val y = point.latitude.toFloat()
        var inside = false
        var j = size - 1
        for (i in 0 until size) {
            val (xi, yi) = points[2 * i] to points[2 * i + 1]
            val (xj, yj) = points[2 * j] to points[2 * j + 1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    private fun asset(name: String): File = file("src/main/assets/$name")

    private fun source(rel: String): String = file("src/main/java/org/ntust/app/tigerduck/$rel").readText()

    private fun file(path: String): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            File(dir, path).let { if (it.isFile) return it }
            File(dir, "app/$path").let { if (it.isFile) return it }
            dir = dir.parentFile
        }
        error("$path not found")
    }
}
