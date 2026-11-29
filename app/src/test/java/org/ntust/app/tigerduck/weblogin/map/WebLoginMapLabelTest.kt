package org.ntust.app.tigerduck.weblogin.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Where the map's label goes: beside its dot, on the map, and never on Taiwan when the sign-in is
 * from somewhere else.
 */
class WebLoginMapLabelTest {
    private val gap = 40f

    private fun place(x: Float, y: Float, width: Float, keepClear: List<MapBox> = emptyList()) =
        WebLoginMapLabel.place(x, y, width, 70f, gap, 1000f, 750f, keepClear)

    private val rings = MapArea.entries.associateWith { WebLoginMapData.read(asset(WebLoginMapData.assetOf(it)).inputStream()) }

    /**
     * The label of a sign-in from another country at [point], placed as the page places it, checked
     * against every Taiwan ring the bundled map draws, each as the box it covers.
     */
    private fun placeOnMap(name: String, point: MapPoint, labelWidthShare: Float): MapBox? {
        val area = WebLoginMapArea.areaOf(point)
        val viewport = WebLoginMapArea.viewportOf(area, point)
        val width = 1000f
        val height = (width / WebLoginMapArea.aspectOf(area)).toFloat()
        val taiwan = rings.getValue(area).filter { it.kind.isTaiwan }.map { ring ->
            val xs = (0 until ring.size).map { viewport.x(ring.points[2 * it].toDouble(), width) }
            val ys = (0 until ring.size).map { viewport.y(ring.points[2 * it + 1].toDouble(), height) }
            MapBox(xs.min(), ys.min(), xs.max(), ys.max())
        }
        assertTrue("no Taiwan on the map for $name", taiwan.isNotEmpty())
        val keepClear = WebLoginMapLabel.keepClear(rings.getValue(area), viewport, width, height, fromTaiwan = false)
        val label = WebLoginMapLabel.place(
            viewport.x(point.longitude, width), viewport.y(point.latitude, height),
            width * labelWidthShare, 70f, gap, width, height, keepClear,
        )
        if (label != null) {
            assertTrue("$name ($labelWidthShare) off the map: $label", label.fitsIn(width, height))
            val covered = taiwan.filter { label.overlaps(it) }
            assertTrue("$name ($labelWidthShare) on Taiwan's land $covered: $label", covered.isEmpty())
        }
        return label
    }

    private fun asset(name: String): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            listOf(File(dir, "src/main/assets/$name"), File(dir, "app/src/main/assets/$name")).firstOrNull { it.isFile }?.let { return it }
            dir = dir.parentFile
        }
        error("$name not found")
    }

    @Test
    fun `the label sits right of the dot when there is room`() {
        assertEquals(MapBox(140f, 65f, 340f, 135f), place(100f, 100f, 200f))
    }

    @Test
    fun `a label with no room on the right goes left`() {
        assertEquals(MapBox(660f, 65f, 860f, 135f), place(900f, 100f, 200f))
    }

    @Test
    fun `a label that would sit on Taiwan goes to the other side`() {
        val taiwan = MapBox(400f, 50f, 450f, 150f)
        assertEquals(MapBox(60f, 65f, 260f, 135f), place(300f, 100f, 200f, listOf(taiwan)))
    }

    @Test
    fun `a label hemmed in by the map's edge and Taiwan goes below the dot, clear of Taiwan`() {
        val taiwan = MapBox(650f, 50f, 750f, 150f)
        val label = place(950f, 100f, 200f, listOf(taiwan))
        assertNotNull(label)
        label!!
        assertTrue("$label", label.top >= 100f + gap)
        assertFalse("$label", label.overlaps(taiwan))
        assertTrue("$label", label.fitsIn(1000f, 750f))
    }

    @Test
    fun `with no side clear of Taiwan, there is no label at all`() {
        val everywhere = MapBox(0f, 0f, 1000f, 750f)
        assertNull(place(500f, 300f, 200f, listOf(everywhere)))
    }

    @Test
    fun `nothing to keep clear always gives a label on the map`() {
        for ((x, y) in listOf(100f to 100f, 900f to 100f, 500f to 740f, 990f to 5f)) {
            val label = place(x, y, 300f)
            assertNotNull("$x,$y", label)
            assertTrue("$label", label!!.fitsIn(1000f, 750f))
        }
    }

    @Test
    fun `a long label beside Matsu is dropped rather than laid on it`() {
        // Codex round 2: a sign-in from Pingtan with a label over half the map's width.
        for (share in listOf(0.3f, 0.45f, 0.54f)) placeOnMap("Pingtan", MapPoint(25.5, 119.8), share)
    }

    @Test
    fun `ordinary places far from Taiwan keep their label`() {
        val places = mapOf("Hong Kong" to MapPoint(22.3, 114.2), "Tokyo" to MapPoint(35.7, 139.7), "Frankfurt" to MapPoint(50.1, 8.7), "Mumbai" to MapPoint(19.1, 72.9))
        for ((name, point) in places) assertNotNull(name, placeOnMap(name, point, 0.22f))
    }

    @Test
    fun `no other place's label sits on Taiwan's land, on any map`() {
        val places = mapOf(
            "Xiamen" to MapPoint(24.5, 118.1), "Fuzhou" to MapPoint(26.1, 119.3), "Shantou" to MapPoint(23.4, 116.7),
            "Hong Kong" to MapPoint(22.3, 114.2), "Yonaguni" to MapPoint(24.5, 123.0), "Ishigaki" to MapPoint(24.3, 124.2),
            "Okinawa" to MapPoint(26.2, 127.7), "Manila" to MapPoint(14.6, 121.0), "Shanghai" to MapPoint(31.2, 121.5),
            "Tokyo" to MapPoint(35.7, 139.7), "Guam" to MapPoint(13.4, 144.8), "Dhaka" to MapPoint(23.8, 90.4),
            "Mumbai" to MapPoint(19.1, 72.9), "Dubai" to MapPoint(25.2, 55.3), "Honolulu" to MapPoint(21.3, -157.9),
            "Frankfurt" to MapPoint(50.1, 8.7), "Pingtan" to MapPoint(25.5, 119.8), "Pingtan north" to MapPoint(25.6, 119.8), "Minami-Torishima" to MapPoint(24.3, 154.0), "Sydney" to MapPoint(-33.9, 151.2),
        )
        // Labels up to half the map wide, the most the page lets one be: each is placed clear of Taiwan, or dropped.
        for ((name, point) in places) {
            for (share in listOf(0.12f, 0.22f, 0.3f, 0.5f)) placeOnMap(name, point, share)
        }
    }

    @Test
    fun `a sign-in from Taiwan keeps nothing clear, and any other keeps every Taiwan ring clear`() {
        assertTrue(WebLoginMapArea.isFromTaiwan("TW"))
        assertTrue(WebLoginMapArea.isFromTaiwan("tw"))
        for (country in listOf("CN", "HK", "JP", null)) assertFalse("$country", WebLoginMapArea.isFromTaiwan(country))
        for ((area, all) in rings) {
            val viewport = WebLoginMapArea.viewportOf(area, MapPoint(25.0, 121.5))
            assertEquals(emptyList<MapBox>(), WebLoginMapLabel.keepClear(all, viewport, 1000f, 750f, fromTaiwan = true))
            assertEquals("$area", all.count { it.kind.isTaiwan }, WebLoginMapLabel.keepClear(all, viewport, 1000f, 750f, fromTaiwan = false).size)
        }
    }
}
