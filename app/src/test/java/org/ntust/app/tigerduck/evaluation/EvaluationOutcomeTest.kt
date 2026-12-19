package org.ntust.app.tigerduck.evaluation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.evaluation.EvaluationFixtures.list
import org.ntust.app.tigerduck.evaluation.EvaluationFixtures.page

/** A post's outcome is known only from the list read after it, as the iPhone judges it. */
class EvaluationOutcomeTest {

    @Test
    fun `the rejected pages say what was wrong`() {
        assertEquals(listOf("0.圖形驗證碼有誤!"), EvaluationOutcome.validationErrors(page("CourseEvaluationRejectCaptcha")))
        val blank = EvaluationOutcome.validationErrors(page("CourseEvaluationRejectBlank"))
        assertTrue(blank.size > 1 && blank.all { it.endsWith("未填寫!!") })
    }

    @Test
    fun `an outcome is known only from the list after the post`() {
        val before = list()
        val courseNo = "CS9902202"
        val after = before.copy(courses = before.courses.map { if (it.courseNo == courseNo) it.copy(isDone = true, opening = null) else it })
        val listPath = "/JudgeCourseServ/JudgeCourse/ListJudge?x=1"
        fun judge(status: Int, location: String?, response: String, after: EvaluationList) =
            EvaluationOutcome.judge(status, location, response, before.doneByCourse, after, courseNo)

        assertEquals(EvaluationOutcome.Accepted, judge(302, listPath, "", after))
        assertEquals(EvaluationOutcome.Accepted, judge(302, "https://stuinfosys.ntust.edu.tw$listPath", "", after))
        assertEquals(EvaluationOutcome.Unknown, judge(302, "https://example.com$listPath", "", after))
        assertEquals(EvaluationOutcome.Unknown, judge(302, "http://stuinfosys.ntust.edu.tw$listPath", "", after))
        assertEquals(EvaluationOutcome.Unknown, judge(302, listPath, "", before))
        assertEquals(EvaluationOutcome.Rejected(captcha = true), judge(200, null, page("CourseEvaluationRejectCaptcha"), before))
        assertEquals(EvaluationOutcome.Rejected(captcha = false), judge(200, null, page("CourseEvaluationRejectBlank"), before))
        assertEquals(EvaluationOutcome.Unknown, judge(200, null, page("CourseEvaluationRejectCaptcha"), after))
        assertEquals(EvaluationOutcome.Unknown, judge(500, null, "", before))
    }

    @Test
    fun `a list that gained or lost a course says nothing of the post`() {
        val before = list()
        val after = before.copy(courses = before.courses.drop(1))
        assertEquals(
            EvaluationOutcome.Unknown,
            EvaluationOutcome.judge(302, before.term.listPath, "", before.doneByCourse, after, before.courses[1].courseNo),
        )
    }
}
