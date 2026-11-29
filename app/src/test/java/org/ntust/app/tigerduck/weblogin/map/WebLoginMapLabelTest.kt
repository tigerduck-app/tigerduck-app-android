package org.ntust.app.tigerduck.weblogin.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where the map's label goes: beside its dot, on the map, and never on Taiwan when the sign-in is
 * from somewhere else.
 */
class WebLoginMapLabelTest {
    private val gap = 40f

    private fun place(x: Float, y: Float, width: Float, keepClear: List<MapBox> = emptyList()) =
        WebLoginMapLabel.place(x, y, width, 70f, gap, 1000f, 750f, keepClear)

    private fun placeOnMap(name: String, point: MapPoint, country: String?, labelWidthShare: Float): MapBox? {
        val area = WebLoginMapArea.areaOf(point)
        val viewport = WebLoginMapArea.viewportOf(area, point)
        val width = 1000f
        val height = (width / WebLoginMapArea.aspectOf(area)).toFloat()
        val taiwan = WebLoginMapArea.keepClearOf(country).map { MapBox.of(it, viewport, width, height) }
        val label = WebLoginMapLabel.place(
            viewport.x(point.longitude, width), viewport.y(point.latitude, height),
            width * labelWidthShare, 70f, gap, width, height, taiwan,
        )
        if (label != null) {
            assertTrue("$name ($labelWidthShare) off the map: $label", label.fitsIn(width, height))
            assertTrue("$name ($labelWidthShare) on Taiwan: $label", taiwan.none { label.overlaps(it) })
        }
        return label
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
        for (share in listOf(0.3f, 0.45f, 0.54f)) placeOnMap("Pingtan", MapPoint(25.5, 119.8), "CN", share)
    }

    @Test
    fun `ordinary places far from Taiwan keep their label`() {
        val places = mapOf("Hong Kong" to MapPoint(22.3, 114.2), "Tokyo" to MapPoint(35.7, 139.7), "Frankfurt" to MapPoint(50.1, 8.7), "Mumbai" to MapPoint(19.1, 72.9))
        for ((name, point) in places) assertNotNull(name, placeOnMap(name, point, "JP", 0.22f))
    }

    @Test
    fun `no other place's label sits on Taiwan's land, on any map`() {
        val places = mapOf(
            "Xiamen" to MapPoint(24.5, 118.1), "Fuzhou" to MapPoint(26.1, 119.3), "Shantou" to MapPoint(23.4, 116.7),
            "Hong Kong" to MapPoint(22.3, 114.2), "Yonaguni" to MapPoint(24.5, 123.0), "Ishigaki" to MapPoint(24.3, 124.2),
            "Okinawa" to MapPoint(26.2, 127.7), "Manila" to MapPoint(14.6, 121.0), "Shanghai" to MapPoint(31.2, 121.5),
            "Tokyo" to MapPoint(35.7, 139.7), "Guam" to MapPoint(13.4, 144.8), "Dhaka" to MapPoint(23.8, 90.4),
            "Mumbai" to MapPoint(19.1, 72.9), "Dubai" to MapPoint(25.2, 55.3), "Honolulu" to MapPoint(21.3, -157.9),
            "Frankfurt" to MapPoint(50.1, 8.7), "Pingtan" to MapPoint(25.5, 119.8), "Minami-Torishima" to MapPoint(24.3, 154.0), "Sydney" to MapPoint(-33.9, 151.2),
        )
        assertTrue(WebLoginMapArea.keepClearOf("JP").isNotEmpty())
        // Labels up to half the map wide, the most the page lets one be: each is placed clear of Taiwan, or dropped.
        for ((name, point) in places) {
            for (share in listOf(0.12f, 0.22f, 0.3f, 0.5f)) placeOnMap(name, point, "JP", share)
        }
    }

    @Test
    fun `a sign-in from Taiwan keeps nothing clear, and any other keeps Taiwan's land clear`() {
        assertEquals(emptyList<MapViewport>(), WebLoginMapArea.keepClearOf("TW"))
        assertEquals(emptyList<MapViewport>(), WebLoginMapArea.keepClearOf("tw"))
        for (country in listOf("CN", "HK", "JP", null)) {
            assertTrue("$country", WebLoginMapArea.keepClearOf(country).isNotEmpty())
        }
    }
}
