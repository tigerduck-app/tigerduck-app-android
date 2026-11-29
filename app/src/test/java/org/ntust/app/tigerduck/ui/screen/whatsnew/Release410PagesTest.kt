package org.ntust.app.tigerduck.ui.screen.whatsnew

import org.junit.Assert.assertEquals
import org.junit.Test

class Release410PagesTest {

    @Test
    fun `4_1_0's pages come in the order the release was planned`() {
        assertEquals(
            listOf(
                "information-system",
                "clubs",
                "course-changes",
                "class-table-menu",
                "widgets-watch",
                "settings-search",
                "app-icon",
                "mail-text-size",
            ),
            release410Pages(hasWatch = true).map { it.id },
        )
    }

    @Test
    fun `without the watch app the pages are the same, so a build without it skips none`() {
        assertEquals(
            release410Pages(hasWatch = true).map { it.id },
            release410Pages(hasWatch = false).map { it.id },
        )
    }
}
