package org.ntust.app.tigerduck.ui.screen.evaluation

import android.app.Application
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.Account
import org.ntust.app.tigerduck.auth.session.AccountEvent
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.evaluation.CourseEvaluations
import org.ntust.app.tigerduck.evaluation.EvaluationBackend
import org.ntust.app.tigerduck.evaluation.EvaluationClaims
import org.ntust.app.tigerduck.evaluation.EvaluationFixtures
import org.ntust.app.tigerduck.evaluation.EvaluationMemory
import org.ntust.app.tigerduck.evaluation.EvaluationReport
import org.ntust.app.tigerduck.evaluation.RulesAnswer
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.ui.screen.announcements.testSessions
import org.ntust.app.tigerduck.util.bare
import org.ntust.app.tigerduck.util.set
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The evaluation page drops the list of the student who left at once, whatever post of theirs still runs. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CourseEvaluationFollowsTheAccountTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var sessions: AccountSessions
    private val claims = EvaluationClaims()
    private lateinit var page: CourseEvaluationViewModel

    // No read reaches the school here: a post's claims hold every read off.
    private val auth = bare<AuthService>().also { it.set("authState", MutableStateFlow(true)) }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        val context = RuntimeEnvironment.getApplication()
        sessions = testSessions(context)
        sessions.school.signedInFrom(MutableStateFlow(true))
        page = CourseEvaluationViewModel(
            auth, sessions, bare(), EvaluationMemory(context), claims, NoBackend, bare(), bare(), bare(),
        )
    }

    @After
    fun tearDown() {
        page.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    private object NoBackend : EvaluationBackend {
        override suspend fun readCaptcha(png: ByteArray, signIn: SignIn) = error("not here")
        override suspend fun rules(base: String, etag: String?): RulesAnswer = error("not here")
        override suspend fun report(report: EvaluationReport, signIn: SignIn) = error("not here")
    }

    @Test
    fun `a sign-out and a sign-in clear the student's list while a post of theirs still holds its claims`() {
        page.model.apply(EvaluationFixtures.list())
        claims.claim(listOf(EvaluationFixtures.list().courses.first().courseNo))

        sessions.emit(AccountEvent.SignedOut(Account.SCHOOL, SignOutReason.SCHOOL, sessions.school.signIns.current, null))
        sessions.emit(AccountEvent.SignedIn(Account.SCHOOL, byHand = false))
        repeat(5) { dispatcher.scheduler.runCurrent() }

        assertNull(page.model.list)
        assertEquals(CourseEvaluations.State(), page.model.state.value)
        assertTrue("the post still holds its claims", page.model.isBusy)
    }
}
