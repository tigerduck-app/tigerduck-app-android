package org.ntust.app.tigerduck.ui.screen.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.notify.MailMuteSettings
import org.ntust.app.tigerduck.mail.notify.MailQuietHours
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.ntust.app.tigerduck.shared.AccentGradient
import org.ntust.app.tigerduck.ui.component.FlashScope
import org.ntust.app.tigerduck.ui.component.Flashing
import org.ntust.app.tigerduck.ui.component.FlashRequests
import org.ntust.app.tigerduck.ui.component.PageSettings
import org.ntust.app.tigerduck.ui.haptics.HapticScenario
import org.ntust.app.tigerduck.ui.screen.mail.MailMuteActions
import org.ntust.app.tigerduck.ui.screen.mail.mailMuteItems
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A tapped search result takes the user to what it found and flashes it twice: a root row once the
 * list has scrolled to it, a page's or a sub-page's row, and an item, on the page that opens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp")
class SettingsSearchFlashTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @After
    fun dropFlashRequests() = FlashRequests.clear()

    private fun label(id: Int) = composeRule.activity.getString(id)

    private fun path(vararg ids: Int) = ids.joinToString(" › ") { label(it) }

    /** Whether the row that reads [text], itself or a part of it, flashes now. */
    private fun flashing(text: String) = composeRule.onAllNodes(
        (hasText(text) or hasAnyDescendant(hasText(text))) and SemanticsMatcher.keyIsDefined(Flashing),
    ).fetchSemanticsNodes().isNotEmpty()

    /** Steps the clock for up to [millis], a tenth of a second at a time; whether [text] flashed meanwhile. */
    private fun flashes(text: String, millis: Long = 3_000): Boolean {
        var seen = false
        repeat((millis / 100).toInt()) {
            composeRule.mainClock.advanceTimeBy(100)
            composeRule.waitForIdle()
            seen = seen || flashing(text)
        }
        return seen
    }

    private fun tap(text: String) {
        composeRule.onNodeWithText(text).performClick()
    }

    @Test
    fun `a root row found flashes once the list has scrolled to it`() {
        val appIcon = label(R.string.settings_app_icon)
        val storage = label(R.string.settings_storage_title)
        composeRule.setContent {
            SettingsList(Modifier, SettingsState(), openPage = {}, open = {}, header = { Text("Settings") }, initialQuery = appIcon) { part ->
                if (part == RootPart.OTHER) {
                    Column {
                        SettingsLinkRow(appIcon) {}
                        SettingsLinkRow(storage) {}
                    }
                } else {
                    // Each part taller than the screen, so only the scroll brings Other settings in.
                    Text(part.name, Modifier.height(800.dp))
                }
            }
        }
        composeRule.mainClock.autoAdvance = false
        tap(path(R.string.settings_section_other_settings, R.string.settings_app_icon))
        assertTrue(flashes(appIcon))
        assertFalse(flashing(storage))
    }

    @Test
    fun `a page's row found opens the page and flashes there`() {
        var opened by mutableStateOf<PageSettings?>(null)
        val size = label(SettingsRow.COURSE_NAME_SIZE.title)
        composeRule.setContent {
            Column {
                SettingsSearchResults(size, SettingsState(), onOpenPage = { opened = it }, onOpen = {}, onReveal = {})
                // The page the app opens, in its place.
                if (opened == PageSettings.CLASS_TABLE) SettingsLinkRow(size) {}
            }
        }
        composeRule.mainClock.autoAdvance = false
        tap(path(R.string.settings_section_pages, R.string.feature_class_table, R.string.settings_font_size_title))
        assertTrue(flashes(size))
    }

    @Test
    fun `a sub-page's row found opens the sub-page and flashes there`() {
        var opened by mutableStateOf<SettingsLink?>(null)
        val vibration = label(R.string.vibration_settings_title)
        composeRule.setContent {
            Column {
                SettingsSearchResults(vibration, SettingsState(), onOpenPage = {}, onOpen = { opened = it }, onReveal = {})
                if (opened == SettingsLink.OTHER_SETTINGS) OtherSettingsRows("auto", {}, false, {}, {})
            }
        }
        composeRule.mainClock.autoAdvance = false
        tap(path(R.string.settings_section_other_settings, R.string.vibration_settings_title))
        assertEquals(SettingsLink.OTHER_SETTINGS, opened)
        assertTrue(flashes(vibration))
    }

    @Test
    fun `the notification permission found opens its page and flashes its row`() {
        var opened by mutableStateOf<SettingsLink?>(null)
        val permission = label(R.string.permission_notifications_name)
        val viewModel = NotificationPermissionSettingsViewModel(SystemPermissions(composeRule.activity.applicationContext))
        composeRule.setContent {
            if (opened == SettingsLink.NOTIFICATION_PERMISSIONS) {
                NotificationPermissionSettingsScreen(onBack = {}, viewModel = viewModel)
            } else {
                SettingsSearchResults(permission, SettingsState(), onOpenPage = {}, onOpen = { opened = it }, onReveal = {})
            }
        }
        composeRule.mainClock.autoAdvance = false
        tap(path(R.string.settings_section_notifications, R.string.notification_permission_settings_nav_title, R.string.permission_notifications_name))
        assertTrue(flashes(permission))
        assertFalse(flashing(label(R.string.permission_exact_alarm_name)))
    }

    /** The tops of the rows reading [text] that flash now. */
    private fun flashingTops(text: String) = composeRule.onAllNodes(
        (hasText(text) or hasAnyDescendant(hasText(text))) and SemanticsMatcher.keyIsDefined(Flashing),
    ).fetchSemanticsNodes().map { it.boundsInRoot.top }

    @Test
    fun `the widgets' text size found flashes the widgets' slider, not the app's of the same name`() {
        var opened by mutableStateOf<SettingsLink?>(null)
        val textSize = label(R.string.settings_display_size_text)
        composeRule.setContent {
            if (opened == SettingsLink.DISPLAY_SIZE) {
                DisplaySizeContent(emptyMap(), 1f, { _, _ -> }, {}, {}, {})
            } else {
                SettingsSearchResults(textSize, SettingsState(), onOpenPage = {}, onOpen = { opened = it }, onReveal = {})
            }
        }
        composeRule.mainClock.autoAdvance = false
        tap(
            path(
                R.string.settings_section_appearance, R.string.settings_display_size_title, R.string.settings_display_size_widget_section,
                R.string.settings_display_size_text,
            ),
        )
        val tops = mutableSetOf<Float>()
        repeat(30) {
            composeRule.mainClock.advanceTimeBy(100)
            composeRule.waitForIdle()
            tops += flashingTops(textSize)
        }
        val widgets = composeRule.onNodeWithText(label(R.string.settings_display_size_widget_section)).fetchSemanticsNode().boundsInRoot.top
        assertTrue("nothing flashed", tops.isNotEmpty())
        assertTrue("the app's slider flashed: $tops, the widgets' section at $widgets", tops.all { it > widgets })
    }

    @Test
    @Config(qualifiers = "w400dp-h480dp")
    fun `an item below the fold of a lazy page is scrolled to and flashed, with no scroll of the user's`() {
        var opened by mutableStateOf<SettingsLink?>(null)
        val size = label(R.string.settings_font_size_title)
        composeRule.setContent {
            if (opened == SettingsLink.DISPLAY_SIZE) {
                DisplaySizeContent(emptyMap(), 1f, { _, _ -> }, {}, {}, {})
            } else {
                SettingsSearchResults(size, SettingsState(), onOpenPage = {}, onOpen = { opened = it }, onReveal = {})
            }
        }
        composeRule.mainClock.autoAdvance = false
        tap(path(R.string.settings_section_appearance, R.string.settings_display_size_title, R.string.settings_font_size_title))
        // The page's first frame: opened at its top, the row is past the bottom of the screen, not
        // even laid out.
        composeRule.mainClock.advanceTimeByFrame()
        assertTrue(composeRule.onNodeWithText(label(R.string.settings_font_size_preview_section)).isDisplayed())
        assertTrue(composeRule.onAllNodesWithText(size).fetchSemanticsNodes().isEmpty())
        assertTrue(flashes(size))
        composeRule.onNodeWithText(size).assertIsDisplayed()
    }

    /**
     * Asks for [text] as a result would, then [opens] the page, and whether a node that reads it, as
     * text or aloud, flashed within 1.5 s.
     */
    private fun asked(text: String, opens: () -> Unit = {}): Boolean {
        FlashRequests.request(text)
        opens()
        var seen = false
        repeat(15) {
            composeRule.mainClock.advanceTimeBy(100)
            composeRule.waitForIdle()
            seen = seen || composeRule.onAllNodes(
                (hasText(text) or hasAnyDescendant(hasText(text)) or hasContentDescription(text)) and SemanticsMatcher.keyIsDefined(Flashing),
            ).fetchSemanticsNodes().isNotEmpty()
        }
        return seen
    }

    @Test
    fun `the accent's swatches flash around their circle, the custom gradient's too`() {
        composeRule.setContent {
            AccentColorPage(
                accent = AccentGradient.color(0x007AFF), followsWallpaper = false, isDark = false,
                onPick = {}, onPickAccent = {}, onPickWallpaper = {},
            )
        }
        composeRule.mainClock.autoAdvance = false
        assertTrue(asked(label(R.string.color_name_pink)))
        assertTrue(asked(label(R.string.settings_accent_gradient_custom)))
    }

    @Test
    fun `the resets of display size and of the course name's size flash, and the latter's buttons`() {
        var page by mutableStateOf<SettingsLink?>(null)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            when (page) {
                SettingsLink.DISPLAY_SIZE -> DisplaySizeContent(emptyMap(), 1f, { _, _ -> }, {}, {}, {})
                SettingsLink.COURSE_NAME_SIZE -> CourseNameSizeContent(1f, {}, {}) {}
                else -> Unit
            }
        }
        val reset = label(R.string.settings_font_size_reset_button)
        // Display size's is past the bottom of the screen: the page goes down to it.
        assertTrue(asked(reset) { page = SettingsLink.DISPLAY_SIZE })
        assertTrue(asked(reset) { page = SettingsLink.COURSE_NAME_SIZE })
        assertTrue(asked(label(R.string.settings_font_size_picker_section)))
    }

    /** Whether, asked for [text] in [scope], a node reading it flashed within 1.5 s, and where they were. */
    private fun askedIn(text: String, scope: Any): List<Float> {
        FlashRequests.request(text, scope)
        val tops = mutableListOf<Float>()
        repeat(15) {
            composeRule.mainClock.advanceTimeBy(100)
            composeRule.waitForIdle()
            tops += flashingTops(text)
        }
        return tops
    }

    @Test
    fun `a vibration scenario's strength flashes in that scenario's card only`() {
        val (first, second) = HapticScenario.tunable.take(2)
        composeRule.setContent {
            Column {
                for (scenario in listOf(first, second)) {
                    FlashScope(scenario.labelRes) { ScenarioCard(label(scenario.labelRes), 60, 20, {}, {}, { _, _ -> }, {}) }
                }
            }
        }
        composeRule.mainClock.autoAdvance = false
        val strength = label(R.string.vibration_settings_section_strength_pct)
        val tops = askedIn(strength, second.labelRes)
        val secondTop = composeRule.onNodeWithText(label(second.labelRes)).fetchSemanticsNode().boundsInRoot.top
        assertTrue("nothing flashed", tops.isNotEmpty())
        assertTrue("the first card's flashed", tops.all { it > secondTop })
        assertTrue(askedIn(label(R.string.vibration_settings_revert), first.labelRes).isNotEmpty())
    }

    @Test
    fun `quiet hours' start, end and repeat flash in their card`() {
        val actions = MailMuteActions({}, {}, {}, {}, { _, _ -> }, {}, {})
        val quiet = MailMuteSettings(quietHours = MailQuietHours(enabled = true))
        composeRule.setContent { LazyColumn { mailMuteItems(quiet, enabled = true, actions = actions) } }
        composeRule.mainClock.autoAdvance = false
        for (control in listOf(R.string.school_mail_quiet_hours_start, R.string.school_mail_quiet_hours_end, R.string.school_mail_quiet_hours_days)) {
            assertTrue(label(control), askedIn(label(control), R.string.school_mail_quiet_hours).isNotEmpty())
        }
    }

    @Test
    fun `the sign-in row asked for flashes with the same flash`() {
        var highlight by mutableStateOf(false)
        var consumed = 0
        composeRule.setContent {
            AccountRow(
                title = "School", isLoggedIn = false, subtitle = null, isLoggingIn = false, onLogin = {}, onLogout = {},
                actionMinWidth = 80.dp, highlight = highlight,
                onHighlightConsumed = {
                    consumed++
                    highlight = false
                },
            )
        }
        composeRule.mainClock.autoAdvance = false
        highlight = true
        assertTrue(flashes("School", millis = 1_500))
        assertEquals(1, consumed)
    }
}
