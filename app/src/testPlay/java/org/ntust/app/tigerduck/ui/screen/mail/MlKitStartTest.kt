package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.internal.GmsDocumentScanningDelegateActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.util.fileProviderAuthority
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/** ML Kit runs for a scan, never with the app alone; the library and the merged manifest here are the real ones. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MlKitStartTest {
    private val app = RuntimeEnvironment.getApplication()

    @Test
    fun `nothing of ML Kit starts with the app`() {
        val providers = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PROVIDERS).providers.orEmpty()
        assertEquals(emptyList<String>(), providers.map { it.name }.filter { "mlkit" in it.lowercase() })
        // The list read is the app's own.
        assertEquals(1, providers.count { it.authority == fileProviderAuthority(app) })
    }

    @Test
    fun `it can be asked for again and again, where ML Kit refuses a second start`() {
        repeat(2) { MlKitStart.ensure(app) }
        assertNotNull(GmsDocumentScanning.getClient(GmsDocumentScannerOptions.DEFAULT_OPTIONS))
    }

    @Test
    fun `it is started before the activity a scan returns to, which a new process makes first`() {
        val events = mutableListOf<String>()
        app.registerActivityLifecycleCallbacks(MlKitActivities({ events += "start"; MlKitStart.ensure(app) }))
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks by MlKitActivities({}) {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) { events += "created" }
        })
        Robolectric.buildActivity(Activity::class.java).create()
        assertEquals("not for a page of the app", listOf("created"), events)
        events.clear()
        Robolectric.buildActivity(GmsDocumentScanningDelegateActivity::class.java, Intent()).create(Bundle())
        assertEquals(listOf("start", "created"), events)
    }

    @Test
    fun `the Play build sees to it as the app starts`() {
        DocumentScannerBuild.install(app)
        Robolectric.buildActivity(GmsDocumentScanningDelegateActivity::class.java, Intent()).create(Bundle())
    }

    private val closed = mutableListOf<Boolean>()

    private fun follow() {
        MlKitStart.ensure(app)
        app.registerActivityLifecycleCallbacks(MlKitActivities({}, { closed += it }))
    }

    private fun returnsTo(saved: Bundle? = null) = Robolectric.buildActivity(GmsDocumentScanningDelegateActivity::class.java, Intent()).create(saved)

    private fun ActivityController<*>.finish() {
        get().finish()
        destroy()
    }

    @Test
    fun `the end of the activity a scan returns to is told, over pages that are still there`() {
        follow()
        val page = Robolectric.buildActivity(Activity::class.java).create()
        val scan = returnsTo()
        page.recreate() // for a dark mode, say
        assertEquals(emptyList<Boolean>(), closed)
        scan.finish()
        assertEquals(listOf(true), closed)
        page.finish()
        assertEquals("not for a page of the app", listOf(true), closed)
    }

    @Test
    fun `a page the system took away under the scanner may be on its way back`() {
        follow()
        val page = Robolectric.buildActivity(Activity::class.java).create()
        val scan = returnsTo()
        page.destroy()
        scan.finish()
        assertEquals(listOf(false), closed)
        returnsTo().finish()
        assertEquals("the next scan is over a page that is there", listOf(false, true), closed)
    }

    @Test
    fun `so may every page once the system ended the app`() {
        follow()
        returnsTo(saved = Bundle()).finish()
        assertEquals(listOf(false), closed)
    }
}
