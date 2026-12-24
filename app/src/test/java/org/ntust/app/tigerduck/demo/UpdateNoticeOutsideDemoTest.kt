package org.ntust.app.tigerduck.demo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.network.ApiVersionGate
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.ui.screen.update.UpdatePrompts
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The demo never shows the update notice, whatever answer landed; outside it the notice follows the answers. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class UpdateNoticeOutsideDemoTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Before fun openGate() = ApiVersionGate.resetForTesting()

    @After
    fun tearDown() {
        ApiVersionGate.resetForTesting()
        scope.cancel()
    }

    private fun show(school: AccountSession) = composeRule.setContent {
        MaterialTheme {
            UpdatePrompts(tooOldOutsideDemo(school), setupPageShowing = false, openStore = {}) { Text("Another prompt") }
        }
    }

    /** [count] notices, and the prompts that wait for one there only without it. */
    private fun assertNotices(count: Int) {
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("Another prompt").assertCountEquals(1 - count)
        composeRule.onAllNodesWithText("Update Required").assertCountEquals(count)
    }

    @Test
    fun `an answer that lands in the demo shows nothing, and once the demo is left it does`() {
        val school = AccountSession(SignInSeries(), scope)
        show(school)
        school.startDemo(school.signIns.current) {}
        ApiVersionGate.note(BackendError(410, null))
        assertNotices(0)

        school.leaveDemo()
        assertNotices(1)
    }

    @Test
    fun `entering the demo takes the notice down`() {
        val school = AccountSession(SignInSeries(), scope)
        show(school)
        ApiVersionGate.note(BackendError(410, "api_retired"))
        assertNotices(1)

        school.startDemo(school.signIns.current) {}
        assertNotices(0)
    }

    @Test
    fun `a process that starts in the demo shows nothing until it is left`() {
        val school = AccountSession(SignInSeries(demo = true), scope)
        ApiVersionGate.note(BackendError(410, null))
        show(school)
        assertNotices(0)

        school.leaveDemo()
        assertNotices(1)
    }

    @Test
    fun `a second 410 does not bring a closed notice back`() {
        show(AccountSession(SignInSeries(), scope))
        ApiVersionGate.note(BackendError(410, "app_version_retired"))
        assertNotices(1)

        composeRule.onNodeWithText("Got it").performClick()
        ApiVersionGate.note(BackendError(410, "api_retired"))
        assertNotices(0)
    }
}
