package org.ntust.app.tigerduck.browser

import kotlin.math.max
import kotlin.math.min

/**
 * The shape of a regular expression as RE2 reads it, measured before RE2 compiles it. RE2/J copies
 * the body of a counted repetition once per count as it compiles, with no limit of its own, so
 * `((a{1000}){1000}){1000}` asks for a billion copies and runs the app out of memory, which no catch
 * can be trusted to stop. An expression [fits] when it is at most [MAX_LENGTH] characters, no count
 * is over [MAX_COUNT], the counts along any nesting multiply to at most [MAX_PRODUCT] (`*`, `+` and
 * `?` count as one), and it comes to at most [MAX_SIZE] atoms once every repetition is copied out.
 *
 * A reading, not a full parser: what RE2 refuses it may let through, and RE2 refuses it then. A
 * brace that is no count to RE2 (`a{,5}`, `\{`, one in a class or in `\Q…\E`) is a character here too.
 */
internal class BrowserFindRegexShape private constructor(private val text: String) {
    private var at = 0

    /** Whether some count is over [MAX_COUNT]. */
    private var countTooLarge = false

    /** How many atoms a part comes to once copied out, and the most its nested counts multiply to. */
    private class Part(val size: Long, val product: Long)

    private fun alternation(): Part {
        var size = 0L
        var product = 1L
        while (true) {
            val part = concatenation()
            size = capped(size + part.size)
            product = max(product, part.product)
            if (at < text.length && text[at] == '|') at++ else return Part(size, product)
        }
    }

    private fun concatenation(): Part {
        var size = 0L
        var product = 1L
        while (at < text.length && text[at] != '|' && text[at] != ')') {
            var atom = ONE
            if (text.startsWith("\\Q", at)) {
                // Each quoted character is an atom; a count after the run is the last one's.
                val quoted = quoted()
                if (quoted == 0) continue
                size = capped(size + quoted - 1)
            } else {
                atom = atom()
            }
            val part = counted(atom)
            size = capped(size + part.size)
            product = max(product, part.product)
        }
        return Part(size, product)
    }

    private fun atom(): Part = when (text[at]) {
        '(' -> group()
        '[' -> ONE.also { skipClass() }
        '\\' -> ONE.also { skipEscape() }
        else -> ONE.also { at += Character.charCount(text.codePointAt(at)) }
    }

    private fun group(): Part {
        at++
        if (text.startsWith("?P<", at) || (text.startsWith("?<", at) && !text.startsWith("?<=", at) && !text.startsWith("?<!", at))) {
            at = text.indexOf('>', at).let { if (it < 0) text.length else it + 1 }
        } else if (text.startsWith("?", at)) {
            at++
            while (at < text.length && text[at] in FLAGS) at++
            // Flags alone, as `(?i)`, set them for what follows and match nothing.
            if (text.startsWith(")", at)) return EMPTY.also { at++ }
            if (text.startsWith(":", at)) at++
        }
        val inner = alternation()
        if (at < text.length) at++
        return inner
    }

    /** [atom] with the counts after it; one that is no count to RE2 is left for the next atom. */
    private fun counted(atom: Part): Part {
        var part = atom
        while (at < text.length) {
            val count = when (text[at]) {
                '*', '+', '?' -> 1L.also { at++ }
                '{' -> count() ?: break
                else -> break
            }
            // Lazy.
            if (text.startsWith("?", at)) at++
            part = Part(capped(part.size * count), capped(part.product * count))
        }
        return part
    }

    /** `{n}`, `{n,}` or `{n,m}` at [at]: the larger number; null, and nothing read, where it is none. */
    private fun count(): Long? {
        val match = COUNT.matchAt(text, at) ?: return null
        at = match.range.last + 1
        val numbers = listOfNotNull(match.groupValues[1], match.groupValues[2].takeIf { it.isNotEmpty() })
            .map { it.take(6).toLong() }
        if (numbers.any { it > MAX_COUNT }) countTooLarge = true
        return numbers.max()
    }

    /** Reads `\Q…\E`, or to the end; gives how many characters it quotes. */
    private fun quoted(): Int {
        val end = text.indexOf("\\E", at + 2).let { if (it < 0) text.length else it }
        val count = text.codePointCount(at + 2, end)
        at = min(end + 2, text.length)
        return count
    }

    private fun skipClass() {
        at++
        if (text.startsWith("^", at)) at++
        // A `]` first is the class's own.
        if (text.startsWith("]", at)) at++
        while (at < text.length && text[at] != ']') {
            when {
                text.startsWith("[:", at) && text.indexOf(":]", at + 2) >= 0 -> at = text.indexOf(":]", at + 2) + 2
                text[at] == '\\' -> skipEscape()
                else -> at++
            }
        }
        if (at < text.length) at++
    }

    private fun skipEscape() {
        at++
        if (at >= text.length) return
        val c = text[at]
        at += Character.charCount(text.codePointAt(at))
        when {
            // `\p{Han}`, `\x{41}`: the braces are the escape's own.
            (c == 'p' || c == 'P' || c == 'x') && text.startsWith("{", at) ->
                at = text.indexOf('}', at).let { if (it < 0) text.length else it + 1 }
            c == 'p' || c == 'P' -> at = min(at + 1, text.length)
            c == 'x' -> at = min(at + 2, text.length)
            c in '0'..'7' -> repeat(2) { if (at < text.length && text[at] in '0'..'7') at++ }
        }
    }

    companion object {
        /** A find query no one types longer, and RE2's parse of it stays small. */
        const val MAX_LENGTH = 1000

        /** RE2's own bound on one count. */
        const val MAX_COUNT = 1000

        /** Nesting can multiply no further than one count may already say. */
        const val MAX_PRODUCT = 1000L

        /**
         * Atoms once copied out: RE2/J compiles each to an instruction or two, so a program of a few
         * tens of thousands of instructions at most, some megabytes, compiled in milliseconds; the
         * search over it stays linear and within its budget.
         */
        const val MAX_SIZE = 10_000L

        private val ONE = Part(1, 1)
        private val EMPTY = Part(0, 1)
        private const val FLAGS = "imsU-"
        // ASCII digits, as RE2 reads a count; `\d` would be Unicode's in Android's ICU.
        private val COUNT = Regex("""\{([0-9]+)(?:,([0-9]*))?}""")

        /** Keeps sums and products from overflowing: past this, they are too large all the same. */
        private fun capped(value: Long): Long = min(value, 1L shl 40)

        /** Whether RE2 may compile [pattern] in bounded time and memory, as above. */
        fun fits(pattern: String): Boolean {
            if (pattern.length > MAX_LENGTH) return false
            val shape = BrowserFindRegexShape(pattern)
            var size = 0L
            var product = 1L
            // A `)` with no `(` stops a reading; what follows is measured too.
            while (true) {
                val part = shape.alternation()
                size = capped(size + part.size)
                product = max(product, part.product)
                if (shape.at >= pattern.length) break
                shape.at++
            }
            return !shape.countTooLarge && size <= MAX_SIZE && product <= MAX_PRODUCT
        }
    }
}
