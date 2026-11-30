package org.ntust.app.tigerduck.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What find's regular expressions may be: bounded before RE2 compiles them. */
class BrowserFindPatternTest {

    private fun of(pattern: String) = BrowserFindPattern.of(pattern, FindMode.REGEX)

    private fun ranges(text: String, pattern: String) = BrowserFind.ranges(pattern, FindMode.REGEX, listOf(text))

    private fun reading(pattern: String) = BrowserFindPattern.read(pattern, FindMode.REGEX)

    @Test(timeout = 10_000)
    fun `counted repetition nested past its bound is no pattern, and is never compiled`() {
        // RE2/J expands this to a billion copies as it compiles, with no limit of its own.
        assertNull(of("((a{1000}){1000}){1000}"))
    }

    @Test(timeout = 10_000)
    fun `a letter whose case mapping does not come back round is found, not looped on`() {
        // U+1C80, a Cyrillic letter newer than RE2/J's tables, maps to в one way only. Folding
        // every pattern's case, RE2/J 1.8 followed the mapping round for ever.
        for (mode in FindMode.entries) {
            assertNotNull(mode.name, BrowserFindPattern.of("ᲀ", mode))
            assertEquals(mode.name, listOf(listOf(0, 1, 2)), BrowserFind.ranges("ᲀ", mode, listOf("aᲀb")))
        }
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
    fun `a count that allows none or no end still costs its body`() {
        // RE2/J still compiles the body of x{0,}, x{0} and x{0,0}: a count of zero erases nothing.
        assertNull(reading("(((a{1000}){1000}){1000}){0,}"))
        assertNull(reading("(((a{1000}){1000}){1000}){0}"))
        assertNull(reading("(((a{1000}){1000}){1000}){0,0}"))
        assertNull(reading("((a{1000}){0,1000}){2}"))
        assertNotNull(of("(a{1000}){0,}"))
        assertEquals(listOf(listOf(0, 0, 3)), ranges("aaa", "a{0,}"))
    }

    @Test
    fun `braces RE2-J does not read as a count are characters, whatever they look like`() {
        // A leading zero, a space, a missing first number: RE2/J reads the brace as itself.
        assertNull(reading("((a{00}){1000}){1000}"))
        assertNull(reading("((a{01}){1000}){1000}"))
        assertNull(reading("((a{0,01}){1000}){1000}"))
        assertNull(reading("((a{ 5}){1000}){1000}"))
        // Read as a count, a{00} is one atom; as RE2/J reads it, five.
        assertNull(reading("(a{00}){1000}".repeat(3)))
        assertEquals(listOf(listOf(0, 0, 5)), ranges("a{00}", "a{00}"))
    }

    @Test
    fun `a count after flags alone is the count of the item before them, as RE2-J reads it`() {
        assertNull(reading("a(?i){1000}".repeat(11)))
        assertEquals(listOf(listOf(0, 0, 2), listOf(0, 2, 4)), ranges("aaaa", "a(?i){2}"))
    }

    @Test
    fun `stars, pluses and groups nested under a count cost what RE2-J compiles for each`() {
        // Each * or + adds instructions of its own, which the count around them copies: at 100 deep
        // under {1000}, RE2/J compiles 150,002 instructions from 511 characters.
        for (depth in listOf(20, 50, 100)) assertNull("$depth deep", reading(nestedUnary(depth)))
        assertNotNull(of(nestedUnary(1)))
    }

    @Test
    fun `the reading never counts fewer instructions than RE2-J compiles`() {
        val patterns = (1..5).map(::nestedUnary) + listOf(
            "(a{10}){100}", "hw\\d{1,1000}", "((a*)+){1000}", "(a|b|)*{3,9}", "(?:x?){0,}y{2,}",
            "\\bHW\\d+\\b", "a\\bb", "(?P<n>\\w+)\\s*\\B", "[\\W]{0}z", "(?i)(a(?i){999})",
        )
        for (pattern in patterns) {
            val reading = reading(pattern) ?: continue
            val compiled = BrowserFindPattern.of(pattern, FindMode.REGEX) ?: continue
            assertTrue("$pattern: ${reading.instructions} < ${compiled.pattern.programSize()}", reading.instructions >= compiled.pattern.programSize())
        }
    }

    @Test
    fun `an empty quote between an operand and its count leaves the count the operand's, as RE2-J reads it`() {
        // RE2/J compiles a\Q\E{1000} to 1002 instructions: the count is a's.
        val reading = reading("a\\Q\\E{1000}")!!
        val compiled = BrowserFindPattern.of("a\\Q\\E{1000}", FindMode.REGEX)!!
        assertTrue("${reading.instructions} counted", reading.instructions >= compiled.pattern.programSize())
        // 10,002 and 1,000,002 instructions: past the bound.
        assertNull(reading("a{1000}\\Q\\E{10}"))
        assertNull(reading("(?:a{1000})\\Q\\E{1000}"))
        assertEquals(listOf(listOf(0, 0, 3)), ranges("aaa", "a\\Q\\E{3}"))
    }

    @Test
    fun `a boundary is placed by what RE2-J reads around it, an empty quote and a star included`() {
        // a\Q\E*\b is a*\b: the star may leave nothing before the boundary, so it is no pattern.
        assertEquals(emptyList<List<Int>>(), ranges("ab", "a\\Q\\E*\\b"))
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
        // 1000 instructions each, and the program's own two: 9002 and 10,002.
        assertNotNull(of("a{1000}".repeat(9)))
        assertNull(of("a{1000}".repeat(10)))
    }

    @Test
    fun `a word boundary is Unicode's, between Chinese characters too, as on the iPhone`() {
        // 本作業，作業。作業1: the first has a character before it, the last a digit after it.
        assertEquals(listOf(listOf(0, 4, 6)), ranges("本作業，作業。作業1", "\\b作業\\b"))
        assertEquals(listOf(listOf(0, 0, 2)), ranges("作業", "\\b作業\\b"))
    }

    @Test
    fun `a word boundary in Latin text, where an underscore is a word character`() {
        assertEquals(listOf(listOf(0, 0, 3), listOf(0, 30, 33)), ranges("cat category concat cat_ _cat cat.", "\\bcat\\b"))
        assertEquals(listOf(listOf(0, 4, 6)), ranges("a_x _x", "\\b_x\\b"))
        assertEquals(listOf(listOf(0, 2, 5)), ranges("a cat", "cat\\b"))
    }

    @Test
    fun `a word boundary after digits, a full-width one among them`() {
        // HW12作業: no boundary after 12, nor after 1, as 2 follows it.
        assertEquals(listOf(listOf(0, 7, 10), listOf(0, 12, 15)), ranges("HW12作業 HW3. hw４ x", "\\bHW\\d+\\b"))
        assertEquals(listOf(listOf(0, 4, 5)), ranges("第１週 １", "\\b１\\b"))
    }

    @Test
    fun `no word boundary, at the start, at the end and at both`() {
        assertEquals(listOf(listOf(0, 1, 2)), ranges("作業 業", "\\B業"))
        assertEquals(listOf(listOf(0, 0, 1)), ranges("作業 作", "作\\B"))
        assertEquals(listOf(listOf(0, 3, 6)), ranges("concatenate cat", "\\Bcat\\B"))
    }

    @Test
    fun `a boundary between two characters of known kinds always holds or never does`() {
        assertEquals(listOf(listOf(0, 0, 5)), ranges("HW1-2 HW12-3", "HW\\d\\b-\\d"))
        assertEquals(listOf(listOf(0, 0, 2)), ranges("作業", "作\\B業"))
        assertEquals(emptyList<List<Int>>(), ranges("ab a b", "a\\bb"))
        assertNotNull(of("a\\bb"))
    }

    @Test
    fun `a boundary that only a backtracking search could place is no pattern`() {
        // The character before or after it could be either kind, or none.
        assertNull(of(".\\b"))
        assertNull(of("x(a|!)\\by"))
        assertNull(of("a?\\bb"))
        // Inside a group or one side of an alternation, where the match's own edges are not its edges.
        assertNull(of("(\\bfoo)"))
        assertNull(of("\\bfoo|bar"))
        // Repeated.
        assertNull(of("a\\b*"))
    }

    @Test
    fun `a class member RE2 still reads as ASCII's may be either kind`() {
        // In a class \W stays ASCII's, which a Chinese character is not a word character of.
        assertEquals(emptyList<List<Int>>(), ranges("中!", "[\\W]\\B!"))
        assertNull(of("[\\W]\\B!"))
        // Outside a class it is Unicode's, all of one kind.
        assertEquals(emptyList<List<Int>>(), ranges("中!", "\\W\\B!"))
        assertEquals(listOf(listOf(0, 0, 2)), ranges("!!", "\\W\\B!"))
    }

    @Test
    fun `after a start a boundary refuses, the search goes on past the whole character`() {
        // U+10400, a letter beyond the BMP, is two UTF-16 units: never start inside it.
        assertEquals(emptyList<List<Int>>(), ranges("\uD801\uDC00", "\\B."))
        assertEquals(listOf(listOf(0, 2, 4)), ranges("\uD801\uDC00\uD801\uDC00", "\\B."))
    }

    @Test
    fun `a case-folded character is of every kind its folds are`() {
        // U+03F3 is a word character to RE2/J's tables; it folds with U+037F, which is not there, and
        // the literal matches both: no kind to place a boundary by.
        assertNull(reading("\\x{3F3}\\b"))
        assertNull(reading("[\\x{3F3}]\\b"))
        // k, K and the Kelvin sign are all word characters.
        assertEquals(listOf(listOf(0, 0, 1), listOf(0, 2, 3), listOf(0, 5, 6)), ranges("k K kk", "k\\b"))
    }

    @Test
    fun `a capture of the user's own, named like a mark or the match's end, is the user's`() {
        assertEquals(emptyList<List<Int>>(), ranges("ab", "(?P<tigerduckBoundary00>a\\b)"))
        assertEquals(emptyList<List<Int>>(), ranges("ab", "(?P<tigerduckBoundary0>a\\b)"))
        assertEquals(listOf(listOf(0, 3, 4)), ranges("ba a", "\\b(?P<tigerduckBoundary1>a)"))
        assertEquals(listOf(listOf(0, 0, 1)), ranges("a ab", "(?P<tigerduckEnd>a)\\b"))
        assertEquals(listOf(listOf(0, 0, 1)), ranges("a ab", "(?<tigerduckEndX>a)\\b"))
    }

    @Test
    fun `a quoted boundary is the characters themselves`() {
        assertEquals(listOf(listOf(0, 1, 3)), ranges("a\\b", "\\Q\\b\\E"))
    }

    private companion object {
        /** `a` under [depth] groups, each with a `*` or a `+` in turn, all under `{1000}`. */
        fun nestedUnary(depth: Int): String {
            var pattern = "a"
            repeat(depth) { pattern = "(?:$pattern)" + if (it % 2 == 0) "*" else "+" }
            return "(?:$pattern){1000}"
        }
    }
}
