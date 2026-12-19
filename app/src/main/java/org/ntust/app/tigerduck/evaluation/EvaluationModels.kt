package org.ntust.app.tigerduck.evaluation

/**
 * NTUST's course evaluation (教學評量), as the school's JudgeCourseServ serves it: one list of the
 * term's courses, and one form per course, which the school saves once and offers no way to change.
 * As the iPhone's `CourseEvaluation.swift` (tigerduck-app-android#926).
 */
enum class EvaluationTerm(val raw: String, val listPath: String, val formPath: String, val submitPath: String) {
    MIDTERM(
        "midterm",
        "/JudgeCourseServ/JudgeCourse/ListMidJudge",
        "/JudgeCourseServ/JudgeQuestion/ListMidJudge",
        "/JudgeCourseServ/JudgeQuestion/EditMidJudge",
    ),
    FINAL(
        "final",
        "/JudgeCourseServ/JudgeCourse/ListJudge",
        "/JudgeCourseServ/JudgeQuestion/ListJudge",
        "/JudgeCourseServ/JudgeQuestion/EditJudge",
    );

    companion object {
        const val ORIGIN = "https://stuinfosys.ntust.edu.tw"
        const val HOST = "stuinfosys.ntust.edu.tw"

        /** The term whose list the entry page sent the student to, or null for any other page. */
        fun ofListPath(path: String): EvaluationTerm? = entries.firstOrNull { it.listPath == path }
    }
}

/** The list's four tables, in the order the page lists them. */
enum class EvaluationSection {
    GENERAL,
    LECTURE,
    PROJECT,
    INTERNSHIP,
}

data class EvaluationCourse(
    val courseNo: String,
    val name: String,
    val teacher: String,
    val section: EvaluationSection,
    val isDone: Boolean,
    /** Null once the course is done, or once it is withdrawn: the list then offers no link. */
    val opening: Opening?,
) {
    /** What the list's link posts to open the form. */
    data class Opening(val subKind: String, val givelessonteach: String)

    val isPending: Boolean get() = !isDone && opening != null

    /** Withdrawn in the second drop period: listed unchecked, without a link. */
    val isWithdrawn: Boolean get() = !isDone && opening == null
}

data class EvaluationList(
    val term: EvaluationTerm,
    val courses: List<EvaluationCourse>,
    /** The first table's anti-forgery token, the one the page's own `post()` sends. */
    val token: String,
) {
    val doneByCourse: Map<String, Boolean> get() = courses.associate { it.courseNo to it.isDone }
}

/** What the student picked, by question index: the option position, the checked positions, the text. */
data class EvaluationAnswers(
    val choices: Map<Int, Int> = emptyMap(),
    val checked: Map<Int, Set<Int>> = emptyMap(),
    val texts: Map<Int, String> = emptyMap(),
) {
    fun choosing(question: Int, position: Int?): EvaluationAnswers =
        copy(choices = if (position == null) choices - question else choices + (question to position))

    fun toggling(question: Int, position: Int): EvaluationAnswers {
        val now = checked[question].orEmpty()
        return copy(checked = checked + (question to if (position in now) now - position else now + position))
    }

    fun writing(question: Int, text: String): EvaluationAnswers = copy(texts = texts + (question to text))

    /** Whether [other] changes or drops an answer given here; blank text and no checked option are no answer. */
    fun isReplacedBy(other: EvaluationAnswers): Boolean =
        choices.any { (question, position) -> other.choices[question] != position } ||
            checked.any { (question, positions) -> positions.isNotEmpty() && other.checked[question] != positions } ||
            texts.any { (question, text) -> text.isNotBlank() && other.texts[question] != text }
}

/**
 * A course evaluation page that differs from the ones these readers were written against. Nothing
 * is posted from such a page: the school saves a post once and offers no way to change it.
 */
class EvaluationPageChanged(val problems: List<String>) : Exception("course evaluation page changed")

/** A list of texts as the iPhone's reports write one, `["a", "b"]`, so both apps name a problem alike. */
internal fun quoted(texts: Iterable<String>): String =
    texts.joinToString(", ", "[", "]") { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" }
