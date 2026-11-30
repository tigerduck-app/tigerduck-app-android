package org.ntust.app.tigerduck.ui.screen.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.FlashRequests
import org.ntust.app.tigerduck.ui.component.PageSettings
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a tap on one of Settings' search results does. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h2000dp")
class SettingsSearchResultsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun label(id: Int) = composeRule.activity.getString(id)

    @After
    fun dropFlashRequests() = FlashRequests.clear()

    private val links = mutableListOf<SettingsLink>()
    private val pages = mutableListOf<PageSettings>()
    private val reveals = mutableListOf<SettingsRow>()

    private val state = SettingsState(librarySignedIn = true, hasFlipToLibrary = true)

    private fun show(query: String) {
        composeRule.setContent {
            SettingsSearchResults(query, state, onOpenPage = { pages += it }, onOpen = { links += it }) { reveals += it }
        }
    }

    private fun tap(vararg path: Int) {
        composeRule.onNodeWithText(path.joinToString(" › ") { label(it) }).performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun `an item opens the page it is on, not the row's place`() {
        show(label(R.string.permission_notifications_name))
        tap(R.string.settings_section_notifications, R.string.notification_permission_settings_nav_title, R.string.permission_notifications_name)
        assertEquals(listOf(SettingsLink.NOTIFICATION_PERMISSIONS), links)
        assertTrue(reveals.isEmpty() && pages.isEmpty())
    }

    @Test
    fun `a page's storage item opens the page`() {
        show(label(R.string.settings_downloaded_files_moodle))
        tap(
            R.string.settings_section_other_settings, R.string.settings_page_moodle, R.string.settings_storage_title,
            R.string.settings_downloaded_files_moodle,
        )
        assertEquals(listOf(PageSettings.MOODLE), pages)
    }

    @Test
    fun `a row on the root goes back to it, one on a page opens the page`() {
        show(label(R.string.settings_app_icon))
        tap(R.string.settings_section_other_settings, R.string.settings_app_icon)
        assertEquals(listOf(SettingsRow.APP_ICON), reveals)
        assertTrue(links.isEmpty())
    }
}
