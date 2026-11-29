package org.ntust.app.tigerduck.browser

import com.google.re2j.FindRegexp
import com.google.re2j.FindRegexp.Op
import com.google.re2j.PatternSyntaxException
import kotlin.math.max
import kotlin.math.min

/**
 * A find expression read through RE2/J's own parser ([FindRegexp]) before it is compiled, so what is
 * measured and placed is what RE2/J compiles, however the expression is written.
 *
 * Its size: RE2/J copies the body of a counted repetition once per count as it compiles, with no
 * limit of its own, so `((a{1000}){1000}){1000}` asks for a billion copies and runs the app out of
 * memory, which no catch can be trusted to stop. The very string handed to RE2/J ([Reading.source])
 * fits when it is at most [MAX_LENGTH] characters as typed, its counts along any nesting multiply to
 * at most [MAX_PRODUCT] (`*`, `+` and `?` count as one), and it compiles to at most
 * [MAX_INSTRUCTIONS] instructions. Those are counted node by node as RE2/J's `Simplify` and
 * `Compiler` make them, each one a count copies counted once per copy: a character, a class or an
 * empty-width test is one, a capturing group two more than its body, `*` two more, `+` and `?` one
 * more, each `|` one, `x{n,m}` m copies and m - n tests, `x{n,}` n copies and a loop, `x{0}` one,
 * nothing at all one, and the program's own start and end two more. That is never less than
 * `Pattern.programSize()`.
 *
 * Its word boundaries: RE2's `\b` and `\B` are ASCII's, where no Chinese character is a word
 * character, and RE2 has no lookaround to write Unicode's with. Each is read where RE2/J puts it:
 * it is swapped for a named empty group, the expression parsed, and the group found in the tree.
 * One placed where the kinds of the characters on either side are known, word or not
 * ([BrowserFindWords]), holds always or never and is written so. One at the very start of the
 * expression is checked at each match's start ([Reading.leading]), as it depends on that position
 * alone. One at the very end becomes an empty group, which marks the match's end ([Reading.endName]),
 * and the character after it, consumed, of the kind the boundary asks, or the end of the text. Any
 * other, which only a backtracking search could place, makes the expression none, rather than one
 * that finds the wrong text; so does a boundary the parse does not show where it was read.
 */
internal object BrowserFindRegexShape {
    /** A find query no one types longer, and RE2's parse of it stays small. */
    const val MAX_LENGTH = 1000

    /** Nesting can multiply no further than one count, which RE2 bounds at 1000, may already say. */
    const val MAX_PRODUCT = 1000L

    /**
     * Instructions RE2/J compiles: a program of some hundreds of kilobytes at most, compiled in
     * milliseconds, and a search over it stays linear and within its budget.
     */
    const val MAX_INSTRUCTIONS = 10_000L

    /**
     * The names the groups find adds are made from: a mark for each boundary while it is placed, and
     * the group that marks where a match ends. Each is made fresh for an expression, a name none of
     * its own groups has and, for the marks, none of whose names begins with, so a group of the
     * user's is never taken for one of find's, and no name of the user's is refused.
     */
    private const val MARK = "tigerduckBoundary"
    private const val END = "tigerduckEnd"

    /**
     * What to compile, RE2's syntax: [source]; the group that marks the match's end, if one does
     * ([endName]); the boundaries to check at each match's start, true for `\b` and false for `\B`
     * ([leading]); and at most how many instructions RE2/J compiles for it ([instructions]).
     */
    class Reading(val source: String, val endName: String?, val leading: List<Boolean>, val instructions: Long)

