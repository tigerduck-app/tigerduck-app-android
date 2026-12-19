package org.ntust.app.tigerduck.evaluation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.evaluation.EvaluationFixtures.bodies
import org.ntust.app.tigerduck.evaluation.EvaluationFixtures.course
import org.ntust.app.tigerduck.evaluation.EvaluationFixtures.form
import org.ntust.app.tigerduck.evaluation.EvaluationFixtures.page

/** Each form the school served, read, filled and posted as the iPhone does (`CourseEvaluationPagesTests`). */
class EvaluationFormPageTest {

    private fun parse(page: String, english: Boolean = false, rules: EvaluationRules = BuiltInEvaluationRules.rules) =
        EvaluationFormPage.parse(page, EvaluationTerm.FINAL, course(), english, rules)

    @Test
    fun `one tap fills every layout read live in either language`() {
        val cases = listOf(
            "CourseEvaluationFormAEnglish" to true, "CourseEvaluationFormBEnglish" to true, "CourseEvaluationFormDEnglish" to true,
            "CourseEvaluationFormEEnglish" to true, "CourseEvaluationFormE" to false,
            "CourseEvaluationFormFEnglish" to true, "CourseEvaluationFormF" to false,
            "CourseEvaluationFormBZEnglish" to true, "CourseEvaluationFormAZ" to false, "CourseEvaluationFormCEnglish" to true,
            "CourseEvaluationFormGEnglish" to true, "CourseEvaluationFormG" to false,
            "CourseEvaluationFormSpeechEnglish" to true, "CourseEvaluationFormSpeech" to false,
            "CourseEvaluationFormProjectEnglish" to true, "CourseEvaluationFormProject" to false,
        )
        val bests = listOf("5(Agree)", "Never", "5(Excellent)", "5(Good)", "Strongly agree", "5(同意)", "優", "非常同意")
        for ((name, english) in cases) {
            val form = parse(page(name), english)
            assertTrue(name, form.unlisted.isEmpty() && form.hasBestAnswers && form.isEnglish == english)
            val answers = form.bestAnswers(if (english) "None" else "無")
            assertTrue(name, form.isComplete(answers))
            val chosen = form.questions.mapNotNull { q -> answers.choices[q.index]?.let { q.options[it].label } }
            assertTrue(name, chosen.first() in bests)
            if (name.startsWith("CourseEvaluationFormE")) {
                assertEquals(name, if (english) listOf("No(stop here)", "No(stop here)") else listOf("無", "無"), chosen.takeLast(2))
            }
        }
    }

    @Test
    fun `each layout posts what the proof of concept posted`() {
        for (name in listOf("CourseEvaluationFormA", "CourseEvaluationFormB", "CourseEvaluationFormC", "CourseEvaluationFormD")) {
            val expected = bodies(name)
            val form = form(name)
            assertTrue(name, form.unknown.isEmpty() && form.hasCaptcha && form.hasBestAnswers)
            assertEquals(name, expected.best, form.body(form.bestAnswers(""), captcha = "1234"))
            assertEquals(name, expected.bestWithComment, form.body(form.bestAnswers("無"), captcha = "1234"))
        }
    }

    @Test
    fun `a question takes its heading and its group's title`() {
        val form = form("CourseEvaluationFormB")
        val first = form.questions.first()
        assertEquals("1. 這門課我的出缺席狀況是：", first.title)
        assertEquals("一、學生自我評估", first.section)
        assertEquals("從不缺課", first.options.first().value)
        val comment = form.questions.last()
        assertTrue(comment.kind == EvaluationForm.Kind.TEXT && comment.title.startsWith("2. 請寫下您對於修習這門課程"))
        assertEquals("三、建議", comment.section)
    }

    @Test
    fun `an unanswered or badly coded form posts nothing`() {
        val form = form("CourseEvaluationFormA")
        val answers = form.bestAnswers("")
        assertNull(form.body(answers, captcha = null))
        assertNull(form.body(answers, captcha = "12a4"))
        assertNull(form.body(answers, captcha = "12345"))
        assertNull(form.body(answers.choosing(0, null), captcha = "1234"))
        assertNull(form.body(form.bestAnswers("好".repeat(299) + "\n"), captcha = "1234"))
    }

