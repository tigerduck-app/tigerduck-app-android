package org.ntust.app.tigerduck.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

/** The class table widget opens the user's own class table, whoever's the page showed last; a share link its import over it. */
class WidgetClassTableStartTest {
    private val done = mutableListOf<String>()

    private fun start(target: String, sharedLink: (() -> Unit)? = null) =
        classTableStart(target, showOwn = { done += "own" }, sharedLink).invoke()

    @Test
    fun `each start that opens the class table shows the user's own, and no other start does`() {
        start(Screen.ClassTable.route)
        start(Screen.Library.route)
        assertEquals(listOf("own"), done)

        start(Screen.ClassTable.route)
        assertEquals(listOf("own", "own"), done)
    }

    @Test
    fun `a share link's import opens over the user's own, and with no other page`() {
        start(Screen.AnnouncementDetail.route(7)) { done += "import" }
        assertEquals(emptyList<String>(), done)

        start(Screen.ClassTable.route) { done += "import" }
        assertEquals(listOf("own", "import"), done)
    }
}
