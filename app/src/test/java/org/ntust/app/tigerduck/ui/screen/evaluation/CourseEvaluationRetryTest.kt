package org.ntust.app.tigerduck.ui.screen.evaluation

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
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
import org.robolectric.annotation.Config

/** A form that could not be read says so with a Retry, which reads it again (tigerduck-app#1291). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CourseEvaluationRetryTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a form that failed offers Retry, and shows once it is read`() {
        val demo = DemoEvaluations.parse(CourseEvaluationWandTest.DEMO, "zh")!!
        val model = CourseEvaluations(
            EvaluationPorts(
                reminder = bare(), claims = EvaluationClaims(), memory = bare(), captchaReader = CourseEvaluationWandTest.NoBackend,
                sites = { _, _, _ -> error("the demo reaches no school") }, demoList = demo::list, demoForm = demo::form,
                layoutsKnown = { true }, retrying = { read -> read() }, sleep = {},
            ),
        )
        val signIn = SignInSeries().current
        runBlocking { model.load("B11015000", "not-a-password", signIn) }
        val draft = EvaluationDraft(model.fillable(EvaluationSection.GENERAL).first(), model)
        // The account left as the form was opened: nothing to read it from.
        model.leaveAccount()
        runBlocking { draft.load() }
        assertEquals(EvaluationDraft.Phase.Failed, draft.state.value.phase)

        val phases = mutableListOf<EvaluationDraft.Phase>()
        composeRule.setContent {
            CourseEvaluationFormPage(draft, showsWebMenu = false, onOpenWeb = {}, onBack = {}, onSend = {}, onNewImage = {}, onRetry = {
                // All the view model's load(draft) does.
                runBlocking { draft.load() }
                phases += draft.state.value.phase
            })
        }
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.course_evaluation_load_failed)).assertExists()
        // What kept the form from being read has passed; the page has not asked again by itself.
        composeRule.runOnIdle { runBlocking { model.load("B11015000", "not-a-password", signIn) } }
        assertEquals(EvaluationDraft.Phase.Failed, draft.state.value.phase)
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.action_retry)).performClick()
        composeRule.waitForIdle()

        assertTrue(phases.single() is EvaluationDraft.Phase.Ready)
        assertNotNull(draft.state.value.form)
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.action_retry)).assertDoesNotExist()
    }
}
