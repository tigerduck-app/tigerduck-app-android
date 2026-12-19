package org.ntust.app.tigerduck.evaluation

import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * What became of one post, judged on the list read after it; never on the post's answer alone. As
 * the iPhone's `CourseEvaluationOutcome`.
 */
sealed interface EvaluationOutcome {
    data object Accepted : EvaluationOutcome

    /** Nothing was saved. [captcha] when the only complaint was the code. */
    data class Rejected(val captcha: Boolean) : EvaluationOutcome

    /** It may or may not have been saved: the course is marked unsure and never posted again by itself. */
    data object Unknown : EvaluationOutcome

    /**
     * Never posted: the course's unsure mark did not reach this phone's storage first, so nothing went
     * to the school and the course is as it was. The student may send it again.
     */
    data object NotSent : EvaluationOutcome

    companion object {
        /**
         * Words of a validation line that complains only about the captcha. They stay in the app, not
         * in the rules the backend serves: a complaint read as the captcha's has its answers posted
         * again, so the backend must not be able to widen them.
         */
        private val CAPTCHA_WORDS = listOf("驗證碼", "captcha")

        private val SUMMARY = Regex("""<div class="validation-summary-errors[^"]*">(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
        private val ITEM = Regex("<li>(.*?)</li>", RegexOption.DOT_MATCHES_ALL)
        private val BREAK = Regex("""<br\s*/?>""")
        private val COURSE_FIELD = Regex("""name="courseNo" value="([^"]*)"""")
        private val ALERT = Regex("""\balert\(""")
        private val ERROR_CLASS = Regex("""class="[^"]*(?:alert-danger|alert-error|field-validation-error)""")

        fun judge(
            status: Int,
            location: String?,
            response: String,
            before: Map<String, Boolean>,
            after: EvaluationList,
            courseNo: String,
        ): EvaluationOutcome {
            val afterDone = after.doneByCourse
            if (afterDone.keys != before.keys) return Unknown
            val flipped = afterDone.keys.filter { afterDone[it] != before[it] }
            val toList = status == 302 && location != null && toList(location, after.term)
            if (toList && flipped == listOf(courseNo) && afterDone[courseNo] == true) return Accepted
            val errors = validationErrors(response)
            val rejectedOnForm = status == 200 && errors.isNotEmpty() &&
                response.split("<form action=\"${after.term.submitPath}\"").size == 2 &&
                COURSE_FIELD.findAll(response).map { it.groupValues[1] }.toList() == listOf(courseNo)
            if (flipped.isEmpty() && ((toList && hasMessages(response)) || rejectedOnForm)) {
                return Rejected(
                    captcha = errors.isNotEmpty() && errors.all { line -> CAPTCHA_WORDS.any { line.contains(it, ignoreCase = true) } },
                )
            }
            return Unknown
        }

        /** Whether [location] sends the post back to [term]'s list on the school's own site. */
        private fun toList(location: String, term: EvaluationTerm): Boolean {
            val url = EvaluationTerm.ORIGIN.toHttpUrl().resolve(location) ?: return false
            return url.isHttps && url.host == EvaluationTerm.HOST && url.encodedPath == term.listPath
        }

        /** The lines of the validation summary a rejected post serves its form again with. */
        fun validationErrors(page: String): List<String> {
            val summary = SUMMARY.find(Markup.unixLines(page)) ?: return emptyList()
            return ITEM.findAll(summary.groupValues[1]).flatMap { item ->
                item.groupValues[1].split(BREAK).map(Markup::text)
            }.filter { it.isNotEmpty() }.toList()
        }

        private fun hasMessages(page: String): Boolean =
            validationErrors(page).isNotEmpty() || "\$.notify(" in page || ALERT.containsMatchIn(page) ||
                ERROR_CLASS.containsMatchIn(page)
    }
}
