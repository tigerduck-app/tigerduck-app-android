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
    private val tokyo = MapPoint(35.7, 139.7)

    private fun client(latitude: Double?, longitude: Double?) =
        WebClient("Chrome", "macOS", "Taipei", null, "TW", latitude, longitude, null)

    @Test
    fun `a point in or near Taiwan gets Taiwan's map, and any other the world's`() {
        for (point in listOf(taipei, kinmen, matsu, penghu, orchidIsland)) {
            assertEquals("$point", MapArea.TAIWAN, WebLoginMapArea.areaOf(point))
        }
        for (point in listOf(tokyo, MapPoint(40.7, -74.0), MapPoint(-33.9, 151.2), MapPoint(22.3, 114.2), MapPoint(14.6, 121.0))) {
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
    fun `the bundled outlines read, Taiwan's counties among them`() {
        val world = WebLoginMapData.read(asset(WebLoginMapData.WORLD_ASSET).inputStream())
        val taiwan = WebLoginMapData.read(asset(WebLoginMapData.TAIWAN_ASSET).inputStream())
        assertTrue(world.size > 150 && world.all { it.kind == MapRing.Kind.LAND })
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
        val bytes = listOf(WebLoginMapData.WORLD_ASSET, WebLoginMapData.TAIWAN_ASSET).sumOf { asset(it).length() }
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
