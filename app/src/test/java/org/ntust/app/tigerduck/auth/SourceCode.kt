package org.ntust.app.tigerduck.auth

import java.util.concurrent.ConcurrentHashMap

/**
 * One Kotlin source as [AccountStateInventory] reads it with regular expressions: its code with
 * the comments blanked, and what can be read of it on its own, whatever the other sources hold.
 *
 * Got by its text ([of]), and read once for it: the inventory's test checks some forty copies of
 * the app, each with one source altered, and reading every source again for each took minutes on
 * a CI runner. Nothing here may depend on the source's path or on another source.
 */
internal class SourceCode private constructor(text: String) {

    /** The source with its comments blanked, positions kept. */
    val code: String

    /** The source with its comments and its strings' and characters' contents blanked, positions kept. */
    val bare: String

    init {
        val lexed = lex(text)
        code = lexed.first
        bare = lexed.second
    }

    /** The string constants, by name. */
    val constants: Map<String, String> by lazy {
        CONSTANT.findAll(code).associate { it.groupValues[1] to it.groupValues[2] }
    }

    /** The names a class, object or interface is declared under, and a word a string's `class` is followed by. */
    val typeNames: Set<String> by lazy { TYPE_NAME.findAll(code).map { it.groupValues[1] }.toSet() }

    /** The types declared, each with [supertypes]. */
    val types: List<Pair<String, Set<String>>> by lazy {
        TYPE.findAll(bare).map { it.groupValues[1] to supertypes(it.range.last + 1) }.toList()
    }

    /** Where a store is opened, each with the expression that names it. */
    val openings: List<Pair<Int, String>> by lazy {
        OPENING.findAll(code).mapNotNull { match ->
            val args = arguments(match.range.last) ?: return@mapNotNull null
            val expr = if (match.groupValues[1] == "EncryptedSharedPreferences.create") args.getOrNull(1) else args.firstOrNull()
            expr?.let { match.range.first to it }
        }.toList()
    }

    /** The calls that may read or write a key, each with its arguments: [KEY_CALL]'s matches. */
    val keyCalls: List<Pair<MatchResult, List<String>>> by lazy {
        KEY_CALL.findAll(code).mapNotNull { match -> arguments(match.range.last)?.let { match to it } }.toList()
    }

    /** The expressions the keys of a DataStore are named by. */
    val dataStoreKeys: List<String> by lazy {
        DATA_STORE_KEY.findAll(code).mapNotNull { arguments(it.range.last)?.firstOrNull() }.toList()
    }

    /** Each variable holding an editor, with the name of the preferences it edits. */
    val editors: List<Pair<String, String>> by lazy {
        EDITOR.findAll(code).map { it.groupValues[1] to it.groupValues[2] }.toList()
    }

    /** The database files named. */
    val databases: List<String> by lazy { DATABASE.findAll(code).map { it.groupValues[1] }.toList() }

    /**
     * Each function and property by its name, with its declaration and the lines indented under
     * it. `val _ =` discards a value and names nothing.
     */
    val members: List<Pair<String, String>> by lazy {
        MEMBER.findAll(code).filter { it.groupValues[1] != "_" }
            .map { it.groupValues[1] to code.substring(it.range.first, indentedEnd(it.range.first, it.range.first)) }.toList()
    }

    /** The functions declared at the margin, by name. */
    val topLevelFunctions: Set<String> by lazy { TOP_LEVEL_FUNCTION.findAll(code).map { it.groupValues[1] }.toSet() }

    /**
     * A function: its name, its parameters' names, where its body is, and whether it
     * extends a type, whose own functions its body then calls with no receiver.
     */
    data class Function(val name: String, val parameters: List<String>, val body: IntRange, val extension: Boolean)

    /** The functions declared, those with no body left out. */
    val functions: List<Function> by lazy {
        FUNCTION.findAll(code).mapNotNull { match ->
            val parameters = arguments(match.range.last).orEmpty()
                .map { it.substringBefore(':').trim().removePrefix("vararg ").trim() }
            bodyRange(match)?.let { Function(match.groupValues[2], parameters, it, match.groupValues[1].isNotEmpty()) }
        }.toList()
    }

    /**
     * [pattern]'s matches in the code, for one that starts with the word [name]: tried only where
     * the code holds the name, which finds what `findAll` does without a walk through every word.
     */
    private fun matchesAt(name: String, pattern: Regex): Sequence<MatchResult> = sequence {
        var at = code.indexOf(name)
        while (at >= 0) {
            val match = pattern.matchAt(code, at)
            if (match != null) yield(match)
            at = code.indexOf(name, match?.let { it.range.last + 1 } ?: (at + 1))
        }
    }

