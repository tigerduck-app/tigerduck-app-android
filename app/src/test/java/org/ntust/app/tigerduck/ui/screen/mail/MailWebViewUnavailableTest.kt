package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Application
import android.content.res.Resources
import android.util.AndroidRuntimeException
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A mail whose WebView cannot be made (#834): the system WebView failing to load, as while it is
 * updated under the running app, shows the mail's load failure with Retry instead of crashing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class MailWebViewUnavailableTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(id: Int) = composeRule.activity.getString(id)

    @Test
    fun `a WebView that cannot load shows Retry, and Retry makes it again`() {
        var made = 0
        var loads = false
        composeRule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                MailWebView(
                    document = "<p>Hello</p>",
                    allowedRemoteUrls = emptySet(),
                    linkCount = 0,
                    backgroundColor = 0,
                    onLink = {},
                    createWebView = { context ->
                        made++
                        if (!loads) {
                            throw AndroidRuntimeException(Resources.NotFoundException("failed to redirect ResourcesImpl"))
                        }
                        WebView(context)
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(text(R.string.school_mail_load_failed_title)).assertIsDisplayed()
        assertEquals(1, made)

        loads = true
        composeRule.onNodeWithText(text(R.string.action_retry)).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(text(R.string.school_mail_load_failed_title)).assertDoesNotExist()
        assertEquals(2, made)
    }
}