    @Test
    fun `a form that changed is refused`() {
        val page = Markup.unixLines(page("CourseEvaluationFormA"))
        val changes = listOf(
            "<textarea cols=\"20\"" to "<textarea required cols=\"20\"",
            "<script src=\"/JudgeCourseServ/Scripts/jquery-3.3.1.js\"></script>" to
                "<script src=\"/JudgeCourseServ/Scripts/jquery-3.3.1.js\"></script><script src=\"/x.js\"></script>",
            "rows=\"2\" style=\"width: 600px; height: 100px;\">\n" to "rows=\"2\" style=\"width: 600px; height: 100px;\">\n無",
            "name=\"givelessonteach\" value=\"T002\"" to "name=\"givelessonteach\" value=\"T003\"",
            "name=\"captcha\"" to "name=\"code\"",
            "type=\"radio\" value=\"優\" />優" to "type=\"radio\" value=\"優\" />良",
            "<button type=\"submit\"" to "<button type=\"submit\" name=\"go\"",
            "name=\"qs[0].Value\" type=\"radio\" value=\"良\"" to "name=\"qs[0].Other\" type=\"radio\" value=\"良\"",
        )
        for ((old, new) in changes) {
            val changed = page.replace(old, new)
            assertNotEquals(old, page, changed)
            assertThrows(old, EvaluationPageChanged::class.java) { parse(changed) }
        }
    }

    @Test
    fun `a notice the rules do not list is reported and still filled`() {
        val form = parse(page("CourseEvaluationFormA").replace("★特別注意：", "★ Notes:"))
        assertTrue(form.unknown.isEmpty() && form.hasBestAnswers)
        assertEquals(1, form.unlisted.size)
        assertTrue(form.unlisted[0].startsWith("notice ★ Notes:"))
    }

    @Test
    fun `a reworded question or scale is answered by hand`() {
        val changes = listOf(
            "1.教師課前準備與授課內容" to "1.教師課前準備不足",
            // Another scale the app knows, on questions that use this one.
            "type=\"radio\" value=\"可\" />可" to "type=\"radio\" value=\"尚可\" />尚可",
            "id=\"qs_8__Value\" name=\"qs[8].Value\"" to "id=\"qs_8__Value\" name=\"qs[8].Other\"",
        )
        val page = page("CourseEvaluationFormA")
        for ((old, new) in changes) {
            val changed = page.replace(old, new)
            assertNotEquals(old, page, changed)
            val form = parse(changed)
            assertTrue(old, form.unknown.isNotEmpty() && !form.hasBestAnswers)
            assertEquals(old, EvaluationAnswers(), form.bestAnswers("無"))
        }
    }

    @Test
    fun `a form is posted in the language it was asked for and served in`() {
        val chinese = page("CourseEvaluationFormA")
        val english = chinese.replace("ntustLan=en-US", "ntustLan=zh-TW")
        assertFalse(parse(chinese, english = false).isEnglish)
        assertTrue(parse(english, english = true).isEnglish)
        assertThrows(EvaluationPageChanged::class.java) { parse(chinese, english = true) }
        assertThrows(EvaluationPageChanged::class.java) { parse(english, english = false) }
        val both = chinese.replace("</body>", "<a href=\"/JudgeCourseServ/?ntustLan=zh-TW\">中文</a></body>")
        assertThrows(EvaluationPageChanged::class.java) { parse(both) }
        val commented = chinese.replace("</body>", "<!-- <a href=\"/JudgeCourseServ/?ntustLan=zh-TW\"> --></body>")
        assertFalse(parse(commented).isEnglish)
    }

    @Test
    fun `a newline counts twice toward the text limit`() {
        assertEquals(4, EvaluationForm.wireLength("a\nb"))
        assertEquals(4, EvaluationForm.wireLength("a\r\nb"))
        assertEquals(1, EvaluationForm.wireLength("無"))
        assertEquals(1, EvaluationForm.wireLength("😀"))
    }

    @Test
    fun `the shared form encoding matches a browser's`() {
        assertEquals(
            "qs%5B0%5D.Value=%E8%B6%85%E9%81%8E2+%E2%80%93+3%E5%B0%8F%E6%99%82%E4%BB%A5%E4%B8%8B&a+b=x%2Ay~",
            FormEncoding.body(listOf("qs[0].Value" to "超過2 – 3小時以下", "a b" to "x*y~")),
        )
    }
}
