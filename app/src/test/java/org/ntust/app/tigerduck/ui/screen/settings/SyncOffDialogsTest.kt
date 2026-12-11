package org.ntust.app.tigerduck.ui.screen.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.penpal.PenPalPausingSwitch
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.replaceIosArg
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * The question on screen names the switch turned and says every pen pal will be paused, with Turn
 * off the answer that sends (iOS PenPalsOwnSyncOffTests.theQuestionOnScreen); a failure shows the
 * network alert.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SyncOffDialogsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private var on = true
    private val sent = mutableListOf<PenPalPausingSwitch>()
    private var failing = false

    private val question by lazy {
        val series = SignInSeries()
        SyncOffQuestion(
            hasPenPals = { true },
            isLastSharingDevice = { true },
            send = { which, _ ->
                if (failing) throw IOException("offline")
                sent += which
            },
            read = {},
            isOn = { on },
            stores = emptyFlow(),
            currentSignIn = { series.current },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
    }

    @Test
    fun `the question names the switch and turns it off with Turn off`() {
        composeRule.setContent { SyncOffDialogs(question) }
        for ((which, name) in listOf(PenPalPausingSwitch.TIGER_SYNC to R.string.sync_courses_toggle, PenPalPausingSwitch.COURSES to R.string.sync_content_class_table_all)) {
            on = true
            composeRule.runOnIdle { question.set(which, false) { on = it } }

            composeRule.onNodeWithText(string(R.string.sync_off_pen_pals_title).replaceIosArg(1, string(name))).assertExists()
            composeRule.onNodeWithText(string(R.string.sync_off_pen_pals_message)).assertExists()
            composeRule.onNodeWithText(string(R.string.action_turn_off)).performClick()

            composeRule.onNodeWithText(string(R.string.sync_off_pen_pals_message)).assertDoesNotExist()
            assertFalse(on)
        }
        assertEquals(PenPalPausingSwitch.entries, sent)
    }

    @Test
    fun `Cancel keeps the switch on, and a failure shows the network alert`() {
        composeRule.setContent { SyncOffDialogs(question) }
        composeRule.runOnIdle { question.set(PenPalPausingSwitch.COURSES, false) { on = it } }
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()
        composeRule.onNodeWithText(string(R.string.sync_off_pen_pals_message)).assertDoesNotExist()
        assertTrue(on)

        failing = true
        composeRule.runOnIdle { question.set(PenPalPausingSwitch.COURSES, false) { on = it } }
        composeRule.onNodeWithText(string(R.string.action_turn_off)).performClick()
        composeRule.onNodeWithText(string(R.string.error_network_unavailable)).assertExists()
        composeRule.onNodeWithText(string(R.string.action_confirm)).performClick()
        composeRule.onNodeWithText(string(R.string.error_network_unavailable)).assertDoesNotExist()
        assertTrue(on)
    }
}
