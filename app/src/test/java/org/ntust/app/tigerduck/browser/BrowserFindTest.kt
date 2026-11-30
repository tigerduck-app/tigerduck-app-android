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
    fun `a pathological expression runs in linear time and still finds its matches`() {
        // Warm up: the first search loads the engine and its tables.
        BrowserFind.ranges("a", FindMode.REGEX, listOf("a"))
        val started = System.nanoTime()
        val found = BrowserFind.ranges(PATHOLOGICAL_PATTERN, FindMode.REGEX, PATHOLOGICAL_TEXTS)
        val tookMs = (System.nanoTime() - started) / 1_000_000

        // A backtracking engine (ICU's on Android, OpenJDK's here) takes polynomial or exponential
        // time on the long text, so it either never ends or runs out of its budget and finds nothing.
        assertEquals(listOf(listOf(0, 0, 1)), found)
        assertTrue("linear, well within the budget ($tookMs ms)", tookMs < 250)
    }

    @Test
    fun `a search past its budget finds nothing, whatever it found before`() {
        var now = 0L
        // Each read of the clock is a second later.
        val found = BrowserFind.ranges("a", FindMode.PLAIN, List(10) { "a a" }, budgetMs = 500, nanoTime = { now.also { now += 1_000_000_000 } })

        assertEquals(emptyList<List<Int>>(), found)
    }

    @Test
    fun `a long text is stopped in the middle once its budget has passed`() {
        var reads = 0L
        // The clock stays still until the matcher has read well into the one long text.
        val found = BrowserFind.ranges("b", FindMode.PLAIN, listOf("a".repeat(100_000) + "b"), budgetMs = 500, nanoTime = {
            if (++reads > 10) 1_000_000_000L else 0L
        })

        assertEquals(emptyList<List<Int>>(), found)
    }

    @Test
    fun `reading and compiling the expression is part of the search's budget`() {
        var now = 0L
        // An expression that takes 600 ms to read and compile, on a clock that moves only then.
        val slow = { query: String, mode: FindMode -> now += 600_000_000; BrowserFindPattern.of(query, mode) }
        val found = BrowserFind.ranges("a", FindMode.PLAIN, listOf("a a"), budgetMs = 500, nanoTime = { now }, compile = slow)

        assertEquals(emptyList<List<Int>>(), found)
    }

    @Test
    fun `an expression that needs backtracking, as a backreference or a lookaround, finds nothing`() {
        assertEquals(emptyList<List<Int>>(), ranges("abab", "(ab)\\1", FindMode.REGEX))
        assertEquals(emptyList<List<Int>>(), ranges("HW1 hw2", "hw(?=1)", FindMode.REGEX))
        assertEquals(emptyList<List<Int>>(), ranges("HW1 hw2", "(?<!x)hw", FindMode.REGEX))
    }

    @Test
    fun `digits, word characters and white space are Unicode's, as on the iPhone`() {
        assertEquals(listOf(listOf(0, 1, 3)), ranges("第１２週", "\\d+", FindMode.REGEX))
        assertEquals(listOf(listOf(0, 0, 3)), ranges("第一週", "第\\w週", FindMode.REGEX))
        assertEquals(listOf(listOf(0, 0, 4)), ranges("HW\u00A01 x", "HW\\s1", FindMode.REGEX))
        assertEquals(listOf(listOf(0, 0, 2), listOf(0, 3, 5)), ranges("作業\u00A0ok", "\\S+", FindMode.REGEX))
        assertEquals(listOf(listOf(0, 1, 3)), ranges("第１週", "[\\d]週", FindMode.REGEX))
    }

    @Test
    fun `a class shorthand that is quoted or escaped stays as written`() {
        assertEquals(listOf(listOf(0, 0, 2)), ranges("\\d1", "\\Q\\d\\E", FindMode.REGEX))
        assertEquals(listOf(listOf(0, 0, 2)), ranges("\\d", "\\\\d", FindMode.REGEX))
    }

    @Test
    fun `a space in plain text matches Unicode white space, a no-break space among it`() {
        assertEquals(listOf(listOf(0, 0, 6)), ranges("作業\u00A0\u3000 一 due", "作業 一"))
    }

    @Test
    fun `the page calls name their action and carry what it needs`() {
        assertTrue(BrowserFind.texts().endsWith("})('texts', [], 0, ${BrowserFind.BUDGET_MS}, false);"))
        assertTrue(BrowserFind.texts(120).endsWith("})('texts', [], 0, 120, false);"))
        assertTrue(BrowserFind.mark(listOf(listOf(0, 1, 4), listOf(2, 0, 3))).contains("})('mark', [[0,1,4],[2,0,3]], 0, "))
        assertTrue(BrowserFind.mark(listOf(listOf(0, 1, 4)), dark = true).endsWith(", true);"))
        assertTrue(BrowserFind.select(7).contains("})('select', [], 7, "))
        assertTrue(BrowserFind.clear().startsWith("(function(action, ranges, index, budget, dark) {\n"))
    }

    companion object {
        /**
         * Fast on the first text, and on the second polynomial of degree 12 for a backtracking
         * engine, which tries every way to split the run of `a` before the `!` fails it: OpenJDK's
         * remembers where a loop like iOS's `(a+)+$` failed and finishes that one at once, but not
         * this. Linear, the search finds the x at once.
         */
        val PATHOLOGICAL_TEXTS = listOf("x", "a".repeat(2_000) + "!")
        const val PATHOLOGICAL_PATTERN = "x|(.*a){12}$"
    }
}
