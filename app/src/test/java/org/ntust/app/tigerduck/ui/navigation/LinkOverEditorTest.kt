package org.ntust.app.tigerduck.ui.navigation

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.notify.MailMuteRule
import org.ntust.app.tigerduck.mail.notify.MailMuteSettings
import org.ntust.app.tigerduck.network.model.SubscriptionRule
import org.ntust.app.tigerduck.penpal.DemoPenPalBlocks
import org.ntust.app.tigerduck.penpal.FakePenPalBackend
import org.ntust.app.tigerduck.penpal.PenPalRequestStore
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.ui.screen.announcements.SubscriptionRuleEditorScreen
import org.ntust.app.tigerduck.ui.screen.mail.MailMuteActions
import org.ntust.app.tigerduck.ui.screen.mail.mailMuteItems
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalReportScreen
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalReportViewModel
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A link, a widget or a notification that opens its page over an editor with changes, in the app's
 * navigation ([PageSettingsHost]): the editor is asked first, and once its changes are discarded, Back
 * from that page brings neither it nor them back, as iOS's closed sheets never do.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h1400dp")
class LinkOverEditorTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController
    private var guard: LeaveGuard? = null

    private fun show(start: String, pages: NavGraphBuilder.() -> Unit) {
        rule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                PageSettingsHost { navController ->
                    nav = navController
                    guard = LocalLeaveGuard.current
                    NavHost(navController, startDestination = start) {
                        pages()
                        page(DETAIL) { Text("The link's page") }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun tap(text: String) {
        rule.onNodeWithText(text).performClick()
        rule.waitForIdle()
    }

    private fun tap(id: Int) = tap(rule.activity.getString(id))

    private fun write(text: String) {
        rule.onNode(hasSetTextAction()).performTextReplacement(text)
        rule.waitForIdle()
    }

    private fun written(text: String) = rule.onNode(hasSetTextAction() and hasText(text))

    private fun followLink(then: () -> Unit = {}) {
        rule.runOnIdle {
            nav.followLink(DETAIL, checkNotNull(guard) { "the page has no guard to ask" }, LinkOverlays({}, {}, {}, {}, {}), then) { nav.navigate(DETAIL) }
        }
        rule.waitForIdle()
    }

    private fun route() = rule.runOnIdle { nav.currentDestination?.route }

    /** With [text] written on [editor]: a link waits, Keep editing keeps both, and discarded, Back from the link's page goes to [under]. */
    private fun assertLinkDiscards(text: String, editor: String, under: String) {
        followLink()
        assertEquals(editor, route())
        tap(R.string.action_keep_editing)
        written(text).assertExists()

        followLink()
        tap(R.string.action_discard_changes)
        assertEquals(DETAIL, route())

        rule.runOnIdle { nav.popBackStack() }
        rule.waitForIdle()
        assertEquals(under, route())
        written(text).assertDoesNotExist()
    }

    @Test
    fun `a mail rule being changed on the notifications page`() {
        val mailPage = Screen.SchoolMailNotificationSettings.route
        val settings = MailMuteSettings(rules = listOf(MailMuteRule("a", MailMuteRule.Field.FROM, MailMuteRule.Operator.IS, "x@example.com")))
        val actions = MailMuteActions({}, {}, {}, {}, { _, _ -> }, {}, {})
        show(mailPage) { page(mailPage) { LazyColumn { mailMuteItems(settings, enabled = true, actions) } } }
        tap("x@example.com")
        write("y@example.com")

        assertLinkDiscards("y@example.com", editor = mailPage, under = mailPage)

        // Opened again, the rule is as it was stored.
        tap("x@example.com")
        written("x@example.com").assertExists()
    }

    @Test
    fun `a pen pal report with text in it`() {
        val store = PenPalRequestStore(
            RuntimeEnvironment.getApplication().getSharedPreferences("pen_pal_requests", 0), FakePenPalBackend(), DemoPenPalBlocks(), { false }, { null }, {},
        )
        val viewModel = PenPalReportViewModel(
            "B11300001", "Lin", store, MutableStateFlow(true), SignInSeries().current, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        show("requests") {
            page("requests") { Text("Requests") }
            page("report") { entry -> PenPalReportScreen(onBack = { nav.popIfTop(entry) }, viewModel) }
        }
        rule.runOnIdle { nav.navigate("report") }
        rule.waitForIdle()
        write("What happened")

        assertLinkDiscards("What happened", editor = "report", under = "requests")
    }

    /** The editor in its page's place, held as SubscriptionSettingsScreen holds it. */
    @Test
    fun `a bulletin rule being changed`() {
        show("rules") {
            page("rules") {
                var editing by remember { mutableStateOf<SubscriptionRule?>(SubscriptionRule(name = "Lectures")) }
                editing?.let {
                    SubscriptionRuleEditorScreen(it, isNew = false, taxonomy = null, onDone = {}, onDelete = null, onCancel = { editing = null })
                }
            }
        }
        write("Talks")
        followLink()
        tap(R.string.action_discard_changes)
        assertEquals(DETAIL, route())
        rule.runOnIdle { nav.popBackStack() }
        rule.waitForIdle()
        written("Talks").assertDoesNotExist()
    }

    /** A class table share link's import, above all. */
    @Test
    fun `what else the link does waits for the answer too, and Keep editing calls it off`() {
        show("rules") {
            page("rules") {
                SubscriptionRuleEditorScreen(SubscriptionRule(name = "Lectures"), isNew = false, taxonomy = null, onDone = {}, onDelete = null, onCancel = {})
            }
        }
        write("Talks")
        var imports = 0
        followLink { imports++ }
        assertEquals("while it asks", 0, imports)
        tap(R.string.action_keep_editing)
        assertEquals("kept", 0, imports)

        followLink { imports++ }
        tap(R.string.action_discard_changes)
        assertEquals(1, imports)
    }

    private companion object {
        const val DETAIL = "detail"
    }
}
