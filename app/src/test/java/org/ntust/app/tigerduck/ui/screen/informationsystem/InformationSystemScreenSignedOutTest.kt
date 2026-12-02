package org.ntust.app.tigerduck.ui.screen.informationsystem

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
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
 * Signed-out Information System screen (#719): shows a labelled Sign in button
 * under the sign-in message and no unnamed clickable lock icon.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class InformationSystemScreenSignedOutTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(id: Int) = composeRule.activity.getString(id)

    @Test
    fun `signed out shows the sign in button and invokes onOpenSignInSettings with no unnamed clickable icon`() {
        var openedSignIn = 0
        composeRule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                InformationSystemContent(
                    state = InformationSystemViewModel.State(),
                    isLoggedIn = false,
                    onRefresh = {},
                    onSearchChange = {},
                    onCategorySelect = {},
                    onOpenLink = { _, _ -> },
                    onOpenSignInSettings = { openedSignIn++ },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(text(R.string.common_not_signed_in)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.common_sign_in_required_feature)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.onboarding_sign_in_button))
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, openedSignIn)

        val unnamedClickables = composeRule.onAllNodes(hasClickAction())
            .fetchSemanticsNodes()
            .filter { node ->
                val hasText = SemanticsProperties.Text in node.config &&
                    node.config[SemanticsProperties.Text].any { it.text.isNotBlank() }
                val hasDesc = SemanticsProperties.ContentDescription in node.config &&
                    node.config[SemanticsProperties.ContentDescription].any { it.isNotBlank() }
                !hasText && !hasDesc
            }
        assertEquals("no unnamed clickable icon button should exist", 0, unnamedClickables.size)
    }
}
