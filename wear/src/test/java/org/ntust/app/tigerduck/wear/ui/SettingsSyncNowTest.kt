package org.ntust.app.tigerduck.wear.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.MaterialTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.wear.R
import org.ntust.app.tigerduck.wear.data.WatchSnapshot
import org.robolectric.RobolectricTestRunner

/** Settings on the watch asks the phone again when told to, as the Apple Watch's does. */
@RunWith(RobolectricTestRunner::class)
class SettingsSyncNowTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `Sync now asks the phone`() {
        var asked = 0
        rule.setContent {
            MaterialTheme {
                AppScaffold {
                    SettingsListScreen(WatchSnapshot(emptyList(), "#FF3B30", null, loggedIn = false, languageTag = null, quietDays = emptySet()), onPaddingClick = {}, onQrPaddingClick = {}, onSyncNow = { asked++ })
                }
            }
        }
        val label = rule.activity.getString(R.string.watch_settings_sync_now)
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(label))
        rule.onNodeWithText(label).performClick()
        assertEquals(1, asked)
    }
}