    /**
     * [pattern], a regular expression, read for RE2 with its shorthands made Unicode's by
     * [shorthands]; null where it does not parse, does not fit, or has a boundary it cannot place.
     */
    fun read(pattern: String, shorthands: (String) -> String): Reading? {
        if (pattern.length > MAX_LENGTH) return null
        val tokens = boundaryTokens(pattern)
        if (tokens.isEmpty()) return bounded(shorthands(pattern))
        val names = namesIn(parse(shorthands(pattern)) ?: return null)
        var mark = MARK
        while (names.any { it.startsWith(mark) }) mark += "X"
        var end = END
        while (end in names) end += "X"
        val fates = place(pattern, tokens, shorthands, mark, end) ?: return null
        val source = StringBuilder(pattern)
        for ((token, fate) in tokens.zip(fates).asReversed()) {
            source.replace(token.offset, token.offset + 2, fate.written)
        }
        val leading = tokens.zip(fates).filter { it.second == Fate.Leading }.map { it.first.word }
        return bounded(shorthands(source.toString()), endName = end.takeIf { fates.any { it is Fate.Trailing } }, leading = leading)
    }

    /** Every group name in [node]. */
    private fun namesIn(node: FindRegexp): Set<String> =
        node.subs.flatMapTo(mutableSetOf()) { namesIn(it) }.apply { node.name?.let { add(it) } }

    /** [source] as it is, to compile; null where it does not parse or does not fit. */
    fun bounded(source: String, endName: String? = null, leading: List<Boolean> = emptyList()): Reading? {
        val tree = parse(source) ?: return null
        if (product(tree) > MAX_PRODUCT) return null
        val instructions = capped(instructions(tree) + 2)
        if (instructions > MAX_INSTRUCTIONS) return null
        return Reading(source, endName, leading, instructions)
    }

    private fun parse(source: String): FindRegexp? = try {
        FindRegexp.parse(source)
    } catch (_: PatternSyntaxException) {
        null
    } catch (_: StackOverflowError) {
        null
    }

    // ── Size ──────────────────────────────────────────────────────────────

    /** At most how many instructions RE2/J compiles for [node], as above. */
    private fun instructions(node: FindRegexp): Long {
        val subs = node.subs.map(::instructions)
        val body = subs.firstOrNull() ?: 0
        return capped(
            when (node.op) {
                Op.NO_MATCH -> 0
                Op.EMPTY_MATCH, Op.CHAR_CLASS, Op.ANY_CHAR, Op.EMPTY_WIDTH, Op.WORD_BOUNDARY -> 1
                Op.LITERAL -> max(node.runes.size, 1).toLong()
                Op.CAPTURE -> body + 2
                // A loop, and on a body that may match nothing a test before it too.
                Op.STAR -> body + 2
                Op.PLUS, Op.QUEST -> body + 1
                Op.REPEAT -> when {
                    // n - 1 copies and x+, or x* for none.
                    node.max == -1 -> max(node.min, 1) * body + 2
                    // x{0}: one no-op; RE2/J does not compile its body.
                    node.max == 0 -> 1
                    // n copies, then m - n more, each behind a test.
                    else -> node.max * body + (node.max - node.min)
                }
                Op.CONCAT -> if (subs.isEmpty()) 1 else subs.sum()
                Op.ALTERNATE -> if (subs.isEmpty()) 1 else subs.sum() + subs.size - 1
            },
        )
    }

    /** The most the counts along any nesting in [node] multiply to; a count of zero is one. */
    private fun product(node: FindRegexp): Long {
        val inner = node.subs.maxOfOrNull(::product) ?: 1
        if (node.op != Op.REPEAT) return inner
        return capped(max(if (node.max == -1) node.min else node.max, 1) * inner)
    }

    /** Keeps sums and products from overflowing: past this, they are too large all the same. */
    private fun capped(value: Long): Long = min(value, 1L shl 40)

    // ── Word boundaries ───────────────────────────────────────────────────

    /** A `\b` or `\B` at [offset] in the expression as typed. */
    private class Token(val offset: Int, val word: Boolean)

    /** What becomes of a boundary, and what is [written] in its place: never so little that what stands either side of it runs together. */
    private sealed class Fate(val written: String) {
        /** Holds wherever the expression can match. */
        data object Always : Fate("(?:)")

