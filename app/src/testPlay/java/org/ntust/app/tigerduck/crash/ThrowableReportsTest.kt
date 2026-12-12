package org.ntust.app.tigerduck.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A Java or Kotlin crash as the uncaught handler reports it (MOCK-SPEC 3.2): its class as the
 * type, never its message, and the crashing thread's frames top first.
 */
class ThrowableReportsTest {

    private val facts = DeviceFacts(appVersion = "4.1.1", appBuild = "32", osVersion = "14", model = "Google Pixel 8")

    private fun reportOf(error: Throwable, userId: String? = null) =
        throwableReport(error, facts, userId, atMs = 1_796_169_600_000L, id = "6fa459ea-ee8a-3ca4-894e-db77e160355e")

    private fun thrown(): Throwable = try {
        error("course 1234 of B11000000 failed: token=abc")
    } catch (e: IllegalStateException) {
        e
    }

    @Test
    fun `the type is the throwable's class, and its message goes nowhere`() {
        val report = reportOf(thrown())!!

        assertEquals("java.lang.IllegalStateException", report.exceptionType)
        val sent = report.toJson().toString()
        listOf("1234", "B11000000", "token", "failed").forEach { assertFalse(it, sent.contains(it)) }
    }

    @Test
    fun `the frames are where it was thrown, top first, with file and line`() {
        val report = reportOf(thrown())!!

        val top = report.frames.first()
        assertEquals(ThrowableReportsTest::class.java.name, top.image)
        assertEquals("thrown", top.symbol)
        assertTrue(top.location!!, top.location.matches(Regex("""ThrowableReportsTest\.kt:\d+""")))
        assertEquals(CrashReport.Source.UNCAUGHT_HANDLER, report.source)
    }

    @Test
    fun `at most 64 frames are kept`() {
        fun deep(depth: Int): Throwable = if (depth == 0) RuntimeException() else deep(depth - 1)

        assertEquals(64, reportOf(deep(200))!!.frames.size)
    }

    @Test
    fun `only the app's own classes are in the app, and an obfuscated name is never guessed`() {
        val error = RuntimeException().apply {
            stackTrace = arrayOf(
                StackTraceElement("a.b", "c", "SourceFile", 3),
                StackTraceElement("org.ntust.app.tigerduck.ui.HomeViewModel", "load", "HomeViewModel.kt", 40),
                StackTraceElement("org.ntust.app.tigerduck.shared.Course", "key", "Course.kt", 7),
                StackTraceElement("android.os.Looper", "loop", "Looper.java", 288),
            )
        }

        assertEquals(listOf(false, true, true, false), reportOf(error)!!.frames.map { it.inApp })
    }

    @Test
    fun `a frame keeps its line without a file, for the R8 mapping to read`() {
        val error = RuntimeException().apply {
            stackTrace = arrayOf(
                StackTraceElement("a.b", "c", null, 12),
                StackTraceElement("java.lang.Object", "wait", null, -2),
                StackTraceElement("x.Y", "z", "Y.kt", -1),
            )
        }

        val frames = reportOf(error)!!.frames
        assertEquals("Unknown Source:12", frames[0].location)
        assertNull("a native method has none", frames[1].location)
        assertEquals("Y.kt", frames[2].location)
    }

    @Test
    fun `it carries the account, the device and the time it is given`() {
        val report = reportOf(thrown(), userId = "3f2504e0-4f89-11d3-9a0c-0305e82c3301")!!

        assertEquals("3f2504e0-4f89-11d3-9a0c-0305e82c3301", report.userId)
        assertEquals("4.1.1", report.appVersion)
        assertEquals("32", report.appBuild)
        assertEquals("14", report.osVersion)
        assertEquals("Google Pixel 8", report.model)
        assertEquals(1_796_169_600_000L, report.occurredAtMs)
        assertEquals("6fa459ea-ee8a-3ca4-894e-db77e160355e", report.id)
    }

    @Test
    fun `a throwable with no frames is no report`() {
        assertNull(reportOf(RuntimeException().apply { stackTrace = emptyArray() }))
    }
}
