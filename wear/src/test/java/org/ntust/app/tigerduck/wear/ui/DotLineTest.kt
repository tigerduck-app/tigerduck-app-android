package org.ntust.app.tigerduck.wear.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** A line of a class's parts between dots, with no dot left over for a part the class lacks. */
class DotLineTest {

    @Test
    fun `a room and an instructor are joined by a dot`() {
        assertEquals("TR-313 · Prof. Lin", dotLine("TR-313", "Prof. Lin"))
    }

    @Test
    fun `with no room the instructor stands alone`() {
        assertEquals("Prof. Lin", dotLine("", "Prof. Lin"))
    }

    @Test
    fun `with no instructor the room stands alone`() {
        assertEquals("TR-313", dotLine("TR-313", ""))
    }

    @Test
    fun `with neither the line is empty`() {
        assertEquals("", dotLine("", ""))
    }

    @Test
    fun `a blank or missing part is left out too`() {
        assertEquals("TR-313", dotLine("TR-313", "  "))
        assertEquals("10:20–12:10", dotLine(null, "10:20–12:10"))
    }

    @Test
    fun `the Today list's line is the room before the range, or the range alone`() {
        assertEquals("TR-313 · 10:20–12:10", todayLine("TR-313", 10 * 60 + 20, 12 * 60 + 10))
        assertEquals("10:20–12:10", todayLine("", 10 * 60 + 20, 12 * 60 + 10))
    }
}
