package org.ntust.app.tigerduck.ui.screen.emptyclassroom

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.academic.AcademicCalendar
import org.ntust.app.tigerduck.emptyclassroom.ClassroomUsageService
import org.ntust.app.tigerduck.emptyclassroom.FakeCour01Transport
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.ntust.app.tigerduck.util.testSignIn
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/** A pull while the rooms are still being read again says so, as every page that pulls to refresh does. */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class, qualifiers = "en-w400dp-h800dp")
class EmptyClassroomRefreshHintTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val density get() = composeRule.activity.resources.displayMetrics.density
    private fun text(id: Int) = composeRule.activity.getString(id)

    private class Environment : FinderEnvironment {
        override var pickedBuilding: String? = null
        override val signedIn = MutableStateFlow(true)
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
    }

    @Test
    fun `a pull while a pull's read still runs says it is loading`() {
        // Neither the visit's read nor the pull's ever answers, so the pull's stays running.
        val transport = FakeCour01Transport().apply {
            serve(null, CompletableDeferred())
            serve(null, CompletableDeferred())
        }
        val service = ClassroomUsageService(transport, { _, _ -> true }, {}, { null }, { 0L }, Dispatchers.Unconfined)
        val vm = EmptyClassroomViewModel(service, Environment())
        composeRule.setContent {
            TigerDuckAppTheme(darkTheme = false) {
                EmptyClassroomScreen(onOpenSignInSettings = {}, viewModel = vm)
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { vm.refresh() }

        composeRule.onRoot().performTouchInput {
            down(Offset(centerX, 120f * density))
            repeat(20) { moveBy(Offset(0f, 15f * density), delayMillis = 16) }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(text(R.string.refreshing_message)).assertExists()
        composeRule.onRoot().performTouchInput { up() }
    }
}
