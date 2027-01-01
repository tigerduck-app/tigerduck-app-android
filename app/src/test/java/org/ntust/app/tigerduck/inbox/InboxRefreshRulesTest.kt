package org.ntust.app.tigerduck.inbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.StartRoute
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class InboxRefreshRulesTest {
    private val now = 100.hours.inWholeMilliseconds
    private fun ago(minutes: Int) = now - minutes.minutes.inWholeMilliseconds

    @Test
    fun `a check is due once its time passed, at once for never and under a clock set back`() {
        assertTrue(InboxRefresh.isDue(null, 5, now))
        assertTrue(InboxRefresh.isDue(now - 5, 5, now))
        assertFalse(InboxRefresh.isDue(now - 4, 5, now))
        assertTrue(InboxRefresh.isDue(now + 1, 5, now))
    }

    @Test
    fun `the grades go again only once the kept report is a day old, but for a pull`() {
        fun due(check: GradesCheck, asked: Int?, kept: Int?) = InboxRefresh.gradesAreDue(check, asked?.let(::ago), kept?.let(::ago), now)
        assertTrue(due(GradesCheck.IN_APP, asked = null, kept = null))
        assertFalse(due(GradesCheck.IN_APP, asked = 29, kept = null))
        assertFalse(due(GradesCheck.IN_APP, asked = null, kept = 23 * 60))
        assertTrue(due(GradesCheck.IN_APP, asked = 30, kept = 24 * 60))
        assertFalse(due(GradesCheck.BACKGROUND, asked = 5 * 60, kept = 48 * 60))
        assertTrue(due(GradesCheck.BACKGROUND, asked = 6 * 60, kept = 48 * 60))
        assertTrue(due(GradesCheck.PULL, asked = 5, kept = 5))
        assertFalse(due(GradesCheck.PULL, asked = 4, kept = 60))
    }

    @Test
    fun `a notification's tap opens the page and its item, and nothing else of that shape`() {
        for (route in listOf(InboxRoutes.opening(), InboxRoutes.opening("announcement/31"), InboxRoutes.opening("termGrade/1151/CS 1001"))) {
            assertEquals(route, StartRoute.accepted(route))
        }
        for (route in listOf("notifications?item=", "notifications?item=a&b=c", "notifications/settings", "notifications?other=a")) {
            assertNull(route, StartRoute.accepted(route))
        }
    }
}
