package org.ntust.app.tigerduck.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The uncaught-exception handler (MOCK-SPEC 3.2): one small report written as the process dies,
 * and then always the handler before it, so the system still shows its dialog and Play still
 * gets its copy.
 */
class UncaughtCrashHandlerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val facts = DeviceFacts(appVersion = "4.1.1", appBuild = "32", osVersion = "14", model = "Google Pixel 8")
    private var account: String? = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"
    private val handedOn = mutableListOf<Pair<Thread, Throwable>>()

    private fun handler(dir: File, onHandedOn: () -> Unit = {}): UncaughtCrashHandler {
        val store = PendingCrashReports(dir) { NOW }
        val previous = Thread.UncaughtExceptionHandler { thread, error ->
            onHandedOn()
            handedOn += thread to error
        }
        return UncaughtCrashHandler(store, facts, { account }, { NOW }, previous)
    }

    @Test
    fun `the crash is on disk before the previous handler runs, which gets it as it came`() {
        val dir = folder.newFolder("crash_reports")
        var onDisk = 0
        val error = IllegalStateException("not for the backend")
        val thread = Thread("worker")

        handler(dir) { onDisk = PendingCrashReports(dir) { NOW }.also { it.takeUpUncaught() }.pending().size }
            .uncaughtException(thread, error)

        assertEquals(1, onDisk)
        assertSame(thread, handedOn.single().first)
        assertSame(error, handedOn.single().second)
    }

    @Test
    fun `the report names the account as the crash happens`() {
        val dir = folder.newFolder("crash_reports")
        val handler = handler(dir)
        account = null
        handler.uncaughtException(Thread.currentThread(), RuntimeException())

        val store = PendingCrashReports(dir) { NOW }.apply { takeUpUncaught() }
        val report = store.pending().single()
        assertEquals(null, report.userId)
        assertEquals(CrashReport.Source.UNCAUGHT_HANDLER, report.source)
        assertEquals(NOW, report.occurredAtMs)
    }

    @Test
    fun `a report that cannot be written still hands the crash on`() {
        val notAFolder = folder.newFile("crash_reports")

        handler(notAFolder).uncaughtException(Thread.currentThread(), RuntimeException())

        assertEquals(1, handedOn.size)
    }

    @Test
    fun `a throwable with no frames writes nothing and is handed on`() {
        val dir = folder.newFolder("crash_reports")

        handler(dir).uncaughtException(Thread.currentThread(), RuntimeException().apply { stackTrace = emptyArray() })

        assertEquals(1, handedOn.size)
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test
    fun `a crash loop leaves at most 20 reports waiting on disk`() {
        val dir = folder.newFolder("crash_reports")

        repeat(25) { handler(dir).uncaughtException(Thread.currentThread(), RuntimeException()) }

        assertEquals(25, handedOn.size)
        assertEquals(20, dir.listFiles()!!.size)
    }

    private companion object {
        const val NOW = 1_796_169_600_000L
    }
}
