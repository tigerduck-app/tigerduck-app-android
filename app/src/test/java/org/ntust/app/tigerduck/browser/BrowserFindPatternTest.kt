package org.ntust.app.tigerduck.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** What find's regular expressions may be: bounded before RE2 compiles them. */
class BrowserFindPatternTest {

    private fun of(pattern: String) = BrowserFindPattern.of(pattern, FindMode.REGEX)

    private fun ranges(text: String, pattern: String) = BrowserFind.ranges(pattern, FindMode.REGEX, listOf(text))

    @Test(timeout = 10_000)
    fun `counted repetition nested past its bound is no pattern, and is never compiled`() {
        // RE2/J expands this to a billion copies as it compiles, with no limit of its own.
        assertNull(of("((a{1000}){1000}){1000}"))
    }

    @Test
    fun `the counts along any nesting multiply, through alternations too`() {
        assertNull(of("(a{1000}){2}"))
        assertNull(of("(?:(?:x{10}){10}){11}"))
        assertNull(of("(a|b{1000}){1000}"))
        assertNull(of("c|((a{1000}){1000}){1000}"))
        assertNull(of("(a{2,}){501}"))
    }

    @Test
    fun `counted repetition within its bound still matches`() {
        assertEquals(listOf(listOf(0, 0, 1000)), ranges("a".repeat(1000), "(a{10}){100}"))
        assertEquals(listOf(listOf(0, 0, 4)), ranges("HW12", "hw\\d{1,1000}"))
        // Plus and star count as one.
        assertNotNull(of("(a+){1000}"))
        assertNotNull(of("((a*)+){1000}"))
    }

    @Test
    fun `braces in a class, escaped or not a count are no repetition`() {
        assertNotNull(of("(a[{1000}]){1000}"))
        assertNotNull(of("(a\\{1000\\}){1000}"))
        assertEquals(listOf(listOf(0, 0, 7)), ranges("a{1000}", "a\\{1000\\}"))
        // Not a count to RE2 either: a brace as itself.
        assertNotNull(of("(a{,5}){1000}"))
        assertEquals(listOf(listOf(0, 0, 5)), ranges("a{,5}", "a{,5}"))
        assertNotNull(of("(\\Q{1000}\\E){1000}"))
    }

    @Test
    fun `an escape with braces is one character, which a count may follow`() {
        assertNotNull(of("(\\x{41}{10}){100}"))
        assertNull(of("(\\x{41}{1000}){2}"))
        assertNotNull(of("(\\p{Han}{10}){100}"))
        assertNull(of("(\\p{Han}{1000}){2}"))
    }

    @Test
    fun `an expression past its length or its size is no pattern`() {
        assertNotNull(of("a".repeat(1000)))
        assertNull(of("a".repeat(1001)))
        assertNull(BrowserFindPattern.of("a".repeat(1001), FindMode.PLAIN))
        assertNotNull(of("a{1000}".repeat(10)))
        assertNull(of("a{1000}".repeat(11)))
    }
}
