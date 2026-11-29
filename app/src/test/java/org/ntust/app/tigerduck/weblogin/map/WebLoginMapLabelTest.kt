package org.ntust.app.tigerduck.weblogin.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertTrue("$label", label.top >= 100f + gap)
        assertFalse("$label", label.overlaps(taiwan))
        assertTrue("$label", label.fitsIn(1000f, 750f))
    }

    @Test
    fun `with every side on Taiwan, the label still stays on the map, covering the least`() {
        val everywhere = MapBox(0f, 0f, 1000f, 750f)
        val label = place(500f, 300f, 200f, listOf(everywhere))
        assertTrue("$label", label.fitsIn(1000f, 750f))
    }

    @Test
    fun `no other place's label sits on Taiwan's land, on any map`() {
        val places = mapOf(
            "Xiamen" to MapPoint(24.5, 118.1), "Fuzhou" to MapPoint(26.1, 119.3), "Shantou" to MapPoint(23.4, 116.7),
            "Hong Kong" to MapPoint(22.3, 114.2), "Yonaguni" to MapPoint(24.5, 123.0), "Ishigaki" to MapPoint(24.3, 124.2),
            "Okinawa" to MapPoint(26.2, 127.7), "Manila" to MapPoint(14.6, 121.0), "Shanghai" to MapPoint(31.2, 121.5),
            "Tokyo" to MapPoint(35.7, 139.7), "Guam" to MapPoint(13.4, 144.8), "Dhaka" to MapPoint(23.8, 90.4),
            "Mumbai" to MapPoint(19.1, 72.9), "Dubai" to MapPoint(25.2, 55.3), "Honolulu" to MapPoint(21.3, -157.9),
            "Frankfurt" to MapPoint(50.1, 8.7), "Minami-Torishima" to MapPoint(24.3, 154.0), "Sydney" to MapPoint(-33.9, 151.2),
        )
        for ((name, point) in places) {
            val area = WebLoginMapArea.areaOf(point)
            val viewport = WebLoginMapArea.viewportOf(area, point)
            val width = 1000f
            val height = (width / WebLoginMapArea.aspectOf(area)).toFloat()
            val taiwan = WebLoginMapArea.keepClearOf("JP").map { MapBox.of(it, viewport, width, height) }
            assertTrue("nothing kept clear for $name", taiwan.isNotEmpty())
            for (labelWidth in listOf(120f, 220f, 300f)) {
                val label = WebLoginMapLabel.place(
                    viewport.x(point.longitude, width), viewport.y(point.latitude, height),
                    labelWidth, 70f, gap, width, height, taiwan,
                )
                assertTrue("$name ($labelWidth) off the map: $label", label.fitsIn(width, height))
                assertTrue("$name ($labelWidth) on Taiwan: $label", taiwan.none { label.overlaps(it) })
            }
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