    private val named = ConcurrentHashMap<String, Boolean>()

    /** Whether the code names [name], as a word of its own. */
    fun names(name: String): Boolean = named.computeIfAbsent(name) { matchesAt(it, Regex("""\b$it\b""")).any() }

    private val declaredAs = ConcurrentHashMap<Pair<String, String>, Boolean>()

    /** Whether the code declares [name] as a [type]. */
    fun declares(name: String, type: String): Boolean =
        declaredAs.computeIfAbsent(name to type) { matchesAt(name, Regex("""\b$name\s*:\s*$type\b""")).any() }

    private val callsByName = ConcurrentHashMap<String, List<MatchResult>>()

    /** The calls and declarations of a function named [name], each with the name it is made on, if one is. */
    fun callsOf(name: String): List<MatchResult> = callsByName.computeIfAbsent(name) {
        if ("$it(" in code) Regex("""(\b\w+\.)?\b$it\(""").findAll(code).toList() else emptyList()
    }

    private val typesByName = ConcurrentHashMap<String, Set<String>>()

    /** The types [receiver] is declared as, the one held for a `Lazy` or a `Provider`. */
    fun typesOf(receiver: String): Set<String> = typesByName.computeIfAbsent(receiver) {
        val declared = """\s*:\s*(?:dagger\.Lazy<|Lazy<|Provider<)?([\w.]+)"""
        // A receiver this cannot tell, `?`, may be any declared.
        (if (it == "?") Regex(declared.removePrefix("\\s*")).findAll(code) else matchesAt(it, Regex("\\b$it$declared")))
            .map { match -> match.groupValues[1].substringAfterLast('.') }.toSet()
    }

    private val assignmentsByName = ConcurrentHashMap<String, List<MatchResult>>()

    /** Where a function's reference or a lambda is handed over as [name]: `name = type::function`, `name = ::function` or `name = {`. */
    fun assignmentsOf(name: String): List<MatchResult> = assignmentsByName.computeIfAbsent(name) {
        matchesAt(it, Regex("""\b$it\s*=\s*(?:(\w+)::(\w+)|::(\w+)|\{)""")).toList()
    }

    /** Whether what comes before [at], spaces and line breaks aside, is a `.`. */
    fun followsDot(at: Int): Boolean {
        var before = at - 1
        while (before >= 0 && bare[before].isWhitespace()) before--
        return before >= 0 && bare[before] == '.'
    }

    private val bodies = ConcurrentHashMap<String, List<IntRange>>()

    /**
     * Where the body of the function [name] is: the first with one, or the block of an object
     * handed over as `name = object : … {`. Null without either.
     */
    fun body(name: String): IntRange? = bodies.computeIfAbsent(name) { listOfNotNull(readBody(it)) }.firstOrNull()

    private fun readBody(name: String): IntRange? {
        if (name !in code) return null
        Regex("""\bfun\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?$name\s*\(""").findAll(code).forEach { match ->
            bodyRange(match)?.let { return it }
        }
        return Regex("""\b$name\s*=\s*object\b[^{]*\{""").find(code)?.let { match ->
            closing(match.range.last)?.let { match.range.last..it }
        }
    }

    /** A call, or a function handed on by reference: the name it is made on (null: none; `?`: one this cannot tell), and its own. */
    data class Call(val receiver: String?, val name: String)

    private val callsByRange = ConcurrentHashMap<IntRange, List<Call>>()

    /** What the code at [range] calls, or hands on by reference. */
    fun calls(range: IntRange): List<Call> = callsByRange.computeIfAbsent(range) {
        CALL.findAll(bare.substring(range.first, range.last + 1)).mapNotNull { match ->
            val at = range.first + match.range.first
            val call = match.groupValues[1]
            when {
                call.isEmpty() -> Call(match.groupValues[2].ifEmpty { null }, match.groupValues[3])
                DECLARING_FUN.containsMatchIn(bare.substring(maxOf(0, at - 60), at)) -> null
                else -> Call(if (followsDot(at)) chainStart(bare.lastIndexOf('.', at - 1)) ?: "?" else null, call)
            }
        }.toList()
    }

