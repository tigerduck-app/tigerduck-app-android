package org.ntust.app.tigerduck.browser

import kotlin.math.max
import kotlin.math.min

/**
 * The shape of a regular expression as RE2 reads it, read before RE2 compiles it.
 *
 * Its size: RE2/J copies the body of a counted repetition once per count as it compiles, with no
 * limit of its own, so `((a{1000}){1000}){1000}` asks for a billion copies and runs the app out of
 * memory, which no catch can be trusted to stop. An expression fits when it is at most [MAX_LENGTH]
 * characters, no count is over [MAX_COUNT], the counts along any nesting multiply to at most
 * [MAX_PRODUCT] (`*`, `+` and `?` count as one), and it comes to at most [MAX_SIZE] atoms once every
 * repetition is copied out.
 *
 * Its word boundaries: RE2's `\b` and `\B` are ASCII's, where no Chinese character is a word
 * character, and RE2 has no lookaround to write Unicode's with. A boundary placed where the kinds of
 * the characters on either side are known, word or not ([BrowserFindWords]), holds always or never
 * and is written so. One at the very start of the expression is checked at each match's start
 * ([Reading.leading]), as it depends on that position alone. One at the very end becomes the
 * character after the match, consumed, of the kind the boundary asks, or the end of the text; the
 * match is then group 1. Any other, which only a backtracking search could place, makes the
 * expression none, rather than one that finds the wrong text.
 *
 * A reading, not a full parser: what RE2 refuses it may let through, and RE2 refuses it then. Counts
 * are read as RE2/J 1.8 reads them ([COUNT]): a brace that is no count to it (`{00}`, `{ 5}`,
 * `a{,5}`, `\{`, one in a class or in `\Q…\E`) is a character here too, and a count after flags
 * alone (`(?i)`) counts the item before them. `BrowserFindPatternFuzzTest` holds the reading to
 * RE2/J's own compiler over thousands of random expressions.
 */
internal class BrowserFindRegexShape private constructor(private val text: String) {
    private var at = 0

    /** Whether something makes the expression none: a count over [MAX_COUNT], a boundary it cannot place. */
    private var refused = false

    /** Word boundaries met, by where they stand. */
    private val boundaries = mutableListOf<Boundary>()

    /**
     * How many atoms a part comes to once copied out and the most its nested counts multiply to;
     * whether it may match nothing; and the kinds ([BrowserFindWords] masks) of its first and last
     * characters, 0 for a part that never consumes one. [boundary] for a `\b` or `\B` itself.
     */
    private class Part(
        val size: Long,
        val product: Long,
        val nullable: Boolean,
        val first: Int,
        val last: Int,
        val boundary: Boundary? = null,
    )

    /** A `\b` or `\B` at [offset], and what becomes of it ([fate]). */
    private class Boundary(val offset: Int, val word: Boolean) {
        var fate = Fate.REFUSED
        var lastIsWord = false
    }

    private enum class Fate { ALWAYS, NEVER, LEADING, TRAILING, REFUSED }

    private fun alternation(top: Boolean): Part {
        val parts = mutableListOf<Part>()
        while (true) {
            parts += concatenation(top)
            if (at < text.length && text[at] == '|') at++ else break
        }
        if (top && parts.size > 1) {
            // A boundary at the start or end of one side is no edge of the match.
            boundaries.filter { it.fate == Fate.LEADING || it.fate == Fate.TRAILING }.forEach { it.fate = Fate.REFUSED }
        }
        return Part(
            size = capped(parts.sumOf { it.size }),
            product = parts.maxOf { it.product },
            nullable = parts.any { it.nullable },
            first = parts.fold(0) { mask, part -> mask or part.first },
            last = parts.fold(0) { mask, part -> mask or part.last },
        )
    }

    private fun concatenation(top: Boolean): Part {
        val items = mutableListOf<Part>()
        while (at < text.length && text[at] != '|' && text[at] != ')') {
            if (text.startsWith("\\Q", at)) {
                // Each quoted character is an atom; a count after the run is the last one's.
                val quoted = quoted()
                if (quoted.isEmpty()) continue
                quoted.dropLast(1).forEach { items += literal(it) }
                items += counted(literal(quoted.last()))
            } else {
                val atom = atom()
                // Flags alone are no operand to RE2/J: a count after them is the item's before.
                if (atom === FLAGS_ALONE) items.removeLastOrNull()?.let { items += counted(it) } ?: counted(EMPTY) else items += counted(atom)
            }
        }
        items.forEachIndexed { index, item -> item.boundary?.let { place(it, items, index, top) } }
        return sequence(items)
    }

