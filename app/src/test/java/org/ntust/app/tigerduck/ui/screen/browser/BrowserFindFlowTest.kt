package org.ntust.app.tigerduck.ui.screen.browser

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.ntust.app.tigerduck.browser.BrowserFind
import org.ntust.app.tigerduck.browser.BrowserFindTest
import org.ntust.app.tigerduck.browser.FindMode

/** Find in page against a hand-made page, as iOS's `BrowserFindTests`: what it asks the page, and what the bar shows. */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowserFindFlowTest {

    private val state = BrowserPageState().apply { url = "https://moodle2.ntust.edu.tw/course/view.php?id=2" }

    /** The page: its runs' texts, and the calls it was asked, by action. */
    private var texts = listOf("作業一", "作業二", "作業三")
    private val calls = mutableListOf<String>()

    /** Whether each mark asked for the colors of a page the WebView darkens. */
    private val darkMarks = mutableListOf<Boolean>()

    /** Runs as the page is asked for its texts, before it gives them: a slow page, or one still loading. */
    private var collecting: suspend () -> Unit = {}

    private suspend fun answer(script: String): String? {
        val action = ACTIONS.first { script.contains("})('$it'") }
        calls += action
        if (action == "texts") collecting()
        if (action == "mark") darkMarks += script.endsWith(", true);")
        return when (action) {
            "texts" -> texts.joinToString(",", "[", "]") { "\"$it\"" }
            "mark" -> MARK_RANGES.find(script)!!.groupValues[1].split("],[").size.toString()
            else -> "0"
        }
    }

    private fun TestScope.flow(nanoTime: () -> Long = System::nanoTime) = BrowserFindFlow(
        state,
        backgroundScope,
        run = { answer(it) },
        matching = StandardTestDispatcher(testScheduler),
        nanoTime = nanoTime,
    )

    @Test
    fun `a search marks the matches once typing pauses, and shows the first`() = runTest {
        val find = flow()
        find.start()
        find.setMode(FindMode.REGEX)
        find.type("作業.")
        advanceTimeBy(BrowserFindFlow.PAUSE_MS - 1)
        runCurrent()
        assertEquals("nothing yet, while typing may go on", emptyList<String>(), calls)

        advanceTimeBy(2)
        runCurrent()

        assertEquals(listOf("texts", "mark", "select"), calls)
        assertEquals(FindState(query = "作業.", ordinal = 1, count = 3, done = true, mode = FindMode.REGEX), state.find)
    }

    @Test
    fun `a page the WebView darkens gets the highlights of a dark page`() = runTest {
        val find = flow()
        find.start()
        find.type("作業")
        advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
        runCurrent()
        state.darkened = true
        find.type("作業一")
        advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
        runCurrent()

        assertEquals(listOf(false, true), darkMarks)
    }

    @Test
    fun `typing on searches once, for what was typed last`() = runTest {
        val find = flow()
        find.start()
        find.type("作")
        advanceTimeBy(100)
        find.type("作業")
        advanceTimeBy(100)
        find.type("作業二")
        advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
        runCurrent()

        assertEquals(listOf("texts", "mark", "select"), calls)
        assertEquals(1, state.find?.count)
    }

    @Test
    fun `next and previous go round`() = runTest {
        val find = flow()
        find.start()
        find.type("作業")
        advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
        runCurrent()

        find.next(forward = false)
        runCurrent()
        assertEquals(3, state.find?.ordinal)
        find.next(forward = true)
        find.next(forward = true)
        runCurrent()
        assertEquals(2, state.find?.ordinal)
        assertEquals(listOf("texts", "mark", "select", "select", "select", "select"), calls)
    }

    @Test
    fun `an expression that does not compile says no matches and marks nothing`() = runTest {
        val find = flow()
        find.start()
        find.setMode(FindMode.REGEX)
        find.type("(")
        advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
        runCurrent()

        assertEquals(listOf("texts"), calls)
        assertEquals(0, state.find?.count)
        assertEquals(true, state.find?.done)
        find.next(forward = true)
        runCurrent()
        assertEquals(listOf("texts"), calls)
    }

    @Test(timeout = 60_000)
    fun `a pathological expression still finds its matches`() = runTest {
        texts = BrowserFindTest.PATHOLOGICAL_TEXTS
        val find = flow()
        find.start()
        find.setMode(FindMode.REGEX)
        find.type(BrowserFindTest.PATHOLOGICAL_PATTERN)
        advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
        runCurrent()

        assertEquals(listOf("texts", "mark", "select"), calls)
        assertEquals(1, state.find?.count)
    }

    @Test
    fun `a search that runs out of its budget while matching says no matches`() = runTest {
        texts = List(2_000) { "作業" }
        var now = 0L
        // Each read of the clock is a millisecond later: the walk is quick, the matching is not.
        val find = flow(nanoTime = { now.also { now += 1_000_000 } })
        find.start()
        find.type("作業")
        advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
        runCurrent()

        assertEquals(listOf("texts"), calls)
        assertEquals(0, state.find?.count)
        assertEquals(true, state.find?.done)
    }

    @Test
    fun `changing the mode searches again`() = runTest {
        val find = flow()
        find.start()
        find.type("作業.")
        advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
        runCurrent()
        assertEquals("as plain text, no match", 0, state.find?.count)

        find.setMode(FindMode.REGEX)
        advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
        runCurrent()

        assertEquals(3, state.find?.count)
    }

    @Test
    fun `a page that loads again is searched again at once`() = runTest {
        val find = flow()
        find.start()
        find.type("作業")
        advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
        runCurrent()
        calls.clear()
        texts = listOf("作業四")

        find.pageLoaded()
        runCurrent()

        assertEquals(listOf("texts", "mark", "select"), calls)
        assertEquals(1, state.find?.count)
    }

    @Test
    fun `a page that takes the whole budget to give its texts finds nothing`() = runTest {
        // The page's own thread, busy with a large page: real time, as the budget is.
        collecting = { Thread.sleep(BrowserFind.BUDGET_MS + 100) }
        val find = flow()
        find.start()
        find.type("作業")
        advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
        runCurrent()

        assertEquals(listOf("texts"), calls)
        assertEquals(0, state.find?.count)
        assertEquals(true, state.find?.done)
    }

    @Test
    fun `while a page that loaded again is searched, the old count is gone and next does nothing`() = runTest {
        val find = flow()
        find.start()
        find.type("作業")
        advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
        runCurrent()
        val page = CompletableDeferred<Unit>()
        collecting = { page.await() }

        find.pageLoaded()
        runCurrent()
        find.next(forward = true)
        runCurrent()

        assertEquals(FindState(query = "作業", done = false), state.find)
        assertEquals("no select for the old count", listOf("texts", "mark", "select", "texts"), calls)
        page.complete(Unit)
        runCurrent()
        assertEquals(3, state.find?.count)
    }

    @Test
    fun `a page that loads under an error page or the sign-in screen is not searched, and its old count is gone`() = runTest {
        val unusable = listOf<BrowserPageState.() -> Unit>(
            { error = BrowserError.Unreachable("moodle2.ntust.edu.tw") },
            { signIn = SignInState("Moodle", url!!, working = true) },
        )
        for (cover in unusable) {
            state.error = null
            state.signIn = null
            val find = flow()
            find.start()
            find.type("作業")
            advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
            runCurrent()
            calls.clear()

            state.cover()
            find.pageLoaded()
            advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
            runCurrent()

            assertEquals(emptyList<String>(), calls)
            assertEquals(FindState(query = "作業", done = false), state.find)
        }
    }

    @Test
    fun `find opened again keeps the mode it had, as on the iPhone, and starts empty`() = runTest {
        val find = flow()
        find.start()
        find.setMode(FindMode.REGEX)
        find.type("作業.")
        find.end()
        find.start()

        assertEquals(FindState(mode = FindMode.REGEX), state.find)
    }

    @Test
    fun `a page that loads with find closed is not searched`() = runTest {
        val find = flow()
        find.pageLoaded()
        runCurrent()

        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `ending find clears the page, and a search on its way loads nothing after`() = runTest {
        val find = flow()
        find.start()
        find.type("作業")
        find.end()
        advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
        runCurrent()

        assertEquals(listOf("clear"), calls)
        assertNull(state.find)
    }

    @Test
    fun `clearing the field clears the marks`() = runTest {
        val find = flow()
        find.start()
        find.type("作業")
        advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
        runCurrent()

        find.type("")
        advanceTimeBy(BrowserFindFlow.PAUSE_MS + 1)
        runCurrent()

        assertEquals("clear", calls.last())
        assertEquals(FindState(query = "", done = true), state.find)
    }

    private companion object {
        val ACTIONS = listOf("texts", "mark", "select", "clear")
        val MARK_RANGES = Regex("""\('mark', \[\[(.*)]], \d+, \d+, (true|false)\);$""")

        init {
            // The page calls the test tells apart are the ones BrowserFind builds.
            check(BrowserFind.texts().contains("})('texts'"))
        }
    }
}
