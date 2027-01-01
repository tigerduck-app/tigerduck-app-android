package org.ntust.app.tigerduck.ui.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The iPhone's avatars (`PersonAvatar.swift`): the same characters and the same color for a person on both. */
class PersonAvatarTest {
    @Test
    fun `a chinese name gives its last two characters, another its first and last words' letters`() {
        val names = mapOf("王小明" to "小明", "歐陽小明" to "小明", "林 美" to "林美", "陳" to "陳", "Amy Lin" to "AL", "amy mei-ling lin" to "AL", "Prince" to "P", "王小明 Ming" to "小明", "𠮷田" to "𠮷田", "A\u0301nh Nguye\u0302\u0303n" to "\u00C1N", "\u00C1nh Nguy\u1EC5n" to "\u00C1N")
        for ((name, initials) in names) assertEquals(name, initials, PersonInitials.of(name, short = false))
        val short = mapOf("王小明" to "王", "Amy Lin" to "A", "𠮷田" to "𠮷")
        for ((name, initials) in short) assertEquals(name, initials, PersonInitials.of(name, short = true))
        for (none in listOf("", "  ", "···")) assertNull(none, PersonInitials.of(none, short = false))
    }

    @Test
    fun `a color is the student ID's, in either case, else the name's`() {
        // 32-bit FNV-1a of "B11200001", "B11200002" and "AMY LIN" modulo the six colors, reckoned apart from the app.
        assertEquals(Color(0xFF3498DB), PersonInitials.color("王小明", "B11200001"))
        assertEquals(Color(0xFF3498DB), PersonInitials.color("Ming", "b11200001"))
        assertEquals(Color(0xFFE67E22), PersonInitials.color("王小明", "B11200002"))
        assertEquals(Color(0xFF16A085), PersonInitials.color("Amy Lin", null))
    }

    @Test
    fun `the letters keep to the circle at a large font size`() {
        for (fontScale in listOf(1f, 1.3f, 2f)) {
            val density = Density(density = 2.625f, fontScale = fontScale)
            val letter = with(density) { avatarLetterSize(18.dp, 0.5f, density).toPx() }
            assertEquals("at $fontScale", with(density) { 9.dp.toPx() }, letter, 0.01f)
        }
    }
}
