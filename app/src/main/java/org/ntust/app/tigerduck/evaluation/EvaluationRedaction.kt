package org.ntust.app.tigerduck.evaluation

/**
 * A reported page without the school session's values, the student id or the student's name, as
 * the backend takes it (`docs/api-v4.md`, `POST /course-evaluations/reports`) and as the iPhone's
 * `CourseEvaluationReports.redacted` writes it:
 *
 * - values are an allowlist: a radio's, a checkbox's and a hidden answer field's stay; every other
 *   input is rebuilt with its type, its name and its attribute names, its value empty;
 * - a textarea and a script are rebuilt with attribute names only, the textarea keeping `name` and
 *   the script `src` without its query; every textarea is emptied, and every inline script the
 *   built-in rules do not list; one left open is emptied to the end of the page; scripts go first,
 *   as one may hold a text box's markup in a string;
 * - the anti-forgery tokens and `rn` values of the original page go wherever the page repeats them;
 * - the student id goes in any case, and the name in every spelling: raw, unescaped, decimal and
 *   hexadecimal references.
 *
 * Attributes are read quote-aware: a `>` can sit inside a quoted value.
 */
internal object EvaluationRedaction {
    private val NAME = Regex("""<a href="#" class="nav-link">\s*([^<]*?)\s*</a>""")
    private const val ATTRIBUTES = """(?:[^>"']|"[^"]*"|'[^']*')*"""
    private val SCRIPT = Regex("""(<script\b$ATTRIBUTES>)(.*?)(?:</script\s*>|\z)""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val INPUT = Regex("""<input\b$ATTRIBUTES>""", RegexOption.IGNORE_CASE)
    private val TEXTAREA = Regex("""(<textarea\b$ATTRIBUTES>).*?(?:</textarea\s*>|\z)""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val RN = Regex("""([?&](?:amp;)?rn=)[^&"'\s<>]*""", RegexOption.IGNORE_CASE)
    private val RN_VALUE = Regex("""[?&](?:amp;)?rn=([^&"'\s<>]+)""", RegexOption.IGNORE_CASE)
    private val ATTRIBUTE = Regex("""([^\s=>/"']+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>"']*)))?""")
    private val ANSWER_FIELD = Regex("""qs\[\d+]\.(?:Options\[\d+]\.)?(\w+)""")
    private val PLAIN_ANSWER_FIELDS = setOf("courseNo", "subKind", "givelessonteach")

    /** A session value shorter than this could match the page's other text, and is left alone. */
    private const val SESSION_VALUE_MIN = 8

    /** The name the school's menu shows the student by, the only place its pages hold it; null unless there is exactly one. */
    fun studentName(page: String): String? =
        NAME.findAll(page).map { it.groupValues[1] }.toList().singleOrNull()?.takeIf { it.isNotEmpty() }

    /** [page] redacted; [source], the page as the school served it, names the session values to remove. */
    fun redacted(page: String, studentId: String, name: String, source: String? = null): String {
        val session = sessionValues(source ?: page)
        val known = BuiltInEvaluationRules.rules.form.inlineScripts
        var out = SCRIPT.replace(page) { script ->
            val body = script.groupValues[2]
            opening(script.groupValues[1], keeping = "src") + (if (Markup.collapsed(body) in known) body else "") + "</script>"
        }
        out = INPUT.replace(out) { tag -> input(tag.value) }
        out = TEXTAREA.replace(out) { opening(it.groupValues[1], keeping = "name") + "</textarea>" }
        out = RN.replace(out) { it.groupValues[1] }
        for (value in session) out = out.replace(value, "")
        if (studentId.isNotEmpty()) out = out.replace(studentId, "STUDENT_ID", ignoreCase = true)
        for (spelling in spellings(name)) out = out.replace(spelling, "STUDENT_NAME")
        return out.replace("\u0000", "")
    }

    private fun input(tag: String): String {
        val attributes = attributes(tag)
        val type = attributes.firstOrNull { it.first == "type" }?.second?.lowercase().orEmpty()
        val name = attributes.firstOrNull { it.first == "name" }?.second.orEmpty()
        if (type == "radio" || type == "checkbox" || (type == "hidden" && isAnswerField(name))) return tag
        val others = attributes.map { it.first }.filter { it !in setOf("type", "name", "value") }
        return (listOf("<input", "type=\"$type\"", "name=\"$name\"") + others + "value=\"\">").joinToString(" ")
    }

    /** The anti-forgery tokens and `rn` values a page holds, long enough not to match its other text. */
    private fun sessionValues(page: String): Set<String> {
        val tokens = INPUT.findAll(page).mapNotNull { tag ->
            val attributes = attributes(tag.value)
            if (attributes.none { it.first == "name" && it.second == "__RequestVerificationToken" }) return@mapNotNull null
            attributes.firstOrNull { it.first == "value" }?.second
        }
        val rn = RN_VALUE.findAll(page).map { it.groupValues[1] }
        return (tokens + rn).filter { it.length >= SESSION_VALUE_MIN }.toSet()
    }

    /** The name as written, unescaped, and as decimal and hexadecimal character references. */
    private fun spellings(name: String): List<String> {
        val plain = Markup.text(name)
        val points = plain.codePoints().toArray()
        val decimal = points.joinToString("") { "&#$it;" }
        val hex = points.joinToString("") { "&#x${Integer.toHexString(it)};" }
        val upperHex = points.joinToString("") { "&#x${Integer.toHexString(it).uppercase()};" }
        return listOf(decimal, hex, upperHex, name, plain).filter { it.isNotEmpty() }
    }

    /** An opening tag with its attributes' names only, but for the value of [keeping]; a kept `src` loses its query. */
    private fun opening(tag: String, keeping: String): String {
        val element = tag.drop(1).takeWhile { it.isLetter() }.lowercase()
        val parts = attributes(tag).map { (name, value) ->
            if (name != keeping) return@map name
            val kept = if (keeping == "src") value.takeWhile { it != '?' && it != '#' } else value
            "$name=\"$kept\""
        }
        return "<" + (listOf(element) + parts).joinToString(" ") + ">"
    }

    /** A tag's attributes in order, names lowercased, as a browser reads them. */
    private fun attributes(tag: String): List<Pair<String, String>> {
        val rest = tag.drop(1).dropWhile { !it.isWhitespace() && it != '>' && it != '/' }
        return ATTRIBUTE.findAll(rest).map { match ->
            val value = match.groups[2]?.value ?: match.groups[3]?.value ?: match.groups[4]?.value.orEmpty()
            match.groupValues[1].lowercase() to value
        }.toList()
    }

    private fun isAnswerField(name: String): Boolean {
        val field = ANSWER_FIELD.matchEntire(name)?.groupValues?.get(1) ?: return name in PLAIN_ANSWER_FIELDS
        return field == "OIsChecked" || field in BuiltInEvaluationRules.rules.form.hiddenKeys
    }

    /** The backend's limits: 64 problems of 300 characters, without control or format characters. */
    fun lines(problems: List<String>): List<String> = problems.take(MAX_PROBLEMS).map { problem ->
        val kept = problem.codePoints().filter { point ->
            val type = Character.getType(point)
            type != Character.CONTROL.toInt() && type != Character.FORMAT.toInt()
        }.limit(MAX_PROBLEM_LENGTH.toLong()).toArray()
        String(kept, 0, kept.size)
    }

    private const val MAX_PROBLEMS = 64
    private const val MAX_PROBLEM_LENGTH = 300
}
