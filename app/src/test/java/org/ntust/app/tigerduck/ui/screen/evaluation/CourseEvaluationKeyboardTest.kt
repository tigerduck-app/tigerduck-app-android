package org.ntust.app.tigerduck.ui.screen.evaluation

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.demo.DemoEvaluations
import org.ntust.app.tigerduck.evaluation.CourseEvaluations
import org.ntust.app.tigerduck.evaluation.EvaluationClaims
import org.ntust.app.tigerduck.evaluation.EvaluationDraft
import org.ntust.app.tigerduck.evaluation.EvaluationPorts
import org.ntust.app.tigerduck.evaluation.EvaluationSection
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.bare
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

/** The fields at the end of a long form: clear of the keyboard, and the code's brought on screen as it is asked for. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CourseEvaluationKeyboardTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var draft: EvaluationDraft

    @Before
    fun setUp() {
        val demo = DemoEvaluations.parse(DEMO, "zh")!!
        val model = CourseEvaluations(
            EvaluationPorts(
                reminder = bare(), claims = EvaluationClaims(), memory = bare(), captchaReader = CourseEvaluationWandTest.NoBackend,
                sites = { _, _, _ -> error("the demo reaches no school") }, demoList = demo::list, demoForm = demo::form,
                layoutsKnown = { true }, retrying = { read -> read() }, sleep = {},
            ),
        )
        draft = runBlocking {
            model.load("B11015000", "not-a-password", SignInSeries().current)
            EvaluationDraft(model.fillable(EvaluationSection.GENERAL).first(), model).also { it.load() }
        }
        composeRule.runOnUiThread { WindowCompat.setDecorFitsSystemWindows(composeRule.activity.window, false) }
        composeRule.setContent {
            CourseEvaluationFormPage(draft, showsWebMenu = false, onOpenWeb = {}, onBack = {}, onSend = {}, onNewImage = {}, onRetry = {})
        }
    }

    @Test
    fun `the comment at the end scrolls clear of the keyboard`() {
        val decor = composeRule.activity.window.decorView
        val keyboard = decor.height / 2
        composeRule.runOnUiThread {
            val _ = ViewCompat.dispatchApplyWindowInsets(
                decor,
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard))
                    .setVisible(WindowInsetsCompat.Type.ime(), true)
                    .build(),
            )
        }
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(QUESTIONS + 1)

        val field = composeRule.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
        assertTrue("$field over ${decor.height - keyboard}", field.height > 0 && field.bottom <= decor.height - keyboard)
    }

    @Test
    fun `the code's field comes on screen as the form first asks for it`() {
        composeRule.onNodeWithText(text(R.string.course_evaluation_code)).assertDoesNotExist()

        askForCode()

        composeRule.onNodeWithText(text(R.string.course_evaluation_code)).assertIsDisplayed()
    }

    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    /** As a send does when the backend cannot read the school's captcha. */
    private fun askForCode() {
        val image = ByteArrayOutputStream().also {
            Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        @Suppress("UNCHECKED_CAST")
        val state = EvaluationDraft::class.java.getDeclaredField("_state").apply { isAccessible = true }
            .get(draft) as MutableStateFlow<EvaluationDraft.State>
        composeRule.runOnIdle { state.update { it.copy(captchaImage = image) } }
        composeRule.waitForIdle()
    }

    private companion object {
        const val QUESTIONS = 20
        val DEMO = """
            {"courseEvaluations": {
              "courses": [{"courseNo": "CS2008302", "name": "計算機組織與結構", "teacher": "林建宏"}],
              "questions": [
                ${(1..QUESTIONS).joinToString("") { "{\"section\": \"一、課程與教學\", \"title\": \"$it. 教師授課準備充分。\", \"options\": [\"優\", \"良\", \"可\", \"不佳\", \"差\"]}," }}
                {"section": "一、課程與教學", "title": "請寫下您對這門課的建議。"}
              ]
            }}
        """.trimIndent()
    }
}
