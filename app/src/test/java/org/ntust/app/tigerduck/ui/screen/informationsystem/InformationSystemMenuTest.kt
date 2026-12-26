package org.ntust.app.tigerduck.ui.screen.informationsystem

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.network.NtustPortalService
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The page's ⋮ opens the portal page the list is read from, as on the iPhone (tigerduck-app#1181). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class InformationSystemMenuTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(id: Int) = composeRule.activity.getString(id)
    private val opened = mutableListOf<String>()

    private fun show(webPage: String?) {
        composeRule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                InformationSystemContent(
                    state = InformationSystemViewModel.State(loadState = InformationSystemViewModel.LoadState.Loaded),
                    isLoggedIn = webPage != null,
                    onRefresh = {},
                    onSearchChange = {},
                    onCategorySelect = {},
                    onOpenLink = { _, url -> opened += url },
                    onOpenSignInSettings = {},
                    webPage = webPage,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun menu() = composeRule.onNodeWithContentDescription(text(R.string.action_more_actions))

    @Test
    fun `Open in Browser opens the portal's page`() {
        show(webPage = NtustPortalService.PORTAL_URL_EN)

        menu().performClick()
        composeRule.onNodeWithText(text(R.string.action_open_in_browser)).performClick()

        assertEquals(listOf(NtustPortalService.PORTAL_URL_EN), opened)
    }

    @Test
    fun `with no page to open there is no menu`() {
        show(webPage = null)

        menu().assertDoesNotExist()
    }

    @Test
    fun `the page opened is the portal's in the language the list is read in`() {
        assertEquals(NtustPortalService.PORTAL_URL_EN, portalPage(english = true))
        assertEquals(NtustPortalService.PORTAL_URL_ZH, portalPage(english = false))
    }
}
