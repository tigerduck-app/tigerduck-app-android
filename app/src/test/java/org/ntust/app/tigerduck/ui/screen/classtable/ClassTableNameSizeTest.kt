package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassTableNameSizeTest {
    @Test
    fun `a name at 1x is as large as the iPhone's`() {
        assertEquals(12.3f, classTableNameFontSize(1f).value, 0.001f)
    }

    @Test
    fun `the name grows with the chosen scale`() {
        assertEquals(12.3f * 1.6f, classTableNameFontSize(1.6f).value, 0.001f)
        assertEquals(12.3f * 0.8f, classTableNameFontSize(0.8f).value, 0.001f)
    }

    @Test
    fun `its lines grow with it, so a three-line name never overlaps`() {
        assertEquals(12.3f * 1.2f, classTableNameLineHeight(1f).value, 0.001f)
        assertEquals(1.2f, classTableNameLineHeight(1.6f).value / classTableNameFontSize(1.6f).value, 0.001f)
    }

    @Test
    fun `the room under the name is a notch smaller`() {
        assertEquals(classTableNameFontSize(1.2f).value * 0.85f, classTableHintFontSize(1.2f).value, 0.001f)
        assertTrue(classTableHintFontSize(1f) < 12.3.sp)
        assertEquals(classTableHintFontSize(1.4f).value * 1.2f, classTableHintLineHeight(1.4f).value, 0.001f)
    }

    @Test
    fun `a period's row at 1x keeps its 52 dp on common screens`() {
        for (density in listOf(2f, 2.625f, 2.75f, 3f, 3.5f, 4f)) {
            assertTrue("at $density", with(Density(density)) { classTableRowNeed(1f) } <= 52.dp)
        }
    }

    @Test
    fun `a two-line name and the room fit a one-period cell at 1x`() {
        // 3 px per dp: the cell gives the name 52 dp less its 8 dp of insets and the hint's line.
        with(Density(3f)) {
            val nameRoom = 52.dp - 8.dp - classTableHintLine(1f)
            val twoLines = classTableRowNeed(1f) - 8.dp - classTableHintLine(1f)
            assertTrue(twoLines <= nameRoom)
            // Two lines of 12.3 sp at 1.2, each in whole pixels: 45 px, 90 px in all.
            assertEquals(90f, twoLines.toPx(), 0.01f)
        }
    }

    @Test
    fun `a period's row grows as the scale grows`() {
        val row = with(Density(3f)) { classTableRowNeed(1.6f) }
        assertTrue(row > 52.dp)
    }

    @Test
    fun `lines are whole pixels from the font's own pixels`() {
        val density = Density(2.625f, fontScale = 1.5f)
        with(density) {
            val hint = classTableHintLine(1f)
            assertTrue(hint >= classTableHintFontSize(1f).toDp() * 1.2f)
            assertEquals(hint.toPx(), Math.round(hint.toPx()).toFloat(), 0.001f)
        }
    }

    @Test
    fun `the cell's insets are counted in whole pixels, each as Compose rounds a padding`() {
        // At 2.75 px per dp the cell's 1 dp inset is 3 px a side and each 2 dp padding is 6 px:
        // 6 + 12 + 6 = 24 px, more than 8 dp's 22.
        with(Density(2.75f)) {
            val insets = classTableRowNeed(1.6f) - classTableNameLines(1.6f) - classTableHintLine(1.6f)
            assertEquals(24f, insets.toPx(), 0.01f)
        }
    }
}
