package org.ntust.app.tigerduck.ui.screen.informationsystem

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.network.model.PortalCategory
import org.ntust.app.tigerduck.network.model.PortalLink
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A service that does not open, the graduates' leaving form, reads as disabled: its name dimmed to
 * half the secondary text and no arrow, as on the iPhone (tigerduck-app#1181), and no tap.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class InformationSystemRowsTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val transcript = PortalLink(PortalCategory.PERSON_INFO, "Grade History", "https://stuinfosys.ntust.edu.tw/StuScoreQueryServ/")
    private val leavingForm = PortalLink(
        PortalCategory.PERSON_INFO, "Graduates' Leaving Form", "https://StuInfoSys.ntust.edu.tw/SAGraduatesServ/SAGraduates",
    )
    private val software = PortalLink(PortalCategory.RESOURCES, "Campus Software", "https://software.ntust.edu.tw/websoftware/login.aspx")
    private val opened = mutableListOf<String>()

    private fun show(links: List<PortalLink> = listOf(transcript, leavingForm)) {
        composeRule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                InformationSystemContent(
                    state = InformationSystemViewModel.State(
                        items = links,
                        loadState = InformationSystemViewModel.LoadState.Loaded,
                        displayed = links,
                    ),
                    isLoggedIn = true,
                    onRefresh = {},
                    onSearchChange = {},
                    onCategorySelect = {},
                    onOpenLink = { _, url -> opened += url },
                    onOpenSignInSettings = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** The alpha the row draws [name] in. */
    private fun textAlpha(name: String): Float {
        val node = composeRule.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single().layoutInput.style.color.alpha
    }

    private fun arrows() = composeRule.onAllNodesWithTag(PORTAL_LINK_ARROW_TAG, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun `the leaving form is dimmed, has no arrow and opens nothing`() {
        show()

        assertEquals(ContentAlpha.SECONDARY / 2, textAlpha(leavingForm.name), 0.01f)
        assertEquals("only the service that opens carries the arrow", 1, arrows())
        composeRule.onNodeWithText(leavingForm.name).assertIsNotEnabled().performClick()
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun `a service that opens keeps its full colour and arrow, and opens`() {
        show()

        assertEquals(1f, textAlpha(transcript.name), 0.01f)
        composeRule.onNodeWithText(transcript.name).assertIsEnabled().performClick()
        assertEquals(listOf(transcript.url), opened)
    }

    @Test
    fun `a service on the campus network only is read by its name, then says so, and still opens`() {
        show(listOf(transcript, software))

        val mark = composeRule.activity.getString(R.string.information_system_campus_network_only)
        // A content description would be read in place of the name.
        composeRule.onNodeWithText(software.name)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, mark))
            .performClick()
        assertEquals(listOf(software.url), opened)
        composeRule.onNodeWithText(transcript.name).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }
}
