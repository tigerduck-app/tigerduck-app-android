package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.penpal.FakePenPalBackend
import org.ntust.app.tigerduck.penpal.PairedPenPal
import org.ntust.app.tigerduck.penpal.PenPalCodeState
import org.ntust.app.tigerduck.penpal.PenPalCodeState.Status
import org.ntust.app.tigerduck.penpal.PenPalPairingFailure
import org.ntust.app.tigerduck.penpal.PenPalRequestModel
import org.ntust.app.tigerduck.penpal.PenPalRequestModel.Step
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

/** The requester's dialogs, as iOS's PenPalPrompts shows them (PenPalPrompts.swift:18-35, 114-161). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PenPalRequestPromptsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application get() = RuntimeEnvironment.getApplication()

    private fun string(id: Int) = app.getString(id)

    private val backend = FakePenPalBackend()

    @Test
    fun `the confirmation names whose code it is, and asks with Accept`() {
        val answers = mutableListOf<PenPalAnswer>()
        var busy by mutableStateOf(false)
        composeRule.setContent { PenPalPrompts(PenPalPrompt.Confirm(OWNER), busy) { answers += it } }

        composeRule.onNodeWithText(string(R.string.pen_pal_add_title)).assertExists()
        composeRule.onNodeWithText("王小明 B11300009").assertExists()
        composeRule.onNodeWithText(string(R.string.pen_pal_accept)).performClick()
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()
        assertEquals(listOf(PenPalAnswer.Invite, PenPalAnswer.Cancel), answers)

        // The invite under way: its answer is waited for.
        composeRule.runOnIdle { busy = true }
        composeRule.onNodeWithText(string(R.string.pen_pal_accept)).assertIsNotEnabled()
        composeRule.onNodeWithText(string(R.string.action_cancel)).assertIsNotEnabled()
    }

    @Test
    fun `the wait offers Cancel alone`() {
        val answers = mutableListOf<PenPalAnswer>()
        composeRule.setContent { PenPalPrompts(PenPalPrompt.Waiting(OWNER), busy = false) { answers += it } }

        composeRule.onNodeWithText(string(R.string.pen_pal_waiting_title)).assertExists()
        composeRule.onNodeWithText("王小明 B11300009").assertExists()
        composeRule.onNodeWithText(string(R.string.pen_pal_accept)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()

        assertEquals(listOf<PenPalAnswer>(PenPalAnswer.Cancel), answers)
    }

    @Test
    fun `a wait whose owner the backend did not name has the title alone`() {
        composeRule.setContent { PenPalPrompts(PenPalPrompt.Waiting(null), busy = false) {} }

        composeRule.onNodeWithText(string(R.string.pen_pal_waiting_title)).assertExists()
        composeRule.onNodeWithText(string(R.string.action_cancel)).assertExists()
    }

    @Test
    fun `each step of the request is its dialog`() {
        val paired = PairedPenPal("0b6f2b0e-52c7-4b0c-9e0f-6a1f4c1d2e3f", OWNER)
        assertEquals(PenPalPrompt.Confirm(OWNER), Step.Confirm(OWNER).prompt)
        assertEquals(PenPalPrompt.Waiting(OWNER), Step.Waiting(OWNER).prompt)
        assertEquals(PenPalPrompt.Paired(paired), Step.Paired(paired).prompt)
        assertEquals(
            PenPalPrompt.Failed(PenPalPairingFailure.FDROID),
            Step.Failed(PenPalPairingFailure.FDROID).prompt,
        )
    }

    @Test
    fun `a pairing code read on F-Droid says pairing is not there, with why`() {
        composeRule.setContent { PenPalPrompts(PenPalPrompt.Failed(PenPalPairingFailure.FDROID), busy = false) {} }

        composeRule.onNodeWithText(string(R.string.sync_fdroid_unavailable_title)).assertExists()
        composeRule.onNodeWithText(string(R.string.sync_fdroid_unavailable_body)).assertExists()
    }

    @Test
    fun `the wait is read every 2 s while the app is in the foreground, and not in the background`() {
        val request = waiting()
        repeat(4) { backend.answer("look $CODE") { PenPalCodeState(Status.ASKED, Instant.EPOCH, null, null) } }
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { PenPalRequestPrompts(request) {} }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        // The look that opened it, then one as the wait shows.
        assertEquals(2, backend.count("look $CODE"))

        composeRule.mainClock.advanceTimeBy(2_000)
        assertEquals(3, backend.count("look $CODE"))

        // Going to the background stops the reads, and leaves nothing.
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        composeRule.mainClock.advanceTimeBy(6_000)
        assertEquals(3, backend.count("look $CODE"))
        assertEquals(0, backend.count("withdraw $CODE"))
        assertEquals(Step.Waiting(OWNER), request.step.value)

        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertEquals(4, backend.count("look $CODE"))
    }

    /** A request at its wait, the code's owner asked. */
    private fun waiting(): PenPalRequestModel {
        val request = PenPalRequestModel(
            backend, blocked = { null }, refresh = {}, naming = { _, _, _ -> },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        backend.answer("look $CODE") { PenPalCodeState(Status.WAITING, Instant.EPOCH, OWNER, null) }
        backend.answer("ask $CODE") { PenPalCodeState(Status.ASKED, Instant.EPOCH, null, null) }
        runBlocking {
            request.opened(CODE, SignInSeries().current)
            request.invite()
        }
        assertEquals(Step.Waiting(OWNER), request.step.value)
        return request
    }

    private companion object {
        const val CODE = "0123456789ABCDEFGHJKMNPQRS"
        val OWNER = PenPalStudent("B11300009", "王小明")
    }
}
