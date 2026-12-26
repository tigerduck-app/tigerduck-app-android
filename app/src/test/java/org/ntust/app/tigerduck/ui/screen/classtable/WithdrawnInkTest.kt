package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.ui.theme.DarkColorScheme
import org.ntust.app.tigerduck.ui.theme.LightColorScheme
import kotlin.math.max
import kotlin.math.min

/** A withdrawn course's name and mark are small text: WCAG AA's 4.5 to 1 on their grey, and on the detail's card, in either theme. */
class WithdrawnInkTest {

    private fun contrast(ink: Color, fill: Color): Float {
        val a = ink.compositeOver(fill).luminance() + 0.05f
        val b = fill.luminance() + 0.05f
        return max(a, b) / min(a, b)
    }

    @Test
    fun `the name and the mark can be read on the grey in either theme`() {
        for ((theme, scheme) in mapOf("light" to LightColorScheme, "dark" to DarkColorScheme)) {
            val read = mapOf(
                "name" to contrast(scheme.withdrawnNameInk, scheme.withdrawnFill),
                "mark" to contrast(scheme.withdrawnMarkInk, scheme.withdrawnFill),
                "mark on the detail" to contrast(scheme.withdrawnMarkInk, scheme.surface),
            )
            assertTrue("$theme $read", read.values.all { it >= 4.5f })
        }
    }
}