    /** The index of the bracket closing the one at [open] in the code, strings and comments aside. */
    fun closing(open: Int): Int? {
        var depth = 0
        for (index in open until bare.length) {
            when (bare[index]) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> if (--depth == 0) return index
            }
        }
        return null
    }

    /** The arguments of the call whose `(` is at [open], split at its own commas. */
    fun arguments(open: Int): List<String>? {
        val close = closing(open) ?: return null
        val found = mutableListOf<String>()
        var depth = 0
        var start = open + 1
        for (index in open + 1 until close) {
            when (bare[index]) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth--
                ',' -> if (depth == 0) {
                    found += code.substring(start, index).trim()
                    start = index + 1
                }
            }
        }
        found += code.substring(start, close).trim()
        return found.filter { it.isNotEmpty() }
    }

    /**
     * The first name of the call chain whose next link is the `.` at [dot]: `prefs` in
     * `prefs.edit().remove`. A link may start its own line, as a chain broken over lines does.
     */
    fun chainStart(dot: Int): String? {
        val text = bare
        var index = dot - 1
        while (index >= 0) {
            while (index >= 0 && text[index].isWhitespace()) index--
            if (index >= 0 && text[index] == ')') {
                var depth = 0
                while (index >= 0) {
                    if (text[index] == ')') depth++
                    if (text[index] == '(' && --depth == 0) break
                    index--
                }
                index--
            }
            if (index < 0 || !text[index].isJavaIdentifierPart()) return null
            val stop = index
            while (index >= 0 && text[index].isJavaIdentifierPart()) index--
            val name = text.substring(index + 1, stop + 1)
            if (index >= 0 && text[index] == '?') index--
            if (index < 0 || text[index] != '.') return name
            index--
        }
        return null
    }

    /**
     * Where the body of the function [declaration] declares is: its block, or its expression
     * with the lines indented under it. Null for a declaration with neither, as in an interface.
     */
    fun bodyRange(declaration: MatchResult): IntRange? {
        val close = closing(declaration.range.last) ?: return null
        val lineEnd = code.indexOf('\n', close).let { if (it < 0) code.length else it }
        val rest = bare.substring(close + 1, lineEnd)
        val brace = rest.indexOf('{')
        val equals = rest.indexOf('=')
        return when {
            equals >= 0 && (brace < 0 || equals < brace) ->
                (close + 1 + equals) until indentedEnd(declaration.range.first, close + 1 + equals)
            brace >= 0 -> closing(close + 1 + brace)?.let { (close + 1 + brace)..it }
            else -> null
        }
    }

    private fun indent(at: Int): Int {
        val start = code.lastIndexOf('\n', at) + 1
        var end = start
        while (end < code.length && code[end] == ' ') end++
        return end - start
    }

    /** The end of [from]'s line and of every line after it indented deeper than [declaration]'s. */
    fun indentedEnd(declaration: Int, from: Int): Int {
        val own = indent(declaration)
        var end = code.indexOf('\n', from).let { if (it < 0) code.length else it }
        while (end < code.length) {
            val next = code.indexOf('\n', end + 1).let { if (it < 0) code.length else it }
            val line = code.substring(end + 1, next)
            if (line.isNotBlank() && line.takeWhile { it == ' ' }.length <= own) break
            end = next
        }
        return end
    }

    /**
     * The types the declaration whose name ends at [from] names after its `:`: its header up to
     * its body, or to the next line at the margin for one with none, with the constructor's
     * parameters and the type arguments left out.
     */
    private fun supertypes(from: Int): Set<String> {
        val text = bare
        val header = StringBuilder()
        var depth = 0
        for (index in from until text.length) {
            val c = text[index]
            if (depth == 0 && (c == '{' || c == '\n' && text.getOrNull(index + 1)?.isWhitespace() == false)) break
            when {
                c == '(' || c == '<' -> depth++
                // A function type's arrow closes nothing.
                c == ')' || c == '>' && text[index - 1] != '-' -> depth--
                depth == 0 -> header.append(c)
            }
        }
        return Regex("""\b[A-Z]\w*""").findAll(header.toString().substringAfter(':', "")).map { it.value }.toSet()
    }

    private class Lexer(val text: String) {
        val code = StringBuilder(text)
        val bare = StringBuilder(text)

        private fun blank(into: StringBuilder, from: Int, to: Int) {
            for (index in from until minOf(to, text.length)) if (into[index] != '\n') into.setCharAt(index, ' ')
        }

        /** Reads code from [start] to the end, or in a template to the `}` closing it; returns this. */
        fun lexCode(start: Int, template: Boolean): Lexer {
            code(start, template)
            return this
        }

        /** Code from [start] to the end, or in a template to the `}` closing it; the index after. */
        private fun code(start: Int, template: Boolean): Int {
            var index = start
            var depth = 0
            while (index < text.length) {
                when {
                    text.startsWith("//", index) -> {
                        val end = text.indexOf('\n', index).let { if (it < 0) text.length else it }
                        blank(code, index, end)
                        blank(bare, index, end)
                        index = end
                    }
                    text.startsWith("/*", index) -> {
                        var nested = 0
                        var end = index
                        while (end < text.length) {
                            when {
                                text.startsWith("/*", end) -> {
                                    nested++
                                    end += 2
                                }
                                text.startsWith("*/", end) -> {
                                    end += 2
                                    if (--nested == 0) break
                                }
                                else -> end++
                            }
                        }
                        blank(code, index, end)
                        blank(bare, index, end)
                        index = end
                    }
                    text.startsWith("\"\"\"", index) -> index = string(index + 3, raw = true)
                    text[index] == '"' -> index = string(index + 1, raw = false)
                    text[index] == '\'' -> {
                        var end = index + 1
                        while (end < text.length && text[end] != '\'' && text[end] != '\n') {
                            if (text[end] == '\\') end++
                            end++
                        }
                        blank(bare, index + 1, end)
                        index = end + 1
                    }
                    template && text[index] == '{' -> {
                        depth++
                        index++
                    }
                    template && text[index] == '}' -> {
                        if (depth-- == 0) return index + 1
                        index++
                    }
                    else -> index++
                }
            }
            return index
        }

        /** A string's text from [start], its templates' expressions read as code; the index after it. */
        private fun string(start: Int, raw: Boolean): Int {
            var index = start
            var literal = start
            while (index < text.length) {
                when {
                    raw && text.startsWith("\"\"\"", index) -> {
                        blank(bare, literal, index)
                        var end = index + 3
                        while (end < text.length && text[end] == '"') end++
                        return end
                    }
                    !raw && text[index] == '"' -> {
                        blank(bare, literal, index)
                        return index + 1
                    }
                    !raw && text[index] == '\n' -> {
                        blank(bare, literal, index)
                        return index
                    }
                    !raw && text[index] == '\\' -> index += 2
                    text.startsWith("\${", index) -> {
                        blank(bare, literal, index)
                        index = code(index + 2, template = true)
                        literal = index
                    }
                    else -> index++
                }
            }
            blank(bare, literal, index)
            return index
        }
    }

    companion object {
        private val read = ConcurrentHashMap<String, SourceCode>()

        /** [text] read, once for every source that holds it. */
        fun of(text: String): SourceCode = read.computeIfAbsent(text, ::SourceCode)

        /**
         * [text] with its comments blanked, and the same with its strings' and characters' literal
         * text blanked too. A string template's expression stays code, its own strings and comments
         * read as such.
         */
        private fun lex(text: String): Pair<String, String> =
            Lexer(text).lexCode(0, template = false).let { it.code.toString() to it.bare.toString() }

        private val CONSTANT = Regex("""\bconst\s+val\s+(\w+)\s*=\s*"((?:[^"\\$]|\\.)*)"""")
        // The name in a lookahead, so `class object Name` declares both words, as a search for either finds.
        private val TYPE_NAME = Regex("""\b(?:class|object|interface)(?=\s+(\w+))""")
        private val TYPE = Regex("""\b(?:class|interface|object)\s+([A-Z]\w*)""")
        private val OPENING = Regex("""\b(getSharedPreferences|EncryptedSharedPreferences\.create|preferencesDataStore)\(""")
        private val KEY_CALL = Regex(
            """(\.?)\b(get(?:Boolean|Int|Long|Float|String|StringSet|Ids|TimesById)|put(?:Boolean|Int|Long|Float|String|StringSet|Ids|TimesById)|remove|contains)\(""",
        )
        private val DATA_STORE_KEY = Regex("""\b(\w+)PreferencesKey\(""")
        private val EDITOR = Regex("""(?:val|var)\s+(\w+)\s*=\s*(\w+)\.edit\(\)""")
        private val DATABASE = Regex(""""([\w-]+\.db)"""")
        private val MEMBER = Regex("""\b(?:fun|val|var)\s+(?:<[^>]*>\s*)?(\w+)""")
        private val TOP_LEVEL_FUNCTION = Regex(
            """^(?:(?:private|internal|public|inline|suspend)\s+)*fun\s+(?:<[^>]*>\s*)?(\w+)\s*\(""", RegexOption.MULTILINE,
        )
        private val FUNCTION = Regex("""\bfun\s+(?:<[^>]*>\s*)?([\w.]+\.)?(\w+)\s*\(""")
        private val CALL = Regex("""\b([a-z]\w*)\s*\(|(\b\w+)?::([a-z]\w*)\b""")

        /** A function's declaration ending where its name starts: `fun `, `fun <T> `, `fun Type.`. */
        val DECLARING_FUN = Regex("""\bfun\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?$""")
    }
}
