package org.ntust.app.tigerduck.browser

import kotlin.random.Random
import kotlin.system.exitProcess

/**
 * Random regular expressions from a small grammar, each one find's reading lets through
 * ([BrowserFindPattern.read]) compiled by RE2/J: it must compile, within [MAX_COMPILE_MS], to at most
 * [MAX_PROGRAM] instructions and to no more than the reading counted
 * ([BrowserFindRegexShape.Reading.instructions]). Run in a JVM of its own with a small heap
 * ([BrowserFindPatternFuzzTest]), so an expression the bound misreads runs that JVM out of memory,
 * not the test run. Seeded, so a failure comes back: `main(seed, count)`.
 *
 * The grammar has literals, classes, escapes (`\x{…}`, `\p{…}`, `\A`, `\z`, `\Q…\E` closed, open or
 * empty, an empty one between an operand and its count too), groups of every kind nested up to four
 * deep (named `(?P<…>)` and `(?<…>)`, often like the names find gives its own groups, with the `i`,
 * `m`, `s` and `U` flags), alternation, flags alone, braces both as RE2/J reads a count and as it
 * does not (`{00}`, `{ 5}`, `{,5}`, `{5,3}`), counts near the bounds, and chains of up to thirty
 * groups each with a `*`, `+` or `?`, often under a large count.
 */
object BrowserFindPatternFuzz {
    const val MAX_COMPILE_MS = 250L
    const val MAX_PROGRAM = 100_000

    @JvmStatic
    fun main(args: Array<String>) {
        val seed = args[0].toLong()
        val count = args[1].toInt()
        val grammar = Grammar(Random(seed))
        var refused = 0
        var accepted = 0
        var compiled = 0
        var failures = 0
        var largest = 0
        repeat(count) { index ->
            val pattern = grammar.pattern()
            val reading = BrowserFindPattern.read(pattern, FindMode.REGEX)
            if (reading == null) {
                refused++
                return@repeat
            }
            accepted++
            // Printed first, so a pattern that runs this JVM out of memory is the last line out.
            println("TRY $seed/$index ${quote(pattern)}")
            val started = System.nanoTime()
            val find = BrowserFindPattern.of(pattern, FindMode.REGEX)
            val tookMs = (System.nanoTime() - started) / 1_000_000
            if (find == null) {
                // What the reading lets through, RE2/J must compile: nothing let through goes unchecked.
                failures++
                println("FAIL $seed/$index ${quote(pattern)}: read, but did not compile")
                return@repeat
            }
            compiled++
            val size = find.pattern.programSize()
            largest = maxOf(largest, size)
            // The first compiles also load RE2/J and its tables.
            if ((tookMs > MAX_COMPILE_MS && index > 20) || size > MAX_PROGRAM || size > reading.instructions) {
                failures++
                println("FAIL $seed/$index ${quote(pattern)}: $tookMs ms, $size instructions, ${reading.instructions} counted")
            }
        }
        println("DONE seed $seed: $count made, $refused refused, $accepted accepted, $compiled compiled, $failures failed, largest $largest instructions")
        exitProcess(if (failures == 0) 0 else 1)
    }

    private fun quote(pattern: String) = pattern.replace("\n", "\\n")

    private class Grammar(private val random: Random) {
        /** Names a group, uniquely in a pattern, as RE2/J requires. */
        private var names = 0

        fun pattern(): String = alternation(depth = 0).also { names = 0 }

        private fun alternation(depth: Int): String =
            (1..random.nextInt(1, 3)).joinToString("|") { sequence(depth) }

        private fun sequence(depth: Int): String = buildString {
            repeat(random.nextInt(1, 5)) {
                append(item(depth))
                if (random.nextInt(3) > 0) {
                    // An empty quote between the operand and its count, which RE2/J reads as no token at all.
                    if (random.nextInt(6) == 0) append("\\Q\\E")
                    append(quantifier())
                }
            }
        }

        private fun item(depth: Int): String = when (random.nextInt(if (depth < 4) 12 else 7)) {
            0, 1 -> LITERALS.random(random)
            2 -> CLASSES.random(random)
            3 -> ESCAPES.random(random)
            4 -> "\\Q" + QUOTED.random(random) + (if (random.nextInt(5) > 0) "\\E" else "")
            5 -> BRACES.random(random)
            6 -> FLAGS.random(random)
            7 -> chain(depth)
            else -> "(" + group() + alternation(depth + 1) + ")"
        }

        private fun group(): String = when (val kind = GROUPS.random(random)) {
            "?P<", "?<" -> kind + name() + ">"
            else -> kind
        }

        /** A group name, unique in its pattern; as often as not one like a name find gives its own groups. */
        private fun name(): String {
            val number = names++
            return when (random.nextInt(6)) {
                0 -> "tigerduckBoundary$number"
                1 -> "tigerduckBoundary0$number"
                2 -> if (number == 0) "tigerduckEnd" else "tigerduckEnd$number"
                3 -> "tigerduckEndX$number"
                else -> "n$number"
            }
        }

        /** An item under up to thirty groups, each with a `*`, `+` or `?`; often all under a large count. */
        private fun chain(depth: Int): String {
            var pattern = item(depth + 1)
            repeat(random.nextInt(1, 31)) { pattern = "(" + listOf("?:", "").random(random) + pattern + ")" + UNARY.random(random) }
            return if (random.nextBoolean()) "(?:$pattern){${listOf(10, 100, 999, 1000).random(random)}}" else pattern
        }

        private fun quantifier(): String {
            val base = when (random.nextInt(8)) {
                0 -> "*"
                1 -> "+"
                2 -> "?"
                3 -> BRACES.random(random)
                4 -> "{${number()},}"
                5 -> "{${number()},${number()}}"
                else -> "{${number()}}"
            }
            return if (random.nextInt(5) == 0) "$base?" else base
        }

        private fun number(): Int = NUMBERS.random(random)
    }

    private val LITERALS = listOf("a", "B", "7", "作", "業", "_", "-", "!", " ", ",", "}", ".", "^", "$", "𐐀")
    private val CLASSES = listOf("[a-z]", "[{1000}]", "[\\W]", "[^a]", "[\\d{]", "[]a]", "[[:alpha:]]", "[\\x{41}-\\x{5A}]", "[\\p{Han}]")
    private val ESCAPES = listOf(
        "\\d", "\\w", "\\s", "\\W", "\\{", "\\}", "\\x{41}", "\\x41", "\\pL", "\\p{Han}", "\\b", "\\B", "\\.", "\\\\", "\\A", "\\z",
    )
    private val QUOTED = listOf("{1000}", "a{00}", "(", "x", "\\b", "")
    private val BRACES = listOf("{", "}", "{00}", "{01}", "{0,01}", "{ 5}", "{5 }", "{,5}", "{}", "{5,3}", "{123456789}", "{1000,}", "{0,}", "{0}", "{0,0}")
    private val FLAGS = listOf("(?i)", "(?s)", "(?-i)", "(?m)", "(?U)", "(?ims)")
    private val GROUPS = listOf("", "?:", "?i:", "?m:", "?s:", "?U:", "?P<", "?<")
    private val NUMBERS = listOf(0, 1, 2, 3, 9, 10, 31, 99, 100, 500, 999, 1000, 1001)
    private val UNARY = listOf("*", "+", "?", "*?", "+?", "??")
}
