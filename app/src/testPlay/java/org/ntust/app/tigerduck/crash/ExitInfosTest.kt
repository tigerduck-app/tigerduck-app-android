package org.ntust.app.tigerduck.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.util.JvmContext
import java.io.InputStream

/**
 * Native crashes and ANRs from the exit infos Android 11 and later keep (MOCK-SPEC 3.2): each read
 * once, after a mark kept on disk, with the account the crashed process kept. A Java crash's exit
 * is the uncaught handler's report already, and never a second one.
 */
class ExitInfosTest {

    private val prefs = JvmContext().getSharedPreferences("crash_reports", 0)
    private val facts = DeviceFacts(appVersion = "4.1.1", appBuild = "32", osVersion = "14", model = "Google Pixel 8")
    private var ids = 0
    private fun exits() = ExitInfos(prefs, facts) { "report-${ids++}" }

    private val anrTrace = "\"main\" prio=5 tid=1 Blocked\n  at org.ntust.app.tigerduck.A.b(A.kt:3)\n"

    private fun exit(kind: PastExit.Kind, at: Long, summary: String? = USER, trace: String? = anrTrace) =
        PastExit(kind, at, summary?.toByteArray()) { trace?.byteInputStream() }

    private fun native(at: Long): PastExit = PastExit(PastExit.Kind.NATIVE_CRASH, at, USER.toByteArray()) { null }

    @Test
    fun `the first read reads none of the history, and marks where the next starts`() {
        val history = listOf(exit(PastExit.Kind.ANR, 100), exit(PastExit.Kind.ANR, 200))

        assertTrue(exits().reportsSince(history).isEmpty())
        assertTrue("read again", exits().reportsSince(history).isEmpty())
        assertEquals(1, exits().reportsSince(history + exit(PastExit.Kind.ANR, 300)).size)
    }

    @Test
    fun `with no history, every exit after the first read is new`() {
        exits().reportsSince(emptyList())

        assertEquals(1, exits().reportsSince(listOf(exit(PastExit.Kind.ANR, 5))).size)
    }

    @Test
    fun `an ANR after the mark is read once, with the account its process kept`() {
        exits().reportsSince(emptyList())
        val anr = exit(PastExit.Kind.ANR, 1_796_169_600_000L)

        val report = exits().reportsSince(listOf(anr)).single()

        assertEquals("ANR", report.exceptionType)
        assertEquals(CrashReport.Source.EXIT_INFO, report.source)
        assertEquals(USER, report.userId)
        assertEquals(1_796_169_600_000L, report.occurredAtMs)
        assertEquals("org.ntust.app.tigerduck.A", report.frames.single().image)
        assertEquals("4.1.1", report.appVersion)
        assertEquals("report-0", report.id)
        assertTrue("read once", exits().reportsSince(listOf(anr)).isEmpty())
    }

    @Test
    fun `a process that kept no account, or something else, names none`() {
        exits().reportsSince(emptyList())

        val reports = exits().reportsSince(listOf(exit(PastExit.Kind.ANR, 1, summary = null), exit(PastExit.Kind.ANR, 2, summary = "B11000000")))

        assertEquals(listOf(null, null), reports.map { it.userId })
    }

    @Test
    fun `a Java crash's exit, and any other exit, is no report but moves the mark`() {
        exits().reportsSince(emptyList())

        assertTrue(exits().reportsSince(listOf(exit(PastExit.Kind.JAVA_CRASH, 10), exit(PastExit.Kind.OTHER, 20))).isEmpty())
        assertTrue(exits().reportsSince(listOf(exit(PastExit.Kind.ANR, 15))).isEmpty())
    }

    @Test
    fun `an exit with no trace, or one this cannot read, is no report`() {
        exits().reportsSince(emptyList())

        val unread = listOf(
            native(1),
            exit(PastExit.Kind.ANR, 2, trace = null),
            exit(PastExit.Kind.ANR, 3, trace = "no main thread here"),
            PastExit(PastExit.Kind.ANR, 4, null) { object : InputStream() { override fun read(): Int = throw java.io.IOException("gone") } },
            PastExit(PastExit.Kind.NATIVE_CRASH, 5, null) { "not a tombstone".byteInputStream() },
        )

        assertTrue(exits().reportsSince(unread).isEmpty())
    }

    @Test
    fun `reports come oldest first`() {
        exits().reportsSince(emptyList())

        val reports = exits().reportsSince(listOf(exit(PastExit.Kind.ANR, 30), exit(PastExit.Kind.ANR, 10), exit(PastExit.Kind.ANR, 20)))

        assertEquals(listOf(10L, 20L, 30L), reports.map { it.occurredAtMs })
    }

    @Test
    fun `the mark is kept before a trace is read, so a trace that crashes the reader is not read again`() {
        exits().reportsSince(emptyList())
        val crashing = PastExit(PastExit.Kind.ANR, 7, null) { throw StackOverflowError() }

        try {
            exits().reportsSince(listOf(crashing))
        } catch (_: StackOverflowError) {
            // The process would have died here.
        }

        assertNull(exits().reportsSince(listOf(crashing)).firstOrNull())
    }

    private companion object {
        const val USER = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"
    }
}
