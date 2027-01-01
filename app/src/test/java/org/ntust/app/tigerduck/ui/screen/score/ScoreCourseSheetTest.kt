package org.ntust.app.tigerduck.ui.screen.score

import android.app.Application
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.ui.screen.announcements.testSessions
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The app makes this as it starts, and the account's first word reaches it while it is still being made. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ScoreCourseSheetTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `it is made with no course picked`() = runTest { // Which fails for what a view model throws as it starts its work.
        assertNull(ScoreCourseSheet(testSessions(RuntimeEnvironment.getApplication())).pick)
    }
}
