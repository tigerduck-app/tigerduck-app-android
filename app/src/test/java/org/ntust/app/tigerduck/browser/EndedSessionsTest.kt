package org.ntust.app.tigerduck.browser

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.browser.sites.BrowserSchoolSites
import org.ntust.app.tigerduck.browser.sites.EndedSessions

/** A run's first browser signs out of course selection before any page, and no page overtakes it (#1038). */
@OptIn(ExperimentalCoroutinesApi::class)
class EndedSessionsTest {
    private val signedOut = mutableListOf<String>()
    private val ready = mutableListOf<() -> Unit>()
    private val sessions = EndedSessions(BrowserSchoolSites.all) { opening, done ->
        signedOut += opening
        ready += done
    }
    private val pages = mutableListOf<String>()

    @Test
    fun `every browser waits for the one sign-out, and a later one goes at once`() = runTest {
        launch { sessions.forget(); pages += "first" }
        launch { sessions.forget(); pages += "second" }
        runCurrent()
        assertEquals("no page before the cookies are gone", emptyList<String>(), pages)

        ready.single()()
        runCurrent()
        assertEquals(listOf("first", "second"), pages)

        sessions.forget()
        assertEquals("only course selection, and once", listOf("https://courseselection.ntust.edu.tw/"), signedOut)
    }

    @Test
    fun `a browser closed while it waits does not leave the next one without`() = runTest {
        val closed = launch { sessions.forget(); pages += "closed" }
        runCurrent()
        closed.cancel()
        val next = launch { sessions.forget(); pages += "next" }
        runCurrent()
        assertEquals(emptyList<String>(), pages)

        while (next.isActive) {
            ready.removeFirst()()
            runCurrent()
        }
        assertEquals("next", pages.last())
    }
}
