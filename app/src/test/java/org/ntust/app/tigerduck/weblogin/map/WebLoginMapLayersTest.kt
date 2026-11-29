package org.ntust.app.tigerduck.weblogin.map

import org.junit.Assert.assertEquals
import org.junit.Test

/** The order the map draws in: no dot of a sign-in from elsewhere ever hides Taiwan's land. */
class WebLoginMapLayersTest {
    private val outlines = listOf("China", "Japan", "Kinmen", "Taiwan", "Matsu")
    private val taiwan = setOf("Kinmen", "Taiwan", "Matsu")

    @Test
    fun `a sign-in from elsewhere draws Taiwan's land again over its dot`() {
        val (under, over) = WebLoginMapLayers.split(outlines, { it in taiwan }, fromTaiwan = false)
        assertEquals(outlines, under)
        assertEquals(listOf("Kinmen", "Taiwan", "Matsu"), over)
    }

    @Test
    fun `a sign-in from Taiwan keeps its dot on top`() {
        val (under, over) = WebLoginMapLayers.split(outlines, { it in taiwan }, fromTaiwan = true)
        assertEquals(outlines, under)
        assertEquals(emptyList<String>(), over)
    }
}
