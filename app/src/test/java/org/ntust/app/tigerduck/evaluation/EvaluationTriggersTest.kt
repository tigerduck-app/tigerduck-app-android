package org.ntust.app.tigerduck.evaluation

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.ui.screen.evaluation.dotTab
import org.ntust.app.tigerduck.ui.screen.evaluation.evaluationDotShows
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The automatic check a moment after each start and return to the foreground, and where the dot goes. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class EvaluationTriggersTest {

    private val checked = mutableListOf<SignIn>()
    private val signIn = SignInSeries().current

    @Test
    fun `a return to the foreground checks once the app has settled, and a trip away first checks nothing`() = runTest {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        EvaluationTriggers { checked += it }.start(backgroundScope, { signIn }, owner.lifecycle)
        owner.lifecycle.currentState = Lifecycle.State.STARTED
        advanceTimeBy(EvaluationTriggers.SETTLE_MS - 1)
        runCurrent()
        assertEquals(0, checked.size)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf(signIn), checked)

        owner.lifecycle.currentState = Lifecycle.State.CREATED
        owner.lifecycle.currentState = Lifecycle.State.STARTED
        advanceTimeBy(EvaluationTriggers.SETTLE_MS / 2)
        owner.lifecycle.currentState = Lifecycle.State.CREATED
        advanceTimeBy(EvaluationTriggers.SETTLE_MS)
        runCurrent()
        assertEquals(1, checked.size)
    }

    @Test
    fun `each refusal of the stored password and its end are handed on, whichever page asked for the sign-in`() = runTest {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        val refusals = MutableStateFlow<Long?>(null)
        val refused = mutableListOf<Pair<Long?, SignIn>>()
        EvaluationTriggers(refusals, { at, by -> refused += at to by }) { checked += it }.start(backgroundScope, { signIn }, owner.lifecycle)
        runCurrent()
        assertEquals(listOf<Long?>(null), refused.map { it.first })
        refusals.value = 5L
        runCurrent()
        refusals.value = null
        runCurrent()
        refusals.value = 9L
        runCurrent()
        assertEquals(listOf(null to signIn, 5L to signIn, null to signIn, 9L to signIn), refused)
    }

    @Test
    fun `the dot goes out by itself once its result is 3 days old, though nothing reads the list again`() = runTest {
        val start = 1_700_000_000_000L
        val check = MutableStateFlow<EvaluationCheck?>(EvaluationCheck(EvaluationCheck.Outcome.Pending(1), start))
        val signedIn = MutableStateFlow(true)
        val shown = mutableListOf<Boolean>()
        backgroundScope.launch { evaluationDotShows(check, signedIn) { start + testScheduler.currentTime }.collect { shown += it } }
        advanceTimeBy(3 * 24 * 60 * 60 * 1000L - 1)
        runCurrent()
        assertEquals(listOf(true), shown)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf(true, false), shown)

        check.value = EvaluationCheck(EvaluationCheck.Outcome.Pending(1), start + testScheduler.currentTime)
        runCurrent()
        signedIn.value = false
        runCurrent()
        assertEquals(listOf(true, false, true, false), shown)
    }

    @Test
    fun `the dot goes on the evaluation's own tab when the tab bar has it, on More otherwise`() {
        assertEquals(AppFeature.MORE, dotTab(listOf(AppFeature.HOME, AppFeature.CLASS_TABLE, AppFeature.MORE)))
        assertEquals(AppFeature.COURSE_EVALUATION, dotTab(listOf(AppFeature.HOME, AppFeature.COURSE_EVALUATION, AppFeature.MORE)))
    }
}
