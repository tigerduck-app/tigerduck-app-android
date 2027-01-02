package org.ntust.app.tigerduck.update

import android.app.Activity
import android.app.Application
import android.os.Looper
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.testing.FakeAppUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** When the optional update's dialog comes, and comes back. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class UpdateCheckerTest {

    private val app: Application = RuntimeEnvironment.getApplication()
    private val activity = Robolectric.buildActivity(Activity::class.java).get()
    private val play = FakeAppUpdateManager(app).apply { setUpdateAvailable(AVAILABLE) }
    private val prefs = AppPreferences(app)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun `Update now does not bring the dialog back as the app is returned to`() {
        val checker = UpdateChecker(play, prefs)
        checker.maybePromptForUpdate()
        idle()
        assertEquals(AVAILABLE, checker.pendingUpdate.value?.availableVersionCode)

        checker.onUpdateNow(activity)
        checker.resume(activity)
        idle()

        assertNull(checker.pendingUpdate.value)
    }

    @Test
    fun `after Update now the next launch, and a check from Settings, still ask`() {
        val checker = UpdateChecker(play, prefs)
        checker.maybePromptForUpdate()
        idle()
        checker.onUpdateNow(activity)

        checker.checkManually()
        idle()
        assertNotNull(checker.pendingUpdate.value)

        val nextLaunch = UpdateChecker(play, prefs)
        nextLaunch.maybePromptForUpdate()
        idle()
        assertNotNull(nextLaunch.pendingUpdate.value)
    }

    /** The launch and a return to the app each ask; the dialog of the first reply is answered before the second comes. */
    @Test
    fun `a reply that comes after the dialog was answered does not bring it back`() {
        val offer = play.appUpdateInfo.also { idle() }.result
        val answers: List<(UpdateChecker) -> Unit> = listOf({ it.onUpdateNow(activity) }, { it.dismissPrompt() })
        for (answer in answers) {
            val replies = mutableListOf<TaskCompletionSource<AppUpdateInfo>>()
            val slow = object : AppUpdateManager by play {
                override fun getAppUpdateInfo(): Task<AppUpdateInfo> =
                    TaskCompletionSource<AppUpdateInfo>().also { replies += it }.task
            }
            val checker = UpdateChecker(slow, prefs)
            checker.maybePromptForUpdate()
            checker.resume(activity)
            replies[0].setResult(offer)
            idle()
            assertNotNull(checker.pendingUpdate.value)

            answer(checker)
            replies[1].setResult(offer)
            idle()

            assertNull(checker.pendingUpdate.value)
        }
    }

    @Test
    fun `a Play that throws at the question asks nothing at launch`() {
        val broken = object : AppUpdateManager by play {
            override fun getAppUpdateInfo(): Task<AppUpdateInfo> = throw IllegalStateException("broken Play")
        }
        val checker = UpdateChecker(broken, prefs)

        checker.maybePromptForUpdate()

        assertNull(checker.pendingUpdate.value)
    }

    private companion object {
        const val AVAILABLE = 999_999
    }
}
