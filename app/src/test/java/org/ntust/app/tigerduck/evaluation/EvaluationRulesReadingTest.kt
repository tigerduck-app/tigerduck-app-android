package org.ntust.app.tigerduck.evaluation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.evaluation.EvaluationFixtures.course
import org.ntust.app.tigerduck.evaluation.EvaluationFixtures.page

/** How the rules decide what one tap fills, as the iPhone's `CourseEvaluationRulesTests` holds it. */
class EvaluationRulesReadingTest {

    private val builtIn = BuiltInEvaluationRules.rules

    private fun withForm(change: (FormRules) -> FormRules) = builtIn.copy(form = change(builtIn.form))

    private fun parse(page: String, rules: EvaluationRules = builtIn) =
        EvaluationFormPage.parse(page, EvaluationTerm.FINAL, course(), rules = rules)

    @Test
    fun `a layout the rules do not list is reported and still filled when every question is known`() {
        val rules = withForm { it.copy(layouts = mapOf("final" to listOf("s1.1 t2."), "midterm" to emptyList())) }
        val form = parse(page("CourseEvaluationFormA"), rules)
        assertTrue(form.unknown.isEmpty() && form.hasBestAnswers)
        assertEquals(1, form.unlisted.size)
        assertTrue(form.unlisted[0].startsWith("layout final s1.1 s1.2"))
    }

    @Test
    fun `a term without layouts is answered by hand`() {
        val rules = withForm { it.copy(layouts = mapOf("final" to emptyList(), "midterm" to emptyList())) }
        val form = parse(page("CourseEvaluationFormA"), rules)
        assertEquals(listOf("no layouts final"), form.unknown)
        assertFalse(form.hasBestAnswers)
        assertEquals(EvaluationAnswers(), form.bestAnswers("無"))
    }

    @Test
    fun `a rule added on the backend makes a changed form fillable`() {
        val page = page("CourseEvaluationFormA").replace("1.教師課前準備與授課內容", "1.教師課前準備與授課內容充實")
        val before = parse(page)
        assertEquals(listOf("question 1.教師課前準備與授課內容充實 [\"優\", \"良\", \"可\", \"不佳\", \"差\"]"), before.unknown)
        assertFalse(before.hasBestAnswers)
        val rules = withForm { it.copy(questions = it.questions + ("1.教師課前準備與授課內容充實" to listOf("優", "良", "可", "不佳", "差"))) }
        val after = parse(page, rules)
        assertTrue(after.unknown.isEmpty() && after.hasBestAnswers)
    }

    @Test
    fun `a multiple choice is filled with the checks the rules name`() {
        val labels = listOf("講述", "討論", "實作", "其他")
        val question = EvaluationForm.Question(
            index = 0, title = "1. 本課程的教學方式", section = "", kind = EvaluationForm.Kind.MULTIPLE,
            options = labels.map { EvaluationForm.Option(label = it, value = "true") }, hasText = true, fields = emptyMap(),
        )
        val controls = labels.indices.flatMap { position ->
            listOf(
                EvaluationForm.Control("checkbox", "qs[0].Options[$position].OIsChecked", "true", question = 0, position = position),
                EvaluationForm.Control("hidden", "qs[0].Options[$position].OIsChecked", "false", question = 0, position = null),
            )
        }
        fun form(rules: EvaluationRules) = EvaluationForm(
            term = EvaluationTerm.MIDTERM, courseNo = "CC9901101", controls = controls, questions = listOf(question),
            hasCaptcha = false, isEnglish = false, unknown = rules.form.unknown(listOf(question), controls, EvaluationTerm.MIDTERM),
            unseen = emptyList(), rules = rules.form,
        )
        assertFalse(form(builtIn).hasBestAnswers)
        val rules = withForm {
            it.copy(
                bestChecks = listOf(EvaluationRules.BestChecks(labels, listOf("講述", "實作"))),
                layouts = it.layouts + ("midterm" to listOf("m1.1")),
                questions = it.questions + ("1. 本課程的教學方式" to labels),
            )
        }
        val filled = form(rules).bestAnswers("無")
        assertTrue(form(rules).unknown.isEmpty())
        assertEquals(mapOf(0 to setOf(0, 2)), filled.checked)
        assertTrue(form(rules).isComplete(filled))
        val body = form(rules).body(filled, captcha = null)!!
        assertEquals(2, body.split("=true").size - 1)
        assertEquals(4, body.split("=false").size - 1)
    }

    @Test
    fun `an "other" choice needs its reason`() {
        val labels = listOf("講述", "其他")
        val question = EvaluationForm.Question(
            0, "1. 本課程的教學方式", "", EvaluationForm.Kind.MULTIPLE, labels.map { EvaluationForm.Option(it, "true") }, true, emptyMap(),
        )
        val form = EvaluationForm(
            EvaluationTerm.MIDTERM, "CC9901101", emptyList(), listOf(question), false, false, emptyList(), emptyList(), builtIn.form,
        )
        val other = EvaluationAnswers().toggling(0, 1)
        assertFalse(form.isComplete(other))
        assertTrue(form.isComplete(other.writing(0, "實驗")))
        assertFalse(form.isComplete(EvaluationAnswers()))
    }
}
