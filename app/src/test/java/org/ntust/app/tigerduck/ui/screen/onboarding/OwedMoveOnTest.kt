package org.ntust.app.tigerduck.ui.screen.onboarding

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The page's side of the first-run sign-in's move on, in a real composition: the pager scrolls on
 * once the account shows, the spinner turns until the scroll is over, and a page made again
 * mid-scroll, as an activity a dark-mode switch makes again, finishes the move.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class OwedMoveOnTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** The school's answer, held until the test gives it. */
    private val schoolAnswers = CompletableDeferred<Unit>()

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    /** As the view model's: on the main thread, outliving every page. */
    private val pageScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val signIn = OnboardingSignIn(appScope, pageScope) { _, _, onSignedIn ->
        schoolAnswers.await()
        onSignedIn()
        true
    }

    /** How many times a page started its scroll to the next page. */
    private var moves = 0

    @After
    fun tearDown() {
        appScope.cancel()
        pageScope.cancel()
    }

    /** A page of the wizard: the sign-in page first, then the one after it, as OnboardingScreen moves on. */
    @Composable
    private fun Page() {
        val pager = rememberPagerState(pageCount = { 2 })
        val scope = rememberCoroutineScope()
        val moveOwed by signIn.moveOwed.collectAsStateWithLifecycle()
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), userScrollEnabled = false) { page ->
            Text(if (page == 0) "Sign in" else "Permissions")
        }
        OwedMoveOn(moveOwed, signIn::moveOn) {
            moves++
            scope.launch { pager.animateScrollToPage(1) }
        }
    }

    @Test
    fun `the page scrolls on once the account shows, with the spinner on until the scroll is over`() {
        composeRule.setContent { Page() }
        composeRule.runOnIdle { signIn.start(STUDENT, "made-up-password") }
        composeRule.mainClock.autoAdvance = false

        schoolAnswers.complete(Unit)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        assertTrue("on while the page scrolls on", signIn.busy.value)
        assertEquals(1, moves)

        composeRule.mainClock.autoAdvance = true
        composeRule.onNodeWithText("Permissions").assertIsDisplayed()
        composeRule.runOnIdle {
            assertFalse(signIn.busy.value)
            assertFalse(signIn.moveOwed.value)
            assertEquals("moved on once", 1, moves)
        }
    }

    /** Which page is composed: a new one, with nothing of the last, each time it goes up. */
    private var generation by mutableIntStateOf(0)

    /** The page, made again each time [generation] goes up, as an activity made again makes its page. */
    private fun showPages() = composeRule.setContent { key(generation) { Page() } }

    @Test
    fun `a page made again mid-scroll finishes the move`() {
        showPages()
        composeRule.runOnIdle { signIn.start(STUDENT, "made-up-password") }
        composeRule.mainClock.autoAdvance = false
        schoolAnswers.complete(Unit)
        repeat(3) { composeRule.mainClock.advanceTimeByFrame() }
        assertEquals(1, moves)

        // The page goes with its scroll under way, and a new one is made.
        generation++
        composeRule.mainClock.advanceTimeByFrame()
        assertTrue("still owed once the first page has gone", signIn.moveOwed.value)
        assertTrue("still on", signIn.busy.value)
        composeRule.mainClock.autoAdvance = true

        composeRule.onNodeWithText("Permissions").assertIsDisplayed()
        composeRule.runOnIdle {
            assertFalse(signIn.busy.value)
            assertFalse(signIn.moveOwed.value)
            assertEquals("the new page made the move", 2, moves)
        }
    }

    @Test
    fun `a page made again before the account shows moves on once it does`() {
        showPages()
        composeRule.runOnIdle { signIn.start(STUDENT, "made-up-password") }

        composeRule.runOnIdle { generation++ }
        composeRule.waitForIdle()
        composeRule.runOnIdle { schoolAnswers.complete(Unit) }

        composeRule.onNodeWithText("Permissions").assertIsDisplayed()
        composeRule.runOnIdle {
            assertFalse(signIn.busy.value)
            assertEquals(1, moves)
        }
    }

    private companion object {
        const val STUDENT = "B00000000"
    }
}
