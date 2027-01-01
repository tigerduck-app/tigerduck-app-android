package org.ntust.app.tigerduck.ui.screen.score

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.CourseGrade
import org.ntust.app.tigerduck.data.model.ScoreReport
import org.ntust.app.tigerduck.network.NtustScoreService
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import org.ntust.app.tigerduck.ui.screen.TabHeaderChecks.assertHeaderAtTop
import org.ntust.app.tigerduck.ui.screen.TabHeaderChecks.assertHeaderScrollsAway
import org.ntust.app.tigerduck.ui.screen.TabHeaderChecks.assertRowEndsWith
import org.ntust.app.tigerduck.ui.screen.TabHeaderChecks.assertSitsLeftOf
import org.ntust.app.tigerduck.ui.screen.TabHeaderChecks.title
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.ntust.app.tigerduck.util.testSession
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.ntust.app.tigerduck.ui.component.SYNC_STATUS_DOT_TAG
import androidx.compose.ui.test.onNodeWithTag

/**
 * The scrolling columns' header, which the class table and the library share: the column's first
 * child, ending in the sync dot and the ⋮ here, whose Open in Browser opens the transcript's page on
 * the school's site, as on the iPhone (tigerduck-app#1181), but not for the demo account.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class, qualifiers = "en-w400dp-h500dp")
class ScoreHeaderTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val density get() = composeRule.activity.resources.displayMetrics.density
    private fun text(id: Int) = composeRule.activity.getString(id)

    private val courses = (1..40).map { CourseGrade(term = "1141", code = "CS10$it", name = "Course $it") }

    private fun viewModel(demo: Boolean = false) = ScoreViewModel(
        authState = MutableStateFlow(true),
        accountChanges = MutableStateFlow(true),
        storedStudentId = { "B00015999" },
        storedPassword = { "not-a-password" },
        cachedSnapshot = { null },
        fetchReport = { _, _, _ -> ScoreReport.EMPTY.copy(student = "B00015999", courses = courses) },
        isOnline = { true },
        session = testSession(demo = demo),
        strings = { "string $it" },
        rosterCourses = { emptyList() },
    )

    @Before
    fun signIn() = ServerStatusTracker.setSignedIn(true)

    @After
    fun signOut() = ServerStatusTracker.setSignedIn(false)

    private val opened = mutableListOf<String>()

    private fun show(demo: Boolean = false) {
        val vm = viewModel(demo)
        composeRule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                ScoreScreen(viewModel = vm, signInBanner = {}, onOpenWebPage = { opened += it })
            }
        }
        composeRule.waitForIdle()
    }

    private fun menu() = composeRule.onNodeWithContentDescription(text(R.string.action_more_actions))

    @Test
    fun `the title, sync dot and menu show at the top of the page`() {
        show()
        composeRule.title(text(R.string.feature_score)).assertIsDisplayed()
        // All well, the dot's slot is empty but keeps its place (#882).
        val dot = composeRule.onNodeWithTag(SYNC_STATUS_DOT_TAG).assertIsDisplayed()
        composeRule.assertHeaderAtTop(text(R.string.feature_score), density)
        composeRule.assertSitsLeftOf(dot, menu().assertIsDisplayed())
        composeRule.assertRowEndsWith(menu(), density, targetMargin = 4f)
    }

    @Test
    fun `the menu opens the transcript on the school's site`() {
        show()
        menu().performClick()
        composeRule.onNodeWithText(text(R.string.action_open_in_browser)).performClick()

        assertEquals(listOf(NtustScoreService.SCORE_ROOT_URL), opened)
    }

    @Test
    fun `the demo account has no menu, and the grade scale ends the row`() {
        show(demo = true)
        menu().assertDoesNotExist()
        composeRule.assertRowEndsWith(composeRule.onNodeWithContentDescription(text(R.string.score_grade_scale)), density)
    }

    @Test
    fun `the header scrolls away with the page`() {
        show()
        composeRule.assertHeaderScrollsAway(text(R.string.feature_score), density)
    }
}
