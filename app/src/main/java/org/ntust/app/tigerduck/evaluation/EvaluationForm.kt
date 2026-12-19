package org.ntust.app.tigerduck.evaluation

/**
 * One course's answer form as the school served it: every control in page order, for the post to
 * echo, and the questions read from them. As the iPhone's `CourseEvaluationForm`.
 */
data class EvaluationForm(
    val term: EvaluationTerm,
    val courseNo: String,
    val controls: List<Control>,
    val questions: List<Question>,
    val hasCaptcha: Boolean,
    /** Read in English, whose options post English values: it is posted in English too. */
    val isEnglish: Boolean,
    /**
     * What keeps one tap from filling the form; empty on a form of a term with layouts whose
     * questions and scales the rules all list.
     */
    val unknown: List<String>,
    /** The layout or notices the rules do not list, reported without keeping one tap from the form. */
    val unseen: List<String>,
    val rules: FormRules,
) {
    enum class Kind { SINGLE, MULTIPLE, TEXT }

    /** An option: the text it shows, by which the rules know it, and the value it posts. */
    data class Option(val label: String, val value: String)

    data class Question(
        val index: Int,
        val title: String,
        /** The heading of the group the question is in, carried from the group's first question. */
        val section: String,
        val kind: Kind,
        val options: List<Option>,
        /** A comment box, or the box a multiple choice's "other" reason goes in. */
        val hasText: Boolean,
        val fields: Map<String, String>,
    )

    data class Control(
        val type: String,
        val name: String,
        val value: String,
        val question: Int?,
        val position: Int?,
    )

    /** What the backend is told about the form, for the rules to list it. */
    val unlisted: List<String> get() = unknown + unseen

    fun bestChoice(question: Question): Int? {
        if (question.kind != Kind.SINGLE) return null
        val best = rules.best(question.options.map { it.label }) ?: return null
        return question.options.indexOfFirst { it.label == best }.takeIf { it >= 0 }
    }

    fun bestChecked(question: Question): Set<Int>? {
        if (question.kind != Kind.MULTIPLE) return null
        val checked = rules.checked(question.options.map { it.label }) ?: return null
        return question.options.indices.filter { question.options[it].label in checked }.toSet()
    }

    val hasBestAnswers: Boolean
        get() = unknown.isEmpty() &&
            questions.all { it.kind == Kind.TEXT || bestChoice(it) != null || bestChecked(it) != null }

    /**
     * The best option of each choice and [comment] in each comment box, on a form whose questions
     * and scales are known; any other form, whose questions may read the other way round, keeps
     * [answers] as they are.
     */
    fun bestAnswers(comment: String, answers: EvaluationAnswers = EvaluationAnswers()): EvaluationAnswers {
        if (!hasBestAnswers) return answers
        var filled = answers
        for (question in questions) {
            filled = when (question.kind) {
                Kind.SINGLE -> bestChoice(question)?.let { filled.choosing(question.index, it) } ?: filled
                Kind.TEXT -> filled.writing(question.index, comment)
                Kind.MULTIPLE -> bestChecked(question)?.let { filled.copy(checked = filled.checked + (question.index to it)) } ?: filled
            }
        }
        return filled
    }

    fun isComplete(answers: EvaluationAnswers): Boolean = questions.all { question ->
        val text = answers.texts[question.index].orEmpty()
        if (wireLength(text) > rules.textLimit) return@all false
        when (question.kind) {
            Kind.SINGLE -> answers.choices[question.index] != null
            Kind.TEXT -> true
            Kind.MULTIPLE -> {
                val checked = answers.checked[question.index].orEmpty()
                val namesOther = checked.any { question.options[it].label in rules.otherLabels }
                checked.isNotEmpty() && (!namesOther || text.isNotBlank())
            }
        }
    }

    /**
     * The form posted as a browser posts it, every hidden field echoed as served; null while an
     * answer is missing or [captcha] is not the four digits the form asks for (or there when it
     * asks for none).
     */
    fun body(answers: EvaluationAnswers, captcha: String?): String? {
        if (!isComplete(answers) || hasCaptcha != (captcha != null)) return null
        if (captcha != null && !CAPTCHA.matches(captcha)) return null
        val pairs = mutableListOf<Pair<String, String>>()
        for (control in controls) {
            val question = control.question
            if (question == null || control.type == "hidden") {
                pairs += control.name to if (control.name == "captcha") captcha.orEmpty() else control.value
                continue
            }
            when (control.type) {
                "checkbox" -> if (control.position != null && answers.checked[question]?.contains(control.position) == true) {
                    pairs += control.name to control.value
                }
                "radio" -> if (control.position != null && answers.choices[question] == control.position) {
                    val options = questions.firstOrNull { it.index == question }?.options ?: continue
                    pairs += control.name to options[control.position].value
                }
                else -> pairs += control.name to crlf(answers.texts[question].orEmpty())
            }
        }
        return FormEncoding.body(pairs)
    }

    companion object {
        private val CAPTCHA = Regex("[0-9]{4}")

        /** [text]'s length as the school counts it once posted: a newline goes out as `\r\n`. */
        fun wireLength(text: String): Int {
            val unix = text.replace("\r\n", "\n").replace("\r", "\n")
            return unix.codePointCount(0, unix.length) + unix.count { it == '\n' }
        }

        private fun crlf(text: String) = text.replace("\r\n", "\n").replace("\n", "\r\n")
    }
}

/** `application/x-www-form-urlencoded` as a browser writes it: all but RFC 3986's unreserved escaped, a space as `+`. */
internal object FormEncoding {
    private const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.~"

    fun body(fields: List<Pair<String, String>>): String =
        fields.joinToString("&") { (name, value) -> "${encode(name)}=${encode(value)}" }

    fun encode(text: String): String {
        val out = StringBuilder()
        for (byte in text.toByteArray(Charsets.UTF_8)) {
            val char = (byte.toInt() and 0xFF).toChar()
            when {
                char in UNRESERVED -> out.append(char)
                char == ' ' -> out.append('+')
                else -> out.append('%').append("%02X".format(byte.toInt() and 0xFF))
            }
        }
        return out.toString()
    }
}
