package org.ntust.app.tigerduck.evaluation

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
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
    fun `the dot goes on the evaluation's own tab when the tab bar has it, on More otherwise`() {
        assertEquals(AppFeature.MORE, dotTab(listOf(AppFeature.HOME, AppFeature.CLASS_TABLE, AppFeature.MORE)))
        assertEquals(AppFeature.COURSE_EVALUATION, dotTab(listOf(AppFeature.HOME, AppFeature.COURSE_EVALUATION, AppFeature.MORE)))
    }
}
