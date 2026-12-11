package org.ntust.app.tigerduck.ui.screen.classtable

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
}