        /** Holds nowhere: ASCII's boundary and its absence at once, which no position has. */
        data object Never : Fate("\\b\\B")

        /** Checked at each match's start. */
        data object Leading : Fate("(?:)")

        /** The match's end, by a group named [end], then the character after it of the kind the boundary asks, or the text's end. */
        data class Trailing(val nextIsWord: Boolean, val end: String) : Fate(
            "(?P<$end>)" + if (nextIsWord) "[${BrowserFindWords.WORD_CHARS}]" else "(?:[^${BrowserFindWords.WORD_CHARS}]|\\z)",
        )
    }

    /**
     * Where `\b` and `\B` are typed: outside a class and `\Q…\E`. A misreading here is caught where
     * they are placed, as RE2/J's parse then shows a boundary or a mark where none was expected.
     */
    private fun boundaryTokens(pattern: String): List<Token> {
        val tokens = mutableListOf<Token>()
        var i = 0
        var inClass = false
        while (i < pattern.length) {
            val c = pattern[i]
            when {
                !inClass && pattern.startsWith("\\Q", i) -> i = pattern.indexOf("\\E", i + 2).let { if (it < 0) pattern.length else it + 2 }
                c == '\\' && i + 1 < pattern.length -> {
                    val next = pattern[i + 1]
                    if (!inClass && (next == 'b' || next == 'B')) tokens += Token(i, word = next == 'b')
                    i += 2
                    // `\p{Han}`, `\x{41}`: the braces are the escape's own.
                    if ((next == 'p' || next == 'P' || next == 'x') && pattern.startsWith("{", i)) {
                        i = pattern.indexOf('}', i).let { if (it < 0) pattern.length else it + 1 }
                    }
                }
                !inClass && c == '[' -> {
                    inClass = true
                    i++
                    if (pattern.startsWith("^", i)) i++
                    // A `]` first is the class's own.
                    if (pattern.startsWith("]", i)) i++
                }
                inClass && pattern.startsWith("[:", i) && pattern.indexOf(":]", i + 2) >= 0 -> i = pattern.indexOf(":]", i + 2) + 2
                inClass && c == ']' -> inClass = false.also { i++ }
                else -> i++
            }
        }
        return tokens
    }

    /**
     * Each of [tokens]' fate, read from RE2/J's parse of [pattern] with every one swapped for an
     * empty group named [mark] and its number; null where one cannot be placed, or the parse does
     * not show each mark once and no boundary of its own. One at the end marks it by a group named [end].
     */
    private fun place(pattern: String, tokens: List<Token>, shorthands: (String) -> String, mark: String, end: String): List<Fate>? {
        val marked = StringBuilder(pattern)
        tokens.withIndex().reversed().forEach { (index, token) -> marked.replace(token.offset, token.offset + 2, "(?P<$mark$index>)") }
        val tree = parse(shorthands(marked.toString())) ?: return null
        // Exactly the names given, never a user's that only looks like one.
        val marks = tokens.indices.associateBy { "$mark$it" }
        val found = arrayOfNulls<Fate>(tokens.size)
        val seen = BooleanArray(tokens.size)
        var unexpected = false
        fun visit(node: FindRegexp, parent: FindRegexp?) {
            val index = node.name?.takeIf { node.op == Op.CAPTURE }?.let(marks::get)
            when {
                index != null -> if (index !in tokens.indices || seen[index]) {
                    unexpected = true
                } else {
                    seen[index] = true
                    found[index] = fate(tokens[index], node, parent, root = tree, end = end)
                }
                // A boundary the reading took for something else.
                node.op == Op.WORD_BOUNDARY -> unexpected = true
                else -> node.subs.forEach { visit(it, node) }
            }
        }
        visit(tree, null)
        if (unexpected || !seen.all { it }) return null
        return found.map { it ?: return null }
    }

