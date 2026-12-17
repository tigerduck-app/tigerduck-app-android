package org.ntust.app.tigerduck.ui.screen.emptyclassroom

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.academic.AcademicCalendar
import org.ntust.app.tigerduck.emptyclassroom.ClassroomUsageService
import org.ntust.app.tigerduck.emptyclassroom.FakeCour01Transport
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.screen.TabHeaderChecks.assertHeaderAtTop
import org.ntust.app.tigerduck.ui.screen.TabHeaderChecks.title
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import org.ntust.app.tigerduck.util.testSignIn
import org.ntust.app.tigerduck.ui.component.SYNC_STATUS_DOT_TAG
import androidx.compose.ui.test.onAllNodesWithTag

/**
 * A lazy list's header whose sync dot comes and goes: the room site is only read signed in. Its ⋮
 * opens the room site's page, as on the iPhone (tigerduck-app#1181), signed out too, but not for the
 * demo account.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class, qualifiers = "en")
class EmptyClassroomHeaderTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val density get() = composeRule.activity.resources.displayMetrics.density
    private fun text(id: Int) = composeRule.activity.getString(id)

    private class Environment(signedIn: Boolean, private val demo: Boolean) : FinderEnvironment {
        override var pickedBuilding: String? = null
        override val signedIn = MutableStateFlow(signedIn)
        override val accountChanges get() = signedIn
        override val coursesChanged = MutableStateFlow(0)
        override val calendarChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        override fun now(): LocalDateTime = LocalDateTime.of(2026, 10, 14, 10, 5)
        override fun calendar() = AcademicCalendar.EMPTY
        override fun account() = "B00015999"
        override fun signIn() = testSignIn()
        override suspend fun courses() = emptyList<Course>()
        override fun credentials() = ClassroomUsageService.Credentials("B00015999", "not-a-password")
        override fun isCurrent(credentials: ClassroomUsageService.Credentials) = true
        override fun isOffline(error: Throwable) = false
        override fun opensWebPage() = !demo
    }

    private val opened = mutableListOf<String>()

    private fun show(signedIn: Boolean, demo: Boolean = false) {
        val service = ClassroomUsageService(FakeCour01Transport(), { _, _ -> true }, {}, { null }, { 0L }, Dispatchers.Unconfined)
        val vm = EmptyClassroomViewModel(service, Environment(signedIn, demo))
        composeRule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                EmptyClassroomScreen(onOpenSignInSettings = {}, onOpenWebPage = { opened += it }, viewModel = vm)
            }
        }
        composeRule.waitForIdle()
    }

    private fun menu() = composeRule.onNodeWithContentDescription(text(R.string.action_more_actions))

    /** The room site's dot slots: shown or not, a slot keeps its place in the header (#882). */
    private fun dots() = composeRule.onAllNodesWithTag(SYNC_STATUS_DOT_TAG).fetchSemanticsNodes().size

    @Test
    fun `signed in, the title sits at the top with the room site's dot and the menu`() {
        show(signedIn = true)
        composeRule.title(text(R.string.feature_empty_classroom)).assertIsDisplayed()
        composeRule.assertHeaderAtTop(text(R.string.feature_empty_classroom), density)
        assertEquals(1, dots())
        menu().assertIsDisplayed()
    }

    @Test
    fun `signed out, the title sits with the menu and no dot`() {
        show(signedIn = false)
        composeRule.title(text(R.string.feature_empty_classroom)).assertIsDisplayed()
        composeRule.assertHeaderAtTop(text(R.string.feature_empty_classroom), density)
        assertEquals(0, dots())
        // Only the labeled Sign in button and the named menu are clickable; the decorative lock icon is not.
        assertEquals(2, composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
        menu().assertIsDisplayed()
    }

    @Test
    fun `the menu opens the room booking site's page`() {
        show(signedIn = true)
        menu().performClick()
        composeRule.onNodeWithText(text(R.string.action_open_in_browser)).performClick()

        assertEquals(listOf(ClassroomUsageService.QUERY_URL), opened)
    }

    @Test
    fun `the demo account has no menu`() {
        show(signedIn = true, demo = true)
        menu().assertDoesNotExist()
    }
}