    /** Decides [boundary]'s fate from what stands before and after it in [items]. */
    private fun place(boundary: Boundary, items: List<Part>, index: Int, top: Boolean) {
        val before = sequence(items.subList(0, index))
        val after = sequence(items.subList(index + 1, items.size))
        boundary.fate = when {
            !before.nullable && !after.nullable && single(before.last) && single(after.first) ->
                if ((before.last != after.first) == boundary.word) Fate.ALWAYS else Fate.NEVER
            top && items.subList(0, index).all { it.nullable && it.first == 0 && it.last == 0 } -> Fate.LEADING
            top && index == items.lastIndex && !before.nullable && single(before.last) -> Fate.TRAILING
            else -> Fate.REFUSED
        }
        boundary.lastIsWord = before.last == BrowserFindWords.WORD
    }

    private fun atom(): Part = when (text[at]) {
        '(' -> group()
        '[' -> char(BrowserFindWords.classAt(text, at).also { at = it.end }.mask)
        '\\' -> escape()
        '.' -> char(BrowserFindWords.EITHER).also { at++ }
        '^', '$' -> EMPTY_WIDTH.also { at++ }
        else -> text.codePointAt(at).let { at += Character.charCount(it); literal(it) }
    }

    private fun escape(): Part {
        val start = at
        if (start + 1 >= text.length) return char(BrowserFindWords.EITHER).also { at = text.length }
        return when (text[start + 1]) {
            'b', 'B' -> {
                at += 2
                val boundary = Boundary(start, word = text[start + 1] == 'b')
                boundaries += boundary
                Part(1, 1, nullable = true, first = 0, last = 0, boundary = boundary)
            }
            'A', 'z' -> EMPTY_WIDTH.also { at += 2 }
            else -> BrowserFindWords.escapeAt(text, start).let { at = it.end; char(it.mask) }
        }
    }

    private fun group(): Part {
        at++
        if (text.startsWith("?P<", at) || (text.startsWith("?<", at) && !text.startsWith("?<=", at) && !text.startsWith("?<!", at))) {
            at = text.indexOf('>', at).let { if (it < 0) text.length else it + 1 }
        } else if (text.startsWith("?", at)) {
            at++
            while (at < text.length && text[at] in FLAGS) at++
            // Flags alone, as `(?i)`, set them for what follows and match nothing.
            if (text.startsWith(")", at)) return FLAGS_ALONE.also { at++ }
            if (text.startsWith(":", at)) at++
        }
        val inner = alternation(top = false)
        if (at < text.length) at++
        return inner
    }

    /** [atom] with the counts after it; one that is no count to RE2 is left for the next atom. */
    private fun counted(atom: Part): Part {
        var part = atom
        while (at < text.length) {
            val count = when (text[at]) {
                '*', '?' -> Count(copies = 1, nesting = 1, optional = true).also { at++ }
                '+' -> Count(copies = 1, nesting = 1, optional = false).also { at++ }
                '{' -> count() ?: break
                else -> break
            }
            // Lazy.
            if (text.startsWith("?", at)) at++
            // A repeated boundary is no edge.
            if (part.boundary != null) refused = true
            part = Part(
                capped(part.size * count.copies),
                capped(part.product * count.nesting),
                part.nullable || count.optional,
                part.first,
                part.last,
            )
        }
        return part
    }

    /**
     * What a count makes of its body: how many copies RE2/J compiles ([copies]), what it multiplies
     * a nesting by ([nesting]), and whether it allows none ([optional]). Neither is ever below one:
     * RE2/J compiles the body of `x{0,}` and `x{0}` too, so a zero erases nothing.
     */
    private class Count(val copies: Long, val nesting: Long, val optional: Boolean)

    /** `{n}`, `{n,}` or `{n,m}` at [at]; null, and nothing read, where it is no count. */
    private fun count(): Count? {
        val match = COUNT.matchAt(text, at) ?: return null
        at = match.range.last + 1
        val low = match.groupValues[1].take(6).toLong()
        val high = match.groupValues[3].takeIf { it.isNotEmpty() }?.take(6)?.toLong()
        val open = match.groupValues[2] == "," && high == null
        val most = high ?: low
        if (low > MAX_COUNT || most > MAX_COUNT) refused = true
        // x{n,} is n copies and a star.
        val copies = if (open) low + 1 else max(most, 1)
        return Count(copies = copies, nesting = max(most, 1), optional = low == 0L)
    }

