package com.google.re2j

/**
 * RE2/J's own parse of an expression, read only, for find in page
 * (`org.ntust.app.tigerduck.browser.BrowserFindRegexShape`): the tree RE2/J's `Parser` makes
 * before `Simplify` copies out its counts, so reading it costs no more than the expression is
 * long, and it is the very tree `Pattern.compile` goes on to compile. The app's own code, in
 * RE2/J's package only because `Parser` and `Regexp` are not public.
 */
class FindRegexp private constructor(
    val op: Op,
    val subs: List<FindRegexp>,
    /** [Op.LITERAL]: its characters; [Op.CHAR_CLASS]: its ranges, low and high in pairs. */
    val runes: IntArray,
    /** [Op.REPEAT]: at least, and at most or -1 for no end. */
    val min: Int,
    val max: Int,
    /** [Op.CAPTURE]: its name, if it has one. */
    val name: String?,
    /** [Op.LITERAL]: whether each character also matches the others of its case orbit ([foldOrbit]). */
    val foldCase: Boolean,
) {
    /** RE2/J's operators, the empty-width ones but word boundaries as one. */
    enum class Op {
        NO_MATCH, EMPTY_MATCH, LITERAL, CHAR_CLASS, ANY_CHAR, EMPTY_WIDTH, WORD_BOUNDARY,
        CAPTURE, STAR, PLUS, QUEST, REPEAT, CONCAT, ALTERNATE,
    }

    companion object {
        /**
         * [pattern] as `Pattern.compile(pattern, Pattern.CASE_INSENSITIVE)` parses it, with the same
         * flags; throws [PatternSyntaxException] where that would.
         */
        fun parse(pattern: String): FindRegexp = of(Parser.parse("(?i)$pattern", RE2.PERL))

        /**
         * [codePoint] and every character a case-folded literal of it matches, as RE2/J folds them
         * (`Unicode.simpleFold`, its own orbits and the runtime's case mappings). Bounded, should a
         * mapping not come back round.
         */
        fun foldOrbit(codePoint: Int): IntArray {
            val orbit = linkedSetOf(codePoint)
            var next = Unicode.simpleFold(codePoint)
            while (next != codePoint && orbit.add(next) && orbit.size < 16) next = Unicode.simpleFold(next)
            return orbit.toIntArray()
        }

        /**
         * The code points RE2/J's own tables (Unicode 6.0) put in `\p{L}`, `\p{M}`, `\p{Nd}` and
         * `\p{Pc}`, the classes find's `\w` is written as: sorted, disjoint ranges, low and high in
         * pairs. Not to be changed.
         */
        val wordRanges: IntArray by lazy {
            val ranges = mutableListOf<IntArray>()
            for (table in listOf(UnicodeTables.L, UnicodeTables.M, UnicodeTables.Nd, UnicodeTables.Pc)) {
                // Each row is low, high and a stride.
                for (row in table) {
                    if (row[2] == 1) {
                        ranges += intArrayOf(row[0], row[1])
                    } else {
                        for (codePoint in row[0]..row[1] step row[2]) ranges += intArrayOf(codePoint, codePoint)
                    }
                }
            }
            ranges.sortBy { it[0] }
            val merged = mutableListOf<Int>()
            for (range in ranges) {
                if (merged.isNotEmpty() && range[0] <= merged.last() + 1) {
                    merged[merged.lastIndex] = maxOf(merged.last(), range[1])
                } else {
                    merged += range[0]
                    merged += range[1]
                }
            }
            merged.toIntArray()
        }

        private fun of(re: Regexp): FindRegexp = FindRegexp(
            op = when (re.op!!) {
                Regexp.Op.NO_MATCH -> Op.NO_MATCH
                Regexp.Op.EMPTY_MATCH -> Op.EMPTY_MATCH
                Regexp.Op.LITERAL -> Op.LITERAL
                Regexp.Op.CHAR_CLASS -> Op.CHAR_CLASS
                Regexp.Op.ANY_CHAR_NOT_NL, Regexp.Op.ANY_CHAR -> Op.ANY_CHAR
                Regexp.Op.BEGIN_LINE, Regexp.Op.END_LINE, Regexp.Op.BEGIN_TEXT, Regexp.Op.END_TEXT -> Op.EMPTY_WIDTH
                Regexp.Op.WORD_BOUNDARY, Regexp.Op.NO_WORD_BOUNDARY -> Op.WORD_BOUNDARY
                Regexp.Op.CAPTURE -> Op.CAPTURE
                Regexp.Op.STAR -> Op.STAR
                Regexp.Op.PLUS -> Op.PLUS
                Regexp.Op.QUEST -> Op.QUEST
                Regexp.Op.REPEAT -> Op.REPEAT
                Regexp.Op.CONCAT -> Op.CONCAT
                Regexp.Op.ALTERNATE -> Op.ALTERNATE
                // The parser's own stack markers, never in a finished tree.
                Regexp.Op.LEFT_PAREN, Regexp.Op.VERTICAL_BAR -> throw PatternSyntaxException("unfinished parse", re.toString())
            },
            // Null, not empty, on some leaves, whatever Regexp's comment says.
            subs = re.subs?.map(::of).orEmpty(),
            runes = re.runes ?: IntArray(0),
            min = re.min,
            max = re.max,
            name = re.name,
            foldCase = re.flags and RE2.FOLD_CASE != 0,
        )
    }
}
