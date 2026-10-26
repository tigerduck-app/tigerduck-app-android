package org.ntust.app.tigerduck.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Find in page's matching, as iOS's `BrowserFindMatcherTests`, and the calls it makes in the page. */
class BrowserFindTest {

    private fun ranges(text: String, query: String, mode: FindMode = FindMode.PLAIN) =
        BrowserFind.ranges(query, mode, listOf(text))

    @Test
    fun `plain text ignores case`() {
        assertEquals(listOf(listOf(0, 0, 6), listOf(0, 11, 17)), ranges("Moodle and moodle", "MOODLE"))
    }

    @Test
    fun `plain text matches a regular expression's characters as themselves`() {
        assertEquals(listOf(listOf(0, 0, 3)), ranges("a.b axb", "a.b"))
        assertEquals(listOf(listOf(0, 0, 5)), ranges("(1+1) [x] \\d", "(1+1)"))
        assertEquals(listOf(listOf(0, 5, 9)), ranges("cost $5 ^", "$5 ^"))
        assertEquals(listOf(listOf(0, 1, 2)), ranges("a\\b", "\\"))
        assertEquals(listOf(listOf(0, 0, 6)), ranges("a\\Eb\\Q", "a\\Eb\\Q"))
    }

    @Test
    fun `a space in plain text matches any run of white space`() {
        assertEquals(listOf(listOf(0, 0, 23)), ranges("assignment\n    deadline", "assignment deadline"))
        assertEquals(listOf(listOf(0, 0, 3)), ranges("a b", "a b"))
        assertEquals(emptyList<List<Int>>(), ranges("a b", "   "))
    }

    @Test
    fun `a space at either end of plain text still needs white space`() {
        assertEquals(listOf(listOf(0, 9, 13)), ranges("category cat food", "cat "))
        assertEquals(listOf(listOf(0, 6, 10)), ranges("concat cat", " cat"))
        assertEquals(listOf(listOf(0, 1, 8)), ranges("a\n\tcat  b", "  cat "))
    }

    @Test
    fun `a regular expression matches its pattern`() {
        assertEquals(listOf(listOf(0, 0, 3), listOf(0, 7, 10)), ranges("第一週：介紹，第三週：提案", "第[一二三四]週", FindMode.REGEX))
        assertEquals(listOf(listOf(0, 0, 3), listOf(0, 4, 8)), ranges("HW1 hw22", "hw\\d+", FindMode.REGEX))
    }

    @Test
    fun `an expression that does not compile finds nothing, and as plain text finds itself`() {
        assertEquals(emptyList<List<Int>>(), ranges("text (", "(", FindMode.REGEX))
        assertEquals(listOf(listOf(0, 5, 6)), ranges("text (", "("))
    }

    @Test
    fun `empty matches are skipped`() {
        assertEquals(listOf(listOf(0, 1, 4)), ranges("baaa", "a*", FindMode.REGEX))
    }

    @Test
    fun `offsets count UTF-16 units as the DOM does`() {
        assertEquals(listOf(listOf(0, 2, 4), listOf(0, 6, 8)), ranges("😀作業😀作業", "作業"))
    }

    @Test
    fun `each range names its text`() {
        assertEquals(listOf(listOf(1, 0, 1), listOf(1, 2, 3)), BrowserFind.ranges("a", FindMode.PLAIN, listOf("no", "a A")))
    }

    @Test
    fun `matches stop at the limit`() {
        val texts = List(BrowserFind.LIMIT) { "a a" }
        assertEquals(BrowserFind.LIMIT, BrowserFind.ranges("a", FindMode.PLAIN, texts).size)
    }

    @Test(timeout = 60_000)
    fun `a slow expression gives up within its budget`() {
        val started = System.nanoTime()
        val found = BrowserFind.ranges(SLOW_PATTERN, FindMode.REGEX, SLOW_TEXTS, budgetMs = 200)
        val tookMs = (System.nanoTime() - started) / 1_000_000

        assertEquals(emptyList<List<Int>>(), found)
        assertTrue("stopped near its budget ($tookMs ms)", tookMs < 1_000)
    }

    @Test
    fun `the page calls name their action and carry what it needs`() {
        assertTrue(BrowserFind.texts().endsWith("})('texts', [], 0, ${BrowserFind.BUDGET_MS});"))
        assertTrue(BrowserFind.texts(120).endsWith("})('texts', [], 0, 120);"))
        assertTrue(BrowserFind.mark(listOf(listOf(0, 1, 4), listOf(2, 0, 3))).contains("})('mark', [[0,1,4],[2,0,3]], 0, "))
        assertTrue(BrowserFind.select(7).contains("})('select', [], 7, "))
        assertTrue(BrowserFind.clear().startsWith("(function(action, ranges, index, budget) {\n"))
    }

    companion object {
        /**
         * Fast on the first text, exponential on the second: done, the search would find the x.
         * Java's engine remembers where a loop like iOS's `(a+)+$` failed, so it finishes that
         * one at once; a backreference turns that off.
         */
        val SLOW_TEXTS = listOf("x", "a".repeat(40) + "!")
        const val SLOW_PATTERN = "x|(a+)+\\1$"
    }
}
