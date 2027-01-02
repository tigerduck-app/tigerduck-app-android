package org.ntust.app.tigerduck.crash

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PastExitTest {

    private val app = RuntimeEnvironment.getApplication()

    private fun exit(process: String, reason: Int, atMs: Long) {
        val info = ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder()
            .setProcessName(process).setReason(reason).setTimestamp(atMs).build()
        shadowOf(app.getSystemService(ActivityManager::class.java)).addApplicationExitInfo(info)
    }

    /** The system keeps every process of the app in one history, those a RAR archive was read in among them (`RarService`). */
    @Test
    fun `only the app's own process' exits are its crashes`() {
        exit(app.packageName, ApplicationExitInfo.REASON_ANR, atMs = 1)
        exit("${app.packageName}:rar:org.ntust.app.tigerduck.files.rar.RarService:1", ApplicationExitInfo.REASON_CRASH_NATIVE, atMs = 2)

        assertEquals(listOf(PastExit.Kind.ANR), PastExit.of(app).map { it.kind })
    }
}
