package org.ntust.app.tigerduck.files.rar

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.content.pm.ServiceInfo
import android.os.Process
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowProcess
import java.io.File

/** The process a RAR archive is read in: on its own, and with nothing of the app's in it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class RarServiceTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun service(): ServiceInfo =
        context.packageManager.getServiceInfo(ComponentName(context, RarService::class.java), 0)

    @Test
    fun `it is isolated, in a process of its own, and no other app's to bind`() {
        val service = service()

        assertTrue("isolatedProcess", service.flags and ServiceInfo.FLAG_ISOLATED_PROCESS != 0)
        assertFalse("exported", service.exported)
        assertEquals("${context.packageName}:rar", service.processName)
        // Nor one isolated process shared with other apps' services.
        assertEquals(0, service.flags and ServiceInfo.FLAG_ALLOW_SHARED_ISOLATED_PROCESS)
    }

    /**
     * A provider starts with its process, before the app does: Firebase's, WorkManager's and
     * AndroidX Startup's do, so one that ran in this process too would bring them in.
     */
    @Test
    fun `no other component of the app runs in its process, and no provider in every process`() {
        val app = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS,
        )
        val components = listOf(app.activities, app.services, app.receivers, app.providers).flatMap { it.orEmpty().toList() }
        val providers = app.providers.orEmpty().toList()

        assertEquals(listOf(RarService::class.java.name), components.filter { it.processName == service().processName }.map { it.name })
        assertTrue(providers.isNotEmpty())
        assertEquals(emptyList<String>(), providers.filter(ProviderInfo::multiprocess).map { it.name })
    }

    /** Left to the system, an error there would be the app's: reported as one, and told the student as one. */
    @Test
    fun `an error nothing there catches ends its process, and is no crash of the app`() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        ShadowProcess.setUid(99_001)
        try {
            RarService().onCreate()
            val handler = Thread.getDefaultUncaughtExceptionHandler()
            assertNotSame(before, handler)
            assertFalse(ShadowProcess.wasKilled(Process.myPid()))

            handler!!.uncaughtException(Thread.currentThread(), AssertionError())

            assertTrue(ShadowProcess.wasKilled(Process.myPid()))
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
            ShadowProcess.reset()
        }
    }

    /** The native library reads what anyone may have sent: only the isolated process may load it, which the class that names it does. */
    @Test
    fun `only the service's own reader knows rar-reader, and only the service makes one`() {
        val sources = generateSequence(File("").absoluteFile) { it.parentFile }
            .flatMap { sequenceOf(File(it, "src"), File(it, "app/src")) }
            .first { File(it, "main/AndroidManifest.xml").isFile }
            .walkTopDown()
            .filter { it.extension == "kt" && !it.invariantSeparatorsPath.contains(Regex("/src/(test|androidTest)")) }
            .associate { it.name to it.readText() }

        fun naming(text: String) = sources.filterValues { text in it }.keys
        assertEquals(setOf("NativeRarReader.kt"), naming("app.tigerduck.rarreader"))
        assertEquals(setOf("NativeRarReader.kt", "RarService.kt"), naming("NativeRarReader("))
    }
}
