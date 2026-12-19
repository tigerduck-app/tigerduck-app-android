package org.ntust.app.tigerduck.evaluation

/**
 * What the school's evaluation pages held when this app's answers were checked against them, as the
 * backend serves it (`GET /v4/course-evaluations/rules`, tigerduck-backend `docs/api-v4.md`). A page
 * with anything else is not posted, and one tap fills only a term with layouts and only questions and
 * scales listed. As the iPhone's `CourseEvaluationRules`; [BuiltInEvaluationRules] is the app's own copy.
 */
data class EvaluationRules(
    val schema: Int,
    val list: ListRules,
    val form: FormRules,
) {
    data class ListRules(
        /** The list's headings in page order, in each language the school serves the page in. */
        val headings: List<List<String>>,
        val headers: List<List<String>>,
        /** The note of a course withdrawn in the second drop period, kept unchecked and without a link. */
        val withdrawnNotes: List<String>,
    )

    data class BestOption(val options: List<String>, val best: String)

    data class BestChecks(val options: List<String>, val checked: List<String>)

    companion object {
        /** The schema these readers were written for; a document of another is not used. */
        const val SCHEMA = 1
    }
}

data class FormRules(
    val scripts: List<String>,
    val inlineScripts: List<String>,
    /** Attributes that check, prefill or reroute what a browser posts; any `on` handler counts too. */
    val checkAttributes: List<String>,
    val formKeys: List<String>,
    val hiddenKeys: List<String>,
    /** Each term's layouts by [EvaluationTerm.raw], as question type and `TitleNo.QuestionNo`. */
    val layouts: Map<String, List<String>>,
    /** The notices of a form, in each language, as the page states them. */
    val notices: List<String>,
    /**
     * Each question by its title, in each language, with the options it shows: one tap fills a
     * form only when every question reads as checked, so a reworded question or a moved scale is
     * answered by hand.
     */
    val questions: Map<String, List<String>>,
    /** The best option of each single choice's option set, by the label each option shows. */
    val bestOptions: List<EvaluationRules.BestOption>,
    /** The options to check of each multiple choice's option set. */
    val bestChecks: List<EvaluationRules.BestChecks>,
    val otherLabels: List<String>,
    /** The school's limit for a text answer, counted as posted: a newline goes out as two characters. */
    val textLimit: Int,
) {
    fun best(of: List<String>): String? = bestOptions.firstOrNull { it.options == of }?.best

    fun checked(of: List<String>): List<String>? = bestChecks.firstOrNull { it.options == of }?.checked

    /**
     * What keeps one tap from filling a form of [term] with these questions and controls: a term
     * without layouts, a question or scale the rules do not list, or an answer under another name.
     */
    fun unknown(
        questions: List<EvaluationForm.Question>,
        controls: List<EvaluationForm.Control>,
        term: EvaluationTerm,
    ): List<String> {
        val unknown = mutableListOf<String>()
        if (layouts[term.raw].isNullOrEmpty()) unknown += "no layouts ${term.raw}"
        for (question in questions) {
            val labels = question.options.map { it.label }
            if (this.questions[question.title] != labels) unknown += "question ${question.title} ${quoted(labels)}"
        }
        for (question in questions) {
            val labels = question.options.map { it.label }
            val known = when (question.kind) {
                EvaluationForm.Kind.SINGLE -> best(labels) != null
                EvaluationForm.Kind.MULTIPLE -> checked(labels) != null
                EvaluationForm.Kind.TEXT -> true
            }
            if (!known) unknown += "no best option in ${quoted(labels)}"
        }
        if (!controls.all(::postsUnderItsAnswerName)) unknown += "answer names"
        return unknown
    }

    /** A layout or notice the rules do not list: neither changes an answer, so it is only reported. */
    fun unseen(questions: List<EvaluationForm.Question>, notices: Set<String>, term: EvaluationTerm): List<String> {
        val layout = questions.joinToString(" ") { question ->
            val type = when (question.kind) {
                EvaluationForm.Kind.SINGLE -> "s"
                EvaluationForm.Kind.MULTIPLE -> "m"
                EvaluationForm.Kind.TEXT -> "t"
            }
            val title = question.fields["TitleNo"].orEmpty().trim(' ', '\t')
            val number = question.fields["QuestionNo"].orEmpty().trim(' ', '\t')
            "$type$title.$number"
        }
        val unseen = mutableListOf<String>()
        if (layout !in layouts[term.raw].orEmpty()) unseen += "layout ${term.raw} $layout"
        if (notices.isEmpty()) unseen += "no notice"
        return unseen + notices.filter { it !in this.notices }.sorted().map { "notice $it" }
    }

    private companion object {
        val OPTION_CHECK = Regex("""qs\[\d+]\.Options\[\d+]\.OIsChecked""")

        /** A checkbox posts under its own option's name, beside a hidden twin of that name; any other answer as `.Value`. */
        fun postsUnderItsAnswerName(control: EvaluationForm.Control): Boolean {
            val question = control.question
            if (control.type == "hidden" || question == null) return true
            if (control.type != "checkbox") return control.name == "qs[$question].Value"
            return control.name.startsWith("qs[$question].") && OPTION_CHECK.matches(control.name)
        }
    }
}
