package org.ntust.app.tigerduck.crash

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.util.testSignIn

/**
 * The F-Droid build never collects a crash and never sends one: no handler, no exit info read,
 * nothing kept, no upload. Its [CrashReports] takes nothing it could record or send with, and
 * every call the app makes of it leaves the process as it was.
 */
class CrashReportsFdroidTest {

    private val systemHandler = Thread.getDefaultUncaughtExceptionHandler()
    private val scope = CoroutineScope(SupervisorJob())

    @After
    fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(systemHandler)
        scope.cancel()
    }

    @Test
    fun `this is the F-Droid build`() {
        assertEquals("fdroid", BuildConfig.FLAVOR)
    }

    @Test
    fun `it is given nothing to read, keep or send with`() {
        val constructors = CrashReports::class.java.declaredConstructors

        assertEquals(listOf(0), constructors.map { it.parameterCount })
        // Instance fields: the Compose compiler adds a static one to every class.
        val held = CrashReports::class.java.declaredFields.filterNot { java.lang.reflect.Modifier.isStatic(it.modifiers) }
        assertEquals(emptyList<String>(), held.map { it.name })
    }

    @Test
    fun `none of the Play build's recording or sending is in this build`() {
        val playOnly = listOf(
            "UncaughtCrashHandler", "ExitInfos", "Tombstones", "AnrTraces", "PendingCrashReports", "CrashUploads",
            "CrashApiClient", "CrashAccount", "CrashReport",
        )

        val present = playOnly.filter { name ->
            runCatching { Class.forName("org.ntust.app.tigerduck.crash.$name") }.isSuccess
        }
        assertEquals(emptyList<String>(), present)
    }

    @Test
    fun `no handler is installed, and the one there was stays`() {
        val before = Thread.UncaughtExceptionHandler { _, _ -> }
        Thread.setDefaultUncaughtExceptionHandler(before)

        CrashReports().install()

        assertSame(before, Thread.getDefaultUncaughtExceptionHandler())
    }

    @Test
    fun `every other call does nothing`() = runBlocking {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        val reports = CrashReports()

        reports.start(scope, testSignIn()).join()
        reports.send(testSignIn())
        reports.forgetAccount()

        assertSame(before, Thread.getDefaultUncaughtExceptionHandler())
    }
}
