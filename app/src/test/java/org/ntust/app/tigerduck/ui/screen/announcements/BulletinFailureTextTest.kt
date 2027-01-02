package org.ntust.app.tigerduck.ui.screen.announcements

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A bulletin list that did not load says so in the app's words, and that the network is why only when it is. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BulletinFailureTextTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun show(offline: Boolean) = composeRule.setContent {
        LazyColumn {
            bulletinPlaceholderRow(
                BulletinPlaceholder.FAILED,
                AnnouncementsViewModel.State(loadState = AnnouncementsViewModel.LoadState.Failed(offline)),
                fill = { Modifier },
                onRetry = {},
                onSignIn = {},
            )
        }
    }

    private fun text(id: Int) = composeRule.onNodeWithText(composeRule.activity.getString(id))

    @Test
    fun `no network`() {
        show(offline = true)
        text(R.string.bulletin_load_failed_title).assertExists()
        text(R.string.error_network_unavailable).assertExists()
    }

    @Test
    fun `a refusal`() {
        show(offline = false)
        text(R.string.bulletin_load_failed_title).assertExists()
        text(R.string.error_network_unavailable).assertDoesNotExist()
    }
}
