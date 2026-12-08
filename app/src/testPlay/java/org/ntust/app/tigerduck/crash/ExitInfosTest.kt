package org.ntust.app.tigerduck.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.util.JvmContext
import java.io.InputStream

/**
 * Native crashes and ANRs from the exit infos Android 11 and later keep (MOCK-SPEC 3.2): each read
 * once, the exits read kept on disk, with the account the crashed process kept. A Java crash's exit
 * is the uncaught handler's report already, and never a second one.
 */
class ExitInfosTest {

    private val prefs = JvmContext().getSharedPreferences("crash_reports", 0)
    private val facts = DeviceFacts(appVersion = "4.1.1", appBuild = "32", osVersion = "14", model = "Google Pixel 8")
    private var ids = 0
    private fun exits() = ExitInfos(prefs, facts) { "report-${ids++}" }

    private val anrTrace = "\"main\" prio=5 tid=1 Blocked\n  at org.ntust.app.tigerduck.A.b(A.kt:3)\n"

    /** What a process of the build before kept with itself, as [CrashAccount] writes it. */
    private val crashedBuild = DeviceFacts(appVersion = "4.1.0", appBuild = "31", osVersion = "13", model = "Google Pixel 8")
    private fun kept(userId: String? = USER) = CrashAccount.summaryOf(crashedBuild, userId)

    private fun exit(kind: PastExit.Kind, at: Long, summary: ByteArray? = kept(), trace: String? = anrTrace) =
        PastExit(kind, at, summary) { trace?.byteInputStream() }

    private fun native(at: Long): PastExit = PastExit(PastExit.Kind.NATIVE_CRASH, at, kept()) { null }

    @Test
    fun `the first read reports none of the builds before, whose processes kept no build, and marks them read`() {
        val history = listOf(exit(PastExit.Kind.ANR, 100, summary = null), exit(PastExit.Kind.ANR, 200, summary = null))

        assertTrue(exits().reportsSince(history).isEmpty())
        assertTrue("read again", exits().reportsSince(history).isEmpty())
        assertEquals(1, exits().reportsSince(history + exit(PastExit.Kind.ANR, 300)).size)
    }

    @Test
    fun `a crash before the first read, in a process of this build, is read at the first`() {
        // The first launch with crash reports died before it read the exits: its crash is the next's.
        val history = listOf(exit(PastExit.Kind.ANR, 100, summary = null), exit(PastExit.Kind.ANR, 200))

        assertEquals(listOf(200L), exits().reportsSince(history).map { it.occurredAtMs })
        assertTrue("read once", exits().reportsSince(history).isEmpty())
    }

    @Test
    fun `an exit after the phone's clock went back is still read, once`() {
        exits().reportsSince(emptyList())
        // An exit while the date was set ahead, then one after it was put right.
        val ahead = exit(PastExit.Kind.ANR, 2_000_000)
        assertEquals(1, exits().reportsSince(listOf(ahead)).size)

        val after = exit(PastExit.Kind.ANR, 1_000_000)
        assertEquals(listOf(1_000_000L), exits().reportsSince(listOf(ahead, after)).map { it.occurredAtMs })
        assertTrue("read once", exits().reportsSince(listOf(ahead, after)).isEmpty())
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
        assertEquals("the build that crashed, not the one reading it", "4.1.0", report.appVersion)
        assertEquals("31", report.appBuild)
        assertEquals("13", report.osVersion)
        assertEquals("Google Pixel 8", report.model)
        assertEquals("report-0", report.id)
        assertTrue("read once", exits().reportsSince(listOf(anr)).isEmpty())
    }

    @Test
    fun `a process that kept no account names none`() {
        exits().reportsSince(emptyList())

        assertEquals(listOf<String?>(null), exits().reportsSince(listOf(exit(PastExit.Kind.ANR, 1, summary = kept(null)))).map { it.userId })
    }

    @Test
    fun `a process that kept no build, or one this cannot read, is not reported, as its build is unknown`() {
        exits().reportsSince(emptyList())

        val unknown = listOf(
            exit(PastExit.Kind.ANR, 1, summary = null),
            exit(PastExit.Kind.ANR, 2, summary = USER.toByteArray()),
            exit(PastExit.Kind.ANR, 3, summary = "garbled".toByteArray()),
        )

        assertTrue(exits().reportsSince(unknown).isEmpty())
    }

    @Test
    fun `a Java crash's exit, and any other exit, is no report`() {
        exits().reportsSince(emptyList())
        val history = listOf(exit(PastExit.Kind.JAVA_CRASH, 10), exit(PastExit.Kind.OTHER, 20))

        assertTrue(exits().reportsSince(history).isEmpty())
        assertTrue(exits().reportsSince(history + exit(PastExit.Kind.ANR, 15)).single().occurredAtMs == 15L)
    }

    @Test
    fun `an exit with no trace, or one this cannot read, is no report`() {
        exits().reportsSince(emptyList())

        val unread = listOf(
            native(1),
            exit(PastExit.Kind.ANR, 2, trace = null),
            exit(PastExit.Kind.ANR, 3, trace = "no main thread here"),
            PastExit(PastExit.Kind.ANR, 4, kept()) { object : InputStream() { override fun read(): Int = throw java.io.IOException("gone") } },
            PastExit(PastExit.Kind.NATIVE_CRASH, 5, kept()) { "not a tombstone".byteInputStream() },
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
        val crashing = PastExit(PastExit.Kind.ANR, 7, kept()) { throw StackOverflowError() }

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
