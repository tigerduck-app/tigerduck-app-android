package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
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
        assertEquals(16f, classTableNameLineHeight(1f).value, 0.05f)
        assertEquals(1.3f, classTableNameLineHeight(1.6f).value / classTableNameFontSize(1.6f).value, 0.001f)
    }

    @Test
    fun `the room under the name is a notch smaller`() {
        assertEquals(classTableNameFontSize(1.2f).value * 0.85f, classTableHintFontSize(1.2f).value, 0.001f)
        assertEquals(true, classTableHintFontSize(1f) < 12.3.sp)
    }

    @Test
    fun `the hint's line is a fifth taller than its text`() {
        assertEquals(classTableHintFontSize(1.4f).value * 1.2f, classTableHintLineHeight(1.4f).value, 0.001f)
    }

    @Test
    fun `a period's row at 1x keeps its 52 dp`() {
        assertEquals(true, with(Density(2f)) { classTableRowNeed(1f) } <= 52.dp)
    }

    @Test
    fun `a period's row grows to two lines of name and one of hint as the scale grows`() {
        val scale = 1.6f
        val lines = classTableNameLineHeight(scale).value * 2 + classTableHintLineHeight(scale).value
        val row = with(Density(2f)) { classTableRowNeed(scale) }
        assertEquals(true, row.value >= lines)
        assertEquals(true, row > 52.dp)
    }

    @Test
    fun `a line is its font's scaled size times its ratio, as Compose lays it out`() {
        val density = Density(2f, fontScale = 1.5f)
        val expected = with(density) {
            classTableNameFontSize(1f).toDp() * 2.6f + classTableHintFontSize(1f).toDp() * 1.2f
        }
        assertEquals(true, with(density) { classTableRowNeed(1f) } >= expected)
        assertEquals(with(density) { classTableHintFontSize(1f).toDp() * 1.2f }, with(density) { classTableHintLine(1f) })
    }
}
