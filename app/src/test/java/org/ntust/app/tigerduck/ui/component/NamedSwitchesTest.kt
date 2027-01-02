package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.CalendarEvent
import org.ntust.app.tigerduck.data.model.EventSource
import org.ntust.app.tigerduck.network.model.SubscriptionRule
import org.ntust.app.tigerduck.ui.screen.announcements.RuleRow
import org.ntust.app.tigerduck.ui.screen.announcements.SubscriptionRuleEditorScreen
import org.ntust.app.tigerduck.ui.screen.calendar.EventRow
import org.ntust.app.tigerduck.ui.screen.onboarding.AnalyticsOptInCard
import org.ntust.app.tigerduck.ui.screen.onboarding.PrivacyCheckRow
import org.ntust.app.tigerduck.ui.screen.settings.LanguagePickerRow
import org.ntust.app.tigerduck.ui.screen.settings.LanguageSearchField
import org.ntust.app.tigerduck.ui.screen.settings.LeadTimeRow
import org.ntust.app.tigerduck.ui.screen.settings.SettingsPickerRow
import org.ntust.app.tigerduck.ui.screen.settings.SyncToggleRow
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TalkBack hears what each switch, checkbox and slider is for with its state, in one stop, and
 * which of a list's choices is the picked one.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class, qualifiers = "w400dp-h1200dp")
class NamedSwitchesTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var on by mutableStateOf(false)

    private fun show(content: @Composable () -> Unit) =
        composeRule.setContent { TigerDuckAppTheme(darkTheme = false) { content() } }

    private fun text(id: Int) = composeRule.activity.getString(id)
    private fun role(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    /** The one switch on screen is [name]'s own row: a tap on its text turns it. */
    private fun assertRowIsTheSwitch(name: String) {
        composeRule.onNode(isToggleable()).assert(hasText(name)).assert(role(Role.Switch)).assertIsOff()
        composeRule.onNodeWithText(name).performClick()
        composeRule.onNode(isToggleable()).assertIsOn()
    }

    @Test
    fun `the analytics choice`() {
        show { AnalyticsOptInCard(checked = on, onCheckedChange = { on = it }) }
        assertRowIsTheSwitch(text(R.string.onboarding_analytics_label))
    }

    @Test
    fun `a synced content's switch`() {
        show { SyncToggleRow("Class table", on) { on = it } }
        assertRowIsTheSwitch("Class table")
    }

    @Test
    fun `a holiday's reminder switch`() {
        val holiday = CalendarEvent("h", "National Day", Date(0), EventSource.HOLIDAY.raw)
        show { EventRow(holiday, notifyOnHoliday = on, onNotifyOnHolidayChange = { on = it }) }
        assertRowIsTheSwitch(text(R.string.calendar_holiday_notify_title))
    }

    @Test
    fun `a bulletin rule's switch in its editor`() {
        show {
            SubscriptionRuleEditorScreen(SubscriptionRule(enabled = false), isNew = true, taxonomy = null, onCancel = {}, onDone = {}, onDelete = null)
        }
        assertRowIsTheSwitch(text(R.string.bulletin_rule_editor_enable_toggle))
    }

    @Test
    fun `a bulletin rule's switch and delete button in the list, where the row opens the rule`() {
        var deleted = false
        show { RuleRow(SubscriptionRule(name = "Scholarships", enabled = on), null, onClick = {}, onToggle = { on = !on }, onDelete = { deleted = true }) }

        composeRule.onNode(isToggleable()).assert(hasContentDescription("Scholarships")).performClick()
        composeRule.onNode(isToggleable()).assertIsOn()
        composeRule.onNodeWithContentDescription("${text(R.string.bulletin_rule_delete_action)}, Scholarships").performClick()
        composeRule.runOnIdle { assertEquals(true, deleted) }
    }

    @Test
    fun `a consent box is named for what it consents to, beside the link that opens it`() {
        show { PrivacyCheckRow("Privacy policy", "https://example.com", checked = on, onCheckedChange = { on = it }) }

        composeRule.onNode(isToggleable()).assert(hasContentDescription("Privacy policy")).assertIsOff().performClick()
        composeRule.onNode(isToggleable()).assertIsOn()
    }

    @Test
    fun `a lead time's slider says which one it is, and its time`() {
        show { LeadTimeRow("Before class", "30 min", value = 30f, range = 0f..60f, steps = 11, enabled = true, onValueChange = {}) }

        composeRule.onNodeWithContentDescription("Before class")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "30 min"))
    }

    @Test
    fun `a settings menu says which of its choices is picked`() {
        show { SettingsPickerRow("Open links with", "Chrome", listOf("a" to "Firefox", "b" to "Opera"), selectedKey = "b") {} }
        composeRule.onNodeWithText("Open links with").performClick()

        composeRule.onNodeWithText("Opera").assertIsSelected().assert(role(Role.RadioButton))
        composeRule.onNodeWithText("Firefox").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
    }

    @Test
    fun `a language says whether it is the picked one`() {
        show { LanguagePickerRow("Français", subtitle = "French", selected = true, onClick = {}) }

        composeRule.onNodeWithText("Français").assertIsSelected().assert(role(Role.RadioButton))
    }

    @Test
    fun `the language search is named, and so is what clears it`() {
        var query by mutableStateOf("fr")
        show { LanguageSearchField(query, onQueryChange = { query = it }, placeholder = "Search") }

        composeRule.onNode(hasSetTextAction()).assert(hasContentDescription("Search"))
        composeRule.onNodeWithContentDescription(text(R.string.action_clear_text)).performClick()
        composeRule.runOnIdle { assertEquals("", query) }
        composeRule.onNodeWithText("Search", useUnmergedTree = true).assertDoesNotExist()
    }
}
