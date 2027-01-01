package org.ntust.app.tigerduck.ui.screen.penpals

import android.app.Application
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PenPalRoutesTest {

    /** A name is the school's text, which may hold any character. */
    @Test
    fun `a report's route carries any name whole`() {
        val name = "A/B?c=d&e #王 %20"

        val route = Uri.parse("app://x/" + PenPalRoutes.report("B11300001", name))

        assertEquals(listOf("penPalReport", "B11300001"), route.pathSegments)
        assertEquals(name, route.getQueryParameter(PenPalRoutes.ARG_NAME))
        assertNull(Uri.parse("app://x/" + PenPalRoutes.report("B11300001", null)).getQueryParameter(PenPalRoutes.ARG_NAME))
    }

    @Test
    fun `a card moves one place, and not past either end`() {
        val cards = listOf("a", "b", "c")

        assertEquals(listOf("b", "a", "c"), moved(cards, "b", -1))
        assertEquals(listOf("a", "c", "b"), moved(cards, "b", 1))
        assertEquals(cards, moved(cards, "a", -1))
        assertEquals(cards, moved(cards, "c", 1))
        assertEquals(cards, moved(cards, "gone", 1))
    }
}
