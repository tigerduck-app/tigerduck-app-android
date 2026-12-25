package org.ntust.app.tigerduck.ui.screen.evaluation

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.demo.DemoEvaluations
import org.ntust.app.tigerduck.evaluation.CourseEvaluations
import org.ntust.app.tigerduck.evaluation.EvaluationAnswers
import org.ntust.app.tigerduck.evaluation.EvaluationBackend
import org.ntust.app.tigerduck.evaluation.EvaluationClaims
import org.ntust.app.tigerduck.evaluation.EvaluationDraft
import org.ntust.app.tigerduck.evaluation.EvaluationForm
import org.ntust.app.tigerduck.evaluation.EvaluationPorts
import org.ntust.app.tigerduck.evaluation.EvaluationReport
import org.ntust.app.tigerduck.evaluation.EvaluationSection
import org.ntust.app.tigerduck.evaluation.RulesAnswer
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.bare
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The form page's wand: it fills at once, or asks first when it would replace answers the student gave. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CourseEvaluationWandTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var draft: EvaluationDraft
    private lateinit var form: EvaluationForm
    private lateinit var best: EvaluationAnswers

    @Before
    fun setUp() {
        val demo = DemoEvaluations.parse(DEMO, "zh")!!
        val model = CourseEvaluations(
            EvaluationPorts(
                reminder = bare(), claims = EvaluationClaims(), memory = bare(), captchaReader = NoBackend,
                sites = { _, _, _ -> error("the demo reaches no school") }, demoList = demo::list, demoForm = demo::form,
                layoutsKnown = { true }, retrying = { read -> read() }, sleep = {},
            ),
        )
        draft = runBlocking {
            model.load("B11015000", "not-a-password", SignInSeries().current)
            EvaluationDraft(model.fillable(EvaluationSection.GENERAL).first(), model).also { it.load() }
        }
        form = draft.state.value.form!!
        best = form.bestAnswers("無")
        composeRule.setContent {
            CourseEvaluationFormPage(draft, showsWebMenu = false, onOpenWeb = {}, onBack = {}, onSend = {}, onNewImage = {}, onRetry = {})
        }
    }

    private fun text(@StringRes id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun tapWand() {
        composeRule.onNodeWithContentDescription(text(R.string.a11y_course_evaluation_fill_best)).performClick()
        composeRule.waitForIdle()
    }

    private fun alert() = composeRule.onNodeWithText(text(R.string.course_evaluation_replace_answers_title))

    private val answers get() = draft.state.value.answers

    private val textQuestion get() = form.questions.first { it.kind == EvaluationForm.Kind.TEXT }

    @Test
    fun `on an untouched form the wand fills at once`() {
        tapWand()

        alert().assertDoesNotExist()
        assertEquals(best, answers)
    }

    @Test
    fun `on a form already holding the best answers, or only blank text, the wand fills at once`() {
        composeRule.runOnIdle { draft.answer { it.writing(textQuestion.index, " \n") } }
        tapWand()
        alert().assertDoesNotExist()
        assertEquals(best, answers)

        tapWand()
        alert().assertDoesNotExist()
        assertEquals(best, answers)
    }

    @Test
    fun `text the student typed asks first, and Cancel leaves it`() {
        val typed = EvaluationAnswers(texts = mapOf(textQuestion.index to "Clear slides"))
        composeRule.runOnIdle { draft.answer { typed } }
        tapWand()

        alert().assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.action_cancel)).performClick()
        composeRule.waitForIdle()

        alert().assertDoesNotExist()
        assertEquals(typed, answers)
    }

    @Test
    fun `a choice the student changed asks first, and Replace fills the best answers`() {
        val single = form.questions.first { it.kind == EvaluationForm.Kind.SINGLE }
        val other = single.options.indices.first { it != best.choices[single.index] }
        composeRule.runOnIdle { draft.answer { it.choosing(single.index, other) } }
        tapWand()

        alert().assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.action_replace)).performClick()
        composeRule.waitForIdle()

        alert().assertDoesNotExist()
        assertEquals(best, answers)
    }

    internal object NoBackend : EvaluationBackend {
        override suspend fun readCaptcha(png: ByteArray, signIn: SignIn) = error("not here")
        override suspend fun rules(base: String, etag: String?): RulesAnswer = error("not here")
        override suspend fun report(report: EvaluationReport, signIn: SignIn) = error("not here")
    }

    internal companion object {
        val DEMO = """
            {"courseEvaluations": {
              "courses": [{"courseNo": "CS2008302", "name": "計算機組織與結構", "teacher": "林建宏"}],
              "questions": [
                {"section": "一、課程與教學", "title": "1. 教師授課準備充分。", "options": ["優", "良", "可", "不佳", "差"]},
                {"section": "二、建議", "title": "請寫下您對這門課的建議。"}
              ]
            }}
        """.trimIndent()
    }
}
