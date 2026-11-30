package org.ntust.app.tigerduck.ui.screen.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.mail.notify.MailMuteSettings
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.ntust.app.tigerduck.shared.AccentGradient
import org.ntust.app.tigerduck.ui.screen.mail.MailMuteActions
import org.ntust.app.tigerduck.ui.screen.mail.mailMuteItems
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What search lists on a page Settings opens (SettingsPageItems.kt) is on that page: each page
 * these tests can lay out shows every item listed for it, as text or as what TalkBack reads. The
 * Storage page's are checked in StorageScreenTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h4000dp")
class SettingsPageItemsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun label(id: Int) = composeRule.activity.getString(id)

    private val everything = SettingsState(schoolSignedIn = true, mailSignedIn = true, librarySignedIn = true, tigerSyncOn = true)

    private fun assertShowsItems(link: SettingsLink, page: @Composable () -> Unit) {
        composeRule.setContent { page() }
        composeRule.waitForIdle()
        val items = SettingsDestination.Link(link).items(everything)
        assertTrue("$link lists nothing", items.isNotEmpty())
        items.flatMap { listOfNotNull(it.section, it.title) }.distinct().forEach { id ->
            val shown = composeRule.onAllNodes(hasText(label(id)) or hasContentDescription(label(id)), useUnmergedTree = true)
            assertTrue("$link does not show ${label(id)}", shown.fetchSemanticsNodes().isNotEmpty())
        }
    }

    @Test
    fun `the notification permission settings show their permissions, the notifications' among them`() {
        assertTrue(SettingsItem(R.string.permission_notifications_name) in SettingsDestination.Link(SettingsLink.NOTIFICATION_PERMISSIONS).items(everything))
        val viewModel = NotificationPermissionSettingsViewModel(SystemPermissions(composeRule.activity.applicationContext))
        assertShowsItems(SettingsLink.NOTIFICATION_PERMISSIONS) { NotificationPermissionSettingsScreen(onBack = {}, viewModel = viewModel) }
    }

    @Test
    fun `display and text size shows its sections and sliders`() = assertShowsItems(SettingsLink.DISPLAY_SIZE) {
        DisplaySizeContent(
            picked = emptyMap(), courseNameScale = 1f, onCommit = { _, _ -> }, onStep = {}, onBack = {}, onNavigateToCourseNameSize = {},
        )
    }

    @Test
    fun `the course name size page shows its sections`() = assertShowsItems(SettingsLink.COURSE_NAME_SIZE) {
        CourseNameSizeContent(persistedScale = 1f, onCommit = {}, onStep = {}, onBack = {})
    }

    @Test
    fun `the accent color page shows its sections and every color by name`() = assertShowsItems(SettingsLink.ACCENT_COLOR) {
        AccentColorPage(
            accent = AccentGradient.color(0x007AFF), followsWallpaper = false, isDark = false,
            onPick = {}, onPickAccent = {}, onPickWallpaper = {},
        )
    }

    @Test
    fun `the app icon page shows every icon by name`() = assertShowsItems(SettingsLink.APP_ICON) { AppIconChoices(AppIcon.DEFAULT) {} }

    @Test
    fun `About's Others shows its links`() = assertShowsItems(SettingsLink.ABOUT_OTHERS) { AboutOthersRows("system") {} }

    @Test
    fun `the mail's notification settings show their mute sections`() = assertShowsItems(SettingsLink.MAIL_NOTIFICATIONS) {
        val actions = MailMuteActions({}, {}, {}, {}, { _, _ -> }, {}, {})
        LazyColumn { mailMuteItems(MailMuteSettings(), enabled = true, actions = actions) }
    }
}
