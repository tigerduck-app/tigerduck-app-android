package org.ntust.app.tigerduck.network.moodle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Only a debug build may point the app at a local Moodle: no source a release build compiles
 * (main and the two flavors) names [MoodleSite]'s switch, `setLocalMoodle`, in its code but its own
 * declaration, and the debug source set does, so the check reads where the switch is. Comments
 * don't count either way; string literals stay, so code after a URL on the same line is still read.
 */
class MoodleSiteSwitchSourcesTest {

    private val switch = Regex("""\bsetLocalMoodle\b""")

    private fun uses(dir: String): List<String> = File(dir).walk()
        .filter { it.isFile && it.extension == "kt" }
        .flatMap { file ->
            withoutComments(file.readText()).lines()
                .mapIndexedNotNull { i, line -> if (switch.containsMatchIn(line)) "${file.path}:${i + 1}: ${line.trim()}" else null }
        }
        .toList()

    @Test
    fun `release sources name the switch only where it is declared`() {
        val shipped = listOf("src/main/java", "src/play/java", "src/fdroid/java").flatMap(::uses)

        assertEquals(1, shipped.size)
        assertTrue(shipped.single(), shipped.single().contains("MoodleSite.kt") && shipped.single().contains("fun setLocalMoodle("))
    }

    @Test
    fun `the debug source set flips the switch in its code`() {
        assertTrue(uses("src/debug/java").isNotEmpty())
        // A call, in the provider that applies the setting at start: not a mention, a string or an import.
        val provider = File("src/debug/java/org/ntust/app/tigerduck/debug/DebugMoodleSiteProvider.kt").readText()
        assertTrue(Regex("""\bMoodleSite\s*\.\s*setLocalMoodle\s*\(""").containsMatchIn(withoutStrings(withoutComments(provider))))
    }

    @Test
    fun `comments are read as nothing, strings as they are`() {
        assertEquals("val a = 1 \n\nval b = 2", withoutComments("val a = 1 // setLocalMoodle(x)\n/* setLocalMoodle(\n */val b = 2"))
        assertEquals("""val u = "https://x"; setLocalMoodle(m)""", withoutComments("""val u = "https://x"; setLocalMoodle(m)"""))
        assertEquals(" kept\n", withoutComments("/** [setLocalMoodle] */ kept\n"))
    }

    private companion object {
        /** [text], comments already taken out, with each string literal's content blanked. */
        fun withoutStrings(text: String): String =
            Regex("\"\"\"[\\s\\S]*?\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*\"").replace(text, "\"\"")

        /**
         * [text] with its line and block comments taken out, the newlines inside them kept so line
         * numbers hold, and its string and character literals left as they are.
         */
        fun withoutComments(text: String): String {
            val out = StringBuilder(text.length)
            var i = 0
            var quote: String? = null
            while (i < text.length) {
                val open = quote
                when {
                    open != null && open != "\"\"\"" && text[i] == '\\' -> {
                        out.append(text, i, minOf(i + 2, text.length))
                        i += 2
                    }
                    open != null && text.startsWith(open, i) -> {
                        out.append(open)
                        i += open.length
                        quote = null
                    }
                    open != null -> out.append(text[i++])
                    text.startsWith("//", i) -> while (i < text.length && text[i] != '\n') i++
                    text.startsWith("/*", i) -> {
                        val end = text.indexOf("*/", i + 2).let { if (it < 0) text.length else it + 2 }
                        text.substring(i, end).forEach { if (it == '\n') out.append('\n') }
                        i = end
                    }
                    text.startsWith("\"\"\"", i) -> {
                        quote = "\"\"\""
                        out.append(quote)
                        i += 3
                    }
                    text[i] == '"' || text[i] == '\'' -> {
                        quote = text[i].toString()
                        out.append(text[i++])
                    }
                    else -> out.append(text[i++])
                }
            }
            return out.toString()
        }
    }
}
