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

    @Test
    fun `a held card passes its neighbor over half of it, by the finger or the list's scrolling`() {
        val cards = listOf("a", "b", "c")
        val drag = PenPalCardDrag().apply { cards.forEach { heights[it] = 100f } }

        drag.lift("a")
        drag.move(40f, cards)
        assertNull("not yet", drag.order)
        drag.move(20f, cards)
        assertEquals(listOf("b", "a", "c"), drag.order)
        assertEquals("it stays under the finger", -40f, drag.offset)

        assertEquals(listOf("b", "a", "c"), drag.letGo())
        assertNull(drag.id)
        drag.lift("b")
        assertNull("held and let go in its place", drag.letGo())
    }

    @Test
    fun `the list scrolls by how far the held card is past an edge`() {
        assertEquals(0f, pastEdge(top = 10f, bottom = 90f, start = 0f, end = 100f))
        assertEquals(-30f, pastEdge(top = -30f, bottom = 50f, start = 0f, end = 100f))
        assertEquals(20f, pastEdge(top = 40f, bottom = 120f, start = 0f, end = 100f))
        assertEquals("taller than the list", 0f, pastEdge(top = -10f, bottom = 120f, start = 0f, end = 100f))
    }
}
