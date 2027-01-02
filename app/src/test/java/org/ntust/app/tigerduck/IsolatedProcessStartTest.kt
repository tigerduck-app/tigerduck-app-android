package org.ntust.app.tigerduck

import android.app.Application
import android.content.res.Configuration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowProcess
import javax.inject.Inject

/**
 * The app in the isolated process a RAR archive is read in (`RarService`), where Android creates the
 * [Application] too. None of the app's data is there to read, and nothing of the account may be.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(application = Application::class)
class IsolatedProcessStartTest {

    private val ownUid = android.os.Process.myUid()

    @After
    fun backToTheAppsOwnProcess() = ShadowProcess.setUid(ownUid)

    /**
     * The app is given no Context here, so whatever reached for one, its files, its preferences,
     * Firebase or WorkManager, would throw; and Hilt built nothing if nothing is injected.
     */
    @Test
    fun `it starts nothing there, and injects nothing`() {
        ShadowProcess.setUid(99_001)
        val app = TigerDuckApp()

        app.onCreate()
        app.onConfigurationChanged(Configuration())

        val injected = TigerDuckApp::class.java.declaredFields.filter { it.isAnnotationPresent(Inject::class.java) }
        assertTrue("${injected.size}", injected.size > 20)
        assertEquals(emptyList<String>(), injected.filter { it.isAccessible = true; it.get(app) != null }.map { it.name })
    }
}
