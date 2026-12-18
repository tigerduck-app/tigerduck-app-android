package org.ntust.app.tigerduck.ui.screen.classtable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.SYNC_STATUS_DOT_TAG
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The class table's dot spins for as long as the refresh a pull started runs, on someone else's
 * class table too, whose pull looks their term up again (tigerduck-app 1f3543fc): the dot used to
 * follow the user's own loading alone, so it stayed still through that lookup, and a second pull
 * filled its ring again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ClassTableSyncDotTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun signIn() = ServerStatusTracker.setSignedIn(true)

    @After
    fun signOut() {
        ServerStatusTracker.setSignedIn(false)
        ServerStatusTracker.reset()
    }

    private fun slot() = composeRule.onNodeWithTag(SYNC_STATUS_DOT_TAG)

    private val saysNothing = SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription)

    private val showsPerson = mutableStateOf(true)
    private val personRefreshing = mutableStateOf(false)

    private fun show() {
        composeRule.setContent {
            ClassTableSyncDot(
                isLoading = false,
                showsPerson = showsPerson.value,
                isRefreshingShownPerson = personRefreshing.value,
                syncedAtMs = null,
            )
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `a pull's lookup on someone else's class table spins the dot until it ends`() {
        personRefreshing.value = true
        show()
        slot().assertContentDescriptionEquals(composeRule.activity.getString(R.string.sync_status_syncing))

        personRefreshing.value = false
        composeRule.waitForIdle()
        slot().assert(saysNothing)
    }

    @Test
    fun `back on the user's own class table, a lookup still running spins nothing`() {
        personRefreshing.value = true
        showsPerson.value = false
        show()

        slot().assert(saysNothing)
    }
}
