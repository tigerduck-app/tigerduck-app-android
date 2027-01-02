package org.ntust.app.tigerduck.ui.navigation

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.notify.MailMuteRule
import org.ntust.app.tigerduck.mail.notify.MailMuteSettings
import org.ntust.app.tigerduck.ui.screen.mail.MailMuteActions
import org.ntust.app.tigerduck.ui.screen.mail.mailMuteItems
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A link, a widget or a notification that opens another page while a mute rule is being changed on the
 * mail notifications page, a route of its own: the app's navigation ([PageSettingsHost]) has the rule's
 * editor asked first, as any page's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LinkOverEditedMuteRuleTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController
    private var guard: LeaveGuard? = null
    private val actions = MailMuteActions({}, {}, {}, {}, { _, _ -> }, {}, {})
    private val settings = MailMuteSettings(rules = listOf(MailMuteRule("a", MailMuteRule.Field.FROM, MailMuteRule.Operator.IS, "x@example.com")))

    private fun tap(id: Int) {
        rule.onNodeWithText(rule.activity.getString(id)).performClick()
        rule.waitForIdle()
    }

    private fun followLink() {
        rule.runOnIdle {
            nav.followLink(Screen.Home.route, checkNotNull(guard) { "the page has no guard to ask" }, LinkOverlays({}, {}, {}, {}, {})) {
                nav.navigate(Screen.Home.route)
            }
        }
        rule.waitForIdle()
    }

    private fun route() = rule.runOnIdle { nav.currentDestination?.route }

    @Test
    fun `a link waits while a mail rule has changes, and goes once they are discarded`() {
        rule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                PageSettingsHost { navController ->
                    nav = navController
                    guard = LocalLeaveGuard.current
                    NavHost(navController, startDestination = Screen.SchoolMailNotificationSettings.route) {
                        page(Screen.SchoolMailNotificationSettings.route) { LazyColumn { mailMuteItems(settings, enabled = true, actions) } }
                        page(Screen.Home.route) { Text("Home page") }
                    }
                }
            }
        }
        rule.onNodeWithText("x@example.com").performClick()
        rule.onNode(hasSetTextAction() and hasText("x@example.com")).performTextReplacement("y@example.com")
        rule.waitForIdle()

        followLink()
        assertEquals(Screen.SchoolMailNotificationSettings.route, route())
        tap(R.string.action_keep_editing)
        rule.onNode(hasSetTextAction() and hasText("y@example.com")).assertExists()

        followLink()
        tap(R.string.action_discard_changes)
        assertEquals(Screen.Home.route, route())
    }
}