    /** [token]'s fate, from where its [mark] stands; null where no linear search can give one exactly. */
    private fun fate(token: Token, mark: FindRegexp, parent: FindRegexp?, root: FindRegexp, end: String): Fate? {
        // A mark alone is the whole expression.
        val items = if (parent?.op == Op.CONCAT) parent.subs else if (parent == null) listOf(mark) else return null
        val top = parent == null || parent === root
        val index = items.indexOfFirst { it === mark }
        val before = sequence(items.subList(0, index))
        val after = sequence(items.subList(index + 1, items.size))
        return when {
            !before.nullable && !after.nullable && single(before.last) && single(after.first) ->
                if ((before.last != after.first) == token.word) Fate.Always else Fate.Never
            top && items.subList(0, index).all { consumesNothing(it) } -> Fate.Leading
            top && index == items.lastIndex && !before.nullable && single(before.last) ->
                Fate.Trailing(nextIsWord = (before.last == BrowserFindWords.WORD) != token.word, end = end)
            else -> null
        }
    }

    /** Whether a part may match nothing, and the kinds of its first and last characters, 0 for none. */
    private class Kinds(val nullable: Boolean, val first: Int, val last: Int)

    private fun single(mask: Int) = mask == BrowserFindWords.WORD || mask == BrowserFindWords.OTHER

    private fun consumesNothing(node: FindRegexp): Boolean = kinds(node).let { it.nullable && it.first == 0 && it.last == 0 }

    /** The kinds a literal's [codePoint] matches: with its case orbit too where the literal folds case. */
    private fun literalMask(node: FindRegexp, codePoint: Int): Int =
        if (!node.foldCase) BrowserFindWords.maskOf(codePoint) else FindRegexp.foldOrbit(codePoint).fold(0) { mask, it -> mask or BrowserFindWords.maskOf(it) }

    private fun kinds(node: FindRegexp): Kinds = when (node.op) {
        // Matches no text at all: no kind to go by.
        Op.NO_MATCH -> Kinds(nullable = false, first = 0, last = 0)
        Op.EMPTY_MATCH, Op.EMPTY_WIDTH, Op.WORD_BOUNDARY -> Kinds(nullable = true, first = 0, last = 0)
        Op.LITERAL -> if (node.runes.isEmpty()) {
            Kinds(nullable = true, first = 0, last = 0)
        } else {
            Kinds(nullable = false, first = literalMask(node, node.runes.first()), last = literalMask(node, node.runes.last()))
        }
        Op.CHAR_CLASS -> BrowserFindWords.rangesMask(node.runes).let { Kinds(nullable = false, first = it, last = it) }
        Op.ANY_CHAR -> Kinds(nullable = false, first = BrowserFindWords.EITHER, last = BrowserFindWords.EITHER)
        // A mark, or any other group: its body's.
        Op.CAPTURE -> kinds(node.subs.first())
        Op.STAR, Op.QUEST -> kinds(node.subs.first()).let { Kinds(nullable = true, first = it.first, last = it.last) }
        Op.PLUS -> kinds(node.subs.first())
        Op.REPEAT -> if (node.max == 0) {
            Kinds(nullable = true, first = 0, last = 0)
        } else {
            kinds(node.subs.first()).let { Kinds(nullable = it.nullable || node.min == 0, first = it.first, last = it.last) }
        }
        Op.CONCAT -> sequence(node.subs)
        Op.ALTERNATE -> node.subs.map(::kinds).let { sides ->
            Kinds(
                nullable = sides.isEmpty() || sides.any { it.nullable },
                first = sides.fold(0) { mask, side -> mask or side.first },
                last = sides.fold(0) { mask, side -> mask or side.last },
            )
        }
    }

    /** [items] one after another. */
    private fun sequence(items: List<FindRegexp>): Kinds {
        val kinds = items.map(::kinds)
        var first = 0
        var last = 0
        for (item in kinds) {
            first = first or item.first
            if (!item.nullable) break
        }
        for (item in kinds.asReversed()) {
            last = last or item.last
            if (!item.nullable) break
        }
        return Kinds(nullable = kinds.all { it.nullable }, first = first, last = last)
    }
}