    /** Reads `\Q…\E`, or to the end; gives the code points it quotes. */
    private fun quoted(): List<Int> {
        val end = text.indexOf("\\E", at + 2).let { if (it < 0) text.length else it }
        val points = text.substring(at + 2, end).codePoints().toArray().toList()
        at = min(end + 2, text.length)
        return points
    }

    /** What RE2 is to compile: the boundaries as their fates have them, and the start's to check. */
    private fun reading(): Reading? {
        if (refused || boundaries.any { it.fate == Fate.REFUSED }) return null
        val source = StringBuilder(text)
        var trailing: Boundary? = null
        for (boundary in boundaries.sortedByDescending { it.offset }) {
            when (boundary.fate) {
                Fate.ALWAYS, Fate.LEADING -> source.delete(boundary.offset, boundary.offset + 2)
                // ASCII's boundary and its absence at once: no position has both.
                Fate.NEVER -> source.replace(boundary.offset, boundary.offset + 2, "\\b\\B")
                Fate.TRAILING -> {
                    source.delete(boundary.offset, boundary.offset + 2)
                    trailing = boundary
                }
                Fate.REFUSED -> Unit
            }
        }
        val leading = boundaries.filter { it.fate == Fate.LEADING }.sortedBy { it.offset }.map { it.word }
        val end = trailing ?: return Reading(source.toString(), group = 0, leading = leading)
        // The character after the match, of the kind the boundary asks; a boundary after a word character may be the text's end.
        val nextIsWord = end.lastIsWord != end.word
        val next = if (nextIsWord) "[${BrowserFindWords.WORD_CHARS}]" else "(?:[^${BrowserFindWords.WORD_CHARS}]|\\z)"
        return Reading("($source)$next", group = 1, leading = leading)
    }

    /**
     * What to compile, RE2's syntax still: [source]; which group is the match ([group]); and the
     * boundaries to check at each match's start, true for `\b` and false for `\B` ([leading]).
     */
    class Reading(val source: String, val group: Int, val leading: List<Boolean>)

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

        private val EMPTY = Part(0, 1, nullable = true, first = 0, last = 0)
        private val FLAGS_ALONE = Part(0, 1, nullable = true, first = 0, last = 0)
        private val EMPTY_WIDTH = Part(1, 1, nullable = true, first = 0, last = 0)
        private const val FLAGS = "imsU-"

        /**
         * A count exactly as RE2/J 1.8's parser reads one (`Parser.parseRepeat`, `parseInt`): `{n}`,
         * `{n,}` or `{n,m}`, each number ASCII digits with no leading zero but `0` itself and no
         * space. Anything else, `{00}`, `{ 5}`, `{,5}`, `{}`, is a `{` that is itself. A number
         * over 1000, or the larger first, RE2/J refuses outright.
         */
        private val COUNT = Regex("""\{(0|[1-9][0-9]*)(?:(,)(0|[1-9][0-9]*)?)?}""")

        private fun char(mask: Int) = Part(1, 1, nullable = false, first = mask, last = mask)

        private fun literal(codePoint: Int) = char(BrowserFindWords.maskOf(codePoint))

        private fun single(mask: Int) = mask == BrowserFindWords.WORD || mask == BrowserFindWords.OTHER

        /** Keeps sums and products from overflowing: past this, they are too large all the same. */
        private fun capped(value: Long): Long = min(value, 1L shl 40)

        /** [items] one after another. */
        private fun sequence(items: List<Part>): Part {
            var first = 0
            var last = 0
            for (item in items) {
                first = first or item.first
                if (!item.nullable) break
            }
            for (item in items.asReversed()) {
                last = last or item.last
                if (!item.nullable) break
            }
            return Part(
                size = capped(items.sumOf { it.size }),
                product = items.maxOfOrNull { it.product } ?: 1,
                nullable = items.all { it.nullable },
                first = first,
                last = last,
            )
        }

        /** [pattern] read for RE2, as above; null where it does not fit or has a boundary it cannot place. */
        fun read(pattern: String): Reading? {
            if (pattern.length > MAX_LENGTH) return null
            val shape = BrowserFindRegexShape(pattern)
            val whole = shape.alternation(top = true)
            // A `)` with no `(`: RE2 refuses the expression, before it compiles anything.
            if (shape.at < pattern.length) return null
            if (whole.size > MAX_SIZE || whole.product > MAX_PRODUCT) return null
            return shape.reading()
        }
    }
}
